package com.aresstack.spaceharvester.app.ui.markdown;

import com.aresstack.spaceharvester.application.diagrams.Diagrams;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;

/**
 * draw.io-Diagramme in der Chat-Antwort (Angelo 24.11.2026): dieselbe Bibliothek wie Seiten und Exporte, drawio-java
 * auf GraalJS über {@link Diagrams#drawio}; das SVG rastert {@link SvgImageRenderer} wie jedes SVG-Bild der Antwort.
 * Was drawio-java nicht vollständig zeichnen kann, scheitert mit dem Grund aus {@link Diagrams.Rendering#problem()};
 * die Blase zeigt dann den Quelltext.
 */
final class DrawioImageRenderer implements MermaidImageRenderer {

    private final MermaidImageRenderer svg;

    DrawioImageRenderer(MermaidImageRenderer svg) {
        this.svg = svg;
    }

    @Override
    public BufferedImage render(String diagramCode, int width) {
        Diagrams.Rendering rendering = Diagrams.drawio(diagramCode.strip().getBytes(StandardCharsets.UTF_8));
        if (!rendering.drawn()) {
            throw new IllegalStateException(rendering.problem());
        }
        return svg.render(new String(rendering.content(), StandardCharsets.UTF_8), width);
    }

    /**
     * Ob ein Codeblock ein draw.io-Diagramm ist: Sprache {@code drawio}, {@code draw.io}, {@code mxgraph} oder
     * {@code mxfile}, oder ein XML-Block (auch ohne Sprache), dessen Wurzel {@code <mxfile} oder {@code <mxGraphModel}
     * ist.
     */
    static boolean isDrawioBlock(String language, String code) {
        return com.aresstack.spaceharvester.document.DrawioDiagramRenderer.isDrawioFence(language, code);
    }
}
