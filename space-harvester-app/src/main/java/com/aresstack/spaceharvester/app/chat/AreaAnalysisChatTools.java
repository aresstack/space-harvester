package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.application.knowledge.AnalyzerUnavailableException;
import com.aresstack.spaceharvester.application.knowledge.KnowledgeGraph;
import com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.standing.ReadingList;
import com.aresstack.spaceharvester.application.standing.SentenceText;
import com.aresstack.spaceharvester.application.standing.Standing;
import com.aresstack.spaceharvester.application.standing.StatusQuoEntry;
import com.aresstack.spaceharvester.application.standing.StatusQuoView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Die Analysen des gewählten Bereichs im Space Harvester als Werkzeuge des Chats (Angelo 28.11.2026: „Kann die KI auf
 * die Analysen zugreifen?“): der Status quo (alle Aussagen mit Stand) und die Leseempfehlung, dieselben wie im Reiter
 * „Stand“ der Analysen-Leiste. Beide beruhen auf den Aussagen-Analysen der Seiten.
 *
 * <p>Fehlen Analysen, wird nichts im Hintergrund gerechnet (nichts ohne Klick): Der Chat fragt den Benutzer wie bei der
 * Websuche-Freigabe, aber nur mit „Indexieren“ und „Nicht jetzt“ (Angelo 28.11.2026, 23:27–23:30):
 * <ul>
 *     <li>„Nicht jetzt“ ist kein Fehler und keine dauerhafte Sperre: Die KI erfährt, dass der Benutzer es gerade nicht
 *     möchte, und versucht es nicht von sich aus erneut; fragt der Benutzer später danach, läuft alles normal.</li>
 *     <li>„Indexieren“ stößt die Analyse an und antwortet sofort, ohne zu warten; ein späterer Aufruf desselben
 *     Werkzeugs liefert das Ergebnis, sobald sie fertig ist, sonst „noch nicht fertig“ mit Fortschritt (x von y
 *     Seiten). Ein eigenes Status-Werkzeug gibt es nicht.</li>
 * </ul>
 * Legt sich um die Werkzeuge des Bereichs ({@code base}).
 */
public final class AreaAnalysisChatTools implements ChatToolset {

    public static final String STATUS_QUO = "analysis_area_status_quo";
    public static final String READING_LIST = "analysis_area_reading_list";

    static final String CONSENT_TITLE = "Analyse fehlt";
    /** Die zwei Knöpfe der Rückfrage; kein „Immer erlauben“. */
    public static final String INDEX = "Indexieren";
    public static final String NOT_NOW = "Nicht jetzt";

    static final String DECLINED = "Der Benutzer möchte die fehlenden Analysen im Moment nicht erstellen lassen. Das "
            + "ist kein Fehler, sondern seine Entscheidung für jetzt: Rufe das Werkzeug deshalb nicht von dir aus "
            + "erneut auf und antworte ohne diese Analyse. Bittet der Benutzer später darum, rufe es ganz normal "
            + "wieder auf; er wird dann erneut gefragt.";
    static final String STARTED = "Der Benutzer hat zugestimmt: Die Analyse des Bereichs ist angestoßen (%s ohne "
            + "aktuelle Analyse). Sie dauert eine Weile; warte nicht darauf, sondern sage dem Benutzer, dass sie läuft. "
            + "Ruft man dieses Werkzeug später erneut auf, kommt das Ergebnis, sobald sie fertig ist, sonst der "
            + "Fortschritt.";
    static final String RUNNING = "Noch nicht fertig: Die Analyse des Bereichs läuft, %d von %d Seiten sind analysiert "
            + "(%d %%). Das ist kein Fehler; später dasselbe Werkzeug erneut aufrufen.";
    static final String RUNNING_UNKNOWN = "Noch nicht fertig: Die Analyse des Bereichs läuft; wie viele Seiten er hat, "
            + "steht noch nicht fest. Das ist kein Fehler; später dasselbe Werkzeug erneut aufrufen.";
    static final String PARTIAL = "Hinweis: Nur %d von %d Seiten haben eine aktuelle Analyse; die Indexierung lief "
            + "schon, die übrigen ließen sich nicht analysieren. Mit indexieren=true wird der Benutzer erneut gefragt.";
    static final String NOTHING_TO_ANALYZE = "Im gewählten Bereich gibt es keine Seite mit Analyse und keine, die sich "
            + "analysieren ließe.";
    static final String NO_AREA = "Es ist kein Bereich gewählt; die Analysen beziehen sich immer auf den Bereich "
            + "links im Baum.";
    private static final String PAGING = "\"ab\":{\"type\":\"integer\",\"minimum\":0,\"description\":\"Eintrag, ab "
            + "dem die Ausgabe weitergeht\"}";
    private static final String FORCE = "\"indexieren\":{\"type\":\"boolean\",\"description\":\"Fehlende Analysen "
            + "erneut anbieten, auch wenn schon einmal indexiert wurde; nur auf Wunsch des Benutzers\"}";

