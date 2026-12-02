package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import java.awt.AlphaComposite;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.function.Consumer;

/**
 * Der besondere Anhang „Aktuelle Seite“ über der Chat-Eingabe (Angelo 01.12.2026): dieselbe Pille wie die übrigen
 * Anhänge, aber gestrichelt und blasser, und statt des ✕ ein kleiner Schieberegler vorn. Steht er auf aus, schrumpft
 * die Pille auf den Regler und wird noch blasser; die Pille selbst bleibt immer stehen, ganz links.
 */
public final class PagePill extends JPanel {

    /** Deckkraft der Pille, wenn die Seite mitgeht: blasser als ein Anhang des Nutzers. */
    static final float ON_OPACITY = 0.75f;
    /** Deckkraft der zusammengeschrumpften Pille, wenn der Regler aus ist. */
    static final float OFF_OPACITY = 0.4f;

    private final MiniSwitch slider = new MiniSwitch();
    private final JLabel text = new JLabel(ComposerIcons.document());
    private final String onTip;
    private final String offTip;
    private String label;
    private String title;

    /**
     * @param onTip  Tooltip, solange die Seite mitgeht (der Titel steht davor)
     * @param offTip Tooltip, solange der Regler aus ist
     * @param toggled erfährt jeden Klick auf den Regler mit dem neuen Zustand
     */
    public PagePill(String onTip, String offTip, Consumer<Boolean> toggled) {
        super(new BorderLayout(5, 0));
        this.onTip = onTip;
        this.offTip = offTip;
        setName("chat.pageChip");
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 10));
        slider.setName("chat.pageChip.switch");
        slider.addActionListener(e -> {
            show(slider.isSelected(), label, title);
            toggled.accept(slider.isSelected());
        });
        text.setName("chat.pageChip.title");
        text.putClientProperty("html.disable", Boolean.TRUE); // Seitentitel ist Inhalt, nie Swing-HTML
        text.setForeground(ResearchUiPalette.TEXT_PRIMARY);
        text.setIconTextGap(5);
        text.setFont(QuoteOverlayButton.pillFont(text.getFont()));
        add(slider, BorderLayout.WEST);
        add(text, BorderLayout.CENTER);
        show(true, null, null);
    }

    /**
     * Zeigt den Zustand ohne Meldung: an mit Titel als blasse, gestrichelte Pille; aus oder ohne offene Seite nur der
     * Regler. {@code label} ist die gekürzte Beschriftung, {@code title} der ganze Titel für den Tooltip.
     */
    public void show(boolean on, String label, String title) {
        show(on, label, title, onTip);
    }

    /** Wie oben mit eigenem Tooltip für „an“, etwa für die Trefferliste der Suche statt einer Seite. */
    public void show(boolean on, String label, String title, String shownOnTip) {
        this.label = label;
        this.title = title;
        slider.setSelected(on);
        boolean full = on && label != null && !label.isBlank();
        text.setText(full ? label : null);
        text.setVisible(full);
        String tip = on ? (full ? title + " · " + shownOnTip : shownOnTip) : offTip;
        setToolTipText(tip);
        text.setToolTipText(tip);
        slider.setToolTipText(tip);
        slider.getAccessibleContext().setAccessibleName(tip);
        slider.onDark = full;
        // Angelo 02.12.2026: Aus (oder ohne Seite) steht nur der Regler da, ohne Hintergrund und Rand.
        setBorder(full ? BorderFactory.createEmptyBorder(3, 6, 3, 10) : BorderFactory.createEmptyBorder(3, 0, 3, 0));
        revalidate();
        repaint();
    }

    /** Ob der Regler an ist. */
    public boolean on() {
        return slider.isSelected();
    }

    /** Ob die Pille den Seitentitel zeigt (an und eine Seite offen). */
    public boolean full() {
        return text.isVisible();
    }

    /** Der Regler, etwa für Tests und die Tastatur. */
    public JToggleButton slider() {
        return slider;
    }

    @Override
    public void paint(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setComposite(AlphaComposite.SrcOver.derive(on() ? ON_OPACITY : OFF_OPACITY));
            super.paint(g);
        } finally {
            g.dispose();
        }
    }

    /**
     * So hoch wie eine Anhang-Pille (Angelo 02.12.2026: die Seiten-Pille war kleiner als die Dateianhänge).
     */
    @Override
    public Dimension getPreferredSize() {
        Dimension size = super.getPreferredSize();
        return new Dimension(size.width, Math.max(size.height, attachmentHeight()));
    }

    /** Eine Anhang-Pille als Maß für die Höhe. */
    private QuoteChip probe;

    /** Die Höhe einer Anhang-Pille mit derselben Schrift und demselben Symbol. */
    int attachmentHeight() {
        if (probe == null) {
            probe = new QuoteChip("chat.attachmentChip", ComposerIcons.paperclip(), "X", null, "");
        }
        return probe.getPreferredSize().height;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        if (!full()) {
            super.paintComponent(graphics);
            return;
        }
        QuoteOverlayButton.paintPill(graphics, getWidth(), getHeight(), ResearchUiPalette.SECONDARY_SURFACE, true);
        super.paintComponent(graphics);
    }

    /** Ein kleiner Schieberegler ohne Symbole: Schiene mit rundem Knopf, rechts an, links aus. */
    static final class MiniSwitch extends JToggleButton {

        static final int TRACK_WIDTH = 22;
        static final int TRACK_HEIGHT = 12;
        static final int KNOB_INSET = 2;
        /** Auf der dunklen Pille hell, ohne Pille in Tuschefarbe. */
        boolean onDark;

        MiniSwitch() {
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setRolloverEnabled(true);
            setBorder(BorderFactory.createEmptyBorder());
            Cursors.set(this, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(TRACK_WIDTH, TRACK_HEIGHT);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int y = (getHeight() - TRACK_HEIGHT) / 2;
                Color ink = onDark ? ResearchUiPalette.TEXT_PRIMARY : com.aresstack.spaceharvester.app.ui.Comic.INK;
                Color ground = onDark ? ResearchUiPalette.SECONDARY_SURFACE
                        : com.aresstack.spaceharvester.app.ui.theme.AppColors.of("comic.fieldBg");
                int knob = TRACK_HEIGHT - 2 * KNOB_INSET;
                if (isSelected()) {
                    g.setColor(ink);
                    g.fillRoundRect(0, y, TRACK_WIDTH, TRACK_HEIGHT, TRACK_HEIGHT, TRACK_HEIGHT);
                    g.setColor(ground);
                    g.fillOval(TRACK_WIDTH - KNOB_INSET - knob, y + KNOB_INSET, knob, knob);
                } else {
                    g.setColor(ink);
                    g.drawRoundRect(0, y, TRACK_WIDTH - 1, TRACK_HEIGHT - 1, TRACK_HEIGHT, TRACK_HEIGHT);
                    g.fillOval(KNOB_INSET, y + KNOB_INSET, knob, knob);
                }
                if (isFocusOwner()) {
                    // Fokus über die Tastatur: gestrichelter Ring in Gegenfarbe, auf der vollen wie der leeren Schiene sichtbar
                    g.setColor(isSelected() ? ground : ink);
                    g.setStroke(new java.awt.BasicStroke(1f, java.awt.BasicStroke.CAP_BUTT,
                            java.awt.BasicStroke.JOIN_MITER, 1f, new float[] {2f, 2f}, 0f));
                    g.drawRoundRect(1, y + 1, TRACK_WIDTH - 3, TRACK_HEIGHT - 3, TRACK_HEIGHT, TRACK_HEIGHT);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
