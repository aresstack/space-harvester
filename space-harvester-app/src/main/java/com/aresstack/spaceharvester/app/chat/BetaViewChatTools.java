package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;
import com.aresstack.spaceharvester.deck.betaview.BetaViewResearch;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSession;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.FilterPatterns;
import com.aresstack.spaceharvester.deck.betaview.InfoLine;
import com.aresstack.spaceharvester.deck.betaview.ResultTable;
import com.aresstack.spaceharvester.deck.betaview.SavedSearch;
import com.aresstack.spaceharvester.deck.betaview.SearchFilter;
import com.aresstack.spaceharvester.deck.betaview.SelectionMask;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/**
 * Die Werkzeuge des Bereichs BetaView (ADR 0054): einen Überblick über Filter und gespeicherte Suchen holen, einen
 * Ausschnitt des Bestands verdichtet ansehen, eine Liste seitenweise lesen und im Dokument suchen. Damit findet die KI
 * die Listentypen selbst, durch viele kleine Suchen, und führt sie in der Typenliste (ein Dokument-Artefakt über die
 * vorhandenen Dokumentwerkzeuge). Nur lesen, technisch gesperrt: Alles läuft über {@link BetaViewResearch}, die keine
 * schreibende Aktion anbietet. Das Modell sieht nie Servernummern, nur Kennungen ({@code S1}, {@code S1-7}).
 *
 * <p>Gilt, solange die beim Senden gewählte Sitzung noch gewählt und angemeldet ist. Am Ende der Frage schließt die
 * Recherche ihren eigenen Reiter ({@link #questionEnded()}).
 */
public final class BetaViewChatTools implements ChatToolset {

    public static final String OVERVIEW = "betaview_ueberblick";
    public static final String SEARCH = "betaview_suchen";
    public static final String READ = "betaview_liste_lesen";
    public static final String FIND = "betaview_in_liste_suchen";

    /** Der Name des Dokuments, in dem die KI die Listentypen führt. */
    public static final String TYPE_LIST = "BetaView-Typenliste";
    /** Was die Zeilen eines einzelnen Typs nicht enthalten (Architekt 04.12.2026, Lauf mit gpt-oss:20b). */
    static final String GENERATIONS_ONLY = "\nDie Trefferliste zeigt nur Datum, Uhrzeit, Job und Kennung der Generationen, "
            + "nicht ihren Inhalt. Den kennst du erst nach dem Lesen mit " + READ + "; ohne Lesen kannst du "
            + "nichts über Unterschiede sagen.";
    /** Der Abschnitt der Typenliste mit den abgesuchten Ausschnitten. */
    public static final String SEARCHED = "Abgesuchte Ausschnitte";
    static final String NOT_CONNECTED = "Die beim Senden gewählte BetaView-Sitzung ist nicht mehr gewählt oder nicht "
            + "mehr angemeldet. Der Benutzer soll sie wählen bzw. neu anmelden und die Frage neu stellen.";

    private final BetaViewSession session;
    private final Supplier<BetaViewSession> active;
    private final BetaViewResearch research;
    private final String favorite;
    private final String locale;
    private final String defaults;
    /** Die Dokumente des Chats, wenn die Schreibumgebung an ist; für den Hinweis auf die Typenliste im Überblick. */
    private volatile DocumentChatTools documents;
    /**
     * Die Tage des zuletzt nicht ganz gelesenen Zeitraums, die noch nicht einzeln gesucht sind, neueste zuerst. Kleine
     * Modelle hören nach dem ersten Tagesausschnitt auf; die Ausgabe nennt ihnen darum die übrigen Tage.
     */
    private final java.util.LinkedHashSet<java.time.LocalDate> openDays = new java.util.LinkedHashSet<>();
    /**
     * Die Typen aus ganz gelesenen Ausschnitten, deren Beispiel (neueste Generation, Trefferkennung) noch nicht gelesen
     * ist; geschützt über {@link #openDays}. Ohne gelesenes Beispiel fehlen Empfänger und Zweck in der Typenliste.
     */
    private final java.util.LinkedHashMap<String, Example> unreadExamples = new java.util.LinkedHashMap<>();

    /** Das Beispiel eines Typs mit Jobnamen und Zeitpunkt seiner Generationen aus der Verdichtung. */
    private record Example(String hit, List<String> jobs, String when) {
    }
    /** Die schon gelesenen Typen; ein späterer Ausschnitt meldet sie nicht erneut als ungelesen. */
    private final java.util.Set<String> readTypes = new java.util.HashSet<>();

    /**
     * @param session  die beim Senden gewählte, angemeldete Sitzung
     * @param active   welche Sitzung gerade gewählt ist
     * @param favorite Favorit (Auswahlmaske) der Suche, wenn das Modell keinen nennt
     * @param locale   Sprache der Suche
     * @param defaults die Vorgaben der Suchmaske in Worten, für den Überblick
     */
    public BetaViewChatTools(BetaViewSession session, Supplier<BetaViewSession> active, String favorite,
                             String locale, String defaults) {
        this.session = Objects.requireNonNull(session, "session");
        this.active = active == null ? () -> session : active;
        this.research = new BetaViewResearch(session);
        this.favorite = favorite == null ? "" : favorite.strip();
        this.locale = locale == null || locale.isBlank() ? FilterPatterns.DEFAULT_LOCALE : locale.strip();
        this.defaults = defaults == null ? "" : defaults;
    }

    /**
     * Die Regeln für die Systemnachricht, knapp: Sie gehen bei jeder Frage im BetaView-Bereich mit. Das ausführliche
     * Vorgehen aus ADR 0054 steht in der Ausgabe von {@value #OVERVIEW} ({@link #procedure()}), wo es nur bei Bedarf
     * anfällt.
     */
    public static List<String> rules() {
        return List.of(
                "BetaView archiviert die Listen des Mainframes. Ein Listentyp ist Form + Extension + Report; die "
                        + "vielen gleichartigen Treffer sind Generationen desselben Typs. Du liest nur.",
                "Bevor du in BetaView suchst (Listentypen erkunden, Listen finden, vergleichen), rufe " + OVERVIEW
                        + " auf: Er nennt Filter, Zeiträume und das Vorgehen, dem du dann folgst. Nenne in der "
                        + "Antwort die Trefferkennungen und Listen, auf die du dich stützt.",
                "Gibt es im Chat das Dokument „" + TYPE_LIST + "“ (" + DocumentChatTools.LIST + "), lies es zuerst. "
                        + "Fragen nach Tagesablauf, Jobs und Empfängern beantwortest du allein daraus, ohne in BetaView "
                        + "zu suchen: das ganze Dokument lesen (" + DocumentChatTools.READ + " ohne abschnitt), jeden Typ "
                        + "nennen, in derselben Antwort. Für Fragen zu einem Typ (etwa zwei "
                        + "Generationen vergleichen) nimm aus der ganzen Typenliste den Typ, dessen Beispiel zur Frage "
                        + "passt, und suche mit seinen Filterwerten.");
    }

