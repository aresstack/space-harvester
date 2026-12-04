package com.aresstack.spaceharvester.app.ui.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel;
import com.aresstack.enterpriseai.ui.comic.bubble.BubbleMessageRow;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import com.aresstack.spaceharvester.app.ui.markdown.AssistantMarkdownMessage;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.aresstack.spaceharvester.app.chat.ChatRecord;
import java.awt.Component;
import java.awt.Container;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.swing.JButton;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Angelo 30.11.2026: „Der Chat antwortet einfach nicht … ohne irgendeine Meldung.“ Jede Frage endet sichtbar in genau
 * einem Endzustand: Antwort, Fehler mit Ursache oder „Abgebrochen“, nie als leere Fläche oder ohne Antwortblase. Wie
 * bei Angelo: nichts gewählt, interne Suche an, Websuche aus. Das Modell ist ein erfundener lokaler Dienst, der jede
 * Art von Ende liefert, die ein echter Dienst oder Proxy liefern kann.
 */
class ChatEndStateTest {

    @TempDir
    Path home;

    private AppContext context;
    private HttpServer model;

    /** Pause vor dem ersten neuen Versuch, für die Dauer des Tests kurz. */
    private final long backoffBefore = com.aresstack.spaceharvester.ai.ModelRetry.defaultBackoffMillis;

    @org.junit.jupiter.api.BeforeEach
    void quickRetries() {
        com.aresstack.spaceharvester.ai.ModelRetry.defaultBackoffMillis = 10;
    }

    @AfterEach
    void shutdown() {
        com.aresstack.spaceharvester.ai.ModelRetry.defaultBackoffMillis = backoffBefore;
        if (context != null) {
            context.shutdown();
        }
        if (model != null) {
            model.stop(0);
        }
    }

    /** Was der Dienst auf die n-te Anfrage tut. */
    private interface Behavior {
        void answer(HttpExchange exchange, int call) throws IOException;
    }

    @Test
    void aNormalAnswerIsShown() throws Exception {
        assertEndsVisibly(stream(content("Die Antwort.")), "Die Antwort.");
    }

    /**
     * Die Antwort hängt nicht am Platzen der gelben Blase: Das Platzen läuft über Swing-Timer, und stehen die (Angelo
     * 30.11.2026: auch der Beenden-Knopf reagierte nicht mehr), blieb die fertige Antwort unsichtbar hinter einer leeren
     * Fläche. Sobald der Zug endet, steht die Antwort da. Auch die Zeile der Blase wartet nicht auf das Platzen (Angelo
     * 30.11.2026, Bild: große weiße Fläche zwischen Gedankenzeile und Antwort): Mit dem Ende des Zugs ist sie weg, ob die
     * Animation zu Ende lief oder nicht.
     */
    @Test
    void theAnswerIsShownAtTheEndWithoutWaitingForTheBurstAnimation() throws Exception {
        ChatPanel panel = start((exchange, call) -> {
            if (call == 0) {
                sse(exchange, toolCall("wissensquellen_durchsuchen", "{\\\"text\\\":\\\"Giraffe\\\"}"),
                        "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}");
            } else {
                sse(exchange, content("Sofort da."));
            }
        });
        String[] shown = {null};
        await(() -> onEdt(() -> {
            if (!ChatPanel.SEND.equals(panel.sendButton().getText())) {
                return false;
            }
            List<Component> rows = panel.transcriptRows();
            assertThat(rows.stream().noneMatch(row -> thought(row) != null))
                    .as("keine leere Blase zwischen Frage und Antwort").isTrue();
            Component last = rows.get(rows.size() - 1);
            assertThat(last).isInstanceOf(AssistantMarkdownMessage.class);
            shown[0] = ((AssistantMarkdownMessage) last).view().getMarkdown();
            return true;
        }));
        assertThat(shown[0]).isEqualTo("Sofort da.");
    }

