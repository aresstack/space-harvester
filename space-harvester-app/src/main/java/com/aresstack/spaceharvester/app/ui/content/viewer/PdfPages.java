package com.aresstack.spaceharvester.app.ui.content.viewer;

import com.aresstack.spaceharvester.document.PdfPageText;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.awt.image.BufferedImage;
import java.io.IOException;

/**
 * Ein PDF für das Anhang-Overlay: Apache PDFBox zeichnet jede Seite in ein {@link BufferedImage}. Nicht threadsicher;
 * das Overlay öffnet, zeichnet und schließt auf seinem einen Zeichen-Thread.
 *
 * <p>Kopie von {@code PdfPages} aus dem Enterprise AI Client (exedra ui.reader); geändert nur das Öffnen für PDFBox 3
 * ({@code Loader.loadPDF} statt {@code PDDocument.load}, weiterhin nur im Hauptspeicher).</p>
 */
final class PdfPages implements RenderedPages {

    /** Pixel einer gezeichneten Seite höchstens (begrenzt die Schärfe beim starken Zoomen, schützt den Speicher). */
    static final double MAX_PIXELS = 40_000_000d;

    private final PDDocument document;
    private final PDFRenderer renderer;

    private PdfPages(PDDocument document) {
        this.document = document;
        this.renderer = new PDFRenderer(document);
    }

    /** Öffnet das PDF; wirft mit lesbarem Grund (verschlüsselt, beschädigt). */
    static PdfPages open(byte[] pdf) throws IOException {
        try {
            return new PdfPages(Loader.loadPDF(pdf, "", null, null, IOUtils.createMemoryOnlyStreamCache()));
        } catch (InvalidPasswordException e) {
            throw new IOException("Das PDF ist mit einem Passwort geschützt", e);
        }
    }

    public int pageCount() {
        return document.getNumberOfPages();
    }

    /** Die größte Zeichenskala für die Seite innerhalb von {@link #MAX_PIXELS}. */
    public double maxScale(int page) {
        PDRectangle box = document.getPage(page).getCropBox();
        double area = Math.max(1d, box.getWidth() * box.getHeight());
        return Math.sqrt(MAX_PIXELS / area);
    }

    /** Die Seite (0-basiert) mit {@code scale} (1 = 72 dpi). */
    public BufferedImage render(int page, double scale) throws IOException {
        float effective = (float) Math.max(0.1, Math.min(scale, maxScale(page)));
        return renderer.renderImage(page, effective, ImageType.RGB);
    }

    /** Sucht den Auszug Seite für Seite im Text von PDFBox und rechnet die Zeichen in Rechtecke um. */
    @Override
    public Passage find(String excerpt) throws IOException {
        if (excerpt == null || excerpt.isBlank()) {
            return null;
        }
        for (int page = 0; page < document.getNumberOfPages(); page++) {
            PdfPageText text = PdfPageText.read(document, page);
            int[] found = Passages.locate(text.text(), excerpt, -1, -1);
            if (found != null) {
                PDRectangle box = document.getPage(page).getCropBox();
                return new Passage(page, text.boxes(found[0], found[1], box.getWidth(), box.getHeight()));
            }
        }
        return null;
    }

    /** Die Textebene der Seite (vorhanden oder aus der Texterkennung eingebaut); {@code null}, wenn sie leer ist. */
    @Override
    public SelectableText text(int page) throws IOException {
        PdfPageText text = PdfPageText.read(document, page);
        if (text.isBlank()) {
            return null;
        }
        PDRectangle box = document.getPage(page).getCropBox();
        // Die Lagen der Zeichen gelten für die gezeigte Seite, also nach /Rotate.
        boolean turned = document.getPage(page).getRotation() % 180 != 0;
        return new SelectableText(text, turned ? box.getHeight() : box.getWidth(),
                turned ? box.getWidth() : box.getHeight());
    }

    @Override
    public void close() throws IOException {
        document.close();
    }
}
