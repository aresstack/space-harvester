package com.aresstack.spaceharvester.application.diagrams;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class DiagramsTest {

    static final String MXFILE = "<mxfile><diagram name=\"Ablauf\"><mxGraphModel><root><mxCell id=\"0\"/>"
            + "<mxCell id=\"1\" parent=\"0\"/><mxCell id=\"2\" value=\"Start\" vertex=\"1\" parent=\"1\">"
            + "<mxGeometry x=\"10\" y=\"10\" width=\"80\" height=\"40\" as=\"geometry\"/></mxCell>"
            + "</root></mxGraphModel></diagram></mxfile>";

    @Test
    void drawsDrawioAsSvg() {
        Diagrams.Rendering rendering = Diagrams.drawio(MXFILE.getBytes(StandardCharsets.UTF_8));

        assertThat(rendering.drawn()).isTrue();
        assertThat(rendering.mediaType()).isEqualTo(Diagrams.SVG);
        assertThat(new String(rendering.content(), StandardCharsets.UTF_8)).contains("<svg", "Start");
    }

    @Test
    void anMxfileWithoutPageAsLanguageModelsWriteItIsDrawn() {
        // Echttest 04.12.2026 (gemma4:12b): <mxfile> mit <mxGraphModel> direkt darin, ohne <diagram>; drawio-java
        // meldete INVALID_DIAGRAM, und der Chat wich auf Mermaid aus.
        String pageless = "<mxfile host=\"65bd71104e\">\n  <mxGraphModel dx=\"1036\" dy=\"614\" grid=\"1\">\n"
                + "    <root><mxCell id=\"0\"/><mxCell id=\"1\" parent=\"0\"/>"
                + "<mxCell id=\"2\" value=\"Browser\" style=\"rounded=1;whiteSpace=wrap;html=1;\" vertex=\"1\" "
                + "parent=\"1\"><mxGeometry x=\"40\" y=\"180\" width=\"120\" height=\"60\" as=\"geometry\"/>"
                + "</mxCell></root>\n  </mxGraphModel>\n</mxfile>";

        Diagrams.Rendering rendering = Diagrams.drawio(pageless.getBytes(StandardCharsets.UTF_8));

        assertThat(rendering.problem()).isNull();
        assertThat(new String(rendering.content(), StandardCharsets.UTF_8)).contains("<svg", "Browser");
        assertThat(com.aresstack.spaceharvester.document.DrawioDiagramRenderer.withPage(pageless)).contains("<mxfile host=\"65bd71104e\"><diagram ")
                .endsWith("</diagram></mxfile>");
        assertThat(com.aresstack.spaceharvester.document.DrawioDiagramRenderer.withPage(MXFILE)).isSameAs(MXFILE);
    }

    @Test
    void theExportPathDrawsThePagelessFormToo() throws Exception {
        // Word und PDF zeichnen über DrawioDiagramRenderer.toSvg; die Seite ergänzt toSvg selbst (withPage).
        String pageless = MXFILE.replace("<diagram name=\"Ablauf\">", "").replace("</diagram>", "");
        assertThat(com.aresstack.spaceharvester.document.DrawioDiagramRenderer.toSvg(pageless)).contains("<svg");
    }

    @Test
    void reportsWhatCannotBeDrawnInsteadOfGuessing() {
        Diagrams.Rendering broken = Diagrams.drawio("kein Diagramm".getBytes(StandardCharsets.UTF_8));
        Diagrams.Rendering doctype = Diagrams.drawio(("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
                + MXFILE).getBytes(StandardCharsets.UTF_8));

        assertThat(broken.drawn()).isFalse();
        assertThat(broken.problem()).startsWith("draw.io nicht darstellbar");
        assertThat(doctype.drawn()).isFalse();
    }

    @Test
    void drawsMermaidAsPng() {
        Diagrams.Rendering rendering = Diagrams.mermaid("graph TD\n  A[Start] --> B[Ende]");

        assertThat(rendering.drawn()).isTrue();
        assertThat(rendering.mediaType()).isEqualTo(Diagrams.PNG);
        assertThat(rendering.content()).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
    }

    @Test
    void recognisesDrawioAttachmentsAndPreviewsLikeConfluence() {
        assertThat(Diagrams.isDrawio("application/vnd.jgraph.mxfile", "ablauf")).isTrue();
        assertThat(Diagrams.isDrawio("application/octet-stream", "ablauf.drawio")).isTrue();
        assertThat(Diagrams.isDrawio("image/png", "ablauf.png")).isFalse();
        assertThat(Diagrams.drawioName("ablauf.drawio")).isEqualTo("ablauf");
        assertThat(Diagrams.isDrawioPreview("ablauf.png", "ablauf")).isTrue();
        assertThat(Diagrams.isDrawioPreview("Ablauf.drawio.png", "ablauf")).isTrue();
        assertThat(Diagrams.isDrawioPreview("anderes.png", "ablauf")).isFalse();
    }
}
