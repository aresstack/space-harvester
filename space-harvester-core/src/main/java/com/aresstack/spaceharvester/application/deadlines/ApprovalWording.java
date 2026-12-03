package com.aresstack.spaceharvester.application.deadlines;

import java.util.regex.Pattern;

/**
 * Woran ein Antrag und eine Genehmigung im Wortlaut erkennbar sind (ADR 0035: ein Antrag ist nie eine Genehmigung).
 * Regex-Stufe und Validierung lesen dieselben Wörter; die Verneinung prüft der Aufrufer.
 *
 * <p>Eine Genehmigung braucht kein Genehmigungswort (Angelo, 23.11.2026): Spricht das Dokument die Verlängerung selbst
 * verbindlich aus („wird die Frist … verlängert“), zählt das wie „genehmigt“. Nicht dagegen eine bloße Möglichkeit
 * („kann verlängert werden“, „ist möglich“) oder ein Satz, der zugleich einen Antrag nennt. Ob der Aussteller dafür
 * zuständig ist, prüft der {@link DeadlineRuleEvaluator}, nicht der Wortlaut.
 *
 * <p>Ein Erlass genehmigt meist in der Ich-Form („genehmige ich“, „stimme ich zu“, „bin ich einverstanden“) oder
 * erklärt, dass keine Bedenken bestehen. Das zählt wie das Genehmigungswort, auch in der Wir-Form. Nicht dagegen die
 * Grundform hinter einem Hilfsverb („kann ich nicht zustimmen“, „würden wir genehmigen“), nicht der Nebensatz einer
 * Bedingung oder Frage („sofern ich zustimme“, „sofern keine Bedenken bestehen“) und nicht die Bitte an den Empfänger,
 * etwas zu erklären („Bitte bestätigen Sie, dass keine Bedenken bestehen“).
 */
public final class ApprovalWording {

    private static final String GRANT_WORDS = "(?:genehmigt|bewilligt|zugestimmt|eingewilligt|gewährt|erteilt)";
    private static final String POSSIBILITY_VERBS =
            "(?:kann|können|könnte|könnten|darf|dürfen|dürfte|soll|sollen|sollte|sollten)";
    /** Zwischen zwei Wörtern desselben Satzes: kein Satzende dazwischen, Punkte nur in Daten und Nummern. */
    private static final String WITHIN_SENTENCE = "(?:[^.;:]|(?<=\\d)\\.){0,160}?";
    private static final Pattern GRANTED = Pattern.compile("(?i)\\b" + GRANT_WORDS + "\\b");
    /** Nur die Möglichkeit einer Genehmigung, keine Entscheidung: „kann genehmigt werden“. */
    private static final Pattern POSSIBLE_GRANT = Pattern.compile("(?i)\\b" + POSSIBILITY_VERBS
            + "\\b" + WITHIN_SENTENCE + "\\b" + GRANT_WORDS + "\\s+werden\\b");
    /** Die Verben der Genehmigungswörter mit regelmäßiger Ich- und Wir-Form: genehmige, bewilligen wir, erteile. */
    private static final String GRANT_VERBS = "(?:genehmig|bewillig|gewähr|erteil)";
    /**
     * Hinter diesen Hilfsverben steht das Verb in der Grundform und entscheidet nichts: Möglichkeit, Annahme, Zukunft
     * und Absicht („würden wir genehmigen“, „werden wir genehmigen“, „möchten wir bewilligen“).
     */
    private static final String INFINITIVE_VERBS = "(?:" + POSSIBILITY_VERBS + "|würde|würden|werde|werden|möchte"
            + "|möchten|will|wollen|wollte|wollten|muss|müssen|müsste|müssten)";
    /** Hier endet ein Teilsatz; davor steht der abgetrennte Verbteil: „stimme ich … zu.“ */
    private static final String CLAUSE_END = "(?=\\s*(?:[.,;:!?)]|$))";
    /**
     * Genehmigung in der Ich- oder Wir-Form: „genehmige ich“, „ich bewillige“, „erteilen wir“, „stimme ich … zu“,
     * „willige ich … ein“, im Nebensatz „zustimme“ und „einwillige“, dazu „bin ich … einverstanden“. Die Wir-Form
     * gleicht der Grundform; sie zählt deshalb nur direkt neben „wir“ und nicht neben einem Hilfsverb („können wir
     * genehmigen“, „würden wir genehmigen“, „dass wir genehmigen können“).
     */
    private static final Pattern FIRST_PERSON_GRANT = Pattern.compile("(?i)\\b" + GRANT_VERBS + "e\\b"
            + "|\\b(?:zustimme|einwillige)\\b"
            + "|(?<!\\b" + INFINITIVE_VERBS + "\\s)\\bwir\\s+" + GRANT_VERBS + "en\\b(?!\\s+" + INFINITIVE_VERBS
            + "\\b)"
            + "|\\b" + GRANT_VERBS + "en\\s+wir\\b"
            + "|\\b(?:ich\\s+stimme|stimme\\s+ich|wir\\s+stimmen|stimmen\\s+wir)\\b" + WITHIN_SENTENCE + "\\bzu"
            + CLAUSE_END
            + "|\\b(?:ich\\s+willige|willige\\s+ich|wir\\s+willigen|willigen\\s+wir)\\b" + WITHIN_SENTENCE + "\\bein"
            + CLAUSE_END
            + "|\\b(?:ich\\s+bin|bin\\s+ich|wir\\s+sind|sind\\s+wir|(?:ich\\s+erkläre|erkläre\\s+ich)\\s+mich"
            + "|(?:wir\\s+erklären|erklären\\s+wir)\\s+uns)\\b" + WITHIN_SENTENCE + "\\beinverstanden\\b");
    /** Leitet den Nebensatz einer Bedingung oder Frage ein. */
    private static final String CONDITION_WORDS = "\\b(?:wenn|falls|sofern|soweit|sobald|bevor|ob)\\b";
    /** Bis zum nächsten Wort desselben Teilsatzes: kein Komma und kein Satzende dazwischen. */
    private static final String WITHIN_CLAUSE = "[^.;:,]{0,80}?";
    /**
     * Die Ich-Form im Nebensatz einer Bedingung oder Frage entscheidet nichts: „sofern ich zustimme“, auch mit
     * Wörtern vor dem Subjekt („sofern auch ich zustimme“).
     */
    private static final Pattern CONDITIONAL_GRANT = Pattern.compile("(?i)" + CONDITION_WORDS + WITHIN_CLAUSE
            + "\\b(?:ich|wir)\\b" + WITHIN_SENTENCE + "\\b(?:" + GRANT_VERBS + "en?|zustimmen?|einwilligen?"
            + "|einverstanden)\\b");
    /**
     * Was hinter „kein“ steht, wenn der Satz zustimmt: „keine Bedenken“, „keine rechtlichen Einwände“. Das
     * Verneinungswort gehört dann zur Zustimmung und verneint nichts ({@link Negations}).
     */
    static final String OBJECTION_AFTER_NO = "\\s+(?:(?-i:[a-zäöüß]+)\\s+){0,2}?(?:Bedenken|Einwände|Einwendungen)\\b";
    private static final String NO_OBJECTION_WORDS = "\\bkein\\p{L}*" + OBJECTION_AFTER_NO;
    private static final Pattern NO_OBJECTION = Pattern.compile("(?i)" + NO_OBJECTION_WORDS);
    /** „Sofern keine Bedenken bestehen“ entscheidet nichts; die Bedingung steht im selben Teilsatz davor. */
    private static final Pattern CONDITIONAL_NO_OBJECTION = Pattern.compile(
            "(?i)" + CONDITION_WORDS + WITHIN_CLAUSE + NO_OBJECTION_WORDS);
    /** „…, dass keine Bedenken bestehen“: Wer das erklärt, sagt der Hauptsatz. */
    private static final Pattern REPORTED_NO_OBJECTION = Pattern.compile(
            "(?i)\\bdass\\b" + WITHIN_CLAUSE + NO_OBJECTION_WORDS);
    /** Der Satz bittet den Empfänger um etwas: „Bitte bestätigen Sie“, „ich bitte um“, „wird gebeten“. */
    private static final Pattern ASKS_READER = Pattern.compile("(?i)\\b(?:bitte\\p{L}*|gebeten|erbitte\\p{L}*)\\b");
    private static final Pattern REQUESTED = Pattern.compile("(?i)\\b(?:beantragt\\p{L}*|antrag\\p{L}*)\\b");
    /** Verbindlich ausgesprochene Verlängerung: „wird/werden … verlängert“, „verlängere ich/wir“; Datumspunkte zählen. */
    private static final Pattern BINDING_EXTENSION = Pattern.compile(
            "(?i)\\b(?:wird|werden)\\b" + WITHIN_SENTENCE + "\\bverlängert\\b|\\bverlänger(?:e|n)\\s+(?:ich|wir)\\b");
    /** Nur eine Möglichkeit oder ein Soll, keine Entscheidung. */
    private static final Pattern POSSIBILITY = Pattern.compile("(?i)\\b(?:" + POSSIBILITY_VERBS + "|möglich)\\b");

