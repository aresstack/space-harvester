package com.aresstack.spaceharvester.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class OfflineRenderersTest {

    @Test
    void mermaidBecomesAPictureWithoutBrowserOrNetwork() {
        BufferedImage image = new AresStackMermaidImageRenderer().render("graph TD\n  A[Start] --> B[Ende]", 600);

        assertThat(image).isNotNull();
        assertThat(image.getWidth()).isPositive();
        assertThat(image.getHeight()).isPositive();
    }

    @Test
    void svgFiguresAreRasterizedAndScriptsDropped() {
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"120\" height=\"60\">"
                + "<script>alert(1)</script><rect x=\"10\" y=\"10\" width=\"100\" height=\"40\" fill=\"#4472c4\"/></svg>";
        ExportGraphics graphics = ExportGraphics.rendering();
        graphics.with(List.of(ExportImage.loaded("bild.svg", "Bild", svg.getBytes(StandardCharsets.UTF_8))));

        assertThat(graphics.image("bild.svg", "Bild")).isNotNull();
        assertThat(graphics.mermaid("graph LR\n  A --> B")).isNotNull();
        assertThat(graphics.problems()).isEmpty();
    }

    /** draw.io ohne Seite, wie Sprachmodelle es schreiben (Echttest 04.12.2026). */
    static final String PAGELESS_MXFILE = "<mxfile host=\"x\"><mxGraphModel><root><mxCell id=\"0\"/><mxCell id=\"1\" parent=\"0\"/>"
            + "<mxCell id=\"2\" value=\"Browser\" style=\"rounded=1;whiteSpace=wrap;\" vertex=\"1\" parent=\"1\">"
            + "<mxGeometry x=\"40\" y=\"40\" width=\"120\" height=\"60\" as=\"geometry\"/></mxCell></root>"
            + "</mxGraphModel></mxfile>";

    @Test
    void drawioFencesBecomePicturesLikeMermaid() {
        // Angelo 04.12.2026: draw.io überall gezeichnet, auch in Word und PDF.
        ExportGraphics graphics = ExportGraphics.rendering();

        assertThat(graphics.fence("drawio", PAGELESS_MXFILE)).isNotNull();
        assertThat(graphics.fence("xml", "<project/>")).isNull();
        assertThat(ExportGraphics.isDiagramFence("xml", "<?xml version=\"1.0\"?>\n" + PAGELESS_MXFILE)).isTrue();
        assertThat(ExportGraphics.isDiagramFence("java", PAGELESS_MXFILE)).isFalse();
        assertThat(graphics.problems()).isEmpty();
        assertThat(graphics.fence("drawio", "<mxfile>kaputt")).isNull();
        assertThat(graphics.problems()).singleElement().asString().startsWith("draw.io-Diagramm: ")
                .endsWith("als Quelltext übernommen");
    }
}
