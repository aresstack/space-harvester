package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.nlp.lexicon.GermanLexicon;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wie weit eine Verneinung im Satz reicht (ADR 0035: „nicht um durchlaufende Gelder“ ist keine Angabe). Geprüft wird
 * am Teilsatz, nicht an der Zeile und nicht am ganzen Satz: „Es handelt sich nicht um durchlaufende Gelder“ verneint
 * den Begriff, „Da es sich um durchlaufende Gelder handelt, ist kein Ausgleich nötig“ verneint ihn nicht.
 *
 * <p>Im Zweifel gilt ein Begriff als verneint. Eine fälschlich gelesene Kategorie ergäbe eine Ausnahme, die es nicht
 * gibt; eine fehlende lässt nur die Standardfrist vorläufig stehen. Die Wörter kommen aus {@link GermanLexicon}.
 */
final class Negations {

    /** Wo im Satz eine Verneinung zur geprüften Stelle steht. */
    enum Reach {
        /** Der Satz hat keine Verneinung. */
        NONE,
        /** Die Verneinung steht im selben Teilsatz und trifft die Stelle. */
        SAME_CLAUSE,
        /** Die Verneinung steht in einem anderen Teilsatz. */
        ELSEWHERE
    }

    private static final Pattern WORD = Pattern.compile("\\p{L}+");
    /**
     * Grenzen eines Teilsatzes: Komma, Semikolon, Doppelpunkt, Klammern, Gedankenstrich, ein Satzende im selben Text,
     * die Wörter „sondern“, „aber“, „jedoch“ und ein „und“ oder „oder“, auf das eine Verneinung folgt („um
     * durchlaufende Gelder und nicht um Vorschüsse“).
     */
    private static final Pattern BOUNDARY = Pattern.compile("(?i)[,;:()]|\\s[–—-]\\s|[.!?]\\s+(?=\\p{Lu})"
            + "|\\b(?:sondern|aber|jedoch)\\b|\\b(?:und|oder|sowie)\\s+(?=(?:nicht|nie|niemals|kein\\p{L}*)\\b)");
    /** „nicht nur“, „nicht allein“: keine Verneinung der Sache. */
    private static final Pattern NOT_ONLY = Pattern.compile(
            "(?i)\\G\\s+(?:nur|allein|alleine|ausschließlich|lediglich|bloß)\\b");
    private static final Pattern CONTRAST = Pattern.compile("(?i)\\bsondern\\b");

    private Negations() {
    }

    /**
     * Die Verneinung zur Stelle {@code start} im Satz. Sie trifft die Stelle, wenn sie im selben Teilsatz steht, oder
     * wenn ihr Teilsatz mit ihr endet und nur ein Einschub dazwischen liegt („Es handelt sich nicht, wie beantragt, um
     * durchlaufende Gelder“).
     */
    static Reach at(String sentence, int start) {
        List<int[]> clauses = clauses(sentence);
        int own = clauseOf(clauses, start);
        boolean elsewhere = false;
        Matcher word = WORD.matcher(sentence);
        while (word.find()) {
            if (!negates(sentence, word)) {
                continue;
            }
            int clause = clauseOf(clauses, word.start());
            if (clause == own || (clause + 2 == own && endsClause(sentence, clauses.get(clause), word.end()))) {
                return Reach.SAME_CLAUSE;
            }
            elsewhere = true;
        }
        return elsewhere ? Reach.ELSEWHERE : Reach.NONE;
    }

    /**
     * Ob der Satz gegenüberstellt statt zu verneinen: „nicht innerhalb des Haushaltsjahres, sondern spätestens bis
     * zum …“. Die Aussage steht dann hinter „sondern“ und gilt.
     */
    static boolean contrast(String sentence) {
        Matcher word = WORD.matcher(sentence);
        while (word.find()) {
            if (negates(sentence, word)) {
                return CONTRAST.matcher(sentence).region(word.end(), sentence.length()).find();
            }
        }
        return false;
    }

    private static boolean negates(String sentence, Matcher word) {
        if (!GermanLexicon.isNegation(word.group()) && !GermanLexicon.isNegatingDeterminer(word.group())) {
            return false;
        }
        return !NOT_ONLY.matcher(sentence).region(word.end(), sentence.length()).find();
    }

    private static List<int[]> clauses(String sentence) {
        List<int[]> clauses = new ArrayList<>();
        int from = 0;
        Matcher boundary = BOUNDARY.matcher(sentence);
        while (boundary.find()) {
            clauses.add(new int[]{from, boundary.start()});
            from = boundary.end();
        }
        clauses.add(new int[]{from, sentence.length()});
        return clauses;
    }

    /** Der Teilsatz der Stelle; eine Stelle auf einer Grenze zählt zum Teilsatz davor. */
    private static int clauseOf(List<int[]> clauses, int at) {
        for (int i = 0; i < clauses.size(); i++) {
            if (at < clauses.get(i)[1] || i == clauses.size() - 1) {
                return i;
            }
            if (at < clauses.get(i + 1)[0]) {
                return i;
            }
        }
        return clauses.size() - 1;
    }

    private static boolean endsClause(String sentence, int[] clause, int wordEnd) {
        return !WORD.matcher(sentence).region(wordEnd, clause[1]).find();
    }
}
