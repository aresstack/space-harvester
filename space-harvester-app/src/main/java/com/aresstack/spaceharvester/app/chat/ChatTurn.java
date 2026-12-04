package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.application.jobs.Foreground;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.ai.AiChatException;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.holdings.HoldingState;
import com.aresstack.spaceharvester.application.holdings.PageHolding;
import com.aresstack.spaceharvester.application.holdings.PageSelection;
import com.aresstack.spaceharvester.application.passages.PagePassages;
import com.aresstack.spaceharvester.application.passages.PassageLookup;
import com.aresstack.spaceharvester.application.query.KeywordSearch;
import com.aresstack.spaceharvester.application.query.progressive.ProgressiveResult;
import com.aresstack.spaceharvester.application.query.progressive.ProgressiveSearch;
import com.aresstack.spaceharvester.application.query.progressive.ProgressiveSearchListener;
import com.aresstack.spaceharvester.application.query.DeliveredPage;
import com.aresstack.spaceharvester.application.sources.PageMetadata;
import com.aresstack.spaceharvester.application.access.AccessDeniedException;
import com.aresstack.spaceharvester.application.changelog.ChangeUpdate;
import com.aresstack.spaceharvester.application.sources.UnknownSourceException;
import com.aresstack.spaceharvester.application.snapshot.PageKey;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Ein Turn des Chats (nach {@code ChatServiceBinding} und {@code RagChatBinding} des Enterprise AI Client, auf das
 * Nötige verkürzt): erst das Wissen aus dem Bestand holen, dann die Frage mit Verlauf und Kontext an das Chat-Modell
 * streamen. Deltas, Abschluss, Abbruch und Fehler kommen vom Adapter-Thread und gehen über {@code ui} (in der App
 * {@code SwingUtilities::invokeLater}) an den {@link Listener}; nach dem Ende kommt nichts mehr.
 *
 * <p>Wissen (ADR 0029): die links gewählten Seiten. Sind es wenige, gehen sie ganz mit; sonst sucht die progressive
 * Suche des Core (ADR 0017) nur in diesen Seiten und die besten Treffer kommen als Auszüge mit. Was nicht lokal
 * gespeichert ist, fehlt; das sagt die Statuszeile des Wissens. Die Suche blockiert und läuft deshalb nie auf dem EDT.
 */
public final class ChatTurn {

    /**
     * Beginn und Dauer jedes Werkzeugs im App-Log (Browser, NDV, Wissen …), damit ein hängender Schritt dort sichtbar
     * ist: „beginnt“ ohne „fertig“ heißt, das Werkzeug wartet noch; steht „fertig“ da, arbeitet das Modell.
     */
    private static final System.Logger TOOL_LOG = System.getLogger(ChatTurn.class.getName() + ".tools");

    /** Bis so viele Seiten gehen die Seiten ganz mit, statt zu suchen. */
    static final int WHOLE_PAGES = 3;
    /** Längstens so lange wartet der Turn auf die Suche; danach zählen die bis dahin bewerteten Treffer. */
    public static final long SEARCH_SECONDS = 90;
    /**
     * Die Suche nimmt höchstens so viele Zeichen Frage an; früher stand hier fest 500, die Suche lehnte über 200 ab und
     * eine lange Frage fand nichts.
     */
    static final int MAX_QUERY_CHARS = KeywordSearch.MAX_TEXT_LENGTH;

    /** Welche Art Turn: eine freie Frage oder „Was ist neu?“ aus dem Änderungsprotokoll (ADR 0030). */
    public enum Kind {
        /** Die Frage des Benutzers mit Wissen aus Suche oder ganzen Seiten. */
        QUESTION,
        /**
         * „Was ist neu?“: die seit der vorigen Update-Marke geänderten Seiten der Auswahl, die jüngsten zuerst; ohne
         * Änderung oder ohne Marke antwortet der Turn mit einem festen Satz, ohne das Modell zu rufen.
         */
        WHATS_NEW
    }

    /** Die feste Antwort, wenn in der Auswahl seit der vorigen Marke nichts geändert wurde. */
    public static final String NOTHING_NEW = "Seit dem letzten Abgleich hat sich in dieser Auswahl nichts geändert.";
    /** Die feste Antwort, wenn keine Quelle der Auswahl eine Update-Marke hat. */
    public static final String NO_MARK = "Für diese Quelle gibt es noch keinen Abgleich, mit dem sich vergleichen ließe.";
    /** Die feste Antwort ohne Auswahl. */
    public static final String NO_AREA = "Links eine Wissensquelle, einen Space oder eine Seite wählen.";
    /** Die Fehlermeldung, wenn das Änderungsprotokoll nicht lesbar war; nie ein „nichts geändert“. */
    public static final String CHANGE_LOG_UNREADABLE = "Das Änderungsprotokoll ließ sich nicht lesen.";
    /** Höchstens so viele geänderte Seiten gehen mit Text an das Modell. */
    static final DateTimeFormatter CHANGE_DATE = DateTimeFormatter.ofPattern("d.M.yyyy HH:mm");

    /**
     * Tokenbudget des Chat-Modells (Kontextlänge aus den Einstellungen oder dem Modellkatalog des Dienstes, Ausgabelimit),
     * {@code null} unbekannt: Daraus
     * folgt, wie viel der offenen Seite und jedes Werkzeugergebnisses mitgeht ({@link ChatRoom}). Erst auf dem Thread
     * des Turns bestimmt ({@link #budget()}), weil dafür der Modellkatalog des Dienstes gefragt werden kann.
     */
    /** Suchauszüge je Frage, beim Anlegen des Turns aus der Einstellung gelesen ({@link ChatKnowledge#sources()}). */
    private final int sources = ChatKnowledge.sources();
    private java.util.function.Supplier<ModelBudget> budgetSource = () -> null;
    private volatile ModelBudget budget;
    private volatile boolean budgetKnown;
    /** Die am Dienst nachgemessene Tokenschätzung dieses Turns ({@link TokenGauge}, Angelo 03.12.2026). */
    private final TokenGauge gauge = new TokenGauge();
    /** Was dieser Turn ausgelagert hat, weil die Anfrage sonst die Kontextlänge sprengte ({@link ContextOverflow}). */
    private volatile ContextOverflow.Offloaded offloaded = ContextOverflow.Offloaded.NONE;
    /** Die größte gemessene Tokenzahl einer zu großen Anfrage dieses Turns, für den Hinweis; 0 ohne. */
    private volatile long needed;
    /**
     * Der Dienst hat in diesem Turn eine Anfrage wegen der Kontextlänge abgewiesen: Er kürzt also nicht still, und die
     * Vorabprüfung in {@link #round} überlässt ihm ab da die Entscheidung (seine Zahlen eichen die Schätzung).
     */
    private volatile boolean serviceRejects;
    /** Ob der Dienst eine zu lange Anfrage still kürzt (Ollama, {@code num_ctx}), statt sie abzuweisen. */
    private volatile boolean truncatesSilently;
    /** Ausgelagerte Nachrichten des Chats (Nummer in der Anfrage → voller Text) für {@value ContextOverflow#READ_MESSAGE}. */
    private final Map<Integer, String> offloadedMessages = new java.util.concurrent.ConcurrentHashMap<>();
    /** Die Systemnachricht der ersten Anfrage und dieselbe mit der offenen Seite nur als Bezug; sonst {@code null}. */
    private volatile String fullSystem;
    private volatile String lighterSystem;
    /**
     * Modelle, deren Dienst eine Anfrage mit Werkzeugen abgelehnt hat: Für sie fällt der Chat bis zum Neustart still
     * auf die Suche mit Auszügen zurück (ADR 0033, kein Schalter).
     */
    static final Set<String> WITHOUT_TOOLS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Was die Oberfläche vom Turn erfährt, immer auf dem UI-Thread. */
    public interface Listener {

        /** Der Kontext steht: so viele Auszüge gehen mit (0 ohne Wissen). */
        void context(ChatKnowledge.Context context);

        void delta(String text);

        /**
         * Die Antwort ist ab jetzt {@code text}: Bisher Gezeigtes war ein Werkzeugaufruf als Text oder seine Ankündigung
         * und fällt weg ({@link TextToolCalls}); weitere Deltas hängen sich an {@code text} an.
         */
        default void replaced(String text) {
        }

        void completed(String text);

        /** Mit lesbarer Meldung; die Blase zeigt sie statt einer Antwort. */
        void failed(String message);

        /** Mit dem bis dahin empfangenen Text. */
        void cancelled(String partial);

        /** Ein Stück der echten Gedanken des Modells, sofern der Dienst sie schickt (Angelo 30.11.2026). */
        default void reasoning(String text) {
        }

        /** Das Modell wird geladen; die Antwort kommt, sobald es läuft. */
        default void loading() {
        }

        /**
         * Der KI-Dienst ist gerade nicht erreichbar: {@code note} sagt warum und wann der nächste Versuch kommt
         * ({@link #retryNote}); {@code null}, sobald er läuft.
         */
        default void retrying(String note) {
        }

        /** Das Modell holt gerade etwas per Werkzeug (ADR 0033); kurzer Text ohne Argumente des Modells. */
        default void using(String what) {
        }

        /**
         * Ein Werkzeugaufruf beginnt (wie {@code onToolActivity} im EAC): {@code key} kennzeichnet ihn bis
         * {@link #toolFinished}, {@code name} ist der Werkzeugname, {@code what} der kurze Text dazu.
         */
        default void toolStarted(String key, String name, String what) {
        }

        /** Der Werkzeugaufruf {@code key} ist fertig. */
        default void toolFinished(String key) {
        }

        /** So viele Seiten kamen eben neu auf die Liste freigegebener Seiten (ADR 0028/0033). */
        default void released(int count) {
        }

        /** Die Liste freigegebener Seiten ließ sich nicht schreiben. */
        default void releaseFailed(RuntimeException error) {
        }

        /**
         * Eine Rückfrage im Verlauf mit genau zwei Knöpfen, {@code approve} und {@code reject} (Angelo 28.11.2026:
         * „Indexieren“ / „Nicht jetzt“, kein „Immer erlauben“). {@code answer} bekommt den ersten Klick als
         * {@code true}/{@code false}, oder {@code null}, wenn die Frage ohne Antwort endet (Stopp, Chat verlassen).
         * Ohne Fläche endet sie sofort ohne Antwort.
         */
        default void askConsent(String title, String description, String approve, String reject,
                                java.util.function.Consumer<Boolean> answer) {
            answer.accept(null);
        }

        /**
         * Die Rückfrage vor jedem Löschen durch die KI (Angelo 04.12.2026: jedes Mal ein roter Knopf, keine dauerhafte
         * Freigabe). {@code answer} bekommt {@code true} nur nach „Löschen“; {@code false} oder {@code null}
         * (ohne Antwort beendet) heißen nicht löschen. Ohne Fläche endet sie sofort ohne Antwort.
         */
        default void confirmDeletion(String title, String description, java.util.function.Consumer<Boolean> answer) {
            answer.accept(null);
        }

        /**
         * Die Rückfrage, bevor die KI ein Artefakt ändert, das dieser Chat weder angelegt hat noch dauerhaft ändern darf
         * (ADR 0058 §3): die gelbe Blase der Websuche mit „Einmal erlauben“, „Immer erlauben“ und „Abbrechen“.
         * {@code answer} bekommt die Wahl, oder {@code null}, wenn die Frage ohne Antwort endet (Stopp, Chat
         * verlassen). Ohne Fläche endet sie sofort ohne Antwort.
         */
        default void askWritePermission(String title, String description,
                java.util.function.Consumer<com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.Permission>
                        answer) {
            answer.accept(null);
        }

        /**
         * Fortschritt der Arbeit vor der Antwort, für den Balken der Gedankenblase: {@code done} gelesene Seiten von
         * {@code total} gefundenen und gelesenen Seiten dieses Turns; beide wachsen, keine feste Höchstzahl.
         */
        default void progress(int done, int total) {
        }

        /**
         * Stand der laufenden Suche in den Wissensquellen, für den Balken der Gedankenblase: {@code finished} von
         * {@code total} Suchanfragen; {@code total == 0}, sobald sie fertig ist (Angelo 30.11.2026).
         */
        default void searching(int finished, int total) {
        }
    }

    /**
     * Die KI-Freigabe des Chats (ADR 0028, mit Werkzeugen ADR 0033): Mit Werkzeugen kommt nur auf die Liste, was
     * wirklich an das Modell geht (die offene Seite beim Senden, jede gelesene Seite, jede Seite mit Auszug aus der
     * Suche; die Liste der Titel nicht). Ohne Werkzeuge ebenso: jede Seite, deren Text im Kontextblock mitgeht, nie die
     * ganze Auswahl (Angelo 22.11.2026).
     * Aufgerufen auf dem Thread des Turns, nie auf dem EDT.
     */
    public interface Releases {

        Releases NONE = new Releases() {
            @Override
            public int page(String spaceKey, PageKey key) {
                return 0;
            }

        };

        /** Trägt genau diese Seite ein; die Zahl der neuen Einträge (0 oder 1). */
        int page(String spaceKey, PageKey key);
    }

    /** Der Zugriff auf das Änderungsprotokoll, für Tests austauschbar. */
    interface ChangeLogReader {
        List<ChangeUpdate> updates(String sourceId);

        Map<PageKey, Instant> latestContentChanges(String sourceId, String spaceKey, Instant from);
    }

    private final Workspace workspace;
    /** Zeichnet Schaubilder für {@value ModelChatTools#DIAGRAM}; {@code null}: kein solches Werkzeug. */
    private volatile ModelChatTools.Diagrams diagrams;
    /** Was unter der Antwort stehen soll (Schaubilder), je Aufruf; ausgegeben in der Reihenfolge der Aufrufe. */
    private final Map<String, String> appendix = new java.util.concurrent.ConcurrentHashMap<>();
    /** Die Kennungen aller Werkzeugaufrufe dieses Turns in der Reihenfolge, in der das Modell sie verlangt hat. */
    private final List<String> callOrder = new java.util.concurrent.CopyOnWriteArrayList<>();
    private ChangeLogReader changeLog;
    private final AiChat port;
    private final String model;
    private final String effort;
    private final List<ChatRecord.Message> history;
    private final String question;
    private PageSelection scope;
    /** Der gewählte Bereich in Worten für die Systemnachricht; {@code null} ohne Auswahl. */
    private final String area;
    private final Kind kind;
    private final Listener listener;
    private final Executor ui;
    private final StringBuilder received = new StringBuilder();
    private volatile boolean cancelRequested;
    /** Die Ablehnung, nach der dieser Turn ohne Werkzeuge weiterlief; ihre Begründung gehört in jede Folgemeldung. */
    private volatile AiChatException toolsRejected;
    private volatile boolean closed;
    private volatile AiChat.Task task;
    private volatile ProgressiveSearch search;
    /** Mit Werkzeugen (ADR 0033): die offene Seite oder {@code null}; ohne Werkzeuge bleibt es bei der Suche. */
    private boolean byTools;
    private PageKey openPage;
    private volatile ChatTools tools;
    /** Die Werkzeuge der laufenden Frage: die Wissenswerkzeuge oder die der Perspektive ({@link #withToolset}). */
    private volatile ChatToolset toolset;
    /** Websuche (Composer-Knopf „Websuche“): die Browser-Werkzeuge des Chats; sonst {@code null}. */
    private WebSearch webSearch;
    private final java.util.concurrent.atomic.AtomicBoolean webSearchEnded =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final JsonMapper BROWSER_JSON = JsonMapper.builder().build();
    /** Von der Perspektive gesetzte Werkzeuge samt Systemnachricht (Command Deck, #1151); sonst {@code null}. */
    private ChatToolset custom;
    private String customSystem;
    private final List<ChatKnowledge.Excerpt> cited = new ArrayList<>();
    /** Ob die Quellen schon einmal gemeldet wurden; danach meldet jede neue Quelle die Liste erneut. */
    private boolean sourcesAnnounced;
    private final Map<PageKey, Integer> numbers = new HashMap<>();
    private Releases releases = Releases.NONE;
    private final Set<PageKey> releasedHere = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Was die Suchen dieses Turns als Treffer nannten, für den Balken der Gedankenblase. */
    private final Set<PageKey> foundHere = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Der Balken der Gedankenblase (Angelo 24.11.2026, keine feste Höchstzahl): gelesene Seiten von allen gefundenen
     * und gelesenen dieses Turns; beide Zahlen wachsen mit der Arbeit.
     */
    private void reportProgress() {
        Set<PageKey> all = new java.util.HashSet<>(foundHere);
        all.addAll(releasedHere);
        int done = releasedHere.size();
        int total = all.size();
        onUi(() -> listener.progress(done, total));
    }
    /** Bestand je Space für {@link #spaceOf}, je Turn einmal gelesen. */
    private final Map<String, Map<String, PageHolding>> spacePages = new java.util.concurrent.ConcurrentHashMap<>();

    public ChatTurn(Workspace workspace, AiChat port, String model, String effort,
                    List<ChatRecord.Message> history, String question, PageSelection scope, String area,
                    Listener listener, Executor ui) {
        this(workspace, port, model, effort, history, question, scope, area, Kind.QUESTION, listener, ui);
    }

    public ChatTurn(Workspace workspace, AiChat port, String model, String effort,
                    List<ChatRecord.Message> history, String question, PageSelection scope, String area, Kind kind,
                    Listener listener, Executor ui) {
        this.workspace = Objects.requireNonNull(workspace, "workspace");
        // Vorübergehende Fehler beenden keine Antwort: dieselbe Anfrage kommt mit wachsender Pause neu (Angelo
        // 30.11./02.12.2026), die Statuszeile sagt, wann.
        this.port = com.aresstack.spaceharvester.ai.RetryingAiChat.of(Objects.requireNonNull(port, "port"));
        this.model = Objects.requireNonNull(model, "model");
        this.effort = effort;
        this.history = List.copyOf(history);
        this.question = Objects.requireNonNull(question, "question");
        this.scope = scope;
        this.area = area;
        this.kind = Objects.requireNonNull(kind, "kind");
        this.changeLog = new ChangeLogReader() {
            @Override
            public List<ChangeUpdate> updates(String sourceId) {
                return workspace.changeUpdates(sourceId);
            }

            @Override
            public Map<PageKey, Instant> latestContentChanges(String sourceId, String spaceKey, Instant from) {
                return workspace.latestContentChanges(sourceId, spaceKey, from);
            }
        };
        this.listener = Objects.requireNonNull(listener, "listener");
        this.ui = Objects.requireNonNull(ui, "ui");
    }

    /**
     * Das Tokenbudget des Chat-Modells; ohne ({@code null}) gehen offene Seite und Werkzeugergebnisse ganz mit. Die
     * offene Seite geht so weit mit, wie sie in die erste Anfrage passt, der Rest per {@code seite_lesen} (ADR 0033).
     */
    public ChatTurn budget(ModelBudget budget) {
        return budget(() -> budget);
    }

    /** Wie oben; {@code source} wird erst auf dem Thread des Turns einmal gefragt (darf das Netz nutzen). */
    public ChatTurn budget(java.util.function.Supplier<ModelBudget> source) {
        this.budgetSource = Objects.requireNonNull(source, "source");
        this.budgetKnown = false;
        return this;
    }

    /**
     * Der Dienst kürzt eine Anfrage über der Kontextlänge still (Ollama mit {@code num_ctx}), statt sie abzuweisen:
     * Dann prüft jede Runde vorab, ob die Anfrage nach der Schätzung in die Kontextlänge passt, lagert sonst Älteres als
     * Verweis aus oder endet mit der nötigen Kontextlänge. Ohne diese Angabe entscheidet die Ablehnung des Dienstes.
     */
    public ChatTurn truncatesSilently(boolean truncates) {
        this.truncatesSilently = truncates;
        return this;
    }

