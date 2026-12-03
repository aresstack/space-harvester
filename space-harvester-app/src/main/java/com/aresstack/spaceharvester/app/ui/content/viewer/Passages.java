package com.aresstack.spaceharvester.app.ui.content.viewer;

import java.awt.Color;
import com.aresstack.spaceharvester.app.ui.theme.AppColors;
import com.aresstack.spaceharvester.document.PassageLocator;

/**
 * Findet eine Textstelle (etwa die Fundstelle einer Extraktion) im gezeigten Text eines Dokuments. Zuerst über den
 * wörtlichen Auszug, unempfindlich gegen Zeilenumbrüche, Mehrfach-Leerzeichen und Groß-/Kleinschreibung, denn die
 * Vorschau bricht Zeilen anders als der Text, aus dem der Auszug stammt; erst ohne Auszug über den Zeichenbereich.
 * Ohne Swing, damit es sich ohne Fenster prüfen lässt. Die Suche selbst steht in {@link PassageLocator}, damit der
 * annotierte Export dieselben Stellen trifft.
 */
public final class Passages {

    /** Die Farbe der markierten Fundstelle: durchscheinendes Orange, der Text bleibt lesbar. */
    public static final Color MARK = AppColors.of("app.Passages.mark");

    private Passages() {
    }

    /**
     * Die Stelle als {@code {start, end}} im {@code text}; {@code null}, wenn sie sich nicht finden lässt.
     *
     * @param excerpt wörtlicher Auszug, leer ohne
     * @param start   Anfang im extrahierten Text, {@code -1} unbekannt
     * @param end     Ende (exklusiv), {@code -1} unbekannt
     */
    public static int[] locate(String text, String excerpt, int start, int end) {
        return PassageLocator.locate(text, excerpt, start, end);
    }
}
