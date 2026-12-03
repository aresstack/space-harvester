package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;
import com.aresstack.spaceharvester.deck.betaview.BetaViewResearch;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSession;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.FilterPatterns;
import com.aresstack.spaceharvester.deck.betaview.InfoLine;
import com.aresstack.spaceharvester.deck.betaview.ResultTable;
import com.aresstack.spaceharvester.deck.betaview.SavedSearch;
import com.aresstack.spaceharvester.deck.betaview.SearchFilter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/**
 * Die Werkzeuge des Bereichs BetaView (ADR 0054): einen Überblick über Filter und gespeicherte Suchen holen, suchen,
 * Treffer gruppieren, eine Liste seitenweise lesen und im Dokument suchen. Nur lesen, technisch gesperrt: Alles läuft
 * über {@link BetaViewResearch}, die keine schreibende Aktion anbietet. Das Modell sieht nie Servernummern, nur
 * Kennungen ({@code S1}, {@code S1-7}).
 *
 * <p>Gilt nur, solange der Benutzer es für diese Verbindung erlaubt (Häkchen im BetaView-Bereich, bei jedem Aufruf
 * geprüft) und die beim Senden gewählte Sitzung noch gewählt und angemeldet ist. Am Ende der Frage schließt die
 * Recherche ihren eigenen Reiter ({@link #questionEnded()}).
 */
public final class BetaViewChatTools implements ChatToolset {

    public static final String OVERVIEW = "betaview_ueberblick";
    public static final String SEARCH = "betaview_suchen";
    public static final String GROUP = "betaview_gruppieren";
    public static final String READ = "betaview_liste_lesen";
    public static final String FIND = "betaview_in_liste_suchen";

    static final String NOT_ALLOWED = "Der Benutzer hat dem Chat das Suchen und Lesen in BetaView für diese Verbindung "
            + "nicht erlaubt (Häkchen „Der Chat darf in BetaView suchen und Listen lesen“ im BetaView-Bereich). Sag "
            + "ihm das; ohne Häkchen siehst du nur die Ansicht.";
    static final String NOT_CONNECTED = "Die beim Senden gewählte BetaView-Sitzung ist nicht mehr gewählt oder nicht "
            + "mehr angemeldet. Der Benutzer soll sie wählen bzw. neu anmelden und die Frage neu stellen.";

    private final BetaViewSession session;
    private final Supplier<BetaViewSession> active;
    private final BooleanSupplier allowed;
    private final BetaViewResearch research;
    private final String favorite;
    private final String locale;
    private final String defaults;

    /**
     * @param session  die beim Senden gewählte, angemeldete Sitzung
     * @param active   welche Sitzung gerade gewählt ist
     * @param allowed  ob das Häkchen für diese Verbindung gesetzt ist, bei jedem Aufruf gelesen
     * @param favorite Favorit (Auswahlmaske) der Suche, wenn das Modell keinen nennt
     * @param locale   Sprache der Suche
     * @param defaults die Vorgaben der Suchmaske in Worten, für den Überblick
     */
    public BetaViewChatTools(BetaViewSession session, Supplier<BetaViewSession> active, BooleanSupplier allowed,
                             String favorite, String locale, String defaults) {
        this.session = Objects.requireNonNull(session, "session");
        this.active = active == null ? () -> session : active;
        this.allowed = allowed == null ? () -> false : allowed;
        this.research = new BetaViewResearch(session);
        this.favorite = favorite == null ? "" : favorite.strip();
        this.locale = locale == null || locale.isBlank() ? FilterPatterns.DEFAULT_LOCALE : locale.strip();
        this.defaults = defaults == null ? "" : defaults;
    }