    /** Das Budget dieses Turns, beim ersten Gebrauch bestimmt. */
    private ModelBudget budget() {
        if (!budgetKnown) {
            synchronized (this) {
                if (!budgetKnown) {
                    try {
                        budget = budgetSource.get();
                    } catch (RuntimeException unknown) {
                        budget = null;
                    }
                    budgetKnown = true;
                }
            }
        }
        return budget;
    }

    /**
     * Platz für das Wissen ohne Werkzeuge (Kontextblock in der Systemnachricht): was neben Anweisung, Verlauf und Frage
     * in die Anfrage passt ({@link ChatRoom}); ohne bekannte Kontextlänge keine Grenze.
     */
    private int knowledgeRoom() {
        return ChatRoom.left(budget(), gauge, conversation(ChatKnowledge.SYSTEM_PROMPT, question), List.of(), 1);
    }

    /** Der Platz je Auszug, wenn sich {@code parts} Auszüge den Kontextblock teilen. */
    private int excerptRoom(int parts) {
        int room = knowledgeRoom();
        return room == ChatRoom.UNLIMITED ? room : room / Math.max(1, parts);
    }

    /** Für Tests: ein anderer Zugriff auf das Änderungsprotokoll. */
    ChatTurn changeLog(ChangeLogReader reader) {
        this.changeLog = Objects.requireNonNull(reader, "reader");
        return this;
    }

    /**
     * Die Websuche dieses Turns (Composer-Knopf „Websuche“, wie im Enterprise AI Client): die Browser-Werkzeuge des
     * Chats zusätzlich zu den übrigen Werkzeugen, die Browser-Regeln im Systemhinweis und das Browser-Budget als
     * Zahl der Werkzeugrunden. Gilt nur mit Werkzeugen.
     */
    public ChatTurn webSearch(WebSearch webSearch) {
        this.webSearch = webSearch;
        return this;
    }

    /**
     * Die Browser-Seite eines Turns.
     *
     * @param tools  die an den Chat gebundenen Browser-Werkzeuge
     * @param rules  zusätzlicher Systemhinweis (Lesen mehrerer Seiten, Browserprofil mit Such-URLs)
     * @param begin  wird zu Beginn des Turns auf seinem Thread gerufen (meldet den Turn beim Browser an), oder
     *               {@code null}
     * @param ended  wird nach dem Ende des Turns gerufen, auf eigenem Thread (schließt den Browser)
     */
    public record WebSearch(com.aresstack.spaceharvester.app.chat.browser.BrowserChatTools tools, String rules,
                            Runnable begin, Runnable ended) {
    }

    /** Schreibumgebung (Schalter „Schreiben“, ADR 0045): die Schreibwerkzeuge; sonst {@code null}. */
    private volatile com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools writing;
    /** Die Dateianhänge des Chats als Referenz (Angelo 30.11.2026); {@code null} ohne. */
    private volatile AttachmentChatTools attachments;
    /**
     * Ob die offene Seite im Volltext mitgeht (Composer-Schalter „Aktuelle Seite mitsenden“, Angelo 30.11.2026); aus
     * bleibt sie Bereich, das Modell liest sie dann nur per Werkzeug.
     */
    private boolean sendOpenPage = true;

    /** Werkzeuge der gezeigten Perspektive zusätzlich zu allen anderen (Proving Ground: Gherkin aus einer Sitzung). */
    private ChatToolset extraTools;
    /** Ob den Werkzeugen das Ende der Frage schon gemeldet ist ({@link #endQuestion()}). */
    private final java.util.concurrent.atomic.AtomicBoolean questionEnded =
            new java.util.concurrent.atomic.AtomicBoolean();
    private String extraRules;

    /**
     * Gibt der Frage zusätzlich die Werkzeuge {@code tools} der gezeigten Perspektive samt ihren Regeln für die
     * Systemnachricht (Angelo 01.12.2026: Gherkin aus einer Testsitzung, zusammen mit Wissenssuche und Anhängen).
     * Anders als {@link #withToolset} bleiben Wissenswerkzeuge, Anhänge und Websuche, wie sie sind.
     */
    public ChatTurn extraTools(ChatToolset tools, String rules) {
        this.extraTools = tools;
        this.extraRules = rules;
        return this;
    }

    /** Die Dateianhänge des Chats: nur ihre Namen gehen mit, lesen kann das Modell sie mit eigenen Werkzeugen. */
    public ChatTurn attachments(AttachmentChatTools attachments) {
        this.attachments = attachments == null || attachments.isEmpty() ? null : attachments;
        return this;
    }

    /** Die Trefferliste der Suche, die vorne ist ({@link #searchHits}); {@code null} ohne. */
    private SearchHits searchHits;

    /**
     * Die Trefferliste der Suche, die der Benutzer vor sich hat (Angelo 02.12.2026, Seiten-Pille an und Suche vorne):
     * Sie steht als Liste von Bezügen in der Systemnachricht, und ihre Seiten darf das Modell lesen, auch außerhalb des
     * Bereichs (was ich sehe, sieht der Bot). Seiten gehen nie gekürzt mit: hier gar kein Text, vollständig nur über
     * {@value ChatTools#READ}.
     */
    public ChatTurn searchHits(SearchHits hits) {
        this.searchHits = hits == null || hits.entries().isEmpty() ? null : hits;
        return this;
    }

    /** Ob die offene Seite im Volltext mitgeht (Vorgabe an). */
    public ChatTurn sendingOpenPage(boolean send) {
        this.sendOpenPage = send;
        return this;
    }

    /**
     * Die Schreibwerkzeuge dieses Turns (Composer-Schalter „Schreiben“, ADR 0045): zusätzlich zu den übrigen
     * Werkzeugen, mit ihren Regeln und der Gliederung des offenen Dokuments im Systemhinweis. Gilt nur mit Werkzeugen.
     */
    public ChatTurn writing(com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools writing) {
        this.writing = writing;
        if (writing != null) {
            writing.subTasks(documentSubTasks()).deleteConsent((artifact, ask) -> deletionConsent(ask))
                    .writeConsent((artifact, ask) -> writePermission(ask));
        }
        return this;
    }

    /** Titel der Rückfrage, wenn die KI ein Artefakt löschen möchte. */
    static final String DELETION_TITLE = "Löschen bestätigen";

    /**
     * Fragt im Verlauf dieser Antwort, ob die KI genau dieses Artefakt löschen darf, und wartet auf den Klick. Stopp,
     * ein geschlossener Chat oder keine Antwort heißen: nicht löschen.
     */
    private boolean deletionConsent(String description) {
        if (cancelRequested) {
            return false;
        }
        java.util.concurrent.CompletableFuture<Boolean> answer = new java.util.concurrent.CompletableFuture<>();
        consenting = Thread.currentThread();
        try {
            ui.execute(() -> {
                try {
                    listener.confirmDeletion(DELETION_TITLE, description, answer::complete);
                } catch (RuntimeException e) {
                    answer.complete(null);
                }
            });
            return Boolean.TRUE.equals(answer.get()) && !cancelRequested;
        } catch (InterruptedException | ExecutionException e) {
            return false;
        } finally {
            consenting = null;
            Thread.interrupted();
        }
    }

    /** Titel der Rückfrage, wenn die KI ein fremdes Artefakt ändern möchte (ADR 0058 §3). */
    static final String WRITE_PERMISSION_TITLE = "Bestätigung nötig";

    /**
     * Fragt im Verlauf dieser Antwort, ob die KI ein fremdes Artefakt ändern darf, und wartet ohne Zeitlimit auf den
     * Klick (ADR 0058 §3). Stopp, ein geschlossener Chat oder keine Antwort heißen: nicht ändern.
     */
    private com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.Permission writePermission(
            String description) {
        var refused = com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.Permission.NO;
        if (cancelRequested) {
            return refused;
        }
        java.util.concurrent.CompletableFuture<com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools
                .Permission> answer = new java.util.concurrent.CompletableFuture<>();
        consenting = Thread.currentThread();
        try {
            ui.execute(() -> {
                try {
                    listener.askWritePermission(WRITE_PERMISSION_TITLE, description, answer::complete);
                } catch (RuntimeException e) {
                    answer.complete(null);
                }
            });
            var chosen = answer.get();
            return chosen == null || cancelRequested ? refused : chosen;
        } catch (InterruptedException | ExecutionException e) {
            return refused;
        } finally {
            consenting = null;
            Thread.interrupted();
        }
    }

    /**
     * Die Unteraufträge für das Zusammenführen von Dokumenten (ADR 0057 §3): dieselben gestreamten Anfragen und derselbe
     * Vorrat mit der Grenze „Parallele Agenten (intern)“ wie die Auswertung von Treffern (ADR 0055). Beim Wert 1 läuft
     * ein Auftrag nach dem anderen.
     */
    private com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.SubTasks documentSubTasks() {
        return new com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.SubTasks() {
            @Override
            public Answer ask(List<AiChat.Message> messages) {
                if (cancelRequested) {
                    return Answer.failed(CANCELLED);
                }
                SubAgentOutcome outcome = streamSubAgent(messages);
                return outcome.failure() == null ? Answer.of(outcome.text()) : Answer.failed(outcome.failure());
            }

            @Override
            public boolean fits(List<AiChat.Message> messages, String expectedAnswer) {
                ModelBudget limits = budget();
                if (limits == null) {
                    return true;
                }
                // Die Anfrage muss ganz hinein und die Antwort ganz in das Ausgabelimit: nichts wird gekürzt.
                return ChatRoom.left(limits, gauge, messages, List.of(), 1) > 0
                        && ModelBudget.tokens(expectedAnswer == null ? "" : expectedAnswer) <= limits.answerTokens();
            }

            @Override
            public boolean cancelled() {
                return cancelRequested;
            }

            @Override
            public <T> java.util.concurrent.CompletableFuture<T> submit(java.util.function.Supplier<T> work) {
                try {
                    return java.util.concurrent.CompletableFuture.supplyAsync(work, subAgentPool());
                } catch (java.util.concurrent.RejectedExecutionException ended) {
                    return java.util.concurrent.CompletableFuture.failedFuture(ended);
                }
            }
        };
    }

    /**
     * Wissen per Werkzeug (ADR 0033): Die offene Seite geht im Volltext mit, alles andere im Bereich holt sich das
     * Modell über die Werkzeuge. Hat der Dienst Werkzeuge für dieses Modell schon abgelehnt, bleibt es bei der Suche.
     *
     * @param open die Seite, die der Benutzer gerade offen hat, oder {@code null} bei Space, Quelle oder allen Quellen
     */
    /**
     * Ob der Turn Wissen per Werkzeug will ({@link #knowledgeByTools}), auch wenn der Dienst Werkzeuge für dieses
     * Modell schon einmal abgelehnt hat: Mit eingeschalteter Websuche versucht er es dann trotzdem, denn ohne
     * Werkzeuge gibt es keine Websuche (Angelo 27.11.2026).
     */
    private boolean toolsAsked;

    public ChatTurn knowledgeByTools(PageKey open) {
        this.toolsAsked = kind == Kind.QUESTION;
        this.byTools = toolsAsked && !WITHOUT_TOOLS.contains(model);
        this.openPage = open;
        return this;
    }

    /**
     * Suchmethode „Nachbarseiten“ (R2, C1): die Stellung der Suchoptionen beim Senden; die Suche im Bereich nimmt dann
     * Nachbarn der besten Treffer dazu, die die Frage auch treffen, nie von außerhalb des Bereichs.
     */
    public ChatTurn searchingNeighbors(boolean on) {
        this.neighbors = on;
        return this;
    }

    private boolean neighbors;

    /**
     * Suchmethode „Synonyme der Fachbegriffe“ (K5a): die Stellung der Suchoptionen beim Senden; die Suche im Bereich
     * sucht dann zu bestätigten Fachbegriffen auch ihre vorgeschlagenen Synonyme.
     */
    public ChatTurn searchingGlossarySynonyms(boolean on) {
        this.glossarySynonyms = on;
        return this;
    }

    private boolean glossarySynonyms;

    /**
     * Die Wurzeln der Auswahl links (Quelle, Space, Seite samt Unterseiten), wie der Baum sie zeigt. Solange der
     * Katalog die Auswahl nicht vollständig kennt (etwa ein SharePoint-Ordner, ADR 0040 Punkt 3, oder ein nur teilweise
     * geladener Space), ergänzen die Werkzeuge ihn über die gemeinsame Navigation ({@link LiveArea}); ein solcher
     * Bereich ist ein Bereich, auch wenn der Katalog dort keine Seite kennt (Angelo 26.11.2026: bei SharePoint antwortete der Chat trotz Auswahl, ihm lägen
     * keine Wissensquellen vor).
     */
    public ChatTurn area(List<com.aresstack.spaceharvester.application.holdings.Selection.Root> roots) {
        this.selectedRoots = List.copyOf(roots);
        List<com.aresstack.spaceharvester.application.holdings.Selection.Root> referenced = references.stream()
                .map(ChatRecord.Reference::root).toList();
        this.areaRoots = union(selectedRoots, referenced);
        // Verweise aus dem Baum erschließt immer die Navigation: Der Katalog der Auswahl kennt sie nicht.
        this.liveRoots = union(LiveArea.complementing(scope, selectedRoots), referenced);
        if (scope == null && !liveRoots.isEmpty()) {
            scope = new PageSelection(com.aresstack.spaceharvester.application.snapshot.PageSet.EMPTY,
                    com.aresstack.spaceharvester.application.holdings.HoldingCounts.ZERO, List.of(), false);
        }
        return this;
    }

    /**
     * Verweise auf Knoten des Quellenbaums, die der Benutzer in diesen Chat gezogen hat (Angelo 02.12.2026): Sie gehören
     * samt Unterseiten zum Bereich, auch außerhalb der Auswahl links, und das Modell liest sie mit denselben Werkzeugen
     * wie den Bereich ({@value ChatTools#READ}, {@value ChatTools#LIST}, {@value ChatTools#SEARCH}), nie mit den
     * Werkzeugen für Dateianhänge.
     */
    public ChatTurn references(List<ChatRecord.Reference> references) {
        this.references = List.copyOf(references);
        return area(selectedRoots);
    }

    private List<ChatRecord.Reference> references = List.of();
    private List<com.aresstack.spaceharvester.application.holdings.Selection.Root> selectedRoots = List.of();

    private static <T> List<T> union(List<T> first, List<T> second) {
        java.util.LinkedHashSet<T> all = new java.util.LinkedHashSet<>(first);
        all.addAll(second);
        return List.copyOf(all);
    }

    /**
     * Die Wurzeln samt den Spaces jeder als Verweis gezogenen ganzen Quelle: Die Navigation listet Startseiten nur je
     * Space, sonst fände {@value ChatTools#LIST} ohne knoten unter einer Quelle nichts (Codex-Befund zu #1956). Läuft
     * im Turn, nicht auf dem EDT; lässt sich die Quelle nicht befragen, bleibt ihre Wurzel, wie sie ist.
     */
    private List<com.aresstack.spaceharvester.application.holdings.Selection.Root> withReferencedSpaces(
            List<com.aresstack.spaceharvester.application.holdings.Selection.Root> roots) {
        List<com.aresstack.spaceharvester.application.holdings.Selection.Root> all = new ArrayList<>(roots);
        for (ChatRecord.Reference reference : references) {
            if (reference.spaceKey() != null) {
                continue;
            }
            try {
                for (com.aresstack.spaceharvester.application.sources.Partition space
                        : workspace.spaces(reference.sourceId())) {
                    all.add(com.aresstack.spaceharvester.application.holdings.Selection.Root.space(
                            reference.sourceId(), space.key()));
                }
            } catch (RuntimeException unavailable) {
                // Ohne Recht oder Verbindung: die Quelle bleibt als Wurzel, ihre Seiten erreicht nur die Suche.
            }
        }
        return union(all, List.of());
    }

    /** Die Regel für die Systemnachricht: welche Verweise der Chat hat und womit das Modell sie liest. */
    static String referenceRules(List<ChatRecord.Reference> references) {
        StringBuilder b = new StringBuilder("Der Benutzer hat diesem Chat Verweise auf interne Wissensquellen "
                + "angehängt. Es sind keine Dateien: Lies sie nicht mit den Werkzeugen für Anhänge, sondern mit "
                + ChatTools.READ + " (Seite mit ihrer Kennung), " + ChatTools.LIST + " (Unterseiten, mit der Kennung "
                + "als knoten; ein Space oder eine Quelle über ihre Startseiten ohne knoten) und " + ChatTools.SEARCH
                + ". Jeder Verweis gehört samt allen Unterseiten zum Bereich. Verweise:");
        for (ChatRecord.Reference reference : references) {
            b.append("\n- ").append(referenceLabel(reference));
        }
        return b.toString();
    }

    /** Titel und Kennung eines Verweises, wie er in der Frage und in den Regeln steht. */
    public static String referenceLabel(ChatRecord.Reference reference) {
        String id = reference.pageId() != null
                ? ChatTools.ref(new PageKey(reference.sourceId(), reference.pageId()))
                : reference.spaceKey() != null ? "Space " + reference.spaceKey() + " in " + reference.sourceId()
                : "Quelle " + reference.sourceId();
        return reference.title() + " [" + id + "]";
    }

    /**
     * Artefakte des Projekts, die der Benutzer mit dieser Frage in den Chat gezogen hat (Angelo 04.12.2026): Die
     * Systemnachricht nennt sie mit Kennung, damit das Modell bei gleichen Titeln weiß, welche gemeint sind.
     */
    public ChatTurn artifactReferences(List<ChatRecord.ArtifactReference> artifacts) {
        this.artifactReferences = List.copyOf(artifacts);
        return this;
    }

    private List<ChatRecord.ArtifactReference> artifactReferences = List.of();

    /** Die Regel für die Systemnachricht zu gezogenen Artefakten. */
    static String artifactRules(List<ChatRecord.ArtifactReference> artifacts) {
        StringBuilder b = new StringBuilder("Der Benutzer hat dieser Frage Artefakte des Projekts als Verweise "
                + "angehängt. Die Kennung (D…, G…, B…) bestimmt das Artefakt eindeutig, auch wenn Titel gleich sind: "
                + "Spricht er von „diesen“, „beiden“ oder „den angehängten“, meint er genau diese Kennungen. Lies "
                + "sie mit dokument_gliederung und abschnitt_lesen bzw. grafik_lesen; rate nie eine andere Kennung. "
                + "Lesen geht immer, ändern oder zusammenlegen nur mit eingeschalteter Schreibumgebung. "
                + "Angehängte Artefakte:");
        for (ChatRecord.ArtifactReference artifact : artifacts) {
            b.append("\n- ").append(artifact.label());
        }
        return b.toString();
    }

    /** Die Frage samt den Zeilen gezogener Artefakte (Art, Kennung und Titel, kein Inhalt). */
    public static String withArtifactMarks(String question, List<ChatRecord.ArtifactReference> artifacts) {
        if (artifacts.isEmpty()) {
            return question;
        }
        StringBuilder b = new StringBuilder(question).append('\n');
        for (ChatRecord.ArtifactReference artifact : artifacts) {
            b.append('\n').append(REFERENCE_MARK).append(artifact.label()).append(')');
        }
        return b.toString();
    }

    /** Vorsatz einer Verweiszeile in der Frage. */
    public static final String REFERENCE_MARK = "(Verweis: ";

    /** Die Frage samt den Zeilen ihrer Verweise (Titel und Kennung, kein Inhalt). */
    public static String withReferenceMarks(String question, List<ChatRecord.Reference> references) {
        if (references.isEmpty()) {
            return question;
        }
        StringBuilder b = new StringBuilder(question).append('\n');
        for (ChatRecord.Reference reference : references) {
            b.append('\n').append(REFERENCE_MARK).append(referenceLabel(reference)).append(')');
        }
        return b.toString();
    }