    /**
     * Was das Modell wirklich denkt (delta.reasoning_content), steht in der Gedankenzeile, nie in der Antwort; die
     * Zeile bleibt nach der Antwort aufklappbar stehen und schimmert nicht mehr (Angelo 30.11.2026).
     */
    @Test
    void theModelsOwnThoughtsGoToTheThoughtLineNeverIntoTheAnswer() throws Exception {
        ChatPanel panel = start(stream("{\"choices\":[{\"delta\":{\"reasoning_content\":\"Der Nutzer fragt nach "
                + "der Giraffe.\"}}]}", content("Akazienblätter.")));
        awaitEnd(panel);
        assertVisibleAnswer(panel, "Akazienblätter.");
        String[] thought = {null, null};
        SwingUtilities.invokeAndWait(() -> {
            for (Component row : panel.transcriptRows()) {
                if (row instanceof ThoughtLine line) {
                    thought[0] = line.text();
                }
            }
            List<Component> rows = panel.transcriptRows();
            thought[1] = ((AssistantMarkdownMessage) rows.get(rows.size() - 1)).view().getMarkdown();
        });
        assertThat(thought[0]).isEqualTo("Der Nutzer fragt nach der Giraffe.");
        assertThat(thought[1]).doesNotContain("Der Nutzer fragt");
    }

    @Test
    void anAnswerAfterTheInternalSearchIsShown() throws Exception {
        assertEndsVisibly((exchange, call) -> {
            if (call == 0) {
                sse(exchange, toolCall("wissensquellen_durchsuchen", "{\\\"text\\\":\\\"Giraffe\\\"}"),
                        "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}");
            } else {
                sse(exchange, content("Nach der Suche."));
            }
        }, "Nach der Suche.");
    }

    /**
     * Angelo 03.12.2026: „Da steht nur Fehler. Ohne irgendwelche Details“, erst beim Kopieren kam die Ursache. Eine
     * abgelehnte Anfrage nach einer Werkzeugrunde zeigt ihre Ursache sichtbar in der Antwort, nicht nur das rote
     * „Fehler“ darunter.
     */
    @Test
    void aRejectedRequestAfterAToolRoundShowsItsReasonInTheAnswer() throws Exception {
        ChatPanel panel = start((exchange, call) -> {
            if (call == 0) {
                sse(exchange, toolCall("wissensquellen_durchsuchen", "{\\\"text\\\":\\\"Giraffe\\\"}"),
                        "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}");
            } else {
                rejectWith(exchange, "{\"error\":{\"message\":\"Parameter temperature ist ungültig\"}}");
            }
        });
        awaitEnd(panel);
        assertVisibleAnswer(panel, "Parameter temperature ist ungültig");
        assertRendered(panel, "Parameter temperature ist ungültig");
    }

    /**
     * Angelo 03.12.2026: HTTP 400 wegen der Kontextlänge. Der Chat bricht nicht ab: Die lange frühere Antwort geht nur
     * noch als Verweis mit (das Modell kann sie mit nachricht_lesen holen), die Antwort kommt und sagt, welche
     * Kontextlänge nötig wäre.
     */
    @Test
    void aRejectionForTheContextLengthEndsWithAnAnswerAndANotice() throws Exception {
        List<String> bodies = new java.util.concurrent.CopyOnWriteArrayList<>();
        ChatPanel panel = start((exchange, call) -> {
            if (call == 0) {
                sse(exchange, content("Lange frühere Antwort. " + "Die Giraffe frisst Blätter. ".repeat(200)));
            } else if (call == 1) {
                rejectWith(exchange, "{\"error\":{\"message\":\"Die Anfrage überschreitet die Kontextlänge des "
                        + "Modells `test-chat`: Der Prompt umfasst 150000 Tokens und 8192 Tokens sind für die Antwort "
                        + "reserviert; zusammen überschreiten sie die Kontextlänge des Modells von 128000 Tokens.\","
                        + "\"code\":\"context_length_exceeded\"}}");
            } else {
                sse(exchange, content("Akazienblätter."));
            }
        }, bodies);
        awaitEnd(panel);
        SwingUtilities.invokeAndWait(() -> {
            ((JTextComponent) panel.editor()).setText("Und was trinkt sie?");
            panel.send();
        });
        awaitEnd(panel);
        assertVisibleAnswer(panel, "Akazienblätter.");
        assertVisibleAnswer(panel, "Hinweis zur Kontextlänge");
        assertVisibleAnswer(panel, "150.000 Tokens");
        assertRendered(panel, "Akazienblätter.");
        assertThat(bodies).hasSize(3);
        assertThat(bodies.get(2)).as("die lange frühere Antwort geht nur noch als Verweis mit")
                .contains("ausgelagert").contains("nachricht_lesen").doesNotContain("Die Giraffe frisst Blätter.");
        SwingUtilities.invokeAndWait(() -> assertThat(panel.chat().messages().get(3).text())
                .startsWith("Akazienblätter.").contains("Hinweis zur Kontextlänge"));
    }

