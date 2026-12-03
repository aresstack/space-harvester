package com.aresstack.spaceharvester.application.deadlines;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Die Schlagworte der Fristen-Fachlogik in einem Text: Begriffe, an denen die Regeln hängen, etwa „durchlaufende
 * Gelder“ (Angelo, 03.12.2026: im annotierten Export per Textmarker hervorheben, damit man sie sofort sieht). Anders
 * als die Mustersuche ({@link IdentifierExtractor}), die nur die erste unverneinte Stelle als Angabe nimmt, liefert
 * dies jede Stelle, auch eine verneinte („keine durchlaufenden Gelder“), und sagt dazu, dass sie verneint ist.
 * Die Muster und die Verneinung sind die der Mustersuche, nichts ist doppelt.
 */
public final class DeadlineKeywords {

    /** Durchlaufende Gelder, wie die Kategorie des Kontos heißt. */
    public static final String PASS_THROUGH = "durchlaufende Gelder";
    public static final String BOOK_ADVANCE = "Vorschussbuch";
    public static final String BOOK_CUSTODY = "Verwahrbuch";
    public static final String EXTENSION = "Verlängerung";

    private static final List<Term> TERMS = List.of(
            new Term(PASS_THROUGH, IdentifierExtractor.PASS_THROUGH),
            new Term(BOOK_ADVANCE, IdentifierExtractor.BOOK_ADVANCE_WORD),
            new Term(BOOK_CUSTODY, IdentifierExtractor.BOOK_CUSTODY_WORD),
            new Term(EXTENSION, IdentifierExtractor.EXTENSION));
    /** Satzende: Satzzeichen, dann Leerraum und ein Großbuchstabe; oder ein Zeilenumbruch. */
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?;]\\s+(?=\\p{Lu})|\\R");

    private DeadlineKeywords() {
    }

    /**
     * Ein Schlagwort im Text.
     *
     * @param start   Anfang im Text
     * @param end     Ende (exklusiv)
     * @param term    das Schlagwort in seiner Grundform
     * @param negated ob der Satz darum es verneint
     */
    public record Keyword(int start, int end, String term, boolean negated) {
    }

    /** Alle Stellen in Lesereihenfolge. */
    public static List<Keyword> find(String text) {
        List<Keyword> found = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return found;
        }
        for (Term term : TERMS) {
            Matcher match = term.pattern().matcher(text);
            while (match.find()) {
                found.add(new Keyword(match.start(), match.end(), term.name(),
                        IdentifierExtractor.negated(sentenceAround(text, match.start(), match.end()))));
            }
        }
        found.sort(Comparator.comparingInt(Keyword::start));
        return found;
    }

    /** Der Satz um die Stelle; der Text einer PDF-Seite hat keine Zeilen, deshalb zählt das Satzende. */
    static String sentenceAround(String text, int start, int end) {
        int from = 0;
        int to = text.length();
        Matcher boundary = SENTENCE_END.matcher(text);
        while (boundary.find()) {
            if (boundary.end() <= start) {
                from = boundary.end();
            } else if (boundary.start() >= end) {
                to = boundary.start();
                break;
            }
        }
        return text.substring(from, to);
    }

    private record Term(String name, Pattern pattern) {
    }
}
