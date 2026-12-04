package com.aresstack.spaceharvester.app.chat.artifact;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.ChatRoom;
import com.aresstack.spaceharvester.app.chat.ChatToolset;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;
import com.aresstack.spaceharvester.app.ui.markdown.DiagramSources;
import com.aresstack.spaceharvester.app.ui.markdown.MermaidDiagramPanel;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Die Schreibwerkzeuge des Chats (ADR 0045, Abschnitt 3), angeboten nur bei eingeschaltetem Schalter „Schreiben“. Das
 * Modell bekommt ein Dokument nie als Ganzes, sondern liest und ändert es Abschnitt für Abschnitt; ein Werkzeug, das
 * ein vorhandenes Dokument ganz ersetzt, gibt es nicht. Jede Antwort ist eine kurze Bestätigung mit dem neuen Stand,
 * jede Fehlermeldung sagt, was zu tun ist.
 */
public final class DocumentChatTools {

    public static final String LIST = "dokumente_auflisten";
    public static final String CREATE = "dokument_anlegen";
    public static final String OUTLINE = "dokument_gliederung";
    public static final String READ = "abschnitt_lesen";
    public static final String REPLACE = "abschnitt_ersetzen";
    public static final String REPLACE_TEXT = "text_ersetzen";
    public static final String INSERT = "abschnitt_einfuegen";
    public static final String DELETE = "abschnitt_loeschen";
    public static final String RENAME = "ueberschrift_aendern";
    public static final String MOVE = "abschnitt_verschieben";
    public static final String GRAPHIC_DRAW = "grafik_zeichnen";
    public static final String GRAPHIC_CREATE = "grafik_anlegen";
    public static final String GRAPHIC_EMBED = "grafik_einbinden";
    public static final String GRAPHIC_ELEMENTS = "grafik_elemente";
    public static final String GRAPHIC_READ = "grafik_lesen";
    public static final String GRAPHIC_ELEMENT_REPLACE = "grafik_element_ersetzen";
    public static final String GRAPHIC_REPLACE = "grafik_ersetzen";
    public static final String MERGE = "dokumente_zusammenfuehren";
    public static final String REMOVE = "artefakt_loeschen";
    private static final Set<String> NAMES = Set.of(LIST, CREATE, OUTLINE, READ, REPLACE, REPLACE_TEXT, INSERT,
            DELETE, RENAME, MOVE, GRAPHIC_DRAW, GRAPHIC_CREATE, GRAPHIC_EMBED, GRAPHIC_ELEMENTS, GRAPHIC_READ,
            GRAPHIC_ELEMENT_REPLACE, GRAPHIC_REPLACE, MERGE, REMOVE);

    /** Die Regel zu {@value #MERGE}, nur wenn das Werkzeug angeboten wird. */
    static final String MERGE_RULE = "- Sollen zwei Dokumente zu einem werden, rufe dokumente_zusammenfuehren mit "
            + "ziel und quelle auf; es geht alle Abschnitte selbst durch und prüft, dass nichts fehlt. Kopiere nie "
            + "selbst Abschnitte von einem Dokument ins andere. Gib danach die Summen aus seiner Antwort in ein bis "
            + "zwei Sätzen weiter.";

    /**
     * Der Anschluss an die Unteraufträge des Chat-Turns (ADR 0057 §3, ADR 0055): gestreamte Anfragen an das Chat-Modell,
     * die Prüfung, ob eine Anfrage samt Antwort ganz in das Modell passt, und der gemeinsame Vorrat mit der Grenze
     * „Parallele Agenten (intern)“.
     */
    public interface SubTasks {
        /** Die Antwort einer Anfrage; {@code failure} nennt, warum es keine gibt (gescheitert, abgebrochen). */
        record Answer(String text, String failure) {
            public static Answer of(String text) {
                return new Answer(text == null ? "" : text, null);
            }

            public static Answer failed(String failure) {
                return new Answer("", failure == null || failure.isBlank() ? "Der Modellaufruf ist gescheitert."
                        : failure);
            }
        }

        /** Eine gestreamte Anfrage an das Chat-Modell; wartet auf ihr Ende. */
        Answer ask(List<AiChat.Message> messages);

        /** Ob {@code messages} und eine Antwort so lang wie {@code expectedAnswer} vollständig in eine Anfrage passen. */
        boolean fits(List<AiChat.Message> messages, String expectedAnswer);

        /** Führt {@code work} im Vorrat der Unteraufträge aus. */
        <T> java.util.concurrent.CompletableFuture<T> submit(Supplier<T> work);

        /** Ob der Benutzer die Antwort gestoppt hat; dann wird nichts geschrieben und nichts gelöscht. */
        default boolean cancelled() {
            return false;
        }
    }

    /** Das Feld von {@value #CREATE}, mit dem das Modell ein zweites Dokument gleichen Titels ausdrücklich verlangt. */
    static final String NEW = "neu";

    /** Das Schema eines Links auf ein Artefakt in der Chat-Antwort; ein Klick öffnet den Reiter. */
    public static final String LINK_SCHEME = "artefakt:";

    /**
     * Die Form von draw.io-XML, die drawio-java zeichnet (Echttest 04.12.2026: gemma4:12b erfand ohne Vorlage Elemente
     * wie {@code <model>} oder ließ die Seite weg und bekam „INVALID_DIAGRAM“). Geht auch mit jeder Fehlermeldung zu
     * draw.io an das Modell zurück.
     */
    public static final String DRAWIO_FORM = "Form für draw.io: <mxGraphModel><root><mxCell id=\"0\"/><mxCell id=\"1\" "
            + "parent=\"0\"/><mxCell id=\"2\" value=\"Browser\" style=\"rounded=1;whiteSpace=wrap;\" vertex=\"1\" "
            + "parent=\"1\"><mxGeometry x=\"40\" y=\"40\" width=\"120\" height=\"60\" as=\"geometry\"/></mxCell>"
            + "<mxCell id=\"3\" value=\"Server\" style=\"rounded=1;whiteSpace=wrap;\" vertex=\"1\" parent=\"1\">"
            + "<mxGeometry x=\"240\" y=\"40\" width=\"120\" height=\"60\" as=\"geometry\"/></mxCell><mxCell id=\"4\" "
            + "value=\"ruft\" edge=\"1\" source=\"2\" target=\"3\" parent=\"1\"><mxGeometry relative=\"1\" "
            + "as=\"geometry\"/></mxCell></root></mxGraphModel> – jedes Element ein mxCell mit eindeutiger id, Kästen "
            + "mit vertex=\"1\" und mxGeometry, Pfeile mit edge=\"1\", source und target; Sonderzeichen in value als "
            + "&amp; &lt; &gt; &quot;.";

    /**
     * Was die Anzeige an Diagrammen selbst zeichnet (Angelo 04.12.2026): Ohne diesen Satz behauptete das Modell, es
     * könne draw.io im Chat nicht zeigen, und wich auf Mermaid aus, obwohl die Antwort ```drawio-Blöcke zeichnet
     * ({@code FlexmarkSwingRenderer}); in Dokumenten gilt dasselbe ({@code ArtifactView}).
     */
    public static final String DIAGRAMS = "Diagramme zeichnet die Anzeige selbst, im Chat wie in Dokumenten: ein "
            + "Codeblock ```mermaid mit Mermaid-Quelltext, ```drawio mit draw.io-XML (<mxfile> oder <mxGraphModel>) "
            + "oder ```svg mit einem SVG erscheint sofort als Bild. Verlangt der Benutzer draw.io, liefere draw.io-XML "
            + "in einem ```drawio-Block statt Mermaid oder einer Datei. Behaupte nie, du könntest kein Diagramm zeigen "
            + "oder draw.io nicht erzeugen. " + DRAWIO_FORM;


    static final String RULES = """
            Schreibumgebung ist eingeschaltet. Längere Texte, die der Benutzer als Dokument haben möchte (Dokument, \
            Flyer, Brief, Konzept, Bericht, Liste …), schreibst du nicht in die Antwort, sondern mit den Werkzeugen in \
            ein Dokument des Chats; der Benutzer sieht es in der Mitte und kann es nach Markdown, Word oder PDF \
            exportieren.
            Regeln:
            - Ist klar, dass geschrieben werden soll, fange sofort mit den Schreibwerkzeugen an. Steht der Inhalt schon \
            in der Nachricht oder im bisherigen Chat, suche nicht erst; suche nur, wenn dir Fakten fehlen.
            - Der Normalfall ist, am vorhandenen Dokument weiterzuarbeiten: Hat dieser Chat schon ein Dokument \
            angelegt (Liste unten, „In diesem Chat angelegt oder für ihn freigegeben“) oder hat der Benutzer eines geöffnet, gehört jeder \
            Auftrag zu ändern, zu ergänzen, zu kürzen, zu überarbeiten oder weiterzuschreiben in dieses Dokument, \
            auch wenn der Benutzer es nicht noch einmal nennt. Ein Dokument wächst über viele Aufträge; lege nie ein \
            zweites mit demselben Titel oder Thema an und nie eines nur für den neuen Teil.
            - Vorhandenes Dokument ändern: erst dokument_gliederung, dann nur den gemeinten Abschnitt lesen und ändern \
            (abschnitt_ersetzen). Für ein Wort, eine Zahl oder einen Satz text_ersetzen mit der wörtlichen Stelle. \
            Neuer Inhalt kommt mit abschnitt_einfuegen hinter den passenden Abschnitt. Unbeteiligte Abschnitte nie \
            anfassen.
            - Neues Dokument nur, wenn dieser Chat noch keines angelegt hat oder der Benutzer ausdrücklich ein \
            neues, weiteres oder eigenes Dokument verlangt: dokument_anlegen mit Titel und, wenn du schon weißt was, \
            einer Gliederung aus Überschriften (Markdown mit #, ##). Danach jeden Abschnitt einzeln mit \
            abschnitt_ersetzen füllen, ein Aufruf je Abschnitt.
            - Dokumente unter „Andere Dokumente des Projekts“ hat ein anderer Chat angelegt: lesen darfst du sie, \
            ändern nur, wenn der Benutzer genau dieses Dokument geöffnet hat oder die Änderung daran ausdrücklich \
            verlangt. Sonst arbeitest du nie von selbst in ihnen weiter.
            - Abschnittskennungen (a1, a2, …) und Dokumentkennungen (D1, …) stammen aus den Werkzeugen; nie raten.
            - abschnitt_ersetzen ersetzt nur den Text unter der Überschrift; die Überschrift ändert ueberschrift_aendern.
            - Möchte der Benutzer eine Grafik (Bild, Schaubild, Diagramm, Skizze, Plan), legst du eine Grafik an, \
            kein Dokument: grafik_zeichnen (Thema und Inhalt, gezeichnet vom Bildmodell) oder grafik_anlegen (du \
            lieferst selbst ein SVG, draw.io-XML oder Mermaid). Verlangt er draw.io, nimm grafik_anlegen mit drawio; \
            verlangt er Mermaid, mit mermaid. Ein Dokument nur, wenn er auch Text haben möchte.
            - Soll ein Dokument eine Grafik enthalten (eine vorhandene wie G1 oder eine neue), rufe grafik_einbinden \
            mit Dokument, Abschnitt und Grafik auf; es reicht nicht, die Grafik im Text zu erwähnen. Ein SVG nie in den \
            Text eines Abschnitts schreiben.
            - Vorhandene Grafik ändern: erst grafik_elemente (jedes Element hat eine Kennung e1, e2, …), dann nur das \
            gemeinte Element mit grafik_element_ersetzen (leeres svg löscht es). Nur für einen Umbau des Ganzen \
            grafik_lesen und grafik_ersetzen. Eine Grafik nie neu anlegen, wenn der Benutzer eine vorhandene ändern will.
            - Beginnt ein Zitat in der Nachricht mit „(Bezug: Dokument D…, Abschnitt a…)“, „(Bezug: Grafik G…)“ oder \
            „(Bezug: Grafik G…, Element e…)“, meint der Benutzer genau diese Stelle: lies sie und ändere nur dort.
            - Deine Antwort im Chat sind ein bis zwei Sätze, was du getan hast. Den Inhalt eines Dokuments oder einer \
            Grafik nie in der Antwort wiederholen, auch nicht auszugsweise, als Vorschau oder „zur Kontrolle“; der Link \
            darauf steht von selbst unter der Antwort.
            """ + DIAGRAMS;


