package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Graphics;

/**
 * Ein Zitat-Anhang über der Chat-Eingabe im Design des Knopfs „Zitieren“ (Angelo 30.11.2026): dunkle, abgerundete
 * Pille, Anführungszeichen, weiße Schrift und ein weißes ✕, das den Anhang wieder entfernt. Dateianhänge nutzen
 * dieselbe Pille mit Büroklammer statt Anführungszeichen (Angelo 30.11.2026: Vorlage ist der Zitieren-Knopf).
 */
public final class QuoteChip extends JPanel {

    private final JButton remove;

    /**
     * @param label     der Anfang des Ausschnitts
     * @param tooltip   der ganze Ausschnitt (gekürzt) mit Bezug
     * @param removeTip Tooltip des ✕
     */
    public QuoteChip(String label, String tooltip, String removeTip) {
        this("chat.quoteChip", new QuoteIcon(), label, tooltip, removeTip);
    }

    /**
     * Dieselbe Pille mit anderem Symbol, etwa für Dateianhänge.
     *
     * @param name      Komponentenname; das ✕ heißt {@code name + ".remove"}
     * @param icon      Symbol vor der Beschriftung (zeichnet in der Schriftfarbe)
     * @param label     die Beschriftung
     * @param tooltip   Tooltip der Beschriftung
     * @param removeTip Tooltip des ✕
     */
    public QuoteChip(String name, Icon icon, String label, String tooltip, String removeTip) {
        super(new BorderLayout(2, 0));
        setName(name);
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 4));
        JLabel text = new JLabel(label, icon, JLabel.LEADING);
        text.putClientProperty("html.disable", Boolean.TRUE); // Ausschnitt/Dateiname ist Inhalt, nie Swing-HTML
        text.setForeground(ResearchUiPalette.TEXT_PRIMARY);
        text.setIconTextGap(5);
        text.setFont(QuoteOverlayButton.pillFont(text.getFont()));
        text.setToolTipText(tooltip);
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
        remove.setName(name + ".remove");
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
        add(text, BorderLayout.CENTER);
        add(remove, BorderLayout.EAST);
    }

    private boolean dashed;

    /**
     * Gestrichelter Rand für einen Anhang, der automatisch dazukam (etwa die aktuelle Seite), statt vom Nutzer.
     */
    public void setDashed(boolean dashed) {
        this.dashed = dashed;
        repaint();
    }

    public boolean isDashed() {
        return dashed;
    }

    /** Das ✕ zum Entfernen. */
    public JButton removeButton() {
        return remove;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        QuoteOverlayButton.paintPill(graphics, getWidth(), getHeight(), ResearchUiPalette.SECONDARY_SURFACE, dashed);
        super.paintComponent(graphics);
    }
}
