package com.aresstack.spaceharvester.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** Folienbilder mit Vortragstext als PDF: je Folie eine Seite, der Text unter dem Bild. */
class PdfSlidesWriterTest {

    private static byte[] png(int width, int height, Color color) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static PDDocument write(List<PptxExportWriter.Slide> slides) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new PdfSlidesWriter().write(slides, out);
        return Loader.loadPDF(out.toByteArray());
    }

    @Test
    void eachSlideIsAPageWithItsPictureAndItsTextBelow() throws IOException {
        try (PDDocument document = write(List.of(
                new PptxExportWriter.Slide(png(1280, 720, Color.BLUE), "00:00:05", "Begrüßung und Ziel des Vortrags."),
                new PptxExportWriter.Slide(png(1280, 720, Color.RED), "00:03:12", "Architektur:\nDrei Schichten – "
                        + "„Größe“ zählt. 🙂"),
                new PptxExportWriter.Slide(png(1280, 720, Color.GREEN), null, null)))) {
            assertThat(document.getNumberOfPages()).isEqualTo(3);
            assertThat(document.getPage(0).getMediaBox().getWidth()).isEqualTo(PdfSlidesWriter.PAGE_WIDTH);
            assertThat(document.getPage(0).getMediaBox().getHeight()).as("Bild plus Textblock").isGreaterThan(540f);
            assertThat(document.getPage(2).getMediaBox().getHeight()).as("ohne Text nur das Bild").isEqualTo(540f);
            assertThat(document.getPage(0).getResources().getXObjectNames()).hasSize(1);
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(1);
            stripper.setEndPage(1);
            assertThat(stripper.getText(document)).contains("00:00:05", "Begrüßung und Ziel des Vortrags.");
            stripper.setStartPage(2);
            stripper.setEndPage(2);
            assertThat(stripper.getText(document)).contains("Architektur:", "Drei Schichten – „Größe“ zählt. ?");
        }
    }

    @Test
    void unicodeDashesSpacesAndQuotesFromTheModelAppearUnchangedInAnEmbeddedFont() throws IOException {
        String text = "VWP\u2011Vorhaben, z.\u202FB. Team\u00A01\u2009\u2013\u2009Team\u00A05 \u2192 \u201EFertig\u201C";
        try (PDDocument document = write(List.of(new PptxExportWriter.Slide(png(1280, 720, Color.BLUE), null,
                text)))) {
            assertThat(new PDFTextStripper().getText(document)).contains("VWP\u2011Vorhaben", "\u2192", "\u201EFertig\u201C")
                    .doesNotContain("?");
            assertThat(fontNames(document)).isNotEmpty().allMatch(name -> name.contains("DejaVu"));
        }
    }

    @Test
    void anOverlongWordOfSupplementaryCharactersWrapsWithoutSplittingSurrogatePairs() throws IOException {
        String word = "\uD835\uDDD4".repeat(400);
        try (PDDocument document = write(List.of(new PptxExportWriter.Slide(png(1280, 720, Color.BLUE), null,
                word)))) {
            assertThat(document.getNumberOfPages()).isGreaterThanOrEqualTo(1);
        }
    }

    @Test
    void aCharacterOnlyInAnotherDejaVuCutIsShownInsteadOfReplaced() throws IOException {
        // U+1D5D4 (mathematische fette serifenlose Großbuchstabe A) hat nur DejaVu Sans Bold
        try (PDDocument document = write(List.of(new PptxExportWriter.Slide(png(1280, 720, Color.BLUE), null,
                "A \uD835\uDDD4 B")))) {
            assertThat(new PDFTextStripper().getText(document)).contains("\uD835\uDDD4").doesNotContain("?");
        }
    }

    static java.util.Set<String> fontNames(PDDocument document) throws IOException {
        java.util.Set<String> names = new java.util.TreeSet<>();
        for (org.apache.pdfbox.pdmodel.PDPage page : document.getPages()) {
            for (org.apache.pdfbox.cos.COSName name : page.getResources().getFontNames()) {
                names.add(page.getResources().getFont(name).getName());
            }
        }
        return names;
    }

    @Test
    void aVeryLongTextContinuesOnFollowingPagesInsteadOfBeingCut() throws IOException {
        String sentence = "Dieser Satz steht sehr oft im Vortragstext und füllt mehr als eine Seite. ";
        try (PDDocument document = write(List.of(new PptxExportWriter.Slide(png(1280, 720, Color.BLUE), "00:00:05",
                sentence.repeat(120) + "ENDE")))) {
            assertThat(document.getNumberOfPages()).isGreaterThan(1);
            for (int i = 0; i < document.getNumberOfPages(); i++) {
                assertThat(document.getPage(i).getMediaBox().getHeight())
                        .isLessThanOrEqualTo(PdfSlidesWriter.MAX_PAGE_HEIGHT + 1f);
            }
            assertThat(new PDFTextStripper().getText(document)).contains("ENDE");
        }
    }

    @Test
    void noSlidesOrAnUnreadablePictureAreRefused() {
        assertThatThrownBy(() -> new PdfSlidesWriter().write(List.of(), new ByteArrayOutputStream()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PdfSlidesWriter().write(List.of(new PptxExportWriter.Slide(new byte[] {1, 2, 3},
                null, null)), new ByteArrayOutputStream())).isInstanceOf(IOException.class);
    }
}
