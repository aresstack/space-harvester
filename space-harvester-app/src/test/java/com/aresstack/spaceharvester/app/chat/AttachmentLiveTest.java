package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Echttest der Dateianhänge als Referenz (Angelo 30.11.2026) gegen einen Ollama-Server: Eine Excel-Datei mit 3000
 * Zeilen hängt am Chat, in der Frage steht nur ihr Name. Das Modell liest sie mit {@value AttachmentChatTools#READ}
 * bzw. {@value AttachmentChatTools#SEARCH} und nennt einen Wert aus der letzten Zeile, ohne „Schreiben“. Läuft nur
 * mit {@code -PchatLiveOllama=http://localhost:11434}; in der CI übersprungen.
 */
@EnabledIfSystemProperty(named = "chat.live.ollama", matches = "https?://.+")
class AttachmentLiveTest {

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
    void theModelReadsTheWholeExcelAttachmentByTool() throws Exception {
        Workspace workspace = start();
        Path xlsx = home.resolve("lagerbestand.xlsx");
        try (XSSFWorkbook book = new XSSFWorkbook(); OutputStream out = Files.newOutputStream(xlsx)) {
            Sheet sheet = book.createSheet("Lager");
            Row head = sheet.createRow(0);
            head.createCell(0).setCellValue("Artikel");
            head.createCell(1).setCellValue("Bestand");
            for (int i = 1; i <= 3000; i++) {
                Row row = sheet.createRow(i);
                row.createCell(0).setCellValue("Artikel " + i);
                row.createCell(1).setCellValue(i == 2987 ? 4711 : i % 97);
            }
            book.write(out);
        }
        List<String> calls = new CopyOnWriteArrayList<>();
        Events events = new Events(calls);
        AiChat port = new AiChat() {
            @Override
            public Task stream(Request request, Listener listener) {
                return workspace.aiChat().stream(request, listener);
            }
        };
        String question = AttachmentChatTools.withMarks("Welchen Bestand hat Artikel 2987 in der angehängten "
                + "Excel-Datei? Antworte nur mit der Zahl.", List.of(xlsx));
        long started = System.nanoTime();
        new ChatTurn(workspace, port, model(), null, List.of(), question, null, null, events, Runnable::run)
                .knowledgeByTools(null).attachments(new AttachmentChatTools(List.of(xlsx), null)).start();
        assertThat(events.done.await(15, TimeUnit.MINUTES)).isTrue();
        System.out.println("[live] Aufrufe: " + calls + "\n[live] Antwort: " + events.completed + "\n[live] "
                + (System.nanoTime() - started) / 1_000_000_000L + " s");
        assertThat(events.failed).isNull();
        assertThat(calls).containsAnyOf(AttachmentChatTools.READ, AttachmentChatTools.SEARCH);
        assertThat(events.completed).contains("4711").doesNotContain("Schreiben");
    }

    private String model() {
        return System.getProperty("chat.live.model", "gemma4:12b");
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
                    provider: ollama
                    base-url: %s
                    chat-model: %s
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), System.getProperty("chat.live.ollama"), model(), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(60, TimeUnit.SECONDS)).isTrue();
        return context.runtime().workspace();
    }

    private static final class Events implements ChatTurn.Listener {
        final CountDownLatch done = new CountDownLatch(1);
        final List<String> calls;

        Events(List<String> calls) {
            this.calls = calls;
        }

        @Override
        public void toolStarted(String key, String name, String what) {
            calls.add(name);
        }
        volatile String completed;
        volatile String failed;

        @Override
        public void context(ChatKnowledge.Context context) {
        }

        @Override
        public void using(String what) {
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
            System.out.println("[live] Fehler: " + message);
            done.countDown();
        }

        @Override
        public void cancelled(String partial) {
            failed = "abgebrochen";
            done.countDown();
        }
    }
}