    /**
     * Bereiche, für die in dieser Sitzung schon indexiert wurde: Fehlt danach noch etwas, ohne dass ein Auftrag läuft
     * (etwa Seiten, die sich nicht laden ließen), kommt das Ergebnis mit Hinweis statt derselben Rückfrage.
     */
    private static final Set<String> INDEXED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Der gewählte Bereich mit seinen Analysen; alles außer {@link #label()} nie auf dem EDT. */
    public interface Area {

        /** Kennung des Bereichs, gleich für dieselbe Auswahl. */
        String key();

        /** Der Bereich in Worten, für die Rückfrage. */
        String label();

        /** Die Abdeckung durch Aussagen-Analysen, mit dem eingestellten Analysator. */
        StatementAnalysisJobs.Coverage coverage();

        /** Ob gerade eine Aussagenanalyse im Bereich läuft oder wartet. */
        boolean indexing();

        /** Startet die Aussagenanalyse für den ganzen Bereich. */
        void index();

        StatusQuoView statusQuo(BooleanSupplier cancelled);

        ReadingList readingList(String topic, BooleanSupplier cancelled);

        /** Der Wortlaut zu den Einträgen, je statementId. */
        Map<String, SentenceText> sentences(List<StatusQuoEntry> entries);

        /**
         * Gibt die Seite für die KI frei, bevor etwas aus ihr an das Modell geht, und nennt ihren Titel; leer, wenn
         * sie nicht freigegeben werden kann (dann geht nichts von ihr hinaus).
         */
        Optional<String> deliver(PageKey page);
    }

    /** Die Rückfrage im Verlauf des Chats; wartet auf den Klick. */
    public interface Consent {

        /**
         * @return {@code true} für „Indexieren“, {@code false} für „Nicht jetzt“
         * @throws CancellationException wenn die Antwort gestoppt wurde oder der Chat nicht mehr offen ist
         */
        boolean index(String title, String description);
    }

    private final ChatToolset base;
    private final Area area;
    private final Consent consent;
    private volatile boolean cancelled;

    /**
     * @param base    die Werkzeuge des Bereichs; {@code null} ohne
     * @param area    der gewählte Bereich; {@code null}, wenn keiner gewählt ist
     * @param consent die Rückfrage im Chat
     */
    public AreaAnalysisChatTools(ChatToolset base, Area area, Consent consent) {
        this.base = base;
        this.area = area;
        this.consent = Objects.requireNonNull(consent, "consent");
    }

    @Override
    public List<AiChat.Tool> definitions() {
        List<AiChat.Tool> tools = new ArrayList<>(base == null ? List.of() : base.definitions());
        tools.addAll(definitionsOwn());
        return List.copyOf(tools);
    }

    static List<AiChat.Tool> definitionsOwn() {
        return List.of(
                new AiChat.Tool(STATUS_QUO, "Status quo des gewählten Bereichs: alle Aussagen der Seiten (wer muss, "
                        + "soll, kann was) mit ihrem Stand (gilt, geplant, unklar, überholt), Satz und Seite, wie im "
                        + "Reiter „Stand“. Fehlen Analysen, fragt das Werkzeug den Benutzer, ob indexiert werden soll.",
                        "{\"type\":\"object\",\"properties\":{" + PAGING + "," + FORCE + "}}"),
                new AiChat.Tool(READING_LIST, "Leseempfehlung des gewählten Bereichs: Seiten mit Punktzahl und deren "
                        + "Gründen (geltende Aussagen, häufige Begriffe, Erwähnungen des Themas, jüngste Änderungen); "
                        + "mit thema nur Seiten, die es erwähnen. Fehlen Analysen, fragt das Werkzeug den Benutzer.",
                        "{\"type\":\"object\",\"properties\":{\"thema\":{\"type\":\"string\",\"description\":"
                                + "\"Begriff; leer für den ganzen Bereich\"}," + PAGING + "," + FORCE + "}}"));
    }

    private static boolean own(String name) {
        return STATUS_QUO.equals(name) || READING_LIST.equals(name);
    }

    @Override
    public String describe(AiChat.ToolCall call) {
        if (!own(call.name())) {
            return base == null ? "Werkzeug" : base.describe(call);
        }
        return STATUS_QUO.equals(call.name()) ? "Liest den Status quo des Bereichs"
                : "Liest die Leseempfehlung des Bereichs";
    }

    @Override
    public String run(AiChat.ToolCall call) {
        if (!own(call.name())) {
            return base == null ? "Unbekanntes Werkzeug." : base.run(call);
        }
        if (area == null) {
            return NO_AREA;
        }
        var arguments = DeckChatTools.arguments(call);
        int from = Math.max(0, arguments.path("ab").asInt(0));
        try {
            StatementAnalysisJobs.Coverage coverage = area.coverage();
            int missing = coverage.stale() + coverage.toLoad();
            int analysable = coverage.current() + missing;
            String note = "";
            boolean force = arguments.path("indexieren").asBoolean(false);
            if (coverage.pages() == 0) {
                // Der Katalog kennt noch keine Seite des Bereichs (etwa ein Ordner, den nur die Navigation kennt):
                // indexieren kann ihn trotzdem erschließen.
                if (area.indexing()) {
                    return RUNNING_UNKNOWN;
                }
                if (force || !INDEXED.contains(area.key())) {
                    return ask(0, 0);
                }
                return NOTHING_TO_ANALYZE;
            }
            if (missing > 0) {
                if (area.indexing()) {
                    return RUNNING.formatted(coverage.current(), analysable,
                            Math.round(100.0 * coverage.current() / analysable));
                }
                if (force || !INDEXED.contains(area.key())) {
                    return ask(missing, analysable);
                }
                note = PARTIAL.formatted(coverage.current(), analysable) + "\n";
            } else if (coverage.current() == 0) {
                return NOTHING_TO_ANALYZE;
            }
            String text = STATUS_QUO.equals(call.name()) ? statusQuo(from)
                    : readingList(arguments.path("thema").asString("").strip(), from);
            return note + text;
        } catch (CancellationException e) {
            return "Abgebrochen.";
        }
    }

    /** Die Rückfrage „Indexieren / Nicht jetzt“ und was die KI danach erfährt. */
    private String ask(int missing, int analysable) {
        String pages = analysable == 0 ? "alle Seiten" : count(missing);
        String description = "Die KI möchte die Analysen des Bereichs lesen (" + area.label() + "). "
                + (analysable == 0 ? "Der Bereich ist noch nicht analysiert." : "Für " + pages + " von " + analysable
                + " gibt es noch keine aktuelle Aussagen-Analyse.") + " Jetzt indexieren? Die Analyse läuft als "
                + "Auftrag weiter, Fortschritt und Abbruch unter Aufträge.";
        if (!consent.index(CONSENT_TITLE, description)) {
            return DECLINED;
        }
        try {
            area.index();
        } catch (AnalyzerUnavailableException e) {
            return "Der Benutzer hat zugestimmt, aber es ist kein Analysator eingerichtet (" + e.reason() + "). Sage "
                    + "ihm, dass unter Einstellungen › KI-Dienst › Modelle das Aussagen-Modell fehlt.";
        }
        INDEXED.add(area.key());
        return STARTED.formatted(pages);
    }

    private static String count(int pages) {
        return pages == 1 ? "1 Seite" : pages + " Seiten";
    }

    // ---- Status quo ----------------------------------------------------------------------------------------------

    private String statusQuo(int from) {
        StatusQuoView view = area.statusQuo(() -> cancelled);
        List<StatusQuoEntry> entries = view.entries();
        if (entries.isEmpty()) {
            return "Die Analysen des Bereichs enthalten keine Aussagen.";
        }
        StringBuilder head = new StringBuilder("Status quo des Bereichs: ").append(entries.size())
                .append(entries.size() == 1 ? " Aussage" : " Aussagen");
        List<String> counts = new ArrayList<>();
        for (Standing standing : Standing.values()) {
            Integer number = view.counts().get(standing);
            if (number != null && number > 0) {
                counts.add(number + " " + word(standing));
            }
        }
        if (!counts.isEmpty()) {
            head.append(" (").append(String.join(", ", counts)).append(')');
        }
        head.append(". Statische Auswertung der gespeicherten Analysen; vor dem Zitieren die Seite lesen.\n");
        int room = ChatRoom.chars();
        if (room == 0) {
            return ChatRoom.FULL;
        }
        StringBuilder out = new StringBuilder(head);
        Map<PageKey, Optional<String>> delivered = new HashMap<>();
        int index = Math.min(from, entries.size());
        int withheld = 0;
        for (; index < entries.size(); index++) {
            if (cancelled) {
                throw new CancellationException();
            }
            StatusQuoEntry entry = entries.get(index);
            PageKey key = key(entry.page());
            Optional<String> title = delivered.computeIfAbsent(key, area::deliver);
            if (title.isEmpty()) {
                withheld++;
                continue;
            }
            SentenceText sentence = area.sentences(List.of(entry)).get(entry.statement().id());
            String line = "- " + (index + 1) + ". [" + word(entry.standing().standing()) + "] "
                    + statement(entry, sentence) + " (Seite " + ChatTools.ref(key) + " „" + oneLine(title.get())
                    + "“)\n";
            if (room != ChatRoom.UNLIMITED && out.length() + line.length() > room && out.length() > head.length()) {
                break;
            }
            out.append(line);
        }
        if (withheld > 0) {
            out.append("(").append(withheld).append(" Aussagen von Seiten, die nicht für die KI freigegeben werden "
                    + "konnten, sind ausgelassen)\n");
        }
        if (index < entries.size()) {
            out.append("… weiter mit ab=").append(index).append('\n');
        }
        return out.toString().stripTrailing();
    }

    private static String statement(StatusQuoEntry entry, SentenceText sentence) {
        StringBuilder b = new StringBuilder();
        String text = sentence == null ? null : sentence.original() != null ? sentence.original()
                : sentence.simplified();
        if (text != null && !text.isBlank()) {
            b.append('„').append(oneLine(text)).append('“');
        }
        String predicate = oneLine(entry.statement().predicateText());
        if (!predicate.isEmpty()) {
            b.append(b.isEmpty() ? "" : " – ").append("Aussage: ");
            if (entry.subject() != null && !entry.subject().isBlank()) {
                b.append(oneLine(entry.subject())).append(' ');
            }
            b.append(predicate);
        }
        if (entry.uncertain()) {
            b.append(" (unsicher)");
        }
        if (entry.analysisStale()) {
            b.append(" (Analyse veraltet)");
        }
        return b.toString();
    }

    static String word(Standing standing) {
        return switch (standing) {
            case GILT -> "gilt";
            case GEPLANT -> "geplant";
            case UNKLAR -> "unklar";
            case UEBERHOLT -> "überholt";
        };
    }

    // ---- Leseempfehlung ------------------------------------------------------------------------------------------

    private String readingList(String topic, int from) {
        ReadingList list = area.readingList(topic.isEmpty() ? null : topic, () -> cancelled);
        StringBuilder head = new StringBuilder("Leseempfehlung des Bereichs");
        if (list.topic() != null) {
            head.append(" zum Thema „").append(oneLine(list.topic())).append('“');
        }
        head.append(": ").append(count(list.pages().size()));
        if (list.pages().isEmpty()) {
            return head.append('.').toString();
        }
        int room = ChatRoom.chars();
        if (room == 0) {
            return ChatRoom.FULL;
        }
        // Die häufigsten Begriffe stammen aus allen analysierten Seiten; genannt werden nur die, die auf einer hier
        // freigegebenen und gezeigten Seite vorkommen, sonst ginge Inhalt nicht freigegebener Seiten hinaus.
        java.util.Set<String> shownTerms = new java.util.LinkedHashSet<>();
        StringBuilder out = new StringBuilder();
        int index = Math.min(from, list.pages().size());
        int withheld = 0;
        for (; index < list.pages().size(); index++) {
            ReadingList.Recommendation page = list.pages().get(index);
            PageKey key = key(page.page());
            Optional<String> title = area.deliver(key);
            if (title.isEmpty()) {
                withheld++;
                continue;
            }
            List<String> parts = new ArrayList<>();
            for (ReadingList.Part part : page.parts()) {
                parts.add(reason(part) + " " + (part.points() > 0 ? "+" : "") + part.points());
            }
            String line = (index + 1) + ". " + ChatTools.ref(key) + " „" + oneLine(title.get()) + "“ – " + page.score()
                    + " Punkte" + (parts.isEmpty() ? "" : " (" + String.join("; ", parts) + ")") + "\n";
            if (room != ChatRoom.UNLIMITED && head.length() + out.length() + line.length() > room
                    && !out.isEmpty()) {
                break;
            }
            out.append(line);
            page.parts().forEach(part -> shownTerms.addAll(part.terms()));
        }
        List<String> terms = list.topTerms().stream().filter(shownTerms::contains).toList();
        if (!terms.isEmpty()) {
            head.append("; häufigste Begriffe: ").append(String.join(", ", terms));
        }
        head.append(".\n");
        out.insert(0, head);
        if (withheld > 0) {
            out.append("(").append(count(withheld)).append(" ohne KI-Freigabe ausgelassen)\n");
        }
        if (index < list.pages().size()) {
            out.append("… weiter mit ab=").append(index).append('\n');
        }
        return out.toString().stripTrailing();
    }

    private static String reason(ReadingList.Part part) {
        String terms = part.terms().isEmpty() ? "" : " (" + String.join(", ", part.terms()) + ")";
        return switch (part.reason()) {
            case CURRENT_STATEMENTS -> part.count() + " geltende Aussagen";
            case OUTDATED_STATEMENTS -> part.count() + " überholte Aussagen";
            case TOP_TERMS -> part.count() + " häufige Begriffe" + terms;
            case TOPIC_MENTIONS -> part.count() + " Erwähnungen des Themas";
            case RECENT_CHANGE -> "kürzlich geändert";
            case PAGE_OUTDATED -> "Seite überholt";
            case PAGE_DRAFT -> "Entwurf";
            case STALE_ANALYSIS -> "Analyse veraltet";
        };
    }

    private static PageKey key(KnowledgeGraph.PageRef page) {
        return page.key();
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }

    /** Für Tests: vergisst, wo schon indexiert wurde. */
    static void forgetIndexed() {
        INDEXED.clear();
    }

    @Override
    public String viewContext() {
        return base == null ? "" : base.viewContext();
    }

    @Override
    public String viewIdentity() {
        return base == null ? "" : base.viewIdentity();
    }

    @Override
    public void modelSelected(String model) {
        if (base != null) {
            base.modelSelected(model);
        }
    }

    @Override
    public void cancel() {
        cancelled = true;
        if (base != null) {
            base.cancel();
        }
    }

    @Override
    public void questionEnded() {
        if (base != null) {
            base.questionEnded();
        }
    }
}