    /** Das ausführliche Vorgehen aus ADR 0054, als Teil der Ausgabe von {@value #OVERVIEW}. */
    static List<String> procedure() {
        return List.of(
                "Eine Abfrage „welche Typen gibt es“ hast du nicht: " + SEARCH + " verdichtet einen Ausschnitt darum "
                        + "nach dem Typ, mit Anzahl der Generationen, Zeitspanne, Jobnamen und der neuesten Generation "
                        + "als Beispiel. Die Typen findest du durch viele kleine Suchen.",
                "Listentypen finden (Stufe 1), in dieser Reihenfolge: (1) Gibt es schon "
                        + "das Dokument „" + TYPE_LIST + "“ (" + DocumentChatTools.LIST + "), es lesen und dort "
                        + "fortsetzen; abgesuchte Ausschnitte nicht wiederholen. (2) Mit einem kleinen Ausschnitt "
                        + "beginnen, nicht mit der ganzen Woche: ein Tag (zeitraum datum, von = bis) oder wenige Stunden "
                        + "(zeitraum letzte, einheit stunden). "
                        + "(3) Nennt der Text der Ergebnisseite mehr Treffer, als gelesen wurden, ist der Ausschnitt "
                        + "nicht ganz gelesen: kleiner schneiden, zuerst über den Zeitraum, dann über Anfangsstücke der "
                        + "Extension mit * (die Spaltenwerte zeigen, welche es gibt), bis jeder Teil ganz gelesen ist. "
                        + "Blättern gibt es nicht. (4) Jede Gruppe der Ausgabe ist ein Typ (Form, Extension, Report). "
                        + "(5) Jeden Typ, der noch nicht in der Typenliste steht, eintragen. (6) Den Ausschnitt unter „"
                        + SEARCHED + "“ vermerken (Filter, gelesen von insgesamt) und den nächsten nehmen, bis der "
                        + "gefragte Zeitraum abgedeckt ist. (7) Danach je Typ sein Beispiel (die neueste Generation) "
                        + "mit " + READ + " lesen und aus den Eigenschaften und dem Text Empfänger und Zweck eintragen; "
                        + "ohne gelesenes Beispiel ist ein Typ nicht fertig. Einen schon gelesenen Typ nicht erneut "
                        + "lesen. (8) Am Ende sagen, welche Ausschnitte abgesucht sind und welche nicht; „alle Typen“ nur "
                        + "für das behaupten, was abgesucht ist. Dass die Typenliste geführt ist, sagst du nur, wenn "
                        + "du sie mit den Dokumentwerkzeugen wirklich angelegt oder geändert hast.",
                "Die Typenliste ist das Dokument „" + TYPE_LIST + "“ (" + DocumentChatTools.CREATE + ", danach "
                        + "abschnittsweise ändern). Je Typ ein Abschnitt, Überschrift form.extension.report (wie am "
                        + "Zeilenanfang der Verdichtung); darin die Filterwerte, mit denen man genau diesen Typ wiederfindet (form, extension, report); ein Beispiel (Titel, Zeitstempel); Job und "
                        + "Uhrzeit der Generationen aus der Verdichtung; nach dem Lesen, was die Liste ist und an wen "
                        + "sie geht (Empfänger). "
                        + "Dazu ein Abschnitt „" + SEARCHED + "“. Hast du keine Dokumentwerkzeuge, ist die "
                        + "Schreibumgebung aus: Gib die Typenliste dann in der Antwort und sag dem Benutzer in einem "
                        + "Satz, dass sie mit dem Schalter „Schreiben“ als Dokument bleibt.",
                "Einen Typ untersuchen (Stufe 2): mit seinen Filterwerten aus der Typenliste gezielt suchen; "
                        + "trifft die Suche nur diesen Typ, zeigt sie seine Generationen einzeln (Datum, Uhrzeit, "
                        + "Kennung), die du liest und vergleichst. Fragen nach Tagesablauf und "
                        + "Fachbereichen beantwortest du aus der Typenliste (Job, Zeitpunkt, Empfänger je Typ), ohne "
                        + "erneut zu suchen.",
                "Mit " + READ + " liest du eine Seite einer Liste über ihre Trefferkennung (etwa S1-3); Seite 1 bringt "
                        + "die Eigenschaften (Empfänger, Herkunft) mit. Mit " + FIND + " suchst du einen Begriff im "
                        + "Dokument. Nenne in der Antwort die Trefferkennungen und Listen, auf die du dich stützt.");
    }

    @Override
    public List<AiChat.Tool> definitions() {
        String filterFields = "\"form\":{\"type\":\"string\",\"description\":\"FORM, etwa APZF; * = alle\"},"
                + "\"extension\":{\"type\":\"string\",\"description\":\"EXTENSION; * = alle\"},"
                + "\"report\":{\"type\":\"string\",\"description\":\"REPORT; * als Platzhalter\"},"
                + "\"jobname\":{\"type\":\"string\",\"description\":\"JOBNAME; * als Platzhalter\"},"
                + "\"ordner\":{\"type\":\"string\",\"description\":\"FOLDER\"},"
                + "\"reiter\":{\"type\":\"string\",\"description\":\"TAB (Fach)\"},"
                + "\"titel\":{\"type\":\"string\",\"description\":\"Teil des Titels; * als Platzhalter\"},"
                + "\"empfaenger\":{\"type\":\"string\",\"description\":\"RECI (Empfänger); * als Platzhalter\"},"
                + "\"favorit\":{\"type\":\"string\",\"description\":\"Favorit (Auswahlmaske); ohne Angabe die Vorgabe\"},"
                + "\"zeitraum\":{\"type\":\"string\",\"description\":\"heute, gestern, letzte_N_tage (auch "
                + "letzte_N_stunden, letzte_N_minuten; N ab 1, etwa letzte_3_tage), letzte (mit anzahl und einheit) "
                + "oder datum (von bis)\"},"
                + "\"anzahl\":{\"type\":\"integer\",\"description\":\"bei zeitraum letzte\"},"
                + "\"einheit\":{\"type\":\"string\",\"enum\":[\"tage\",\"stunden\",\"minuten\"],"
                + "\"description\":\"bei zeitraum letzte, Vorgabe tage\"},"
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
                new AiChat.Tool(SEARCH, "Sieht einen Ausschnitt des BetaView-Archivs an (Filter oder gespeicherte "
                        + "Suche; klein beginnen, etwa ein Tag), verdichtet statt Zeile für Zeile: angewandter Filter und gelesene Zeilen, je Spalte "
                        + "die Werte mit Häufigkeit, die Gruppen gleichartiger Treffer (Anzahl, frühester und spätester "
                        + "Zeitstempel, ein Beispieltreffer wie S1-3) und der Text der Ergebnisseite außerhalb der "
                        + "Tabelle (Trefferzahl, Blättern). verdichten_nach wählt die Spalten der Gruppen; ohne Angabe "
                        + "alle, deren Wert sich nicht in jeder Zeile unterscheidet. Ergibt sich nur eine Gruppe (ein Typ), "
                        + "kommen seine Treffer einzeln; zeilen=true liefert immer die einzelnen Treffer; " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{" + filterFields
                                + "\"gespeicherte_suche\":{\"type\":\"string\",\"description\":\"Name einer gespeicherten "
                                + "Suche statt Filter\"},"
                                + "\"verdichten_nach\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},"
                                + "\"description\":\"Spalten der Gruppen, etwa [\\\"Jobname\\\"]\"},"
                                + "\"zeilen\":{\"type\":\"boolean\",\"description\":\"einzelne Treffer statt "
                                + "verdichtet, Vorgabe false\"},"
                                + "\"ab\":{\"type\":\"integer\",\"description\":\"ab dieser Gruppe bzw. Zeile, "
                                + "Vorgabe 1\"}}}"),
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
            case READ -> "BetaView: liest " + titled(text(arguments, "treffer")) + ", Seite "
                    + Math.max(1, arguments.path("seite").asInt(1));
            case FIND -> "BetaView: sucht „" + text(arguments, "begriff") + "“ in " + titled(text(arguments, "treffer"));
            default -> "Werkzeug";
        };
    }

