package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPainter;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;

/**
 * Das kleine schwebende „Zitieren“ über einer Markierung in einer Chat-Antwort (wie in gängigen Chat-Anwendungen):
 * eine dunkle Pille mit Anführungszeichen-Glyphe. Sie nimmt dem Text nie den Fokus, damit die Markierung bis zum Klick
 * sichtbar bleibt. Aus dem Enterprise AI Client ({@code exedra.ui.chat.QuoteOverlayButton}) übernommen.
 */
public final class QuoteOverlayButton extends JButton {

    public static final String LABEL = "Zitieren";
    public static final String TOOLTIP = "Markierten Text als Zitat an die nächste Nachricht anhängen";
    private static final int RADIUS = 12;

    public QuoteOverlayButton() {
        super(LABEL, new QuoteIcon());
        setName("transcript.quoteOverlay");
        setToolTipText(TOOLTIP);
        getAccessibleContext().setAccessibleName(LABEL);
        setForeground(ResearchUiPalette.TEXT_PRIMARY);
        setIconTextGap(5);
        setFocusable(false);
        setRequestFocusEnabled(false);
        setFocusPainted(false);
        setBorderPainted(false);
        setContentAreaFilled(false);
        setRolloverEnabled(true);
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 12));
        Cursors.set(this, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        Font font = pillFont(getFont());
        if (font != null) {
            setFont(font);
        }
        setSize(getPreferredSize());
    }

    /** Abstand zur Markierung und zum Rand der Fläche. */
    private static final int GAP = 6;

    /**
     * Zeigt den Knopf mittig über der Markierung {@code area} (in Koordinaten von {@code anchor}) auf der Fläche
     * {@code host}, in der er liegt; passt es oben nicht hin, darunter. Er bleibt immer ganz in der Fläche, auch wenn
     * die Markierung über die ganze Höhe reicht.
     */
    public void place(java.awt.Component anchor, java.awt.Rectangle area, java.awt.Container host) {
        java.awt.Dimension size = getPreferredSize();
        java.awt.Rectangle at = javax.swing.SwingUtilities.convertRectangle(anchor, area, host);
        int x = at.x + at.width / 2 - size.width / 2;
        x = Math.max(GAP, Math.min(x, host.getWidth() - size.width - GAP));
        int y = at.y - size.height - GAP;
        if (y < GAP) {
            y = at.y + at.height + GAP;
        }
        y = Math.max(GAP, Math.min(y, host.getHeight() - size.height - GAP));
        setBounds(x, y, size.width, size.height);
        setVisible(true);
        host.repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        paintPill(graphics, getWidth(), getHeight(), pillFill(getModel()));
        super.paintComponent(graphics);
    }

    /** Die Füllung der Pille im Zustand von {@code model}: gedrückt, unter der Maus oder ruhend. */
    public static Color pillFill(javax.swing.ButtonModel model) {
        boolean pressed = model.isArmed() && model.isPressed();
        return pressed ? ResearchUiPalette.ACCENT_BLUE
                : model.isRollover() ? ResearchUiPalette.SECONDARY_HOVER
                : ResearchUiPalette.SECONDARY_SURFACE;
    }

    /**
     * Malt die dunkle, abgerundete Pille dieses Knopfs, damit andere Zitat-Flächen (die Zitat-Anhänge über der
     * Chat-Eingabe, Angelo 30.11.2026) genauso aussehen.
     */
    public static void paintPill(Graphics graphics, int width, int height, Color fill) {
        paintPill(graphics, width, height, fill, false);
    }

    /**
     * Wie {@link #paintPill(Graphics, int, int, Color)}; {@code dashed} zieht den Rand gestrichelt in der Schriftfarbe,
     * etwa für einen Anhang, der automatisch dazukam (die aktuelle Seite).
     */
    public static void paintPill(Graphics graphics, int width, int height, Color fill, boolean dashed) {
        Graphics2D g2 = ResearchUiPainter.prepare(graphics);
        try {
            ResearchUiPainter.fillRound(g2, 0, 0, width, height, RADIUS, fill);
            if (dashed) {
                g2.setColor(ResearchUiPalette.TEXT_PRIMARY);
                g2.setStroke(new java.awt.BasicStroke(1f, java.awt.BasicStroke.CAP_BUTT,
                        java.awt.BasicStroke.JOIN_ROUND, 1f, DASH, 0f));
                g2.draw(new java.awt.geom.RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f,
                        RADIUS * 2f, RADIUS * 2f));
            } else {
                ResearchUiPainter.strokeRound(g2, 0, 0, width, height, RADIUS, ResearchUiPalette.BORDER_DARK);
            }
        } finally {
            g2.dispose();
        }
    }

    /** Strich und Lücke des gestrichelten Rands in Pixeln. */
    private static final float[] DASH = {3f, 3f};

    /** Die Schrift der Pille, aus der Grundschrift {@code base} abgeleitet. */
    public static Font pillFont(Font base) {
        return base == null ? null : base.deriveFont(Font.BOLD, Math.max(11f, base.getSize2D() - 1f));
    }
}
