package com.aresstack.spaceharvester.app.ui;

import com.aresstack.enterpriseai.ui.comic.bubble.ActivitySymbol;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * Ein Werkzeug-Symbol aus der Sammlung ({@link ToolSymbols}) zum Zeichnen auf der Werkzeugkarte. Das SVG wird je
 * Größe und Farbe einmal in ein Bild gerechnet (in der Pixeldichte des Bildschirms); jedes weitere Bild der
 * Schwingbewegung zeichnet nur noch dieses Bild. Nur auf dem EDT.
 */
final class SvgActivitySymbol implements ActivitySymbol {

    private final byte[] svg;
    private BufferedImage image;
    private int imagePixels = -1;
    private int imageColor;

    SvgActivitySymbol(byte[] svg) {
        this.svg = svg.clone();
    }

    @Override
    public void paint(Graphics2D graphics, int size, Color color) {
        // Pixeldichte aus der Länge der x-Achse, nicht aus scaleX: Das Schwingen dreht die Grafik, scaleX wäre dann
        // Bildschirmmaßstab mal cos(Winkel), und das Bild würde bei jedem Schritt neu aus dem SVG gerechnet.
        var transform = graphics.getTransform();
        double scale = Math.max(1d, Math.hypot(transform.getScaleX(), transform.getShearY()));
        int pixels = (int) Math.ceil(size * scale);
        if (image == null || imagePixels != pixels || imageColor != color.getRGB()) {
            image = com.aresstack.spaceharvester.mermaid.SvgRenderer.renderToBufferedImageForced(
                    ToolSymbolSvg.colored(svg, String.format("#%06x", color.getRGB() & 0xFFFFFF)), pixels);
            imagePixels = pixels;
            imageColor = color.getRGB();
        }
        if (image == null) {
            return;
        }
        Graphics2D copy = (Graphics2D) graphics.create();
        try {
            copy.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            copy.drawImage(image, -size / 2, -size / 2, size, size, null);
        } finally {
            copy.dispose();
        }
    }
}
