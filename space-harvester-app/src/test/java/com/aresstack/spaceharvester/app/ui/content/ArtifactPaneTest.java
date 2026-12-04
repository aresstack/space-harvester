package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.chat.ChatStore;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Die Podcast-Ansicht des Artefakts an jedem Ort (ADR 0056 Schritt 4): Die Artefakt-Ansicht außerhalb der Leseansicht
 * hat dieselbe Podcast-Ansicht wie die Leseansicht; eine Grafik hat keine, und wer gerade den Podcast sah, landet beim
 * Wechsel auf eine Grafik in der Leseansicht.
 */
class ArtifactPaneTest {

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
    void thePodcastViewIsOfferedForDocumentsAndHiddenForGraphics() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        ChatArtifactStore store = new ChatArtifactStore(new ChatStore(() -> home.resolve("chats")));
        store.projects(id -> home.resolve("projekte").resolve(id).resolve("artefakte"));
        String chat = store.projectChat("garten");
        ChatArtifact document = store.createDocument(null, chat, "Gartenfibel", "# Gartenfibel\n\nHumus.",
                ChatArtifact.Origin.AI);
        ChatArtifact graphic = store.createGraphic(null, chat, "Beetplan",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"4\" height=\"4\"/></svg>",
                ChatArtifact.Origin.AI);

        ArtifactPane[] pane = new ArtifactPane[1];
        SwingUtilities.invokeAndWait(() -> {
            pane[0] = new ArtifactPane(store, status -> { }, () -> null, new ArtifactPodcast(context));
            pane[0].show("garten", document.id());
            pane[0].view(ArtifactPane.PODCAST);
        });
        SwingUtilities.invokeAndWait(() -> {
            assertThat(pane[0].view()).isEqualTo(ArtifactPane.PODCAST);
            assertThat(pane[0].podcast().view().isVisible()).isTrue();
            assertThat(pane[0].podcast().foot().isVisible()).as("Abschrift und Steuerung neben dem Umschalter")
                    .isTrue();
            assertThat(pane[0].page().footBar().isVisible()).as("die Leiste der Leseansicht ruht").isFalse();
            assertThat(((javax.swing.JPanel) pane[0].footBar()).getComponents())
                    .contains(pane[0].podcast().foot(), pane[0].page().footBar());
        });

        SwingUtilities.invokeAndWait(() -> pane[0].show("garten", graphic.id()));
        SwingUtilities.invokeAndWait(() -> {
            assertThat(((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) pane[0].toggle())
                    .button(ArtifactPane.PODCAST).isVisible()).as("eine Grafik hat keinen Podcast").isFalse();
            assertThat(pane[0].view()).isEqualTo(ArtifactPane.READING);
            assertThat(pane[0].podcast().foot().isVisible()).isFalse();
        });

        SwingUtilities.invokeAndWait(() -> pane[0].show("garten", document.id()));
        SwingUtilities.invokeAndWait(() -> assertThat(((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle)
                pane[0].toggle()).button(ArtifactPane.PODCAST).isVisible()).isTrue());
    }

    @Test
    void withoutTheAppThereIsNoPodcastView() throws Exception {
        ChatArtifactStore store = new ChatArtifactStore(new ChatStore(() -> home.resolve("chats")));
        ArtifactPane[] pane = new ArtifactPane[1];
        SwingUtilities.invokeAndWait(() -> pane[0] = new ArtifactPane(store, status -> { }, () -> null));
        assertThat(pane[0].podcast()).isNull();
        assertThat(((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) pane[0].toggle()).names())
                .containsExactly(ArtifactPane.READING, ArtifactPane.ATTACHMENTS, ArtifactPane.INFO);
    }
}
