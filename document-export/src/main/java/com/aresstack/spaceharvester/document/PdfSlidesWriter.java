package com.aresstack.spaceharvester.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Schreibt dieselben Folien wie {@link PptxExportWriter} als PDF: je Folie eine Seite, oben das Folienbild über die
 * ganze Breite, darunter Titel (etwa die Position im Video) und der Vortragstext. Die Seite ist so hoch wie Bild und
 * Text zusammen, damit kein Text abgeschnitten wird; ist er länger als eine Seite fassen darf, geht er auf
 * Folgeseiten ohne Bild weiter. Ohne Swing und ohne Netz.
 */
public final class PdfSlidesWriter {

    /** Breite der Seite in Punkt, wie die Folie der PPTX. */
    static final float PAGE_WIDTH = PptxExportWriter.SLIDE_WIDTH;
    static final float MARGIN = 36f;
    static final float TITLE_SIZE = 11f;
    static final float TEXT_SIZE = 14f;
    static final float LEADING = 19f;
    /** Höchste Seitenhöhe; darüber läuft der Text auf einer Folgeseite weiter. */
    static final float MAX_PAGE_HEIGHT = 1400f;

    /**
     * Schreibt die Folien nach {@code out}; {@code out} bleibt offen.
     *
     * @throws IOException wenn ein Bild unlesbar ist oder das Schreiben scheitert
     */
    public void write(List<PptxExportWriter.Slide> slides, OutputStream out) throws IOException {
        Objects.requireNonNull(slides, "slides");
        Objects.requireNonNull(out, "out");
        if (slides.isEmpty()) {
            throw new IllegalArgumentException("Keine Folien");
        }
        try (PDDocument document = new PDDocument()) {
            PdfFonts fonts = PdfFonts.dejaVu(document);
            for (PptxExportWriter.Slide slide : slides) {
                add(document, slide, fonts);
            }
            document.save(out);
        }
    }

