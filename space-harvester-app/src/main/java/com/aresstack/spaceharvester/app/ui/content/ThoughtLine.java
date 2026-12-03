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
 * gedämpfte Schrift, nur echter Gedankentext des Dienstes, nie ein fester Satz. Solange das Modell denkt, ist die
 * Überschrift selbst die Fortschrittsanzeige (Angelo 03.12.2026): Durch ihre grauen Buchstaben zieht ruhig ein
 * einzelner weißer Komet von vorne bis hinten, sanft anfahren, in der Mitte schneller, am Ende abbremsen, kurz am
 * Rand verweilen (Angelo 01.12.2026). Er hellt die Schrift auf, er macht sie nie dunkler. Überschrift ist die oberste
 * Zeile, zugeklappt wie aufgeklappt; der aufgeklappte Text darunter bleibt ruhig. Ohne Gedanken gibt es keine
 * Schrift, dann ist eine schmale Leiste mit ihrem Kometen allein die Arbeitsanzeige gleich nach dem Senden. Zugeklappt zeigt die Zeile den Anfang des Gedankens mit „…“; ein Klick
 * klappt den ganzen Text in der Schrift des Verlaufs auf, ein zweiter wieder zu (UX 30.11.2026).
 *
 * <p>Billig zu zeichnen (JFR 01.12.2026: der frühere Schimmer über den Glyphen kostete mit der Werkzeugblase 28 % des
 * Event-Threads): Je Bild wird nur der Streifen der Überschrift neu gezeichnet, über den der Komet zieht, und in der
 * Pause am Rand gar nichts. Der Anfang des Gedankens und der Umbruch werden nur bei neuem Text oder neuer Breite neu
 * bestimmt. Die Höhe hängt nicht am Kometen, das Ende des Denkens vermisst also nichts neu. Nur auf dem EDT.</p>
 */