    /**
     * Der Hinweis ohne Schreibumgebung (Angelo 27.11.2026): Das Modell kann dann kein Artefakt anlegen, soll das nie
     * behaupten und bei einem Schreibauftrag sagen, wie der Benutzer das Schreiben einschaltet.
     */
    public static final String WRITING_OFF = "Die Schreibumgebung ist aus: Du kannst keine Dokumente oder Grafiken "
            + "(Artefakte) anlegen oder ändern und hast keine Werkzeuge dafür. Behaupte nie, ein Dokument, eine Grafik "
            + "oder ein Artefakt angelegt zu haben, und erfinde keine Kennungen. Möchte der Benutzer ein Dokument, einen "
            + "Flyer, eine Grafik als Artefakt oder ähnliches haben, sage ihm in einem Satz, er soll den Schalter "
            + "„Schreiben“ im Eingabefeld einschalten und die Nachricht noch einmal senden; schreibe den Inhalt dann "
            + "nicht in die Antwort. Ein Diagramm darfst du trotzdem direkt in der Antwort zeigen. " + DIAGRAMS;

    /** Das Wort vor dem Bezug eines Zitats aus einem Artefakt (ADR 0045 §7), wie es {@link #RULES} nennen. */
    public static final String QUOTE_REFERENCE = "Bezug:";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final java.time.format.DateTimeFormatter CHANGED =
            java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", java.util.Locale.GERMAN);
    private static final String DOC = "\"dokument\":{\"type\":\"string\",\"description\":\"Kennung des Dokuments, "
            + "etwa D1; leer lassen, wenn der Benutzer gerade eines geöffnet hat\"}";
    /** Die Felder, aus denen {@value #GRAPHIC_CREATE} und {@value #GRAPHIC_REPLACE} eine Grafik bilden. */
    private static final String DIAGRAM_SOURCES = "\"svg\":{\"type\":\"string\",\"description\":\"vollständiges "
            + "SVG mit <svg …>\"},\"drawio\":{\"type\":\"string\",\"description\":\"draw.io-XML mit <mxfile> oder "
            + "<mxGraphModel>\"},\"mermaid\":{\"type\":\"string\",\"description\":\"Mermaid-Quelltext, etwa "
            + "flowchart TD …\"}";
    private static final String SECTION = "\"abschnitt\":{\"type\":\"string\",\"description\":\"Kennung des "
            + "Abschnitts aus dokument_gliederung, etwa a3\"}";

    private final ChatArtifactStore store;
    private final Path folder;
    private final String chatId;
    private final Supplier<String> focus;
    private final Consumer<ChatArtifact> changed;
    /** Zeichnet Grafiken mit dem Modell der Bildgenerierung; {@code null}: kein {@value #GRAPHIC_DRAW}. */
    private final com.aresstack.spaceharvester.app.chat.ModelChatTools.Diagrams diagrams;
    /** Was dieser Turn angelegt oder geändert hat, in der Reihenfolge der letzten Änderung. */
    private final Map<String, String> touched = new LinkedHashMap<>();
    /** Je Dokument die Abschnitte, die dieser Turn geschrieben hat; jede weitere Revision markiert sie mit. */
    private final Map<String, java.util.Set<String>> written = new java.util.HashMap<>();
    /** Die Unteraufträge des Turns; {@code null}: kein {@value #MERGE}. */
    private volatile SubTasks subTasks;
    /**
     * Die Bestätigung jedes einzelnen Löschens durch die KI (Angelo 04.12.2026: jedes Mal ein roter Knopf, keine
     * dauerhafte Freigabe); ohne sie löscht die KI nichts.
     */
    private volatile DeleteConsent deleteConsent = (artifact, question) -> false;

    /**
     * Fragt vor jedem Löschen eines Artefakts durch die KI den Benutzer, jedes Mal einzeln (Angelo 04.12.2026: roter
     * Knopf, keine Generalerlaubnis). Läuft auf dem Thread des Werkzeugs und wartet auf die Antwort.
     */
    @FunctionalInterface
    public interface DeleteConsent {
        /** {@code true} nur, wenn der Benutzer genau dieses Löschen bestätigt hat. */
        boolean allows(ChatArtifact artifact, String question);
    }

    /** Die Wahl des Benutzers, bevor die KI ein fremdes Artefakt ändert (ADR 0058 §3). */
    public enum Permission {
        /** „Einmal erlauben“: dieses Artefakt bis zum Ende der laufenden Antwort. */
        ONCE,
        /** „Immer erlauben“: der Chat steht danach in der Liste der Freigaben am Artefakt. */
        ALWAYS,
        /** „Abbrechen“: nichts ändern, in dieser Antwort nicht noch einmal fragen. */
        NO
    }

    /**
     * Fragt, bevor die KI ein Artefakt ändert, das dieser Chat weder angelegt hat noch dauerhaft ändern darf (ADR 0058
     * §3, Angelo 04.12.2026: „wie bei der Websuche kurz so ein Freigabe-Button“). Läuft auf dem Thread des Werkzeugs und
     * wartet ohne Zeitlimit auf die Antwort; {@code null} heißt nicht ändern.
     */
    @FunctionalInterface
    public interface WriteConsent {
        Permission ask(ChatArtifact artifact, String question);
    }

    /** Ohne Rückfrage-Fläche ändert die KI nichts Fremdes (ADR 0058 §3: ist der Chat nicht zu sehen, nicht ändern). */
    private volatile WriteConsent writeConsent = (artifact, question) -> Permission.NO;
    /**
     * Je Artefakt die eine Frage dieser Antwort (ADR 0058 §3): Gleichzeitige Aufrufe für dasselbe Artefakt warten auf
     * dieselbe Antwort; „Einmal erlauben“ und „Abbrechen“ gelten bis zum Ende der Antwort. Die Werkzeuge entstehen je
     * Antwort neu, die nächste Antwort fragt also wieder.
     */
    private final Map<String, java.util.concurrent.CompletableFuture<Permission>> permissions =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** Der Name eines Chats (für die Rückfragen); {@code null}, wenn es ihn nicht mehr gibt. */
    private volatile Function<String, String> chatTitles = id -> null;

    /**
     * @param focus   die Kennung des Artefakts, das der Benutzer gerade offen hat, oder {@code null}
     * @param changed bekommt jedes angelegte oder geänderte Artefakt (die Ansicht öffnet seinen Reiter)
     */
    public DocumentChatTools(ChatArtifactStore store, Path folder, String chatId, Supplier<String> focus,
                             Consumer<ChatArtifact> changed) {
        this(store, folder, chatId, focus, changed, null);
    }

    /**
     * @param diagrams die Bildgenerierung (Zeilen „Bildgenerierung“, wie Podcast und {@code schaubild_zeichnen});
     *                 {@code null} ohne {@value #GRAPHIC_DRAW}
     */
    public DocumentChatTools(ChatArtifactStore store, Path folder, String chatId, Supplier<String> focus,
                             Consumer<ChatArtifact> changed,
                             com.aresstack.spaceharvester.app.chat.ModelChatTools.Diagrams diagrams) {
        this.diagrams = diagrams;
        this.store = store;
        this.folder = folder;
        this.chatId = chatId;
        this.focus = focus == null ? () -> null : focus;
        this.changed = changed == null ? artifact -> { } : changed;
    }

    /** Die Bestätigung jedes Löschens durch die KI; {@code null} heißt: nie löschen. */
    public DocumentChatTools deleteConsent(DeleteConsent consent) {
        this.deleteConsent = consent == null ? (artifact, question) -> false : consent;
        return this;
    }

    /** Die Rückfrage vor dem Ändern fremder Artefakte; {@code null} heißt: nie Fremdes ändern. */
    public DocumentChatTools writeConsent(WriteConsent consent) {
        this.writeConsent = consent == null ? (artifact, question) -> Permission.NO : consent;
        return this;
    }

    /** Die Namen der Chats für die Rückfragen (Ersteller eines Artefakts). */
    public DocumentChatTools chatTitles(Function<String, String> titles) {
        this.chatTitles = titles == null ? id -> null : titles;
        return this;
    }

