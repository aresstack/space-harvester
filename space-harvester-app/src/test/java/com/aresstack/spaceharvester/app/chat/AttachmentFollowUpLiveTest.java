package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Echttest zu Angelos Fall vom 01.12.2026 (leere Antwort mit finish_reason=STOP bei einer Frage mit PowerPoint- und
 * Bildanhang, danach scheitert jede Nachfrage): Frage mit erfundener Broschüre (.pptx) und Bild über den
 * OpenAI-kompatiblen Weg, dann eine Nachfrage „?“ im selben Chat. Läuft nur mit
 * {@code -PchatLiveOpenAi=http://localhost:11434/v1 -PchatLiveModel=…}; in der CI übersprungen.
 */
@EnabledIfSystemProperty(named = "chat.live.openAi", matches = "https?://.+")
class AttachmentFollowUpLiveTest {

    @TempDir
    Path home;

    private AppContext context;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    @Test
    void aQuestionWithBrochureAndImageAndItsFollowUpBothGetAnAnswer() throws Exception {
        Workspace workspace = start();
        Path pptx = home.resolve("Broschuere_Nordlicht_v8.pptx");
        try (XMLSlideShow show = new XMLSlideShow(); OutputStream out = Files.newOutputStream(pptx)) {
            String[] lines = {"Die Plattform Nordlicht besteht aus den Umgebungen Alpha, Beta und Produktion.",
                    "Alpha läuft als einzelne Instanz im Labor und dient Entwicklertests.",
                    "Beta wird in der Fabrik mit zwei Knoten betrieben und spiegelt die Produktion.",
                    "Die Produktion verteilt sich auf vier Knoten in zwei Rechenzentren.",
                    "Betriebsmodell, Verantwortlichkeiten und Freigabeprozess der Versionen.",
                    "Die Broschüre beschreibt Version 8.0 des Werkzeugkastens für Fachverfahren."};
            for (int i = 0; i < Integer.getInteger("chat.live.slides", 60); i++) {
                XSLFSlide slide = show.createSlide();
                XSLFTextBox box = slide.createTextBox();
                box.setAnchor(new java.awt.Rectangle(40, 40, 600, 400));
                box.setText("Folie " + (i + 1) + "\n" + lines[i % lines.length] + "\n" + lines[(i + 3) % lines.length]);
            }
            show.write(out);
        }
        Path png = home.resolve("Labor und Fabrik Folie.png");
        BufferedImage image = new BufferedImage(320, 120, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 320, 120);
        g.setColor(Color.BLACK);
        g.drawString("Labor: Alpha (1 Instanz)   Fabrik: Beta (2 Knoten)", 10, 60);
        g.dispose();
        ImageIO.write(image, "png", png.toFile());
        List<Path> attached = List.of(pptx, png);
        String question = AttachmentChatTools.withMarks("Man sieht hier das alpha nur eine Instanz ist", attached);

        Events first = ask(workspace, List.of(), question, attached);
        assertThat(first.failed).as("erste Frage").isNull();
        // Angelos Befund: die Antwort samt beiden Anhängen erneut in einen neuen Chat geben.
        StringBuilder quoted = new StringBuilder();
        for (String line : first.completed.split("\\R", -1)) {
            quoted.append(line.isBlank() ? ">" : "> " + line).append('\n');
        }
        String again = AttachmentChatTools.withMarks(quoted + "\nMan sieht hier das alpha nur eine Instanz ist",
                attached);
        Events second = ask(workspace, List.of(), again, attached);
        List<ChatRecord.Message> history = new ArrayList<>();
        history.add(ChatRecord.Message.user(again, System.currentTimeMillis(), null, null,
                attached.stream().map(Path::toString).toList()));
        if (second.completed != null) {
            history.add(ChatRecord.Message.assistant(second.completed, false, System.currentTimeMillis()));
        }
        Events third = ask(workspace, history, "?", attached);
        assertThat(second.failed).as("Antwort samt Anhängen erneut").isNull();
        assertThat(third.failed).as("Nachfrage").isNull();
    }

    private Events ask(Workspace workspace, List<ChatRecord.Message> history, String question, List<Path> attached)
            throws Exception {
        Events events = new Events();
        AiChat port = new AiChat() {
            @Override
            public Task stream(Request request, Listener listener) {
                return workspace.aiChat().stream(request, listener);
            }
        };
        long started = System.nanoTime();
        new ChatTurn(workspace, port, model(), null, history, question, null, null, events, Runnable::run)
                .knowledgeByTools(null).attachments(new AttachmentChatTools(attached,
                        file -> "(Bildinhalt, abgelesen vom Vision-Modell test)\nLabor: Alpha (1 Instanz)   "
                                + "Fabrik: Beta (2 Knoten)")).start();
        assertThat(events.done.await(20, TimeUnit.MINUTES)).isTrue();
        System.out.println("[live] Frage: " + question + "\n[live] Aufrufe: "
                + events.calls + "\n[live] Gedanken: " + events.reasoning + "\n[live] Antwort: " + events.completed
                + "\n[live] Fehler: " + events.failed + "\n[live] " + (System.nanoTime() - started) / 1_000_000_000L
                + " s");
        return events;
    }

    private String model() {
        return System.getProperty("chat.live.model", "gpt-oss:20b");
    }

    private Workspace start() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("leer.md"), "# Leer\n\nNichts.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  ai:
                    provider: openai-compatible
                    base-url: %s
                    api-key: test
                    chat-model: %s
                    context-tokens: %s
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), System.getProperty("chat.live.openAi"), model(),
                System.getProperty("chat.live.context", "32768"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(60, TimeUnit.SECONDS)).isTrue();
        return context.runtime().workspace();
    }

    private static final class Events implements ChatTurn.Listener {
        final CountDownLatch done = new CountDownLatch(1);
        final List<String> calls = new CopyOnWriteArrayList<>();
        final StringBuffer reasoning = new StringBuffer();
        volatile String completed;
        volatile String failed;

        @Override
        public void toolStarted(String key, String name, String what) {
            calls.add(what);
        }

        @Override
        public void reasoning(String text) {
            reasoning.append(text);
        }

        @Override
        public void context(ChatKnowledge.Context context) {
        }

        @Override
        public void delta(String text) {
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
            failed = "abgebrochen";
            done.countDown();
        }
    }
}
