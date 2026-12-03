package com.aresstack.spaceharvester.application.deadlines;

import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Der Lesetext der Mustersuche: der Originaltext ohne Silbentrennung am Zeilenende. „Unter-“, Zeilenumbruch,
 * „abschnitt 5“ wird zu „Unterabschnitt 5“; sonst bleibt jede Zeile, wie sie ist. Jede Stelle des Lesetexts lässt sich
 * auf den Originaltext zurückrechnen, damit Fundstellen und Sachverhaltsgrenzen weiter im Original gelten.
 *
 * <p>Zusammengefügt wird nur eine echte Silbentrennung: Kleinbuchstabe, Trennstrich, Zeilenende und in der Folgezeile
 * wieder ein Kleinbuchstabe. Ein Ergänzungsstrich bleibt stehen („Vorschuss-“, neue Zeile, „und Verwahrungskonten“),
 * ebenso ein Bindestrich vor einem Großbuchstaben („HKR-“, neue Zeile, „Verfahren“).
 */
final class FlowText {

    /** Wörter, vor denen ein Strich am Zeilenende ein Ergänzungsstrich ist und keine Silbentrennung. */
    private static final Set<String> AFTER_ELLIPSIS = Set.of("und", "oder", "bzw", "sowie", "als", "wie", "noch",
            "aber", "bis");

    private final String text;
    /** Stelle jedes Zeichens im Original; ein Eintrag mehr als Zeichen, der letzte ist die Länge des Originals. */
    private final int[] origin;

    private FlowText(String text, int[] origin) {
        this.text = text;
        this.origin = origin;
    }

    static FlowText of(String original) {
        Objects.requireNonNull(original, "original");
        StringBuilder out = new StringBuilder(original.length());
        int[] map = new int[original.length() + 1];
        int at = 0;
        while (at < original.length()) {
            int next = hyphenation(original, at);
            if (next > at) {
                at = next;
                continue;
            }
            map[out.length()] = at;
            out.append(original.charAt(at));
            at++;
        }
        map[out.length()] = original.length();
        return new FlowText(out.toString(), Arrays.copyOf(map, out.length() + 1));
    }

    /** Leerraum und Zeilenumbrüche als ein Leerzeichen, ohne Rand; so stehen Werte und Belege in den Feldern. */
    static String flat(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }

    /** Der Lesetext. */
    String text() {
        return text;
    }

    /** Die Stelle im Original für das Zeichen {@code index} des Lesetexts; am Ende die Länge des Originals. */
    int origin(int index) {
        return origin[index];
    }

    /** Das Ende (exklusiv) im Original für einen Bereich, der im Lesetext vor {@code end} endet. */
    int originEnd(int end) {
        return end == 0 ? 0 : origin[end - 1] + 1;
    }

    /**
     * Steht an {@code at} der Trennstrich einer Silbentrennung, die Stelle des ersten Zeichens der Folgezeile; sonst
     * {@code at}.
     */
    private static int hyphenation(String original, int at) {
        if (original.charAt(at) != '-' || at == 0 || !Character.isLowerCase(original.charAt(at - 1))) {
            return at;
        }
        int next = at + 1;
        if (next < original.length() && original.charAt(next) == '\r') {
            next++;
        }
        if (next >= original.length() || original.charAt(next) != '\n') {
            return at;
        }
        next++;
        while (next < original.length() && (original.charAt(next) == ' ' || original.charAt(next) == '\t')) {
            next++;
        }
        if (next >= original.length() || !Character.isLowerCase(original.charAt(next))) {
            return at;
        }
        int wordEnd = next;
        while (wordEnd < original.length() && Character.isLetter(original.charAt(wordEnd))) {
            wordEnd++;
        }
        String word = original.substring(next, wordEnd).toLowerCase(Locale.ROOT);
        return AFTER_ELLIPSIS.contains(word) ? at : next;
    }
}
