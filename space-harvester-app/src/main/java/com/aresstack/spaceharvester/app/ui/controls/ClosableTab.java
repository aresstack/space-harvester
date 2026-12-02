package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.enterpriseai.ui.comic.control.ComposerToggleButton;
import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.SwingUtilities;

/**
 * DER Reiter einer Sitzung oder eines Dokuments, überall gleich (Angelo, 23.11.2026): Symbol, Beschriftung und rechts
 * im Reiter das Kreuz. Die Beschriftung ist immer ganz zu sehen; der Reiter ist um das Kreuz breiter, nie wird der
 * Text dafür gekürzt oder überdeckt. Das Kreuz und ein Mittelklick auf den Reiter rufen {@code close}: in EINEM
 * Schritt trennen bzw. abmelden und schließen.
 *
 * <p>Das Kreuz ist gezeichnet (nicht das Zeichen „✕“, das nicht jede Schrift hat) und nimmt die Schriftfarbe des
 * Reiters an: weiß auf dem gewählten, dunklen Reiter, dunkel auf dem nicht gewählten.
 *
 * <p>Wo ein Reiter wiederverwendet wird (die Leseansicht samt Podcast und Anhängen, Angelo 02.12.2026), steht vor dem
 * Kreuz zusätzlich die Stecknadel ({@link #pinnable}): gezeichnet wie das Kreuz, blass, solange der Reiter
 * wiederverwendet werden darf, kräftig mit gefülltem Kopf, wenn er angepinnt ist.
 */
public final class ClosableTab extends ComposerToggleButton {

    /** Kantenlänge des Kreuzes samt Hover-Kreis. */
    static final int CROSS = 16;
    /** Abstand zwischen Beschriftung und Kreuz. */
    static final int GAP = 4;
    /** Abstand des Kreuzes zum rechten Rand des Reiters. */
    static final int EDGE = 6;

    /** Mindestmaße wie die übrigen Knöpfe der Familie. */
    private static final int MIN_HEIGHT = 28;
    private static final int MIN_WIDTH = 30;

    private final JButton cross;
    /** Die Stecknadel; {@code null}, solange der Reiter nicht anpinnbar ist. */
    private Pin pin;
    private boolean pinned;

