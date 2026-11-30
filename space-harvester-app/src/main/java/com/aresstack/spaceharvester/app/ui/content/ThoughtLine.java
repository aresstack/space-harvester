package com.aresstack.spaceharvester.app.ui.content;

import javax.swing.JComponent;
import javax.swing.Timer;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * Die Gedanken des Modells als dezente Zeile im Verlauf (Angelo 30.11.2026): Gelbe Blasen gehören nur den
 * Werkzeugaufrufen; was das Modell wirklich denkt, steht wie bei ChatGPT als gedämpfte Schrift, über die ein Schimmer
 * läuft, solange es denkt. Nur echter Gedankentext des Dienstes, nie ein fester Satz. Ohne Gedanken läuft der Schimmer
 * als schmaler Balken, damit gleich nach dem Senden sichtbar ist, dass der Chat arbeitet. Zugeklappt zeigt die Zeile den
 * Anfang des Gedankens mit „…“; ein Klick klappt den ganzen Text in der Schrift des Verlaufs auf, ein zweiter wieder zu
 * (UX 30.11.2026). Nur auf dem EDT.
 */
final class ThoughtLine extends JComponent
        implements com.aresstack.enterpriseai.ui.comic.bubble.WidthAwareHeight {

    /** Abstand der Schimmer-Schritte; nur Schmuck, die Antwort hängt nie daran. */
    static final int FRAME_MILLIS = 40;
    /** So lange braucht der Schimmer einmal über die Zeile. */
    static final int SWEEP_MILLIS = 1600;
    /** Breite des Schimmers als Anteil der Zeilenbreite. */
    private static final float SWEEP_WIDTH = 0.35f;
    /** Deckkraft des Schimmers über der gedämpften Schrift. */
    private static final float SHIMMER_ALPHA = 0.9f;
    /** Deckkraft der gedämpften Schrift. */
    private static final float TEXT_ALPHA = 0.55f;
    /** Höhe des Balkens ohne Gedankentext, in Pixeln. */
    private static final int BAR_HEIGHT = 6;
    private static final int MARGIN = 14;
    /** Abstand zwischen Dreieck und Text, wie bei „Erweitert“. */
    private static final int DISCLOSURE_GAP = 6;
    private static final int VERTICAL_MARGIN = 4;
    private static final String ELLIPSIS = "…";
    static final String EXPAND = "Gedanken aufklappen";
    static final String COLLAPSE = "Gedanken zuklappen";

    private final StringBuilder text = new StringBuilder();
    private final Timer shimmer;
    private final long started = System.currentTimeMillis();
    private boolean thinking = true;
    private boolean expanded;
    /** Das gemeinsame Auf-/Zuklapp-Dreieck (UX 30.11.2026), vor der Zeile, sobald es Gedanken gibt. */
    private final javax.swing.Icon disclosure = com.aresstack.spaceharvester.app.ui.Comic.disclosureIcon(() -> expanded);

    ThoughtLine() {
        setOpaque(false);
        setAlignmentX(LEFT_ALIGNMENT);
        setName("transcript.thought");
        shimmer = new Timer(FRAME_MILLIS, event -> repaint());
        shimmer.start();
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (!text.isEmpty()) {
                    expanded = !expanded;
                    setToolTipText(expanded ? COLLAPSE : EXPAND);
                    revalidate();
                    repaint();
                }
            }
        });
    }

    /** Ein Stück Gedankentext des Modells. */
    void append(String delta) {
        if (delta == null || delta.isEmpty()) {
            return;
        }
        boolean first = text.isEmpty();
        text.append(delta);
        if (first) {
            com.aresstack.spaceharvester.app.ui.controls.Cursors.set(this, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(EXPAND);
        }
        revalidate();
        repaint();
    }

    /** Das Modell denkt nicht mehr (Antwort schreibt oder der Zug endet): der Schimmer hält an. */
    void stop() {
        thinking = false;
        shimmer.stop();
        repaint();
    }

    boolean thinking() {
        return thinking;
    }

    /** Ob der Schimmer gerade läuft (für Tests). */
    boolean shimmering() {
        return shimmer.isRunning();
    }

    /**
     * Verlässt die Zeile den Verlauf (Chat gewechselt, neuer Chat, Verlauf neu aufgebaut), hält der Schimmer an. Sonst
     * lief sein Zeitgeber weiter, wenn der Zug vom Verlauf gelöst wurde, bevor die Antwort schrieb: Die Antwort endet
     * dann ohne {@link #stop()}, und der Zeitgeber feuerte bis zum Neustart 25-mal je Sekunde auf dem Event-Thread.
     */
    @Override
    public void removeNotify() {
        shimmer.stop();
        super.removeNotify();
    }

    /** Kommt die Zeile zurück in einen sichtbaren Verlauf, solange das Modell noch denkt, schimmert sie weiter. */
    @Override
    public void addNotify() {
        super.addNotify();
        if (thinking) {
            shimmer.start();
        }
    }

    /** Der ganze Gedankentext bis jetzt. */
    String text() {
        return text.toString();
    }

    boolean hasText() {
        return !text.isEmpty();
    }

    @Override
    public int preferredHeightForWidth(int width) {
        FontMetrics metrics = getFontMetrics(thoughtFont());
        int inner = Math.max(1, width - 2 * MARGIN);
        int lines = expanded ? wrap(text.toString().strip(), metrics, Math.max(1, inner - textIndent())).size() : 1;
        return (text.isEmpty() ? BAR_HEIGHT : lines * metrics.getHeight()) + 2 * VERTICAL_MARGIN;
    }

    @Override
    public Dimension getPreferredSize() {
        int width = getParent() == null ? getWidth() : getParent().getWidth();
        return new Dimension(width, preferredHeightForWidth(width));
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color base = getForeground();
            int width = Math.max(1, getWidth() - 2 * MARGIN);
            if (text.isEmpty()) {
                if (!thinking) {
                    return;
                }
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, TEXT_ALPHA / 2));
                g.setColor(base);
                int y = VERTICAL_MARGIN;
                g.fillRoundRect(MARGIN, y, width, BAR_HEIGHT, BAR_HEIGHT, BAR_HEIGHT);
                paintShimmer(g, base, width, y, BAR_HEIGHT, true);
                return;
            }
            g.setFont(thoughtFont());
            FontMetrics metrics = g.getFontMetrics();
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, TEXT_ALPHA));
            disclosure.paintIcon(this, g, MARGIN,
                    VERTICAL_MARGIN + (metrics.getHeight() - disclosure.getIconHeight()) / 2);
            g.translate(textIndent(), 0);
            width = Math.max(1, width - textIndent());
            List<String> lines = expanded ? wrap(text.toString().strip(), metrics, width)
                    : List.of(head(text.toString().replaceAll("\\s+", " ").strip(), metrics, width));
            int y = VERTICAL_MARGIN + metrics.getAscent();
            g.setColor(base);
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, TEXT_ALPHA));
            for (String line : lines) {
                g.drawString(line, MARGIN, y);
                y += metrics.getHeight();
            }
            if (thinking) {
                // Der Schimmer läuft nur über die Schrift selbst.
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, SHIMMER_ALPHA));
                java.awt.font.FontRenderContext context = g.getFontRenderContext();
                java.awt.geom.Area clip = new java.awt.geom.Area();
                int lineY = VERTICAL_MARGIN + metrics.getAscent();
                for (String line : lines) {
                    if (!line.isEmpty()) {
                        clip.add(new java.awt.geom.Area(g.getFont().createGlyphVector(context, line)
                                .getOutline(MARGIN, lineY)));
                    }
                    lineY += metrics.getHeight();
                }
                g.clip(clip);
                paintShimmer(g, base, width, 0, getHeight(), false);
            }
        } finally {
            g.dispose();
        }
    }

    private void paintShimmer(Graphics2D g, Color base, int width, int y, int height, boolean rounded) {
        float phase = ((System.currentTimeMillis() - started) % SWEEP_MILLIS) / (float) SWEEP_MILLIS;
        float sweep = width * SWEEP_WIDTH;
        float center = MARGIN - sweep + phase * (width + 2 * sweep);
        Color clear = new Color(base.getRed(), base.getGreen(), base.getBlue(), 0);
        Color bright = new Color(base.getRed(), base.getGreen(), base.getBlue(), base.getAlpha());
        g.setPaint(new GradientPaint(center - sweep / 2, 0, clear, center, 0, bright, true));
        if (rounded) {
            g.fillRoundRect(MARGIN, y, width, height, height, height);
        } else {
            g.fillRect(MARGIN, y, width, height);
        }
    }

    /** Einzug des Textes hinter dem Dreieck. */
    private int textIndent() {
        return disclosure.getIconWidth() + DISCLOSURE_GAP;
    }

    private Font thoughtFont() {
        // Dieselbe Schrift wie der Verlauf, nur gedämpft (UX 30.11.2026).
        return getFont() != null ? getFont() : javax.swing.UIManager.getFont("Label.font");
    }

    /** Der Anfang des Textes, der in eine Zeile passt, hinten mit „…“. */
    static String head(String text, FontMetrics metrics, int width) {
        if (metrics.stringWidth(text) <= width) {
            return text;
        }
        int end = text.length();
        while (end > 0 && metrics.stringWidth(text.substring(0, end) + ELLIPSIS) > width) {
            end--;
        }
        return text.substring(0, end).stripTrailing() + ELLIPSIS;
    }

    /** Bricht den Text an Wortgrenzen auf {@code width} um; Absätze bleiben erhalten. */
    static List<String> wrap(String text, FontMetrics metrics, int width) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\\R", -1)) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                String candidate = line.isEmpty() ? word : line + " " + word;
                if (metrics.stringWidth(candidate) <= width || line.isEmpty()) {
                    line.setLength(0);
                    line.append(candidate);
                } else {
                    lines.add(line.toString());
                    line.setLength(0);
                    line.append(word);
                }
            }
            lines.add(line.toString());
        }
        return lines;
    }
}
