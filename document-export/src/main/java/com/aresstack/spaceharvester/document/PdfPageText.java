package com.aresstack.spaceharvester.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;

import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Der Text einer PDF-Seite mit der Lage jedes Zeichens: PDFBox liest in Lesereihenfolge, zwischen Wörtern, Zeilen und
 * Absätzen steht je ein Leerzeichen ohne Lage. Aus einem Zeichenbereich werden Rechtecke je Zeile, entweder als Anteil
 * der gezeigten Seite für die Vorschau ({@link #boxes}, nach {@code /Rotate}) oder im Koordinatensystem der Seite für
 * Kommentare im PDF ({@link #quads}).
 *
 * <p>Aus der Vorschau der App hierher verschoben ({@code PdfPages.PageText}), damit Vorschau und annotierter Export
 * ({@link PdfAnnotator}) dieselben Stellen treffen.</p>
 */
public final class PdfPageText {

    /** Zeichen derselben Zeile liegen höchstens so weit (Punkt) neben der Grundlinie. */
    private static final float SAME_LINE = 1.5f;
    /** Höhe eines Rechtecks über der Grundlinie, als Vielfaches der Zeichenhöhe. */
    private static final double ASCENT = 1.2;
    /** Tiefe unter der Grundlinie, als Anteil der Höhe darüber. */
    private static final double DESCENT = 0.25;
    /** Eine volle Drehung in Grad. */
    private static final int FULL_TURN = 360;
    /** Eine Vierteldrehung in Grad. */
    private static final int QUARTER_TURN = 90;

    private final String text;
    private final List<TextPosition> positions;
    private final float cropX;
    private final float cropY;
    private final float cropWidth;
    private final float cropHeight;
    /** Drehung der Seite beim Zeigen ({@code /Rotate}), im Uhrzeigersinn: 0, 90, 180 oder 270. */
    private final int rotation;

    private PdfPageText(String text, List<TextPosition> positions, PDRectangle crop, int rotation) {
        this.text = text;
        this.positions = positions;
        this.cropX = crop.getLowerLeftX();
        this.cropY = crop.getLowerLeftY();
        this.cropWidth = crop.getWidth();
        this.cropHeight = crop.getHeight();
        this.rotation = Math.floorMod(rotation, FULL_TURN);
    }

    /** Liest die Seite {@code page} (0-basiert). */
    public static PdfPageText read(PDDocument document, int page) throws IOException {
        Reader reader = new Reader();
        reader.setStartPage(page + 1);
        reader.setEndPage(page + 1);
        reader.getText(document);
        PDPage shown = document.getPage(page);
        return new PdfPageText(reader.text.toString(), reader.positions, shown.getCropBox(), shown.getRotation());
    }

    /** Der Text der Seite; jedes Zeichen hat eine Lage, eingefügte Trenner sind Leerzeichen ohne. */
    public String text() {
        return text;
    }

    /** Ob die Seite überhaupt lesbaren Text hat (ein gescanntes Blatt ohne Texterkennung hat keinen). */
    public boolean isBlank() {
        return text.isBlank();
    }

    /** Breite der gezeigten Seite in Punkt (nach {@code /Rotate}). */
    public float shownWidth() {
        return rotation % (2 * QUARTER_TURN) == 0 ? cropWidth : cropHeight;
    }

    /** Höhe der gezeigten Seite in Punkt (nach {@code /Rotate}). */
    public float shownHeight() {
        return rotation % (2 * QUARTER_TURN) == 0 ? cropHeight : cropWidth;
    }

    /**
     * Je Zeile ein Rechteck um die Zeichen {@code start} bis {@code end}, als Anteil der gezeigten Seite (nach
     * {@code /Rotate}, oben links = 0/0), so wie {@code PDFRenderer} sie zeichnet.
     */
    public List<Rectangle2D> boxes(int start, int end) {
        List<Rectangle2D> boxes = new ArrayList<>();
        Rectangle2D line = null;
        float baseline = Float.NaN;
        for (int i = Math.max(0, start); i < end && i < positions.size(); i++) {
            TextPosition at = positions.get(i);
            if (at == null) {
                continue;
            }
            Rectangle2D box = glyph(at);
            if (line != null && Math.abs(at.getYDirAdj() - baseline) < SAME_LINE) {
                line.add(box);
            } else {
                if (line != null) {
                    boxes.add(line);
                }
                line = box;
                baseline = at.getYDirAdj();
            }
        }
        if (line != null) {
            boxes.add(line);
        }
        double width = shownWidth();
        double height = shownHeight();
        List<Rectangle2D> share = new ArrayList<>();
        for (Rectangle2D box : boxes) {
            share.add(new Rectangle2D.Double(box.getX() / width, box.getY() / height, box.getWidth() / width,
                    box.getHeight() / height));
        }
        return share;
    }

    /**
     * Das Zeichen an einer Stelle der gezeigten Seite (Anteil 0…1, oben links = 0/0): der Index vor dem Zeichen, in
     * dessen Rechteck die Stelle liegt (Rechteck wie {@link #boxes}), oder hinter ihm, wenn die Stelle in seiner
     * hinteren Hälfte liegt; sonst -1. Mit {@code nearest} das nächstgelegene Zeichen, wie beim Ziehen einer
     * Markierung über den Rand einer Zeile hinaus; -1 nur ohne Text. Ein Zeichen aus mehreren Einheiten (Ligatur
     * „fi“, Zeichen außerhalb der Grundebene) wird nie geteilt.
     */
    public int indexAt(double x, double y, boolean nearest) {
        double px = x * shownWidth();
        double py = y * shownHeight();
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < positions.size(); i++) {
            TextPosition at = positions.get(i);
            if (at == null || (i > 0 && positions.get(i - 1) == at)) {
                continue;
            }
            Rectangle2D box = glyph(at);
            // In der hinteren Hälfte, in Schreibrichtung auf der gezeigten Seite gemessen.
            double[] direction = shownDirection(at);
            boolean behind = (px - box.getCenterX()) * direction[0] + (py - box.getCenterY()) * direction[1] > 0;
            if (box.contains(px, py)) {
                return behind ? after(i) : i;
            }
            if (nearest) {
                // Zeilen zuerst: senkrechter Abstand zählt stärker als waagrechter.
                double dy = py < box.getMinY() ? box.getMinY() - py : Math.max(0, py - box.getMaxY());
                double dx = px < box.getMinX() ? box.getMinX() - px : Math.max(0, px - box.getMaxX());
                double distance = dy * shownWidth() + dx;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = behind ? after(i) : i;
                }
            }
        }
        return best;
    }

    /** Die Schreibrichtung des Zeichens auf der gezeigten Seite (y nach unten). */
    private double[] shownDirection(TextPosition at) {
        Matrix matrix = at.getTextMatrix();
        double du = matrix.getScaleX();
        double dv = matrix.getShearY();
        return switch (rotation) {
            case QUARTER_TURN -> new double[] {dv, du};
            case 2 * QUARTER_TURN -> new double[] {-du, dv};
            case 3 * QUARTER_TURN -> new double[] {-dv, -du};
            default -> new double[] {du, -dv};
        };
    }

    /** Der Index hinter dem Zeichen, das bei {@code i} beginnt (alle Einheiten derselben Glyphe übersprungen). */
    private int after(int i) {
        int next = i + 1;
        while (next < positions.size() && positions.get(next) == positions.get(i)) {
            next++;
        }
        return next;
    }

    /**
     * Das Rechteck eines Zeichens auf der gezeigten Seite in Punkt (oben links = 0/0): aus der Textmatrix, damit
     * gedrehter Text und gedrehte Seiten ({@code /Rotate}) dort liegen, wo {@code PDFRenderer} sie zeichnet.
     */
    private Rectangle2D glyph(TextPosition at) {
        Matrix matrix = at.getTextMatrix();
        double originX = matrix.getTranslateX();
        double originY = matrix.getTranslateY();
        double ux = matrix.getScaleX();
        double uy = matrix.getShearY();
        double length = Math.hypot(ux, uy);
        if (length == 0) {
            ux = 1;
            uy = 0;
        } else {
            ux /= length;
            uy /= length;
        }
        double width = at.getWidthDirAdj();
        double above = Math.max(at.getHeightDir(), 1f) * ASCENT;
        double below = above * DESCENT;
        Rectangle2D box = null;
        for (double along : new double[] {0, width}) {
            for (double across : new double[] {above, -below}) {
                double u = originX + ux * along - uy * across;
                double v = originY + uy * along + ux * across;
                double sx;
                double sy;
                switch (rotation) {
                    case QUARTER_TURN -> {
                        sx = v;
                        sy = u;
                    }
                    case 2 * QUARTER_TURN -> {
                        sx = cropWidth - u;
                        sy = v;
                    }
                    case 3 * QUARTER_TURN -> {
                        sx = cropHeight - v;
                        sy = cropWidth - u;
                    }
                    default -> {
                        sx = u;
                        sy = cropHeight - v;
                    }
                }
                if (box == null) {
                    box = new Rectangle2D.Double(sx, sy, 0, 0);
                } else {
                    box.add(sx, sy);
                }
            }
        }
        return box;
    }

    /** Ob an der Stelle (Anteil der gezeigten Seite) Text steht, für den Text-Mauszeiger. */
    public boolean textAt(double x, double y) {
        return indexAt(x, y, false) >= 0;
    }

    /**
     * Der Text der Zeichen {@code start} bis {@code end} zum Kopieren: wo eine neue Zeile beginnt, ein Zeilenumbruch
     * statt des Leerzeichens.
     */
    public String copy(int start, int end) {
        StringBuilder copied = new StringBuilder();
        float baseline = Float.NaN;
        boolean pending = false;
        for (int i = Math.max(0, start); i < end && i < text.length(); i++) {
            TextPosition at = i < positions.size() ? positions.get(i) : null;
            if (at == null) {
                pending = true;
                continue;
            }
            if (!Float.isNaN(baseline) && Math.abs(at.getYDirAdj() - baseline) >= SAME_LINE) {
                copied.append('\n');
            } else if (pending && !copied.isEmpty()) {
                copied.append(' ');
            }
            pending = false;
            baseline = at.getYDirAdj();
            copied.append(text.charAt(i));
        }
        return copied.toString();
    }

    /**
     * Je Zeile ein Viereck um die Zeichen {@code start} bis {@code end} im Koordinatensystem der Seite, wie PDF es für
     * Textmarkierungen verlangt ({@code QuadPoints}): acht Zahlen in der Reihenfolge oben links, oben rechts, unten
     * links, unten rechts. Gedrehter Text und gedrehte Seiten bleiben richtig, denn gerechnet wird mit der Textmatrix
     * jedes Zeichens.
     */
    public List<float[]> quads(int start, int end) {
        List<float[]> quads = new ArrayList<>();
        Line line = null;
        for (int i = Math.max(0, start); i < end && i < positions.size(); i++) {
            TextPosition at = positions.get(i);
            if (at == null) {
                continue;
            }
            Matrix matrix = at.getTextMatrix();
            double originX = matrix.getTranslateX() + cropX;
            double originY = matrix.getTranslateY() + cropY;
            double ux = matrix.getScaleX();
            double uy = matrix.getShearY();
            double length = Math.hypot(ux, uy);
            if (length == 0) {
                ux = 1;
                uy = 0;
            } else {
                ux /= length;
                uy /= length;
            }
            double width = at.getWidthDirAdj();
            double height = Math.max(at.getHeightDir(), 1f) * ASCENT;
            if (line == null || !line.takes(originX, originY, ux, uy)) {
                if (line != null) {
                    quads.add(line.quad());
                }
                line = new Line(originX, originY, ux, uy);
            }
            line.add(originX, originY, width, height);
        }
        if (line != null) {
            quads.add(line.quad());
        }
        return quads;
    }

    /** Das kleinste Rechteck um alle Vierecke im Koordinatensystem der Seite; {@code null} ohne Vierecke. */
    public static PDRectangle bounds(List<float[]> quads) {
        if (quads.isEmpty()) {
            return null;
        }
        float left = Float.MAX_VALUE;
        float bottom = Float.MAX_VALUE;
        float right = -Float.MAX_VALUE;
        float top = -Float.MAX_VALUE;
        for (float[] quad : quads) {
            for (int i = 0; i < quad.length; i += 2) {
                left = Math.min(left, quad[i]);
                right = Math.max(right, quad[i]);
                bottom = Math.min(bottom, quad[i + 1]);
                top = Math.max(top, quad[i + 1]);
            }
        }
        return new PDRectangle(left, bottom, right - left, top - bottom);
    }

    /** Eine Zeile: Anfangspunkt auf der Grundlinie, Schreibrichtung und die Ausdehnung der Zeichen darauf. */
    private static final class Line {

        private final double x;
        private final double y;
        private final double ux;
        private final double uy;
        private double from = Double.MAX_VALUE;
        private double to = -Double.MAX_VALUE;
        private double height;

        Line(double x, double y, double ux, double uy) {
            this.x = x;
            this.y = y;
            this.ux = ux;
            this.uy = uy;
        }

        /** Ob ein Zeichen mit diesem Anfang und dieser Richtung auf derselben Grundlinie steht. */
        boolean takes(double originX, double originY, double dirX, double dirY) {
            double aligned = dirX * ux + dirY * uy;
            double off = (originX - x) * -uy + (originY - y) * ux;
            return aligned > 0.99 && Math.abs(off) < SAME_LINE;
        }

        void add(double originX, double originY, double width, double glyphHeight) {
            double along = (originX - x) * ux + (originY - y) * uy;
            from = Math.min(from, along);
            to = Math.max(to, along + width);
            height = Math.max(height, glyphHeight);
        }

        float[] quad() {
            double nx = -uy;
            double ny = ux;
            double below = height * DESCENT;
            return new float[] {
                (float) (x + ux * from + nx * height), (float) (y + uy * from + ny * height),
                (float) (x + ux * to + nx * height), (float) (y + uy * to + ny * height),
                (float) (x + ux * from - nx * below), (float) (y + uy * from - ny * below),
                (float) (x + ux * to - nx * below), (float) (y + uy * to - ny * below)};
        }
    }

    /** Sammelt beim Lesen Text und Lage; Trenner werden zu einem Leerzeichen ohne Lage. */
    private static final class Reader extends PDFTextStripper {

        private final StringBuilder text = new StringBuilder();
        private final List<TextPosition> positions = new ArrayList<>();

        Reader() {
            setSortByPosition(true);
        }

        @Override
        protected void writeString(String string, List<TextPosition> chars) {
            for (TextPosition position : chars) {
                String unicode = position.getUnicode();
                for (int i = 0; i < unicode.length(); i++) {
                    text.append(unicode.charAt(i));
                    positions.add(position);
                }
            }
        }

        @Override
        protected void writeWordSeparator() {
            separator();
        }

        @Override
        protected void writeLineSeparator() {
            separator();
        }

        @Override
        protected void writeParagraphEnd() {
            separator();
        }

        private void separator() {
            text.append(' ');
            positions.add(null);
        }
    }
}
