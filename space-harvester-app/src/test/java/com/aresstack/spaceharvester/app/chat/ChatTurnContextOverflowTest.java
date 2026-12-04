package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.ai.AiChatException;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;
import com.aresstack.spaceharvester.app.ui.AppContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Angelo 03.12.2026: Nach vielen Werkzeugrunden über einer HAR-Datei brach der Chat mit HTTP 400 ab („Der Prompt
 * umfasst 156761 Tokens … Kontextlänge des Modells von 128000 Tokens“). „Auf jeden Fall kann das nicht sein, dass er
 * einfach abbricht“: Älteres geht nur noch als Verweis mit, das Modell liest es bei Bedarf neu, und die Antwort sagt,
 * welche Kontextlänge nötig wäre.
 */
class ChatTurnContextOverflowTest {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    /** Kontextlänge und Antwortreserve des erfundenen Modells, klein, damit die Texte kurz bleiben. */
    private static final ModelBudget BUDGET = new ModelBudget(4000, 500);
    private static final String SYSTEM = "Du bist ein Assistent.";
    /** Ein Werkzeugergebnis von gut 1200 geschätzten Tokens (wie ein Block Treffer aus einer HAR-Datei). */
    private static final String HAR = "{\"url\":\"https://demo/a?b=c\",\"status\":200} ".repeat(90);

    @TempDir
    Path home;

    /** Budget und Art des Dienstes für {@link #run}; Vorgabe: ein Dienst, der zu Langes abweist. */
    private ModelBudget budget = BUDGET;
    private boolean silent;

    private AppContext context;

    @BeforeEach
    void start() throws Exception {
        context = TerminalMaskFixture.runtime(home, "");
    }

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    @Test
    void aRejectionForTheContextLengthOffloadsEarlierToolResultsInsteadOfFailing() throws Exception {
        ScriptedChat port = new ScriptedChat(List.of(
                (request, listener) -> listener.toolCalls("", List.of(call("c1", "{\"teil\":1}"))),
                (request, listener) -> listener.toolCalls("", List.of(call("c2", "{\"teil\":2}"))),
                (request, listener) -> listener.failed(rejected(5000)),
                // Das Modell liest das ausgelagerte Ergebnis zurück (Nr. 3: System, Frage, Aufruf, Ergebnis).
                (request, listener) -> listener.toolCalls("", List.of(new AiChat.ToolCall("m1",
                        ContextOverflow.READ_MESSAGE, "{\"nummer\":3}"))),
                (request, listener) -> {
                    listener.delta("Die Antwort.");
                    listener.completed("Die Antwort.");
                }));
        java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();
        Events events = run(port, List.of(), "Untersuche die HAR-Datei.", runs);

        assertThat(events.failed).as("kein Abbruch wegen der Kontextlänge").isNull();
        assertThat(port.requests).hasSize(5);
        List<AiChat.Message> rejected = port.requests.get(2).messages();
        List<AiChat.Message> retried = port.requests.get(3).messages();
        assertThat(retried).hasSameSizeAs(rejected);
        assertThat(result(retried, "c1")).as("das ältere Ergebnis geht nur als Verweis mit")
                .startsWith(ContextOverflow.REFERENCE).contains(READ_TOOL)
                .contains(ContextOverflow.READ_MESSAGE + " (nummer 3");
        assertThat(result(retried, "c2")).as("das neueste bleibt, solange es passt").isEqualTo(HAR);
        assertThat(result(port.requests.get(4).messages(), "m1")).as("das gehaltene Ergebnis kommt unverändert zurück")
                .contains("{\"url\":\"https://demo/a?b=c\",\"status\":200}");
        assertThat(runs).as("das Werkzeug lief nicht noch einmal").hasValue(2);
        assertThat(events.completed).startsWith("Die Antwort.").contains(ContextOverflow.NOTICE_HEAD)
                .contains("ca. 5.000 Tokens").contains("fasst 4.000, davon 500 für die Antwort")
                .contains("ging ein Werkzeugergebnis nur noch als Verweis mit")
                .contains("mindestens ca. 6.000 Tokens");
        assertThat(String.join("", events.deltas)).as("der Hinweis ist auch beim Streamen zu sehen")
                .contains(ContextOverflow.NOTICE_HEAD);
    }

