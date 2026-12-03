package com.aresstack.spaceharvester.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.util.Matrix;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Schreibt erkannten Text als unsichtbare Textebene auf eine Seite (Darstellungsmodus „weder füllen noch umranden“),
 * wie ein durchsuchbares PDF: Das Bild bleibt, wie es war, aber Textauswahl, Suche, Tika und die Textpositionen von
 * PDFBox finden den Text an der Stelle, an der er im Bild steht. Schrift ist DejaVu Sans ({@link PdfFonts}), eingebettet
 * als Teilmenge, damit Umlaute und ß als Text herauskommen.
 *
 * <p>Ein Block ist ein Rechteck der gezeigten Seite (links oben 0/0, rechts unten 1/1, so wie die Seite gerendert
 * erscheint, also nach {@code /Rotate}) mit seinem Text. Ein Block mit mehreren Zeilen wird so umbrochen, dass seine
 * Zeilen das Rechteck in der Höhe füllen; jede Zeile wird auf die Breite des Rechtecks gestreckt. Die Positionen sind
 * damit zeilengenau, innerhalb einer Zeile verteilt die Streckung die Zeichen gleichmäßig.</p>
 */
public final class PdfTextLayer {

    /** Anteil der Zeilenhöhe, den die Schriftgröße einnimmt (der Rest ist Zeilenabstand). */
    static final float FONT_SHARE_OF_LINE = 0.8f;
    /** Anteil der Zeilenhöhe unter der Grundlinie (Unterlängen). */
    static final float DESCENT_SHARE_OF_LINE = 0.2f;
    /** Höchstens so viele Zeilen je Block; mehr kann eine Seite bei lesbarer Schrift nicht tragen. */
    static final int MAX_LINES_PER_BLOCK = 400;

    private PdfTextLayer() {
    }

    /**
     * Ein erkannter Textblock.
     *
     * @param text   der Text; {@code \n} trennt Zeilen, die das Modell selbst getrennt hat
     * @param left   linker Rand, 0 bis 1 der gezeigten Seitenbreite
     * @param top    oberer Rand, 0 bis 1 der gezeigten Seitenhöhe
     * @param right  rechter Rand
     * @param bottom unterer Rand
     */
    public record Block(String text, float left, float top, float right, float bottom) {

        public Block {
            text = text == null ? "" : text;
            left = clamp(left);
            top = clamp(top);
            right = Math.max(left, clamp(right));
            bottom = Math.max(top, clamp(bottom));
        }

        private static float clamp(float value) {
            return Float.isNaN(value) ? 0f : Math.max(0f, Math.min(1f, value));
        }
    }

