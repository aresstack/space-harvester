package com.aresstack.spaceharvester.app.ui.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/**
 * Die Vorschau unter den Treffern spart Platz (Angelo 30.11.2026): keine eigene Titelzeile über der Seite, und die
 * leere Zeile über dem Text nimmt keinen Raum ein.
 */
class PagePreviewTest {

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
    void showsOnlyThePageWithoutTitleRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PagePreview preview = new PagePreview((sourceId, pageId) -> {
                throw new IllegalStateException("nicht erreichbar");
            });
            preview.runner = NOW;
            // Nur die Leseansicht, nichts darüber.
            assertThat(preview.getComponents()).containsExactly(preview.pane());
            assertThat(preview.pane().hintShown()).isTrue();
            assertThat(preview.shownKey()).isNull();

            preview.show("wiki", "42");
            assertThat(preview.pane().hint()).startsWith(PagePreview.FAILED);
            assertThat(preview.pane().hintShown()).isTrue();

            // Ohne Hinweis steht die Seite direkt am Trenner.
            preview.pane().clear(" ");
            assertThat(preview.pane().hintShown()).isFalse();
        });
    }
}
