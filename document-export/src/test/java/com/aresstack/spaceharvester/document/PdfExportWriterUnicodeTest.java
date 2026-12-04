package com.aresstack.spaceharvester.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** Zeichen außerhalb von WinAnsi, wie KI-Antworten sie liefern, erscheinen im PDF statt „?“. */
class PdfExportWriterUnicodeTest {

    private static PDDocument write(String markdown) throws IOException {
        ExportDocumentNode root = new ExportDocumentNode("Was bedeutet VWP?", markdown, List.of());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new PdfExportWriter().write(root, out);
        return Loader.loadPDF(out.toByteArray());
    }

    @Test
    void protectedHyphensNarrowSpacesQuotesAndArrowsAppearUnchanged() throws IOException {
        String markdown = "VWP ist die Abkürzung für das Vorhaben „Verwaltungsprozesse“ (oft "
                + "**VWP‑Vorhaben**), z. B. *Team 1 – Team 5* → Ziel.\n\n"
                + "- Azure‑AD‑Gruppen\n\n"
                + "```\nLead‑Developer ≤ 5\n```\n";
        try (PDDocument document = write(markdown)) {
            String text = new PDFTextStripper().getText(document);
            assertThat(text).contains("VWP‑Vorhaben", "„Verwaltungsprozesse“", "Azure‑AD‑Gruppen",
                    "Lead‑Developer", "≤", "→");
            assertThat(text.replace("Was bedeutet VWP?", "")).doesNotContain("?");
            assertThat(PdfSlidesWriterTest.fontNames(document)).isNotEmpty()
                    .allMatch(name -> name.contains("DejaVu"));
        }
    }

    @Test
    void aDrawioFenceBecomesAPictureInsteadOfCode() throws IOException {
        ExportGraphics graphics = ExportGraphics.rendering();
        ExportDocumentNode root = new ExportDocumentNode("Architektur", "Vorher\n\n```drawio\n"
                + OfflineRenderersTest.PAGELESS_MXFILE + "\n```\n\nNachher", List.of());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new PdfExportWriter(graphics).write(root, out);
        try (PDDocument document = Loader.loadPDF(out.toByteArray())) {
            String text = new PDFTextStripper().getText(document);
            assertThat(text).contains("Vorher", "Nachher").doesNotContain("mxCell");
        }
        assertThat(graphics.problems()).isEmpty();
    }
}