    @Override
    public String run(AiChat.ToolCall call) {
        if (active.get() != session || session.state() != ConnectionState.CONNECTED) {
            return NOT_CONNECTED;
        }
        JsonNode arguments = DeckChatTools.arguments(call);
        try {
            return switch (call.name()) {
                case OVERVIEW -> overview();
                case SEARCH -> search(arguments);
                case READ -> {
                    String page = read(arguments);
                    exampleRead(text(arguments, "treffer"));
                    String days = openDaysReminder();
                    yield page + (days.isEmpty() ? examplesReminder() : days);
                }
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

    /**
     * Nur wenn das Modell in dieser Frage die Typenliste selbst angelegt oder beschrieben hat (Stufe 1): die offenen
     * Tage, danach die ungelesenen Beispiele. Eine unvollständige Suche über mehrere Tage allein (etwa bei einer
     * gezielten Frage) löst nichts aus.
     */
    @Override
    public String unfinished() {
        DocumentChatTools docs = documents;
        if (docs == null || !docs.wrote(TYPE_LIST)) {
            return "";
        }
        String days = openDaysReminder();
        return (days.isEmpty() ? examplesReminder() : days).strip();
    }

    // ---- Werkzeuge ----

    @Override
    public void documents(DocumentChatTools writing) {
        this.documents = writing;
    }

    private String overview() throws IOException {
        ToolProgress.report("BetaView: liest gespeicherte Suchen und Auswahlmaske …");
        BetaViewResearch.Overview overview = research.overview(favorite);
        DocumentChatTools docs = documents;
        String typeList = docs == null ? null : docs.outlineOf(TYPE_LIST);
        StringBuilder b = new StringBuilder();
        if (typeList != null) {
            // An erster Stelle: Die Typen sind schon erkundet. Wer den Typ zur Frage sucht, findet ihn dort mit seinen
            // Filterwerten, nicht über die Beispielmuster der Installation (die bleiben dann weg).
            b.append("Die Typenliste gibt es schon, Dokument ").append(typeList).append('\n')
                    .append("Der Typ zur Frage steht dort mit Form, Extension, Report und dem Titel seines Beispiels: ")
                    .append("die ganze Liste lesen (").append(DocumentChatTools.READ)
                    .append(" ohne abschnitt) und genau mit diesen Filterwerten suchen.\n\n");
        }
        b.append("BetaView-Verbindung: ").append(overview.connection()).append('\n');
        b.append("\nEin Listentyp ist Form + Extension + Report (eine Liste heißt form.extension.report, ohne Report "
                + "bleibt er leer). Die vielen gleichartigen Treffer sind Generationen desselben Typs (Datum, "
                + "Uhrzeit); die Trefferliste steht neueste zuerst.\n");
        b.append("\nVorgehen:\n");
        for (String step : procedure()) {
            b.append("- ").append(step).append('\n');
        }
        b.append("\nGespeicherte Suchen (").append(overview.savedSearches().size()).append("):\n");
        if (overview.savedSearches().isEmpty()) {
            b.append("(keine)\n");
        }
        for (SavedSearch saved : overview.savedSearches()) {
            b.append("- ").append(saved).append('\n');
        }
        b.append("\nVorgaben der Suchmaske: ").append(defaults.isEmpty() ? "Favorit " + favorite : defaults)
                .append('\n');
        b.append("\nAuswahlmaske des Favoriten ").append(favorite).append(", wie der Server sie zeigt:\n");
        if (overview.mask() == null) {
            b.append("(nicht lesbar: ").append(overview.maskError()).append(")\n");
        } else if (overview.mask().fields().isEmpty()) {
            b.append("(keine sichtbaren Felder erkannt)\n");
        } else {
            for (SelectionMask.Field field : overview.mask().fields()) {
                b.append("- ").append(field.name());
                if (!field.label().isEmpty()) {
                    b.append(" „").append(field.label()).append('“');
                }
                List<String> traits = new ArrayList<>();
                if (!"text".equals(field.type())) {
                    traits.add(field.type());
                }
                if (!field.value().isEmpty()) {
                    traits.add("Vorgabe " + field.value());
                }
                if (!traits.isEmpty()) {
                    b.append(" (").append(String.join(", ", traits)).append(')');
                }
                if (!field.options().isEmpty()) {
                    List<String> options = new ArrayList<>();
                    for (SelectionMask.Option option : field.options()) {
                        options.add(option.value().equals(option.label()) || option.label().isEmpty() ? option.value()
                                : option.value() + " = " + option.label());
                    }
                    b.append(": ").append(String.join("; ", options));
                }
                b.append('\n');
            }
        }
        b.append("\nMasken: * steht für beliebig viele Zeichen, % für genau eines, an jeder Stelle eines Werts (etwa "
                + "*A, BK18*, %4711*). Leer oder * heißt keine Einschränkung.\n");
        b.append("\n").append(periodForms()).append('\n');
        if (typeList == null) {
            b.append("\nBekannte Muster dieser Installation (aus der erprobten Suchmaske; weitere Werte kommen vor):\n");
            patterns(b);
        }
        b.append("\nZum Zerschneiden: zuerst über den Zeitraum, dann über Anfangsstücke der Extension (etwa BK*, "
                + "BK18*), auch über Form, Report oder Jobname. Jede Suche sagt, wie viele Zeilen gelesen wurden, und "
                + "gibt den Text der Ergebnisseite außerhalb der Tabelle weiter, wie er ist; Blättern gibt es "
                + "nicht.\n");
        return page("Überblick", b.toString(), 0);
    }

    /** Der ganze Inhalt von {@link FilterPatterns} als Wissen: Werte mit Bedeutung und wie sie aufgebaut sind. */
    static void patterns(StringBuilder b) {
        options(b, "Form", FilterPatterns.FORMS);
        b.append("- Extension, Arten und Aufbau: ");
        List<String> modes = new ArrayList<>();
        for (FilterPatterns.ExtensionMode mode : FilterPatterns.ExtensionMode.values()) {
            if (mode != FilterPatterns.ExtensionMode.CUSTOM) {
                modes.add(mode.toString());
            }
        }
        b.append(String.join("; ", modes)).append('\n');
        options(b, "Extension, feste Werte", FilterPatterns.EXTENSION_CONSTANTS);
        b.append("- Report, Arten und Aufbau: ");
        List<String> reports = new ArrayList<>();
        for (FilterPatterns.ReportMode mode : FilterPatterns.ReportMode.values()) {
            if (mode != FilterPatterns.ReportMode.ANY && mode != FilterPatterns.ReportMode.CUSTOM) {
                reports.add(mode.toString().replaceFirst("^Report: ", ""));
            }
        }
        b.append(String.join("; ", reports)).append(". Aufbau: BA-Liste + Typ (etwa BA001A), K9999BA + K-Liste + "
                + "K-Typ (etwa K9999BA001A), Bewirtschafternummer als %<Nummer>*\n");
        options(b, "Report, Kategorien", FilterPatterns.REPORT_PREFIXES);
        for (FilterPatterns.Option list : FilterPatterns.BA_LISTS) {
            options(b, "Report " + list.label() + ", Typen", FilterPatterns.baTypes(list.value()));
        }
        options(b, "Report K9999, K-Listen", FilterPatterns.K_LISTS);
        options(b, "Report K9999, K-Typen", FilterPatterns.K_TYPES);
        options(b, "Jobname", FilterPatterns.JOB_NAMES);
    }

    private static void options(StringBuilder b, String field, List<FilterPatterns.Option> options) {
        b.append("- ").append(field).append(": ");
        List<String> labels = new ArrayList<>();
        for (FilterPatterns.Option option : options) {
            if (!FilterPatterns.CUSTOM.equals(option.value()) && !"*".equals(option.value())) {
                labels.add(option.label());
            }
        }
        b.append(String.join("; ", labels)).append('\n');
    }

    private String search(JsonNode arguments) throws IOException {
        String saved = text(arguments, "gespeicherte_suche");
        BetaViewResearch.Search found;
        String applied;
        SearchFilter filter = null;
        if (!saved.isEmpty()) {
            ToolProgress.report("BetaView: führt „" + saved + "“ aus …");
            found = research.runSaved(saved);
            applied = "gespeicherte Suche „" + saved + "“";
        } else {
            filter = filter(arguments);
            applied = describe(filter);
            ToolProgress.report("BetaView: sucht " + applied + " …");
            found = research.search(filter);
        }
        int from = Math.max(1, arguments.path("ab").asInt(1));
        if (arguments.path("zeilen").asBoolean(false) || found.table().rows().isEmpty()) {
            return hits(found, applied, from);
        }
        // Viele Treffer sind in der Regel gleichartige Listen desselben Typs (Angelo, 04.12.2026): verdichtet statt
        // Zeile für Zeile, einzelne Treffer nur auf Wunsch (zeilen=true).
        List<String> by = new ArrayList<>();
        arguments.path("verdichten_nach").forEach(node -> {
            String column = node.asString("").strip();
            if (!column.isEmpty()) {
                by.add(column);
            }
        });
        BetaViewResearch.Condensed condensed = research.condense(found.id(), by);
        String open = openDays(filter, condensed);
        noteExamples(condensed);
        String reminder = open.isEmpty() ? examplesReminder() : open;
        if (condensed.groups().size() == 1 && by.isEmpty()) {
            // Genau ein Typ (Stufe 2, Architekt 04.12.2026): nichts zu verdichten, die Treffer sind seine
            // Generationen, und genau die will man einzeln sehen, neueste zuerst.
            return hits(found, applied, from) + GENERATIONS_ONLY + reminder;
        }
        return condensed(condensed, applied, from, filter, !openDayList().isEmpty()) + reminder;
    }

    /**
     * Führt die noch nicht einzeln gesuchten Tage des gefragten Zeitraums nach: Ein nicht ganz gelesener Zeitraum über
     * mehrere Tage legt seine Tage an, jede Suche über genau einen Tag streicht ihn (ist der Tag selbst nicht ganz
     * gelesen, zeigen die Teile oben die Anfangsstücke der Extension).
     */
    /** Die noch offenen Tage, neueste zuerst. */
    private List<java.time.LocalDate> openDayList() {
        synchronized (openDays) {
            return List.copyOf(openDays);
        }
    }

    /** Erinnerung an die offenen Tage für die Ausgaben der übrigen Werkzeuge; leer, wenn keiner offen ist. */
    String openDaysReminder() {
        List<java.time.LocalDate> open = openDayList();
        if (open.isEmpty()) {
            return "";
        }
        java.time.format.DateTimeFormatter format = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");
        return "\nNOCH OFFEN aus dem gefragten Zeitraum (" + open.size() + (open.size() == 1 ? " Tag" : " Tage")
                + "): " + String.join(", ", open.stream().map(day -> day.format(format)).toList())
                + ". Erst den nächsten Tag mit " + SEARCH + " (zeitraum datum, von = bis) suchen und neue Typen "
                + "eintragen; Beispiele lesen und antworten erst, wenn kein Tag mehr offen ist.";
    }

    private String openDays(SearchFilter filter, BetaViewResearch.Condensed condensed) {
        if (filter == null) {
            return "";
        }
        List<java.time.LocalDate> days = days(filter.period());
        boolean incomplete = completeness(condensed.pageText(), condensed.rows()) == Completeness.INCOMPLETE;
        synchronized (openDays) {
            if (days.size() > 1 && incomplete) {
                openDays.clear();
                openDays.addAll(days);
                return "";
            }
            if (days.size() != 1 || !openDays.remove(days.get(0))) {
                return "";
            }
            if (openDays.isEmpty()) {
                return "\nAlle Tage des gefragten Zeitraums sind jetzt einzeln gesucht." + examplesReminder();
            }
        }
        return openDaysReminder();
    }

    /** Merkt sich die Beispiele der Typen eines ganz gelesenen, nach dem Typ verdichteten Ausschnitts. */
    private void noteExamples(BetaViewResearch.Condensed condensed) {
        if (condensed.basis() != BetaViewResearch.Basis.TYPE
                || completeness(condensed.pageText(), condensed.rows()) == Completeness.INCOMPLETE) {
            return;
        }
        synchronized (openDays) {
            for (BetaViewResearch.Group group : condensed.groups()) {
                String type = String.join(".", group.key());
                if (!group.exampleHit().isEmpty() && !readTypes.contains(type)) {
                    unreadExamples.putIfAbsent(type, new Example(group.exampleHit(), group.jobNames(),
                            when(group.earliest(), group.latest())));
                }
            }
        }
    }

    /**
     * Wann die Generationen eines Ausschnitts entstanden: die Uhrzeit oder Uhrzeitspanne, wenn alle am selben Tag
     * liegen (für den Tagesablauf), sonst die ganze Zeitspanne.
     */
    static String when(String earliest, String latest) {
        if (earliest.isEmpty()) {
            return "";
        }
        int space = earliest.indexOf(' ');
        boolean sameDay = space > 0 && latest.indexOf(' ') == space
                && earliest.substring(0, space).equals(latest.substring(0, space));
        if (!sameDay) {
            return earliest.equals(latest) || latest.isEmpty() ? earliest : earliest + " bis " + latest;
        }
        String from = earliest.substring(space + 1);
        String to = latest.substring(space + 1);
        return from.equals(to) ? "Uhrzeit " + from : "Uhrzeit " + from + " bis " + to;
    }

    /** Ein gelesener Treffer erledigt den Typ, dessen Beispiel er ist. */
    private void exampleRead(String hit) {
        synchronized (openDays) {
            unreadExamples.entrySet().removeIf(entry -> {
                if (entry.getValue().hit().equalsIgnoreCase(hit)) {
                    readTypes.add(entry.getKey());
                    return true;
                }
                return false;
            });
        }
    }

    /**
     * Erinnerung an die noch ungelesenen Beispiele, sobald kein Tag mehr offen ist; leer sonst. Kleine Modelle hören
     * nach dem Eintragen der Typen sonst auf, und Empfänger und Zweck fehlen.
     */
    String examplesReminder() {
        synchronized (openDays) {
            if (!openDays.isEmpty() || unreadExamples.isEmpty()) {
                return "";
            }
            List<String> pending = new ArrayList<>();
            unreadExamples.forEach((type, example) -> {
                List<String> about = new ArrayList<>();
                about.add(type);
                if (!example.jobs().isEmpty()) {
                    about.add("Job " + String.join(", ", example.jobs()));
                }
                if (!example.when().isEmpty()) {
                    about.add(example.when());
                }
                pending.add(example.hit() + " (" + String.join(" · ", about) + ")");
            });
            return "\nNOCH ZU LESEN (" + pending.size() + (pending.size() == 1 ? " Beispiel" : " Beispiele")
                    + " für Empfänger und Zweck in der Typenliste): " + String.join("; ", pending) + ". Lies sie "
                    + "jetzt mit " + READ + ", eines nach dem anderen, und ergänze jeweils den Abschnitt des Typs um "
                    + "Empfänger, Zweck, Job und Uhrzeit (wie hier genannt). Empfänger und Zweck nur aus dem "
                    + "gelesenen Beispiel, nie geraten; bis dahin steht dort „noch nicht gelesen“. Erst antworten, "
                    + "wenn keines mehr offen ist.";
        }
    }

    /**
     * Die Teile, in die sich ein womöglich nicht ganz gelesener Ausschnitt schneiden lässt, als fertige Suchen: die
     * einzelnen Tage seines Zeitraums, bei einem Tag oder weniger die Anfangsbuchstaben der gelesenen Extensions.
     * Ob der Ausschnitt ganz gelesen ist, entscheidet das Modell am Text der Ergebnisseite.
     */
    static String slices(SearchFilter filter, BetaViewResearch.Condensed condensed) {
        List<java.time.LocalDate> days = days(filter.period());
        StringBuilder b = new StringBuilder("Teile zum Weitersuchen (jeden einzeln mit ").append(SEARCH)
                .append(", übrige Filter wie eben): ");
        List<String> parts = new ArrayList<>();
        if (days.size() > 1) {
            java.time.format.DateTimeFormatter format = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");
            List<String> dates = days.stream().map(day -> day.format(format)).toList();
            parts.add("je Tag zeitraum datum mit von = bis = " + String.join(", ", dates));
        } else {
            java.util.Set<String> prefixes = new java.util.TreeSet<>();
            condensed.columns().stream().filter(column -> column.name().equalsIgnoreCase("Extension")).findFirst()
                    .ifPresent(column -> column.values().forEach(value -> {
                        if (!value.text().isEmpty()) {
                            prefixes.add(filter.extension().replace("*", "") + value.text().charAt(
                                    Math.min(filter.extension().replace("*", "").length(), value.text().length() - 1))
                                    + "*");
                        }
                    }));
            prefixes.forEach(prefix -> parts.add("extension " + prefix));
            parts.add("weitere Anfangsstücke der Extension, die auf dieser Seite nicht vorkommen");
        }
        return b.append(String.join("; ", parts)).append('.').toString();
    }

    /** Die einzelnen Tage eines Zeitraums, neueste zuerst; ein Tag oder weniger ergibt einen. */
    private static List<java.time.LocalDate> days(SearchFilter.Period period) {
        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDate first;
        java.time.LocalDate last = today;
        switch (period.mode()) {
            case TODAY -> first = today;
            case YESTERDAY -> {
                first = today.minusDays(1);
                last = first;
            }
            case LAST_7_DAYS -> first = today.minusDays(6);
            case INDIVIDUAL -> first = period.unit() == SearchFilter.Period.Unit.DAYS
                    ? today.minusDays(Math.max(0, period.amount() - 1)) : today;
            default -> {
                java.time.format.DateTimeFormatter format = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");
                try {
                    first = java.time.LocalDate.parse(period.from(), format);
                    last = java.time.LocalDate.parse(period.to(), format);
                } catch (java.time.format.DateTimeParseException e) {
                    return List.of(today);
                }
            }
        }
        List<java.time.LocalDate> days = new ArrayList<>();
        for (java.time.LocalDate day = last; !day.isBefore(first); day = day.minusDays(1)) {
            days.add(day);
        }
        return days.isEmpty() ? List.of(last) : days;
    }

    /** Die Trefferliste ab Zeile {@code from}, ganze Zeilen, so viele, wie Platz ist. */
    static String hits(BetaViewResearch.Search found, String applied, int from) {
        ResultTable table = found.table();
        StringBuilder head = new StringBuilder("Suche ").append(found.id()).append(" · Filter: ").append(applied)
                .append('\n');
        head.append("Gelesen: ").append(table.rows().size()).append(table.rows().size() == 1 ? " Zeile" : " Zeilen")
                .append(" der Ergebnisseite.\n");
        head.append(pageText(table.hints())).append('\n');
        if (table.rows().isEmpty()) {
            return head.append("Keine Treffer.").toString();
        }
        head.append(switch (completeness(table.hints(), table.rows().size())) {
            case INCOMPLETE -> "NICHT GANZ GELESEN: Die Seite nennt mehr Treffer oder weitere Seiten; die Zeilen unten "
                    + "sind nicht alle. Mit kleinerem Zeitraum suchen.\n";
            case COMPLETE -> "Ganz gelesen.\n";
            case UNKNOWN -> "Ob alle Treffer gelesen sind, zeigt die Seite nicht.\n";
        });
        head.append("Spalten: Kennung | ").append(String.join(" | ", table.columns())).append('\n');
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < table.rows().size(); i++) {
            ResultTable.Row row = table.rows().get(i);
            lines.add(found.hitId(i + 1) + (row.openable() ? "" : " (nicht lesbar)") + " | "
                    + String.join(" | ", row.cells()));
        }
        return rows(head.toString(), lines, from, "Zeile");
    }

    /** Der Text der Ergebnisseite außerhalb der Tabelle, wie er ist (ADR 0054). */
    static String pageText(List<String> hints) {
        return "Text der Ergebnisseite außerhalb der Tabelle: " + (hints.isEmpty() ? "(keiner)"
                : "„" + String.join("“, „", hints) + "“");
    }

    /** Ein Ausschnitt verdichtet: Spalten mit ihren Werten, dann die Gruppen ab {@code from}, ganze Zeilen. */
    /** Die größte Zahl in den Texten außerhalb der Tabelle (Tausenderpunkte entfernt), -1 ohne. */
    /** Was der Text der Ergebnisseite über die Vollständigkeit des Ausschnitts sagt. */
    enum Completeness {
        /** Ein Zähltext nennt nicht mehr Treffer als gelesen, und kein Blätterverweis. */
        COMPLETE,
        /** Ein Zähltext nennt mehr Treffer als gelesen, oder ein Blätterverweis führt weiter. */
        INCOMPLETE,
        /** Weder Zähl- noch Blättertext: Die Seite zeigt es nicht. */
        UNKNOWN
    }

    /** Blätterverweise: weiter/next/nächste, », ›, „Seite n von m“ (m wird geprüft). */
    private static final java.util.regex.Pattern PAGING = java.util.regex.Pattern.compile(
            "(?iu)\\b(weiter|nächste|naechste|next)\\b|[»›]");
    private static final java.util.regex.Pattern PAGE_OF = java.util.regex.Pattern.compile(
            "(?iu)\\b(seite|page)\\s*\\d+\\s*(von|of|/)\\s*(\\d+)");

    /**
     * Ob ein Ausschnitt ganz gelesen ist, nach dem Text der Ergebnisseite außerhalb der Tabelle: unvollständig bei
     * einem Zähltext über der Zahl gelesener Zeilen oder einem Blätterverweis, vollständig nur bei einem Zähltext
     * ohne beides, sonst unbekannt. Still „ganz gelesen“ gibt es nicht.
     */
    static Completeness completeness(List<String> texts, int rows) {
        boolean paging = false;
        for (String text : texts) {
            if (PAGING.matcher(text).find()) {
                paging = true;
            }
            java.util.regex.Matcher pageOf = PAGE_OF.matcher(text);
            while (pageOf.find()) {
                if (pageOf.group(3).length() < String.valueOf(Integer.MAX_VALUE).length()
                        && Integer.parseInt(pageOf.group(3)) > 1) {
                    paging = true;
                }
            }
        }
        long named = largestNumber(texts);
        if (paging || named > rows) {
            return Completeness.INCOMPLETE;
        }
        return named >= 0 ? Completeness.COMPLETE : Completeness.UNKNOWN;
    }

    static long largestNumber(List<String> texts) {
        long largest = -1;
        java.util.regex.Matcher numbers = java.util.regex.Pattern.compile("\\d[\\d.]*")
                .matcher(String.join(" ", texts));
        while (numbers.find()) {
            String digits = numbers.group().replace(".", "");
            if (!digits.isEmpty() && digits.length() < String.valueOf(Long.MAX_VALUE).length()) {
                largest = Math.max(largest, Long.parseLong(digits));
            }
        }
        return largest;
    }

    /**
     * @param filter der angewandte Filter, {@code null} bei einer gespeicherten Suche; aus ihm werden die Teile eines
     *               nicht ganz gelesenen Ausschnitts
     */
    static String condensed(BetaViewResearch.Condensed condensed, String applied, int from, SearchFilter filter) {
        return condensed(condensed, applied, from, filter, false);
    }

    /**
     * @param daysOpen noch nicht einzeln gesuchte Tage des gefragten Zeitraums: Beispiele erst lesen, wenn alle Tage
     *                 gesucht sind, damit der Zusammenhang kleiner Modelle nicht mit Beispielen voll läuft
     */
    static String condensed(BetaViewResearch.Condensed condensed, String applied, int from, SearchFilter filter,
            boolean daysOpen) {
        boolean types = condensed.basis() == BetaViewResearch.Basis.TYPE;
        StringBuilder head = new StringBuilder("Suche ").append(condensed.searchId()).append(" · Filter: ")
                .append(applied).append('\n');
        head.append("Gelesen: ").append(condensed.rows()).append(condensed.rows() == 1 ? " Zeile" : " Zeilen")
                .append(" der Ergebnisseite.\n");
        head.append(pageText(condensed.pageText())).append('\n');
        Completeness completeness = completeness(condensed.pageText(), condensed.rows());
        boolean incomplete = completeness == Completeness.INCOMPLETE;
        long named = largestNumber(condensed.pageText());
        switch (completeness) {
            case INCOMPLETE -> {
                head.append("NICHT GANZ GELESEN: ").append(named > condensed.rows() ? "Die Seite nennt " + named
                        + ", gelesen sind " + condensed.rows() : "Die Seite verweist auf weitere Seiten")
                        .append(". Die Gruppen unten sind darum nicht alle Typen dieses Ausschnitts, und er gilt "
                                + "noch nicht als abgesucht. Suche jetzt die Teile einzeln, bevor du antwortest.\n");
                if (filter != null) {
                    head.append(slices(filter, condensed)).append('\n');
                }
            }
            case COMPLETE -> head.append("Ganz gelesen: Die Seite nennt ").append(named).append(", gelesen sind ")
                    .append(condensed.rows()).append(".\n");
            case UNKNOWN -> head.append("Ob dieser Ausschnitt ganz gelesen ist, zeigt die Seite nicht. Behaupte für "
                    + "ihn keine Vollständigkeit.\n");
        }
        head.append("\nSpalten (verschiedene Werte; Werte mit Häufigkeit):\n");
        for (BetaViewResearch.Column column : condensed.columns()) {
            head.append("- ").append(column.name()).append(": ").append(column.distinct()).append(" verschiedene");
            if (clock(condensed, column)) {
                // Die Uhrzeit gehört zum Zeitstempel; die Zeitspannen der Gruppen zeigen sie, Werte einzeln nicht.
                head.append(", Teil des Zeitstempels (siehe Zeitspannen der Gruppen)");
            } else if (column.uniquePerRow(condensed.rows())) {
                head.append(", in jeder Zeile anders");
                if (column.name().equals(condensed.timeColumn())) {
                    head.append(" (").append(span(condensed)).append(')');
                }
            } else {
                List<String> values = new ArrayList<>();
                for (BetaViewResearch.Value value : column.values()) {
                    values.add((value.text().isEmpty() ? "(leer)" : value.text()) + " ×" + value.count());
                }
                head.append(": ").append(String.join(", ", values));
            }
            head.append('\n');
        }
        head.append("\nGruppen über ").append(condensed.by().isEmpty() ? "(keine Spalte)"
                : String.join(", ", condensed.by())).append(switch (condensed.basis()) {
                    case TYPE -> " (der Listentyp: jede Gruppe ist ein Typ mit seinen Generationen)";
                    case NOT_UNIQUE -> " (die Trefferliste hat nicht Form, Extension und Report; verdichtet über die "
                            + "Spalten, deren Wert sich nicht in jeder Zeile unterscheidet)";
                    case CHOSEN -> "";
                }).append(": ").append(condensed.groups().size()).append(condensed.groups().size() == 1 ? " Gruppe"
                        : " Gruppen").append(incomplete
                        ? ". Unvollständig: Beispiele zum Lesen und Eintragen in die Typenliste liefern erst die "
                        + "ganz gelesenen Teile oben.\n"
                        : daysOpen ? ". Jeden Typ, der noch nicht in der Typenliste „" + TYPE_LIST + "“ steht, "
                        + "trägst du dort mit " + DocumentChatTools.CREATE + " bzw. " + DocumentChatTools.INSERT
                        + " ein (Filterwerte, Beispiel-Kennung, Jobname). Beispiele liest du erst, wenn kein Tag mehr "
                        + "offen ist (siehe unten).\n"
                        : ". Beispiel ist je Gruppe die neueste Generation, zum Lesen mit " + READ + ". Jeden Typ, der "
                        + "noch nicht in der Typenliste „" + TYPE_LIST + "“ steht, trägst du dort mit "
                        + DocumentChatTools.CREATE + " bzw. " + DocumentChatTools.INSERT + " ein.\n");
        List<String> lines = new ArrayList<>();
        String heading = "";
        for (BetaViewResearch.Group group : condensed.groups()) {
            // Ein Typ heißt form.extension.report: genau so lautet die Überschrift seines Abschnitts in der Typenliste.
            String name = String.join(types ? "." : " | ", group.key());
            if (types && heading.isEmpty()) {
                heading = name;
            }
            StringBuilder line = new StringBuilder(name).append(" · ").append(group.count())
                    .append(" Treffer");
            if (!group.earliest().isEmpty()) {
                line.append(" · ").append(group.earliest().equals(group.latest()) ? group.earliest()
                        : group.earliest() + " bis " + group.latest());
            }
            if (!group.jobNames().isEmpty()) {
                line.append(" · Jobname ").append(String.join(", ", group.jobNames()));
            }
            if (!incomplete) {
                line.append(" · Beispiel: ").append(group.exampleHit().isEmpty() ? "(keins lesbar)"
                        : group.exampleHit());
            }
            lines.add(line.toString());
        }
        if (!heading.isEmpty() && !incomplete) {
            head.append("Überschrift eines Abschnitts der Typenliste ist der Typ, wie er hier am Zeilenanfang steht, "
                    + "etwa „## ").append(heading).append("“; den Namen (Titel des Beispiels) trägst du nach dem Lesen "
                    + "darunter ein.\n");
        }
        return rows(head.toString(), lines, from, "Gruppe");
    }

    /** Ob die Spalte die Uhrzeit eines aus Datum und Uhrzeit zusammengesetzten Zeitstempels ist. */
    private static boolean clock(BetaViewResearch.Condensed condensed, BetaViewResearch.Column column) {
        return condensed.timeColumn().endsWith(" + " + column.name());
    }

    /** Frühester bis spätester Zeitstempel über alle Gruppen. */
    private static String span(BetaViewResearch.Condensed condensed) {
        String earliest = "";
        String latest = "";
        java.time.LocalDateTime first = null;
        java.time.LocalDateTime last = null;
        for (BetaViewResearch.Group group : condensed.groups()) {
            java.time.LocalDateTime from = BetaViewResearch.time(group.earliest());
            java.time.LocalDateTime to = BetaViewResearch.time(group.latest());
            if (from != null && (first == null || from.isBefore(first))) {
                first = from;
                earliest = group.earliest();
            }
            if (to != null && (last == null || to.isAfter(last))) {
                last = to;
                latest = group.latest();
            }
        }
        return earliest.isEmpty() ? "ohne lesbare Zeitstempel" : "von " + earliest + " bis " + latest;
    }

    private String read(JsonNode arguments) throws IOException {
        String hit = text(arguments, "treffer");
        int number = Math.max(1, arguments.path("seite").asInt(1));
        ToolProgress.report("BetaView: liest " + titled(hit) + ", Seite " + number + " …");
        BetaViewResearch.ListPage page = research.read(hit, number);
        StringBuilder head = new StringBuilder("Liste ").append(page.hitId()).append(" „").append(page.title())
                .append("“ · Seite ").append(page.page()).append(" von ").append(page.pageCount()).append('\n');
        // Jede Seite nennt ihr Exemplar eindeutig (Zeile der Trefferliste): Generationen desselben Typs tragen denselben
        // Titel, und ohne diese Kopfzeile lägen zwei gleich aussehende Texte im Verlauf.
        String exemplar = exemplar(page.hitId());
        if (!exemplar.isEmpty()) {
            head.append("Exemplar: ").append(exemplar).append('\n');
        }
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

    /** Die Zeile des Treffers in seiner Trefferliste als „Spalte Wert“, etwa Datum, Uhrzeit, Form, Report, Jobname. */
    private String exemplar(String hitId) {
        int dash = hitId.lastIndexOf('-');
        if (dash < 0) {
            return "";
        }
        return research.search(hitId.substring(0, dash)).map(search -> {
            try {
                int row = Integer.parseInt(hitId.substring(dash + 1));
                ResultTable table = search.table();
                if (row < 1 || row > table.rows().size()) {
                    return "";
                }
                List<String> cells = table.rows().get(row - 1).cells();
                List<String> parts = new ArrayList<>();
                for (int i = 0; i < Math.min(cells.size(), table.columns().size()); i++) {
                    if (!cells.get(i).isBlank()) {
                        parts.add(table.columns().get(i) + " " + cells.get(i).strip());
                    }
                }
                return String.join(" · ", parts);
            } catch (NumberFormatException e) {
                return "";
            }
        }).orElse("");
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
            if (used + cost > budget) {
                if (shown == 0) {
                    // Auch die erste Zeile geht ganz oder gar nicht an das Modell, nie über den Platz der Anfrage.
                    return b.append(unit).append(' ').append(i + 1).append(" (").append(line.length() - 1)
                            .append(" Zeichen) passt nicht mehr in den Platz der Anfrage und geht darum nicht mit. "
                                    + "Antworte mit dem bisher Gelesenen oder schneide den Ausschnitt kleiner.")
                            .toString();
                }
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
        String[] type = typeFields(text(a, "form"), text(a, "extension"), text(a, "report"));
        return new SearchFilter(fav.isEmpty() ? favorite : fav, locale, period(a), type[0],
                type[1], type[2], text(a, "jobname"), text(a, "ordner"), text(a, "reiter"),
                text(a, "titel"), false, text(a, "empfaenger"), status);
    }

    /**
     * Form, Extension und Report; steht in form ein ganzer Typname wie in der Typenliste (form.extension.report, auch
     * mit Namen dahinter), wird er in die drei Felder geteilt, soweit diese nicht eigens angegeben sind.
     */
    static String[] typeFields(String form, String extension, String report) {
        String head = form.strip();
        int space = head.indexOf(' ');
        if (space > 0) {
            head = head.substring(0, space);
        }
        if (head.indexOf('.') < 0) {
            return new String[] {form, extension, report};
        }
        String[] parts = head.split("\\.", -1);
        String ext = parts.length > 1 ? parts[1] : "";
        String rep = parts.length > 2 ? parts[2] : "";
        return new String[] {parts[0], extension.isEmpty() ? ext : extension,
                report.isEmpty() ? rep : report};
    }

    private static SearchFilter.Period period(JsonNode a) {
        String kind = text(a, "zeitraum").toLowerCase(Locale.ROOT);
        String from = text(a, "von");
        String to = text(a, "bis");
        if (kind.isEmpty() && (!from.isEmpty() || !to.isEmpty())) {
            kind = "datum";
        }
        // Nur eine fehlende Angabe nimmt die Vorgabe (letzte 7 Tage); eine ungültige wird abgelehnt, statt still
        // einen anderen Zeitraum zu suchen (Architekt 04.12.2026: aus „letzte“ ohne Anzahl wurden 60 Tage).
        java.util.regex.Matcher lastN = LAST_N.matcher(kind);
        if (lastN.matches() && !kind.equals("letzte_7_tage")) {
            int amount;
            try {
                amount = Integer.parseInt(lastN.group(1));
            } catch (NumberFormatException e) {
                amount = 0;
            }
            if (amount < 1) {
                throw new IllegalArgumentException("In " + kind + " muss N ab 1 sein, etwa letzte_3_tage. "
                        + PERIOD_FORMS);
            }
            return new SearchFilter.Period(SearchFilter.Period.Mode.INDIVIDUAL, amount, unit(lastN.group(2)), "", "");
        }
        return switch (kind) {
            case "", "letzte_7_tage" -> SearchFilter.Period.lastSevenDays();
            case "heute" -> new SearchFilter.Period(SearchFilter.Period.Mode.TODAY, 0, null, "", "");
            case "gestern" -> new SearchFilter.Period(SearchFilter.Period.Mode.YESTERDAY, 0, null, "", "");
            case "letzte", "tage" -> {
                int amount = a.path("anzahl").asInt(a.path("tage").asInt(0));
                if (amount < 1) {
                    throw new IllegalArgumentException("zeitraum letzte braucht anzahl (eine Zahl ab 1); einfacher: "
                            + "zeitraum letzte_3_tage (für 3 Tage, ebenso letzte_N_stunden). " + PERIOD_FORMS);
                }
                yield new SearchFilter.Period(SearchFilter.Period.Mode.INDIVIDUAL, amount, unit(text(a, "einheit")),
                        "", "");
            }
            case "datum" -> {
                String first = from.isEmpty() ? to : from;
                String last = to.isEmpty() ? from : to;
                java.time.LocalDate start = date(first);
                java.time.LocalDate end = date(last);
                if (start == null || end == null) {
                    throw new IllegalArgumentException("Ungültiges Datum „" + (start == null ? first : last)
                            + "“ (TT.MM.JJJJ). " + PERIOD_FORMS);
                }
                if (end.isBefore(start)) {
                    throw new IllegalArgumentException("von " + first + " liegt nach bis " + last + ". "
                            + PERIOD_FORMS);
                }
                yield new SearchFilter.Period(SearchFilter.Period.Mode.DATE_RANGE, 0, null, first, last);
            }
            default -> throw new IllegalArgumentException("Unbekannter zeitraum „" + kind + "“. " + PERIOD_FORMS);
        };
    }

    /** Die gültigen Formen des Zeitraums, für Ablehnungen und den Überblick; mit dem heutigen Datum. */
    static String periodForms() {
        return "Heute ist " + java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern(
                "dd.MM.yyyy")) + ". Zeiträume (immer einer, ohne Angabe letzte_7_tage): heute, gestern, letzte_7_tage, "
                + "letzte (mit anzahl ab 1 und einheit tage, stunden oder minuten), datum (von und bis als TT.MM.JJJJ, "
                + "ganze Tage). Kurz: letzte_N_tage, letzte_N_stunden, letzte_N_minuten (N ab 1, etwa letzte_3_tage).";
    }

    private static final String PERIOD_FORMS = "Gültig: heute, gestern, letzte_N_tage, letzte_N_stunden oder "
            + "letzte_N_minuten (N ab 1, etwa letzte_3_tage), letzte mit anzahl ab 1, datum mit von und bis als TT.MM.JJJJ.";
    /** letzte_N_tage, letzte_N_stunden, letzte_N_minuten (auch Einzahl). */
    private static final java.util.regex.Pattern LAST_N =
            java.util.regex.Pattern.compile("letzte_(\\d+)_(tage?|stunden?|minuten?)");

    private static java.time.LocalDate date(String text) {
        try {
            return java.time.LocalDate.parse(text, java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu")
                    .withResolverStyle(java.time.format.ResolverStyle.STRICT));
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    private static SearchFilter.Period.Unit unit(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "stunden", "stunde" -> SearchFilter.Period.Unit.HOURS;
            case "minuten", "minute" -> SearchFilter.Period.Unit.MINUTES;
            default -> SearchFilter.Period.Unit.DAYS;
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
        for (String key : new String[] {"report", "jobname", "form", "empfaenger", "titel", "von", "zeitraum",
                "anzahl", "einheit"}) {
            String value = a.path(key).isNumber() ? a.path(key).asString("") : text(a, key);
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