    /** Schließt die Unteraufträge des Chat-Turns an; erst dann gibt es {@value #MERGE}. */
    public DocumentChatTools subTasks(SubTasks tasks) {
        this.subTasks = tasks;
        return this;
    }

    public static boolean handles(String name) {
        return NAMES.contains(name);
    }

    public List<AiChat.Tool> definitions() {
        List<AiChat.Tool> all = new ArrayList<>(documentDefinitions());
        if (diagrams != null) {
            all.add(tool(GRAPHIC_DRAW, "Zeichnet eine Grafik für ein Dokument (Karten mit Symbolen, Pfeilen, kurzen "
                    + "Beschriftungen) mit dem Modell der Bildgenerierung und legt sie als Grafik des Chats an.",
                    "\"titel\":{\"type\":\"string\"},\"inhalt\":{\"type\":\"string\",\"description\":"
                            + "\"Fakten und Zusammenhänge, die die Grafik zeigen soll\"}", List.of("titel", "inhalt")));
        }
        all.add(tool(GRAPHIC_CREATE, "Legt eine Grafik an, die du selbst schreibst: als SVG, als draw.io-XML oder als "
                + "Mermaid (genau eines davon); draw.io und Mermaid werden gezeichnet und als SVG gespeichert.",
                "\"titel\":{\"type\":\"string\"}," + DIAGRAM_SOURCES, List.of("titel")));
        String graphic = "\"grafik\":{\"type\":\"string\",\"description\":\"Kennung der Grafik, etwa G1; leer "
                + "lassen, wenn der Benutzer gerade eine geöffnet hat\"}";
        all.add(tool(GRAPHIC_ELEMENTS, "Listet die Elemente einer Grafik mit Kennung (e1, e2, …), Art, Text und "
                + "Lage; Gruppen mit eingerückten Teilen.", graphic, List.of()));
        all.add(tool(GRAPHIC_READ, "Liest das SVG einer Grafik, so viel wie in die Anfrage passt; mit element nur "
                + "dieses Element.", graphic + ",\"element\":{\"type\":\"string\"},\"versatz\":{\"type\":"
                + "\"integer\",\"minimum\":0}", List.of()));
        all.add(tool(GRAPHIC_ELEMENT_REPLACE, "Ersetzt ein Element einer Grafik durch neues SVG (ein oder mehrere "
                + "Elemente); leeres svg löscht es. Das übrige SVG bleibt unverändert.", graphic
                + ",\"element\":{\"type\":\"string\",\"description\":\"Kennung aus grafik_elemente, etwa e3\"},"
                + "\"svg\":{\"type\":\"string\",\"description\":\"etwa <rect …/> oder <g>…</g>\"}",
                List.of("element", "svg")));
        all.add(tool(GRAPHIC_REPLACE, "Ersetzt das ganze SVG einer Grafik (für einen Umbau des Ganzen), aus SVG, "
                + "draw.io-XML oder Mermaid (genau eines davon).", graphic + "," + DIAGRAM_SOURCES, List.of()));
        all.add(tool(GRAPHIC_EMBED, "Bindet eine Grafik am Ende eines Abschnitts ein (ohne abschnitt: am Ende des "
                + "Dokuments), als Verweis (keine Kopie): wird die Grafik später geändert, stimmt das Dokument von "
                + "selbst.", DOC + "," + SECTION
                + ",\"grafik\":{\"type\":\"string\",\"description\":\"Kennung der Grafik, etwa G1\"}",
                List.of("grafik")));
        all.add(tool(REMOVE, "Löscht ein Dokument oder eine Grafik, etwa ein doppeltes. Vor jedem Löschen fragt die "
                + "App den Benutzer; erst nach seiner Bestätigung geht es in den Papierkorb (bis zum nächsten Start "
                + "wiederherstellbar). Je Aufruf eine Kennung. Bücher lassen sich nicht löschen.",
                "\"kennung\":{\"type\":\"string\",\"description\":\"Kennung des Dokuments oder der Grafik, etwa D2 "
                        + "oder G1\"}", List.of("kennung")));
        if (subTasks != null) {
            all.add(tool(MERGE, "Führt zwei Dokumente abschnittsweise zusammen: arbeitet die Quelle Abschnitt für "
                    + "Abschnitt in das Ziel ein und prüft, dass keine Aussage verloren geht. Das Ziel bleibt (eine "
                    + "neue Revision, rückgängig machbar), die Quelle kommt nach Bestätigung des Benutzers in den Papierkorb. Nur Dokumente, keine "
                    + "Bücher oder Grafiken.", "\"ziel\":{\"type\":\"string\",\"description\":\"Kennung des "
                    + "Dokuments, das bleibt, etwa D1\"},\"quelle\":{\"type\":\"string\",\"description\":"
                    + "\"Kennung des Dokuments, das eingearbeitet und nach Bestätigung des Benutzers entfernt wird, etwa D2\"},\"titel\":"
                    + "{\"type\":\"string\",\"description\":\"neuer Titel des Ziels, wenn gewünscht\"}",
                    List.of("ziel", "quelle")));
        }
        return all;
    }

    private List<AiChat.Tool> documentDefinitions() {
        return List.of(
                tool(LIST, "Listet die Dokumente dieses Chats mit Kennung, Titel und Umfang.", "{}", List.of()),
                tool(CREATE, "Legt ein neues Dokument an; nur, wenn es noch keines gibt oder der Benutzer "
                        + "ausdrücklich ein neues verlangt. Ein vorhandenes Dokument wird nie neu angelegt, sondern "
                        + "mit abschnitt_ersetzen, text_ersetzen und abschnitt_einfuegen geändert. Optional mit "
                        + "erstem Text, am besten nur der Gliederung aus Überschriften; die Abschnitte danach "
                        + "einzeln füllen.",
                        "\"titel\":{\"type\":\"string\"},\"text\":{\"type\":\"string\",\"description\":"
                                + "\"Markdown, etwa die Überschriften der Gliederung\"},\"" + NEW
                                + "\":{\"type\":\"boolean\",\"description\":\"true nur, wenn der Benutzer "
                                + "ausdrücklich ein neues oder weiteres Dokument verlangt hat, obwohl es schon eines "
                                + "mit diesem Titel gibt\"}", List.of("titel")),
                tool(OUTLINE, "Zeigt die Gliederung eines Dokuments: je Abschnitt Kennung, Überschrift und "
                        + "Wortzahl.", DOC, List.of()),
                tool(READ, "Liest einen Abschnitt (Überschrift und Text), so viel, wie in die Anfrage passt; "
                        + "ohne abschnitt das ganze Dokument mit allen Abschnitten. Langes mit versatz weiterlesen.",
                        DOC + "," + SECTION + ",\"versatz\":{\"type\":\"integer\",\"minimum\":0}", List.of()),
                tool(REPLACE, "Ersetzt den Text eines Abschnitts; die Überschrift bleibt. Unterüberschriften im "
                        + "Text werden eigene neue Abschnitte.", DOC + "," + SECTION
                        + ",\"text\":{\"type\":\"string\",\"description\":\"neuer Text in Markdown, ohne die "
                        + "Überschrift des Abschnitts\"}", List.of("abschnitt", "text")),
                tool(REPLACE_TEXT, "Ersetzt eine wörtliche Textstelle in einem Abschnitt, für ein Wort, eine Zahl "
                        + "oder einen Satz. Die Stelle muss genau einmal vorkommen.", DOC + "," + SECTION
                        + ",\"suchen\":{\"type\":\"string\",\"description\":\"die Stelle wörtlich wie in "
                        + "abschnitt_lesen\"},\"ersetzen\":{\"type\":\"string\"}",
                        List.of("abschnitt", "suchen", "ersetzen")),
                tool(INSERT, "Fügt einen neuen Abschnitt nach einem vorhandenen ein; ohne 'nach' an den Anfang.",
                        DOC + ",\"nach\":{\"type\":\"string\",\"description\":\"Kennung des Abschnitts davor\"},"
                                + "\"ueberschrift\":{\"type\":\"string\"},\"ebene\":{\"type\":\"integer\","
                                + "\"description\":\"1 bis 6, wie die Zahl der # (ohne Angabe wie davor)\"},"
                                + "\"text\":{\"type\":\"string\"}", List.of("ueberschrift")),
                tool(DELETE, "Löscht einen Abschnitt.", DOC + "," + SECTION, List.of("abschnitt")),
                tool(RENAME, "Ändert nur die Überschrift eines Abschnitts, wahlweise auch die Ebene.",
                        DOC + "," + SECTION + ",\"ueberschrift\":{\"type\":\"string\"},"
                                + "\"ebene\":{\"type\":\"integer\"}", List.of("abschnitt", "ueberschrift")),
                tool(MOVE, "Setzt einen Abschnitt hinter einen anderen; ohne 'nach' an den Anfang.",
                        DOC + "," + SECTION + ",\"nach\":{\"type\":\"string\"}", List.of("abschnitt")));
    }

    private static AiChat.Tool tool(String name, String description, String properties, List<String> required) {
        String props = properties.equals("{}") ? "" : properties;
        String requiredJson = required.isEmpty() ? "" : ",\"required\":[\"" + String.join("\",\"", required) + "\"]";
        return new AiChat.Tool(name, description,
                "{\"type\":\"object\",\"properties\":{" + props + "}" + requiredJson + "}");
    }

    /** Kurz für die Statuszeile, ohne Argumente des Modells. */
    public static String describe(String name) {
        return switch (name) {
            case LIST -> "Dokumente werden aufgelistet";
            case CREATE -> "Dokument wird angelegt";
            case OUTLINE -> "Gliederung wird gelesen";
            case READ -> "Abschnitt wird gelesen";
            case REPLACE, REPLACE_TEXT -> "Abschnitt wird überarbeitet";
            case INSERT -> "Abschnitt wird eingefügt";
            case DELETE -> "Abschnitt wird gelöscht";
            case RENAME -> "Überschrift wird geändert";
            case MOVE -> "Abschnitt wird verschoben";
            case GRAPHIC_DRAW -> "Grafik wird gezeichnet …";
            case GRAPHIC_CREATE -> "Grafik wird angelegt";
            case GRAPHIC_EMBED -> "Grafik wird eingebunden";
            case GRAPHIC_ELEMENTS, GRAPHIC_READ -> "Grafik wird gelesen";
            case GRAPHIC_ELEMENT_REPLACE, GRAPHIC_REPLACE -> "Grafik wird geändert";
            case MERGE -> "Führt Dokumente zusammen …";
            case REMOVE -> "Löschen wird bestätigt";
            default -> "Werkzeug";
        };
    }

