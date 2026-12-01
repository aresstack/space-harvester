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
 * Die Gedanken des Modells als dezente Zeile im Verlauf (Angelo 30.11.2026): Was das Modell wirklich denkt, steht als
 * gedämpfte Schrift, nur echter Gedankentext des Dienstes, nie ein fester Satz. Solange das Modell denkt, läuft darunter
 * eine schmale klassische Fortschrittsleiste, über die ruhig ein einzelner heller Komet von vorne bis hinten zieht:
 * sanft anfahren, in der Mitte schneller, am Ende abbremsen, kurz am Rand verweilen (Angelo 01.12.2026). Ohne Gedanken
 * ist die Leiste allein die Arbeitsanzeige gleich nach dem Senden. Zugeklappt zeigt die Zeile den Anfang des Gedankens
 * mit „…“; ein Klick klappt den ganzen Text in der Schrift des Verlaufs auf, ein zweiter wieder zu (UX 30.11.2026).
 *
 * <p>Billig zu zeichnen (JFR 01.12.2026: der frühere Schimmer über den Glyphen kostete mit der Werkzeugblase 28 % des
 * Event-Threads): Die Schrift steht still, je Bild wird nur der Streifen neu gezeichnet, über den der Komet zieht, und
 * in der Pause am Rand gar nichts. Der Anfang des Gedankens wird nur bei neuem Text oder neuer Breite neu bestimmt.
 * Nur auf dem EDT.</p>
 */