    /**
     * @param icon         Symbol vor der Beschriftung (Zustandspunkt, Dateisymbol), {@code null} ohne
     * @param text         Beschriftung, immer ganz sichtbar
     * @param tooltip      Tooltip des Reiters
     * @param closeTooltip Tooltip und zugänglicher Name des Kreuzes, etwa „Trennen und schließen“
     * @param close        was Kreuz und Mittelklick tun
     */
    public ClosableTab(Icon icon, String text, String tooltip, String closeTooltip, Runnable close) {
        super(icon, text, tooltip);
        setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        getAccessibleContext().setAccessibleName(text);
        cross = new Cross(closeTooltip);
        cross.addActionListener(e -> close.run());
        setLayout(null);
        add(cross);
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (SwingUtilities.isMiddleMouseButton(event)) {
                    close.run();
                }
            }
        });
    }

    /** Das Kreuz im Reiter (für Tests und Tastatur). */
    public JButton cross() {
        return cross;
    }

    /**
     * Macht den Reiter anpinnbar: Vor dem Kreuz erscheint die Stecknadel, ein Klick darauf ruft {@code toggle}. Ob der
     * Reiter angepinnt ist, setzt der Besitzer mit {@link #setPinned}; die Stecknadel zeigt es nur.
     *
     * @param pinTooltip   Tooltip der blassen Stecknadel (Reiter wird wiederverwendet)
     * @param unpinTooltip Tooltip der kräftigen Stecknadel (Reiter ist angepinnt)
     */
    public void pinnable(String pinTooltip, String unpinTooltip, Runnable toggle) {
        if (pin != null) {
            throw new IllegalStateException("schon anpinnbar");
        }
        pin = new Pin(pinTooltip, unpinTooltip);
        pin.addActionListener(e -> toggle.run());
        add(pin);
        revalidate();
        repaint();
    }

    /** Die Stecknadel im Reiter; {@code null}, wenn er nicht anpinnbar ist (für Tests und Tastatur). */
    public JButton pin() {
        return pin;
    }

    /** Ob der Reiter angepinnt ist. */
    public boolean isPinned() {
        return pinned;
    }

    /** Zeigt an der Stecknadel, ob der Reiter angepinnt ist. */
    public void setPinned(boolean pinned) {
        if (this.pinned == pinned) {
            return;
        }
        this.pinned = pinned;
        if (pin != null) {
            pin.update();
            pin.repaint();
        }
    }

    /** Rechts bleibt Platz für Stecknadel und Kreuz: So rechnet die Wunschbreite es ein, und der Text endet davor. */
    @Override
    public Insets getInsets() {
        Insets insets = super.getInsets();
        insets.right += GAP + CROSS + EDGE - Math.min(insets.right, EDGE) + (pin == null ? 0 : CROSS);
        return insets;
    }

    @Override
    public Insets getInsets(Insets reuse) {
        Insets own = getInsets();
        if (reuse == null) {
            return own;
        }
        reuse.set(own.top, own.left, own.bottom, own.right);
        return reuse;
    }

    /**
     * Die Wunschgröße aus Symbol, Beschriftung und Rändern (samt Platz für das Kreuz). Swing rechnet sie für einen
     * Knopf mit Kindern nicht mehr selbst aus; ohne das hier schrumpfte der Reiter auf die Mindestbreite und die
     * Beschriftung zu „…“.
     */
    @Override
    public Dimension getPreferredSize() {
        if (isPreferredSizeSet()) {
            return super.getPreferredSize();
        }
        java.awt.FontMetrics metrics = getFontMetrics(getFont());
        String text = getText() == null ? "" : getText();
        Icon icon = getIcon();
        int width = metrics.stringWidth(text);
        int height = metrics.getHeight();
        if (icon != null) {
            width += icon.getIconWidth() + (text.isEmpty() ? 0 : getIconTextGap());
            height = Math.max(height, icon.getIconHeight());
        }
        Insets insets = getInsets();
        // Zwei Pixel Luft: Die Textbreite rundet je nach Schriftglättung, der Text darf nie zu „…“ werden.
        return new Dimension(Math.max(MIN_WIDTH, width + insets.left + insets.right + 2),
                Math.max(MIN_HEIGHT, height + insets.top + insets.bottom));
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public void doLayout() {
        cross.setBounds(getWidth() - EDGE - CROSS, (getHeight() - CROSS) / 2, CROSS, CROSS);
        if (pin != null) {
            pin.setBounds(getWidth() - EDGE - 2 * CROSS, (getHeight() - CROSS) / 2, CROSS, CROSS);
        }
    }

    /** Hover-Kreis hinter Kreuz und Stecknadel, in der Schriftfarbe des Reiters. */
    private static void paintHover(Graphics2D g2, JButton button, Color ink) {
        if (button.getModel().isRollover() || button.getModel().isPressed() || button.isFocusOwner()) {
            g2.setColor(new Color(ink.getRed(), ink.getGreen(), ink.getBlue(),
                    button.getModel().isPressed() ? PRESSED_ALPHA : HOVER_ALPHA));
            g2.fillOval(0, 0, button.getWidth(), button.getHeight());
        }
    }

    /** Deckkraft des Kreises beim Darüberfahren und beim Drücken. */
    private static final int HOVER_ALPHA = 55;
    private static final int PRESSED_ALPHA = 90;
    /** Deckkraft der Stecknadel, solange der Reiter nicht angepinnt ist. */
    private static final int LOOSE_PIN_ALPHA = 110;
    /** Durchmesser des gefüllten Kopfes der angepinnten Stecknadel, wie der Kopf in {@link ComposerIcons#pin()}. */
    private static final int PIN_HEAD = 6;
    private static final int PIN_HEAD_X = 7;
    private static final int PIN_HEAD_Y = 1;

    /** Die gezeichnete Stecknadel ({@link ComposerIcons#pin()}): blass gelöst, kräftig mit vollem Kopf angepinnt. */
    private final class Pin extends JButton {

        private final String pinTooltip;
        private final String unpinTooltip;
        private final Icon glyph = ComposerIcons.pin();

        Pin(String pinTooltip, String unpinTooltip) {
            this.pinTooltip = pinTooltip;
            this.unpinTooltip = unpinTooltip;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setRequestFocusEnabled(false);
            setMargin(new Insets(0, 0, 0, 0));
            Cursors.set(this, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            update();
        }

        void update() {
            String tip = pinned ? unpinTooltip : pinTooltip;
            setToolTipText(tip);
            getAccessibleContext().setAccessibleName(tip);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(CROSS, CROSS);
        }

        /** Die Farbe, in der {@link ComposerIcons#pin()} zeichnet: die Schriftfarbe des Reiters, gelöst blass. */
        @Override
        public Color getForeground() {
            Color ink = ClosableTab.this.getForeground();
            boolean strong = pinned || getModel().isRollover();
            return ink == null || strong ? ink : new Color(ink.getRed(), ink.getGreen(), ink.getBlue(), LOOSE_PIN_ALPHA);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                paintHover(g2, this, ClosableTab.this.getForeground());
                int x = (getWidth() - glyph.getIconWidth()) / 2;
                int y = (getHeight() - glyph.getIconHeight()) / 2;
                glyph.paintIcon(this, g2, x, y);
                if (pinned) {
                    g2.setColor(getForeground());
                    g2.fillOval(x + PIN_HEAD_X, y + PIN_HEAD_Y, PIN_HEAD, PIN_HEAD);
                }
            } finally {
                g2.dispose();
            }
        }
    }

    /** Gezeichnetes Kreuz in der Schriftfarbe des Reiters; beim Darüberfahren ein Kreis dahinter. */
    private final class Cross extends JButton {

        Cross(String tooltip) {
            setToolTipText(tooltip);
            getAccessibleContext().setAccessibleName(tooltip);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setRequestFocusEnabled(false);
            setMargin(new Insets(0, 0, 0, 0));
            Cursors.set(this, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(CROSS, CROSS);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                Color ink = ClosableTab.this.getForeground();
                paintHover(g2, this, ink);
                g2.setColor(ink);
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int inset = 5;
                g2.drawLine(inset, inset, getWidth() - inset, getHeight() - inset);
                g2.drawLine(getWidth() - inset, inset, inset, getHeight() - inset);
            } finally {
                g2.dispose();
            }
        }
    }
}