    private List<com.aresstack.spaceharvester.application.holdings.Selection.Root> liveRoots = List.of();
    /** Alle Wurzeln der Auswahl, für die Analyse-Werkzeuge ({@link AreaAnalysisChatTools}). */
    private List<com.aresstack.spaceharvester.application.holdings.Selection.Root> areaRoots = List.of();
    /** Der Thread, der gerade auf die Rückfrage „Indexieren / Nicht jetzt“ wartet; Stopp weckt ihn. */
    private volatile Thread consenting;
    private LiveArea.Navigation navigation;

    /** Für Tests: eine andere Navigation für {@link #area}. */
    ChatTurn navigation(LiveArea.Navigation navigation) {
        this.navigation = Objects.requireNonNull(navigation, "navigation");
        return this;
    }

    /**
     * Schaubilder über die Bildgenerierung ({@value ModelChatTools#DIAGRAM}); ohne Aufruf bietet der Turn das
     * Werkzeug nicht an.
     */
    public ChatTurn diagrams(ModelChatTools.Diagrams diagrams) {
        this.diagrams = diagrams;
        return this;
    }

    /**
     * Leseansicht und Favoriten ({@link ReaderFavoriteChatTools}, Angelo 30.11.2026); ohne Aufruf bietet der Turn die
     * Werkzeuge nicht an.
     *
     * @param chatId die Kennung des Chats, nach der der Favoritenordner heißt
     */
    public ChatTurn readerAndFavorites(ReaderFavoriteChatTools.Host host, String chatId) {
        this.readerHost = host;
        this.chatId = chatId;
        return this;
    }

    private volatile ReaderFavoriteChatTools.Host readerHost;
    private volatile String chatId;

    /** Die KI-Freigabe dieses Turns; ohne Aufruf trägt er nichts ein. */
    public ChatTurn releasing(Releases releases) {
        this.releases = Objects.requireNonNull(releases, "releases");
        return this;
    }

    /**
     * Werkzeuge der aktiven Perspektive statt der Wissenswerkzeuge (#1151): Der Chat bleibt derselbe, nur was das
     * Modell für diese Frage tun darf, kommt aus der Perspektive – im Command Deck der Maskenassistent. Ohne
     * Wissenssuche und ohne Rückfall: Lehnt der Dienst Werkzeuge ab, endet die Frage mit einer Meldung.
     *
     * @param tools  die Werkzeuge
     * @param system die Systemnachricht dazu
     */
    public ChatTurn withToolset(ChatToolset tools, String system) {
        this.custom = Objects.requireNonNull(tools, "tools");
        this.customSystem = Objects.requireNonNull(system, "system");
        return this;
    }

    /** Die feste Meldung, wenn der Dienst für dieses Modell keine Werkzeuge annimmt. */
    public static final String NO_TOOLS = "Das gewählte Modell nimmt keine Werkzeuge an; ohne Werkzeuge kann der "
            + "Chat hier nichts lesen oder ausfüllen.";

    /** Die Meldung, wenn der Dienst Werkzeuge ablehnt, die Websuche aber an ist (sie braucht Werkzeuge). */
    public static final String NO_WEB_TOOLS = "Der KI-Dienst hat die Anfrage mit Werkzeugen abgelehnt; ohne Werkzeuge "
            + "kann der Chat nicht im Web suchen.";

    /**
     * Die Meldung, wenn der Dienst Werkzeuge ablehnt, der Chat aber Dateianhänge hat: Sie gehen nur als Referenz mit
     * und sind nur per Werkzeug lesbar (Angelo 30.11.2026); nie still ohne ihren Inhalt antworten.
     */
    public static final String NO_ATTACHMENT_TOOLS = "Das gewählte Modell nimmt keine Werkzeuge an; die angehängten "
            + "Dateien liest der Chat nur per Werkzeug. Bitte unter Einstellungen › KI-Dienst › Modelle ein Modell mit "
            + "Werkzeugen wählen.";