    private ApprovalWording() {
    }

    /**
     * Ob der Text eine Genehmigung nennt: ein Genehmigungswort (genehmigt, bewilligt, zugestimmt …), das nicht nur
     * als Möglichkeit dasteht („kann genehmigt werden“), eine Genehmigung in der Ich- oder Wir-Form („genehmige
     * ich“, „stimme ich zu“) oder „keine Bedenken“, beides außerhalb einer Bedingung und nicht als erbetene Erklärung
     * des Empfängers, oder eine verbindlich ausgesprochene Verlängerung ohne Möglichkeitswort und ohne Antrag.
     */
    public static boolean namesGrant(String text) {
        if (text == null) {
            return false;
        }
        return (GRANTED.matcher(text).find() && !POSSIBLE_GRANT.matcher(text).find())
                || (FIRST_PERSON_GRANT.matcher(text).find() && !CONDITIONAL_GRANT.matcher(text).find())
                || declaresNoObjection(text)
                || (BINDING_EXTENSION.matcher(text).find() && !POSSIBILITY.matcher(text).find()
                && !namesRequest(text));
    }

    /**
     * Ob der Text selbst erklärt, dass keine Bedenken bestehen: nicht als Bedingung und nicht als Erklärung, um die
     * er den Empfänger erst bittet („Bitte bestätigen Sie, dass keine Bedenken bestehen“).
     */
    private static boolean declaresNoObjection(String text) {
        return NO_OBJECTION.matcher(text).find() && !CONDITIONAL_NO_OBJECTION.matcher(text).find()
                && !(REPORTED_NO_OBJECTION.matcher(text).find() && ASKS_READER.matcher(text).find());
    }

    /** Ob ein Antragswort im Text steht (beantragt, Antrag …). */
    public static boolean namesRequest(String text) {
        return text != null && REQUESTED.matcher(text).find();
    }

    /** Ob der Text eine Möglichkeit oder ein Soll nennt (kann, darf, soll, möglich) und damit nichts entscheidet. */
    public static boolean namesPossibility(String text) {
        return text != null && POSSIBILITY.matcher(text).find();
    }
}
