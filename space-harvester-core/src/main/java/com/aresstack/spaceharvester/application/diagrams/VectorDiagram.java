package com.aresstack.spaceharvester.application.diagrams;

import com.aresstack.spaceharvester.document.SvgDrawing;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

/**
 * Ein Diagramm als Vektorzeichnung für Oberflächen (Leseansicht, Bildbetrachter): Es wird bei jedem Maßstab direkt
 * gezeichnet ({@link #paint}), nie vorher in einer festen Breite gerastert. Damit bleibt etwa ein 3288 Pixel breites
 * draw.io-Diagramm bei jeder Vergrößerung so scharf wie im Browser. Quelle ist das SVG, das {@link Diagrams#drawio}
 * aus den Quelldaten zeichnet oder die Quelle selbst liefert; {@link #svg()} gibt es unverändert zum Speichern zurück.
 */
public final class VectorDiagram {

    /**
     * Ein Rasterbild zum Speichern oder Kopieren ist mindestens so viel größer als die Eigengröße (draw.io bietet
     * beim PNG-Export ebenfalls 200 % an): Ein großes Diagramm bleibt im Bildprogramm auch vergrößert lesbar, statt in
     * der gerade gezeigten (eingepassten, also verkleinerten) Größe gespeichert zu werden.
     */
    public static final double EXPORT_SCALE = 2.0;

    /**
     * Höchstens so viele Pixel hat ein Export (ARGB, 4 Byte je Pixel, also rund 256 MB): Ein riesiges Diagramm wird
     * dann so groß wie möglich gerastert, statt am Speicher zu scheitern und gar kein Bild zu liefern.
     */
    static final long MAX_EXPORT_PIXELS = 64L * 1024 * 1024;

    private final byte[] svg;
    private final SvgDrawing drawing;

    private VectorDiagram(byte[] svg, SvgDrawing drawing) {
        this.svg = svg;
        this.drawing = drawing;
    }

    /** Aus SVG-Bytes (UTF-8); leer, wenn es kein darstellbares SVG ist. */
    public static Optional<VectorDiagram> of(byte[] svg) {
        Objects.requireNonNull(svg, "svg");
        try {
            return Optional.of(new VectorDiagram(svg.clone(),
                    SvgDrawing.parse(new String(svg, StandardCharsets.UTF_8))));
        } catch (SvgDrawing.Unsupported | RuntimeException | LinkageError e) {
            return Optional.empty();
        }
    }

    /** Eigenbreite (Pixel bei Maßstab 1, wie im Browser bei 100 %). */
    public double width() {
        return drawing.width();
    }

    /** Eigenhöhe (Pixel bei Maßstab 1). */
    public double height() {
        return drawing.height();
    }

    /**
     * Zeichnet bei {@code scale} (1 = Eigengröße) ab dem Ursprung von {@code g}; Verschiebung und Ausschnitt von
     * {@code g} gelten, gezeichnet wird nur, was im Clip liegt. Der Zustand von {@code g} bleibt unverändert.
     */
    public void paint(Graphics2D g, double scale) {
        drawing.paint(g, scale);
    }

    /** Rasterbild in genau {@code width} Pixeln Breite (transparent), etwa für den Fließtext oder als PNG-Export. */
    public BufferedImage raster(int width) {
        return drawing.raster(width);
    }

    /**
     * Maßstab für einen Export: der gezeigte Maßstab, mindestens {@link #EXPORT_SCALE}, höchstens so groß, dass das
     * Bild {@link #MAX_EXPORT_PIXELS} nicht übersteigt.
     *
     * @param shownScale der Maßstab, in dem das Diagramm gerade zu sehen ist (1 = Eigengröße)
     */
    public double exportScale(double shownScale) {
        double wanted = Math.max(EXPORT_SCALE, shownScale);
        double largest = Math.sqrt(MAX_EXPORT_PIXELS / (width() * height()));
        return Math.min(wanted, largest);
    }

    /**
     * Rasterbild zum Speichern oder Kopieren in {@link #exportScale(double)}: scharf und groß genug für ein großes
     * Diagramm, unabhängig davon, wie klein es gerade eingepasst ist.
     */
    public BufferedImage export(double shownScale) {
        return raster(Math.max(1, (int) Math.round(width() * exportScale(shownScale))));
    }

    /** Das SVG selbst, etwa zum Speichern ohne Qualitätsverlust. */
    public byte[] svg() {
        return svg.clone();
    }
}