    /** Die Regeln für die Systemnachricht. */
    public static List<String> rules() {
        return List.of(
                "Rufe vor der ersten Suche " + OVERVIEW + " auf: Dort stehen die Filterfelder dieser Installation mit "
                        + "Bedeutung, die gespeicherten Suchen und die Vorgaben.",
                "Mit " + SEARCH + " suchst du Listen (Zeitraum, Form, Report, Jobname, Empfänger …; * ist Platzhalter). "
                        + "Viele Treffer sind meist gleichartige Listen desselben Typs; die Ausgabe verdichtet sie je "
                        + "Listentyp mit Anzahl, Zeitraum, Empfängern und einem Beispieltreffer. Lies je Listentyp das "
                        + "Beispiel, nicht alle Exemplare. Mit " + GROUP + " verdichtest du nach anderen Spalten.",
                "Mit " + READ + " liest du eine Seite einer Liste über ihre Trefferkennung (etwa S1-3); die erste Seite "
                        + "bringt die Eigenschaften (Empfänger, Herkunft) mit. Mit " + FIND + " suchst du einen "
                        + "Begriff im Dokument.",
                "Nenne in der Antwort, auf welche Trefferkennungen, Listen und Seiten du dich stützt, und sag ehrlich, "
                        + "wenn eine Trefferliste unvollständig sein kann.");
    }