    @Test
    void olderMessagesOfTheChatGoAsReferenceAndTheModelReadsThemBack() throws Exception {
        String earlierAnswer = "Frühere ausführliche Antwort. " + "Zeile mit Inhalt. ".repeat(400);
        List<ChatRecord.Message> history = List.of(
                ChatRecord.Message.user("Erste Frage", 1L),
                ChatRecord.Message.assistant(earlierAnswer, false, 2L, List.of()));
        ScriptedChat port = new ScriptedChat(List.of(
                (request, listener) -> listener.failed(rejected(6000)),
                (request, listener) -> {
                    assertThat(request.tools()).extracting(AiChat.Tool::name).contains(ContextOverflow.READ_MESSAGE);
                    listener.toolCalls("", List.of(new AiChat.ToolCall("m1", ContextOverflow.READ_MESSAGE,
                            "{\"nummer\":2}")));
                },
                (request, listener) -> listener.completed("Antwort mit Rückgriff.")));
        Events events = run(port, history, "Was stand in deiner letzten Antwort?");

        assertThat(events.failed).isNull();
        List<AiChat.Message> retried = port.requests.get(1).messages();
        assertThat(retried.get(2).text()).as("die lange frühere Antwort nur als Verweis")
                .startsWith(ContextOverflow.REFERENCE).contains("Nr. 2").contains(ContextOverflow.READ_MESSAGE);
        assertThat(retried.get(retried.size() - 1).text()).isEqualTo("Was stand in deiner letzten Antwort?");
        assertThat(result(port.requests.get(2).messages(), "m1")).contains("Frühere ausführliche Antwort.");
        assertThat(retried.get(1).text()).as("eine kurze Frage bleibt, ein Verweis wäre länger")
                .isEqualTo("Erste Frage");
        assertThat(events.completed).contains("ging eine frühere Nachricht nur noch als Verweis mit");
    }

    @Test
    void whenNothingIsLeftToOffloadTheTurnEndsWithTheNeededContextLength() throws Exception {
        ScriptedChat port = new ScriptedChat(List.of(
                (request, listener) -> listener.failed(rejected(9000)),
                (request, listener) -> listener.failed(rejected(8800))));
        // Eine eingefügte Riesenfrage; die Anfrage bleibt auch ohne sie zu groß (etwa wegen der Werkzeugbeschreibungen).
        Events events = run(port, List.of(), "Bitte prüfe diesen Text: " + "Wort ".repeat(3000));

        assertThat(port.requests).hasSize(2);
        assertThat(port.requests.get(1).messages().get(1).text()).as("zuletzt die Frage selbst als Verweis")
                .startsWith(ContextOverflow.REFERENCE);
        assertThat(events.failed).contains("Die Anfrage passt nicht in die Kontextlänge des Modells")
                .contains("die Frage selbst").contains("ca. 9.000 Tokens").contains("Technische Ursache")
                .contains("Status 400");
    }

    @Test
    void aServiceThatTruncatesSilentlyGetsNoRequestOverTheContextLength() throws Exception {
        silent = true;
        ScriptedChat port = new ScriptedChat(List.of((request, listener) -> {
            listener.delta("Die Antwort.");
            listener.completed("Die Antwort.");
        }));
        Events events = run(port, List.of(), "Bitte prüfe diesen Text: " + "Wort ".repeat(3000));

        assertThat(port.requests).as("ohne Ablehnung abzuwarten").hasSize(1);
        assertThat(port.requests.get(0).messages().get(1).text()).as("die zu lange Frage geht nur als Verweis mit")
                .startsWith(ContextOverflow.REFERENCE);
        assertThat(events.completed).startsWith("Die Antwort.").contains(ContextOverflow.NOTICE_HEAD);
    }

    @Test
    void whenEvenRulesAndToolsDoNotFitASilentlyTruncatingServiceGetsNothingAndTheUserSeesWhy() throws Exception {
        silent = true;
        budget = new ModelBudget(SMALLER_THAN_RULES_AND_TOOLS, ANSWER_OF_SMALL);
        ScriptedChat port = new ScriptedChat(List.of());
        Events events = run(port, List.of(), "Kurze Frage?");

        assertThat(port.requests).as("keine still gekürzte Anfrage").isEmpty();
        assertThat(events.failed).contains("Die Anfrage passt nicht in die Kontextlänge des Modells")
                .contains("Abhilfe: eine Kontextlänge von mindestens");
    }

    /** Ein Kontext, in den schon Systemnachricht und Werkzeugbeschreibung nicht passen. */
    private static final int SMALLER_THAN_RULES_AND_TOOLS = 40;
    private static final int ANSWER_OF_SMALL = 20;

