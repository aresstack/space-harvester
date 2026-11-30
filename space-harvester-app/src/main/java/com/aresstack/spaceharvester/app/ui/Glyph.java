package com.aresstack.spaceharvester.app.ui;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import com.aresstack.spaceharvester.app.ui.theme.AppColors;

/**
 * Kleine Vektorsymbole für Icon-Knöpfe (16 × 16, skaliert mit der Bildschirmauflösung): Aktualisieren, Stift,
 * Papierkorb, Schlüssel, Mehr, Aufklappen (Pfeil rechts), Zuklappen (Pfeil unten),
 * Übernehmen (Haken), Verwerfen (Kreuz),
 * Alles zuklappen (Minus im Kasten), Fadenkreuz (aktuelles Dokument zeigen), Einpassen (Ecken), Tabelle (Raster),
 * Graph (verbundene Knoten), Graph erzeugen (Knoten mit Plus), Filter (Trichter), Zurück (Pfeil links), Nachbarn (Knoten mit Plus), Puls (Diagnose).
 * Bestandszeichen des Explorers wie bei OneDrive (Angelo, 13.11.2026): Wolke (nur in der Quelle), Haken im Kreis
 * (lokal und aktuell), Kreispfeile (wird geladen), Warndreieck (veraltet), Schloss (gesperrt), voller, halber und
 * leerer Kreis (Knoten mit Kindern, Spaces). Gemalt in der Vordergrundfarbe der Komponente, damit Hover und deaktiviert stimmen.
 */
public enum Glyph implements Icon {

    REFRESH, PENCIL, TRASH, KEY, MORE, EXPAND, COLLAPSE, ACCEPT, CANCEL, EXPORT, COLLAPSE_ALL, CROSSHAIR, FIT, TABLE,
    GRAPH, FILTER, BACK, NEIGHBOURS, BROOM, BOUNCE, EXPAND_ALL, PULSE,
    /** „Testsitzung starten“ (Proving Ground): ein Browserfenster mit Aufnahmepunkt. */
    SESSION,
    /** „Abschnitt als Testfall übernehmen“: eine Schere. */
    SCISSORS,
    /** „Passwort ändern“ einer Rolle (Proving Ground, Auftrag 3b): ein Schlüssel mit Kreispfeil (UX 30.11.2026). */
    KEY_CHANGE,
    /** „Alles auswählen“ (Kasten mit Haken, dahinter ein zweiter Kasten): neben der Überschrift des Explorers. */
    SELECT_ALL,
    /** Gegenstück zu {@link #SELECT_ALL}: derselbe Doppelkasten, vorne leer (nichts gewählt). */
    SELECT_NONE,
    /**
     * Derselbe Doppelkasten, vorne gefüllt wie das Kästchen „teilweise“ von
     * {@link com.aresstack.spaceharvester.app.ui.controls.PartialCheckMenuItem}: einiges gewählt.
     */
    SELECT_SOME,
    /** Stern-Umriss: kein Favorit bzw. „alle Knoten“; nachgezeichnet nach {@code SidebarIcons.star} des EAC. */
    STAR,
    /** Gelb gefüllter Stern: Favorit bzw. „nur Favoriten“. */
    STAR_FILLED,
    CLOUD, CHECK_CIRCLE, SYNC, WARNING, LOCK, CIRCLE_FULL, CIRCLE_HALF, CIRCLE_EMPTY,
    /** „Zusammenfassen“ (ADR 0030): drei Textzeilen, oben rechts ein Funkeln für die KI. */
    SUMMARIZE,
    /** „Neue Beziehung …“ und ähnliches Anlegen: ein Plus. */
    PLUS,
    /** „Synonyme vorschlagen“ (KI-Vorschlag): ein großes und ein kleines Funkeln. */
    SPARKLE,
    /** QR-Code (drei Suchmuster und ein paar Module): Zertifikat aus einem QR-Bild lesen (Strang ZX). */
    QR,
    /**
     * „Wissensgraph erzeugen“ (W5): drei verbundene Knoten, unten rechts ein Plus; bewusst ohne Funkeln, denn erzeugt
     * wird auch ohne KI.
     */
    GRAPH_PLUS,
    /**
     * „Alles zeigen“ bzw. „Zurück zur Gesamtsicht“ (W4b): vier Punkte auf einem Ring. Bewusst kein Pfeil, damit der
     * Knopf nicht mit „Zurück“ ({@link #BACK}) verwechselt wird.
     */
    OVERVIEW,
    /** „Vorwärts“ im Verlauf (Pfeil rechts), Gegenstück zu {@link #BACK}. */
    FORWARD,
    /** „Zurücknehmen“: ein Bogen nach links mit Pfeilspitze, wie Rückgängig in jedem Editor. */
    UNDO,
    /** Export a list of source references. */
    SOURCES_EXPORT,
    /**
     * „Baum mit der Leseansicht verknüpfen“ (Angelo 30.11.2026): zwei ineinandergreifende Kettenglieder, wie
     * „Link with Editor“ in Eclipse.
     */
    LINK,
    /**
     * „Programmsuche“ (#1486): spitze Klammern wie in Quelltext, unten rechts eine Lupe. Bewusst nicht die blanke Lupe
     * der Fußleiste, die nur im gezeigten Bereich sucht.
     */
    PROGRAM_SEARCH,
    /** „Als Wissensquelle hinzufügen“: ein Datenbankzylinder, unten rechts ein Plus. */
    SOURCE_ADD,
    /** Zeichenfläche (ADR 0045 §6): Auswählen (Mauspfeil). */
    POINTER,
    /** Zeichenfläche: Rechteck zeichnen. */
    RECTANGLE,
    /** Zeichenfläche: Ellipse zeichnen. */
    ELLIPSE,
    /** Zeichenfläche: Linie zeichnen. */
    LINE,
    /** Zeichenfläche: Text setzen (ein großes T). */
    TEXT,
    /** Zeichenfläche: Füllfarbe (gefülltes Quadrat). */
    FILL,
    /** Zeichenfläche: Linienfarbe (Quadrat mit dickem Rand). */
    STROKE,
    /** Eine linke Seitenleiste: ein Rahmen mit abgeteilter linker Spalte; das Symbol der Leiste in der Perlenkette. */
    SIDEBAR;