final class ThoughtLine extends JComponent
        implements com.aresstack.enterpriseai.ui.comic.bubble.WidthAwareHeight {

    /** Abstand der Bilder, solange der Komet zieht; nur Schmuck, die Antwort hängt nie daran. */
    static final int FRAME_MILLIS = 40;
    /** So lange braucht der Komet einmal von vorne bis hinten. */
    static final int SWEEP_MILLIS = 1500;
    /** So lange verweilt er danach am Rand, bevor er wieder anfährt. */
    static final int PAUSE_MILLIS = 700;
    /** Länge des Kometen samt Schweif, in Pixeln, höchstens ein Viertel seines Weges. */
    private static final int COMET_LENGTH = 90;
    private static final float COMET_LENGTH_SHARE = 0.25f;
    /** Deckkraft der Leiste unter dem Kometen, solange es noch keine Gedanken gibt. */
    private static final float TRACK_ALPHA = 0.18f;
    /** Deckkraft der gedämpften Schrift. */
    private static final float TEXT_ALPHA = 0.55f;
    /**
     * Farbe des Kometen in der Schrift (Angelo 03.12.2026): Die graue Schrift wird im Lauf weiß, nicht schwarz, der
     * Lauf ist also heller als die Schrift und nie dunkler.
     */
    private static final Color TEXT_COMET =
            com.aresstack.spaceharvester.app.ui.theme.AppColors.of("app.ThoughtLine.comet");
    /** Höhe der Leiste, in Pixeln. */
    static final int BAR_HEIGHT = 4;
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
    /** Vergangene Zeit in Millisekunden; bestimmt allein, wo der Komet steht. */
    private final java.util.function.LongSupplier elapsed;
    private boolean thinking = true;
    private boolean expanded;
    /**
     * Der Bereich (von, bis), in dem seit dem letzten Schritt ein Komet gezeichnet wurde, oder {@code -1}: Nur er und
     * der neue Streifen werden neu gezeichnet. Gesammelt statt nur der letzte, damit auch ein Teilbild (Rollen des
     * Verlaufs) keinen hellen Rest stehen lässt.
     */
    private int cometDirtyFrom = -1;
    private int cometDirtyTo;
    /** Die zuletzt gezeichnete Überschrift und ihre Breite: der Weg des Kometen, sobald es Gedanken gibt. */
    private String headline = "";
    private int headlineWidth;
    /** Der aufgeklappte Umbruch für {@link #wrappedLength}/{@link #wrappedWidth}. */
    private List<String> wrapped = List.of();
    private int wrappedLength = -1;
    private int wrappedWidth = -1;
    /** Die zugeklappte Zeile für {@link #headLength}/{@link #headWidth}. */
    private String head = "";
    /** Ob {@link #head} gekürzt ist; ein „…“ im Gedankentext selbst zählt nicht. */
    private boolean headCut;
    private int headLength = -1;
    private int headWidth = -1;
    /** Das gemeinsame Auf-/Zuklapp-Dreieck (UX 30.11.2026), vor der Zeile, sobald es Gedanken gibt. */
    private final javax.swing.Icon disclosure = com.aresstack.spaceharvester.app.ui.Comic.disclosureIcon(() -> expanded);

    ThoughtLine() {
        this(sinceNow());
    }

    /** Mit eigener Uhr, damit Tests und Bilder den Kometen an eine feste Stelle setzen. */
    ThoughtLine(java.util.function.LongSupplier elapsed) {
        this.elapsed = elapsed;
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

    private static java.util.function.LongSupplier sinceNow() {
        long started = System.currentTimeMillis();
        return () -> System.currentTimeMillis() - started;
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

    /**
     * Das Modell denkt nicht mehr (Antwort schreibt oder der Zug endet): Der Komet verschwindet, die Schrift bleibt
     * ruhig stehen. Nur die Leiste ohne Gedanken gibt dabei ihre Höhe frei.
     */
    void stop() {
        if (!thinking) {
            return;
        }
        thinking = false;
        comet.stop();
        if (text.isEmpty()) {
            revalidate();
        }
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
            int lines = expanded ? wrapped(metrics, Math.max(1, inner - textIndent())).size() : 1;
            height += lines * metrics.getHeight();
        } else if (thinking) {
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

    /**
     * Ein Schritt des Kometen: zeichnet nur den Streifen neu, in dem er zuletzt stand, und den, in dem er jetzt steht;
     * in der Pause nichts.
     */
    private void advanceComet() {
        if (!isShowing()) {
            return;
        }
        int[] now = cometSpan(cometPosition(elapsed.getAsLong()));
        if (now != null) {
            markComet(now);
        }
        if (cometDirtyFrom < 0) {
            return;
        }
        repaint(cometDirtyFrom, cometRowY(), cometDirtyTo - cometDirtyFrom, cometRowHeight());
        cometDirtyFrom = -1;
    }

    /** Merkt den Streifen (x, Breite) als neu zu zeichnen. */
    private void markComet(int[] span) {
        int to = span[0] + span[1];
        cometDirtyTo = cometDirtyFrom < 0 ? to : Math.max(cometDirtyTo, to);
        cometDirtyFrom = cometDirtyFrom < 0 ? span[0] : Math.min(cometDirtyFrom, span[0]);
    }

    /** Der sichtbare Streifen des Kometen (x, Breite) auf seinem Weg, oder {@code null} in der Pause. */
    private int[] cometSpan(float position) {
        if (position < 0) {
            return null;
        }
        int start = trackX();
        int width = trackWidth();
        int head = Math.round(cometHead(position));
        int from = Math.max(start, head - cometLength(width));
        int to = Math.min(start + width, head);
        return to > from ? new int[]{from, to - from} : null;
    }

    /** Wo der Kopf des Kometen steht; er läuft um seine Länge über das Ende hinaus, damit der Schweif ausläuft. */
    private float cometHead(float position) {
        int width = trackWidth();
        return trackX() + position * (width + cometLength(width));
    }

    /** Der Weg des Kometen beginnt mit der Überschrift, ohne Gedanken mit der Leiste. */
    private int trackX() {
        return text.isEmpty() ? MARGIN : MARGIN + textIndent();
    }

    /** Der Weg des Kometen ist so breit wie die Überschrift, ohne Gedanken wie die Leiste. */
    private int trackWidth() {
        return text.isEmpty() ? innerWidth() : headlineWidth;
    }

    /** Die Zeile, durch die der Komet zieht: die Überschrift, ohne Gedanken die Leiste. */
    private int cometRowY() {
        return text.isEmpty() ? barY() : VERTICAL_MARGIN;
    }

    private int cometRowHeight() {
        return text.isEmpty() ? BAR_HEIGHT : getFontMetrics(thoughtFont()).getHeight();
    }

    private int innerWidth() {
        return Math.max(1, getWidth() - 2 * MARGIN);
    }

    private static int cometLength(int trackWidth) {
        return Math.max(BAR_HEIGHT * 2, Math.min(COMET_LENGTH, Math.round(trackWidth * COMET_LENGTH_SHARE)));
    }

    /** Unterkante der Textzeile(n). */
    private int textBottom() {
        return text.isEmpty() ? VERTICAL_MARGIN : getHeight() - VERTICAL_MARGIN;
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
            if (text.isEmpty()) {
                if (thinking) {
                    paintBar(g, base);
                }
                return;
            }
            g.setFont(thoughtFont());
            FontMetrics metrics = g.getFontMetrics();
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, TEXT_ALPHA));
            disclosure.paintIcon(this, g, MARGIN,
                    VERTICAL_MARGIN + (metrics.getHeight() - disclosure.getIconHeight()) / 2);
            int left = MARGIN + textIndent();
            int width = Math.max(1, innerWidth() - textIndent());
            List<String> lines = expanded ? wrapped(metrics, width) : List.of(head(metrics, width));
            java.awt.Rectangle clip = g.getClipBounds();
            int top = VERTICAL_MARGIN;
            g.setColor(base);
            for (String line : lines) {
                // Zieht nur der Komet, liegt allein die Überschrift im Bild: Der Rest wird nicht neu gezeichnet.
                if (clip == null || (top < clip.y + clip.height && top + metrics.getHeight() > clip.y)) {
                    g.drawString(line, left, top + metrics.getAscent());
                }
                top += metrics.getHeight();
            }
            if (!lines.get(0).equals(headline)) {
                headline = lines.get(0);
                headlineWidth = metrics.stringWidth(headline);
            }
            int[] comet = thinking ? startComet(g, TEXT_COMET) : null;
            if (comet != null) {
                // Dieselbe Überschrift noch einmal, nur im Streifen des Kometen und in seiner Farbe.
                g.clipRect(comet[0], VERTICAL_MARGIN, comet[1], metrics.getHeight());
                g.drawString(headline, left, VERTICAL_MARGIN + metrics.getAscent());
            }
        } finally {
            g.dispose();
        }
    }

    /** Ohne Gedanken: die Leiste und darauf der Komet. */
    private void paintBar(Graphics2D g, Color base) {
        int y = barY();
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, TRACK_ALPHA));
        g.setColor(base);
        g.fillRoundRect(MARGIN, y, innerWidth(), BAR_HEIGHT, BAR_HEIGHT, BAR_HEIGHT);
        int[] comet = startComet(g, base);
        if (comet != null) {
            g.fillRoundRect(comet[0], y, comet[1], BAR_HEIGHT, BAR_HEIGHT, BAR_HEIGHT);
        }
    }

    /**
     * Stellt den Kometen als Farbe ein, ein heller Kopf mit nach hinten auslaufendem Schweif, und liefert seinen
     * Streifen (x, Breite): Was der Aufrufer darin zeichnet, leuchtet wie der Komet. {@code null} in der Pause am Rand.
     */
    private int[] startComet(Graphics2D g, Color color) {
        float position = cometPosition(elapsed.getAsLong());
        int[] span = cometSpan(position);
        if (span == null) {
            return null;
        }
        markComet(span);
        float head = cometHead(position);
        Color clear = new Color(color.getRed(), color.getGreen(), color.getBlue(), 0);
        g.setComposite(AlphaComposite.SrcOver);
        g.setPaint(new GradientPaint(head - cometLength(trackWidth()), 0, clear, head, 0, color));
        return span;
    }

    /** Der aufgeklappte Umbruch, nur bei neuem Text oder neuer Breite neu bestimmt. */
    private List<String> wrapped(FontMetrics metrics, int width) {
        if (wrappedLength != text.length() || wrappedWidth != width) {
            wrapped = wrap(text.toString().strip(), metrics, width);
            wrappedLength = text.length();
            wrappedWidth = width;
        }
        return wrapped;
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