    private static void rejectWith(HttpExchange exchange, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(400, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    /**
     * Die letzte Antwort ist nach dem Layout wirklich zu sehen: Ihr Text hat Höhe und steht in einer gerenderten
     * Textkomponente, nicht nur im Markdown dahinter.
     */
    private static void assertRendered(ChatPanel panel, String expected) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSize(460, 760);
            // Ohne Fenster (headless) legt validate() nichts aus; wie in ChatPanelTest jede Ebene selbst auslegen.
            layoutAll(panel);
            layoutAll(panel);
            List<Component> rows = panel.transcriptRows();
            AssistantMarkdownMessage last = (AssistantMarkdownMessage) rows.get(rows.size() - 1);
            assertThat(last.getHeight()).as("die Antwort hat Höhe").isPositive();
            assertThat(last.view().getHeight()).as("der Text der Antwort hat Höhe, nicht nur die Fußzeile")
                    .isPositive();
            StringBuilder rendered = new StringBuilder();
            collectText(last.view(), rendered);
            assertThat(rendered.toString()).as("gerenderter Text").contains(expected);
        });
    }

    private static void layoutAll(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container inner) {
                layoutAll(inner);
            }
        }
    }

    private static void collectText(Container root, StringBuilder into) {
        for (Component child : root.getComponents()) {
            if (child instanceof JTextComponent text) {
                into.append(text.getText()).append('\n');
            } else if (child instanceof javax.swing.JLabel label && label.getText() != null) {
                into.append(label.getText()).append('\n');
            }
            if (child instanceof Container inner) {
                collectText(inner, into);
            }
        }
    }

    /** Antwort des Dienstes, sobald er wieder erreichbar ist. */
    private static final String AFTER_RETRY = "Antwort nach neuem Versuch.";

    /**
     * Angelo 30.11./02.12.2026: Vorübergehende Fehler (5xx, abgerissener Strom, keine Verbindung) beenden die Antwort
     * nicht, sondern dieselbe Anfrage kommt mit wachsender Pause neu; die Antwort des nächsten Versuchs steht da.
     */
    private static Behavior failingOnce(Behavior failure) {
        return (exchange, call) -> {
            if (call == 0) {
                failure.answer(exchange, call);
            } else {
                stream(content(AFTER_RETRY)).answer(exchange, call);
            }
        };
    }

    @Test
    void aServiceErrorIsAskedAgainAndTheNextAnswerIsShown() throws Exception {
        assertEndsVisibly(failingOnce((exchange, call) -> {
            byte[] body = "{\"error\":{\"message\":\"Bad gateway vom Proxy\",\"code\":\"proxy\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(502, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }), AFTER_RETRY);
    }

    @Test
    void aStreamThatBreaksOffWithoutAnyTextIsAskedAgain() throws Exception {
        assertEndsVisibly(failingOnce((exchange, call) -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().flush();
            exchange.close();
        }), AFTER_RETRY);
    }

    @Test
    void aStreamThatEndsWithoutFinishOrDoneStartsAgainWithoutTheHalfAnswer() throws Exception {
        ChatPanel panel = start(failingOnce((exchange, call) -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(("data: {\"choices\":[{\"delta\":{\"content\":\"Halb\"}}]}\n\n")
                        .getBytes(StandardCharsets.UTF_8));
            }
        }));
        awaitEnd(panel);
        assertVisibleAnswer(panel, AFTER_RETRY);
        SwingUtilities.invokeAndWait(() -> {
            List<Component> rows = panel.transcriptRows();
            assertThat(((AssistantMarkdownMessage) rows.get(rows.size() - 1)).view().getMarkdown())
                    .doesNotContain("Halb");
        });
    }

    @Test
    void aStreamWithOnlyAnEmptyAnswerEndsVisibly() throws Exception {
        assertEndsVisibly(stream(), null);
    }

    @Test
    void aBrokenConnectionAfterTheInternalSearchIsAskedAgain() throws Exception {
        assertEndsVisibly((exchange, call) -> {
            if (call == 0) {
                sse(exchange, toolCall("wissensquellen_durchsuchen", "{\\\"text\\\":\\\"Giraffe\\\"}"),
                        "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}");
            } else if (call == 1) {
                exchange.close();
            } else {
                stream(content(AFTER_RETRY)).answer(exchange, call);
            }
        }, AFTER_RETRY);
    }

    @Test
    void anUnreachableServiceShowsWhenItTriesAgainAndStopEndsIt() throws Exception {
        // Lange Pause: Der Hinweis bleibt stehen, bis Stopp ihn beendet.
        com.aresstack.spaceharvester.ai.ModelRetry.defaultBackoffMillis = 60_000;
        ChatPanel panel = start(null);
        await(() -> onEdt(() -> panel.transcriptRows().stream()
                .filter(row -> row instanceof AssistantMarkdownMessage)
                .map(row -> ((AssistantMarkdownMessage) row).view().getMarkdown())
                .anyMatch(text -> text.contains("neuer Versuch in") && text.contains("ConnectException"))));
        SwingUtilities.invokeAndWait(() -> assertThat(panel.sendButton().getText()).isEqualTo(ChatPanel.STOP));
        SwingUtilities.invokeAndWait(panel::send); // derselbe Knopf: Stopp
        awaitEnd(panel);
        assertVisibleAnswer(panel, ChatPanel.CANCELLED);
    }

    @Test
    void stoppingShowsCancelled() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ChatPanel panel = start((exchange, call) -> {
            asked.countDown();
            try {
                release.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        assertThat(asked.await(60, TimeUnit.SECONDS)).isTrue();
        SwingUtilities.invokeAndWait(panel::send); // derselbe Knopf: Stopp
        try {
            awaitEnd(panel);
            assertVisibleAnswer(panel, ChatPanel.CANCELLED);
        } finally {
            release.countDown();
        }
    }

    /**
     * „Erneut versuchen“ (Angelo 02.12.2026, wie in ChatGPT) an einer Fehlermeldung: Dieselbe Frage geht noch einmal
     * hinaus, die neue Antwort ersetzt die Fehlermeldung an derselben Stelle; die Frage steht nur einmal da und der
     * Entwurf im Eingabefeld bleibt.
     */
    @Test
    void retryReplacesAFailedAnswerInPlace() throws Exception {
        ChatPanel panel = start((exchange, call) -> {
            if (call == 0) {
                // Ein Fehler, der nicht von selbst wiederholt wird (vorübergehende wie 502 wiederholt der Chat selbst).
                byte[] body = "{\"error\":{\"message\":\"Schlüssel abgelehnt\"}}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(401, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            } else {
                sse(exchange, content("Zweiter Anlauf."));
            }
        });
        awaitEnd(panel);
        assertVisibleAnswer(panel, "401");
        SwingUtilities.invokeAndWait(() -> {
            ((JTextComponent) panel.editor()).setText("Entwurf");
            List<Component> rows = panel.messageRows();
            menuItem(panel.messageMenu(rows.get(rows.size() - 1)), ChatPanel.RETRY).doClick();
        });
        awaitEnd(panel);
        assertVisibleAnswer(panel, "Zweiter Anlauf.");
        SwingUtilities.invokeAndWait(() -> {
            assertThat(panel.chat().messages()).extracting(ChatRecord.Message::text)
                    .containsExactly("Was frisst die Giraffe?", "Zweiter Anlauf.");
            assertThat(panel.messageRows()).hasSize(2);
            assertThat(((JTextComponent) panel.editor()).getText()).isEqualTo("Entwurf");
        });
    }

    /**
     * „Bearbeiten“ an einer früheren Frage (Angelo 02.12.2026): Der geänderte Text geht neu hinaus; die Frage und alles
     * danach fallen weg, die neue Antwort steht an ihrer Stelle.
     */
    @Test
    void editingAnEarlierQuestionDiscardsEverythingFromThere() throws Exception {
        ChatPanel panel = start((exchange, call) -> sse(exchange, content("Antwort " + call + ".")));
        awaitEnd(panel);
        SwingUtilities.invokeAndWait(() -> {
            ((JTextComponent) panel.editor()).setText("Und der Elefant?");
            panel.send();
        });
        awaitEnd(panel);
        SwingUtilities.invokeAndWait(() -> {
            assertThat(panel.chat().messages()).hasSize(4);
            JPopupMenu menu = panel.messageMenu(panel.messageRows().get(0));
            assertThat(menu.getComponent(0)).extracting(item -> ((JMenuItem) item).getText())
                    .isEqualTo(ChatPanel.EDIT_MESSAGE);
            menuItem(menu, ChatPanel.EDIT_MESSAGE).doClick();
            JTextArea field = find(panel, JTextArea.class, "transcript.editMessage");
            assertThat(field.getText()).isEqualTo("Was frisst die Giraffe?");
            field.setText("Was frisst das Zebra?");
            find(panel, JButton.class, "transcript.editSend").doClick();
        });
        awaitEnd(panel);
        assertVisibleAnswer(panel, "Antwort 2.");
        SwingUtilities.invokeAndWait(() -> {
            assertThat(panel.chat().messages()).extracting(ChatRecord.Message::text)
                    .containsExactly("Was frisst das Zebra?", "Antwort 2.");
            assertThat(panel.messageRows()).hasSize(2);
        });
    }

    private static JMenuItem menuItem(JPopupMenu menu, String text) {
        for (Component item : menu.getComponents()) {
            if (item instanceof JMenuItem entry && text.equals(entry.getText())) {
                assertThat(entry.isEnabled()).as(text).isTrue();
                return entry;
            }
        }
        throw new AssertionError(text);
    }

    private static <T extends Component> T find(Container root, Class<T> type, String name) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child) && name.equals(child.getName())) {
                return type.cast(child);
            }
            if (child instanceof Container inner) {
                try {
                    return find(inner, type, name);
                } catch (AssertionError notHere) {
                    // weiter suchen
                }
            }
        }
        throw new AssertionError(name);
    }

    private void assertEndsVisibly(Behavior behavior, String expected) throws Exception {
        ChatPanel panel = start(behavior);
        awaitEnd(panel);
        assertVisibleAnswer(panel, expected);
    }

    /** Wartet, bis der Knopf wieder „Senden“ zeigt und die gelbe Blase geplatzt und weg ist. */
    private static void awaitEnd(ChatPanel panel) throws Exception {
        await(() -> onEdt(() -> ChatPanel.SEND.equals(panel.sendButton().getText())
                && panel.transcriptRows().stream().noneMatch(row -> thought(row) != null)));
    }

    private static void assertVisibleAnswer(ChatPanel panel, String expected) throws Exception {
        String[] shown = new String[1];
        SwingUtilities.invokeAndWait(() -> {
            List<Component> rows = panel.transcriptRows();
            Component last = rows.get(rows.size() - 1);
            assertThat(last).as("die letzte Zeile ist die Antwort, keine leere Fläche: %s", rows)
                    .isInstanceOf(AssistantMarkdownMessage.class);
            assertThat(last.isVisible()).isTrue();
            assertThat(rows.stream().noneMatch(row -> row instanceof ThoughtLine line && line.thinking()))
                    .as("am Ende schimmert nichts mehr").isTrue();
            shown[0] = ((AssistantMarkdownMessage) last).view().getMarkdown();
        });
        assertThat(shown[0]).as("die Antwortblase sagt etwas").isNotBlank().isNotEqualTo("…");
        if (expected != null) {
            assertThat(shown[0]).contains(expected);
        }
    }

    private ChatPanel start(Behavior behavior) throws Exception {
        return start(behavior, null);
    }

    /** Wie oben; {@code bodies} sammelt die Anfragen an den Dienst in ihrer Reihenfolge. */
    private ChatPanel start(Behavior behavior, List<String> bodies) throws Exception {
        Path files = Files.createDirectories(home.resolve("zoo"));
        Files.writeString(files.resolve("giraffe.md"), "# Giraffe\n\nDie Giraffe frisst Akazienblätter.\n");
        int port;
        if (behavior == null) {
            // Ein Port, an dem niemand lauscht: Verbindung abgelehnt.
            try (java.net.ServerSocket probe = new java.net.ServerSocket(0)) {
                port = probe.getLocalPort();
            }
        } else {
            AtomicInteger calls = new AtomicInteger();
            model = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            model.createContext("/v1/chat/completions", exchange -> {
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (bodies != null) {
                    bodies.add(request);
                }
                behavior.answer(exchange, calls.getAndIncrement());
            });
            model.createContext("/", exchange -> {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            });
            model.setExecutor(Executors.newCachedThreadPool());
            model.start();
            port = model.getAddress().getPort();
        }
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  ai:
                    base-url: http://127.0.0.1:%d/v1
                    chat-model: test-chat
                    responses-api: false
                    external-processing-sources:
                      - zoo
                  sources:
                    - id: zoo
                      type: files
                      title: Zoo
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), port, files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();

        ChatPanel[] panel = new ChatPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new ChatPanel(context);
            panel[0].setSize(460, 760);
            panel[0].appSearch(true);
        });
        await(() -> onEdt(() -> panel[0].sendButton().isEnabled()));
        SwingUtilities.invokeAndWait(() -> {
            ((JTextComponent) panel[0].editor()).setText("Was frisst die Giraffe?");
            panel[0].send();
            // Sofort nach dem Senden arbeitet der Chat sichtbar: schimmernde Gedankenzeile und Stopp-Knopf; die gelbe
            // Blase gehört nur Werkzeugaufrufen (Angelo 30.11.2026).
            assertThat(panel[0].sendButton().getText()).isEqualTo(ChatPanel.STOP);
            assertThat(panel[0].transcriptRows().stream().anyMatch(row -> row instanceof ThoughtLine line
                    && line.thinking())).as("Arbeitsanzeige gleich nach dem Senden").isTrue();
            assertThat(panel[0].transcriptRows().stream().noneMatch(row -> thought(row) != null))
                    .as("ohne Werkzeugaufruf keine gelbe Blase").isTrue();
        });
        return panel[0];
    }

    private static Behavior stream(String... chunks) {
        return (exchange, call) -> {
            String[] all = java.util.Arrays.copyOf(chunks, chunks.length + 1);
            all[chunks.length] = "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}";
            sse(exchange, all);
        };
    }

    private static String content(String text) {
        return "{\"choices\":[{\"delta\":{\"content\":\"" + text + "\"}}]}";
    }

    private static String toolCall(String name, String args) {
        return "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"" + name
                + "\",\"arguments\":\"" + args + "\"}}]},\"finish_reason\":null}]}";
    }

    private static void sse(HttpExchange exchange, String... chunks) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            for (String chunk : chunks) {
                out.write(("data: " + chunk + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static AgentActivityBubblePanel thought(Component row) {
        if (row instanceof BubbleMessageRow message) {
            for (Component child : message.getComponents()) {
                if (child instanceof AgentActivityBubblePanel bubble) {
                    return bubble;
                }
            }
        }
        return null;
    }

    private static boolean onEdt(Supplier<Boolean> probe) throws Exception {
        boolean[] result = new boolean[1];
        SwingUtilities.invokeAndWait(() -> result[0] = probe.get());
        return result[0];
    }

    private interface Probe {
        boolean test() throws Exception;
    }

    private static void await(Probe probe) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!probe.test()) {
            assertThat(System.nanoTime()).as("kein Endzustand").isLessThan(until);
            Thread.sleep(50);
        }
    }
}