    /**
     * Schreibt die Blöcke als unsichtbaren Text auf die Seite {@code pageIndex} (ab 0); der vorhandene Inhalt bleibt.
     */
    public static void write(PDDocument document, int pageIndex, List<Block> blocks) throws IOException {
        Objects.requireNonNull(document, "document");
        if (blocks == null || blocks.isEmpty()) {
            return;
        }
        PDPage page = document.getPage(pageIndex);
        PdfFonts fonts = PdfFonts.dejaVu(document);
        PDFont font = fonts.regular;
        View view = View.of(page);
        try (PDPageContentStream stream = new PDPageContentStream(document, page,
                PDPageContentStream.AppendMode.APPEND, true, true)) {
            for (Block block : blocks) {
                if (block.text().isBlank() || block.right() <= block.left() || block.bottom() <= block.top()) {
                    continue;
                }
                float width = (block.right() - block.left()) * view.width();
                float height = (block.bottom() - block.top()) * view.height();
                // Zeichen ohne Schrift (etwa chinesische in einer Modellantwort) werden zu „?“, wie in den
                // anderen PDF-Ausgaben; sonst bräche PDFBox beim Kodieren die ganze Seite ab.
                String text = PdfSlidesWriter.printable(block.text(), font, fonts);
                if (text.isBlank()) {
                    continue;
                }
                List<String> lines = fit(text, width, height, fonts, font);
                float lineHeight = height / lines.size();
                float size = lineHeight * FONT_SHARE_OF_LINE;
                if (size <= 0f) {
                    continue;
                }
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (line.isBlank()) {
                        continue;
                    }
                    float natural = fonts.width(line, font, size);
                    if (natural <= 0f) {
                        continue;
                    }
                    float baseline = block.top() * view.height() + (i + 1) * lineHeight
                            - lineHeight * DESCENT_SHARE_OF_LINE;
                    stream.beginText();
                    stream.setRenderingMode(RenderingMode.NEITHER);
                    stream.setTextMatrix(view.matrix(block.left() * view.width(), baseline));
                    stream.setHorizontalScaling(width / natural * 100f);
                    fonts.show(stream, line, font, size);
                    stream.endText();
                }
            }
        }
    }

    /**
     * Bricht {@code text} so um, dass die Zeilen bei einer Schrift, die die Höhe gleichmäßig füllt, in die Breite
     * passen: die kleinste Zeilenzahl, bei der der umbrochene Text nicht mehr Zeilen braucht.
     */
    static List<String> fit(String text, float width, float height, PdfFonts fonts, PDFont font) throws IOException {
        String[] given = text.strip().split("\\R");
        List<String> best = List.of(given);
        for (int count = Math.max(1, given.length); count <= MAX_LINES_PER_BLOCK; count++) {
            float size = height / count * FONT_SHARE_OF_LINE;
            List<String> wrapped = new ArrayList<>();
            for (String line : given) {
                wrapped.addAll(wrap(line.strip(), width, size, fonts, font));
            }
            best = wrapped;
            if (wrapped.size() <= count) {
                return wrapped;
            }
        }
        return best;
    }

    private static List<String> wrap(String line, float width, float size, PdfFonts fonts, PDFont font)
            throws IOException {
        List<String> lines = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : line.split(" +")) {
            if (word.isEmpty()) {
                continue;
            }
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (!current.isEmpty() && fonts.width(candidate, font, size) > width) {
                lines.add(current.toString());
                current.setLength(0);
                current.append(word);
            } else {
                current.setLength(0);
                current.append(candidate);
            }
        }
        if (!current.isEmpty() || lines.isEmpty()) {
            lines.add(current.toString());
        }
        return lines;
    }

    /**
     * Die Seite, wie sie gezeigt wird: Breite und Höhe nach {@code /Rotate}, und die Umrechnung eines Punkts der gezeigten
     * Seite (x nach rechts, y nach unten, in Punkt) in eine Textmatrix im Raum der Seite.
     */
    private record View(PDRectangle box, int rotation) {

        static View of(PDPage page) {
            int rotation = ((page.getRotation() % 360) + 360) % 360;
            return new View(page.getCropBox(), rotation);
        }

        float width() {
            return rotation == 90 || rotation == 270 ? box.getHeight() : box.getWidth();
        }

        float height() {
            return rotation == 90 || rotation == 270 ? box.getWidth() : box.getHeight();
        }

        /** Textmatrix mit Ursprung am gezeigten Punkt (x, y) und Schreibrichtung nach rechts in der gezeigten Seite. */
        Matrix matrix(float x, float y) {
            float llx = box.getLowerLeftX();
            float lly = box.getLowerLeftY();
            float urx = box.getUpperRightX();
            float ury = box.getUpperRightY();
            return switch (rotation) {
                // Um 90° im Uhrzeigersinn gezeigt: links oben der Ansicht ist links unten der Seite.
                case 90 -> Matrix.getRotateInstance(Math.PI / 2, llx + y, lly + x);
                case 180 -> Matrix.getRotateInstance(Math.PI, urx - x, lly + y);
                // Um 270° gezeigt: links oben der Ansicht ist rechts oben der Seite.
                case 270 -> Matrix.getRotateInstance(-Math.PI / 2, urx - y, ury - x);
                default -> Matrix.getTranslateInstance(llx + x, ury - y);
            };
        }
    }
}