final class ThoughtLine extends JComponent
        implements com.aresstack.enterpriseai.ui.comic.bubble.WidthAwareHeight {

    /** Abstand der Bilder, solange der Komet zieht; nur Schmuck, die Antwort hängt nie daran. */
    static final int FRAME_MILLIS = 40;
    /** So lange braucht der Komet einmal von vorne bis hinten. */
    static final int SWEEP_MILLIS = 1500;
    /** So lange verweilt er danach am Rand, bevor er wieder anfährt. */
    static final int PAUSE_MILLIS = 700;
    /** Länge des Kometen samt Schweif, in Pixeln, höchstens ein Viertel der Leiste. */
    private static final int COMET_LENGTH = 90;
    private static final float COMET_LENGTH_SHARE = 0.25f;
    /** Deckkraft der Leiste unter dem Kometen. */
    private static final float TRACK_ALPHA = 0.18f;
    /** Deckkraft der gedämpften Schrift. */
    private static final float TEXT_ALPHA = 0.55f;
    /** Höhe der Leiste, in Pixeln. */
    static final int BAR_HEIGHT = 4;
    /** Abstand zwischen Gedankentext und Leiste. */
    private static final int BAR_GAP = 3;
    private static final int MARGIN = 14;
    /** Abstand zwischen Dreieck und Text, wie bei „Erweitert“. */
    private static final int DISCLOSURE_GAP = 6;
    private static final int VERTICAL_MARGIN = 4;
    /** Mehr Zeichen als so viele je Pixel Breite passen nie in die zugeklappte Zeile; begrenzt die Suche nach „…“. */
    private static final int MIN_CHAR_PIXELS = 3;
    private static final String ELLIPSIS = "…";
    static final String EXPAND = "Gedanken aufklappen";
    static final String COLLAPSE = "Gedanken zuklappen";

    private final StringBuilder text = new StringBuilder();
    private final Timer comet;
    private final long started = System.currentTimeMillis();
    private boolean thinking = true;
    private boolean expanded;
    /** Zuletzt gezeichneter Kometenstreifen (x, Breite), damit nur er und der neue neu gezeichnet werden. */
    private int paintedCometX = -1;
    private int paintedCometWidth;
    /** Die zugeklappte Zeile für {@link #headLength}/{@link #headWidth}. */
    private String head = "";
    /** Ob {@link #head} gekürzt ist; ein „…“ im Gedankentext selbst zählt nicht. */
    private boolean headCut;
    private int headLength = -1;
    private int headWidth = -1;
    /** Das gemeinsame Auf-/Zuklapp-Dreieck (UX 30.11.2026), vor der Zeile, sobald es Gedanken gibt. */
    private final javax.swing.Icon disclosure = com.aresstack.spaceharvester.app.ui.Comic.disclosureIcon(() -> expanded);

    ThoughtLine() {
        setOpaque(false);
        setAlignmentX(LEFT_ALIGNMENT);
        setName("transcript.thought");
        comet = new Timer(FRAME_MILLIS, event -> advanceComet());
        comet.start();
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

    /**
     * Ein Stück Gedankentext des Modells. Die Höhe ändert sich nur mit dem ersten Stück oder aufgeklappt; sonst wird
     * nur die Textzeile neu gezeichnet, ohne den ganzen Verlauf neu zu vermessen.
     */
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
        if (first || expanded) {
            revalidate();
            repaint();
        } else if (headLength < 0 || !headCut) {
            // Nur solange der Anfang noch nicht voll ist, ändert sich die sichtbare Zeile.
            repaint(0, 0, getWidth(), textBottom());
        }
    }

    /** Das Modell denkt nicht mehr (Antwort schreibt oder der Zug endet): die Leiste verschwindet. */
    void stop() {
        if (!thinking) {
            return;
        }
        thinking = false;
        comet.stop();
        revalidate();
        repaint();
    }

    boolean thinking() {
        return thinking;
    }

    /** Ob der Komet gerade läuft (für Tests). */
    boolean shimmering() {
        return comet.isRunning();
    }

    /**
     * Verlässt die Zeile den Verlauf (Chat gewechselt, neuer Chat, Verlauf neu aufgebaut), hält der Komet an. Sonst
     * lief sein Zeitgeber weiter, wenn der Zug vom Verlauf gelöst wurde, bevor die Antwort schrieb: Die Antwort endet
     * dann ohne {@link #stop()}, und der Zeitgeber feuerte bis zum Neustart auf dem Event-Thread.
     */
    @Override
    public void removeNotify() {
        comet.stop();
        super.removeNotify();
    }

    /** Kommt die Zeile zurück in einen sichtbaren Verlauf, solange das Modell noch denkt, läuft der Komet weiter. */
    @Override
    public void addNotify() {
        super.addNotify();
        if (thinking) {
            comet.start();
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
        int height = 2 * VERTICAL_MARGIN;
        if (!text.isEmpty()) {
            FontMetrics metrics = getFontMetrics(thoughtFont());
            int inner = Math.max(1, width - 2 * MARGIN);
            int lines = expanded ? wrap(text.toString().strip(), metrics, Math.max(1, inner - textIndent())).size() : 1;
            height += lines * metrics.getHeight();
            if (thinking) {
                height += BAR_GAP;
            }
        }
        if (thinking) {
            height += BAR_HEIGHT;
        }
        return height;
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

    /**
     * Wo der Komet im Zyklus steht: Anteil 0..1 seines Weges, sanft an- und abgebremst (Sinus), oder {@code -1} in der
     * Pause am Rand.
     */
    static float cometPosition(long elapsedMillis) {
        long inCycle = Math.floorMod(elapsedMillis, (long) SWEEP_MILLIS + PAUSE_MILLIS);
        if (inCycle >= SWEEP_MILLIS) {
            return -1f;
        }
        double linear = inCycle / (double) SWEEP_MILLIS;
        return (float) ((1 - Math.cos(Math.PI * linear)) / 2);
    }

    /** Ein Schritt des Kometen: zeichnet nur den alten und den neuen Streifen neu, in der Pause nichts. */
    private void advanceComet() {
        if (!isShowing()) {
            return;
        }
        int[] now = cometSpan();
        if (now == null && paintedCometX < 0) {
            return;
        }
        int y = barY();
        if (paintedCometX >= 0) {
            repaint(paintedCometX, y, paintedCometWidth, BAR_HEIGHT);
        }
        if (now != null) {
            repaint(now[0], y, now[1], BAR_HEIGHT);
        }
    }

    /** Der sichtbare Streifen des Kometen (x, Breite) innerhalb der Leiste, oder {@code null} in der Pause. */
    private int[] cometSpan() {
        float position = cometPosition(System.currentTimeMillis() - started);
        if (position < 0) {
            return null;
        }
        int width = trackWidth();
        int length = cometLength(width);
        int head = MARGIN + Math.round(position * (width + length));
        int from = Math.max(MARGIN, head - length);
        int to = Math.min(MARGIN + width, head);
        return to > from ? new int[]{from, to - from} : null;
    }

    private int trackWidth() {
        return Math.max(1, getWidth() - 2 * MARGIN);
    }

    private static int cometLength(int trackWidth) {
        return Math.max(BAR_HEIGHT * 2, Math.min(COMET_LENGTH, Math.round(trackWidth * COMET_LENGTH_SHARE)));
    }

    /** Unterkante der Textzeile(n). */
    private int textBottom() {
        if (text.isEmpty()) {
            return VERTICAL_MARGIN;
        }
        return thinking ? barY() - BAR_GAP : getHeight() - VERTICAL_MARGIN;
    }

    private int barY() {
        return getHeight() - VERTICAL_MARGIN - BAR_HEIGHT;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color base = getForeground();
            java.awt.Rectangle clip = g.getClipBounds();
            if (thinking && (clip == null || clip.y + clip.height > barY())) {
                paintBar(g, base);
            }
            if (text.isEmpty() || (clip != null && clip.y >= textBottom())) {
                return;
            }
            g.setFont(thoughtFont());
            FontMetrics metrics = g.getFontMetrics();
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, TEXT_ALPHA));
            disclosure.paintIcon(this, g, MARGIN,
                    VERTICAL_MARGIN + (metrics.getHeight() - disclosure.getIconHeight()) / 2);
            g.translate(textIndent(), 0);
            int width = Math.max(1, trackWidth() - textIndent());
            List<String> lines = expanded ? wrap(text.toString().strip(), metrics, width) : List.of(head(metrics, width));
            int y = VERTICAL_MARGIN + metrics.getAscent();
            g.setColor(base);
            for (String line : lines) {
                g.drawString(line, MARGIN, y);
                y += metrics.getHeight();
            }
        } finally {
            g.dispose();
        }
    }

    /** Die Leiste und darauf der Komet: ein heller Kopf mit nach hinten auslaufendem Schweif. */
    private void paintBar(Graphics2D g, Color base) {
        int width = trackWidth();
        int y = barY();
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, TRACK_ALPHA));
        g.setColor(base);
        g.fillRoundRect(MARGIN, y, width, BAR_HEIGHT, BAR_HEIGHT, BAR_HEIGHT);
        int[] span = cometSpan();
        paintedCometX = span == null ? -1 : span[0];
        paintedCometWidth = span == null ? 0 : span[1];
        if (span == null) {
            return;
        }
        float position = cometPosition(System.currentTimeMillis() - started);
        int length = cometLength(width);
        float headX = MARGIN + position * (width + length);
        Color clear = new Color(base.getRed(), base.getGreen(), base.getBlue(), 0);
        g.setComposite(AlphaComposite.SrcOver);
        g.setPaint(new GradientPaint(headX - length, 0, clear, headX, 0, base));
        g.fillRoundRect(span[0], y, span[1], BAR_HEIGHT, BAR_HEIGHT, BAR_HEIGHT);
    }

    /**
     * Die zugeklappte Zeile, nur bei neuem Text oder neuer Breite neu bestimmt. Ist sie bei gleicher Breite schon
     * gekürzt, ändert weiterer Text nichts mehr an ihr.
     */
    String head(FontMetrics metrics, int width) {
        if (headLength != text.length() || headWidth != width) {
            if (!(headWidth == width && headCut && headLength >= 0)) {
                int limit = Math.max(1, width / MIN_CHAR_PIXELS) + 1;
                StringBuilder start = new StringBuilder();
                boolean more = normalizedPrefix(text, limit, start);
                String shown = head(start.toString(), metrics, width, more);
                headCut = more || !shown.equals(start.toString());
                head = shown;
            }
            headLength = text.length();
            headWidth = width;
        }
        return head;
    }

    /**
     * Schreibt höchstens {@code limit} Zeichen vom Anfang des Textes nach {@code out}, Leerraum dabei zu einem
     * Leerzeichen zusammengefasst und vorn weggelassen; liefert, ob danach noch Text folgt.
     */
    static boolean normalizedPrefix(CharSequence text, int limit, StringBuilder out) {
        boolean space = false;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            if (Character.isWhitespace(c)) {
                space = out.length() > 0;
                continue;
            }
            if (out.length() + (space ? 1 : 0) >= limit) {
                return true;
            }
            if (space) {
                out.append(' ');
                space = false;
            }
            out.append(c);
        }
        return false;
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
        return head(text, metrics, width, false);
    }

    /** Wie oben; {@code cut}: der Text ist schon gekürzt und bekommt in jedem Fall „…“. */
    private static String head(String text, FontMetrics metrics, int width, boolean cut) {
        if (!cut && metrics.stringWidth(text) <= width) {
            return text;
        }
        int low = 0;
        int high = text.length();
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (metrics.stringWidth(text.substring(0, middle) + ELLIPSIS) <= width) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return text.substring(0, low).stripTrailing() + ELLIPSIS;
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