    private static void add(PDDocument document, PptxExportWriter.Slide slide, PdfFonts fonts) throws IOException {
        PDFont bold = fonts.bold;
        PDImageXObject image;
        try {
            image = PDImageXObject.createFromByteArray(document, slide.image(), "slide");
        } catch (IllegalArgumentException e) {
            throw new IOException("Folienbild ist kein lesbares Bild", e);
        }
        if (image.getWidth() < 1 || image.getHeight() < 1) {
            throw new IOException("Folienbild ist kein lesbares Bild");
        }
        float imageHeight = PAGE_WIDTH * image.getHeight() / image.getWidth();
        String title = slide.title() == null ? "" : printable(slide.title().strip(), bold, fonts);
        List<Row> lines = rows(slide, fonts);
        boolean text = !title.isEmpty() || !lines.isEmpty();
        float titleHeight = title.isEmpty() ? 0 : LEADING;
        // So viele Zeilen, wie unter das Bild passen; der Rest folgt auf Seiten ohne Bild.
        int first = Math.max(0, Math.min(lines.size(),
                (int) ((MAX_PAGE_HEIGHT - imageHeight - 2 * MARGIN - titleHeight) / LEADING)));
        float height = imageHeight + (text ? 2 * MARGIN + titleHeight + first * LEADING : 0);
        PDPage page = new PDPage(new PDRectangle(PAGE_WIDTH, height));
        document.addPage(page);
        try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
            stream.drawImage(image, 0, height - imageHeight, PAGE_WIDTH, imageHeight);
            float baseline = height - imageHeight - MARGIN - TEXT_SIZE;
            if (!title.isEmpty()) {
                stream.setNonStrokingColor(0.45f, 0.45f, 0.45f);
                line(stream, fonts, title, bold, TITLE_SIZE, baseline);
                baseline -= LEADING;
            }
            stream.setNonStrokingColor(0f, 0f, 0f);
            for (int i = 0; i < first; i++) {
                line(stream, fonts, lines.get(i).text(), lines.get(i).font(), TEXT_SIZE, baseline);
                baseline -= LEADING;
            }
        }
        int perPage = (int) ((MAX_PAGE_HEIGHT - 2 * MARGIN) / LEADING);
        for (int from = first; from < lines.size(); from += perPage) {
            int to = Math.min(lines.size(), from + perPage);
            float rest = 2 * MARGIN + (to - from) * LEADING;
            PDPage more = new PDPage(new PDRectangle(PAGE_WIDTH, rest));
            document.addPage(more);
            try (PDPageContentStream stream = new PDPageContentStream(document, more)) {
                float baseline = rest - MARGIN - TEXT_SIZE;
                for (int i = from; i < to; i++) {
                    line(stream, fonts, lines.get(i).text(), lines.get(i).font(), TEXT_SIZE, baseline);
                    baseline -= LEADING;
                }
            }
        }
    }

    /** Eine Zeile des Vortragstexts mit ihrer Schrift. */
    private record Row(String text, PDFont font) {
    }

    /**
     * Die Zeilen des Vortragstexts: aus den Absätzen der Folie, hervorgehobene fett und vor jedem hervorgehobenen
     * (außer dem ersten) eine Leerzeile; ohne Absätze der Text der Notiz.
     */
    private static List<Row> rows(PptxExportWriter.Slide slide, PdfFonts fonts) throws IOException {
        PDFont regular = fonts.regular;
        PDFont bold = fonts.bold;
        float width = PAGE_WIDTH - 2 * MARGIN;
        List<Row> rows = new ArrayList<>();
        boolean paragraphs = slide.paragraphs().stream().anyMatch(paragraph -> !paragraph.text().isEmpty());
        if (!paragraphs) {
            if (slide.notes() != null && !slide.notes().isBlank()) {
                for (String text : wrap(printable(slide.notes().strip(), regular, fonts), fonts, regular, TEXT_SIZE, width)) {
                    rows.add(new Row(text, regular));
                }
            }
            return rows;
        }
        for (PptxExportWriter.Paragraph paragraph : slide.paragraphs()) {
            if (paragraph.text().isEmpty()) {
                continue;
            }
            PDFont font = paragraph.emphasis() ? bold : regular;
            if (paragraph.emphasis() && !rows.isEmpty()) {
                rows.add(new Row("", regular));
            }
            for (String text : wrap(printable(paragraph.text(), font, fonts), fonts, font, TEXT_SIZE, width)) {
                rows.add(new Row(text, font));
            }
        }
        return rows;
    }

    private static void line(PDPageContentStream stream, PdfFonts fonts, String text, PDFont font, float size,
                             float baseline) throws IOException {
        if (text.isEmpty()) {
            return;
        }
        stream.beginText();
        stream.newLineAtOffset(MARGIN, baseline);
        fonts.show(stream, text, font, size);
        stream.endText();
    }

    /** Bricht an Leerzeichen um; Absätze bleiben, ein überlanges Wort wird in der Zeile geteilt. */
    static List<String> wrap(String text, PdfFonts fonts, PDFont font, float size, float width) throws IOException {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\n", -1)) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.strip().split("\\s+")) {
                String candidate = line.isEmpty() ? word : line + " " + word;
                if (fonts.width(candidate, font, size) <= width) {
                    line.setLength(0);
                    line.append(candidate);
                    continue;
                }
                if (!line.isEmpty()) {
                    lines.add(line.toString());
                    line.setLength(0);
                }
                String rest = word;
                while (fonts.width(rest, font, size) > width && rest.codePointCount(0, rest.length()) > 1) {
                    int cut = rest.offsetByCodePoints(rest.length(), -1);
                    while (cut > 0 && fonts.width(rest.substring(0, cut), font, size) > width) {
                        int shorter = rest.offsetByCodePoints(cut, -1);
                        if (shorter == 0) {
                            break;
                        }
                        cut = shorter;
                    }
                    if (cut == 0) {
                        cut = rest.offsetByCodePoints(0, 1);
                    }
                    lines.add(rest.substring(0, cut));
                    rest = rest.substring(cut);
                }
                line.append(rest);
            }
            lines.add(line.toString());
        }
        return lines;
    }

    /**
     * Zeichen, die keine Schrift kennt (weder DejaVu noch eine Ersatzschrift), werden zu „?“; Tabulatoren und
     * Zeilenenden zu Leerraum.
     */
    static String printable(String text, PDFont font, PdfFonts fonts) {
        StringBuilder result = new StringBuilder(text.length());
        text.replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ').codePoints().forEach(point -> {
            if (point == '\n') {
                result.append('\n');
            } else if (Character.isISOControl(point)) {
                return;
            } else if (fonts.canShowAny(point, font)) {
                result.appendCodePoint(point);
            } else {
                result.append(PdfFonts.REPLACEMENT);
            }
        });
        return result.toString();
    }
}
