package com.aresstack.spaceharvester.app.ui.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.chat.ChatToolsAccess;
import com.aresstack.spaceharvester.app.runtime.AppRuntime;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.settings.AppSettings;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.query.KeywordSearch;
import com.aresstack.spaceharvester.application.reading.ReadingView;
import com.aresstack.spaceharvester.application.sync.SyncMode;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Angelo 02.12.2026: Eine Word-Datei aus einer Dateiquelle trug nach „Indexieren“ den grünen Haken, die Suchvorschau
 * zeigte aber nur „Diese Quelle hat keine Leseansicht“, und der Chat riet, die Datei zu indexieren. Mit einer echten
 * docx durch die laufende App: Die Vorschau zeigt den Text, der Chat liest ihn, und die Suche schickt ihn nicht mehr
 * zum Indexieren, wenn sie die Datei gefunden hat.
 */
class IndexedFileReadableTest {

    private static final String FILE = "Z90 Betriebshandbuch.docx";
    private static final String TEXT = "Wartungsfenster jeden Freitag ab 18 Uhr";

    @TempDir
    Path home;

    private static final PagePreview.Runner NOW = new PagePreview.Runner() {
        @Override
        public <T> void run(Callable<T> work, Consumer<T> onSuccess, Consumer<Throwable> onFailure) {
            try {
                onSuccess.accept(work.call());
            } catch (Exception e) {
                onFailure.accept(e);
            }
        }
    };

    @Test
    void anIndexedWordFileIsReadableInThePreviewAndInTheChat() throws Exception {
        Path folder = Files.createDirectories(home.resolve("ablage"));
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.createParagraph().createRun().setText(TEXT);
            document.write(out);
            Files.write(folder.resolve(FILE), out.toByteArray());
        }
        String pageId = Base64.getUrlEncoder().withoutPadding().encodeToString(FILE.getBytes(StandardCharsets.UTF_8));
        try (AppRuntime runtime = AppRuntime.start(settings(folder), new AppRuntime.SessionSecrets(), "test")) {
            Workspace workspace = runtime.workspace();
            JobStatus indexed = await(workspace, workspace.index("ablage", "ablage", pageId, SyncMode.CATALOG_ONLY));
            assertThat(indexed.state().terminal()).as(String.valueOf(indexed)).isTrue();
            assertThat(workspace.readingView("ablage", pageId, false).status())
                    .as("die Dateiquelle hat keine eigene Leseansicht").isEqualTo(ReadingView.Status.UNSUPPORTED);

            // Suchvorschau: der Text statt „keine Leseansicht“.
            SwingUtilities.invokeAndWait(() -> {
                PagePreview preview = new PagePreview(() -> runtime);
                preview.runner = NOW;
                preview.show("ablage", pageId);
                assertThat(preview.pane().shown()).isNotNull();
                assertThat(String.valueOf(preview.pane().shown().note())).doesNotContain("keine Leseansicht");
                assertThat(preview.pane().shown().html()).contains(TEXT);
            });

            // Chat: seite_lesen liefert den Text, und die gefundene Datei bekommt keinen Indexier-Hinweis.
            KeywordSearch.Results results = workspace.keywordSearch(new KeywordSearch.Query("Wartungsfenster",
                    "ablage", Set.of(), Set.of()), null, 10);
            assertThat(results.ranked()).extracting(KeywordSearch.Hit::pageId).contains(pageId);
            assertThat(ChatToolsAccess.read(workspace, "ablage", pageId)).contains(TEXT);
            assertThat(ChatToolsAccess.localOnlyNote(workspace, results)).isNull();
            // Ohne Treffer bleibt der Hinweis, dass nur Indexiertes durchsucht wurde (Angelo 27.11.2026).
            KeywordSearch.Results none = workspace.keywordSearch(new KeywordSearch.Query("Gartenzwerg", "ablage",
                    Set.of(), Set.of()), null, 10);
            assertThat(none.ranked()).isEmpty();
            assertThat(ChatToolsAccess.localOnlyNote(workspace, none)).contains("zuerst indexieren");
        }
    }

    private AppSettings settings(Path folder) throws Exception {
        Path config = home.resolve("space-harvester-app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: ablage
                      type: files
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), folder));
        AppSettings settings = new AppSettingsLoader(new Placeholders(Map.<String, String>of()::get), home)
                .load(config);
        assertThat(settings.problems()).isEmpty();
        return settings;
    }

    private static JobStatus await(Workspace workspace, JobStatus started) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        JobStatus status = started;
        while (!status.state().terminal() && Instant.now().isBefore(deadline)) {
            Thread.sleep(50);
            status = workspace.job(started.id());
        }
        return status;
    }
}
