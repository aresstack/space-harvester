package com.aresstack.spaceharvester.document;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.PDFTextStripperByArea;
import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PdfTextLayerTest {

    @Test
    void theTextIsFoundWhereTheBlockIs() throws IOException {
        byte[] pdf = page(0, List.of(
                new PdfTextLayer.Block("Bescheid über Größe", 0.1f, 0.1f, 0.6f, 0.13f),
                new PdfTextLayer.Block("Mit freundlichen Grüßen", 0.1f, 0.8f, 0.5f, 0.83f)));

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(document))
                    .contains("Bescheid über Größe").contains("Mit freundlichen Grüßen");
            PDRectangle box = document.getPage(0).getCropBox();
            PDFTextStripperByArea area = new PDFTextStripperByArea();
            area.addRegion("oben", new Rectangle2D.Float(0, 0, box.getWidth(), box.getHeight() / 2));
            area.addRegion("unten", new Rectangle2D.Float(0, box.getHeight() / 2, box.getWidth(), box.getHeight() / 2));
            area.extractRegions(document.getPage(0));
            assertThat(area.getTextForRegion("oben")).contains("Bescheid").doesNotContain("Grüßen");
            assertThat(area.getTextForRegion("unten")).contains("Grüßen").doesNotContain("Bescheid");
        }
    }

    @Test
    void aRotatedPageKeepsTheReadingOrder() throws IOException {
        for (int rotation : new int[] {90, 180, 270}) {
            byte[] pdf = page(rotation, List.of(
                    new PdfTextLayer.Block("Erste Zeile", 0.1f, 0.1f, 0.5f, 0.13f),
                    new PdfTextLayer.Block("Letzte Zeile", 0.1f, 0.8f, 0.5f, 0.83f)));

            try (PDDocument document = Loader.loadPDF(pdf)) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setSortByPosition(true);
                String text = stripper.getText(document);
                assertThat(text).as("gedreht um %d°", rotation).contains("Erste Zeile").contains("Letzte Zeile");
                assertThat(text.indexOf("Erste")).as("gedreht um %d°", rotation).isLessThan(text.indexOf("Letzte"));
            }
        }
    }

    @Test
    void aLongBlockIsWrappedToFillItsHeight() throws IOException {
        String text = "Dies ist ein langer Absatz, der in einem schmalen Block mehrere Zeilen braucht, damit er lesbar bleibt.";
        byte[] pdf = page(0, List.of(new PdfTextLayer.Block(text, 0.1f, 0.1f, 0.3f, 0.3f)));

        try (PDDocument document = Loader.loadPDF(pdf)) {
            String extracted = new PDFTextStripper().getText(document);
            assertThat(extracted.lines().filter(line -> !line.isBlank()).count()).isGreaterThan(1);
            assertThat(extracted.replaceAll("\\s+", " ").strip()).isEqualTo(text);
        }
    }

    @Test
    void charactersWithoutFontDoNotBreakThePage() throws IOException {
        byte[] pdf = page(0, List.of(new PdfTextLayer.Block("Aktenzeichen 中文 4711", 0.1f, 0.1f, 0.6f, 0.13f)));

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(document)).contains("Aktenzeichen").contains("4711");
        }
    }

    private static byte[] page(int rotation, List<PdfTextLayer.Block> blocks) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            page.setRotation(rotation);
            document.addPage(page);
            PdfTextLayer.write(document, 0, blocks);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }
}
