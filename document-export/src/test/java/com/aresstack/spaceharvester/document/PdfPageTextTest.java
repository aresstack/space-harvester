package com.aresstack.spaceharvester.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.awt.Rectangle;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Markieren in der Vorschau trifft den Text dort, wo PDFBox ihn zeichnet, auch auf gedrehten Seiten. */
class PdfPageTextTest {

    private static final String WORD = "MMMM";
    private static final int DARK = 128;

    @ParameterizedTest(name = "/Rotate {0}, aufrecht gezeigt: {1}")
    @CsvSource({"0,false", "90,false", "180,false", "270,false", "90,true", "180,true", "270,true"})
    void selectionLiesOnTheDrawnText(int rotation, boolean upright) throws Exception {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            page.setRotation(rotation);
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 40);
                stream.setTextMatrix(upright ? Matrix.getRotateInstance(Math.toRadians(rotation), 200, 400)
                        : Matrix.getTranslateInstance(200, 400));
                stream.showText(WORD);
                stream.endText();
            }
            BufferedImage image = new PDFRenderer(document).renderImage(0, 1f);
            Rectangle ink = ink(image);
            PdfPageText text = PdfPageText.read(document, 0);
            double width = image.getWidth();
            double height = image.getHeight();

            assertThat(text.textAt(ink.getCenterX() / width, ink.getCenterY() / height)).isTrue();
            assertThat(text.textAt((ink.getMaxX() + 60) / width, (ink.getMaxY() + 60) / height)).isFalse();
            List<Rectangle2D> boxes = text.boxes(0, text.text().length());
            assertThat(boxes).hasSize(1);
            Rectangle2D box = boxes.get(0);
            Rectangle2D shown = new Rectangle2D.Double(box.getX() * width, box.getY() * height,
                    box.getWidth() * width, box.getHeight() * height);
            assertThat(shown.contains(ink.getCenterX(), ink.getCenterY())).isTrue();
            assertThat(text.copy(0, text.indexAt(ink.getCenterX() / width, ink.getCenterY() / height, false)))
                    .isEqualTo("MM");
        }
    }

    private static Rectangle ink(BufferedImage image) {
        Rectangle ink = null;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getRGB(x, y) & 0xff) < DARK) {
                    if (ink == null) {
                        ink = new Rectangle(x, y, 1, 1);
                    } else {
                        ink.add(x, y);
                    }
                }
            }
        }
        assertThat(ink).isNotNull();
        return ink;
    }
}