    @Override
    public List<AiChat.Tool> definitions() {
        String filterFields = "\"form\":{\"type\":\"string\",\"description\":\"FORM, etwa APZF; * = alle\"},"
                + "\"extension\":{\"type\":\"string\",\"description\":\"EXTENSION; * = alle\"},"
                + "\"report\":{\"type\":\"string\",\"description\":\"REPORT; * als Platzhalter\"},"
                + "\"jobname\":{\"type\":\"string\",\"description\":\"JOBNAME; * als Platzhalter\"},"
                + "\"ordner\":{\"type\":\"string\",\"description\":\"FOLDER\"},"
                + "\"reiter\":{\"type\":\"string\",\"description\":\"TAB (Fach)\"},"
                + "\"titel\":{\"type\":\"string\",\"description\":\"Teil des Titels\"},"
                + "\"empfaenger\":{\"type\":\"string\",\"description\":\"RECI (Empfänger); * als Platzhalter\"},"
                + "\"favorit\":{\"type\":\"string\",\"description\":\"Favorit (Auswahlmaske); ohne Angabe die Vorgabe\"},"
                + "\"zeitraum\":{\"type\":\"string\",\"enum\":[\"heute\",\"gestern\",\"letzte_7_tage\",\"tage\","
                + "\"datum\"],\"description\":\"tage = die letzten <tage> Tage, datum = von bis\"},"
                + "\"tage\":{\"type\":\"integer\"},"
                + "\"von\":{\"type\":\"string\",\"description\":\"TT.MM.JJJJ\"},"
                + "\"bis\":{\"type\":\"string\",\"description\":\"TT.MM.JJJJ\"},"
                + "\"status\":{\"type\":\"object\",\"description\":\"Statusfelder wie im Überblick; leer = alle\","
                + "\"properties\":{\"online\":{\"type\":\"string\"},\"notiz\":{\"type\":\"string\"},"
                + "\"gelesen\":{\"type\":\"string\"},\"archiv\":{\"type\":\"string\"},"
                + "\"verarbeitung\":{\"type\":\"string\"},\"loeschen\":{\"type\":\"string\"},"
                + "\"listenstatus\":{\"type\":\"string\"},\"reload\":{\"type\":\"string\"}}},";
        return List.of(
                new AiChat.Tool(OVERVIEW, "Überblick über BetaView: Verbindung, gespeicherte Suchen, alle Filterfelder "
                        + "mit Bedeutung und erlaubten Werten, Zeiträume, Vorgaben und bekannte Grenzen. Vor der ersten "
                        + "Suche aufrufen.", "{\"type\":\"object\",\"properties\":{}}"),
                new AiChat.Tool(SEARCH, "Sucht Listen im BetaView-Archiv nach Filter oder führt eine gespeicherte Suche "
                        + "aus. Viele Treffer sind meist gleichartige Listen: Die Ausgabe verdichtet sie je Listentyp (Anzahl, "
                        + "Zeitraum, Empfänger, ein Beispieltreffer wie S1-3) und nennt den angewandten Filter und wie "
                        + "viele Treffer gelesen wurden. Mit zeilen=true kommen die einzelnen Zeilen; "
                        + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{" + filterFields
                                + "\"gespeicherte_suche\":{\"type\":\"string\",\"description\":\"Name einer gespeicherten "
                                + "Suche statt Filter\"},"
                                + "\"zeilen\":{\"type\":\"boolean\",\"description\":\"einzelne Trefferzeilen statt "
                                + "verdichtet, Vorgabe false\"},"
                                + "\"ab\":{\"type\":\"integer\",\"description\":\"ab dieser Gruppe bzw. Zeile, "
                                + "Vorgabe 1\"}}}"),
                new AiChat.Tool(GROUP, "Verdichtet eine Trefferliste neu nach anderen Spalten (etwa nur Empfänger "
                        + "oder Jobname); ohne Spalten nach denen, die den Listentyp tragen: je Gruppe Anzahl, frühester und spätester Zeitstempel, "
                        + "Empfänger und ein Beispieltreffer zum Lesen; " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"suche\":{\"type\":\"string\",\"description\":\"Kennung der Suche, etwa S1\"},"
                                + "\"spalten\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}},"
                                + "\"ab\":{\"type\":\"integer\",\"description\":\"ab dieser Gruppe, Vorgabe 1\"}},"
                                + "\"required\":[\"suche\"]}"),
                new AiChat.Tool(READ, "Liest eine Seite einer Liste über ihre Trefferkennung: Titel, Seitenzahl, Text "
                        + "der Seite, auf Seite 1 dazu die Eigenschaften (Empfänger, Herkunft). Eine Seite kommt ganz "
                        + "oder gar nicht.",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"treffer\":{\"type\":\"string\",\"description\":\"Trefferkennung, etwa S1-3\"},"
                                + "\"seite\":{\"type\":\"integer\",\"description\":\"ab 1, Vorgabe 1\"}},"
                                + "\"required\":[\"treffer\"]}"),
                new AiChat.Tool(FIND, "Sucht einen Begriff im Dokument eines Treffers (Textsuche des Servers) und "
                        + "liefert die Fundstellen; " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"treffer\":{\"type\":\"string\",\"description\":\"Trefferkennung, etwa S1-3\"},"
                                + "\"begriff\":{\"type\":\"string\"},"
                                + "\"ab\":{\"type\":\"integer\"}},\"required\":[\"treffer\",\"begriff\"]}"));
    }

    @Override
    public String describe(AiChat.ToolCall call) {
        JsonNode arguments = DeckChatTools.arguments(call);
        return switch (call.name()) {
            case OVERVIEW -> "BetaView: holt den Überblick";
            case SEARCH -> {
                String saved = text(arguments, "gespeicherte_suche");
                yield saved.isEmpty() ? "BetaView: sucht Listen" + brief(arguments)
                        : "BetaView: führt die gespeicherte Suche „" + saved + "“ aus";
            }
            case GROUP -> "BetaView: gruppiert die Treffer von " + text(arguments, "suche");
            case READ -> "BetaView: liest " + titled(text(arguments, "treffer")) + ", Seite "
                    + Math.max(1, arguments.path("seite").asInt(1));
            case FIND -> "BetaView: sucht „" + text(arguments, "begriff") + "“ in " + titled(text(arguments, "treffer"));
            default -> "Werkzeug";
        };
    }

    @Override
    public String run(AiChat.ToolCall call) {
        if (!allowed.getAsBoolean()) {
            return NOT_ALLOWED;
        }
        if (active.get() != session || session.state() != ConnectionState.CONNECTED) {
            return NOT_CONNECTED;
        }
        JsonNode arguments = DeckChatTools.arguments(call);
        try {
            return switch (call.name()) {
                case OVERVIEW -> overview();
                case SEARCH -> search(arguments);
                case GROUP -> group(arguments);
                case READ -> read(arguments);
                case FIND -> find(arguments);
                default -> "Unbekanntes Werkzeug.";
            };
        } catch (IOException | IllegalArgumentException e) {
            return "BetaView: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    @Override
    public void cancel() {
        research.cancel();
    }

    @Override
    public void questionEnded() {
        research.questionEnded();
    }

    // ---- Werkzeuge ----

    private String overview() throws IOException {
        ToolProgress.report("BetaView: liest die gespeicherten Suchen …");
        BetaViewResearch.Overview overview = research.overview();
        StringBuilder b = new StringBuilder("BetaView-Verbindung: ").append(overview.connection()).append('\n');
        b.append("\nGespeicherte Suchen (").append(overview.savedSearches().size()).append("):\n");
        if (overview.savedSearches().isEmpty()) {
            b.append("(keine)\n");
        }
        for (SavedSearch saved : overview.savedSearches()) {
            b.append("- ").append(saved).append('\n');
        }
        b.append("\nVorgaben der Suchmaske: ").append(defaults.isEmpty() ? "Favorit " + favorite : defaults)
                .append('\n');
        b.append("\nFilterfelder (leer oder * = keine Einschränkung, * auch als Platzhalter in Teilen):\n");
        options(b, "form (FORM)", FilterPatterns.FORMS);
        options(b, "extension (EXTENSION)", FilterPatterns.EXTENSION_CONSTANTS);
        options(b, "report (REPORT), Präfixe", FilterPatterns.REPORT_PREFIXES);
        options(b, "report BA-Listen", FilterPatterns.BA_LISTS);
        options(b, "report K-Listen", FilterPatterns.K_LISTS);
        options(b, "report K-Typen", FilterPatterns.K_TYPES);
        options(b, "jobname (JOBNAME)", FilterPatterns.JOB_NAMES);
        b.append("- ordner (FOLDER), reiter (TAB, Fach), empfaenger (RECI): * oder freier Wert\n");
        b.append("- titel: Teil des Titels\n");
        b.append("- status: online, notiz, gelesen, archiv, loeschen, reload je JA oder NEIN; verarbeitung LIST oder "
                + "REPORT; listenstatus H, C, N oder T; leer = alle\n");
        b.append("\nZeiträume: heute, gestern, letzte_7_tage, tage (die letzten <tage> Tage), datum (von bis, "
                + "TT.MM.JJJJ).\n");
        b.append("\nBekannte Grenzen: Ob eine Ergebnisseite alle Treffer zeigt, ist nicht belegt; Blättern gibt es "
                + "nicht. Jede Trefferausgabe sagt, wie viele Zeilen gelesen wurden und ob die Seite auf weitere Treffer "
                + "deutet. Bei vielen Treffern hilft ein engerer Zeitraum. Ob andere Favoriten andere Felder haben, "
                + "ist ebenfalls nicht belegt.\n");
        return page("Überblick", b.toString(), 0);
    }

    private static void options(StringBuilder b, String field, List<FilterPatterns.Option> options) {
        b.append("- ").append(field).append(": ");
        List<String> labels = new ArrayList<>();
        for (FilterPatterns.Option option : options) {
            if (!FilterPatterns.CUSTOM.equals(option.value())) {
                labels.add(option.label());
            }
        }
        b.append(String.join("; ", labels)).append("; sonst freier Wert\n");
    }

    private String search(JsonNode arguments) throws IOException {
        String saved = text(arguments, "gespeicherte_suche");
        BetaViewResearch.Search found;
        String applied;
        if (!saved.isEmpty()) {
            ToolProgress.report("BetaView: führt „" + saved + "“ aus …");
            found = research.runSaved(saved);
            applied = "gespeicherte Suche „" + saved + "“";
        } else {
            SearchFilter filter = filter(arguments);
            applied = describe(filter);
            ToolProgress.report("BetaView: sucht " + applied + " …");
            found = research.search(filter);
        }
        int from = Math.max(1, arguments.path("ab").asInt(1));
        if (arguments.path("zeilen").asBoolean(false) || found.table().rows().isEmpty()) {
            return hits(found, applied, from);
        }
        // Viele Treffer sind in der Regel gleichartige Listen desselben Typs (Angelo, 04.12.2026): verdichtet je
        // Listentyp statt Zeile für Zeile. Einzelne Zeilen nur auf Wunsch (zeilen=true).
        try {
            return grouped(research.group(found.id(), List.of()), applied, from);
        } catch (IOException noTypeColumn) {
            return hits(found, applied, from);
        }
    }

    /** Die Trefferliste ab Zeile {@code from}, ganze Zeilen, so viele, wie Platz ist. */
    static String hits(BetaViewResearch.Search found, String applied, int from) {
        ResultTable table = found.table();
        StringBuilder head = new StringBuilder("Suche ").append(found.id()).append(" · Filter: ").append(applied)
                .append('\n');
        head.append("Gelesen: ").append(table.rows().size()).append(table.rows().size() == 1 ? " Zeile" : " Zeilen")
                .append(" der Ergebnisseite.\n");
        head.append(completeness(table)).append('\n');
        if (table.rows().isEmpty()) {
            return head.append("Keine Treffer.").toString();
        }
        head.append("Spalten: Kennung | ").append(String.join(" | ", table.columns())).append('\n');
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < table.rows().size(); i++) {
            ResultTable.Row row = table.rows().get(i);
            lines.add(found.hitId(i + 1) + (row.openable() ? "" : " (nicht lesbar)") + " | "
                    + String.join(" | ", row.cells()));
        }
        return rows(head.toString(), lines, from, "Zeile");
    }

    /** Was die Ergebnisseite über weitere Treffer sagt (ADR 0054, Entscheidung 7). */
    static String completeness(ResultTable table) {
        if (table.hints().isEmpty()) {
            return "Die Ergebnisseite zeigt keinen Hinweis auf weitere Treffer; ob der Server eine Obergrenze hat, ist "
                    + "nicht bekannt.";
        }
        return "Die Ergebnisseite deutet auf weitere Treffer: „" + String.join("“, „", table.hints())
                + "“. Die Liste kann unvollständig sein; ein engerer Zeitraum oder Filter hilft. Blättern gibt es nicht.";
    }

    private String group(JsonNode arguments) throws IOException {
        List<String> columns = new ArrayList<>();
        arguments.path("spalten").forEach(node -> {
            String column = node.asString("").strip();
            if (!column.isEmpty()) {
                columns.add(column);
            }
        });
        return grouped(research.group(text(arguments, "suche"), columns), null,
                Math.max(1, arguments.path("ab").asInt(1)));
    }

    /** Die Gruppen einer Suche, ganze Gruppen ab {@code from}; {@code applied} ist der Filter, wenn frisch gesucht. */
    private String grouped(BetaViewResearch.Grouping grouping, String applied, int from) {
        BetaViewResearch.Search search = research.search(grouping.searchId()).orElseThrow();
        StringBuilder head = new StringBuilder("Suche ").append(grouping.searchId());
        if (applied != null) {
            head.append(" · Filter: ").append(applied);
        }
        head.append("\n").append(grouping.rows()).append(grouping.rows() == 1 ? " Treffer" : " Treffer")
                .append(" gelesen, verdichtet nach ").append(String.join(", ", grouping.columns())).append(" zu ")
                .append(grouping.groups().size()).append(grouping.groups().size() == 1 ? " Gruppe" : " Gruppen")
                .append(". Je Gruppe ein Beispieltreffer zum Lesen mit ").append(READ).append("; einzelne Zeilen mit ")
                .append(SEARCH).append(" und zeilen=true.\n");
        if (!search.table().hints().isEmpty()) {
            head.append(completeness(search.table())).append('\n');
        }
        head.append("Zeitstempel aus Spalte: ").append(grouping.timeColumn().isEmpty() ? "(keine erkannt)"
                : grouping.timeColumn()).append(" · Empfänger aus Spalte: ")
                .append(grouping.recipientColumn().isEmpty() ? "(keine erkannt)" : grouping.recipientColumn())
                .append('\n');
        List<String> lines = new ArrayList<>();
        for (BetaViewResearch.Group group : grouping.groups()) {
            StringBuilder line = new StringBuilder(String.join(" | ", group.key())).append(" · ").append(group.count())
                    .append(group.count() == 1 ? " Liste" : " Listen");
            if (!group.earliest().isEmpty()) {
                line.append(" · ").append(group.earliest()).append(" bis ").append(group.latest());
            }
            if (!group.recipients().isEmpty()) {
                line.append(" · Empfänger: ").append(String.join(", ", group.recipients()));
            }
            line.append(" · Beispiel: ").append(group.exampleHit().isEmpty() ? "(keins lesbar)" : group.exampleHit());
            lines.add(line.toString());
        }
        return rows(head.toString(), lines, from, "Gruppe");
    }

    private String read(JsonNode arguments) throws IOException {
        String hit = text(arguments, "treffer");
        int number = Math.max(1, arguments.path("seite").asInt(1));
        ToolProgress.report("BetaView: liest " + titled(hit) + ", Seite " + number + " …");
        BetaViewResearch.ListPage page = research.read(hit, number);
        StringBuilder head = new StringBuilder("Liste ").append(page.hitId()).append(" „").append(page.title())
                .append("“ · Seite ").append(page.page()).append(" von ").append(page.pageCount()).append('\n');
        if (page.page() == 1) {
            info(head, "Kurzinfo", page.info());
            info(head, "Eigenschaften", page.properties());
        }
        int room = ChatRoom.chars();
        if (room == 0) {
            return ChatRoom.FULL;
        }
        String text = head + "\nText der Seite " + page.page() + ":\n" + page.text();
        if (room == ChatRoom.UNLIMITED || ModelBudget.fit(text, 0, room) >= text.length()) {
            return text;
        }
        // Eine Listenseite geht ganz oder gar nicht an das Modell (ADR 0054, Entscheidung 8), nie gekürzt.
        return head + "\nSeite " + page.page() + " (" + page.text().length() + " Zeichen) passt nicht mehr in den Platz "
                + "der Anfrage und geht darum nicht mit, auch nicht gekürzt. Antworte mit dem bisher Gelesenen oder "
                + "lies weniger andere Seiten.";
    }

    private static void info(StringBuilder b, String title, List<InfoLine> lines) {
        if (lines.isEmpty()) {
            return;
        }
        b.append(title).append(":\n");
        for (InfoLine line : lines) {
            b.append("- ").append(line.label()).append(": ").append(line.value()).append('\n');
        }
    }

    private String find(JsonNode arguments) throws IOException {
        String hit = text(arguments, "treffer");
        String term = text(arguments, "begriff");
        ToolProgress.report("BetaView: sucht „" + term + "“ in " + titled(hit) + " …");
        String found = research.find(hit, term);
        return DeckChatTools.page("Fundstellen von „" + term + "“ in " + hit, found.isBlank() ? "(keine Fundstelle)"
                : found, Math.max(0, arguments.path("ab").asInt(0)));
    }

    // ---- Hilfen ----

    /** Ganze Zeilen ab {@code from} (ab 1), so viele, wie Platz ist; dahinter, wo es weitergeht. */
    static String rows(String head, List<String> lines, int from, String unit) {
        int room = ChatRoom.chars();
        if (room == 0) {
            return ChatRoom.FULL;
        }
        StringBuilder b = new StringBuilder(head);
        int start = Math.min(Math.max(1, from), lines.size() + 1);
        int shown = 0;
        long budget = room == ChatRoom.UNLIMITED ? Long.MAX_VALUE : room;
        long used = ModelBudget.units(b, 0, b.length());
        for (int i = start - 1; i < lines.size(); i++) {
            String line = lines.get(i) + '\n';
            long cost = ModelBudget.units(line, 0, line.length());
            if (shown > 0 && used + cost > budget) {
                break;
            }
            b.append(line);
            used += cost;
            shown++;
        }
        int next = start + shown;
        if (next <= lines.size()) {
            b.append("… weiter mit ab=").append(next).append(" (").append(unit).append(' ').append(next).append(" von ")
                    .append(lines.size()).append(')');
        }
        return b.toString();
    }

    private static String page(String name, String text, int from) {
        return DeckChatTools.page(name, text, from);
    }

    private SearchFilter filter(JsonNode a) {
        String fav = text(a, "favorit");
        JsonNode s = a.path("status");
        SearchFilter.Status status = new SearchFilter.Status(text(s, "online"), text(s, "notiz"), text(s, "gelesen"),
                text(s, "archiv"), text(s, "verarbeitung"), text(s, "loeschen"), text(s, "listenstatus"),
                text(s, "reload"));
        return new SearchFilter(fav.isEmpty() ? favorite : fav, locale, period(a), text(a, "form"),
                text(a, "extension"), text(a, "report"), text(a, "jobname"), text(a, "ordner"), text(a, "reiter"),
                text(a, "titel"), false, text(a, "empfaenger"), status);
    }

    private static SearchFilter.Period period(JsonNode a) {
        String kind = text(a, "zeitraum").toLowerCase(Locale.ROOT);
        String from = text(a, "von");
        String to = text(a, "bis");
        if (kind.isEmpty() && (!from.isEmpty() || !to.isEmpty())) {
            kind = "datum";
        }
        return switch (kind) {
            case "heute" -> new SearchFilter.Period(SearchFilter.Period.Mode.TODAY, 0, null, "", "");
            case "gestern" -> new SearchFilter.Period(SearchFilter.Period.Mode.YESTERDAY, 0, null, "", "");
            case "tage" -> new SearchFilter.Period(SearchFilter.Period.Mode.INDIVIDUAL, a.path("tage").asInt(0),
                    SearchFilter.Period.Unit.DAYS, "", "");
            case "datum" -> new SearchFilter.Period(SearchFilter.Period.Mode.DATE_RANGE, 0, null,
                    from.isEmpty() ? to : from, to.isEmpty() ? from : to);
            default -> SearchFilter.Period.lastSevenDays();
        };
    }

    /** Der angewandte Filter in Worten: Favorit, Zeitraum und jedes eingeschränkte Feld. */
    static String describe(SearchFilter filter) {
        List<String> parts = new ArrayList<>();
        parts.add("Favorit " + filter.favoriteId());
        SearchFilter.Period period = filter.period();
        parts.add("Zeitraum " + switch (period.mode()) {
            case DATE_RANGE -> period.from() + " bis " + period.to();
            case INDIVIDUAL -> "letzte " + period.amount() + " " + period.unit();
            default -> period.mode().toString();
        });
        field(parts, "Form", filter.form());
        field(parts, "Extension", filter.extension());
        field(parts, "Report", filter.report());
        field(parts, "Jobname", filter.jobName());
        field(parts, "Ordner", filter.folder());
        field(parts, "Reiter", filter.tab());
        field(parts, "Empfänger", filter.recipient());
        if (!filter.title().isEmpty()) {
            parts.add("Titel enthält „" + filter.title() + "“");
        }
        SearchFilter.Status s = filter.status();
        for (String[] pair : new String[][] {{"Online", s.online()}, {"Notiz", s.note()}, {"Gelesen", s.read()},
                {"Archiv", s.archive()}, {"Verarbeitung", s.process()}, {"Löschen", s.delete()},
                {"Listenstatus", s.listState()}, {"Reload", s.reload()}}) {
            if (!pair[1].isEmpty()) {
                parts.add(pair[0] + " " + pair[1]);
            }
        }
        return String.join(", ", parts) + " (übrige Felder *)";
    }

    private static void field(List<String> parts, String name, String value) {
        if (!"*".equals(value)) {
            parts.add(name + " " + value);
        }
    }

    /** Kurz die eingeschränkten Felder der Suche für die Werkzeuganzeige. */
    private static String brief(JsonNode a) {
        List<String> parts = new ArrayList<>();
        for (String key : new String[] {"report", "jobname", "form", "empfaenger", "titel", "von", "zeitraum"}) {
            String value = text(a, key);
            if (!value.isEmpty() && !"*".equals(value)) {
                parts.add(value);
            }
        }
        return parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")";
    }

    /** Die Trefferkennung mit dem Titel der Liste, wenn die Suche dieser Frage sie kennt. */
    private String titled(String hit) {
        String id = hit == null ? "" : hit.strip().toUpperCase(Locale.ROOT);
        int dash = id.lastIndexOf('-');
        if (dash <= 0) {
            return id;
        }
        return research.search(id.substring(0, dash)).map(search -> {
            int title = titleColumn(search.table());
            try {
                int row = Integer.parseInt(id.substring(dash + 1));
                if (title >= 0 && row >= 1 && row <= search.table().rows().size()) {
                    return id + " „" + search.table().rows().get(row - 1).cell(title) + "“";
                }
            } catch (NumberFormatException ignored) {
                // nur die Kennung
            }
            return id;
        }).orElse(id);
    }

    private static int titleColumn(ResultTable table) {
        for (int i = 0; i < table.columns().size(); i++) {
            String column = table.columns().get(i).strip().toLowerCase(Locale.ROOT);
            if (column.equals("titel") || column.equals("title")) {
                return i;
            }
        }
        return -1;
    }

    private static String text(JsonNode node, String key) {
        return node == null ? "" : node.path(key).asString("").strip();
    }
}