    /**
     * Die Regeln für die Systemnachricht samt der Gliederung des gerade geöffneten Dokuments (ADR 0033: Was der
     * Benutzer sieht, sieht der Bot).
     */
    public String rules() {
        StringBuilder out = new StringBuilder(RULES);
        if (subTasks != null) {
            out.append('\n').append(MERGE_RULE);
        }
        List<ChatArtifact> artifacts = store.list(folder, chatId);
        if (!artifacts.isEmpty()) {
            out.append("\n\n").append(grouped(artifacts));
        }
        ChatArtifact open = focused();
        if (open != null && open.kind() == ChatArtifact.Kind.DOCUMENT) {
            out.append("\n\nDer Benutzer hat gerade ").append(open.id()).append(" „").append(open.title())
                    .append("“ geöffnet. Gliederung:\n").append(outline(open));
            return out.toString();
        }
        // Ohne geöffnetes Dokument ist das einzige gemeint, das dieser Chat angelegt hat: Mit der Gliederung vor
        // Augen ist Ändern so nah wie Anlegen (Angelo 04.12.2026). Dokumente anderer Chats zieht das nicht heran.
        List<ChatArtifact> documents = artifacts.stream()
                .filter(artifact -> artifact.kind() == ChatArtifact.Kind.DOCUMENT && own(artifact)).toList();
        if (documents.size() == 1) {
            ChatArtifact only = documents.get(0);
            out.append("\n\nAn ").append(only.id()).append(" „").append(only.title())
                    .append("“ wird weitergearbeitet. Gliederung:\n").append(outline(only));
        }
        return out.toString();
    }