    private static final int SIZE = 16;
    /** Das Favoriten-Gelb des EAC ({@code ResearchUiPalette.FAVORITE_YELLOW}). */
    static final Color FAVORITE = AppColors.of("app.Glyph.favorite");
    static final Color FAVORITE_EDGE = AppColors.of("app.Glyph.favoriteEdge");

    @Override
    public void paintIcon(Component c, Graphics graphics, int x, int y) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.translate(x, y);
            Color color = c == null ? Comic.INK : c.isEnabled() ? c.getForeground() : Comic.LINE;
            g.setColor(color);
            g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (this) {
                case REFRESH -> {
                    g.draw(new Arc2D.Double(2.5, 2.5, 11, 11, 70, 280, Arc2D.OPEN));
                    Path2D head = new Path2D.Double();
                    head.moveTo(9.2, 0.8);
                    head.lineTo(12.4, 3.2);
                    head.lineTo(8.8, 5.2);
                    g.draw(head);
                }
                case PENCIL -> {
                    Path2D body = new Path2D.Double();
                    body.moveTo(3, 13);
                    body.lineTo(3.6, 10);
                    body.lineTo(11, 2.6);
                    body.lineTo(13.4, 5);
                    body.lineTo(6, 12.4);
                    body.closePath();
                    g.draw(body);
                    g.draw(new Line2D.Double(9.4, 4.2, 11.8, 6.6));
                }
                case POINTER -> {
                    Path2D arrow = new Path2D.Double();
                    arrow.moveTo(4, 2);
                    arrow.lineTo(4, 13);
                    arrow.lineTo(7, 10.2);
                    arrow.lineTo(9.2, 14.2);
                    arrow.lineTo(11, 13.2);
                    arrow.lineTo(8.8, 9.4);
                    arrow.lineTo(12.6, 9.2);
                    arrow.closePath();
                    g.draw(arrow);
                }
                case RECTANGLE -> g.draw(new Rectangle2D.Double(2.5, 4, 11, 8));
                case ELLIPSE -> g.draw(new Ellipse2D.Double(2, 3.5, 12, 9));
                case LINE -> g.draw(new Line2D.Double(3, 13, 13, 3));
                case TEXT -> {
                    g.draw(new Line2D.Double(3.5, 3, 12.5, 3));
                    g.draw(new Line2D.Double(8, 3, 8, 13.5));
                    g.draw(new Line2D.Double(6, 13.5, 10, 13.5));
                }
                case FILL -> g.fill(new RoundRectangle2D.Double(3, 3, 10, 10, 2, 2));
                case STROKE -> {
                    g.setStroke(new BasicStroke(2.6f));
                    g.draw(new Rectangle2D.Double(3.5, 3.5, 9, 9));
                }
                case TRASH -> {
                    g.draw(new Line2D.Double(2.5, 4, 13.5, 4));
                    g.draw(new Line2D.Double(6.2, 4, 6.8, 2.2));
                    g.draw(new Line2D.Double(9.8, 4, 9.2, 2.2));
                    g.draw(new Line2D.Double(6.8, 2.2, 9.2, 2.2));
                    g.draw(new RoundRectangle2D.Double(4, 4, 8, 10, 2, 2));
                    g.draw(new Line2D.Double(6.6, 6.8, 6.6, 11.4));
                    g.draw(new Line2D.Double(9.4, 6.8, 9.4, 11.4));
                }
                case KEY -> {
                    g.draw(new Ellipse2D.Double(1.8, 5, 6, 6));
                    g.draw(new Line2D.Double(7.8, 8, 14, 8));
                    g.draw(new Line2D.Double(11.5, 8, 11.5, 10.6));
                    g.draw(new Line2D.Double(13.6, 8, 13.6, 10));
                }
                case EXPAND -> {
                    Path2D arrow = new Path2D.Double();
                    arrow.moveTo(6, 4);
                    arrow.lineTo(10.5, 8);
                    arrow.lineTo(6, 12);
                    g.draw(arrow);
                }
                case COLLAPSE -> {
                    Path2D arrow = new Path2D.Double();
                    arrow.moveTo(4, 6);
                    arrow.lineTo(8, 10.5);
                    arrow.lineTo(12, 6);
                    g.draw(arrow);
                }
                case QR -> {
                    g.setStroke(new BasicStroke(1.3f));
                    g.draw(new Rectangle2D.Double(1.5, 1.5, 5, 5));
                    g.draw(new Rectangle2D.Double(9.5, 1.5, 5, 5));
                    g.draw(new Rectangle2D.Double(1.5, 9.5, 5, 5));
                    g.fill(new Rectangle2D.Double(3.3, 3.3, 1.6, 1.6));
                    g.fill(new Rectangle2D.Double(11.3, 3.3, 1.6, 1.6));
                    g.fill(new Rectangle2D.Double(3.3, 11.3, 1.6, 1.6));
                    g.fill(new Rectangle2D.Double(9.5, 9.5, 2, 2));
                    g.fill(new Rectangle2D.Double(12.5, 12.5, 2, 2));
                    g.fill(new Rectangle2D.Double(12.5, 9.5, 2, 2));
                    g.fill(new Rectangle2D.Double(9.5, 12.5, 2, 2));
                }
                case SUMMARIZE -> {
                    g.draw(new Line2D.Double(2, 6, 8.5, 6));
                    g.draw(new Line2D.Double(2, 9.5, 12, 9.5));
                    g.draw(new Line2D.Double(2, 13, 9.5, 13));
                    // Vierzackiges Funkeln, gefüllt.
                    Path2D spark = new Path2D.Double();
                    spark.moveTo(12.5, 0.8);
                    spark.quadTo(12.9, 2.9, 15, 3.3);
                    spark.quadTo(12.9, 3.7, 12.5, 5.8);
                    spark.quadTo(12.1, 3.7, 10, 3.3);
                    spark.quadTo(12.1, 2.9, 12.5, 0.8);
                    spark.closePath();
                    g.fill(spark);
                }
                case SESSION -> {
                    g.draw(new RoundRectangle2D.Double(1.5, 2.5, 13, 10.5, 2, 2));
                    g.draw(new Line2D.Double(1.5, 5.3, 14.5, 5.3));
                    g.fill(new Ellipse2D.Double(5.4, 6.8, 5.2, 5.2));
                }
                case KEY_CHANGE -> {
                    // kleiner Schlüssel unten links, darüber rechts ein Kreispfeil
                    g.draw(new Ellipse2D.Double(1.5, 9, 4.6, 4.6));
                    g.draw(new Line2D.Double(6.1, 11.3, 10.5, 11.3));
                    g.draw(new Line2D.Double(8.6, 11.3, 8.6, 13.4));
                    g.draw(new Line2D.Double(10.3, 11.3, 10.3, 12.8));
                    g.draw(new Arc2D.Double(7.5, 1.2, 7, 7, 100, 260, Arc2D.OPEN));
                    Path2D head = new Path2D.Double();
                    head.moveTo(9.6, 0.4);
                    head.lineTo(11.6, 1.6);
                    head.lineTo(10.0, 3.4);
                    g.draw(head);
                }
                case SCISSORS -> {
                    g.draw(new Ellipse2D.Double(1.8, 9.6, 4.4, 4.4));
                    g.draw(new Ellipse2D.Double(9.8, 9.6, 4.4, 4.4));
                    g.draw(new Line2D.Double(5.4, 10.2, 12.4, 1.8));
                    g.draw(new Line2D.Double(10.6, 10.2, 3.6, 1.8));
                }
                case PULSE -> {
                    // Pulslinie für die Diagnose: flach, Ausschlag hoch und tief, flach.
                    Path2D pulse = new Path2D.Double();
                    pulse.moveTo(1, 8.5);
                    pulse.lineTo(4.5, 8.5);
                    pulse.lineTo(6.5, 3.5);
                    pulse.lineTo(9.5, 13);
                    pulse.lineTo(11.5, 8.5);
                    pulse.lineTo(15, 8.5);
                    g.draw(pulse);
                }
                case ACCEPT -> {
                    Path2D tick = new Path2D.Double();
                    tick.moveTo(3, 8.5);
                    tick.lineTo(6.5, 12);
                    tick.lineTo(13, 4.5);
                    g.draw(tick);
                }
                case CANCEL -> {
                    g.draw(new Line2D.Double(4, 4, 12, 12));
                    g.draw(new Line2D.Double(12, 4, 4, 12));
                }
                case STAR, STAR_FILLED -> {
                    Path2D star = new Path2D.Double();
                    for (int i = 0; i < 10; i++) {
                        double radius = i % 2 == 0 ? 7.0 : 2.9;
                        double angle = Math.toRadians(-90 + i * 36);
                        double px = 8 + radius * Math.cos(angle);
                        double py = 8.6 + radius * Math.sin(angle);
                        if (i == 0) {
                            star.moveTo(px, py);
                        } else {
                            star.lineTo(px, py);
                        }
                    }
                    star.closePath();
                    g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    if (this == STAR_FILLED) {
                        g.setColor(FAVORITE);
                        g.fill(star);
                        g.setColor(FAVORITE_EDGE);
                    }
                    g.draw(star);
                }
                case SOURCES_EXPORT -> {
                    for (int row = 0; row < 3; row++) {
                        double rowY = 3.0 + 5.0 * row;
                        g.fill(new Ellipse2D.Double(1.0, rowY - 1.0, 2.0, 2.0));
                        g.draw(new Line2D.Double(5.0, rowY, row == 2 ? 9.0 : 14.0, rowY));
                    }
                    g.draw(new Line2D.Double(12.0, 8.5, 12.0, 15.0));
                    g.draw(new Line2D.Double(9.5, 12.5, 12.0, 15.0));
                    g.draw(new Line2D.Double(14.5, 12.5, 12.0, 15.0));
                }
                case PROGRAM_SEARCH -> {
                    Path2D left = new Path2D.Double();
                    left.moveTo(5, 2.5);
                    left.lineTo(1.5, 6);
                    left.lineTo(5, 9.5);
                    g.draw(left);
                    Path2D right = new Path2D.Double();
                    right.moveTo(8.5, 2.5);
                    right.lineTo(12, 6);
                    right.lineTo(10.6, 7.4);
                    g.draw(right);
                    g.draw(new Ellipse2D.Double(7, 8, 5, 5));
                    g.draw(new Line2D.Double(11.4, 12.4, 14.4, 15.2));
                }
                case SOURCE_ADD -> {
                    g.draw(new Ellipse2D.Double(1.5, 1.5, 9, 3.4));
                    Path2D body = new Path2D.Double();
                    body.moveTo(1.5, 3.2);
                    body.lineTo(1.5, 11.6);
                    body.curveTo(1.5, 13.4, 6.4, 14, 8.2, 13.1);
                    g.draw(body);
                    g.draw(new Line2D.Double(10.5, 3.2, 10.5, 8));
                    g.draw(new Arc2D.Double(1.5, 5.6, 9, 3.4, 180, 180, Arc2D.OPEN));
                    g.draw(new Line2D.Double(12.5, 9, 12.5, 15));
                    g.draw(new Line2D.Double(9.5, 12, 15.5, 12));
                }
                case EXPORT -> {
                    // Ablage mit Pfeil nach oben: etwas verlässt die App.
                    Path2D tray = new Path2D.Double();
                    tray.moveTo(2.5, 9.5);
                    tray.lineTo(2.5, 13.5);
                    tray.lineTo(13.5, 13.5);
                    tray.lineTo(13.5, 9.5);
                    g.draw(tray);
                    g.draw(new Line2D.Double(8, 10.5, 8, 2.2));
                    Path2D head = new Path2D.Double();
                    head.moveTo(5, 5.2);
                    head.lineTo(8, 2.2);
                    head.lineTo(11, 5.2);
                    g.draw(head);
                }
                case COLLAPSE_ALL -> {
                    g.draw(new RoundRectangle2D.Double(2.5, 2.5, 11, 11, 3, 3));
                    g.draw(new Line2D.Double(5.2, 8, 10.8, 8));
                }
                case EXPAND_ALL -> {
                    g.draw(new RoundRectangle2D.Double(2.5, 2.5, 11, 11, 3, 3));
                    g.draw(new Line2D.Double(5.2, 8, 10.8, 8));
                    g.draw(new Line2D.Double(8, 5.2, 8, 10.8));
                }
                case LINK -> {
                    // Zwei Glieder schräg nach rechts oben, das zweite greift in das erste.
                    for (double[] center : new double[][] {{5.6, 10.4}, {10.4, 5.6}}) {
                        java.awt.geom.AffineTransform turn = java.awt.geom.AffineTransform.getRotateInstance(
                                -Math.PI / 4, center[0], center[1]);
                        g.draw(turn.createTransformedShape(new RoundRectangle2D.Double(
                                center[0] - 4.6, center[1] - 2.3, 9.2, 4.6, 4.6, 4.6)));
                    }
                }
                case CROSSHAIR -> {
                    g.draw(new Ellipse2D.Double(3.5, 3.5, 9, 9));
                    g.fill(new Ellipse2D.Double(6.6, 6.6, 2.8, 2.8));
                    g.draw(new Line2D.Double(8, 0.8, 8, 3.5));
                    g.draw(new Line2D.Double(8, 12.5, 8, 15.2));
                    g.draw(new Line2D.Double(0.8, 8, 3.5, 8));
                    g.draw(new Line2D.Double(12.5, 8, 15.2, 8));
                }
                case FIT -> {
                    // Vier Ecken eines Rahmens: alles in die Fläche einpassen.
                    for (int[] k : new int[][] {{2, 2, 1, 1}, {14, 2, -1, 1}, {2, 14, 1, -1}, {14, 14, -1, -1}}) {
                        g.draw(new Line2D.Double(k[0], k[1], k[0] + 4 * k[2], k[1]));
                        g.draw(new Line2D.Double(k[0], k[1], k[0], k[1] + 4 * k[3]));
                    }
                }
                case SIDEBAR -> {
                    g.draw(new RoundRectangle2D.Double(2, 2.5, 12, 11, 2, 2));
                    g.draw(new Line2D.Double(6.2, 2.5, 6.2, 13.5));
                    g.draw(new Line2D.Double(3.6, 5.5, 4.6, 5.5));
                    g.draw(new Line2D.Double(3.6, 8, 4.6, 8));
                }
                case TABLE -> {
                    g.draw(new RoundRectangle2D.Double(2, 2.5, 12, 11, 2, 2));
                    g.draw(new Line2D.Double(2, 6.2, 14, 6.2));
                    g.draw(new Line2D.Double(2, 9.8, 14, 9.8));
                    g.draw(new Line2D.Double(7, 2.5, 7, 13.5));
                }
                case GRAPH -> {
                    g.draw(new Line2D.Double(4.5, 4.5, 11.5, 11.5));
                    g.draw(new Line2D.Double(4.5, 4.5, 11.5, 4.5));
                    g.fill(new Ellipse2D.Double(2.2, 2.2, 4.6, 4.6));
                    g.fill(new Ellipse2D.Double(9.2, 2.2, 4.6, 4.6));
                    g.fill(new Ellipse2D.Double(9.2, 9.2, 4.6, 4.6));
                }
                case FILTER -> {
                    Path2D funnel = new Path2D.Double();
                    funnel.moveTo(2, 3);
                    funnel.lineTo(14, 3);
                    funnel.lineTo(9.4, 8.6);
                    funnel.lineTo(9.4, 13.4);
                    funnel.lineTo(6.6, 11.8);
                    funnel.lineTo(6.6, 8.6);
                    funnel.closePath();
                    g.draw(funnel);
                }
                case BACK -> {
                    g.draw(new Line2D.Double(3, 8, 13.5, 8));
                    Path2D head = new Path2D.Double();
                    head.moveTo(7, 4);
                    head.lineTo(3, 8);
                    head.lineTo(7, 12);
                    g.draw(head);
                }
                case FORWARD -> {
                    g.draw(new Line2D.Double(2.5, 8, 13, 8));
                    Path2D head = new Path2D.Double();
                    head.moveTo(9, 4);
                    head.lineTo(13, 8);
                    head.lineTo(9, 12);
                    g.draw(head);
                }
                case UNDO -> {
                    Path2D arc = new Path2D.Double();
                    arc.moveTo(4, 6.5);
                    arc.lineTo(10, 6.5);
                    arc.curveTo(15, 6.5, 15, 13.5, 10, 13.5);
                    arc.lineTo(6, 13.5);
                    g.draw(arc);
                    Path2D head = new Path2D.Double();
                    head.moveTo(6.5, 3.5);
                    head.lineTo(3.5, 6.5);
                    head.lineTo(6.5, 9.5);
                    g.draw(head);
                }
                case OVERVIEW -> {
                    // Ein feiner Ring, darauf vier volle Punkte oben, rechts, unten und links.
                    g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.draw(new Ellipse2D.Double(3, 3, 10, 10));
                    for (double[] p : new double[][] {{8, 3}, {13, 8}, {8, 13}, {3, 8}}) {
                        g.fill(new Ellipse2D.Double(p[0] - 2.1, p[1] - 2.1, 4.2, 4.2));
                    }
                }
                case NEIGHBOURS -> {
                    // Ein Knoten, dessen Nachbarn dazukommen: Kreis mit Plus.
                    g.fill(new Ellipse2D.Double(1.8, 5.8, 4.4, 4.4));
                    g.draw(new Line2D.Double(6, 8, 9.2, 8));
                    g.draw(new Ellipse2D.Double(8.6, 3.6, 7, 7));
                    g.draw(new Line2D.Double(12.1, 5.4, 12.1, 8.8));
                    g.draw(new Line2D.Double(10.4, 7.1, 13.8, 7.1));
                }
                case BOUNCE -> {
                    // Abprallender Pfeil (Angelo 11.11.2026): schräg auf eine Kante, von dort zurück nach oben.
                    g.draw(new Line2D.Double(1.5, 14, 14.5, 14));
                    Path2D path = new Path2D.Double();
                    path.moveTo(2, 3);
                    path.lineTo(7.5, 12);
                    path.lineTo(13.5, 3.5);
                    g.draw(path);
                    Path2D head = new Path2D.Double();
                    head.moveTo(10.2, 3.2);
                    head.lineTo(13.5, 3.5);
                    head.lineTo(13.8, 6.8);
                    g.draw(head);
                }
                case BROOM -> {
                    // Stiel schräg von oben rechts, unten ein Fächer aus Borsten.
                    g.draw(new Line2D.Double(13.8, 1.6, 8.2, 7.8));
                    Path2D head = new Path2D.Double();
                    head.moveTo(6.4, 6.4);
                    head.lineTo(9.6, 9.6);
                    head.lineTo(6.2, 14.6);
                    head.lineTo(1.4, 9.8);
                    head.closePath();
                    g.draw(head);
                    g.draw(new Line2D.Double(7.9, 8.0, 3.8, 12.2));
                }
                case MORE -> {
                    for (double cx : new double[] {3, 8, 13}) {
                        g.fill(new Ellipse2D.Double(cx - 1.4, 6.6, 2.8, 2.8));
                    }
                }
                case CLOUD -> {
                    Path2D cloud = new Path2D.Double();
                    cloud.moveTo(4.5, 12.5);
                    cloud.lineTo(11.5, 12.5);
                    cloud.curveTo(14.6, 12.5, 14.6, 7.8, 11.5, 7.8);
                    cloud.curveTo(11.2, 4.2, 6.2, 3.6, 5.4, 7.2);
                    cloud.curveTo(2.2, 7.2, 2.0, 12.5, 4.5, 12.5);
                    cloud.closePath();
                    g.draw(cloud);
                }
                case CHECK_CIRCLE -> {
                    g.draw(new Ellipse2D.Double(1.5, 1.5, 13, 13));
                    Path2D tick = new Path2D.Double();
                    tick.moveTo(4.6, 8.3);
                    tick.lineTo(7.1, 10.8);
                    tick.lineTo(11.6, 5.6);
                    g.draw(tick);
                }
                case SYNC -> {
                    // Zwei Kreispfeile gegeneinander.
                    g.draw(new Arc2D.Double(2.5, 2.5, 11, 11, 20, 140, Arc2D.OPEN));
                    g.draw(new Arc2D.Double(2.5, 2.5, 11, 11, 200, 140, Arc2D.OPEN));
                    Path2D top = new Path2D.Double();
                    top.moveTo(1.6, 6.6);
                    top.lineTo(2.9, 3.2);
                    top.lineTo(6.0, 4.9);
                    g.draw(top);
                    Path2D bottom = new Path2D.Double();
                    bottom.moveTo(14.4, 9.4);
                    bottom.lineTo(13.1, 12.8);
                    bottom.lineTo(10.0, 11.1);
                    g.draw(bottom);
                }
                case WARNING -> {
                    Path2D triangle = new Path2D.Double();
                    triangle.moveTo(8, 2);
                    triangle.lineTo(14.5, 13.5);
                    triangle.lineTo(1.5, 13.5);
                    triangle.closePath();
                    g.draw(triangle);
                    g.draw(new Line2D.Double(8, 6.2, 8, 9.4));
                    g.fill(new Ellipse2D.Double(7.1, 10.6, 1.8, 1.8));
                }
                case LOCK -> {
                    g.draw(new RoundRectangle2D.Double(3, 7, 10, 7.5, 2.5, 2.5));
                    g.draw(new Arc2D.Double(5, 2, 6, 8, 0, 180, Arc2D.OPEN));
                    g.fill(new Ellipse2D.Double(7.1, 9.8, 1.8, 1.8));
                }
                case CIRCLE_FULL -> {
                    g.draw(new Ellipse2D.Double(2.5, 2.5, 11, 11));
                    g.fill(new Ellipse2D.Double(4.3, 4.3, 7.4, 7.4));
                }
                case CIRCLE_HALF -> {
                    g.draw(new Ellipse2D.Double(2.5, 2.5, 11, 11));
                    g.fill(new Arc2D.Double(4.3, 4.3, 7.4, 7.4, 90, 180, Arc2D.PIE));
                }
                case CIRCLE_EMPTY -> g.draw(new Ellipse2D.Double(2.5, 2.5, 11, 11));
                case GRAPH_PLUS -> {
                    g.draw(new Line2D.Double(3.6, 3.6, 10.4, 3.6));
                    g.draw(new Line2D.Double(3.6, 3.6, 3.6, 10.4));
                    g.fill(new Ellipse2D.Double(1.4, 1.4, 4.4, 4.4));
                    g.fill(new Ellipse2D.Double(8.2, 1.4, 4.4, 4.4));
                    g.fill(new Ellipse2D.Double(1.4, 8.2, 4.4, 4.4));
                    g.draw(new Line2D.Double(11.6, 8.4, 11.6, 14.8));
                    g.draw(new Line2D.Double(8.4, 11.6, 14.8, 11.6));
                }
                case PLUS -> {
                    g.draw(new Line2D.Double(8, 3, 8, 13));
                    g.draw(new Line2D.Double(3, 8, 13, 8));
                }
                case SPARKLE -> {
                    g.fill(sparkle(6.5, 9.5, 5.5));
                    g.fill(sparkle(12.5, 3.5, 2.8));
                }
                case SELECT_ALL -> {
                    // Zweiter Kasten hinten rechts oben, vorne der Kasten mit Haken.
                    selectBoxes(g);
                    Path2D check = new Path2D.Double();
                    check.moveTo(4, 9.6);
                    check.lineTo(6.2, 11.8);
                    check.lineTo(9.4, 7.2);
                    g.draw(check);
                }
                case SELECT_NONE -> selectBoxes(g);
                case SELECT_SOME -> g.fill(com.aresstack.spaceharvester.app.ui.controls.PartialCheckMenuItem
                        .partialMark(selectBoxes(g)));
            }
        } finally {
            g.dispose();
        }
    }

    /** Malt den Doppelkasten von {@link #SELECT_ALL} und liefert den vorderen Kasten. */
    private static RoundRectangle2D selectBoxes(Graphics2D g) {
        g.draw(new Line2D.Double(6, 1.5, 12.5, 1.5));
        g.draw(new Line2D.Double(14.5, 3.5, 14.5, 10));
        RoundRectangle2D front = new RoundRectangle2D.Double(1.5, 4.5, 10, 10, 2.5, 2.5);
        g.draw(front);
        return front;
    }

    /** Vierzackiges Funkeln um ({@code x}, {@code y}) mit Halbmesser {@code r}. */
    private static Path2D sparkle(double x, double y, double r) {
        double k = r * 0.16;
        Path2D spark = new Path2D.Double();
        spark.moveTo(x, y - r);
        spark.quadTo(x + k, y - k, x + r, y);
        spark.quadTo(x + k, y + k, x, y + r);
        spark.quadTo(x - k, y + k, x - r, y);
        spark.quadTo(x - k, y - k, x, y - r);
        spark.closePath();
        return spark;
    }

    @Override
    public int getIconWidth() {
        return SIZE;
    }

    @Override
    public int getIconHeight() {
        return SIZE;
    }
}
