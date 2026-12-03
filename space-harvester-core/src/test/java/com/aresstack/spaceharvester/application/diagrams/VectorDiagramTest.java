package com.aresstack.spaceharvester.application.diagrams;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Export eines Diagramms als Rasterbild: groß genug zum Lesen, nie in der eingepassten Größe. */
class VectorDiagramTest {

    private static VectorDiagram diagram(int width, int height) {
        return VectorDiagram.of(("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"" + width + "\" height=\""
                + height + "\"><rect width=\"10\" height=\"10\" fill=\"#ff0000\"/></svg>")
                .getBytes(StandardCharsets.UTF_8)).orElseThrow();
    }

    @Test
    void aFittedDiagramIsExportedAtLeastAtTheExportScale() {
        VectorDiagram drawing = diagram(3000, 1000);

        assertThat(drawing.exportScale(0.2)).isEqualTo(VectorDiagram.EXPORT_SCALE);
        assertThat(drawing.export(0.2).getWidth()).isEqualTo(6000);
    }

    @Test
    void aZoomedInDiagramIsExportedAtItsZoom() {
        VectorDiagram drawing = diagram(300, 100);

        assertThat(drawing.export(3.0).getWidth()).isEqualTo(900);
    }

    @Test
    void aHugeDiagramStaysWithinThePixelLimit() {
        VectorDiagram drawing = diagram(20000, 20000);

        double scale = drawing.exportScale(1.0);
        assertThat(scale).isLessThan(1.0);
        assertThat(20000 * scale * 20000 * scale).isLessThanOrEqualTo(VectorDiagram.MAX_EXPORT_PIXELS + 1.0);
    }
}
