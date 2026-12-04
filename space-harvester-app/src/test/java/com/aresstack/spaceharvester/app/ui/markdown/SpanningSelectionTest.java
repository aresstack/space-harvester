package com.aresstack.spaceharvester.app.ui.markdown;

import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Angelo 04.12.2026: In der Artefaktansicht ließ sich nur ein Stück eines Absatzes markieren. Jeder Block ist eine eigene
 * Textkomponente; {@link SpanningSelection} markiert und kopiert über sie hinweg.
 */
class SpanningSelectionTest {

    private static final String MARKDOWN = "# Einladung\n\nHallo zusammen,\n\nwir treffen uns am Freitag.\n\n"
            + "- Kuchen\n- Kaffee\n\nViele Grüße";

    @Test
    void selectAllAndCopyTakeEveryBlockWithBlankLinesAndListMarkers() throws Exception {
        List<String> clipboard = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            JPanel root = root();
            SpanningSelection selection = new SpanningSelection(root, clipboard::add);
            selection.attach();
            List<JTextComponent> texts = selection.texts();
            assertThat(texts).hasSize(6);

            selection.selectAll();
            assertThat(selection.spanning()).isTrue();
            assertThat(selection.text()).isEqualTo("Einladung\n\nHallo zusammen,\n\nwir treffen uns am Freitag.\n\n"
                    + "• Kuchen\n• Kaffee\n\nViele Grüße");
            // Strg+C in irgendeinem Block kopiert die ganze Markierung, nicht nur das Stück dieses Blocks.
            texts.get(3).getActionMap().get(DefaultEditorKit.copyAction)
                    .actionPerformed(new ActionEvent(texts.get(3), ActionEvent.ACTION_PERFORMED, "copy"));
            assertThat(clipboard).containsExactly(selection.text());
            // Strg+A hängt in jedem Block an der gemeinsamen Markierung.
            selection.clear();
            texts.get(2).getActionMap().get(DefaultEditorKit.selectAllAction)
                    .actionPerformed(new ActionEvent(texts.get(2), ActionEvent.ACTION_PERFORMED, "all"));
            assertThat(selection.spanning()).isTrue();
        });
    }

    @Test
    void draggingFromOneParagraphIntoAnotherMarksEverythingBetween() throws Exception {
        List<String> clipboard = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            JPanel root = root();
            SpanningSelection selection = new SpanningSelection(root, clipboard::add);
            selection.attach();
            List<JTextComponent> texts = selection.texts();
            JTextComponent hallo = texts.get(1);
            JTextComponent freitag = texts.get(2);
            Point start = at(hallo, "Hallo ".length());
            hallo.dispatchEvent(new MouseEvent(hallo, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0,
                    start.x, start.y, 1, false, MouseEvent.BUTTON1));
            Point end = SwingUtilities.convertPoint(freitag, at(freitag, "wir treffen".length()), root);
            selection.extendTo(end);
            assertThat(selection.spanning()).isTrue();
            assertThat(selection.text()).isEqualTo("zusammen,\n\nwir treffen");
            // Zurück in den Startblock: dort gilt wieder die gewöhnliche Auswahl.
            selection.extendTo(SwingUtilities.convertPoint(hallo, start, root));
            assertThat(selection.spanning()).isFalse();
            // Ohne gemeinsame Markierung kopiert Strg+C wie bisher nur die eigene Auswahl (nichts hier).
            assertThat(selection.copySpanning()).isFalse();
        });
    }

    @Test
    void keyboardOwnCopyAndTheContextMenuFollowTheSelection() throws Exception {
        List<String> clipboard = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            JPanel root = root();
            SpanningSelection selection = new SpanningSelection(root, clipboard::add);
            selection.attach();
            List<JTextComponent> texts = selection.texts();
            JTextComponent hallo = texts.get(1);

            selection.selectAll();
            // Rechtsklick: „Kopieren“ ist für die ganze Markierung da, das Zitat nimmt sie ganz.
            javax.swing.JPopupMenu menu = com.aresstack.spaceharvester.app.ui.controls.TextContextMenu.menu(hallo);
            javax.swing.JMenuItem copy = item(menu, com.aresstack.spaceharvester.app.ui.controls.TextContextMenu.COPY);
            assertThat(copy.isEnabled()).isTrue();
            copy.doClick();
            assertThat(clipboard).containsExactly(selection.text());

            // Pfeiltaste oder Umschalt+Pfeil: Die Schreibmarke bewegt sich, die gemeinsame Markierung fällt weg.
            hallo.setCaretPosition(2);
            assertThat(selection.spanning()).isFalse();

            // Kopieren im eigenen Block geht wieder den gewöhnlichen Weg und läuft nicht im Kreis.
            hallo.select(0, 5);
            try {
                hallo.getActionMap().get(DefaultEditorKit.copyAction)
                        .actionPerformed(new ActionEvent(hallo, ActionEvent.ACTION_PERFORMED, "copy"));
                hallo.copy();
            } catch (java.awt.HeadlessException noClipboard) {
                // Ohne Bildschirm gibt es keine Zwischenablage; entscheidend ist, dass kein StackOverflowError kommt.
            }
            assertThat(clipboard).hasSize(1);
        });
    }

    private static javax.swing.JMenuItem item(javax.swing.JPopupMenu menu, String text) {
        for (Component child : menu.getComponents()) {
            if (child instanceof javax.swing.JMenuItem item && item.getText().equals(text)) {
                return item;
            }
        }
        throw new AssertionError("kein Eintrag " + text);
    }

    private static JPanel root() {
        MarkdownMessageView view = new MarkdownMessageView(MarkdownTheme.forBubble(new Color(20, 120, 110),
                Color.WHITE), DesktopLinkOpener.systemDefault(), CachingMermaidImageRenderer.forChat());
        view.setMarkdown(MARKDOWN);
        JPanel root = new JPanel(new BorderLayout());
        root.add(view, BorderLayout.NORTH);
        root.setSize(600, 900);
        layout(root);
        layout(root);
        return root;
    }

    private static Point at(JTextComponent text, int offset) {
        try {
            Rectangle box = text.modelToView(offset);
            return new Point(box.x, box.y + box.height / 2);
        } catch (javax.swing.text.BadLocationException outside) {
            throw new AssertionError(outside);
        }
    }

    private static void layout(Component component) {
        if (component instanceof Container container) {
            container.doLayout();
            for (Component child : container.getComponents()) {
                layout(child);
            }
        }
    }
}