    @Test
    void withoutToolsOlderMessagesStayAwayWithANotice() throws Exception {
        List<ChatRecord.Message> history = List.of(
                ChatRecord.Message.user("Erste Frage", 1L),
                ChatRecord.Message.assistant("Lange Antwort. ".repeat(500), false, 2L, List.of()));
        ScriptedChat port = new ScriptedChat(List.of(
                (request, listener) -> listener.failed(rejected(6000)),
                (request, listener) -> {
                    listener.delta("Ohne Werkzeuge.");
                    listener.completed("Ohne Werkzeuge.");
                }));
        Events events = new Events();
        new ChatTurn(TerminalMaskFixture.workspace(context), port, "modell", null, history, "Und jetzt?", null, null,
                events, Runnable::run).budget(BUDGET).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();

        assertThat(events.failed).isNull();
        assertThat(port.requests.get(1).messages().get(2).text()).startsWith(ContextOverflow.REFERENCE)
                .doesNotContain(ContextOverflow.READ_MESSAGE);
        assertThat(events.completed).startsWith("Ohne Werkzeuge.").contains("blieb eine frühere Nachricht weg.");
    }

    @Test
    void anAnswerWithoutDeltasStillStandsBeforeTheNotice() throws Exception {
        List<ChatRecord.Message> history = List.of(
                ChatRecord.Message.user("Erste Frage", 1L),
                ChatRecord.Message.assistant("Lange Antwort. ".repeat(500), false, 2L, List.of()));
        ScriptedChat port = new ScriptedChat(List.of(
                (request, listener) -> listener.failed(rejected(6000)),
                // Manche Dienste liefern den Text nur im Abschluss (RemoteAi: Inhalt ohne Deltas).
                (request, listener) -> listener.completed("Nur im Abschluss.")));
        Events events = new Events();
        new ChatTurn(TerminalMaskFixture.workspace(context), port, "modell", null, history, "Und jetzt?", null, null,
                events, Runnable::run).budget(BUDGET).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();

        assertThat(String.join("", events.deltas)).as("die Blase zeigt die Antwort, nicht nur den Hinweis")
                .startsWith("Nur im Abschluss.").contains(ContextOverflow.NOTICE_HEAD);
        assertThat(events.completed).startsWith("Nur im Abschluss.").contains(ContextOverflow.NOTICE_HEAD);
    }

    // ------------------------------------------------------------------ Hilfen

    private static final String READ_TOOL = "har_lesen";

    private static AiChat.ToolCall call(String id, String arguments) {
        return new AiChat.ToolCall(id, READ_TOOL, arguments);
    }

    private static AiChatException rejected(int promptTokens) {
        return new AiChatException(AiChatException.Kind.INVALID_REQUEST, 400, "HTTP 400: Die Anfrage überschreitet "
                + "die Kontextlänge des Modells `modell`: Der Prompt umfasst " + promptTokens + " Tokens und 500 "
                + "Tokens sind für die Antwort reserviert; zusammen überschreiten sie die Kontextlänge des Modells von "
                + "4000 Tokens.", null);
    }

    private Events run(ScriptedChat port, List<ChatRecord.Message> history, String question) throws Exception {
        return run(port, history, question, new java.util.concurrent.atomic.AtomicInteger());
    }

    private Events run(ScriptedChat port, List<ChatRecord.Message> history, String question,
                       java.util.concurrent.atomic.AtomicInteger runs) throws Exception {
        ChatToolset tools = new ChatToolset() {
            @Override
            public List<AiChat.Tool> definitions() {
                return List.of(new AiChat.Tool(READ_TOOL, "Liest einen Teil der HAR-Datei.",
                        "{\"type\":\"object\",\"properties\":{\"teil\":{\"type\":\"integer\"}}}"));
            }

            @Override
            public String run(AiChat.ToolCall call) {
                runs.incrementAndGet();
                return HAR;
            }

            @Override
            public String describe(AiChat.ToolCall call) {
                return "Liest die HAR-Datei";
            }
        };
        Events events = new Events();
        new ChatTurn(TerminalMaskFixture.workspace(context), port, "modell", null, history, question, null,
                "Test", events, Runnable::run).withToolset(tools, SYSTEM).budget(budget).truncatesSilently(silent)
                .start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
        return events;
    }

    private static String result(List<AiChat.Message> messages, String id) {
        return messages.stream().filter(m -> m.role() == AiChat.Role.TOOL && id.equals(m.toolCallId()))
                .map(AiChat.Message::text).findFirst().orElseThrow();
    }

    private static final class Events implements ChatTurn.Listener {

        final CountDownLatch done = new CountDownLatch(1);
        final List<String> deltas = new CopyOnWriteArrayList<>();
        volatile String completed;
        volatile String failed;

        @Override
        public void context(ChatKnowledge.Context context) {
        }

        @Override
        public void delta(String text) {
            deltas.add(text);
        }

        @Override
        public void completed(String text) {
            completed = text;
            done.countDown();
        }

        @Override
        public void failed(String message) {
            failed = message;
            done.countDown();
        }

        @Override
        public void cancelled(String partial) {
            done.countDown();
        }
    }
}
