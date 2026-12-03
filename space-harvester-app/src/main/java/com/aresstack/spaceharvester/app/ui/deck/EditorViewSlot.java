package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.CardLayout;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Der Platz rechts an der Adresszeile eines Bereichs für die Umschalter der Ansicht des gezeigten Editors (Angelo
 * 30.11.2026: „Text | Podcast“ und der Toggle für die visuelle Ansicht, vor Kopieren, Neu laden und Stern). Derselbe
 * Platz in NDV, Dateien und FTP: Jeder Editor gibt seine Umschalter einmal ab ({@link DocumentEditor#detachViewTools}),
 * gezeigt werden die des gezeigten Editors; ohne Editor bleibt der Platz leer.
 */
final class EditorViewSlot extends JPanel {

    private static final String NONE = "none";

    private final CardLayout cards = new CardLayout();
    private final Map<DocumentEditor, String> keys = new IdentityHashMap<>();
    private int next;

    EditorViewSlot() {
        setLayout(cards);
        setOpaque(false);
        JPanel empty = new JPanel();
        empty.setOpaque(false);
        add(empty, NONE);
    }

    /** Zeigt die Umschalter von {@code editor}; {@code null} zeigt nichts. */
    void show(DocumentEditor editor) {
        if (editor == null) {
            cards.show(this, NONE);
            return;
        }
        String key = keys.computeIfAbsent(editor, known -> {
            String created = "editor-" + (++next);
            JComponent tools = known.detachViewTools();
            add(tools, created);
            return created;
        });
        cards.show(this, key);
        revalidate();
        repaint();
    }

    /** Ein geschlossener Editor gibt seinen Platz frei. */
    void forget(DocumentEditor editor) {
        String key = keys.remove(editor);
        if (key != null) {
            for (java.awt.Component child : getComponents()) {
                if (child == editor.detachViewTools()) {
                    remove(child);
                }
            }
            revalidate();
        }
    }
}
