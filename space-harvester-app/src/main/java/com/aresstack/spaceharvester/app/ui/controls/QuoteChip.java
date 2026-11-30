package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Graphics;

/**
 * Ein Zitat-Anhang über der Chat-Eingabe im Design des Knopfs „Zitieren“ (Angelo 30.11.2026): dunkle, abgerundete
 * Pille, Anführungszeichen, weiße Schrift und ein weißes ✕, das den Anhang wieder entfernt.
 */
public final class QuoteChip extends JPanel {

    private final JButton remove;

    /**
     * @param label     der Anfang des Ausschnitts
     * @param tooltip   der ganze Ausschnitt (gekürzt) mit Bezug
     * @param removeTip Tooltip des ✕
     */
    public QuoteChip(String label, String tooltip, String removeTip) {
        super(new BorderLayout(2, 0));
        setName("chat.quoteChip");
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 4));
        JLabel name = new JLabel(label, new QuoteIcon(), JLabel.LEADING);
        name.putClientProperty("html.disable", Boolean.TRUE); // Ausschnitt ist Inhalt, nie Swing-HTML
        name.setForeground(ResearchUiPalette.TEXT_PRIMARY);
        name.setIconTextGap(5);
        name.setFont(QuoteOverlayButton.pillFont(name.getFont()));
        name.setToolTipText(tooltip);
        remove = new JButton(ComposerIcons.close()) {
            @Override
            protected void paintComponent(Graphics graphics) {
                if (getModel().isRollover() || getModel().isPressed()) {
                    QuoteOverlayButton.paintPill(graphics, getWidth(), getHeight(),
                            QuoteOverlayButton.pillFill(getModel()));
                }
                super.paintComponent(graphics);
            }
        };
        remove.setName("chat.quoteChip.remove");
        remove.setToolTipText(removeTip);
        remove.getAccessibleContext().setAccessibleName(removeTip);
        remove.setForeground(ResearchUiPalette.TEXT_PRIMARY);
        remove.setFocusPainted(false);
        remove.setBorderPainted(false);
        remove.setContentAreaFilled(false);
        remove.setRolloverEnabled(true);
        remove.setOpaque(false);
        remove.setBorder(BorderFactory.createEmptyBorder(2, 3, 2, 3));
        Cursors.set(remove, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        add(name, BorderLayout.CENTER);
        add(remove, BorderLayout.EAST);
    }

    /** Das ✕ zum Entfernen. */
    public JButton removeButton() {
        return remove;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        QuoteOverlayButton.paintPill(graphics, getWidth(), getHeight(), ResearchUiPalette.SECONDARY_SURFACE);
        super.paintComponent(graphics);
    }
}