    /**
     * Ob der Dienst die Anfrage wegen der Kontextlänge abgewiesen hat (OpenAI-kompatibel „maximum context length“,
     * „context_length_exceeded“, deutsche Dienste „Kontextlänge“). Sonst hielte der Chat das für fehlende
     * Werkzeugunterstützung.
     */
    static boolean contextExceeded(AiChatException error) {
        if (error.kind() != AiChatException.Kind.INVALID_REQUEST) {
            return false;
        }
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            String message = t.getMessage() == null ? "" : t.getMessage().toLowerCase(java.util.Locale.ROOT);
            if (message.contains("context length") || message.contains("context_length")
                    || message.contains("context window") || message.contains("context size")
                    || message.contains("kontextlänge")) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ Kontextlänge (Angelo 03.12.2026)

    /**
     * Der Dienst hat die Anfrage wegen der Kontextlänge abgelehnt: Seine Zahlen eichen die Schätzung, eine unbekannte
     * oder zu groß eingetragene Kontextlänge gilt ab da so, wie er sie nennt; dann die leichtere Anfrage oder
     * {@code null}, wenn nichts mehr auszulagern ist.
     */
    private List<AiChat.Message> afterRejection(List<AiChat.Message> messages, List<AiChat.Tool> tools,
                                                AiChatException error) {
        return calibrate(messages, tools, error) == null ? null : lighter(messages, tools);
    }

    /**
     * Eicht die Schätzung an den Zahlen einer Ablehnung wegen der Kontextlänge; die Grenzen des Modells danach, oder
     * {@code null}, wenn die Kontextlänge weder eingestellt noch in der Ablehnung genannt ist.
     */
    private ModelBudget calibrate(List<AiChat.Message> messages, List<AiChat.Tool> tools, AiChatException error) {
        ModelBudget limits = budget();
        java.util.OptionalLong context = ContextOverflow.contextTokens(error);
        if (context.isPresent() && context.getAsLong() <= Integer.MAX_VALUE
                && (limits == null || context.getAsLong() < limits.contextTokens())) {
            int answer = limits != null ? limits.answerTokens()
                    : (int) Math.min(Integer.MAX_VALUE, ContextOverflow.answerTokens(error).orElse(
                    com.aresstack.spaceharvester.ai.AiServiceSettings.DEFAULT_CHAT_MAX_TOKENS));
            if (context.getAsLong() > answer) {
                limits = new ModelBudget((int) context.getAsLong(), answer);
                adoptBudget(limits);
            }
        }
        serviceRejects = true;
        long estimate = gauge.tokens(messages, tools);
        long tokens = ContextOverflow.promptTokens(error, limits == null ? 0 : limits.contextTokens())
                .orElse(limits == null ? estimate : Math.max(estimate, limits.left(0) + 1L));
        gauge.measured(messages, tools, tokens);
        needed = Math.max(needed, tokens);
        TOOL_LOG.log(System.Logger.Level.INFO, "Anfrage zu lang für die Kontextlänge: " + tokens + " Tokens (geschätzt "
                + ChatRoom.estimate(messages, tools) + "), lagere Älteres aus");
        return limits;
    }

    /** Die leichtere Anfrage ohne Werkzeuge samt ihrem Kontextblock. */
    private record LighterWithout(List<AiChat.Message> messages, ChatKnowledge.Context context) {
    }

    /**
     * Wie {@link #afterRejection}, aber ohne Werkzeuge: Das Modell kann nichts nachlesen. Der Kontextblock entsteht neu
     * mit dem gemessenen Platz (jeder Auszug ganz oder gar nicht, Angelo 02.12.2026); reicht das nicht, bleiben die
     * ältesten Nachrichten des Chats weg, jede mit Vermerk. {@code null}, wenn nichts mehr wegbleiben kann.
     */
    private LighterWithout afterRejectionWithout(List<AiChat.Message> messages, ChatKnowledge.Context context,
                                                 AiChatException error) {
        ModelBudget limits = calibrate(messages, List.of(), error);
        if (limits == null) {
            return null;
        }
        long limit = limits.left(0);
        List<AiChat.Message> out = new ArrayList<>(messages);
        ChatKnowledge.Context now = context;
        int excerpts = 0;
        int earlier = 0;
        if (!context.isEmpty()) {
            List<AiChat.Message> frame = new ArrayList<>(out);
            frame.set(0, AiChat.Message.system(ChatKnowledge.SYSTEM_PROMPT));
            ChatKnowledge.Context smaller = ChatKnowledge.assemble(context.accepted(),
                    ChatRoom.left(limits, gauge, frame, List.of(), 1));
            if (smaller.accepted().size() < context.accepted().size()) {
                excerpts = context.accepted().size() - smaller.accepted().size();
                now = smaller;
                out.set(0, AiChat.Message.system(systemWithout(smaller)));
            }
        }
        int asked = 1 + historyMessages().size();
        for (int i = 1; i < asked && i < out.size() && (excerpts + earlier == 0
                || gauge.tokens(out, List.of()) > limit); i++) {
            AiChat.Message message = out.get(i);
            if (ContextOverflow.isReference(message.text())) {
                continue;
            }
            boolean user = message.role() == AiChat.Role.USER;
            String reference = ContextOverflow.messageReference(i, user,
                    (long) Math.ceil(ChatRoom.tokens(message) * gauge.ratio()), false);
            AiChat.Message replacement = user ? AiChat.Message.user(reference) : AiChat.Message.assistant(reference);
            if (ChatRoom.tokens(replacement) >= ChatRoom.tokens(message)) {
                continue; // ein Vermerk, der nicht kleiner ist, bringt nichts
            }
            out.set(i, replacement);
            earlier++;
        }
        if (excerpts + earlier == 0) {
            return null;
        }
        offloaded = offloaded.plus(new ContextOverflow.Offloaded(0, earlier, false, false, excerpts));
        return new LighterWithout(out, now);
    }

    /** Eine vom Dienst genannte Kontextlänge gilt für den Rest des Turns. */
    private void adoptBudget(ModelBudget limits) {
        synchronized (this) {
            budget = limits;
            budgetKnown = true;
        }
    }

    /**
     * Dieselbe Anfrage mit Älterem nur als Verweis, bis sie nach den Messungen in die Kontextlänge passt; mindestens
     * eines wird ausgelagert. Reihenfolge: Werkzeugergebnisse früherer Runden, ältere Nachrichten des Chats,
     * Werkzeugergebnisse der letzten Runde, die offene Seite, zuletzt die Frage selbst. Gekürzt wird nichts: Was
     * ausgelagert ist, liest das Modell bei Bedarf neu, Werkzeugergebnisse mit demselben Werkzeug, Nachrichten mit
     * {@value ContextOverflow#READ_MESSAGE}. {@code null}, wenn nichts mehr auszulagern ist.
     */
    private List<AiChat.Message> lighter(List<AiChat.Message> messages, List<AiChat.Tool> tools) {
        ModelBudget limits = budget();
        return limits == null ? null : lighter(messages, tools, limits.left(0));
    }

    /** Wie oben, bis die Anfrage höchstens {@code limit} Tokens hat. */
    private List<AiChat.Message> lighter(List<AiChat.Message> messages, List<AiChat.Tool> tools, long limit) {
        List<AiChat.Message> out = new ArrayList<>(messages);
        int asked = 1 + historyMessages().size();
        int lastCalls = -1;
        for (int i = out.size() - 1; i >= 0; i--) {
            AiChat.Message message = out.get(i);
            if (message.role() == AiChat.Role.ASSISTANT && message.toolCalls() != null
                    && !message.toolCalls().isEmpty()) {
                lastCalls = i;
                break;
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < lastCalls; i++) {
            if (out.get(i).role() == AiChat.Role.TOOL) {
                order.add(i);
            }
        }
        for (int i = 1; i < asked && i < out.size(); i++) {
            order.add(i);
        }
        for (int i = Math.max(0, lastCalls + 1); i < out.size(); i++) {
            if (out.get(i).role() == AiChat.Role.TOOL) {
                order.add(i);
            }
        }
        order.add(0);
        if (asked < out.size()) {
            order.add(asked);
        }
        int toolResults = 0;
        int earlier = 0;
        boolean page = false;
        boolean question = false;
        boolean changed = false;
        for (int index : order) {
            if (changed && gauge.tokens(out, tools) <= limit) {
                break;
            }
            AiChat.Message message = out.get(index);
            if (ContextOverflow.isReference(message.text())) {
                continue;
            }
            long tokens = (long) Math.ceil(ChatRoom.tokens(message) * gauge.ratio());
            AiChat.Message replacement;
            if (index == 0) {
                String light = lighterSystem;
                if (light == null || !message.text().equals(fullSystem)) {
                    continue;
                }
                replacement = AiChat.Message.system(light);
            } else if (message.role() == AiChat.Role.TOOL) {
                replacement = AiChat.Message.tool(message.toolCallId(),
                        ContextOverflow.toolReference(toolName(out, index), tokens, index));
            } else if (index == asked && message.role() == AiChat.Role.USER) {
                replacement = AiChat.Message.user(ContextOverflow.questionReference(index, tokens));
            } else if (index < asked && (message.role() == AiChat.Role.USER
                    || message.role() == AiChat.Role.ASSISTANT)) {
                String reference = ContextOverflow.messageReference(index, message.role() == AiChat.Role.USER,
                        tokens, true);
                replacement = message.role() == AiChat.Role.USER ? AiChat.Message.user(reference)
                        : AiChat.Message.assistant(reference);
            } else {
                continue;
            }
            if (ChatRoom.tokens(replacement) >= ChatRoom.tokens(message)) {
                continue; // ein Verweis, der nicht kleiner ist, bringt nichts
            }
            out.set(index, replacement);
            if (index == 0) {
                page = true;
            } else if (message.role() == AiChat.Role.TOOL) {
                // Das Ergebnis bleibt beim Client; das Modell liest es unverändert zurück, ohne das Werkzeug erneut
                // auszuführen.
                offloadedMessages.put(index, message.text());
                toolResults++;
            } else {
                offloadedMessages.put(index, message.text());
                if (index == asked) {
                    question = true;
                } else {
                    earlier++;
                }
            }
            changed = true;
        }
        if (!changed) {
            return null;
        }
        ContextOverflow.Offloaded now = new ContextOverflow.Offloaded(toolResults, earlier, page, question, 0);
        offloaded = offloaded.plus(now);
        TOOL_LOG.log(System.Logger.Level.INFO, "Kontextlänge: ausgelagert " + now + ", jetzt ca. "
                + gauge.tokens(out, tools) + " von " + limit + " Tokens");
        String what = "Anfrage zu lang für die Kontextlänge des Modells – Älteres geht nur als Verweis mit";
        onUi(() -> listener.using(what));
        return out;
    }

    /** Der Name des Werkzeugs zum Ergebnis an {@code index}, aus dem Aufruf in der Nachricht des Modells davor. */
    private static String toolName(List<AiChat.Message> messages, int index) {
        String id = messages.get(index).toolCallId();
        for (int i = index - 1; i >= 0; i--) {
            List<AiChat.ToolCall> calls = messages.get(i).toolCalls();
            if (calls == null) {
                continue;
            }
            for (AiChat.ToolCall call : calls) {
                if (Objects.equals(call.id(), id)) {
                    return call.name();
                }
            }
        }
        return null;
    }

    /** Ob die Antwort mit Werkzeugen entsteht: Nur dann liest das Modell Ausgelagertes neu. */
    private volatile boolean byToolsAnswer = true;

    /** Der Hinweis unter der Antwort, falls Älteres nur als Verweis mitging; sonst leer. */
    private String overflowNotice() {
        ContextOverflow.Offloaded done = offloaded;
        if (!done.any()) {
            return "";
        }
        return "\n\n" + ContextOverflow.notice(needed, budget(), done, byToolsAnswer);
    }

    /** Die Meldung, wenn auch ohne alles Auslagerbare nichts passt, mit der technischen Ursache. */
    private String tooLong(AiChatException error) {
        return ContextOverflow.failure(needed, budget(), offloaded) + "\nTechnische Ursache: " + describe(error);
    }

    /**
     * Die Werkzeuge {@code base} samt {@value ContextOverflow#READ_MESSAGE}, sobald eine Nachricht des Chats nur als
     * Verweis mitgeht ({@link #lighter}); vorher unverändert.
     */
    private ChatToolset withMessageReader(ChatToolset base) {
        return new ChatToolset() {
            @Override
            public List<AiChat.Tool> definitions() {
                if (offloadedMessages.isEmpty()) {
                    return base.definitions();
                }
                List<AiChat.Tool> all = new ArrayList<>(base.definitions());
                all.add(new AiChat.Tool(ContextOverflow.READ_MESSAGE, "Liest einen Inhalt dieses Chats unverändert, "
                        + "der wegen der Kontextlänge nur als Verweis in der Anfrage steht (früheres Werkzeugergebnis, "
                        + "frühere Frage, frühere Antwort oder die zu lange Frage selbst); " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"nummer\":{\"type\":\"integer\",\"description\":\"Nummer aus dem Verweis\"},"
                                + "\"ab\":{\"type\":\"integer\",\"description\":\"ab diesem Zeichen, Vorgabe 0\"}},"
                                + "\"required\":[\"nummer\"]}"));
                return all;
            }

            @Override
            public String run(AiChat.ToolCall call) {
                if (!ContextOverflow.READ_MESSAGE.equals(call.name())) {
                    return base.run(call);
                }
                var arguments = DeckChatTools.arguments(call);
                int number = arguments.path("nummer").asInt(-1);
                String text = offloadedMessages.get(number);
                if (text == null) {
                    return "Keine ausgelagerte Nachricht Nr. " + number + "; ausgelagert sind: "
                            + new java.util.TreeSet<>(offloadedMessages.keySet());
                }
                return DeckChatTools.page("Nachricht Nr. " + number, text, arguments.path("ab").asInt(0));
            }

            @Override
            public String describe(AiChat.ToolCall call) {
                return ContextOverflow.READ_MESSAGE.equals(call.name()) ? "Liest einen ausgelagerten Inhalt des Chats"
                        : base.describe(call);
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

    /** Für Tests: ein anderes Begriffswissen für {@value ChatTools#TERM}. */
    ChatTurn termLookup(ChatTools.TermLookup lookup) {
        this.termLookup = Objects.requireNonNull(lookup, "lookup");
        return this;
    }

    private ChatTools.TermLookup termLookup;

    /**
     * Die Auswertungsmodelle für Seiten des Bereichs ({@value ChatTools#STATEMENTS}, {@value ChatTools#PODCAST});
     * ohne Aufruf bietet der Turn sie nicht an.
     */
    public ChatTurn pageModels(ChatTools.PageModels models) {
        this.pageModels = models;
        return this;
    }

    private ChatTools.PageModels pageModels;

    /**
     * Schalter „Interne Suche“ im Composer (Angelo 23.11.2026): {@code sources} liefert die Wissensquellen, die die
     * globale Suche des Modells durchsuchen darf (die für die KI freigegebenen); {@code null} lässt das Werkzeug weg.
     */
    public ChatTurn appSearch(java.util.function.Supplier<Set<String>> sources) {
        return appSearch(sources, sources);
    }

    public ChatTurn appSearch(java.util.function.Supplier<Set<String>> sources,
                              java.util.function.Supplier<Set<String>> explicitSources) {
        this.appSources = sources;
        this.explicitAppSources = explicitSources;
        return this;
    }

    private java.util.function.Supplier<Set<String>> appSources;
    private java.util.function.Supplier<Set<String>> explicitAppSources;

    /**
     * Suchagent (Angelo 24.11.2026): In der Suche, und ohne gewählten Bereich, recherchiert das Modell mit den
     * zugeschalteten Werkzeugen (Bereich als Filter, interne Suche, Websuche) gründlich, bis es fertig ist, statt nach
     * einer Suche aufzugeben; ohne jedes Werkzeug antwortet es aus eigenem Wissen.
     */
    public ChatTurn searchAgent() {
        this.searchAgent = true;
        return this;
    }

    /** Ob der Turn ein Suchagent ist. */
    private boolean searchAgent;

    /**
     * Wie viele Unteragenten gleichzeitig Treffer der internen Suche auswerten und wie viele Werkzeugaufrufe einer
     * Runde (außer Browser) gleichzeitig laufen (Menü „Parallele Agenten (intern)“, Angelo 24.11.2026).
     */
    public ChatTurn parallelAgents(int agents) {
        this.agents = Math.max(1, agents);
        return this;
    }

    private int agents = 1;

    /**
     * Ob Unteragenten Seiten auswerten: mit Wissen (Bereich oder interne Suche) und mehr als einem parallelen Agenten.
     * Auf 1 liest das Modell jede Seite selbst, ohne weitere Threads (Angelo 04.12.2026, ADR 0055 Punkt 4).
     */
    private boolean subAgents() {
        return agents > 1 && (scope != null || appSources != null);
    }

    /**
     * Ein Pool für alle Unteragenten dieser Frage (ADR 0055 Punkt 5): Auch mehrere Suchen und {@value
     * ChatTools#EVALUATE} einer Runde laufen zusammen höchstens „Parallele Agenten (intern)“ gleichzeitig.
     */
    private java.util.concurrent.ExecutorService subAgentPool;
    /** Die Auswertungen dieser Frage je Seite und Prüffrage, auch laufende (ADR 0055 Punkt 7). */
    private final Map<String, java.util.concurrent.CompletableFuture<String>> evaluations =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** Die laufenden Anfragen der Unteragenten, damit Stopp sie beendet. */
    private final Set<AiChat.Task> subTasks = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Ein Favoriten-Ordner ist der Bereich (ADR 0034 §5): {@code nodes} liefert seine Unterordner und Favoriten für
     * {@value ChatTools#LIST}; {@code null} für jeden anderen Bereich.
     */
    public ChatTurn collection(CollectionNodes nodes) {
        this.collection = nodes;
        return this;
    }

    private CollectionNodes collection;

    /** Die offene Ansicht, für die der Turn arbeitet ({@link Foreground}), oder {@code null}. */
    private volatile String view;
    /** Solange der Turn arbeitet, lassen KI-Anfragen gewöhnlicher Aufträge ihm den Vortritt. */
    private volatile Foreground.Hold busy = () -> { };

    /**
     * Der Turn arbeitet für die offene Ansicht (Angelo 24.11.2026): Vom Senden bis zur Antwort warten die KI-Anfragen
     * gewöhnlicher Aufträge, und was er an Aufträgen anlegt (etwa „Suchtreffer vorbereiten“), startet vor allen anderen.
     * Wird die Ansicht verlassen, verliert beides den Vorrang.
     */
    public ChatTurn inView(String view) {
        this.view = view;
        return this;
    }

    /** Startet den Turn auf einem eigenen Thread; kehrt sofort zurück. */
    public void start() {
        String working = view;
        busy = Foreground.busy(working);
        Thread worker = new Thread(() -> Foreground.run(working, () -> {
            try {
                run();
            } catch (RuntimeException | Error e) {
                failUnexpectedly(e);
                if (e instanceof Error error) {
                    throw error;
                }
            }
        }), "chat-turn");
        worker.setDaemon(true);
        worker.start();
    }

    /** Bricht Suche oder Antwort ab; die Abbruchmeldung kommt über den Listener. */
    public void cancel() {
        cancelRequested = true;
        Thread asking = consenting;
        if (asking != null) {
            asking.interrupt();
        }
        ChatToolset using = toolset;
        if (using != null) {
            using.cancel();
        }
        ProgressiveSearch running = search;
        if (running != null) {
            running.cancel();
        }
        AiChat.Task streaming = task;
        if (streaming != null) {
            streaming.cancel();
        }
        subTasks.forEach(AiChat.Task::cancel);
    }

    private void run() {
        WebSearch web = webSearch;
        if (web != null && web.begin() != null) {
            web.begin().run();
        }
        if (custom != null) {
            if (writing != null) {
                custom.documents(writing);
            }
            toolset = withMessageReader(withWriting(withModelTools(withWebSearch(custom))));
            onUi(() -> listener.context(ChatKnowledge.Context.EMPTY));
            round(conversation(withWebSearchRules(customSystem), question), 0);
        } else if (byTools || toolsAsked && web != null || extraTools != null) {
            // die Werkzeuge der Perspektive (Proving Ground) brauchen den Weg mit Werkzeugen, auch ohne Bereich
            runWithTools();
        } else {
            runWithSearch();
        }
    }

    /** Ohne Werkzeuge: Wissen aus Suche oder ganzen Seiten im Kontextblock (vor ADR 0033, und als Rückfall). */
    private void runWithSearch() {
        // Nur wenn Werkzeuge gewollt waren (eine Frage): „Was ist neu?“ läuft absichtlich ohne Werkzeuge.
        if (attachments != null && toolsAsked) {
            // Mit der Begründung des Dienstes: „keine Werkzeuge“ ist sonst nur eine Vermutung (Angelo 04.12.2026).
            AiChatException rejected = toolsRejected;
            String message = rejected == null ? NO_ATTACHMENT_TOOLS
                    : NO_ATTACHMENT_TOOLS + "\n" + describe(rejected);
            finish(() -> listener.failed(message));
            return;
        }
        ChatKnowledge.Context context;
        String asked = question;
        if (kind == Kind.WHATS_NEW) {
            Changes changes;
            try {
                changes = changes();
            } catch (RuntimeException e) {
                // Ein Fehler behauptet nie „nichts geändert“: der Turn endet lesbar als Fehler.
                String message = CHANGE_LOG_UNREADABLE + "\nTechnische Ursache: " + e.getClass().getSimpleName()
                        + (e.getMessage() == null ? "" : ": " + e.getMessage());
                finish(() -> listener.failed(message));
                return;
            }
            if (changes.fixed() != null) {
                // Ohne Änderung kein Modellaufruf: der feste Satz ist die Antwort.
                String fixed = changes.fixed();
                onUi(() -> listener.context(ChatKnowledge.Context.EMPTY));
                finish(() -> listener.completed(fixed));
                return;
            }
            context = ChatKnowledge.assemble(withoutWithheld(changes.excerpts()), knowledgeRoom());
            asked = whatsNewQuestion(question, changes.total(), context.accepted().size(), changes.since());
        } else {
            try {
                context = gather();
            } catch (RuntimeException e) {
                // Ohne Wissen antwortet das Modell trotzdem; die Statuszeile sagt, dass die Suche scheiterte.
                context = ChatKnowledge.Context.EMPTY;
            }
        }
        if (cancelRequested) {
            finish(() -> listener.cancelled(""));
            return;
        }
        // ADR 0033 Punkt 8 auch ohne Werkzeuge (Angelo 22.11.2026): nur die Seiten, deren Text mitgeht, nie die ganze
        // Auswahl.
        context = releaseDelivered(context);
        ChatKnowledge.Context chosen = context;
        onUi(() -> listener.context(chosen));
        // Ohne Bereich gibt es kein Wissen aus dem Bestand: dann aus eigenem Wissen (Angelo 24.11.2026).
        byToolsAnswer = false;
        answerWithoutTools(conversation(systemWithout(chosen), asked), chosen);
    }

    /** Die Systemnachricht ohne Werkzeuge: eigenes Wissen ohne Bereich, sonst Rolle, Bereich und Kontextblock. */
    private String systemWithout(ChatKnowledge.Context context) {
        return scope == null && kind == Kind.QUESTION ? ChatKnowledge.OWN_KNOWLEDGE_PROMPT
                : ChatKnowledge.systemMessage(area, context);
    }

    /** Stellt die Anfrage ohne Werkzeuge; {@code context} ist der Kontextblock darin. */
    private void answerWithoutTools(List<AiChat.Message> messages, ChatKnowledge.Context context) {
        task = port.stream(new AiChat.Request(messages, model, effort), guarded(new AiChat.Listener() {
            @Override
            public void delta(String text) {
                synchronized (received) {
                    received.append(text);
                }
                onUi(() -> listener.delta(text));
            }

            @Override
            public void completed(String text) {
                String answered;
                boolean streamed;
                synchronized (received) {
                    streamed = received.length() > 0;
                    answered = streamed ? received.toString() : text == null ? "" : text;
                }
                if (answered.isBlank()) {
                    // Wie mit Werkzeugen: ohne jeden Text nie eine leere Blase (Angelo 30.11.2026).
                    finish(() -> listener.failed(EMPTY_ANSWER));
                    return;
                }
                String note = overflowNotice();
                if (!note.isEmpty()) {
                    // Kam die Antwort ohne Deltas (nur als Abschlusstext), geht sie vor dem Hinweis mit; sonst zeigte
                    // die Blase nur den Hinweis.
                    String unshown = streamed ? "" : answered;
                    onUi(() -> listener.delta(unshown + note));
                }
                finish(() -> listener.completed(answered + note));
            }

            @Override
            public void measured(int promptTokens) {
                gauge.measured(messages, List.of(), promptTokens);
            }

            @Override
            public void failed(AiChatException error) {
                if (contextExceeded(error)) {
                    // Auch ohne Werkzeuge nie wegen der Kontextlänge abbrechen (Angelo 03.12.2026).
                    LighterWithout lighter = afterRejectionWithout(messages, context, error);
                    if (lighter != null) {
                        synchronized (received) {
                            received.setLength(0);
                        }
                        if (lighter.context() != context) {
                            onUi(() -> listener.context(lighter.context()));
                        }
                        spawn("chat-turn-round", () -> answerWithoutTools(lighter.messages(), lighter.context()));
                        return;
                    }
                    String message = tooLong(error);
                    finish(() -> listener.failed(message));
                    return;
                }
                String message = describe(error);
                finish(() -> listener.failed(message));
            }

            @Override
            public void reasoning(String text) {
                onUi(() -> listener.reasoning(text));
            }

            @Override
            public void loading() {
                onUi(listener::loading);
            }

            @Override
            public void retrying(AiChat.Retry retry) {
                String note = retryNote(retry);
                onUi(() -> listener.retrying(note));
            }

            @Override
            public void restarted() {
                synchronized (received) {
                    received.setLength(0);
                }
                onUi(() -> listener.replaced(""));
            }

            @Override
            public void cancelled() {
                String partial;
                synchronized (received) {
                    partial = received.toString();
                }
                finish(() -> listener.cancelled(partial));
            }
        }));
        if (cancelRequested) {
            task.cancel();
        }
    }

    /** Systemnachricht, Verlauf ohne abgebrochene Teilantworten (wie im EAC) und die Frage. */
    private List<AiChat.Message> conversation(String system, String asked) {
        List<AiChat.Message> messages = new ArrayList<>();
        messages.add(AiChat.Message.system(system));
        messages.addAll(historyMessages());
        messages.add(AiChat.Message.user(asked));
        return messages;
    }

    /** Der Verlauf, wie er an das Modell geht: Er steht in jeder Anfrage gleich hinter der Systemnachricht. */
    private List<AiChat.Message> historyMessages() {
        List<AiChat.Message> messages = new ArrayList<>();
        for (ChatRecord.Message message : history) {
            if (message.text().isBlank()) {
                continue;
            }
            if (message.user()) {
                messages.add(AiChat.Message.user(message.text()));
            } else if (message.assistant() && !message.cancelled() && !TextToolCalls.leaked(message.text())) {
                // Eine Antwort, die nur ein Werkzeugaufruf als Text war, geht nicht zurück: Sonst ahmt das Modell sie
                // in jeder folgenden Frage nach (Angelo 26.11.2026, „We need to call the tool correctly.“).
                // Schaubilder (SVG) gehen nicht zurück an das Modell, nur ein Vermerk; der Hinweis zur Kontextlänge
                // gilt dem Benutzer und geht auch nicht zurück.
                messages.add(AiChat.Message.assistant(ContextOverflow.withoutNotice(
                        ModelChatTools.withoutDiagrams(message.text()))));
            }
        }
        return messages;
    }

    // ------------------------------------------------------------------ Werkzeuge (ADR 0033)

    /**
     * Mit Werkzeugen: die offene Seite als Quelle [1] im Volltext (bei sehr langen Seiten der Anfang), danach Runden aus
     * Antwort oder Werkzeugaufrufen. Jede Runde prüft den Abbruch; die letzte Runde geht ohne Werkzeuge.
     */
    private void runWithTools() {
        // Was ich sehe, sieht der Bot (Angelo 23.11.2026): Die offene Seite gehört immer dazu, auch wenn die Auflösung
        // des Bereichs sie nicht kennt (etwa ein Ticket aus der Suche, das im Bestandsbaum fehlt).
        Set<PageKey> granted = new java.util.LinkedHashSet<>();
        if (openPage != null) {
            granted.add(openPage);
        }
        if (searchHits != null) {
            granted.addAll(searchHits.keys());
        }
        ChatTools running = new ChatTools(workspace, scope, granted, new ChatTools.Sources() {
            @Override
            public int cite(ChatKnowledge.Excerpt excerpt, PageKey key) {
                return ChatTurn.this.cite(excerpt, key);
            }

            @Override
            public void delivered(String spaceKey, PageKey key) {
                releasePageOrThrow(spaceKey, key);
            }

            @Override
            public void found(PageKey key) {
                if (foundHere.add(key)) {
                    reportProgress();
                }
            }

            @Override
            public void searching(int finished, int total) {
                onUi(() -> listener.searching(finished, total));
            }
        }).neighbors(neighbors).glossarySynonyms(glossarySynonyms).collection(collection)
                .liveArea(liveRoots.isEmpty() ? LiveArea.NONE : new LiveArea(navigation != null ? navigation
                        : LiveArea.of(workspace), withReferencedSpaces(liveRoots)));
        if (termLookup != null) {
            running.termLookup(termLookup);
        }
        // Mit der Trefferliste der Suche liest das Modell ihre Seiten, auch ohne gewählten Bereich.
        running.hitList(searchHits != null);
        if (pageModels != null) {
            running.pageModels(pageModels);
        }
        if (appSources != null) {
            running.appSearch(appSources, explicitAppSources);
        }
        // ADR 0055: Die Suchwerkzeuge werten ihre Treffer ab zwei neuen selbst aus, je Treffer ein Unteragent.
        if (subAgents()) {
            running.evaluatingHits(this::evaluateHits);
        }
        tools = running;
        toolset = new ChatToolset() {
            @Override
            public List<AiChat.Tool> definitions() {
                return running.toolDefinitions();
            }

            @Override
            public String run(AiChat.ToolCall call) {
                return running.run(call);
            }

            @Override
            public String describe(AiChat.ToolCall call) {
                return running.describeWithTitles(call);
            }

            @Override
            public void cancel() {
                running.cancel();
            }
        };
        toolset = withMessageReader(withWriting(withModelTools(withWebSearch(withSubAgents(withAreaAnalyses(toolset,
                running))))));
        String openRef = null;
        ChatKnowledge.Excerpt open = null;
        // Die offene Seite nur als Bezug, falls sie im Volltext mitgeht: so geht sie mit, wenn die Anfrage später die
        // Kontextlänge sprengt (ContextOverflow).
        ChatKnowledge.Excerpt openReference = null;
        int shown = 0;
        int total = 0;
        if (openPage != null && sendOpenPage && running.allows(openPage)) {
            ChatTools.Page page = running.page(openPage);
            String spaceKey = page == null ? null : running.spaceOf(openPage);
            if (spaceKey == null && page != null) {
                spaceKey = page.spaceKey();
            }
            // Angelo 02.12.2026: Eine Seite geht nie gekürzt mit. Passt sie ganz in die Anfrage, geht sie im Volltext
            // mit; sonst nur als Bezug (Titel, Kennung, Länge), und das Modell liest sie mit seite_lesen vollständig.
            if (page != null && !page.text().isBlank() && spaceKey != null) {
                total = page.text().length();
                int room = ChatRoom.left(budget(), gauge, conversation(ChatKnowledge.toolSystemMessage(area, null, 0, 0,
                        null, appSources != null), question), toolset.definitions(), 1);
                openRef = ChatTools.ref(openPage);
                if (ModelBudget.fit(page.text(), 0, room) >= total) {
                    // Die offene Seite geht nur mit, wenn sie vorher eingetragen ist (ADR 0033 Punkt 8); scheitert
                    // der Eintrag, meldet ihn die Oberfläche, und die Frage geht ohne die Seite hinaus.
                    try {
                        releasePageOrThrow(spaceKey, openPage);
                        shown = total;
                        open = new ChatKnowledge.Excerpt(page.title(), openPage.sourceId(), page.location(),
                                page.text(), openPage.pageId());
                        openReference = new ChatKnowledge.Excerpt(page.title(), openPage.sourceId(),
                                page.location(), "");
                        cite(open, openPage);
                    } catch (RuntimeException failed) {
                        ChatTools.diagnosis.accept("Offene Seite: Freigabe gescheitert: "
                                + failed.getClass().getSimpleName());
                        openRef = null;
                        total = 0;
                    }
                } else {
                    // Nur der Bezug: kein Text, also auch keine Freigabe; die liest das Werkzeug beim Lesen ein.
                    open = new ChatKnowledge.Excerpt(page.title(), openPage.sourceId(), page.location(), "");
                }
            }
        }
        if (cancelRequested) {
            finish(() -> listener.cancelled(""));
            return;
        }
        synchronized (cited) {
            sourcesAnnounced = true;
        }
        reportSources();
        String system = withWebSearchRules(withSearchHits(toolSystem(open, shown, total, openRef)));
        fullSystem = system;
        lighterSystem = openReference == null ? null
                : withWebSearchRules(withSearchHits(toolSystem(openReference, 0, total, openRef)));
        List<AiChat.Message> messages = conversation(system, question);
        round(messages, 0);
    }

    /** Die Systemnachricht des Wegs mit Werkzeugen, mit der offenen Seite {@code open} (Volltext oder Bezug). */
    private String toolSystem(ChatKnowledge.Excerpt open, int shown, int total, String openRef) {
        return searchAgent
                ? ChatKnowledge.agentSystemMessage(area, scope != null, appSources != null,
                        !toolset.definitions().isEmpty(), open, shown, total, openRef, subAgents())
                : ChatKnowledge.toolSystemMessage(area, open, shown, total, openRef, appSources != null,
                        webSearch != null, subAgents());
    }

    /** Hängt die Trefferliste der Suche an, so viele Treffer, wie neben Verlauf und Frage in die Anfrage passen. */
    private String withSearchHits(String system) {
        if (searchHits == null) {
            return system;
        }
        int room = ChatRoom.left(budget(), gauge, conversation(withWebSearchRules(system), question),
                toolset.definitions(), 1);
        String block = searchHits.format(room);
        return block == null ? system : system + block;
    }

    /**
     * Eine Anfrage; Werkzeugaufrufe führen zur nächsten Runde, alles andere beendet den Turn. Die Werkzeuge gehen in
     * jeder Runde mit, ohne feste Rundengrenze: Das Modell sucht, bis es fertig ist; anhalten kann der Benutzer mit
     * Abbrechen (Angelo 26.11.2026). Früher ging nach 8 Runden eine letzte Anfrage still ohne Werkzeuge hinaus, und das
     * Modell schrieb seinen nächsten Aufruf dann als Text in die Antwort.
     * <p>
     * Schreibt das Modell einen Aufruf trotzdem als Text statt im Feld {@code tool_calls} ({@link TextToolCalls}),
     * führt der Turn ihn als Aufruf aus; kündigt es einen Aufruf nur an, erinnert er es einmal an die
     * Werkzeugschnittstelle. Solcher Text erscheint nie in der Blase: Bis klar ist, dass er keiner ist, hält die Runde
     * ihn zurück, und was schon zu sehen war, nimmt {@link Listener#replaced} wieder heraus.
     */
    private void round(List<AiChat.Message> messages, int round) {
        if (cancelRequested) {
            String partial;
            synchronized (received) {
                partial = received.toString();
            }
            finish(() -> listener.cancelled(partial));
            return;
        }
        List<AiChat.Tool> offered = toolset.definitions();
        // Vorab prüfen (truncatesSilently): Ollama kürzt eine Anfrage über num_ctx still, statt sie abzuweisen; das
        // Modell sähe dann nur einen Teil (etwa eine halbe Typenliste), ohne dass es jemand merkt. Übersteigt die
        // Anfrage nach der Schätzung die Kontextlänge (num_ctx, ohne Antwortreserve: Ollama kürzt nur die Anfrage),
        // darum wie nach einer Ablehnung Älteres als Verweis auslagern, oder mit der nötigen Kontextlänge enden.
        ModelBudget limits = truncatesSilently && !serviceRejects ? budget() : null;
        if (limits != null) {
            long tokens = gauge.tokens(messages, offered);
            if (tokens > limits.contextTokens()) {
                needed = Math.max(needed, tokens);
                TOOL_LOG.log(System.Logger.Level.INFO, "Anfrage größer als die Kontextlänge: ca. " + tokens
                        + " Tokens, Kontextlänge " + limits.contextTokens());
                List<AiChat.Message> lighter = lighter(messages, offered, limits.contextTokens());
                if (lighter == null) {
                    String message = ContextOverflow.failure(needed, limits, offloaded);
                    finish(() -> listener.failed(message));
                    return;
                }
                round(lighter, round);
                return;
            }
        }
        int roundStart;
        synchronized (received) {
            roundStart = received.length();
        }
        // Noch nicht gezeigter Text dieser Runde und ob die Runde schon in die Blase schreibt; beides unter received.
        StringBuilder held = new StringBuilder();
        boolean[] flowing = {false};
        task = port.stream(new AiChat.Request(messages, model, effort, offered), guarded(new AiChat.Listener() {
            @Override
            public void delta(String text) {
                String release = null;
                synchronized (received) {
                    received.append(text);
                    if (flowing[0]) {
                        release = text;
                    } else {
                        held.append(text);
                        if (held.length() > TextToolCalls.ANNOUNCE_MAX_CHARS
                                && !TextToolCalls.suspicious(held.toString(), offered)) {
                            flowing[0] = true;
                            release = held.toString();
                            held.setLength(0);
                        }
                    }
                }
                if (release != null) {
                    String shown = release;
                    onUi(() -> listener.delta(shown));
                }
            }

            @Override
            public void measured(int promptTokens) {
                gauge.measured(messages, offered, promptTokens);
            }

            @Override
            public void completed(String text) {
                // Kam diese Runde ohne Deltas (nur Abschlusstext), gehört der Text noch an die Antwort, auch wenn
                // frühere Runden schon Text gestreamt haben (Codex-Befund zu #1003).
                String roundText;
                boolean shownBefore;
                synchronized (received) {
                    if (received.length() == roundStart && text != null && !text.isEmpty()) {
                        received.append(text);
                        held.append(text);
                    }
                    roundText = received.substring(roundStart);
                    shownBefore = flowing[0];
                }
                List<AiChat.ToolCall> textCalls = TextToolCalls.parse(roundText, offered);
                if (!textCalls.isEmpty() || TextToolCalls.announces(roundText)) {
                    retract(roundStart, held, shownBefore);
                    ChatTools.diagnosis.accept("Chat: Werkzeugaufruf als Antworttext statt tool_calls (Runde "
                            + (round + 1) + ", " + (textCalls.isEmpty() ? "nur angekündigt" : textCalls.stream()
                            .map(AiChat.ToolCall::name).collect(java.util.stream.Collectors.joining(", "))) + ")");
                    if (!textCalls.isEmpty()) {
                        startTools(messages, "", textCalls, round);
                        return;
                    }
                    if (!channelReminded) {
                        channelReminded = true;
                        List<AiChat.Message> next = new ArrayList<>(messages);
                        next.add(AiChat.Message.user(TOOL_CHANNEL_REMINDER));
                        spawn("chat-turn-round", () -> round(next, round + 1));
                        return;
                    }
                    finish(() -> listener.failed(TOOL_TEXT_FAILED));
                    return;
                }
                // Will das Modell antworten, solange die Werkzeuge der Perspektive noch offene Arbeit melden (etwa
                // ungelesene Beispiele einer BetaView-Erkundung), geht der Hinweis zurück, statt zu antworten. Erneut nur,
                // wenn sich der Stand seither geändert hat; ohne Fortschritt bleibt es bei der Antwort.
                ChatToolset perspective = custom;
                String open = perspective == null ? "" : perspective.unfinished().strip();
                if (!open.isEmpty() && !open.equals(unfinishedReminded)) {
                    unfinishedReminded = open;
                    retract(roundStart, held, shownBefore);
                    ChatTools.diagnosis.accept("Chat: Antwort vor Ende der offenen Werkzeugarbeit (Runde " + (round + 1)
                            + ")");
                    List<AiChat.Message> next = new ArrayList<>(messages);
                    next.add(AiChat.Message.assistant(roundText));
                    next.add(AiChat.Message.user(open));
                    spawn("chat-turn-round", () -> round(next, round + 1));
                    return;
                }
                // Angelo 27.11.2026: Behauptet das Modell eine Änderung am Dokument, ohne ein Schreibwerkzeug
                // aufgerufen zu haben, ist nichts geschehen; einmal je Turn daran erinnern, statt die Behauptung zu zeigen.
                var tools = writing;
                if (tools != null && !writingReminded && tools.claimsWithoutWriting(roundText)) {
                    writingReminded = true;
                    retract(roundStart, held, shownBefore);
                    ChatTools.diagnosis.accept("Chat: Änderung behauptet ohne Schreibwerkzeug (Runde " + (round + 1)
                            + ")");
                    // Die zurückgezogene Antwort geht mit: Der Hinweis spricht von ihr („in diesem Zug“). Ohne sie sah
                    // das Modell zwei Benutzernachrichten hintereinander und suchte im Verlauf nach der Änderung, die
                    // es ausführen sollte (Angelo 03.12.2026, Denkschleife bei „Denken: hoch“).
                    List<AiChat.Message> next = new ArrayList<>(messages);
                    next.add(AiChat.Message.assistant(roundText));
                    next.add(AiChat.Message.user(WRITING_REMINDER));
                    spawn("chat-turn-round", () -> round(next, round + 1));
                    return;
                }
                // Angelo 04.12.2026: Ein Mermaid- oder draw.io-Diagramm der Antwort, das sich nicht zeichnen lässt, geht
                // einmal je Turn mit dem Grund an das Modell zurück, damit es das Diagramm berichtigt, statt eine
                // Blase mit Fehler zu zeigen. Gelingt es auch dann nicht, zeigt die Blase den Grund und den Quelltext.
                if (!diagramReminded) {
                    List<com.aresstack.spaceharvester.app.ui.markdown.DiagramSources.Problem> broken =
                            com.aresstack.spaceharvester.app.ui.markdown.DiagramSources.problems(roundText);
                    if (!broken.isEmpty()) {
                        diagramReminded = true;
                        retract(roundStart, held, shownBefore);
                        ChatTools.diagnosis.accept("Chat: Diagramm nicht darstellbar (Runde " + (round + 1) + "): "
                                + broken.stream().map(problem -> problem.kind() + " " + problem.reason())
                                .collect(java.util.stream.Collectors.joining("; ")));
                        List<AiChat.Message> next = new ArrayList<>(messages);
                        next.add(AiChat.Message.assistant(roundText));
                        next.add(AiChat.Message.user(diagramReminder(broken)));
                        spawn("chat-turn-round", () -> round(next, round + 1));
                        return;
                    }
                }
                String unshown;
                String full;
                synchronized (received) {
                    unshown = held.toString();
                    held.setLength(0);
                    flowing[0] = true;
                    full = received.toString();
                }
                if (!unshown.isEmpty()) {
                    onUi(() -> listener.delta(unshown));
                }
                // Schaubilder der Werkzeuge stehen unter der Antwort; sie gingen nie durch das Chat-Modell. Zuletzt der
                // Hinweis, falls Älteres wegen der Kontextlänge nur als Verweis mitging.
                String below = drainAppendix() + writingFooter(full) + overflowNotice();
                if (!below.isEmpty()) {
                    onUi(() -> listener.delta(below));
                }
                String answered = full + below;
                if (answered.isBlank()) {
                    // Ohne jeden Text endete die Antwort früher als leere Blase (Angelo 30.11.2026: nie stumm enden).
                    ChatTools.diagnosis.accept("Chat: leere Antwort des Modells (Runde " + (round + 1) + ")");
                    finish(() -> listener.failed(EMPTY_ANSWER));
                    return;
                }
                finish(() -> listener.completed(answered));
            }

            @Override
            public void toolCalls(String text, List<AiChat.ToolCall> calls) {
                // Vorspann vor echten Aufrufen („We will call the search.“) bleibt aus der Blase, sonst erscheint
                // zurückgehaltener Text wie bisher.
                String unshown;
                synchronized (received) {
                    unshown = held.toString();
                    held.setLength(0);
                    if (!flowing[0] && TextToolCalls.announces(unshown)) {
                        received.setLength(roundStart);
                        unshown = "";
                    }
                    flowing[0] = true;
                }
                if (!unshown.isEmpty()) {
                    String shown = unshown;
                    onUi(() -> listener.delta(shown));
                }
                startTools(messages, unshown.isEmpty() ? "" : text, calls, round);
            }

            @Override
            public void failed(AiChatException error) {
                boolean nothingYet;
                boolean roundEmpty;
                synchronized (received) {
                    nothingYet = received.length() == 0;
                    // Auch Leerzeichen oder Zeilenumbrüche allein sind keine Antwort (Codex #1949).
                    roundEmpty = received.substring(roundStart).isBlank();
                }
                if (error.kind() == AiChatException.Kind.EMPTY && roundEmpty) {
                    emptyAnswer(round, error);
                }
                if (contextExceeded(error)) {
                    // Zu lang ist zu lang – mit Werkzeugen hat das nichts zu tun; das Modell nicht als werkzeuglos merken.
                    // Nie deshalb abbrechen (Angelo 03.12.2026): Älteres geht nur noch als Verweis mit, solange es
                    // etwas auszulagern gibt; erst danach endet der Turn mit der nötigen Kontextlänge.
                    List<AiChat.Message> lighter = afterRejection(messages, offered, error);
                    if (lighter != null) {
                        synchronized (received) {
                            received.setLength(roundStart);
                            held.setLength(0);
                        }
                        spawn("chat-turn-round", () -> round(lighter, round));
                        return;
                    }
                    String message = tooLong(error);
                    finish(() -> listener.failed(message));
                    return;
                }
                if (custom != null && round == 0 && nothingYet
                        && error.kind() == AiChatException.Kind.INVALID_REQUEST) {
                    finish(() -> listener.failed(NO_TOOLS + "\nTechnische Ursache: " + describe(error)));
                    return;
                }
                if (round == 0 && nothingYet && error.kind() == AiChatException.Kind.INVALID_REQUEST) {
                    // Der Dienst lehnt Werkzeuge ab: für dieses Modell merken und still auf die Suche zurückfallen.
                    WITHOUT_TOOLS.add(model);
                    toolsRejected = error;
                    if (webSearch != null) {
                        // Ohne Werkzeuge keine Websuche: nie still ohne sie antworten (Angelo 27.11.2026).
                        finish(() -> listener.failed(NO_WEB_TOOLS + "\nTechnische Ursache: " + describe(error)));
                        return;
                    }
                    runWithSearch();
                    return;
                }
                // Zurückgehaltener Text, der kein Werkzeugaufruf ist, bleibt über dem Fehler stehen (Strom bricht ab).
                String unshown;
                synchronized (received) {
                    unshown = held.toString();
                    held.setLength(0);
                }
                if (!unshown.isBlank() && !TextToolCalls.suspicious(unshown, offered)) {
                    onUi(() -> listener.delta(unshown));
                }
                String message = describe(error);
                finish(() -> listener.failed(message));
            }

            @Override
            public void reasoning(String text) {
                onUi(() -> listener.reasoning(text));
            }

            @Override
            public void loading() {
                onUi(listener::loading);
            }

            @Override
            public void retrying(AiChat.Retry retry) {
                String note = retryNote(retry);
                onUi(() -> listener.retrying(note));
            }

            @Override
            public void restarted() {
                // Der neue Versuch beginnt die Runde von vorn: ihr bisheriger Text fällt weg, frühere Runden bleiben.
                boolean shown;
                synchronized (received) {
                    shown = flowing[0];
                    flowing[0] = false;
                }
                retract(roundStart, held, shown);
            }

            @Override
            public void cancelled() {
                String partial;
                synchronized (received) {
                    // Zurückgehaltener Text, der ein Werkzeugaufruf sein könnte, bleibt auch beim Abbruch draußen.
                    if (!flowing[0] && TextToolCalls.suspicious(held.toString(), offered)) {
                        received.setLength(roundStart);
                    }
                    partial = received.toString();
                }
                finish(() -> listener.cancelled(partial));
            }
        }));
        if (cancelRequested) {
            task.cancel();
        }
    }

    /**
     * Eine Runde endete ohne Antworttext und ohne {@code tool_calls}, nur mit Gedanken. Bei gpt-oss-120b über vLLM ist
     * belegt (Angelo 03.12.2026, Meldung mit Tokenzahlen): Der Dienst meldete 94 erzeugte Token, angekommen waren 134
     * Zeichen Gedanken (rund 30 Token), die mit „Let's open the file.“ endeten. Den Rest hat der Dienst erzeugt, aber
     * nicht ausgeliefert. Im vLLM-Quelltext vor 0.15 verwirft der Stream für gpt-oss (Harmony) etwa einen Aufruf, dessen
     * Token samt {@code <|call|>} in einem Stück kommen. Eine Erinnerungsrunde (#1949) half dagegen nicht, sie
     * wiederholte nur dieselben Gedanken in der Blase; der Turn endet deshalb gleich mit der Meldung des Dienstes.
     * Aufrufe aus den Gedanken führt er nie aus (Codex #1949).
     */
    private void emptyAnswer(int round, AiChatException error) {
        ChatTools.diagnosis.accept("Chat: Antwort ohne Text und ohne Werkzeugaufruf (Runde " + (round + 1) + "): "
                + error.getMessage());
    }

    /** Ob der Turn das Modell schon einmal an die Werkzeugschnittstelle erinnert hat. */
    private volatile boolean channelReminded;
    /** Ob der Turn das Modell schon einmal daran erinnert hat, dass ohne Schreibwerkzeug nichts geändert ist. */
    private volatile boolean writingReminded;
    /** Der zuletzt zurückgegebene Hinweis auf offene Werkzeugarbeit ({@link ChatToolset#unfinished()}). */
    private volatile String unfinishedReminded = "";

    /** Ob der Turn das Modell schon einmal auf ein nicht darstellbares Diagramm hingewiesen hat. */
    private volatile boolean diagramReminded;

    /**
     * Der Hinweis an das Modell, wenn Diagramme seiner Antwort sich nicht zeichnen lassen: je Diagramm Art, erste Zeile
     * und der Grund der Bibliothek (etwa die Meldung des Mermaid-Parsers).
     */
    static String diagramReminder(List<com.aresstack.spaceharvester.app.ui.markdown.DiagramSources.Problem> broken) {
        StringBuilder b = new StringBuilder("[Hinweis des Clients] ")
                .append(broken.size() == 1 ? "Ein Diagramm deiner letzten Antwort lässt sich" : "Diagramme deiner "
                        + "letzten Antwort lassen sich")
                .append(" nicht zeichnen:");
        for (var problem : broken) {
            b.append("\n- ").append(switch (problem.kind()) {
                case MERMAID -> "Mermaid";
                case DRAWIO -> "draw.io";
                case SVG -> "SVG";
            }).append(" (beginnt mit „").append(problem.start()).append("“): ").append(problem.reason());
        }
        if (broken.stream().anyMatch(problem -> problem.kind()
                == com.aresstack.spaceharvester.app.ui.markdown.MermaidDiagramPanel.Kind.DRAWIO)) {
            b.append("\n").append(com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.DRAWIO_FORM);
        }
        return b.append("\nSchreibe die Antwort noch einmal vollständig, mit berichtigtem Diagramm im selben Format. ")
                .append("Erwähne diesen Hinweis nicht.").toString();
    }

    /** Erinnerung, wenn das Modell eine Änderung am Dokument nur behauptet (ohne Aufruf eines Schreibwerkzeugs). */
    static final String WRITING_REMINDER = "[Hinweis des Clients] Du hast in diesem Zug kein Schreibwerkzeug "
            + "aufgerufen; am Dokument oder an der Grafik hat sich nichts geändert. Führe die gewünschte Änderung jetzt "
            + "mit den Werkzeugen aus (etwa dokument_gliederung, abschnitt_lesen, abschnitt_ersetzen, text_ersetzen, "
            + "grafik_elemente, grafik_element_ersetzen) und antworte erst danach kurz. Hat der Benutzer keine Änderung "
            + "verlangt, beantworte seine letzte Frage noch einmal vollständig, ohne eine Änderung zu melden.";

    /**
     * Erinnerung, wenn das Modell einen Aufruf nur ankündigt („We will perform a silent tool call.“): Als Text wird
     * nichts ausgeführt. Geht einmal je Turn als Hinweis des Clients an das Modell, nie in die Blase oder den Verlauf.
     */
    static final String TOOL_CHANNEL_REMINDER = "[Hinweis des Clients] Deine letzte Nachricht hat einen "
            + "Werkzeugaufruf nur als Text angekündigt; als Text wird nichts ausgeführt. Rufe Werkzeuge ausschließlich "
            + "über die Werkzeugschnittstelle auf und schreibe nichts über Werkzeuge in die Antwort, oder antworte "
            + "direkt auf Deutsch.";

    /** Meldung, wenn das Modell auch nach der Erinnerung nur Werkzeugaufrufe ankündigt. */
    static final String TOOL_TEXT_FAILED = "Die KI hat einen Werkzeugaufruf nur angekündigt, statt ihn auszuführen. "
            + "Bitte die Frage noch einmal stellen.";

    /** Nimmt den Text der Runde ab {@code roundStart} heraus; war schon etwas zu sehen, erfährt es die Oberfläche. */
    private void retract(int roundStart, StringBuilder held, boolean shown) {
        String now;
        synchronized (received) {
            received.setLength(roundStart);
            held.setLength(0);
            now = received.toString();
        }
        if (shown) {
            onUi(() -> listener.replaced(now));
        }
    }

    /** Führt die Aufrufe auf eigenem Thread aus: nie auf dem Strom-Thread des Adapters und nie auf dem EDT. */
    private void startTools(List<AiChat.Message> messages, String text, List<AiChat.ToolCall> calls, int round) {
        calls.forEach(call -> callOrder.add(call.id()));
        spawn("chat-turn-tools", () -> runTools(messages, text, calls, round));
    }

    /**
     * Startet einen Arbeitsschritt des Turns auf eigenem Thread. Scheitert er unerwartet, endet der Turn sichtbar mit
     * der Ursache (Angelo 30.11.2026: der Chat endet nie stumm); früher starb der Thread, und die Blase blieb leer.
     */
    private void spawn(String name, Runnable step) {
        Thread thread = new Thread(() -> {
            try {
                step.run();
            } catch (RuntimeException | Error e) {
                failUnexpectedly(e);
                if (e instanceof Error error) {
                    throw error;
                }
            }
        }, name);
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Der Hörer einer Modellanfrage, abgesichert: Wirft ein Schritt darin (er läuft auf dem Strom-Thread des Adapters,
     * der die Ausnahme verschluckt), endet der Turn sichtbar mit der Ursache, statt ohne Endzustand zu bleiben (Angelo
     * 30.11.2026: der Chat endet nie stumm).
     */
    private AiChat.Listener guarded(AiChat.Listener inner) {
        return new AiChat.Listener() {
            @Override
            public void delta(String text) {
                safely(() -> inner.delta(text));
            }

            @Override
            public void completed(String text) {
                safely(() -> inner.completed(text));
            }

            @Override
            public void failed(AiChatException error) {
                safely(() -> inner.failed(error));
            }

            @Override
            public void cancelled() {
                safely(inner::cancelled);
            }

            @Override
            public void toolCalls(String text, List<AiChat.ToolCall> calls) {
                safely(() -> inner.toolCalls(text, calls));
            }

            @Override
            public void loading() {
                safely(inner::loading);
            }

            @Override
            public void reasoning(String text) {
                safely(() -> inner.reasoning(text));
            }

            @Override
            public void retrying(AiChat.Retry retry) {
                safely(() -> inner.retrying(retry));
            }

            @Override
            public void restarted() {
                safely(inner::restarted);
            }

            @Override
            public void measured(int promptTokens) {
                safely(() -> inner.measured(promptTokens));
            }

            private void safely(Runnable step) {
                try {
                    step.run();
                } catch (RuntimeException | Error e) {
                    failUnexpectedly(e);
                    if (e instanceof Error error) {
                        throw error;
                    }
                }
            }
        };
    }

    /** Beendet den Turn sichtbar als gescheitert, mit der technischen Ursache. */
    private void failUnexpectedly(Throwable e) {
        TOOL_LOG.log(System.Logger.Level.WARNING, "Chat-Zug unerwartet gescheitert", e);
        String message = UNEXPECTED + "\nTechnische Ursache: " + cause(e);
        finish(() -> listener.failed(message));
    }

    /** Klasse und Meldung eines Fehlers, ohne Stapel. */
    static String cause(Throwable e) {
        String detail = e.getMessage();
        return e.getClass().getSimpleName() + (detail == null || detail.isBlank() ? "" : ": " + detail.strip());
    }

    /** Meldung, wenn ein Schritt des Turns unerwartet scheitert. */
    static final String UNEXPECTED = "Die Antwort ist an einem unerwarteten Fehler gescheitert.";

    /** Meldung, wenn die KI ohne jeden Antworttext endet. */
    static final String EMPTY_ANSWER = "Die KI hat keine Antwort geschrieben.";

    /** Text für das Modell, wenn ein Werkzeug mit einem Fehler abbricht; das Modell kann damit weiterarbeiten. */
    static final String TOOL_FAILED = "Das Werkzeug ist gescheitert";

    /** Führt die Aufrufe einer Runde aus (auf eigenem Thread) und stellt die nächste Anfrage. */
    private void runTools(List<AiChat.Message> messages, String text, List<AiChat.ToolCall> calls, int round) {
        List<AiChat.Message> next = new ArrayList<>(messages);
        next.add(AiChat.Message.assistant(text == null ? "" : text, calls));
        // Die Aufrufe dieser Runde teilen sich, was in der Anfrage noch Platz hat (ChatRoom).
        int room = ChatRoom.left(budget(), gauge, next, toolset.definitions(), calls.size());
        // Mehrere Aufrufe einer Runde laufen gleichzeitig (höchstens „Parallele Agenten“); Browser-Aufrufe bleiben
        // nacheinander, der Browser eines Chats bedient eine Aktion nach der anderen. Die Antworten bleiben in der
        // Reihenfolge der Aufrufe.
        String[] results = new String[calls.size()];
        List<java.util.concurrent.Future<?>> running = new ArrayList<>();
        java.util.concurrent.ExecutorService pool = agents > 1 && calls.size() > 1
                ? java.util.concurrent.Executors.newFixedThreadPool(Math.min(agents, calls.size()),
                daemon("chat-werkzeug")) : null;
        try {
            for (int i = 0; i < calls.size(); i++) {
                if (cancelRequested) {
                    break;
                }
                AiChat.ToolCall call = calls.get(i);
                int index = i;
                Runnable work = () -> {
                    if (cancelRequested) {
                        return;
                    }
                    String what = toolset.describe(call);
                    String key = round + ":" + index + ":" + call.id();
                    // Browser-Schritte zeigt die Karte „Browserrecherche“, nicht die Karte des Wissens.
                    boolean browser = browserCall(call);
                    onUi(() -> {
                        if (!browser) {
                            listener.using(what);
                        }
                        listener.toolStarted(key, call.name(), what);
                    });
                    long started = System.nanoTime();
                    String kind = browser ? "Browser-Werkzeug " : "Werkzeug ";
                    TOOL_LOG.log(System.Logger.Level.INFO, kind + call.name() + " beginnt");
                    try {
                        // Zwischenstände (etwa Fundzahl einer NDV-Suche) laufen in die Statuszeile der Blase.
                        results[index] = ToolProgress.within(
                                now -> onUi(() -> {
                                    if (!browser) {
                                        listener.using(now);
                                    }
                                }),
                                () -> ChatRoom.within(room, () -> toolset.run(call)));
                    } catch (RuntimeException failed) {
                        // Ein Werkzeug, das wirft (etwa ein geschlossener Browser), beendet nicht den Turn: das Modell
                        // erfährt die Ursache und antwortet damit (Angelo 30.11.2026).
                        TOOL_LOG.log(System.Logger.Level.WARNING, kind + call.name() + " gescheitert", failed);
                        results[index] = TOOL_FAILED + ": " + cause(failed);
                    } finally {
                        TOOL_LOG.log(System.Logger.Level.INFO, kind + call.name()
                                + " fertig nach " + (System.nanoTime() - started) / 1_000_000L + " ms");
                        onUi(() -> listener.toolFinished(key));
                    }
                };
                if (pool == null || browserCall(call)) {
                    work.run();
                } else {
                    running.add(pool.submit(work));
                }
            }
            for (java.util.concurrent.Future<?> future : running) {
                try {
                    future.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (ExecutionException e) {
                    // Ein Werkzeug liefert sonst immer Text; ohne Antwort zählt der Aufruf unten als gescheitert.
                }
            }
        } finally {
            if (pool != null) {
                pool.shutdownNow();
            }
        }
        boolean anythingNew = false;
        for (int i = 0; i < calls.size(); i++) {
            String result = results[i] != null ? results[i]
                    : cancelRequested ? "Abgebrochen." : TOOL_FAILED + ".";
            next.add(AiChat.Message.tool(calls.get(i).id(), result));
            anythingNew |= seenResults.add(result);
        }
        quiet = anythingNew ? 0 : quiet + 1;
        if (quiet > 0 && quiet % quietRounds == 0) {
            // Stillstand wie in askai (ResearchLead.endRule): offen sagen, nie still Werkzeuge entziehen.
            next.add(AiChat.Message.user(String.format(STANDSTILL_INSTRUCTION, quiet)));
        }
        round(next, round + 1);
    }

    /**
     * Stillstand (Angelo 26.11.2026, Verfahren aus askai {@code ResearchLead.endRule}): Nach {@code rounds}
     * Werkzeugrunden, deren Ergebnisse in dieser Frage alle schon da waren, bittet der Turn das Modell offen, mit dem
     * Gefundenen zu antworten. Eine feste Rundengrenze gibt es nicht; die Werkzeuge bleiben angeboten.
     */
    public ChatTurn quietRounds(int rounds) {
        this.quietRounds = Math.max(1, rounds);
        return this;
    }

    /** Runden ohne Neues bis zum Hinweis; im Menü am Dreieck des Chats einstellbar. */
    private int quietRounds = 3;
    /** Runden ohne neues Ergebnis in Folge; nur auf dem Werkzeug-Thread des Turns. */
    private int quiet;
    /** Alle Werkzeugergebnisse dieses Turns: Ein Ergebnis, das schon da war, ist nichts Neues. */
    private final Set<String> seenResults = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Hinweis bei Stillstand, nach {@code FINAL_ROUND_INSTRUCTION} des EAC ({@code ChatCompletionsToolLoop}), aber ohne
     * die Werkzeuge zu entziehen; {@code %d} ist die Zahl der Runden ohne Neues.
     */
    static final String STANDSTILL_INSTRUCTION = "[Hinweis des Clients] Die letzten %d Werkzeugrunden brachten kein "
            + "neues Ergebnis. Verwende die bereits vorliegenden Werkzeugergebnisse und gib jetzt die bestmögliche "
            + "abschließende Antwort auf die ursprüngliche Benutzerfrage. Weise auf fehlende Informationen hin; suche "
            + "nur weiter, wenn ein ganz anderer Weg Neues verspricht.";

    /**
     * Trägt eine Seite ein, bevor ihr Inhalt an das Modell geht, je Turn einmal. Scheitert der Eintrag, wirft es nach
     * der Meldung an die Oberfläche, und die Seite geht nicht an das Modell (ADR 0033 Punkt 8, alle Werkzeuge).
     */
    private void releasePageOrThrow(String spaceKey, PageKey key) {
        if (!releasedHere.add(key)) {
            return;
        }
        try {
            int added = releases.page(spaceKey, key);
            if (added > 0) {
                onUi(() -> listener.released(added));
            }
            reportProgress();
        } catch (RuntimeException e) {
            releasedHere.remove(key);
            onUi(() -> listener.releaseFailed(e));
            throw e;
        }
    }

    /**
     * Ohne Werkzeuge: Jede Seite, deren Text im Kontextblock an das Modell geht, kommt vorher auf die Liste
     * freigegebener Seiten, genau wie bei den Werkzeugen (ADR 0033 Punkt 8). Die übrige Auswahl bleibt draußen: Früher
     * trug das Senden die ganze links gewählte Auswahl ein, und die KI-Anreicherung bettete danach alle ihre Seiten ein
     * (Angelo 22.11.2026). Lässt sich eine Seite nicht eintragen (ohne Space, nicht lokal, Fehler der Ablage), geht ihr
     * Text nicht hinaus; Auszüge ohne Seite (etwa die Titelliste des Überblicks) bleiben, wie sie sind.
     */
    private ChatKnowledge.Context releaseDelivered(ChatKnowledge.Context context) {
        if (context.isEmpty()) {
            return context;
        }
        List<ChatKnowledge.Excerpt> kept = new ArrayList<>();
        for (ChatKnowledge.Excerpt excerpt : context.accepted()) {
            if (excerpt.pageId() == null || excerpt.pageId().isBlank()) {
                kept.add(excerpt);
                continue;
            }
            PageKey key = new PageKey(excerpt.sourceId(), excerpt.pageId());
            String spaceKey = spaceOf(key);
            if (spaceKey == null) {
                RuntimeException missing = new IllegalStateException("Seite ohne Space im gewählten Bereich");
                onUi(() -> listener.releaseFailed(missing));
                continue;
            }
            try {
                releasePageOrThrow(spaceKey, key);
                kept.add(excerpt);
            } catch (RuntimeException e) {
                // Gemeldet hat releasePageOrThrow; der Text der Seite geht nicht an das Modell.
            }
        }
        return kept.size() == context.accepted().size() ? context : ChatKnowledge.assemble(kept, knowledgeRoom());
    }

    /** Der Space der Seite im gewählten Bereich, je Turn einmal je Space gelesen; {@code null}, wenn keiner sie hat. */
    private String spaceOf(PageKey key) {
        if (scope == null) {
            return null;
        }
        for (var space : scope.spaces()) {
            if (!space.sourceId().equals(key.sourceId())) {
                continue;
            }
            Map<String, PageHolding> pages = spacePages.computeIfAbsent(space.sourceId() + "\u0000" + space.spaceKey(),
                    ignored -> {
                        try {
                            return workspace.holdings(space.sourceId(), space.spaceKey()).pages();
                        } catch (RuntimeException gone) {
                            return Map.of();
                        }
                    });
            if (pages.containsKey(key.pageId())) {
                return space.spaceKey();
            }
        }
        return null;
    }

    /** Nimmt eine gelesene Seite als Quelle auf (oder findet sie wieder) und meldet die Liste; gibt ihre Nummer. */
    private int cite(ChatKnowledge.Excerpt excerpt, PageKey key) {
        synchronized (cited) {
            Integer known = numbers.get(key);
            if (known != null) {
                return known;
            }
            cited.add(excerpt);
            numbers.put(key, cited.size());
            if (sourcesAnnounced) {
                reportSources();
            }
            return cited.size();
        }
    }

    /** Meldet die bisher nummerierten Quellen als Kontext (die Reihenfolge ist die Nummer). */
    private void reportSources() {
        ChatKnowledge.Context context;
        synchronized (cited) {
            context = cited.isEmpty() ? ChatKnowledge.Context.EMPTY
                    : new ChatKnowledge.Context("", List.copyOf(cited));
        }
        onUi(() -> listener.context(context));
    }

    // ------------------------------------------------------------------ Was ist neu?

    /**
     * Das Ergebnis der Suche nach Änderungen: ein fester Satz statt einer Modellantwort, oder die geänderten Seiten
     * der Auswahl als Auszüge (die jüngsten zuerst), ihre Gesamtzahl und die älteste Marke, seit der gezählt wurde.
     */
    record Changes(String fixed, List<ChatKnowledge.Excerpt> excerpts, int total, Instant since) {
    }

    /**
     * Die geänderten Seiten der Auswahl seit der vorigen Update-Marke jeder Quelle (ADR 0030): „seit“ ist je Quelle
     * der Anfang des jüngsten abgeschlossenen Updates (bei der Erstbefüllung seine Marke), also alles, was der letzte
     * Abgleich brachte und was seither im Hintergrund dazukam. Der Core liefert je Quelle und Space die Seiten mit
     * ihrer jüngsten Inhaltsänderung; hier bleibt nur die Schnittmenge mit den Seiten der Auswahl.
     */
    private Changes changes() {
        if (scope == null) {
            return new Changes(NO_AREA, List.of(), 0, null);
        }
        Set<String> sourceIds = new LinkedHashSet<>(scope.pages().sourceIds());
        scope.spaces().forEach(space -> sourceIds.add(space.sourceId()));
        Map<String, Instant> since = new HashMap<>();
        boolean anyMark = false;
        for (String sourceId : sourceIds) {
            List<ChangeUpdate> updates;
            try {
                updates = changeLog.updates(sourceId);
            } catch (UnknownSourceException | AccessDeniedException gone) {
                // Quelle entfernt oder nicht lesbar: sie zählt nicht; jeder andere Fehler bricht den Turn ab.
                continue;
            }
            // Grundlage ist die vorige Marke: das jüngste abgeschlossene Update, gleich wie viele Seiten es hat; bei
            // der Erstbefüllung (oder ohne Anfang) seine eigene Marke. Weiter zurück nie.
            ChangeUpdate latest = updates.stream().filter(update -> !update.open()).findFirst().orElse(null);
            if (latest == null) {
                continue;
            }
            anyMark = true;
            Instant from = latest.initial() || latest.from() == null ? latest.to() : latest.from();
            if (from != null) {
                since.put(sourceId, from);
            }
        }
        if (!anyMark) {
            return new Changes(NO_MARK, List.of(), 0, null);
        }
        Map<PageKey, Instant> changed = new HashMap<>();
        for (var space : scope.spaces()) {
            Instant from = since.get(space.sourceId());
            if (from == null) {
                continue;
            }
            Map<PageKey, Instant> latest;
            try {
                latest = changeLog.latestContentChanges(space.sourceId(), space.spaceKey(), from);
            } catch (UnknownSourceException | AccessDeniedException gone) {
                continue;
            }
            for (Map.Entry<PageKey, Instant> entry : latest.entrySet()) {
                if (scope.contains(entry.getKey())) {
                    changed.merge(entry.getKey(), entry.getValue(), (a, b) -> a.isAfter(b) ? a : b);
                }
            }
        }
        if (changed.isEmpty()) {
            return new Changes(NOTHING_NEW, List.of(), 0, null);
        }
        List<Map.Entry<PageKey, Instant>> ordered = new ArrayList<>(changed.entrySet());
        ordered.sort((a, b) -> b.getValue().compareTo(a.getValue()));
        List<ChatKnowledge.Excerpt> excerpts = new ArrayList<>();
        for (Map.Entry<PageKey, Instant> entry : ordered) {
            if (excerpts.size() >= sources) {
                break;
            }
            ChatKnowledge.Excerpt excerpt = page(entry.getKey().sourceId(), entry.getKey().pageId(), null);
            if (excerpt != null) {
                excerpts.add(new ChatKnowledge.Excerpt((excerpt.title() == null ? entry.getKey().pageId()
                        : excerpt.title()) + " (geändert am " + date(entry.getValue()) + ")", excerpt.sourceId(),
                        excerpt.location(), excerpt.text(), excerpt.pageId()));
            }
        }
        Instant oldest = since.values().stream().min(Instant::compareTo).orElse(null);
        return new Changes(null, excerpts, ordered.size(), oldest);
    }

    /**
     * Die feste Frage an das Modell für „Was ist neu?“: nennt die Grundlage und verbietet erfundene Unterschiede,
     * weil der Chat nur weiß, welche Seiten sich wann geändert haben, nicht was darin (kein Vergleich im Core).
     */
    static String whatsNewQuestion(String question, int total, int withText, Instant since) {
        return question + "\n\nGrundlage: " + total + (total == 1 ? " geänderte Seite" : " geänderte Seiten")
                + (since == null ? "" : " seit dem " + date(since)) + (withText < total
                ? ", davon die " + withText + " jüngsten mit Text im Kontext" : ", mit Text im Kontext")
                + ". Beginne die Antwort mit dieser Grundlage. Nenne die geänderten Seiten mit Titel und Datum, die "
                + "jüngsten zuerst, und fasse ihren jetzigen Inhalt kurz zusammen. Was sich innerhalb einer Seite "
                + "geändert hat, ist nicht bekannt: Erfinde keine Unterschiede und behaupte keine.";
    }

    static String date(Instant at) {
        return CHANGE_DATE.format(at.atZone(ZoneId.systemDefault()));
    }

    // ------------------------------------------------------------------ Wissen

    private ChatKnowledge.Context gather() {
        if (scope == null || scope.pages().isEmpty()) {
            return ChatKnowledge.Context.EMPTY;
        }
        List<ChatKnowledge.Excerpt> excerpts = scope.size() <= WHOLE_PAGES ? wholePages() : searched();
        if (excerpts.isEmpty()) {
            // Überblicksfragen („Worum geht es hier?“) treffen kein Schlagwort: dann die Startseiten des Bereichs.
            excerpts = overview();
        }
        return ChatKnowledge.assemble(withoutWithheld(excerpts), knowledgeRoom());
    }

    /**
     * Ohne Werkzeuge gelten Suche, Überblick und Änderungen als automatisch zusammengestellter Kontext: Ist „Aktuelle
     * Seite mitsenden“ aus, geht die offene Seite darin nicht mit (und wird damit auch nicht freigegeben).
     */
    private List<ChatKnowledge.Excerpt> withoutWithheld(List<ChatKnowledge.Excerpt> excerpts) {
        if (sendOpenPage || openPage == null) {
            return excerpts;
        }
        return excerpts.stream().filter(excerpt -> !withheld(excerpt.sourceId(), excerpt.pageId())).toList();
    }

    /** Höchstens so viele Titel im Überblick über den Bereich. */
    static final int OVERVIEW_TITLES = 40;

    /**
     * Der Überblick über den Bereich, wenn die Suche nichts fand: die Startseiten (Seiten der Auswahl, deren Eltern
     * nicht dazugehören), die größten Teilbäume zuerst, als Titelliste und mit dem Text der ersten Startseiten.
     */
    private List<ChatKnowledge.Excerpt> overview() {
        List<Root> roots = new ArrayList<>();
        for (var space : scope.spaces()) {
            Map<String, PageHolding> pages;
            try {
                pages = workspace.holdings(space.sourceId(), space.spaceKey()).pages();
            } catch (RuntimeException gone) {
                continue;
            }
            for (PageHolding page : pages.values()) {
                boolean stored = page.state() == HoldingState.LOCAL || page.state() == HoldingState.OUTDATED;
                boolean root = page.parentPageId() == null || !scope.contains(space.sourceId(), page.parentPageId());
                if (stored && root && scope.contains(space.sourceId(), page.pageId())) {
                    roots.add(new Root(space.sourceId(), page.pageId(), page.subtree().pages()));
                }
            }
        }
        roots.sort((a, b) -> Integer.compare(b.size(), a.size()));
        List<ChatKnowledge.Excerpt> excerpts = new ArrayList<>();
        StringBuilder titles = new StringBuilder();
        int listed = 0;
        for (Root root : roots) {
            if (withheld(root.sourceId(), root.pageId())) {
                continue;
            }
            ChatKnowledge.Excerpt excerpt = page(root.sourceId(), root.pageId(), null);
            if (excerpt == null) {
                continue;
            }
            if (listed < OVERVIEW_TITLES) {
                titles.append("- ").append(excerpt.title() == null ? root.pageId() : excerpt.title());
                if (root.size() > 1) {
                    titles.append(" (").append(root.size()).append(" Seiten)");
                }
                titles.append('\n');
                listed++;
            }
            if (excerpts.size() < sources - 1) {
                excerpts.add(excerpt);
            }
        }
        if (titles.length() > 0) {
            String sourceId = roots.get(0).sourceId();
            excerpts.add(0, new ChatKnowledge.Excerpt("Überblick: Startseiten des gewählten Bereichs ("
                    + scope.size() + " Seiten)", sourceId, null, titles.toString()));
        }
        return excerpts;
    }

    private record Root(String sourceId, String pageId, int size) {
    }

    /** Die offene Seite, solange „Aktuelle Seite mitsenden“ aus ist: Sie geht auch ohne Werkzeuge nicht von selbst mit. */
    private boolean withheld(String sourceId, String pageId) {
        return !sendOpenPage && openPage != null && openPage.sourceId().equals(sourceId)
                && openPage.pageId().equals(pageId);
    }

    private List<ChatKnowledge.Excerpt> wholePages() {
        List<ChatKnowledge.Excerpt> excerpts = new ArrayList<>();
        // Angelo 02.12.2026: nur ganze Seiten; was nicht mehr in die Anfrage passt, lässt assemble weg, nie gekürzt.
        for (Map.Entry<String, Set<String>> source : scope.pages().asMap().entrySet()) {
            for (String pageId : source.getValue()) {
                if (withheld(source.getKey(), pageId)) {
                    continue;
                }
                ChatKnowledge.Excerpt excerpt = page(source.getKey(), pageId, null);
                if (excerpt != null) {
                    excerpts.add(excerpt);
                }
            }
        }
        return excerpts;
    }

    private List<ChatKnowledge.Excerpt> searched() {
        String text = question.strip().replaceAll("\\s+", " ");
        if (text.length() > MAX_QUERY_CHARS) {
            text = text.substring(0, MAX_QUERY_CHARS);
        }
        KeywordSearch.Query query = new KeywordSearch.Query(text, null, Set.of(), Set.of()).within(scope.pages())
                .withGlossarySynonyms(glossarySynonyms);
        AtomicReference<List<ProgressiveResult.RankedHit>> latest = new AtomicReference<>(List.of());
        ProgressiveSearch running = workspace.progressiveSearch(query, new ProgressiveSearchListener() {
            @Override
            public void ranked(List<ProgressiveResult.RankedHit> hits) {
                latest.set(hits);
            }
        }, neighbors);
        search = running;
        List<ProgressiveResult.RankedHit> hits;
        try {
            hits = running.result().get(SEARCH_SECONDS, TimeUnit.SECONDS).hits();
        } catch (TimeoutException slow) {
            running.cancel();
            hits = latest.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            running.cancel();
            hits = latest.get();
        } catch (ExecutionException | CancellationException failed) {
            hits = latest.get();
        } finally {
            search = null;
        }
        List<ChatKnowledge.Excerpt> excerpts = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (ProgressiveResult.RankedHit ranked : hits) {
            KeywordSearch.Hit hit = ranked.hit();
            if (!seen.add(hit.sourceId() + "\u0000" + hit.pageId())) {
                continue;
            }
            ChatKnowledge.Excerpt excerpt = passage(hit);
            if (excerpt == null) {
                excerpt = page(hit.sourceId(), hit.pageId(), hit.snippet());
            }
            if (excerpt != null) {
                excerpts.add(excerpt);
            }
            if (excerpts.size() >= sources) {
                break;
            }
        }
        return excerpts;
    }

    /** Der Absatz des Treffers samt Nachbarn (ADR 0020), wenn der Treffer einen kennt; sonst {@code null}. */
    private ChatKnowledge.Excerpt passage(KeywordSearch.Hit hit) {
        if (hit.passageId() == null) {
            return null;
        }
        try {
            PassageLookup lookup = workspace.passage(hit.passageId());
            StringBuilder text = new StringBuilder();
            for (PagePassages.Passage passage : lookup.passages()) {
                if (text.length() > 0) {
                    text.append("\n\n");
                }
                text.append(passage.text());
            }
            return text.isEmpty() ? null : new ChatKnowledge.Excerpt(hit.title(), hit.sourceId(),
                    hit.url() == null ? null : hit.url().toString(),
                    ChatKnowledge.excerpt(text.toString(), excerptRoom(sources)), hit.pageId());
        } catch (RuntimeException gone) {
            return null;
        }
    }

    /**
     * Der ganze Lesetext der Seite nur aus dem Cache (Angelo 02.12.2026: nie gekürzt); {@code null}, wenn sie nicht lokal liegt. Nie ein Abruf bei
     * der Quelle: An den KI-Dienst geht nur, was lokal gespeichert und damit beim Senden freigegeben ist (ADR 0028).
     */
    private ChatKnowledge.Excerpt page(String sourceId, String pageId, String fallback) {
        try {
            DeliveredPage page = workspace.cachedPage(sourceId, pageId).orElse(null);
            if (page == null) {
                return null;
            }
            PageText text = workspace.pageText(page.snapshot());
            PageMetadata metadata = page.header().metadata();
            String body = text == null || text.text().isBlank() ? fallback : text.text();
            if (body == null || body.isBlank()) {
                return null;
            }
            return new ChatKnowledge.Excerpt(metadata.title(), sourceId,
                    metadata.url() == null ? null : metadata.url().toString(), body, pageId);
        } catch (RuntimeException notLocal) {
            return null;
        }
    }

    // ------------------------------------------------------------------ Analysen des Bereichs (Angelo 28.11.2026)

    /** Die Werkzeuge {@code base} samt Status quo und Leseempfehlung des Bereichs, wenn einer gewählt ist. */
    private ChatToolset withAreaAnalyses(ChatToolset base, ChatTools running) {
        if (scope == null || areaRoots.isEmpty()) {
            return base;
        }
        return new AreaAnalysisChatTools(base, new WorkspaceArea(workspace, scope, areaRoots, running),
                this::consent);
    }

    /**
     * Die Rückfrage „Indexieren / Nicht jetzt“ im Verlauf dieser Antwort; wartet auf den Klick. Stopp oder ein
     * geschlossener Chat beenden sie ohne Antwort ({@link CancellationException}).
     */
    private boolean consent(String title, String description) {
        if (cancelRequested) {
            throw new CancellationException();
        }
        java.util.concurrent.CompletableFuture<Boolean> answer = new java.util.concurrent.CompletableFuture<>();
        consenting = Thread.currentThread();
        try {
            ui.execute(() -> {
                try {
                    listener.askConsent(title, description, AreaAnalysisChatTools.INDEX,
                            AreaAnalysisChatTools.NOT_NOW, answer::complete);
                } catch (RuntimeException e) {
                    answer.complete(null);
                }
            });
            Boolean index = answer.get();
            if (index == null || cancelRequested) {
                throw new CancellationException();
            }
            return index;
        } catch (InterruptedException e) {
            throw new CancellationException();
        } catch (ExecutionException e) {
            throw new CancellationException();
        } finally {
            consenting = null;
            // Die Unterbrechung galt nur der offenen Rückfrage; Stopp zählt über cancelRequested.
            Thread.interrupted();
        }
    }

    /** Der gewählte Bereich mit seinen Analysen aus dem Arbeitsbereich. */
    private record WorkspaceArea(Workspace workspace, PageSelection scope,
                                 List<com.aresstack.spaceharvester.application.holdings.Selection.Root> roots,
                                 ChatTools running) implements AreaAnalysisChatTools.Area {

        @Override
        public String key() {
            return roots.toString();
        }

        @Override
        public String label() {
            List<String> parts = new ArrayList<>();
            for (var root : roots) {
                parts.add(root.pageId() != null ? "Seite " + root.pageId() + " samt Unterseiten im Space "
                        + root.spaceKey() : root.spaceKey() != null ? "Space " + root.spaceKey() + " der Quelle "
                        + root.sourceId() : "Quelle " + root.sourceId());
            }
            return String.join(", ", parts);
        }

        @Override
        public com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs.Coverage coverage() {
            return workspace.statementCoverage(scope.pages());
        }

        @Override
        public boolean indexing() {
            for (com.aresstack.spaceharvester.application.jobs.JobStatus job : workspace.jobs()) {
                if (!com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs.isAnalysis(job)
                        || job.state().terminal()) {
                    continue;
                }
                for (var root : roots) {
                    if (overlaps(root, job)) {
                        return true;
                    }
                }
            }
            return false;
        }

        /**
         * Ob der Auftrag Seiten der Wurzel analysiert: gleiche Quelle, gleicher Space (oder einer von beiden ganz),
         * und bei zwei Teilbäumen liegt der eine im anderen.
         */
        private boolean overlaps(com.aresstack.spaceharvester.application.holdings.Selection.Root root,
                                 com.aresstack.spaceharvester.application.jobs.JobStatus job) {
            if (!root.sourceId().equals(job.sourceId()) || root.spaceKey() != null && job.partitionKey() != null
                    && !root.spaceKey().equals(job.partitionKey())) {
                return false;
            }
            String jobRoot = job.rootPageId() != null ? job.rootPageId()
                    : job.parameter(com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs.ROOT);
            if (jobRoot == null || root.pageId() == null || jobRoot.equals(root.pageId())
                    || scope.contains(job.sourceId(), jobRoot)) {
                return true;
            }
            // Die Wurzel liegt unter der Startseite des Auftrags: ihre Vorfahren im Bestand.
            Map<String, PageHolding> pages;
            try {
                pages = workspace.holdings(root.sourceId(), root.spaceKey()).pages();
            } catch (RuntimeException unknown) {
                return false;
            }
            Set<String> seen = new java.util.HashSet<>();
            for (PageHolding page = pages.get(root.pageId()); page != null && page.parentPageId() != null
                    && seen.add(page.pageId()); page = pages.get(page.parentPageId())) {
                if (jobRoot.equals(page.parentPageId())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public void index() {
            for (var root : roots) {
                com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs.Scope analysis =
                        root.pageId() != null
                                ? new com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs.Scope
                                .Subtree(root.sourceId(), root.spaceKey(), root.pageId())
                                : root.spaceKey() != null
                                ? new com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs.Scope
                                .Space(root.sourceId(), root.spaceKey())
                                : new com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs.Scope
                                .Source(root.sourceId());
                // Der Benutzer hat mit „Indexieren“ den ganzen Bereich bestätigt: ohne Sicherheitsgrenze, mit dem
                // eingestellten Analysator, wie „Alle analysieren“ im Baum.
                workspace.startStatementAnalysis(analysis,
                        com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs.Options.DEFAULT);
            }
        }

        @Override
        public com.aresstack.spaceharvester.application.standing.StatusQuoView statusQuo(
                java.util.function.BooleanSupplier cancelled) {
            return workspace.statusQuo(scope, cancelled);
        }

        @Override
        public com.aresstack.spaceharvester.application.standing.ReadingList readingList(String topic,
                java.util.function.BooleanSupplier cancelled) {
            return workspace.readingList(scope, topic, cancelled);
        }

        @Override
        public Map<String, com.aresstack.spaceharvester.application.standing.SentenceText> sentences(
                List<com.aresstack.spaceharvester.application.standing.StatusQuoEntry> entries) {
            return workspace.standingSentences(entries);
        }

        @Override
        public java.util.Optional<String> deliver(PageKey page) {
            return running.deliver(page);
        }
    }

    // ------------------------------------------------------------------ Zustellung

    /**
     * Die Werkzeuge {@code base} samt denen der Spezialmodelle ({@link ModelChatTools}), der Leseansicht und der
     * Favoriten ({@link ReaderFavoriteChatTools}).
     */
    private ChatToolset withModelTools(ChatToolset base) {
        // Leseansicht und Favoriten gehören wie die Spezialmodelle zu jeder Frage, in jeder Perspektive.
        // Dateianhänge ebenso: in jeder Perspektive und in jedem Modus lesbar, nie nur mit „Schreiben“.
        ChatToolset all = ReaderFavoriteChatTools.with(ModelChatTools.with(base, diagrams, appendix::put), readerHost,
                () -> chatId);
        var attached = attachments;
        ChatToolset withAttached = attached == null ? all : attached.attach(all);
        ChatToolset extra = extraTools;
        return extra == null ? withAttached : combined(withAttached, extra);
    }

    /** {@code base} und {@code extra} zusammen: ein Aufruf geht an den, der das Werkzeug anbietet. */
    static ChatToolset combined(ChatToolset base, ChatToolset extra) {
        return new ChatToolset() {
            private boolean extras(AiChat.ToolCall call) {
                return extra.definitions().stream().anyMatch(tool -> tool.name().equals(call.name()));
            }

            @Override
            public List<AiChat.Tool> definitions() {
                List<AiChat.Tool> all = new ArrayList<>(base.definitions());
                all.addAll(extra.definitions());
                return all;
            }

            @Override
            public String run(AiChat.ToolCall call) {
                return extras(call) ? extra.run(call) : base.run(call);
            }

            @Override
            public String describe(AiChat.ToolCall call) {
                return extras(call) ? extra.describe(call) : base.describe(call);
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
                extra.modelSelected(model);
            }

            @Override
            public void cancel() {
                base.cancel();
                extra.cancel();
            }

            @Override
            public void questionEnded() {
                base.questionEnded();
                extra.questionEnded();
            }
        };
    }

    private String drainAppendix() {
        StringBuilder all = new StringBuilder();
        for (String id : callOrder) {
            String block = appendix.remove(id);
            if (block != null) {
                all.append(block);
            }
        }
        return all.toString();
    }

    /** Die Werkzeuge {@code base} samt den Browser-Werkzeugen, wenn die Websuche an ist. */
    private ChatToolset withWebSearch(ChatToolset base) {
        WebSearch web = webSearch;
        if (web == null) {
            return base;
        }
        return new ChatToolset() {
            @Override
            public List<AiChat.Tool> definitions() {
                List<AiChat.Tool> all = new ArrayList<>(base.definitions());
                all.addAll(web.tools().definitions());
                return all;
            }

            /** Der Thread, der gerade ein Browser-Werkzeug ausführt (wartet er auf eine Rückfrage, weckt Stopp ihn). */
            private volatile Thread browsing;

            @Override
            public String run(AiChat.ToolCall call) {
                if (!web.tools().handles(call.name())) {
                    return base.run(call);
                }
                if (cancelRequested) {
                    return "Abgebrochen.";
                }
                browsing = Thread.currentThread();
                try {
                    if (cancelRequested) {
                        return "Abgebrochen.";
                    }
                    return web.tools().run(call.name(), BROWSER_JSON.readTree(call.argumentsJson() == null
                            || call.argumentsJson().isBlank() ? "{}" : call.argumentsJson()));
                } catch (JacksonException e) {
                    return "Die Argumente sind kein gültiges JSON.";
                } catch (RuntimeException e) {
                    ChatTools.diagnosis.accept("Browser-Werkzeug " + call.name() + " gescheitert: "
                            + e.getClass().getSimpleName());
                    return "Fehler: Das Browser-Werkzeug ist gescheitert (" + e.getClass().getSimpleName() + ").";
                } finally {
                    browsing = null;
                    // Stopp zählt über cancelRequested; die Unterbrechung galt nur der offenen Rückfrage.
                    Thread.interrupted();
                }
            }

            @Override
            public String describe(AiChat.ToolCall call) {
                return web.tools().handles(call.name())
                        ? com.aresstack.spaceharvester.app.chat.browser.BrowserChatTools.describe(call.name())
                        : base.describe(call);
            }

            @Override
            public void cancel() {
                base.cancel();
                // Eine offene Rückfrage endet sofort als „abgebrochen, nicht ausgeführt“ (ChatApprovalPrompt).
                Thread worker = browsing;
                if (worker != null) {
                    worker.interrupt();
                }
            }

            @Override
            public void questionEnded() {
                base.questionEnded();
            }
        };
    }

    /** Ob der Aufruf ein Browser-Werkzeug ist (diese laufen nacheinander). */
    private boolean browserCall(AiChat.ToolCall call) {
        WebSearch web = webSearch;
        return web != null && web.tools().handles(call.name());
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return work -> {
            Thread thread = new Thread(work, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    // ------------------------------------------------------------------ Unteragenten (Angelo 24.11.2026)


    /**
     * Die Werkzeuge {@code base} samt {@value ChatTools#EVALUATE}, wenn der Turn Wissen hat (Bereich oder interne
     * Suche, auch außerhalb des Suchreiters): mehrere Treffer gehen gleichzeitig an Unteragenten, jeder liest seine Seite im Volltext und
     * liefert nur, was sie zur Frage beiträgt.
     */
    private ChatToolset withSubAgents(ChatToolset base) {
        // Bereichssuche und interne Suche gleich (Angelo 24.11.2026): beide mit Unteragenten, nicht nur der Suchagent.
        // Auf 1 gibt es keine Unteragenten und kein treffer_auswerten (ADR 0055 Punkt 4).
        if (!subAgents()) {
            return base;
        }
        return new ChatToolset() {
            @Override
            public List<AiChat.Tool> definitions() {
                List<AiChat.Tool> all = new ArrayList<>(base.definitions());
                all.add(ChatTools.evaluateDefinition());
                return all;
            }

            @Override
            public String run(AiChat.ToolCall call) {
                return ChatTools.EVALUATE.equals(call.name()) ? evaluate(call) : base.run(call);
            }

            @Override
            public String describe(AiChat.ToolCall call) {
                return base.describe(call);
            }

            @Override
            public void cancel() {
                base.cancel();
                subTasks.forEach(AiChat.Task::cancel);
            }

            @Override
            public void questionEnded() {
                base.questionEnded();
            }
        };
    }

    /** {@value ChatTools#EVALUATE}: je Kennung ein Unteragent, höchstens „Parallele Agenten“ gleichzeitig. */
    private String evaluate(AiChat.ToolCall call) {
        tools.jackson.databind.JsonNode arguments;
        try {
            arguments = BROWSER_JSON.readTree(call.argumentsJson() == null || call.argumentsJson().isBlank() ? "{}"
                    : call.argumentsJson());
        } catch (JacksonException e) {
            return "Die Argumente sind kein gültiges JSON.";
        }
        String asked = arguments.path("frage").asString("").strip();
        if (asked.isEmpty()) {
            asked = question;
        }
        List<String> refs = new ArrayList<>();
        for (tools.jackson.databind.JsonNode ref : arguments.path("kennungen")) {
            String value = ref.asString("").strip();
            if (!value.isEmpty() && !refs.contains(value)) {
                refs.add(value);
            }
        }
        if (refs.isEmpty()) {
            return "Keine Kennungen angegeben; Kennungen liefern die Suchwerkzeuge.";
        }
        String focus = asked;
        String[] answers = awaitEvaluations(refs.stream().map(ref -> evaluation(focus, ref)).toList());
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < refs.size(); i++) {
            out.append(out.isEmpty() ? "" : "\n\n").append(answers[i] == null ? refs.get(i)
                    + ": Auswertung gescheitert." : answers[i]);
        }
        return out.toString();
    }

    /** Der gemeinsame Pool der Unteragenten dieser Frage; entsteht mit dem ersten Teilauftrag. */
    private synchronized java.util.concurrent.ExecutorService subAgentPool() {
        if (subAgentPool == null) {
            subAgentPool = java.util.concurrent.Executors.newFixedThreadPool(agents, daemon("chat-unteragent"));
        }
        return subAgentPool;
    }

    /** Beendet den Pool der Unteragenten, wenn der Turn endet; Wartendes läuft nach einem Stopp sofort durch. */
    private synchronized void closeSubAgentPool() {
        if (subAgentPool != null) {
            subAgentPool.shutdown();
        }
    }

    /** Schlüssel einer Auswertung: Seite und Prüffrage. */
    private static String evaluationKey(String asked, String ref) {
        return ref + "\n" + asked;
    }

    /** Die Auswertung von {@code ref} für {@code asked}: je Frage und Seite nur einmal, auch während sie läuft. */
    private java.util.concurrent.CompletableFuture<String> evaluation(String asked, String ref) {
        String key = evaluationKey(asked, ref);
        java.util.concurrent.CompletableFuture<String> created = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<String> known = evaluations.putIfAbsent(key, created);
        if (known != null) {
            return known;
        }
        // Erst nach dem Eintrag anstoßen und aufräumen: Ein Rückruf, der sofort läuft (schneller Vermerk ohne
        // KI-Anfrage), darf den Merker nicht während seines eigenen Eintrags ändern (Architekt 04.12.2026).
        // Nur Gelungenes und „passt nicht vollständig“ bleiben gemerkt; Gescheitertes oder Abgebrochenes darf eine
        // spätere Suche dieser Frage erneut auswerten.
        created.whenComplete((answer, failure) -> {
            if (failure != null || !worthKeeping(answer)) {
                evaluations.remove(key, created);
            }
        });
        try {
            subAgentPool().execute(() -> {
                try {
                    created.complete(evaluateOne(asked, ref));
                } catch (RuntimeException | Error e) {
                    created.completeExceptionally(e);
                    if (e instanceof Error error) {
                        throw error;
                    }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ended) {
            created.complete(ref + ": " + CANCELLED);
        }
        return created;
    }

    /** Ob eine Auswertung gemerkt bleibt: ein Beitrag der Seite oder der Vermerk, dass sie nicht ganz passt. */
    static boolean worthKeeping(String answer) {
        if (answer == null) {
            return false;
        }
        if (answer.contains(TOO_LARGE_MARK)) {
            return true;
        }
        int body = answer.indexOf("):\n");
        if (!answer.startsWith("Quelle [") || body < 0) {
            return false;
        }
        String text = answer.substring(body + 3).strip();
        return !text.equals(CANCELLED) && !text.startsWith(SUB_AGENT_FAILED);
    }

    /** Antwort eines abgebrochenen Unteragenten. */
    private static final String CANCELLED = "Abgebrochen.";
    /** Beginn der Antwort eines gescheiterten Unteragenten. */
    private static final String SUB_AGENT_FAILED = "Auswertung gescheitert";
    /** Kennzeichen der Antwort, wenn die Seite nicht ganz in eine eigene Anfrage passt. */
    private static final String TOO_LARGE_MARK = "passt nicht vollständig in eine eigene Anfrage";

    /**
     * Wartet auf die Auswertungen und meldet dabei „Wertet n Treffer aus, i von n fertig“ (ADR 0055 Punkt 10), in der
     * Reihenfolge, in der sie fertig werden. Gibt die Antworten in der Reihenfolge der Aufträge; gescheiterte {@code
     * null}.
     */
    private String[] awaitEvaluations(List<java.util.concurrent.CompletableFuture<String>> running) {
        int total = running.size();
        java.util.concurrent.BlockingQueue<Boolean> finished = new java.util.concurrent.LinkedBlockingQueue<>();
        running.forEach(future -> future.whenComplete((answer, failure) -> finished.add(Boolean.TRUE)));
        ToolProgress.report(evaluating(0, total));
        for (int done = 1; done <= total; done++) {
            try {
                finished.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            ToolProgress.report(evaluating(done, total));
        }
        String[] answers = new String[total];
        for (int i = 0; i < total; i++) {
            java.util.concurrent.CompletableFuture<String> future = running.get(i);
            answers[i] = future.isDone() && !future.isCompletedExceptionally() ? future.join() : null;
        }
        return answers;
    }

    /** Statuszeile, solange Unteragenten Treffer auswerten (ADR 0055 Punkt 10). */
    static String evaluating(int done, int total) {
        return "Wertet " + total + " Treffer aus, " + done + " von " + total + " fertig";
    }

    /**
     * ADR 0055: Die Treffer eines Suchaufrufs. Schon in dieser Frage ausgewertete Seiten stehen nur mit ihrer
     * Quellennummer da. Von den neuen wertet je Treffer ein Unteragent aus, ab zwei neuen und höchstens eine Welle in
     * Höhe von „Parallele Agenten (intern)“; die übrigen tragen den Vermerk „nicht ausgewertet“. Genau ein neuer
     * Treffer bleibt Zeile: den liest das Modell selbst (Angelo 04.12.2026).
     */
    Map<PageKey, ChatTools.HitNote> evaluateHits(String asked, List<PageKey> hits) {
        String focus = asked == null || asked.isBlank() ? question : asked.strip();
        Map<PageKey, ChatTools.HitNote> notes = new java.util.LinkedHashMap<>();
        List<PageKey> fresh = new ArrayList<>();
        for (PageKey key : hits) {
            if (evaluations.containsKey(evaluationKey(focus, ChatTools.ref(key)))) {
                notes.put(key, ChatTools.HitNote.note(alreadyEvaluated(key)));
            } else {
                fresh.add(key);
            }
        }
        if (fresh.size() < 2 || cancelRequested) {
            return notes;
        }
        List<PageKey> wave = fresh.subList(0, Math.min(agents, fresh.size()));
        String[] answers = awaitEvaluations(wave.stream().map(key -> evaluation(focus, ChatTools.ref(key))).toList());
        for (int i = 0; i < wave.size(); i++) {
            String answer = answers[i];
            // Nur ein echter Beitrag wartet auf Platz in der Antwort; Vermerke (gescheitert, zu groß) gehen immer mit.
            notes.put(wave.get(i), answer != null && worthKeeping(answer) && !answer.contains(TOO_LARGE_MARK)
                    ? ChatTools.HitNote.contribution(answer)
                    : ChatTools.HitNote.note(answer == null ? SUB_AGENT_FAILED + "." : answer));
        }
        for (PageKey key : fresh.subList(wave.size(), fresh.size())) {
            notes.put(key, ChatTools.HitNote.note(NOT_EVALUATED));
        }
        return notes;
    }

    /** Vermerk unter einem Treffer, der über die Welle eines Suchaufrufs hinausgeht (ADR 0055 Punkt 6). */
    static final String NOT_EVALUATED = "(nicht ausgewertet; mit " + ChatTools.EVALUATE + " nachholen)";

    /** Vermerk unter einem Treffer, dessen Seite in dieser Frage schon ausgewertet ist (ADR 0055 Punkt 7). */
    private String alreadyEvaluated(PageKey key) {
        Integer number;
        synchronized (cited) {
            number = numbers.get(key);
        }
        return number == null ? "(schon geprüft, siehe frühere Auswertung)"
                : "(schon ausgewertet, Quelle [" + number + "])";
    }

    /** Ein Unteragent: liest die Seite im Volltext (nach der KI-Freigabe) und fragt das Modell nach ihrem Beitrag. */
    private String evaluateOne(String asked, String ref) {
        if (cancelRequested) {
            return ref + ": Abgebrochen.";
        }
        ChatTools reader = tools;
        PageKey key = ChatTools.parse(ref);
        if (reader == null || !reader.allows(key)) {
            return ref + ": " + ChatTools.UNAVAILABLE;
        }
        ChatTools.Page page = reader.page(key);
        if (page == null) {
            return ref + ": " + ChatTools.NOT_STORED;
        }
        String spaceKey = reader.spaceOf(key);
        if (spaceKey == null) {
            spaceKey = page.spaceKey();
        }
        // Der Unteragent stellt eine eigene Anfrage. Angelo 02.12.2026: Die Seite geht nie gekürzt mit; passt sie nicht
        // ganz neben Anweisung und Frage, geht sie gar nicht hinaus (also auch keine Freigabe), und das Chat-Modell
        // liest sie selbst vollständig mit seite_lesen.
        String frame = "Frage: " + asked + "\n\nSeite [nn] " + page.title() + "\n\n";
        int room = ChatRoom.left(budget(), gauge, List.of(AiChat.Message.system(ChatKnowledge.SUB_AGENT_PROMPT),
                AiChat.Message.user(frame)), List.of(), 1);
        String text = page.text();
        if (ModelBudget.fit(text, 0, room) < text.length()) {
            return ref + ": " + tooLargeForSubAgent(text.length());
        }
        try {
            if (spaceKey == null) {
                throw new IllegalStateException("Seite ohne Space");
            }
            releasePageOrThrow(spaceKey, key);
        } catch (RuntimeException failed) {
            return ref + ": Die Seite ließ sich nicht für die KI freigeben; sie geht nicht an das Modell.";
        }
        int number = cite(new ChatKnowledge.Excerpt(page.title(), key.sourceId(), page.location(),
                ChatKnowledge.excerpt(page.text(), ChatKnowledge.MAX_HIT_CHARS), key.pageId()), key);
        List<AiChat.Message> messages = List.of(AiChat.Message.system(ChatKnowledge.SUB_AGENT_PROMPT),
                AiChat.Message.user("Frage: " + asked + "\n\nSeite [" + number + "] " + page.title() + "\n\n" + text));
        return "Quelle [" + number + "] " + page.title() + " (" + ref + "):\n" + askSubAgent(messages);
    }

    /** Die Antwort des Unteragenten, wenn die Seite nicht ganz in seine Anfrage passt: sie geht nur als Bezug zurück. */
    static String tooLargeForSubAgent(int total) {
        return "Die Seite hat " + total + " Zeichen und " + TOO_LARGE_MARK + "; sie wurde "
                + "nicht ausgewertet und nicht gekürzt. Lies sie selbst mit " + ChatTools.READ + " vollständig.";
    }

    /**
     * Ein Unteragent der Websuche: wertet eine von {@code browser_open_many} geladene Seite für {@code asked} aus (leer:
     * die Frage des Nutzers). Läuft auf einem Thread des Browser-Werkzeugs, mehrere gleichzeitig.
     */
    public String evaluatePage(String asked, String title, String url, String text) {
        if (cancelRequested) {
            return "Abgebrochen.";
        }
        String focus = asked == null || asked.isBlank() ? question : asked.strip();
        return askSubAgent(List.of(AiChat.Message.system(ChatKnowledge.SUB_AGENT_PROMPT),
                AiChat.Message.user("Frage: " + focus + "\n\nSeite " + (title == null || title.isBlank()
                        ? "(ohne Titel)" : title) + " (" + url + ")\n\n" + (text == null ? "" : text))));
    }

    /** Eine Anfrage eines Unteragenten, gestreamt wie jede KI-Anfrage; wartet auf ihr Ende. */
    private String askSubAgent(List<AiChat.Message> messages) {
        SubAgentOutcome outcome = streamSubAgent(messages);
        if (outcome.failure() != null) {
            return outcome.failure();
        }
        return outcome.text().isBlank() ? "(keine Auswertung)" : outcome.text().strip();
    }

    /** Ergebnis einer Anfrage eines Unteragenten: der Text, oder {@code failure} (gescheitert, abgebrochen). */
    private record SubAgentOutcome(String text, String failure) {
    }

    /** Eine Anfrage eines Unteragenten, gestreamt wie jede KI-Anfrage; wartet auf ihr Ende. */
    private SubAgentOutcome streamSubAgent(List<AiChat.Message> messages) {
        java.util.concurrent.CompletableFuture<SubAgentOutcome> result = new java.util.concurrent.CompletableFuture<>();
        AiChat.Task running = port.stream(new AiChat.Request(messages, model, effort), new AiChat.Listener() {
            @Override
            public void delta(String text) {
            }

            @Override
            public void completed(String text) {
                result.complete(new SubAgentOutcome(text == null ? "" : text, null));
            }

            @Override
            public void failed(AiChatException error) {
                result.complete(new SubAgentOutcome("", SUB_AGENT_FAILED + ": "
                        + describe(error).lines().findFirst().orElse("")));
            }

            @Override
            public void cancelled() {
                result.complete(new SubAgentOutcome("", CANCELLED));
            }
        });
        subTasks.add(running);
        if (cancelRequested) {
            running.cancel();
        }
        try {
            return result.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running.cancel();
            return new SubAgentOutcome("", CANCELLED);
        } catch (ExecutionException e) {
            return new SubAgentOutcome("", SUB_AGENT_FAILED + ".");
        } finally {
            subTasks.remove(running);
        }
    }

    /** Der Systemhinweis samt den Browser-Regeln, wenn die Websuche an ist, und den Schreibregeln (ADR 0045). */
    private String withWebSearchRules(String system) {
        String all = system;
        WebSearch web = webSearch;
        if (web != null) {
            all = (all == null || all.isBlank() ? "" : all + "\n\n") + ChatKnowledge.WEB_SEARCH_PROMPT;
            if (web.rules() != null && !web.rules().isBlank()) {
                all = all + "\n\n" + web.rules();
            }
        }
        var attached = attachments;
        if (attached != null) {
            all = (all == null || all.isBlank() ? "" : all + "\n\n") + attached.rules();
        }
        if (!references.isEmpty() && custom == null) {
            all = (all == null || all.isBlank() ? "" : all + "\n\n") + referenceRules(references);
        }
        // Gezogene Artefakte gelten in jeder Perspektive (Angelo 04.12.2026).
        if (!artifactReferences.isEmpty()) {
            all = (all == null || all.isBlank() ? "" : all + "\n\n") + artifactRules(artifactReferences);
        }
        if (extraTools != null && extraRules != null && !extraRules.isBlank()) {
            all = (all == null || all.isBlank() ? "" : all + "\n\n") + extraRules;
        }
        var tools = writing;
        // Ohne Schreibumgebung kann das Modell kein Artefakt anlegen und soll das auch nicht behaupten (Angelo 27.11.).
        // Die Perspektiven mit eigenen Werkzeugen (Command Deck) behalten ihren Systemhinweis unverändert.
        if (tools != null || custom == null) {
            all = (all == null || all.isBlank() ? "" : all + "\n\n")
                    + (tools != null ? tools.rules()
                    : com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.WRITING_OFF);
        }
        return all;
    }

    /**
     * Die Werkzeuge {@code base} samt den Schreibwerkzeugen, wenn „Schreiben“ an ist; sonst mit gezogenen Artefakten nur
     * deren Lesewerkzeuge (Angelo 04.12.2026: gezogene Artefakte muss das Modell auch ohne „Schreiben“ lesen können).
     */
    private ChatToolset withWriting(ChatToolset base) {
        var tools = writing;
        if (tools != null) {
            return tools.attach(base);
        }
        var reader = artifactReader;
        return reader == null || artifactReferences.isEmpty() ? base : reader.attachReading(base);
    }

    /** Liest gezogene Artefakte ohne Schreibumgebung ({@link #withWriting}); {@code null} ohne. */
    public ChatTurn artifactReader(com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools reader) {
        this.artifactReader = reader;
        return this;
    }

    private volatile com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools artifactReader;

    /** Die Zeilen mit den geschriebenen Dokumenten unter {@code answer}; leer ohne Schreibumgebung. */
    private String writingFooter(String answer) {
        var tools = writing;
        return tools == null ? "" : tools.footer(answer);
    }

    /**
     * Meldet den Werkzeugen genau einmal das Ende der Frage (letzte Antwort, Fehler oder Stopp), damit sie aufräumen,
     * was sie für die Frage angelegt haben (BetaView: der eigene Reiter, ADR 0054).
     */
    private void endQuestion() {
        if (questionEnded.compareAndSet(false, true)) {
            ChatToolset using = toolset;
            if (using != null) {
                using.questionEnded();
            }
        }
    }

    /** Beendet die Websuche des Turns einmal, auf eigenem Thread (der Browser schließt). */
    private void endWebSearch() {
        WebSearch web = webSearch;
        if (web == null || web.ended() == null || !webSearchEnded.compareAndSet(false, true)) {
            return;
        }
        Thread closing = new Thread(web.ended(), "chat-websuche-ende");
        closing.setDaemon(true);
        closing.start();
    }

    private void finish(Runnable terminal) {
        try {
            closeSubAgentPool();
            busy.close();
            endWebSearch();
            endQuestion();
        } catch (RuntimeException e) {
            // Aufräumen darf das Ende nie verschlucken (Angelo 30.11.2026: der Chat endet nie stumm).
            TOOL_LOG.log(System.Logger.Level.WARNING, "Chat-Zug: Aufräumen gescheitert", e);
        }
        onUi(() -> {
            if (!closed) {
                closed = true;
                terminal.run();
            }
        });
    }

    private void onUi(Runnable update) {
        ui.execute(() -> {
            if (!closed) {
                update.run();
            }
        });
    }

    /**
     * Hinweis, solange der KI-Dienst nicht erreichbar ist, wie bei der Diagramm-KI (#1876): Grund und Sekunden bis zum
     * nächsten Versuch; {@code null}, sobald er läuft.
     */
    static String retryNote(AiChat.Retry retry) {
        if (retry == null) {
            return null;
        }
        long seconds = Math.max(1, java.util.concurrent.TimeUnit.MILLISECONDS.toSeconds(retry.waitMillis()));
        String problem = retry.problem() == null || retry.problem().isBlank() ? "" : " (" + retry.problem() + ")";
        return "KI-Dienst gerade nicht erreichbar" + problem + " – neuer Versuch in " + seconds + " s.";
    }

    /**
     * Für Menschen lesbare Fehlermeldung wie {@code ChatServiceBinding.headline} des Enterprise AI Client: erste Zeile
     * die Fehlerart, dann die technische Ursache des Adapters (laut Port-Vertrag ohne Zugangsdaten).
     */
    public static String describe(AiChatException error) {
        String reason = switch (error.kind()) {
            case AUTHENTICATION -> "Anmeldung am KI-Dienst fehlgeschlagen.";
            case CREDENTIALS_UNAVAILABLE -> "Der API-Key des KI-Dienstes ist nicht verfügbar.";
            case RATE_LIMITED -> "Der KI-Dienst ist ausgelastet. Bitte später erneut versuchen.";
            case INVALID_REQUEST -> "Der KI-Dienst hat die Anfrage abgelehnt.";
            case PROVIDER_ERROR -> "Fehler im KI-Dienst.";
            case TRANSPORT -> "Der KI-Dienst ist nicht erreichbar.";
            default -> "Unerwartete Antwort des KI-Dienstes.";
        };
        if (error.statusCode() > 0) {
            reason = reason + " (Status " + error.statusCode() + ")";
        }
        String detail = error.getMessage();
        return detail == null || detail.isBlank() ? reason : reason + "\nTechnische Ursache: " + detail;
    }
}
