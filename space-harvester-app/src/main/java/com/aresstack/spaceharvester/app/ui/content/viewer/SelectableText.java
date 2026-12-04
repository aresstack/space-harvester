package com.aresstack.spaceharvester.app.ui.content.viewer;

import com.aresstack.spaceharvester.document.PdfPageText;

import java.awt.geom.Rectangle2D;
import java.util.List;

/**
 * Der Text einer gezeigten Seite zum Markieren und Kopieren (Angelo 04.12.2026: „dass dieser Mauszeiger sich auch
 * entsprechend ändert …, so dass ich den Text auch markieren und kopieren kann“). Stellen sind Anteile der Seite
 * (0…1, oben links), wie die Fundstellen ({@link RenderedPages.Passage}).
 */
final class SelectableText {

    private final PdfPageText text;
    private final float width;
    private final float height;

    SelectableText(PdfPageText text, float width, float height) {
        this.text = text;
        this.width = width;
        this.height = height;
    }

    /** Ob an der Stelle Text steht (dann zeigt der Mauszeiger den Text-Cursor). */
    boolean textAt(double x, double y) {
        return text.textAt(x, y, width, height);
    }

    /** Die Zeichenposition an der Stelle oder, mit {@code nearest}, die nächstgelegene; -1 ohne. */
    int indexAt(double x, double y, boolean nearest) {
        return text.indexAt(x, y, width, height, nearest);
    }

    /** Je Zeile ein Rechteck um die Zeichen zwischen {@code a} und {@code b} (in beliebiger Reihenfolge). */
    List<Rectangle2D> boxes(int a, int b) {
        return text.boxes(Math.min(a, b), Math.max(a, b), width, height);
    }

    /** Der markierte Text, Zeilen mit Zeilenumbruch. */
    String copy(int a, int b) {
        return text.copy(Math.min(a, b), Math.max(a, b));
    }
}
