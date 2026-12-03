package com.aresstack.spaceharvester.deck.betaview;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Die lesenden Anwendungsfälle von BetaView für den Chat (ADR 0054): suchen, gruppieren, eine Liste zum Lesen öffnen,
 * Seiten lesen, Eigenschaften und Textsuche im Dokument. Lesezeichen, Suche speichern, alle Reiter schließen,
 * Herunterladen und Drucken kommen hier nicht vor. Kennt kein Swing, steuert die Oberfläche nicht und liest nicht die
 * sichtbare Trefferliste des Benutzers; Mensch und Chat benutzen dieselbe {@link BetaViewSession}.
 *
 * <p>Eine Instanz gilt für eine Frage. Jede Suche bekommt eine Kennung ({@code S1}, {@code S2}), jeder Treffer eine
 * daraus abgeleitete ({@code S1-7}, Zeile 7); Servernummern und Aktionen sieht der Aufrufer nie. Geöffnet wird nur
 * über {@link BetaViewSession#open(Hits, ResultTable.Row)}, also geschützt.
 *
 * <p>Eigene Reiter: In jedem Schritt der Warteschlange werden die Reiter des Servers vor und nach der Aktion verglichen.
 * Was neu ist, gehört dem Chat. Er hält höchstens einen eigenen Reiter (das Dokument, das er gerade liest), schließt
 * ihn vor dem nächsten Dokument und am Ende der Frage ({@link #questionEnded()}). Reiter, die vorher schon da waren,
 * schließt er nie. Kein Gedächtnis: Nichts wird gespeichert oder indexiert, die Trefferlisten leben nur bis zum Ende
 * der Frage.
 */
public final class BetaViewResearch {

    private static final System.Logger LOG = System.getLogger(BetaViewResearch.class.getName());

    /** Spalten, die in einer Trefferliste den Listentyp tragen, in dieser Reihenfolge (Kopfzeilen, ohne Groß/klein). */
    static final List<String> TYPE_COLUMNS = List.of("Report", "Titel", "Title", "Jobname", "Job", "Form",
            "Extension");
    /** Spalten mit dem Zeitstempel eines Treffers. */
    static final List<String> TIME_COLUMNS = List.of("Erstellt", "Datum", "Zeit", "Zeitstempel", "Created", "Date");
    /** Spalten mit dem Empfänger eines Treffers. */
    static final List<String> RECIPIENT_COLUMNS = List.of("Empfänger", "Empfaenger", "Recipient", "RECI");
    /** Zeitstempel, wie BetaView sie zeigt. */
    private static final List<DateTimeFormatter> TIME_FORMATS = List.of(
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss"), DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"));
    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final BetaViewSession session;
    private final Map<String, Search> searches = new ConcurrentHashMap<>();
    private final AtomicInteger counter = new AtomicInteger();
    private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
    /** Das Dokument, das der Chat gerade liest; sein Reiter ist der eigene, wenn er erst durch den Chat entstand. */
    private volatile Reading reading;
    private volatile boolean cancelled;

    public BetaViewResearch(BetaViewSession session) {
        this.session = Objects.requireNonNull(session, "session");
    }

    /** Eine Suche dieser Frage: Kennung, Herkunft und Trefferliste. */
    public record Search(String id, Hits hits) {

        public ResultTable table() {
            return hits.table();
        }

        /** Die Kennung des Treffers in Zeile {@code row} (ab 1). */
        public String hitId(int row) {
            return id + "-" + row;
        }
    }

    /** Was der Chat zuerst wissen muss: Verbindung und gespeicherte Suchen des Servers. */
    public record Overview(String connection, List<SavedSearch> savedSearches) {
        public Overview {
            savedSearches = List.copyOf(savedSearches);
        }
    }

    /** Eine Gruppe gleichartiger Treffer (Listentyp). */
    public record Group(List<String> key, int count, String earliest, String latest, List<String> recipients,
                        String exampleHit) {
        public Group {
            key = List.copyOf(key);
            recipients = List.copyOf(recipients);
        }
    }

    /** Das Ergebnis des Gruppierens: nach welchen Spalten, mit welchen Zeit- und Empfängerspalten, und die Gruppen. */
    public record Grouping(String searchId, List<String> columns, String timeColumn, String recipientColumn,
                           int rows, List<Group> groups) {
        public Grouping {
            columns = List.copyOf(columns);
            groups = List.copyOf(groups);
        }
    }

    /** Eine gelesene Seite einer Liste. Eigenschaften kommen mit der ersten Seite, sonst leer. */
    public record ListPage(String hitId, String title, int page, int pageCount, List<InfoLine> info,
                           List<InfoLine> properties, String text) {
        public ListPage {
            info = List.copyOf(info);
            properties = List.copyOf(properties);
        }
    }

    private record Reading(String hitId, OpenedDocument opened, DocumentTab own) {
    }

    // ---- Anwendungsfälle ----

    /** Verbindung und gespeicherte Suchen. */
    public Overview overview() throws IOException {
        List<SavedSearch> saved = await(session.tracked(BetaViewConnection::savedSearches)).value();
        return new Overview(session.profile().label(), saved);
    }

    /** Sucht mit der Auswahl; die Trefferliste bekommt eine Kennung. */
    public Search search(SearchFilter filter) throws IOException {
        return keep(await(session.tracked(session.searching(filter))));
    }

    /** Führt eine gespeicherte Suche aus, gefunden über ihren Namen (ohne Groß/klein). */
    public Search runSaved(String name) throws IOException {
        String wanted = name == null ? "" : name.strip();
        List<SavedSearch> saved = await(session.tracked(BetaViewConnection::savedSearches)).value();
        SavedSearch found = saved.stream().filter(search -> search.name().equalsIgnoreCase(wanted)).findFirst()
                .orElseThrow(() -> new IOException("Keine gespeicherte Suche heißt „" + wanted + "“. Vorhanden: "
                        + String.join(", ", saved.stream().map(SavedSearch::name).toList())));
        return keep(await(session.tracked(session.searching(found))));
    }

    /** Eine Suche dieser Frage über ihre Kennung. */
    public Optional<Search> search(String id) {
        return Optional.ofNullable(id == null ? null : searches.get(id.strip().toUpperCase(Locale.ROOT)));
    }

    /**
     * Gruppiert die ganze gelesene Trefferliste in Java, ohne dass Zeilen durch das Modell laufen: je Gruppe Anzahl,
     * frühester und spätester Zeitstempel, unterschiedliche Empfänger und ein Beispieltreffer.
     *
     * @param columns Spalten der Gruppe; leer heißt die Spalten, die den Listentyp tragen ({@link #TYPE_COLUMNS})
     */
    public Grouping group(String searchId, List<String> columns) throws IOException {
        Search search = search(searchId).orElseThrow(() -> unknownSearch(searchId));
        ResultTable table = search.table();
        List<Integer> keys = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (columns == null || columns.isEmpty()) {
            for (String wanted : TYPE_COLUMNS) {
                int index = column(table, wanted);
                if (index >= 0 && !keys.contains(index)) {
                    keys.add(index);
                    names.add(table.columns().get(index));
                }
            }
        } else {
            for (String wanted : columns) {
                int index = column(table, wanted);
                if (index < 0) {
                    throw new IOException("Die Trefferliste " + search.id() + " hat keine Spalte „" + wanted
                            + "“. Spalten: " + String.join(", ", table.columns()));
                }
                keys.add(index);
                names.add(table.columns().get(index));
            }
        }
        if (keys.isEmpty()) {
            throw new IOException("Keine Spalte der Trefferliste trägt erkennbar den Listentyp. Spalten: "
                    + String.join(", ", table.columns()) + ". Gib die Spalten an.");
        }
        int time = first(table, TIME_COLUMNS);
        int recipient = first(table, RECIPIENT_COLUMNS);
        Map<List<String>, GroupBuilder> groups = new LinkedHashMap<>();
        List<ResultTable.Row> rows = table.rows();
        for (int i = 0; i < rows.size(); i++) {
            ResultTable.Row row = rows.get(i);
            List<String> key = keys.stream().map(row::cell).toList();
            groups.computeIfAbsent(key, ignored -> new GroupBuilder()).add(row, time, recipient,
                    search.hitId(i + 1));
        }
        return new Grouping(search.id(), names, time < 0 ? "" : table.columns().get(time),
                recipient < 0 ? "" : table.columns().get(recipient), rows.size(),
                groups.entrySet().stream().map(entry -> entry.getValue().build(entry.getKey())).toList());
    }

    /**
     * Liest eine Seite (ab 1) der Liste eines Treffers. Öffnet sie geschützt, wenn der Chat gerade eine andere liest,
     * und schließt vorher den eigenen Reiter der vorigen. Mit der ersten Seite kommen die Eigenschaften.
     */
    public ListPage read(String hitId, int page) throws IOException {
        Reading current = open(hitId);
        int pages = current.opened().pageCount();
        if (page < 1 || page > pages) {
            throw new IOException("Die Liste hat " + pages + (pages == 1 ? " Seite" : " Seiten") + "; Seite " + page
                    + " gibt es nicht.");
        }
        DocumentTab document = current.opened().document();
        String text = step(session.onDocumentStep(document, connection -> connection.page(page)), document);
        List<InfoLine> properties = page == 1
                ? step(session.onDocumentStep(document, BetaViewConnection::properties), document) : List.of();
        return new ListPage(current.hitId(), document.label(), page, pages, current.opened().info(), properties, text);
    }

    /** Die Textsuche des Servers im Dokument eines Treffers; das Ergebnis, wie der Server es liefert, als Text. */
    public String find(String hitId, String term) throws IOException {
        String query = term == null ? "" : term.strip();
        if (query.isEmpty()) {
            throw new IOException("Suchbegriff fehlt.");
        }
        DocumentTab document = open(hitId).opened().document();
        return step(session.onDocumentStep(document, connection -> connection.searchText(query)), document);
    }

    /** Ende der Frage (letzte Antwort oder Stopp): schließt den eigenen Reiter und vergisst die Trefferlisten. */
    public void questionEnded() {
        Reading last = reading;
        reading = null;
        if (last != null && last.own() != null) {
            close(last.own());
        }
        searches.clear();
    }

    /** Bricht wartende Aufrufe ab (Stopp im Chat); der Schritt beim Server läuft in der Warteschlange zu Ende. */
    public void cancel() {
        cancelled = true;
        pending.forEach(future -> future.cancel(false));
    }

    // ---- intern ----

    private Reading open(String hitId) throws IOException {
        Search search = searchOf(hitId);
        int row = rowOf(hitId, search);
        String id = search.hitId(row);
        Reading current = reading;
        if (current != null && current.hitId().equals(id)) {
            return current;
        }
        // Höchstens ein eigener Reiter: vor dem nächsten Dokument den vorigen schließen.
        reading = null;
        if (current != null && current.own() != null) {
            close(current.own());
        }
        ResultTable.Row target = search.table().rows().get(row - 1);
        BetaViewSession.Tracked<OpenedDocument> opened = await(session.tracked(session.opening(search.hits(), target)));
        DocumentTab own = settle(opened.appeared(), opened.value().document());
        Reading next = new Reading(id, opened.value(), own);
        reading = next;
        return next;
    }

    /** Führt einen Schritt am Dokument aus und räumt auf, was dabei neu entstand. */
    private <T> T step(BetaViewSession.ServerCall<T> work, DocumentTab document) throws IOException {
        BetaViewSession.Tracked<T> done = await(session.tracked(work));
        DocumentTab own = settle(done.appeared(), document);
        Reading current = reading;
        if (own != null && current != null && current.own() == null) {
            // Hatte der Benutzer den Reiter inzwischen geschlossen, hat das erneute Öffnen ihn neu angelegt: nun eigener.
            reading = new Reading(current.hitId(), current.opened(), own);
        }
        return done.value();
    }

    /**
     * Was während eines Schritts neu entstanden ist, gehört dem Chat: der Reiter des gelesenen Dokuments bleibt als
     * eigener stehen, alle anderen neuen schließt er sofort.
     *
     * @return der eigene Reiter des Dokuments, {@code null}, wenn es ihn vorher schon gab
     */
    private DocumentTab settle(List<DocumentTab> appeared, DocumentTab document) {
        DocumentTab own = null;
        for (DocumentTab tab : appeared) {
            if (own == null && BetaViewSession.sameTab(tab, document)) {
                own = tab;
            } else {
                close(tab);
            }
        }
        return own;
    }

    private Search keep(BetaViewSession.Tracked<Hits> done) {
        // Eine Suche, die selbst einen Reiter anlegt, braucht ihn nicht: sofort schließen.
        done.appeared().forEach(this::close);
        Search search = new Search("S" + counter.incrementAndGet(), done.value());
        searches.put(search.id(), search);
        return search;
    }

    private void close(DocumentTab tab) {
        session.close(tab).whenComplete((ignored, error) -> {
            if (error != null) {
                LOG.log(System.Logger.Level.WARNING, "BetaView: eigener Reiter nicht geschlossen: "
                        + error.getClass().getSimpleName());
            }
        });
    }

    private Search searchOf(String hitId) throws IOException {
        String id = hitId == null ? "" : hitId.strip().toUpperCase(Locale.ROOT);
        int dash = id.lastIndexOf('-');
        if (dash <= 0) {
            throw new IOException("„" + hitId + "“ ist keine Trefferkennung; sie sieht aus wie S1-3.");
        }
        return search(id.substring(0, dash)).orElseThrow(() -> unknownSearch(id.substring(0, id.lastIndexOf('-'))));
    }

    private static int rowOf(String hitId, Search search) throws IOException {
        String id = hitId.strip();
        try {
            int row = Integer.parseInt(id.substring(id.lastIndexOf('-') + 1));
            if (row >= 1 && row <= search.table().rows().size() && search.table().rows().get(row - 1).openable()) {
                return row;
            }
        } catch (NumberFormatException ignored) {
            // unten gemeldet
        }
        throw new IOException("Den Treffer „" + hitId + "“ gibt es nicht; die Trefferliste " + search.id() + " hat "
                + search.table().rows().size() + " Zeilen (" + search.id() + "-1 bis " + search.id() + "-"
                + search.table().rows().size() + ").");
    }

    private IOException unknownSearch(String id) {
        return new IOException("Eine Suche „" + id + "“ gibt es in dieser Frage nicht"
                + (searches.isEmpty() ? "; zuerst suchen." : "; vorhanden: " + String.join(", ", searches.keySet())));
    }

    private <T> T await(CompletableFuture<T> future) throws IOException {
        if (cancelled) {
            future.cancel(false);
            throw new IOException("Abgebrochen.");
        }
        pending.add(future);
        try {
            return future.get();
        } catch (CancellationException e) {
            throw new IOException("Abgebrochen.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Abgebrochen.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) {
                throw io;
            }
            throw new IOException(cause == null || cause.getMessage() == null ? "BetaView-Aufruf gescheitert"
                    : cause.getMessage(), cause);
        } finally {
            pending.remove(future);
        }
    }

    /** Die Spalte mit dieser Überschrift (ohne Groß/klein), sonst -1. */
    static int column(ResultTable table, String name) {
        List<String> columns = table.columns();
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).strip().equalsIgnoreCase(name == null ? "" : name.strip())) {
                return i;
            }
        }
        return -1;
    }

    private static int first(ResultTable table, List<String> names) {
        for (String name : names) {
            int index = column(table, name);
            if (index >= 0) {
                return index;
            }
        }
        return -1;
    }

    /** Ein Zeitstempel zum Vergleichen; ohne erkennbares Format {@code null}. */
    static LocalDateTime time(String value) {
        String text = value == null ? "" : value.strip();
        for (DateTimeFormatter format : TIME_FORMATS) {
            try {
                return LocalDateTime.parse(text, format);
            } catch (DateTimeParseException ignored) {
                // nächstes Format
            }
        }
        try {
            return java.time.LocalDate.parse(text, DAY_FORMAT).atStartOfDay();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static final class GroupBuilder {
        private int count;
        private String earliest = "";
        private String latest = "";
        private LocalDateTime earliestTime;
        private LocalDateTime latestTime;
        private final Set<String> recipients = new LinkedHashSet<>();
        private String example = "";

        void add(ResultTable.Row row, int time, int recipient, String hitId) {
            count++;
            if (example.isEmpty() && row.openable()) {
                example = hitId;
            }
            if (recipient >= 0 && !row.cell(recipient).isBlank()) {
                recipients.add(row.cell(recipient).strip());
            }
            if (time >= 0) {
                String text = row.cell(time).strip();
                LocalDateTime parsed = time(text);
                if (earliest.isEmpty() || earlier(parsed, text, earliestTime, earliest)) {
                    earliest = text;
                    earliestTime = parsed;
                }
                if (latest.isEmpty() || earlier(latestTime, latest, parsed, text)) {
                    latest = text;
                    latestTime = parsed;
                }
            }
        }

        private static boolean earlier(LocalDateTime one, String oneText, LocalDateTime other, String otherText) {
            if (one != null && other != null) {
                return one.isBefore(other);
            }
            return oneText.compareTo(otherText) < 0;
        }

        Group build(List<String> key) {
            return new Group(key, count, earliest, latest, List.copyOf(recipients), example);
        }
    }
}
