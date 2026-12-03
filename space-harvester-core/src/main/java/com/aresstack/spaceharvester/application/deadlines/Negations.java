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
 * gibt; eine fehlende lässt nur die Standardfrist vorläufig stehen. Deshalb trennt ein Komma nur, wo es erkennbar
 * einen Nebensatz abgrenzt: In einer Aufzählung („nicht um Vorschüsse, durchlaufende Gelder oder Sicherheiten“) reicht
 * die Verneinung über das Komma. Die Verneinungswörter kommen aus {@link GermanLexicon}.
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
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final String NEGATION_WORD = "(?:nicht|nie|niemals|kein\\p{L}*)\\b";
    /**
     * Mögliche Grenzen eines Teilsatzes: Semikolon, Doppelpunkt, Klammern, Gedankenstrich, ein Satzende im selben
     * Text, die Wörter „sondern“, „aber“, „jedoch“ und ein „und“ oder „oder“, auf das eine Verneinung folgt („um
     * durchlaufende Gelder und nicht um Vorschüsse“). Ein Komma ist nur dann eine Grenze, wenn es einen Nebensatz
     * abgrenzt oder eine Verneinung einleitet, siehe {@link #separates}.
     */
    private static final Pattern BOUNDARY = Pattern.compile("(?i)[,;:()]|\\s[–—-]\\s|[.!?]\\s+(?=\\p{Lu})"
            + "|\\b(?:sondern|aber|jedoch)\\b|\\b(?:und|oder|sowie)\\s+(?=" + NEGATION_WORD + ")");
    /**
     * Womit ein Nebensatz beginnt: eine unterordnende Konjunktion, „wie“ oder ein Relativpronomen, auch hinter einer
     * Präposition („für die“, „in denen“). Dieselben Wörter leiten auch ein Glied einer Aufzählung ein („die
     * durchlaufenden Gelder“); den Unterschied macht das Ende, siehe {@link #isSubordinate}.
     */
    private static final Pattern CLAUSE_OPENER = Pattern.compile("(?i)\\s*(?:(?:dass|daß|weil|da|wenn|falls|sofern"
            + "|soweit|solange|sobald|obwohl|obgleich|während|nachdem|bevor|ehe|indem|damit|ob|zumal|sodass|wobei"
            + "|wodurch|weshalb|weswegen|wonach|womit|wofür|worauf|woraus|wie)"
            + "|(?:(?:für|in|bei|mit|von|zu|auf|aus|an|nach|über|unter|durch|gegen|ohne|um|vor)\\s+)?"
            + "(?:der|die|das|den|dem|denen|deren|dessen|welche[rsnm]?))\\b");
    private static final Pattern NEGATION_START = Pattern.compile("(?i)\\s*" + NEGATION_WORD);
    /** „nicht nur“, „nicht allein“: keine Verneinung der Sache. */
    private static final Pattern NOT_ONLY = Pattern.compile(
            "(?i)\\G\\s+(?:nur|allein|alleine|ausschließlich|lediglich|bloß)\\b");
    /** „keine Bedenken“, „keine Einwände“: eine Zustimmung, keine Verneinung der Sache. */
    private static final Pattern NO_OBJECTION = Pattern.compile("(?i)\\G" + ApprovalWording.OBJECTION_AFTER_NO);
    private static final Pattern CONTRAST = Pattern.compile("(?i)\\bsondern\\b");

    private Negations() {
    }

    /**
     * Die Verneinung zur Stelle {@code start} im Satz. Sie trifft die Stelle, wenn sie im selben Teilsatz steht, oder
     * wenn ihr Teilsatz mit ihr endet und nur ein Einschub dazwischen liegt („Es handelt sich nicht, wie beantragt, um
     * durchlaufende Gelder“).
     */
    static Reach at(String sentence, int start) {
        return reach(sentence, start, sentence.length());
    }

    /**
     * Ob eine Verneinung die Stelle {@code start} von vorn trifft: Sie steht in deren Teilsatz vor ihr („nicht für
     * das Vorschusskonto …“). Eine Verneinung dahinter kann etwas anderem gelten („Für das Vorschusskonto … dürfen
     * die Beträge nicht über … hinaus bestehen“).
     */
    static boolean before(String sentence, int start) {
        return reach(sentence, start, start) == Reach.SAME_CLAUSE;
    }

    /** Wie {@link #at}; gelesen werden nur die Verneinungen, die vor {@code limit} beginnen. */
    private static Reach reach(String sentence, int start, int limit) {
        List<int[]> clauses = clauses(sentence);
        int own = clauseOf(clauses, start);
        boolean elsewhere = false;
        Matcher word = WORD.matcher(sentence);
        while (word.find() && word.start() < limit) {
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

    /** Ob irgendwo im Text eine Verneinung steht; „nicht nur“ und „keine Bedenken“ sind keine. */
    static boolean any(String text) {
        Matcher word = WORD.matcher(text);
        while (word.find()) {
            if (negates(text, word)) {
                return true;
            }
        }
        return false;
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
        return !NOT_ONLY.matcher(sentence).region(word.end(), sentence.length()).find()
                && !NO_OBJECTION.matcher(sentence).region(word.end(), sentence.length()).find();
    }

    private static List<int[]> clauses(String sentence) {
        List<int[]> marks = new ArrayList<>();
        Matcher boundary = BOUNDARY.matcher(sentence);
        while (boundary.find()) {
            marks.add(new int[]{boundary.start(), boundary.end()});
        }
        List<int[]> clauses = new ArrayList<>();
        int from = 0;
        for (int i = 0; i < marks.size(); i++) {
            int[] mark = marks.get(i);
            int before = i == 0 ? 0 : marks.get(i - 1)[1];
            int after = i + 1 < marks.size() ? marks.get(i + 1)[0] : sentence.length();
            if (sentence.charAt(mark[0]) == ',' && !separates(sentence, before, mark, after)) {
                continue;
            }
            clauses.add(new int[]{from, mark[0]});
            from = mark[1];
        }
        clauses.add(new int[]{from, sentence.length()});
        return clauses;
    }

    /**
     * Ob das Komma zwei Teilsätze trennt: Davor endet oder dahinter beginnt ein Nebensatz, oder dahinter steht gleich
     * eine Verneinung („um durchlaufende Gelder, nicht um Vorschüsse“). Sonst trennt es Glieder einer Aufzählung.
     */
    private static boolean separates(String sentence, int before, int[] comma, int after) {
        return isSubordinate(sentence, before, comma[0]) || isSubordinate(sentence, comma[1], after)
                || NEGATION_START.matcher(sentence).region(comma[1], after).lookingAt();
    }

    /**
     * Ob das Stück ein Nebensatz ist: Es beginnt wie einer und endet mit einem klein geschriebenen Wort, dem Verb am
     * Satzende („die nicht verzinst werden“, „wie beantragt“). Ein Glied einer Aufzählung endet mit seinem Hauptwort
     * („die durchlaufenden Gelder“).
     */
    private static boolean isSubordinate(String sentence, int start, int end) {
        if (!CLAUSE_OPENER.matcher(sentence).region(start, end).lookingAt()) {
            return false;
        }
        String last = "";
        Matcher token = TOKEN.matcher(sentence).region(start, end);
        while (token.find()) {
            last = token.group();
        }
        return !last.isEmpty() && Character.isLowerCase(last.charAt(0));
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
