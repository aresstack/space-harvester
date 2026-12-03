package com.aresstack.spaceharvester.document;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Findet einen wörtlichen Auszug (etwa die Fundstelle einer Extraktion) im Text eines Dokuments, unempfindlich gegen
 * Zeilenumbrüche, Mehrfach-Leerzeichen und Groß-/Kleinschreibung: Eine Vorschau und der Seitentext eines PDF brechen
 * Zeilen anders als der Text, aus dem der Auszug stammt. Ohne Auszug gilt der Zeichenbereich.
 *
 * <p>Aus der Vorschau der App hierher verschoben ({@code Passages.locate}), damit Vorschau und annotierter Export
 * ({@link PdfAnnotator}) dieselbe Suche nutzen.</p>
 */
public final class PassageLocator {

    private PassageLocator() {
    }

    /**
     * Die erste Stelle als {@code {start, end}} im {@code text}; {@code null}, wenn sie sich nicht finden lässt.
     *
     * @param excerpt wörtlicher Auszug, leer ohne
     * @param start   Anfang im extrahierten Text, {@code -1} unbekannt
     * @param end     Ende (exklusiv), {@code -1} unbekannt
     */
    public static int[] locate(String text, String excerpt, int start, int end) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        String wanted = excerpt == null ? "" : excerpt.strip();
        if (!wanted.isEmpty()) {
            Matcher found = pattern(wanted).matcher(text);
            if (found.find()) {
                return new int[] {found.start(), found.end()};
            }
            return null;
        }
        if (start >= 0 && end > start && end <= text.length()) {
            return new int[] {start, end};
        }
        return null;
    }

    /** Alle Stellen des Auszugs im {@code text} als {@code {start, end}}, in Lesereihenfolge; leer ohne Treffer. */
    public static List<int[]> locateAll(String text, String excerpt) {
        List<int[]> all = new ArrayList<>();
        String wanted = excerpt == null ? "" : excerpt.strip();
        if (text == null || text.isEmpty() || wanted.isEmpty()) {
            return all;
        }
        Matcher found = pattern(wanted).matcher(text);
        while (found.find()) {
            all.add(new int[] {found.start(), found.end()});
        }
        return all;
    }

    /** Wörter des Auszugs in Reihenfolge, dazwischen beliebiger Leerraum. */
    private static Pattern pattern(String excerpt) {
        String[] words = excerpt.strip().split("\\s+");
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            if (i > 0) {
                regex.append("\\s+");
            }
            regex.append(Pattern.quote(words[i].toLowerCase(Locale.ROOT)));
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