    /** Führt einen Aufruf aus; immer Text für das Modell, nie eine Ausnahme. */
    public String run(AiChat.ToolCall call) {
        JsonNode arguments;
        try {
            String raw = call.argumentsJson();
            arguments = JSON.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (JacksonException e) {
            return "Die Argumente sind kein gültiges JSON.";
        }
        try {
            return switch (call.name()) {
                case LIST -> list();
                case CREATE -> create(arguments);
                case OUTLINE -> withDocument(arguments, DocumentChatTools::outline);
                case READ -> withDocument(arguments, document -> read(document, text(arguments, "abschnitt"),
                        Math.max(0, arguments.path("versatz").asInt(0))));
                case REPLACE -> edit(arguments, "Text ersetzt", doc ->
                        doc.replaceText(text(arguments, "abschnitt"), text(arguments, "text")));
                case REPLACE_TEXT -> edit(arguments, "Textstelle ersetzt", doc -> doc.replaceLiteral(
                        text(arguments, "abschnitt"), raw(arguments, "suchen"), raw(arguments, "ersetzen")));
                case INSERT -> edit(arguments, "Abschnitt eingefügt", doc -> doc.insertAfter(
                        text(arguments, "nach"), arguments.path("ebene").asInt(0), text(arguments, "ueberschrift"),
                        text(arguments, "text")));
                case DELETE -> edit(arguments, "Abschnitt gelöscht", doc -> doc.delete(text(arguments, "abschnitt")));
                case RENAME -> edit(arguments, "Überschrift geändert", doc -> doc.rename(
                        text(arguments, "abschnitt"), text(arguments, "ueberschrift"),
                        arguments.path("ebene").asInt(0)));
                case MOVE -> edit(arguments, "Abschnitt verschoben", doc -> doc.move(
                        text(arguments, "abschnitt"), text(arguments, "nach")));
                case GRAPHIC_DRAW -> draw(arguments);
                case GRAPHIC_CREATE -> createGraphic(text(arguments, "titel"), graphicSvg(arguments));
                case GRAPHIC_EMBED -> embed(arguments);
                case GRAPHIC_ELEMENTS -> withGraphic(arguments, graphic -> graphic.id() + " „" + graphic.title()
                        + "“, Stand " + graphic.revision() + ":\n" + SvgElements.listing(graphic.current().svg()));
                case GRAPHIC_READ -> withGraphic(arguments, graphic -> readSvg(graphic, text(arguments, "element"),
                        arguments.path("versatz").asInt(0)));
                case GRAPHIC_ELEMENT_REPLACE -> changeGraphic(arguments, "Element " + text(arguments, "element")
                        + " ersetzt", svg -> SvgElements.replace(svg, text(arguments, "element"),
                        raw(arguments, "svg")));
                case GRAPHIC_REPLACE -> {
                    String svg = graphicSvg(arguments);
                    yield changeGraphic(arguments, "SVG ersetzt", old -> wholeSvg(svg));
                }
                case MERGE -> merge(arguments);
                case REMOVE -> remove(text(arguments, "kennung"));
                default -> "Unbekanntes Werkzeug.";
            };
        } catch (SectionDocument.SectionException invalid) {
            return "Fehler: " + invalid.getMessage();
        } catch (SvgElements.SvgException invalid) {
            return "Fehler: " + invalid.getMessage();
        } catch (RuntimeException failed) {
            return "Fehler: Das Werkzeug ist gescheitert (" + failed.getClass().getSimpleName() + ").";
        }
    }

    /**
     * Die Zeilen unter der Antwort: je angelegtem oder geändertem Artefakt sein Titel als Link, ein Klick öffnet den
     * Reiter (ADR 0045, Abschnitt 5); leer, wenn dieser Turn nichts geschrieben hat.
     */
    public String footer() {
        return footer("");
    }

    /**
     * Wie {@link #footer()}, aber jedes Dokument und jede Grafik genau einmal (Angelo 04.12.2026: dasselbe Dokument
     * stand zweimal unter der Antwort, beide Zeilen aus diesen Verweisen): Gleiche Art und gleicher Titel ergeben eine
     * Zeile, verlinkt auf das zuletzt geschriebene; was {@code answer} schon verlinkt, steht nicht noch einmal darunter.
     */
    public String footer(String answer) {
        String text = answer == null ? "" : answer;
        Map<String, String> lines = new LinkedHashMap<>();
        synchronized (touched) {
            // Nur Verweise, nie der Inhalt (Angelo 27.11.2026): der Chat bleibt kurz und der Verlauf spart Kontext.
            touched.forEach((id, title) -> {
                String label = (id.startsWith("G") ? "Grafik: [" : "Dokument: [") + title.replace("]", ")") + "]";
                lines.put(label, id);
            });
        }
        StringBuilder out = new StringBuilder();
        lines.forEach((label, id) -> {
            String target = "(" + LINK_SCHEME + id + ")";
            if (!text.contains("](" + LINK_SCHEME + id + ")")) {
                out.append(label).append(target).append("  \n");
            }
        });
        return out.isEmpty() ? "" : "\n\n" + out.toString().stripTrailing() + "\n";
    }

    /** Ob dieser Turn das Dokument mit genau diesem Titel angelegt oder geändert hat. */
    public boolean wrote(String title) {
        synchronized (touched) {
            return touched.containsValue(title);
        }
    }

    /**
     * Wörter, die eine Änderung am Wortlaut melden („wurde … lockerer formuliert“), aber auch in einer gewöhnlichen
     * Antwort vorkommen („ich habe es kürzer formuliert“): Sie zählen nur in einem Satz, der ein Artefakt nennt.
     */
    private static final Set<String> WORDING = new java.util.LinkedHashSet<>(List.of("formuliert", "umformuliert",
            "gestaltet", "erweitert", "gekürzt", "korrigiert", "umgeschrieben"));

    /** Ein Satz, der eine Änderung als erledigt meldet („habe … angepasst“, „wurde … ergänzt“). */
    private static final java.util.regex.Pattern CLAIM = java.util.regex.Pattern.compile(
            "\\b(habe|hab|wurde|wurden|ist jetzt|sind jetzt)\\b[^.!?\\n]{0,160}\\b(erstellt|angelegt|geändert|angepasst|"
                    + "eingebunden|ersetzt|eingefügt|hinzugefügt|gelöscht|entfernt|aktualisiert|überarbeitet|ergänzt|"
                    + "umbenannt|verschoben|gefüllt|" + String.join("|", DocumentChatTools.WORDING) + ")\\b",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    /** Wovon eine Änderungsmeldung handeln muss, damit sie das Schreiben betrifft: ein Artefakt des Chats. */
    private static final java.util.regex.Pattern ARTIFACT = java.util.regex.Pattern.compile(
            "\\b(Dokument\\w*|Abschnitt\\w*|Grafik\\w*|Kapitel\\w*|Gliederung\\w*|Überschrift\\w*|Artefakt\\w*|"
                    + "Flyer\\w*|Brief\\w*|Konzept\\w*|Bericht\\w*|Schaubild\\w*|Diagramm\\w*|Skizze\\w*|[DG]\\d+|a\\d+|e\\d+)\\b",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    /**
     * Ob {@code answer} eine Änderung an einem Dokument oder einer Grafik meldet, obwohl dieser Zug nichts geschrieben
     * hat (Angelo 27.11.2026: „habe den Abschnitt angepasst“ ohne einen Aufruf). Echttest 04.12.2026: „Der Abschnitt
     * über das Gießen wurde dem Dokument hinzugefügt“ und „… wurde in einem lockereren Ton formuliert“ kamen ohne
     * einen Aufruf und galten nicht als Meldung, weil die Wörter fehlten.
     *
     * <p>Nur eine Meldung über ein Artefakt zählt: eine in der ersten Person („habe … angepasst“) oder ein Satz, der
     * ein Dokument, einen Abschnitt, eine Grafik oder eine ihrer Kennungen nennt. Ein Satz über die Fachwelt („Die
     * Stammsätze wurden um die Dispo-Sätze ergänzt“) ist keine Behauptung, geschrieben zu haben: Angelo 03.12.2026
     * fragte mit eingeschaltetem „Schreiben“ nach dem HKR; jede Erklärung mit „wurden … aktualisiert“ wurde bis
     * dahin zurückgezogen, und das Modell sollte eine Änderung ausführen, die niemand verlangt hatte.
     */
    public boolean claimsWithoutWriting(String answer) {
        synchronized (touched) {
            if (!touched.isEmpty()) {
                return false;
            }
        }
        if (answer == null) {
            return false;
        }
        java.util.regex.Matcher claim = CLAIM.matcher(answer);
        while (claim.find()) {
            String opener = claim.group(1).toLowerCase(java.util.Locale.ROOT);
            if (opener.startsWith("hab") && !WORDING.contains(claim.group(2).toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
            if (ARTIFACT.matcher(sentenceAround(answer, claim.start(), claim.end())).find()) {
                return true;
            }
        }
        return false;
    }

    /** Der Satz (bis Punkt, Ausrufe-, Fragezeichen oder Zeilenende) um den Bereich {@code start}–{@code end}. */
    private static String sentenceAround(String text, int start, int end) {
        int from = start;
        while (from > 0 && ".!?\n".indexOf(text.charAt(from - 1)) < 0) {
            from--;
        }
        int to = end;
        while (to < text.length() && ".!?\n".indexOf(text.charAt(to)) < 0) {
            to++;
        }
        return text.substring(from, to);
    }

    /** {@code base} samt den Schreibwerkzeugen. */
    public ChatToolset attach(ChatToolset base) {
        return attach(base, NAMES);
    }

    /** Die Werkzeuge, die nur lesen: auflisten, Gliederung, Abschnitt, Grafik-Elemente und SVG. */
    private static final Set<String> READING = Set.of(LIST, OUTLINE, READ, GRAPHIC_ELEMENTS, GRAPHIC_READ);

    /**
     * {@code base} samt nur den lesenden Werkzeugen (ohne Schreibumgebung, Angelo 04.12.2026: gezogene Artefakte muss
     * das Modell lesen können, etwa um doppelte zu finden); ändern geht damit nicht.
     */
    public ChatToolset attachReading(ChatToolset base) {
        return attach(base, READING);
    }

    private ChatToolset attach(ChatToolset base, Set<String> names) {
        return new ChatToolset() {
            @Override
            public List<AiChat.Tool> definitions() {
                List<AiChat.Tool> all = new ArrayList<>(base.definitions());
                DocumentChatTools.this.definitions().stream().filter(tool -> names.contains(tool.name()))
                        .forEach(all::add);
                return all;
            }

            @Override
            public String run(AiChat.ToolCall call) {
                return names.contains(call.name()) ? DocumentChatTools.this.run(call) : base.run(call);
            }

            @Override
            public String describe(AiChat.ToolCall call) {
                return names.contains(call.name()) ? DocumentChatTools.describe(call.name()) : base.describe(call);
            }

            @Override
            public String viewContext() {
                return base.viewContext();
            }

            @Override
            public String viewIdentity() {
                return base.viewIdentity();
            }

            @Override
            public void modelSelected(String model) {
                base.modelSelected(model);
            }

            @Override
            public void cancel() {
                base.cancel();
            }

            @Override
            public void questionEnded() {
                base.questionEnded();
            }
        };
    }

    // ------------------------------------------------------------------ Werkzeuge

    /**
     * Kennung, Titel und Gliederung des Dokuments mit genau diesem Titel, wie {@value #OUTLINE} sie zeigt; {@code null},
     * wenn der Chat keines hat.
     */
    public String outlineOf(String title) {
        return store.list(folder, chatId).stream()
                .filter(artifact -> artifact.kind() == ChatArtifact.Kind.DOCUMENT && artifact.title().equals(title))
                .findFirst().map(artifact -> artifact.id() + " „" + artifact.title() + "“:\n" + outline(artifact))
                .orElse(null);
    }

    private String list() {
        List<ChatArtifact> artifacts = store.list(folder, chatId);
        return artifacts.isEmpty() ? "Dieser Chat hat noch keine Dokumente. Mit dokument_anlegen beginnen."
                : grouped(artifacts);
    }

    private String create(JsonNode arguments) {
        String title = text(arguments, "titel");
        if (title.isEmpty()) {
            return "Fehler: 'titel' fehlt.";
        }
        // Angelo 04.12.2026: Auf „ändere …“ legte das Modell ein zweites Dokument mit demselben Titel an; der Aufruf
        // ging ohne Einwand durch. Jetzt bleibt es beim vorhandenen, außer das Modell verlangt ausdrücklich ein neues.
        ChatArtifact existing = arguments.path(NEW).asBoolean(false) ? null : sameTitle(title);
        if (existing != null) {
            return "Nichts angelegt: Dokument " + existing.id() + " „" + existing.title() + "“ gibt es schon, Stand "
                    + existing.revision() + ". Gliederung:\n" + outline(existing) + "\nÄndere dieses Dokument: "
                    + "einen vorhandenen Abschnitt mit " + REPLACE + " oder " + REPLACE_TEXT + ", neuen Inhalt mit "
                    + INSERT + " (nach = Kennung des Abschnitts davor). Nur wenn der Benutzer ausdrücklich ein "
                    + "weiteres Dokument mit diesem Titel verlangt hat: " + CREATE + " mit " + NEW + "=true.";
        }
        ChatArtifact created = store.createDocument(folder, chatId, title, raw(arguments, "text"),
                ChatArtifact.Origin.AI);
        if (created == null) {
            return "Fehler: Das Dokument konnte nicht gespeichert werden (kein Datenordner).";
        }
        report(created);
        List<SectionDocument.Section> sections = created.document().sections();
        remember(created.id(), sections.stream().map(SectionDocument.Section::id).toList());
        return "Dokument " + created.id() + " „" + created.title() + "“ angelegt" + (sections.isEmpty()
                ? ", noch leer. Weiter mit abschnitt_einfuegen ohne 'nach'."
                : " mit " + sections.size() + " Abschnitten. Gliederung:\n" + outline(created.document())
                + "\nJetzt die Abschnitte einzeln mit abschnitt_ersetzen füllen.");
    }

    /**
     * Ob dieser Chat das Artefakt ohne Frage ändern darf: Er hat es angelegt oder ist dauerhaft dafür freigegeben (ADR
     * 0058 §2). Die eine Stelle für diese Frage; nur an solchen Artefakten arbeitet das Modell von selbst weiter
     * (Angelo 04.12.2026: der Chat soll nicht anfangen, alte Dokumente zu überschreiben). Eine spätere Gliederung der
     * Rechte ändert nur diese Stelle.
     */
    private boolean own(ChatArtifact artifact) {
        return chatId != null && (chatId.equals(artifact.chatId())
                || artifact.granted(chatId, ChatArtifact.Right.WRITE));
    }

    /**
     * Prüft vor einem ändernden Aufruf, ob dieser Chat {@code artifact} ändern darf (ADR 0058 §3); {@code null} heißt
     * ja, sonst die Meldung an das Modell. Bei einem fremden Artefakt fragt die App den Benutzer genau einmal je
     * Artefakt und Antwort; weitere Aufrufe, auch gleichzeitige, warten auf diese eine Antwort.
     */
    private String refusal(ChatArtifact artifact) {
        if (own(artifact)) {
            return null;
        }
        String key = artifact.id().toUpperCase(java.util.Locale.ROOT);
        java.util.concurrent.CompletableFuture<Permission> mine = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<Permission> asked = permissions.putIfAbsent(key, mine);
        Permission permission;
        if (asked == null) {
            permission = Permission.NO;
            try {
                Permission chosen = writeConsent.ask(artifact, writeQuestion(artifact));
                permission = chosen == null ? Permission.NO : chosen;
                if (permission == Permission.ALWAYS) {
                    ChatArtifactStore.WriteResult granted = store.grant(folder, chatId, artifact.id(), chatId,
                            ChatArtifact.Right.WRITE);
                    if (!granted.success()) {
                        // Nicht eingetragen: Für diese Antwort gilt die Erlaubnis trotzdem, die nächste fragt wieder.
                        permission = Permission.ONCE;
                    }
                }
            } catch (RuntimeException failed) {
                permission = Permission.NO;
            } finally {
                // Immer abschließen: Wartende Aufrufe derselben Antwort dürfen nie ohne Ende hängen.
                mine.complete(permission);
            }
        } else {
            try {
                permission = asked.get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                permission = Permission.NO;
            } catch (java.util.concurrent.ExecutionException failed) {
                permission = Permission.NO;
            }
        }
        if (permission != Permission.NO) {
            return null;
        }
        return "Nicht geändert: Der Benutzer hat nicht erlaubt, dass dieser Chat " + artifact.id() + " „"
                + artifact.title() + "“ ändert. Lege kein Ersatzdokument und keine Kopie an und schreibe den Inhalt "
                + "nicht anderswohin. Sage dem Benutzer in einem Satz, dass nichts geändert wurde.";
    }

    /** Der Satz der gelben Blase: welches Artefakt dieser Chat ändern möchte und woher es stammt (ADR 0058 §3). */
    private String writeQuestion(ChatArtifact artifact) {
        return "Dieser Chat möchte " + (artifact.kind() == ChatArtifact.Kind.GRAPHIC ? "die Grafik " : "das Dokument ")
                + artifact.id() + " „" + artifact.title() + "“ ändern. Es stammt " + origin(artifact) + ".";
    }

    /** Woher ein Artefakt stammt, für die Rückfragen: aus dem Chat „…“ oder ohne Ersteller. */
    private String origin(ChatArtifact artifact) {
        String creator = artifact.chatId();
        if (creator == null || creator.isBlank()) {
            return "ohne Ersteller (vor der Freigabe angelegt)";
        }
        String name;
        try {
            name = chatTitles.apply(creator);
        } catch (RuntimeException failed) {
            name = null;
        }
        return name == null || name.isBlank() ? "aus einem Chat, den es nicht mehr gibt" : "aus dem Chat „" + name + "“";
    }

    /**
     * {@value #REMOVE} (ADR 0058 §4): jedes Löschen nur nach eigener roter Bestätigung, auch beim eigenen oder
     * freigegebenen Artefakt; nichts wird gemerkt. Bestätigt geht es in den Papierkorb wie über den Knopf der Ansicht.
     */
    private String remove(String id) {
        if (id.isEmpty()) {
            return "Fehler: 'kennung' fehlt (etwa D2 oder G1, aus " + LIST + ").";
        }
        ChatArtifact artifact = store.read(folder, chatId, id);
        if (artifact == null) {
            return "Fehler: '" + id + "' gibt es in diesem Projekt nicht. Mit " + LIST + " nachsehen.";
        }
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            return "Nicht gelöscht: " + artifact.id() + " „" + artifact.title() + "“ ist ein Buch; Bücher entstehen "
                    + "nicht im Chat und lassen sich hier nicht löschen. Der Benutzer kann es in der Liste "
                    + "„Artefakte“ selbst löschen.";
        }
        boolean allowed;
        try {
            allowed = deleteConsent.allows(artifact, deleteQuestion(artifact));
        } catch (RuntimeException failed) {
            allowed = false;
        }
        if (!allowed) {
            return "Nicht gelöscht: Der Benutzer hat das Löschen von " + artifact.id() + " „" + artifact.title()
                    + "“ nicht bestätigt. Lösche es nicht auf anderem Weg.";
        }
        // Nur der Stand, den der Benutzer in der roten Blase gesehen hat: Hat jemand dazwischen geschrieben, bleibt es.
        ChatArtifactStore.WriteResult deleted = store.delete(folder, chatId, artifact.id(), artifact.revision());
        if (!deleted.success()) {
            return "Nicht gelöscht: " + deleted.reason() + " Frage den Benutzer, ob es trotzdem weg soll.";
        }
        synchronized (touched) {
            touched.remove(artifact.id());
        }
        // Die Ansicht erfährt es über den Speicher (wie beim Knopf der Ansicht); der Reiter schließt sich dort.
        return "Gelöscht: " + artifact.id() + " „" + artifact.title() + "“ liegt im Papierkorb (bis zum nächsten "
                + "Start wiederherstellbar).";
    }

    /** Eine Anzahl mit dem passenden Wort: „1 Abschnitt“, „2 Abschnitte“. */
    static String count(int number, String one, String many) {
        return number + " " + (number == 1 ? one : many);
    }

    /**
     * Der Text der roten Blase (ADR 0058 §4): Kennung, Titel, Art, Umfang, letzte Änderung und Ersteller, damit sich
     * Doppelte gleichen Titels unterscheiden lassen; bei einer Grafik die Dokumente, die sie einbinden.
     */
    private String deleteQuestion(ChatArtifact artifact) {
        boolean graphic = artifact.kind() == ChatArtifact.Kind.GRAPHIC;
        StringBuilder out = new StringBuilder("Soll ").append(graphic ? "die Grafik " : "das Dokument ")
                .append(artifact.id()).append(" „").append(artifact.title()).append("“ (");
        if (graphic) {
            int elements;
            try {
                elements = SvgElements.list(artifact.current().svg()).size();
            } catch (RuntimeException unreadable) {
                elements = 0;
            }
            out.append(count(elements, "Element", "Elemente"));
        } else {
            out.append(count(artifact.document().sections().size(), "Abschnitt", "Abschnitte")).append(", ")
                    .append(count(artifact.document().words(), "Wort", "Wörter"));
        }
        out.append(", zuletzt geändert ").append(CHANGED.format(java.time.Instant.ofEpochMilli(artifact.current().at())
                .atZone(java.time.ZoneId.systemDefault()))).append(", ").append(origin(artifact))
                .append(") gelöscht werden?");
        if (graphic) {
            List<String> users = store.list(folder, chatId).stream()
                    .filter(each -> each.kind() == ChatArtifact.Kind.DOCUMENT
                            && GraphicReferences.ids(each.document().markdown()).contains(artifact.id()))
                    .map(each -> each.id() + " „" + each.title() + "“").toList();
            if (!users.isEmpty()) {
                out.append(" Eingebunden in ").append(String.join(", ", users)).append('.');
            }
        }
        out.append(" Es geht in den Papierkorb und ist bis zum nächsten Start wiederherstellbar.");
        return out.toString();
    }

    /**
     * Das Dokument mit diesem Titel (ohne Groß-/Kleinschreibung und Leerraum am Rand), das dieser Chat angelegt hat,
     * sonst {@code null}.
     */
    private ChatArtifact sameTitle(String title) {
        return store.list(folder, chatId).stream()
                .filter(artifact -> artifact.kind() == ChatArtifact.Kind.DOCUMENT && own(artifact)
                        && artifact.title().strip().equalsIgnoreCase(title))
                .reduce((first, last) -> last).orElse(null);
    }

    private String draw(JsonNode arguments) {
        String title = text(arguments, "titel");
        String material = text(arguments, "inhalt");
        if (material.isEmpty()) {
            return "Fehler: Gib im Feld inhalt an, was die Grafik zeigen soll.";
        }
        java.util.Optional<String> svg;
        try {
            svg = diagrams.compose(title.isEmpty() ? material : title, material);
        } catch (RuntimeException failed) {
            return "Fehler: Die Bildgenerierung ist gescheitert (" + failed.getClass().getSimpleName() + ").";
        }
        if (svg.isEmpty() || svg.get().isBlank()) {
            return "Keine Grafik: Unter Einstellungen › KI-Dienst › Modelle ist keine Bildgenerierung eingerichtet, "
                    + "oder das Modell lieferte keinen brauchbaren Plan. Mit grafik_anlegen selbst ein SVG schreiben "
                    + "oder es dem Benutzer sagen.";
        }
        return createGraphic(title.isEmpty() ? "Grafik" : title, svg.get());
    }

    private String createGraphic(String title, String svg) {
        if (title.isEmpty()) {
            return "Fehler: 'titel' fehlt.";
        }
        String content = svg == null ? "" : svg.strip();
        int start = content.indexOf("<svg");
        int end = content.lastIndexOf("</svg>");
        if (start < 0 || end < start) {
            return "Fehler: 'svg' enthält kein vollständiges SVG (<svg …>…</svg>).";
        }
        ChatArtifact created = store.createGraphic(folder, chatId, title, content.substring(start, end + 6),
                ChatArtifact.Origin.AI);
        if (created == null) {
            return "Fehler: Die Grafik konnte nicht gespeichert werden (kein Datenordner).";
        }
        report(created);
        return "Grafik " + created.id() + " „" + created.title() + "“ angelegt. Mit grafik_einbinden in einen "
                + "Abschnitt setzen.";
    }

    /**
     * Das SVG einer neuen oder ersetzten Grafik aus genau einem der Felder svg, drawio oder mermaid (Angelo 04.12.2026:
     * draw.io als eigene Grafik). draw.io und Mermaid zeichnen dieselben Bibliotheken wie die Anzeige; was sich nicht
     * zeichnen lässt, geht mit dem Grund an das Modell zurück.
     */
    private static String graphicSvg(JsonNode arguments) {
        String drawio = raw(arguments, "drawio");
        String mermaid = raw(arguments, "mermaid");
        String svg = raw(arguments, "svg");
        int given = (blank(drawio) ? 0 : 1) + (blank(mermaid) ? 0 : 1) + (blank(svg) ? 0 : 1);
        if (given > 1) {
            throw new SvgElements.SvgException("Gib genau eines von 'svg', 'drawio' oder 'mermaid' an.");
        }
        try {
            if (!blank(drawio)) {
                return DiagramSources.svg(MermaidDiagramPanel.Kind.DRAWIO, drawio);
            }
            if (!blank(mermaid)) {
                return DiagramSources.svg(MermaidDiagramPanel.Kind.MERMAID, mermaid);
            }
        } catch (IllegalStateException e) {
            System.getLogger(DocumentChatTools.class.getName()).log(System.Logger.Level.WARNING,
                    "Grafik aus " + (blank(drawio) ? "Mermaid" : "draw.io") + " nicht zeichenbar: " + e.getMessage());
            throw new SvgElements.SvgException((blank(drawio) ? "Mermaid" : "draw.io") + " lässt sich nicht zeichnen: "
                    + e.getMessage() + ". Berichtige den Quelltext und rufe das Werkzeug erneut auf."
                    + (blank(drawio) ? "" : " " + DRAWIO_FORM));
        }
        return svg;
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    /** Das vollständige SVG aus {@code text}, oder ein Fehler für das Modell. */
    private static String wholeSvg(String text) {
        String content = text == null ? "" : text.strip();
        int start = content.indexOf("<svg");
        int end = content.lastIndexOf("</svg>");
        if (start < 0 || end < start) {
            throw new SvgElements.SvgException("'svg' enthält kein vollständiges SVG (<svg …>…</svg>).");
        }
        return content.substring(start, end + 6);
    }

    /** Die gemeinte Grafik: die genannte, sonst die geöffnete, sonst die einzige des Chats. */
    private ChatArtifact graphic(JsonNode arguments) {
        String id = text(arguments, "grafik");
        if (id.isEmpty()) {
            ChatArtifact open = focused();
            if (open != null && open.kind() == ChatArtifact.Kind.GRAPHIC) {
                return open;
            }
            List<ChatArtifact> graphics = store.list(folder, chatId).stream()
                    .filter(artifact -> artifact.kind() == ChatArtifact.Kind.GRAPHIC).toList();
            if (graphics.size() == 1) {
                return graphics.get(0);
            }
            throw new SvgElements.SvgException(graphics.isEmpty() ? "Dieser Chat hat noch keine Grafik."
                    : "'grafik' fehlt. Vorhandene Grafiken:\n" + listing(graphics));
        }
        ChatArtifact graphic = store.read(folder, chatId, id);
        if (graphic == null || graphic.kind() != ChatArtifact.Kind.GRAPHIC) {
            throw new SvgElements.SvgException("Grafik '" + id + "' gibt es in diesem Chat nicht. Mit "
                    + LIST + " nachsehen.");
        }
        return graphic;
    }

    private String withGraphic(JsonNode arguments, Function<ChatArtifact, String> reading) {
        return reading.apply(graphic(arguments));
    }

    /** Ändert das SVG einer Grafik auf den neuesten Stand; die Ansicht zeigt die Grafik danach. */
    private String changeGraphic(JsonNode arguments, String note, java.util.function.UnaryOperator<String> change) {
        ChatArtifact graphic = graphic(arguments);
        String refused = refusal(graphic);
        if (refused != null) {
            return refused;
        }
        ChatArtifactStore.WriteResult result = store.changeSvg(folder, chatId, graphic.id(), ChatArtifactStore.ANY,
                ChatArtifact.Origin.AI, note, change);
        if (!result.success()) {
            return "Fehler: " + result.reason();
        }
        report(result.artifact());
        return graphic.id() + " „" + graphic.title() + "“: " + note + ", jetzt Stand " + result.revision() + ".";
    }

    /** Das SVG einer Grafik oder eines Elements, so viel wie in die Anfrage passt (wie {@link #read}). */
    static String readSvg(ChatArtifact graphic, String element, int offset) {
        String text = element == null || element.isBlank() ? graphic.current().svg().strip()
                : SvgElements.element(graphic.current().svg(), element);
        int room = ChatRoom.chars();
        if (room == 0) {
            return ChatRoom.FULL;
        }
        int from = Math.min(Math.max(0, offset), text.length());
        int to = ModelBudget.fit(text, from, room);
        StringBuilder b = new StringBuilder(graphic.id()).append(" „").append(graphic.title()).append('“')
                .append(element == null || element.isBlank() ? "" : ", Element " + element.strip());
        if (from > 0 || to < text.length()) {
            b.append(", Zeichen ").append(from).append(" bis ").append(to).append(" von ").append(text.length());
        }
        b.append(":\n").append(text, from, to);
        if (to < text.length()) {
            b.append("\n\n(Fortsetzung mit ").append(GRAPHIC_READ).append(", versatz ").append(to).append(')');
        }
        return b.toString();
    }

    private String embed(JsonNode arguments) {
        String id = text(arguments, "grafik");
        ChatArtifact graphic = id.isEmpty() ? null : store.read(folder, chatId, id);
        if (graphic == null || graphic.kind() != ChatArtifact.Kind.GRAPHIC) {
            return "Fehler: Grafik '" + id + "' gibt es in diesem Chat nicht. Mit dokumente_auflisten nachsehen.";
        }
        String reference = GraphicReferences.reference(graphic);
        return edit(arguments, "Grafik " + graphic.id() + " eingebunden", doc -> {
            // Ohne Abschnitt ans Ende des Dokuments: Einbinden scheitert nicht an einer fehlenden Kennung.
            String wanted = text(arguments, "abschnitt");
            if (wanted.isEmpty() && doc.sections().isEmpty()) {
                throw new SectionDocument.SectionException("Das Dokument hat noch keinen Abschnitt. Erst einen "
                        + "mit abschnitt_einfuegen anlegen.");
            }
            SectionDocument.Section section = wanted.isEmpty() ? doc.sections().get(doc.sections().size() - 1)
                    : doc.section(wanted);
            if (GraphicReferences.ids(section.text()).contains(graphic.id())) {
                throw new SectionDocument.SectionException("Grafik " + graphic.id() + " steht schon in Abschnitt "
                        + section.id() + ".");
            }
            return doc.replaceText(section.id(), section.text().isEmpty() ? reference
                    : section.text() + "\n\n" + reference);
        });
    }

    /**
     * {@value #MERGE} (ADR 0057): führt die Quelle abschnittsweise in das Ziel, schreibt das Ergebnis als eine Revision
     * des Ziels, legt danach nur nach Bestätigung des Benutzers die Quelle in den Papierkorb und hängt ihre Anhänge
     * unter das Ziel. Ein Abbruch oder ein
     * gescheiterter Aufruf ändert nichts. Die Antwort ist der Bericht: je Abschnitt der Quelle eine Zeile, die Summen.
     */
    private String merge(JsonNode arguments) {
        SubTasks tasks = subTasks;
        if (tasks == null) {
            return "Fehler: Zusammenführen geht nur im Chat mit eingeschaltetem „Schreiben“.";
        }
        String targetId = text(arguments, "ziel");
        String sourceId = text(arguments, "quelle");
        if (targetId.isEmpty() || sourceId.isEmpty()) {
            return "Fehler: 'ziel' und 'quelle' angeben (Kennungen aus dokumente_auflisten, etwa D1 und D2).";
        }
        ChatArtifact target = mergeable(targetId);
        ChatArtifact source = mergeable(sourceId);
        if (target.id().equalsIgnoreCase(source.id())) {
            return "Fehler: Ziel und Quelle sind dasselbe Dokument (" + target.id() + "). Zwei verschiedene angeben.";
        }
        // Das Zusammenführen ändert das Ziel (ADR 0058 §5): dafür gilt die Freigabe, vor der Arbeit.
        String refused = refusal(target);
        if (refused != null) {
            return refused;
        }
        DocumentMerge.Result result;
        try {
            result = DocumentMerge.merge(target.title(), target.document(), source.title(), source.document(), tasks,
                    com.aresstack.spaceharvester.app.chat.ToolProgress::report);
        } catch (DocumentMerge.Aborted aborted) {
            return "Nicht zusammengeführt, nichts wurde geändert: " + aborted.getMessage();
        }
        if (tasks.cancelled()) {
            return "Nicht zusammengeführt, nichts wurde geändert: Abgebrochen.";
        }
        String sums = result.sums();
        String note = DocumentMerge.NOTE_PREFIX + "mit " + source.id() + " „" + source.title() + "“: " + sums;
        // Nur auf den Stand, von dem die Zusammenführung ausging: Hat jemand dazwischen geschrieben, bleibt alles.
        ChatArtifactStore.WriteResult written = store.edit(folder, chatId, target.id(), target.revision(),
                ChatArtifact.Origin.AI, note, List::of,
                doc -> new SectionDocument.Change(result.document(), result.touched()));
        if (!written.success()) {
            return "Nicht zusammengeführt, nichts wurde geändert: " + written.reason();
        }
        remember(target.id(), result.touched());
        ChatArtifact merged = written.artifact();
        String title = text(arguments, "titel");
        if (!title.isEmpty() && !title.equals(merged.title())) {
            ChatArtifactStore.WriteResult renamed = store.rename(folder, chatId, target.id(), title);
            if (renamed.success()) {
                merged = renamed.artifact();
            }
        }
        // Die Anhänge der Quelle vor dem Löschen merken, danach unter das Ziel hängen (ADR 0057 §5).
        java.nio.file.Path owner = store.owner(folder, chatId);
        Set<String> present = new java.util.HashSet<>();
        store.list(folder, chatId).forEach(artifact -> present.add(artifact.id()));
        List<String> attachments = owner == null ? List.of()
                : ArtifactShelf.attachments(owner, source.id(), present::contains);
        // Jedes Löschen nur nach eigener Bestätigung (Angelo 04.12.2026); abgelehnt bleibt die Quelle, das Ziel auch.
        String question = "Soll " + source.id() + " „" + source.title() + "“ (" + source.document().sections().size()
                + " Abschnitte, " + source.document().words() + " Wörter, zuletzt geändert "
                + CHANGED.format(java.time.Instant.ofEpochMilli(source.current().at())
                .atZone(java.time.ZoneId.systemDefault())) + ") wirklich gelöscht werden? Es steht vollständig in "
                + merged.id() + " „" + merged.title() + "“ und geht in den Papierkorb (bis zum nächsten Start "
                + "wiederherstellbar).";
        // Nur den Stand der Quelle löschen, der eingearbeitet wurde: Wer sie dazwischen geändert hat, behält sie.
        ChatArtifact now = store.read(folder, chatId, source.id());
        boolean unchanged = now != null && now.revision() == source.revision();
        boolean allowed = false;
        if (unchanged) {
            try {
                allowed = deleteConsent.allows(source, question);
            } catch (RuntimeException failed) {
                allowed = false;
            }
        }
        ChatArtifactStore.WriteResult deleted = allowed && !tasks.cancelled()
                ? store.delete(folder, chatId, source.id(), source.revision()) : null;
        boolean gone = deleted != null && deleted.success();
        int moved = 0;
        if (gone && !attachments.isEmpty()) {
            List<ChatArtifact> left = store.list(folder, chatId);
            List<String> live = new ArrayList<>(left.stream().map(ChatArtifact::id).toList());
            java.util.Collections.reverse(live);
            List<String> holders = left.stream().filter(artifact -> artifact.kind() == ChatArtifact.Kind.DOCUMENT)
                    .map(ChatArtifact::id).toList();
            if (ArtifactShelf.move(owner, live, holders, attachments, target.id(), -1)) {
                moved = attachments.size();
            }
        }
        if (gone) {
            synchronized (touched) {
                touched.remove(source.id());
            }
        }
        report(merged);
        return mergeReport(merged, source, result, !unchanged ? Removal.CHANGED : !allowed ? Removal.DECLINED
                : gone ? Removal.DELETED : Removal.FAILED, moved);
    }

    /** Ein Dokument, das sich zusammenführen lässt; Bücher und Grafiken werden mit klarer Meldung abgelehnt. */
    private ChatArtifact mergeable(String id) {
        ChatArtifact artifact = store.read(folder, chatId, id);
        if (artifact == null) {
            throw new SectionDocument.SectionException("Dokument '" + id + "' gibt es in diesem Chat nicht. Mit "
                    + LIST + " nachsehen.");
        }
        if (artifact.kind() != ChatArtifact.Kind.DOCUMENT) {
            throw new SectionDocument.SectionException(artifact.id() + " ist eine Grafik; zusammenführen lassen sich "
                    + "nur Dokumente.");
        }
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            throw new SectionDocument.SectionException(artifact.id() + " ist ein Buch; zusammenführen lassen sich nur "
                    + "Dokumente.");
        }
        return artifact;
    }

    /** Der Bericht an das Modell (ADR 0057 §6). */
    /** Was mit der Quelle nach dem Schreiben geschah. */
    enum Removal { DELETED, DECLINED, CHANGED, FAILED }

    static String mergeReport(ChatArtifact target, ChatArtifact source, DocumentMerge.Result result, Removal removal,
                              int attachments) {
        StringBuilder out = new StringBuilder("Zusammengeführt: ").append(source.id()).append(" „")
                .append(source.title()).append("“ in ").append(target.id()).append(" „").append(target.title())
                .append("“, jetzt Stand ").append(target.revision()).append(".\n");
        for (DocumentMerge.Line line : result.lines()) {
            out.append(DocumentMerge.SOURCE_PREFIX).append(line.source()).append(" „").append(line.heading())
                    .append("“ → ");
            DocumentMerge.Placement where = line.where();
            switch (where.kind()) {
                case JOIN -> out.append("zu ").append(where.target());
                case AFTER -> out.append("neuer Abschnitt ").append(line.placedAs()).append(" hinter ")
                        .append(where.target());
                case FRONT -> out.append("ganz vorn (").append(line.placedAs()).append(')');
                case END -> out.append("ans Ende (").append(line.placedAs()).append("), die Zuordnung fehlte");
            }
            out.append(": ").append(switch (line.how()) {
                case VERBATIM -> "wörtlich übernommen";
                case JOINED -> "verbunden, " + line.proven() + " von " + line.claims() + " Aussagen belegt"
                        + (line.reason().isEmpty() ? "" : " (" + line.reason() + ")");
                case STACKED -> "untereinander gestellt (" + line.reason() + ")";
                case KEPT -> "ohne Modell übernommen (" + line.reason() + ")";
            }).append('\n');
        }
        out.append("Summe: ").append(result.sums()).append(".\n");
        out.append(switch (removal) {
            case DELETED -> source.id() + " „" + source.title() + "“ liegt im Papierkorb (bis zum nächsten Start "
                    + "wiederherstellbar).";
            case DECLINED -> source.id() + " „" + source.title() + "“ bleibt erhalten: Der Benutzer hat das Löschen "
                    + "nicht bestätigt. Lösche es nicht auf anderem Weg.";
            case CHANGED -> source.id() + " „" + source.title() + "“ bleibt erhalten: Es wurde während des "
                    + "Zusammenführens geändert, die neue Fassung ist nicht eingearbeitet.";
            case FAILED -> source.id() + " ließ sich nicht in den Papierkorb legen; es steht noch da.";
        });
        if (attachments > 0) {
            out.append(' ').append(attachments).append(attachments == 1 ? " Anhang steht" : " Anhänge stehen")
                    .append(" jetzt unter ").append(target.id()).append('.');
        }
        out.append("\nGib dem Benutzer die Summe in ein bis zwei Sätzen weiter.");
        return out.toString();
    }

    private String withDocument(JsonNode arguments, Function<SectionDocument, String> reading) {
        ChatArtifact artifact = document(arguments);
        return artifact.id() + " „" + artifact.title() + "“, Stand " + artifact.revision() + ":\n"
                + reading.apply(artifact.document());
    }

    private String edit(JsonNode arguments, String note,
                        Function<SectionDocument, SectionDocument.Change> operation) {
        ChatArtifact artifact = document(arguments);
        String refused = refusal(artifact);
        if (refused != null) {
            return refused;
        }
        // Die Meldung an das Modell nennt nur, was dieser Aufruf geändert hat; markiert bleibt alles dieser Antwort.
        // Beides läuft unter dem Schloss des Speichers: Gleichzeitige Aufrufe (parallele Werkzeuge) sehen einander.
        List<List<String>> own = new java.util.ArrayList<>(1);
        ChatArtifactStore.WriteResult result = store.edit(folder, chatId, artifact.id(), ChatArtifactStore.ANY,
                ChatArtifact.Origin.AI, note, () -> sectionsWritten(artifact.id()), doc -> {
                    SectionDocument.Change change = operation.apply(doc);
                    own.add(change.touched());
                    remember(artifact.id(), change.touched());
                    return change;
                });
        if (!result.success()) {
            return "Fehler: " + result.reason();
        }
        report(result.artifact());
        String ids = String.join(", ", own.isEmpty() ? result.changed() : own.get(own.size() - 1));
        return "Erledigt: " + note + (ids.isEmpty() ? "" : " (" + ids + ")") + ", " + result.artifact().id()
                + " jetzt Stand " + result.revision() + ".";
    }

    /**
     * Ein Abschnitt, so viel davon, wie in die laufende Anfrage passt ({@link ChatRoom}); den Rest holt das Modell mit
     * {@code versatz}, wie beim Lesen einer Seite ({@code ChatTools.read}).
     */
    static String read(SectionDocument document, String id, int offset) {
        boolean whole = id == null || id.isBlank();
        SectionDocument.Section section = whole ? null : document.section(id);
        String text = whole ? document.markdown().strip() : section.markdown().strip();
        int room = ChatRoom.chars();
        if (room == 0) {
            return ChatRoom.FULL;
        }
        int from = Math.min(offset, text.length());
        int to = ModelBudget.fit(text, from, room);
        StringBuilder b = new StringBuilder(whole ? "Ganzes Dokument, alle Abschnitte"
                : "Abschnitt " + section.id()
                        + (section.level() == 0 ? " (Einleitung)" : ", Ebene " + section.level()));
        if (from > 0 || to < text.length()) {
            b.append(", Zeichen ").append(from).append(" bis ").append(to).append(" von ").append(text.length());
        }
        b.append(":\n").append(text, from, to);
        if (to < text.length()) {
            b.append("\n\n(Fortsetzung mit ").append(READ).append(", versatz ").append(to).append(')');
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ Hilfen

    private ChatArtifact document(JsonNode arguments) {
        String id = text(arguments, "dokument");
        if (id.isEmpty()) {
            ChatArtifact open = focused();
            if (open != null && open.kind() == ChatArtifact.Kind.DOCUMENT) {
                return open;
            }
            List<ChatArtifact> documents = store.list(folder, chatId).stream()
                    .filter(artifact -> artifact.kind() == ChatArtifact.Kind.DOCUMENT).toList();
            if (documents.size() == 1) {
                return documents.get(0);
            }
            throw new SectionDocument.SectionException(documents.isEmpty()
                    ? "Dieser Chat hat noch kein Dokument. Mit dokument_anlegen beginnen."
                    : "'dokument' fehlt. Vorhandene Dokumente:\n" + grouped(documents));
        }
        ChatArtifact artifact = store.read(folder, chatId, id);
        if (artifact == null) {
            throw new SectionDocument.SectionException("Dokument '" + id + "' gibt es in diesem Chat nicht. "
                    + "Mit dokumente_auflisten nachsehen.");
        }
        if (artifact.kind() != ChatArtifact.Kind.DOCUMENT) {
            throw new SectionDocument.SectionException(artifact.id() + " ist eine Grafik, kein Dokument.");
        }
        return artifact;
    }

    private ChatArtifact focused() {
        String id = focus.get();
        return id == null || id.isBlank() ? null : store.read(folder, chatId, id);
    }

    private List<String> sectionsWritten(String id) {
        synchronized (written) {
            return List.copyOf(written.getOrDefault(id, java.util.Set.of()));
        }
    }

    private void remember(String id, List<String> sections) {
        synchronized (written) {
            written.computeIfAbsent(id, key -> new java.util.LinkedHashSet<>()).addAll(sections);
        }
    }

    private void report(ChatArtifact artifact) {
        synchronized (touched) {
            // Ans Ende: Bei gleichem Titel verlinkt die Zeile unter der Antwort das zuletzt geschriebene.
            touched.remove(artifact.id());
            touched.put(artifact.id(), artifact.title());
        }
        changed.accept(artifact);
    }

    /** Über den Artefakten, die dieser Chat angelegt hat oder dauerhaft ändern darf ({@link #own}, ADR 0058 §1). */
    static final String OWN = "In diesem Chat angelegt oder für ihn freigegeben (daran weiterarbeiten):";
    /** Über den Artefakten anderer Chats des Projekts: lesbar, aber nichts, woran das Modell von selbst schreibt. */
    static final String FOREIGN = "Andere Dokumente des Projekts (Lesen frei; vor dem Ändern fragt die App den "
            + "Benutzer, nur für genau das Dokument, das er nennt oder geöffnet hat):";

    /**
     * Die Liste für das Modell, getrennt nach Herkunft (Angelo 04.12.2026): Die Ablage gehört dem Projekt (ADR 0047),
     * {@code store.list} liefert also auch, was andere Chats angelegt haben. Ohne die Trennung hieß alles „Dokumente
     * dieses Chats“.
     */
    private String grouped(List<ChatArtifact> artifacts) {
        List<ChatArtifact> mine = artifacts.stream().filter(this::own).toList();
        List<ChatArtifact> others = artifacts.stream().filter(artifact -> !own(artifact)).toList();
        StringBuilder out = new StringBuilder();
        if (!mine.isEmpty()) {
            out.append(OWN).append('\n').append(listing(mine));
        }
        if (!others.isEmpty()) {
            out.append(out.isEmpty() ? "" : "\n").append(FOREIGN).append('\n').append(listing(others));
        }
        return out.toString();
    }

    static String listing(List<ChatArtifact> artifacts) {
        StringBuilder out = new StringBuilder();
        for (ChatArtifact artifact : artifacts) {
            out.append(artifact.id()).append(' ')
                    .append(artifact.kind() == ChatArtifact.Kind.DOCUMENT ? "Dokument" : "Grafik")
                    .append(" „").append(artifact.title()).append("“");
            if (artifact.kind() == ChatArtifact.Kind.DOCUMENT) {
                out.append(" (").append(artifact.document().sections().size()).append(" Abschnitte, ")
                        .append(artifact.document().words()).append(" Wörter)");
            }
            out.append('\n');
        }
        return out.toString().stripTrailing();
    }

    static String outline(ChatArtifact artifact) {
        return outline(artifact.document());
    }

    static String outline(SectionDocument document) {
        if (document.sections().isEmpty()) {
            return "(leer; mit abschnitt_einfuegen ohne 'nach' beginnen)";
        }
        StringBuilder out = new StringBuilder();
        for (SectionDocument.Section section : document.sections()) {
            out.append(section.id()).append(' ');
            if (section.level() == 0) {
                out.append("[Einleitung]");
            } else {
                out.append("#".repeat(section.level())).append(' ').append(section.heading());
            }
            out.append(" (").append(section.words()).append(" Wörter)\n");
        }
        return out.toString().stripTrailing();
    }

    private static String text(JsonNode arguments, String field) {
        return raw(arguments, field).strip();
    }

    private static String raw(JsonNode arguments, String field) {
        JsonNode value = arguments.path(field);
        return value.isMissingNode() || value.isNull() ? "" : value.asString("");
    }
}
