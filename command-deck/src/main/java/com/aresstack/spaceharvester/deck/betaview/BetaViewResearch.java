package com.aresstack.spaceharvester.deck.betaview;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
 * Die lesenden Anwendungsfälle von BetaView für den Chat (ADR 0054): suchen, eine Trefferliste verdichten, eine Liste
 * zum Lesen öffnen, Seiten lesen, Eigenschaften und Textsuche im Dokument. Lesezeichen, Suche speichern, alle Reiter schließen,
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
    /**
     * Lesen und Suchen im Dokument wechseln den eigenen Reiter; parallele Werkzeugaufrufe (mehrere Agenten) dürfen sich
     * dabei nicht überholen, sonst blieben zwei eigene Reiter stehen.
     */
    private final Object documents = new Object();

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

    /**
     * Was der Chat zuerst wissen muss: Verbindung, gespeicherte Suchen und die Auswahlmaske des Favoriten, wie der
     * Server sie zeigt; {@code maskError} statt der Maske, wenn sie sich nicht lesen ließ.
     */
    public record Overview(String connection, List<SavedSearch> savedSearches, SelectionMask mask, String maskError) {
        public Overview {
            savedSearches = List.copyOf(savedSearches);
            maskError = maskError == null ? "" : maskError;
        }
    }

    /** Die Spalten, die einen Listentyp ausmachen: Form, Extension und Report (Herstellerunterlagen, ADR 0054). */
    public static final List<String> TYPE_COLUMNS = List.of("Form", "Extension", "Report");
    /** Die Spalte mit dem Jobnamen; je Gruppe werden seine Werte genannt. */
    public static final String JOB_COLUMN = "Jobname";

    /** Eine Spalte der Trefferliste: wie viele verschiedene Werte, und die Werte mit ihrer Häufigkeit (häufigste zuerst). */
    public record Column(String name, int distinct, List<Value> values) {
        public Column {
            values = List.copyOf(values);
        }

        /** Ob sich der Wert in jeder Zeile unterscheidet (bei mehr als einer Zeile). */
        public boolean uniquePerRow(int rows) {
            return rows > 1 && distinct == rows;
        }
    }

    /** Ein Wert einer Spalte und wie oft er vorkommt. */
    public record Value(String text, int count) {
    }

    /**
     * Eine Gruppe gleichartiger Treffer: Werte der verdichteten Spalten, Anzahl, Zeitspanne, die vorkommenden Jobnamen
     * und als Beispiel die neueste Generation.
     */
    public record Group(List<String> key, int count, String earliest, String latest, List<String> jobNames,
                        String exampleHit) {
        public Group {
            key = List.copyOf(key);
            jobNames = List.copyOf(jobNames);
        }
    }

    /**
     * Eine verdichtete Trefferliste (ADR 0054, {@code betaview_suchen}): je Spalte die Werte mit Häufigkeit, die
     * Gruppen über die verdichteten Spalten und der Text der Ergebnisseite außerhalb der Tabelle.
     *
     * @param by         die verdichteten Spalten
     * @param basis      warum diese: {@link Basis#CHOSEN} vom Aufrufer, {@link Basis#TYPE} Form, Extension, Report,
     *                   {@link Basis#NOT_UNIQUE} alle Spalten, deren Wert sich nicht in jeder Zeile unterscheidet
     * @param timeColumn die Spalte(n) der Zeitstempel, etwa {@code Datum + Uhrzeit}, leer ohne
     */
    /** Wonach verdichtet wurde. */
    public enum Basis { CHOSEN, TYPE, NOT_UNIQUE }

    public record Condensed(String searchId, int rows, List<Column> columns, List<String> by, Basis basis,
                            String timeColumn, List<Group> groups, List<String> pageText) {
        public Condensed {
            columns = List.copyOf(columns);
            by = List.copyOf(by);
            groups = List.copyOf(groups);
            pageText = List.copyOf(pageText);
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

    /** Verbindung, gespeicherte Suchen und die Auswahlmaske des Favoriten {@code favoriteId}. */
    public Overview overview(String favoriteId) throws IOException {
        List<SavedSearch> saved = awaitTracked(session.tracked(BetaViewConnection::savedSearches)).value();
        try {
            SelectionMask mask = awaitTracked(session.tracked(connection -> connection.selectionMask(favoriteId))).value();
            return new Overview(session.profile().label(), saved, mask, "");
        } catch (IOException e) {
            if (cancelled) {
                throw e;
            }
            return new Overview(session.profile().label(), saved, null, e.getMessage());
        }
    }

    /** Sucht mit der Auswahl; die Trefferliste bekommt eine Kennung. */
    public Search search(SearchFilter filter) throws IOException {
        return keep(awaitTracked(session.tracked(session.searching(filter))));
    }

    /** Führt eine gespeicherte Suche aus, gefunden über ihren Namen (ohne Groß/klein). */
    public Search runSaved(String name) throws IOException {
        String wanted = name == null ? "" : name.strip();
        List<SavedSearch> saved = awaitTracked(session.tracked(BetaViewConnection::savedSearches)).value();
        SavedSearch found = saved.stream().filter(search -> search.name().equalsIgnoreCase(wanted)).findFirst()
                .orElseThrow(() -> new IOException("Keine gespeicherte Suche heißt „" + wanted + "“. Vorhanden: "
                        + String.join(", ", saved.stream().map(SavedSearch::name).toList())));
        return keep(awaitTracked(session.tracked(session.searching(found))));
    }

    /** Eine Suche dieser Frage über ihre Kennung. */
    public Optional<Search> search(String id) {
        return Optional.ofNullable(id == null ? null : searches.get(id.strip().toUpperCase(Locale.ROOT)));
    }

    /**
     * Verdichtet die ganze gelesene Trefferliste in Java, ohne dass Zeilen durch das Modell laufen: je Spalte die Werte
     * mit Häufigkeit, dazu die Gruppen über die Spalten {@code by} mit Anzahl, frühestem und spätestem Zeitstempel und
     * einem Beispieltreffer.
     *
     * @param by Spalten der Gruppen; leer heißt Form, Extension und Report (der Typ), und hat die Liste diese
     *           Spalten nicht, alle Spalten, deren Wert sich nicht in jeder Zeile unterscheidet
     */
    public Condensed condense(String searchId, List<String> by) throws IOException {
        Search search = search(searchId).orElseThrow(() -> unknownSearch(searchId));
        ResultTable table = search.table();
        List<ResultTable.Row> rows = table.rows();
        List<Column> columns = new ArrayList<>();
        for (int c = 0; c < table.columns().size(); c++) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (ResultTable.Row row : rows) {
                counts.merge(row.cell(c).strip(), 1, Integer::sum);
            }
            List<Value> values = counts.entrySet().stream().map(entry -> new Value(entry.getKey(), entry.getValue()))
                    .sorted(java.util.Comparator.comparingInt(Value::count).reversed()).toList();
            columns.add(new Column(table.columns().get(c), counts.size(), values));
        }
        Basis basis = by != null && !by.isEmpty() ? Basis.CHOSEN : Basis.TYPE;
        List<Integer> keys = new ArrayList<>();
        if (basis == Basis.TYPE) {
            for (String name : TYPE_COLUMNS) {
                int index = column(table, name);
                if (index < 0) {
                    basis = Basis.NOT_UNIQUE;
                    keys.clear();
                    break;
                }
                keys.add(index);
            }
        }
        if (basis == Basis.CHOSEN) {
            for (String wanted : by) {
                int index = column(table, wanted);
                if (index < 0) {
                    throw new IOException("Die Trefferliste " + search.id() + " hat keine Spalte „" + wanted
                            + "“. Spalten: " + String.join(", ", table.columns()));
                }
                if (!keys.contains(index)) {
                    keys.add(index);
                }
            }
        } else if (basis == Basis.NOT_UNIQUE) {
            for (int c = 0; c < columns.size(); c++) {
                if (!columns.get(c).uniquePerRow(rows.size())) {
                    keys.add(c);
                }
            }
        }
        int[] time = timeColumns(table);
        int job = column(table, JOB_COLUMN);
        Map<List<String>, GroupBuilder> groups = new LinkedHashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            ResultTable.Row row = rows.get(i);
            List<String> key = keys.stream().map(index -> row.cell(index).strip()).toList();
            groups.computeIfAbsent(key, ignored -> new GroupBuilder()).add(row, stamp(row, time),
                    job < 0 ? "" : row.cell(job).strip(), search.hitId(i + 1));
        }
        String timeName = time.length == 0 ? "" : time.length == 1 ? table.columns().get(time[0])
                : table.columns().get(time[0]) + " + " + table.columns().get(time[1]);
        return new Condensed(search.id(), rows.size(), columns, keys.stream().map(table.columns()::get).toList(),
                basis, timeName,
                groups.entrySet().stream().map(entry -> entry.getValue().build(entry.getKey())).toList(),
                table.hints());
    }

    /**
     * Liest eine Seite (ab 1) der Liste eines Treffers. Öffnet sie geschützt, wenn der Chat gerade eine andere liest,
     * und schließt vorher den eigenen Reiter der vorigen. Mit der ersten Seite kommen die Eigenschaften.
     */
    public ListPage read(String hitId, int page) throws IOException {
        synchronized (documents) {
            return readLocked(hitId, page);
        }
    }

    private ListPage readLocked(String hitId, int page) throws IOException {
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
        synchronized (documents) {
            DocumentTab document = open(hitId).opened().document();
            return step(session.onDocumentStep(document, connection -> connection.searchText(query)), document);
        }
    }

    /** Ende der Frage (letzte Antwort oder Stopp): schließt den eigenen Reiter und vergisst die Trefferlisten. */
    public void questionEnded() {
        synchronized (documents) {
            Reading last = reading;
            reading = null;
            if (last != null && last.own() != null) {
                close(last.own());
            }
            searches.clear();
        }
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
        BetaViewSession.Tracked<OpenedDocument> opened = awaitTracked(session.tracked(session.opening(search.hits(), target)));
        DocumentTab own = settle(opened.appeared(), opened.value().document());
        Reading next = new Reading(id, opened.value(), own);
        reading = next;
        return next;
    }

    /** Führt einen Schritt am Dokument aus und räumt auf, was dabei neu entstand. */
    private <T> T step(BetaViewSession.ServerCall<T> work, DocumentTab document) throws IOException {
        BetaViewSession.Tracked<T> done = awaitTracked(session.tracked(work));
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

    /**
     * Wartet auf einen Schritt mit Reitervergleich. Endet das Warten vorher (Stopp), läuft der Schritt beim Server in
     * der Warteschlange zu Ende; was er an Reitern anlegt, gehört dem Chat und wird danach geschlossen.
     */
    private <T> BetaViewSession.Tracked<T> awaitTracked(CompletableFuture<BetaViewSession.Tracked<T>> future)
            throws IOException {
        try {
            return await(future);
        } catch (IOException e) {
            future.thenAccept(done -> done.appeared().forEach(this::close));
            throw e;
        }
    }

    /** Wartet auf das Ergebnis; Stopp beendet nur das Warten, nicht den Schritt selbst (der gehört der Warteschlange). */
    private <T> T await(CompletableFuture<T> future) throws IOException {
        if (cancelled) {
            throw new IOException("Abgebrochen.");
        }
        CompletableFuture<T> waiting = future.copy();
        pending.add(waiting);
        try {
            return waiting.get();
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
            pending.remove(waiting);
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

    /** Uhrzeiten, wie BetaView sie zeigt. */
    private static final java.util.regex.Pattern CLOCK = java.util.regex.Pattern.compile("\\d{1,2}:\\d{2}(:\\d{2})?");

    /**
     * Die Spalten des Zeitstempels: die erste, deren Werte alle als Zeitstempel lesbar sind, und wenn sie nur ein Datum
     * trägt, dazu die erste Spalte, deren Werte alle Uhrzeiten sind (Datum und Uhrzeit getrennt, wie in der
     * Trefferliste der Herstellerunterlagen). Leer ohne.
     */
    static int[] timeColumns(ResultTable table) {
        if (table.rows().isEmpty()) {
            return new int[0];
        }
        for (int c = 0; c < table.columns().size(); c++) {
            int column = c;
            if (table.rows().stream().allMatch(row -> time(row.cell(column)) != null)) {
                boolean dateOnly = table.rows().stream().noneMatch(row -> row.cell(column).contains(":"));
                if (dateOnly) {
                    for (int t = 0; t < table.columns().size(); t++) {
                        int clock = t;
                        if (t != c && table.rows().stream().allMatch(row -> CLOCK.matcher(row.cell(clock).strip())
                                .matches())) {
                            return new int[] {c, t};
                        }
                    }
                }
                return new int[] {c};
            }
        }
        return new int[0];
    }

    private static String stamp(ResultTable.Row row, int[] time) {
        return switch (time.length) {
            case 0 -> "";
            case 1 -> row.cell(time[0]).strip();
            default -> row.cell(time[0]).strip() + " " + row.cell(time[1]).strip();
        };
    }

    /** Ein Zeitstempel zum Vergleichen; ohne erkennbares Format {@code null}. */
    public static LocalDateTime time(String value) {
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
        private String example = "";
        private LocalDateTime exampleTime;
        private final java.util.Set<String> jobNames = new java.util.LinkedHashSet<>();

        void add(ResultTable.Row row, String text, String jobName, String hitId) {
            count++;
            if (!jobName.isEmpty()) {
                jobNames.add(jobName);
            }
            LocalDateTime parsed = time(text);
            // Beispiel ist die neueste Generation; ohne lesbare Zeitstempel die erste (die Liste steht neueste zuerst).
            if (row.openable() && (example.isEmpty() || parsed != null && exampleTime != null
                    && parsed.isAfter(exampleTime))) {
                example = hitId;
                exampleTime = parsed;
            }
            if (!text.isEmpty()) {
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
            return new Group(key, count, earliest, latest, List.copyOf(jobNames), example);
        }
    }
}
