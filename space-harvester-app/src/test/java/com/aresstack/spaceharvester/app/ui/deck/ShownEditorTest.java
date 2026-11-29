package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.deck.editor.EditorSession;
import com.aresstack.spaceharvester.deck.editor.EditorSessions;
import com.aresstack.spaceharvester.deck.editor.local.LocalVersionHistory;
import com.aresstack.spaceharvester.deck.files.local.LocalDocumentStore;
import java.awt.CardLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShownEditorTest {

    @Test
    void theEditorStaysWhenSomethingOutsideTheDeckHidesIt(@TempDir Path root) throws Exception {
        Path file = Files.writeString(root.resolve("RABATT.NSP"), "WRITE 'X'\nEND\n");
        EditorSessions sessions = new EditorSessions(Runnable::run, new LocalVersionHistory(root.resolve("verlauf")));
        EditorSession session = sessions.open(new LocalDocumentStore(), file.toString(), "RABATT.NSP");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                // Außen: die linke Seite der Chat-Teilung; darin das Deck mit zwei Bereichen als Karten.
                JPanel outside = new JPanel();
                CardLayout areas = new CardLayout();
                JPanel deck = new JPanel(areas);
                DocumentEditor editor = new DocumentEditor(session);
                deck.add(editor, "dateien");
                deck.add(new JPanel(), "ndv");
                outside.add(deck);
                ShownEditor shown = new ShownEditor(deck);
                assertThat(shown.current()).containsSame(editor);

                // „Groß anzeigen“ verdeckt das Deck von außen: derselbe Editor.
                outside.setVisible(false);
                assertThat(shown.current()).containsSame(editor);
                outside.setVisible(true);

                // Ein anderer Bereich im Deck: keiner.
                areas.show(deck, "ndv");
                assertThat(shown.current()).isEmpty();
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        });
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
    }
}
