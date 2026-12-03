package com.aresstack.spaceharvester.application.deadlines;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.*;
import static com.aresstack.spaceharvester.application.deadlines.FlowText.flat;

/**
 * Die Ziffernkennzeichen eines Kontos hinter ihrer Beschriftung: Bewirtschafternummer, Objektkonto, Buchungsstelle,
 * Sachbuchkonto, Haushaltsstelle und die Kontonummer hinter „Vorschusskonto“ oder „Verwahrungskonto“. Gelesen wird
 * großzügig, aber nie geraten: Füllwort zwischen Beschriftung und Nummer („lautet“), Aufzählungen („A und B“), der
 * Wert in der nächsten Zeile und eine Nummer, die über das Zeilenende läuft. Die Mustersuche und der Aufbau des
 * Dokuments ({@link DecreeLayout}) lesen dieselben Nummern, damit Sachverhaltsgrenzen und Felder zusammenpassen.
 */
final class AccountNumbers {

    /**
     * Stellen einer Bewirtschafternummer und eines Objektkontos (Glossar des Kassen- und Rechnungswesens:
     * „achtstellige Bewirtschafternummer“, „Objektkonto … achtstellige Nummer“).
     */
    static final int ACCOUNT_DIGITS = 8;
    /** Stellen eines Buchungskontos, also einer Buchungsstelle (Glossar: „zehnstellige … Buchungskontonummer“). */
    static final int BOOKING_DIGITS = 10;

    static final String DIGITS = "(?:[0-9][0-9 .\\-/\\u00a0]*[0-9]|[0-9])";
    /** Zwischen Beschriftung und Wert: Doppelpunkt, „Nr.“ oder „lautet“. */
    static final String LABEL_END = "\\s*(?:[:.]|-?Nr\\.?)?\\s*(?:laute[tn]\\s*:?\\s*)?";

    /** Kennzeichen eines Kontos; sie gelten überall im Sachverhalt, weil sie hinter ihrer Beschriftung stehen. */
    static final List<NumberLabel> ACCOUNT_LABELS = List.of(
            number(MANAGER_NUMBER, "Bewirtschafternummer", "Bewirtschafter(?:nummer|-?Nr\\.?)",
                    Set.of(ACCOUNT_DIGITS)),
            number(OBJECT_ACCOUNT, "Objektkonto", "Objektkonto(?:nummer)?", Set.of(ACCOUNT_DIGITS)),
            number(BOOKING_POINT, "Buchungsstelle", "Buchungsstelle", Set.of(BOOKING_DIGITS)),
            number(LEDGER_ACCOUNT, "Sachbuchkonto", "Sachbuchkonto(?:nummer)?", Set.of()),
            number(BUDGET_ITEM, "Haushaltsstelle", "Haushaltsstelle", Set.of()));
    /** Die Kontogrenzen: Eine zweite Bewirtschafternummer oder ein zweites Objektkonto beginnt einen Sachverhalt. */
    static final List<NumberLabel> BOUNDARY_LABELS = ACCOUNT_LABELS.subList(0, 2);
    /**
     * Eine Kontonummer hinter „Vorschusskonto“ oder „Verwahrungskonto“, auch mit „Einzel-“ und „Sammel-“. Welches
     * Kennzeichen sie ist, sagt die Stellenzahl: achtstellig ein Objektkonto, zehnstellig ein Buchungskonto.
     */
    static final NumberLabel ACCOUNT_WORD = number("", "Kontonummer",
            "(?:Einzel|Sammel)?(?:vorschu(?:ss|ß)|verwahr(?:ungs)?)konto(?:s|nummer)?",
            Set.of(ACCOUNT_DIGITS, BOOKING_DIGITS));
    /** Der Rest einer Nummer in der Folgezeile: nur Ziffern und Leerzeichen, keine Nummerierung und kein Datum. */
    private static final Pattern WRAPPED_NUMBER = Pattern.compile(
            "[ \\t]*\\r?\\n[ \\t]*((?>[0-9][0-9 \\u00a0]*[0-9]|[0-9]))(?![0-9.)])");
    /** Eine weitere Nummer derselben Beschriftung: „Buchungsstelle 9070 0000 97 und 9071 0000 96“. */
    private static final Pattern ENUMERATED_NUMBER = Pattern.compile(
            "(?i)\\s*(?:,|;|und|sowie|oder|bzw\\.)\\s*(" + DIGITS + ")");
    /** Hinter einer ein- oder zweistelligen Zahl am Zeilenanfang: eine Nummerierung („1. Vorschussbuch“). */
    private static final Pattern NUMBERING_AFTER = Pattern.compile("[.)]\\s+\\p{L}");
    private static final int NUMBERING_MAX_DIGITS = 2;
    private static final Pattern NUMBER_LINE = Pattern.compile("^\\s*" + DIGITS + "\\s*$");

    private AccountNumbers() {
    }

    /**
     * Die Beschriftung eines Ziffernkennzeichens.
     *
     * @param pattern Beschriftung und Wert mit den Gruppen {@code label} und {@code value}
     * @param alone   eine Zeile, die nur die Beschriftung trägt
     * @param lengths bekannte Stellenzahlen; nur zu ihnen wird eine Nummer über das Zeilenende ergänzt. Leer: nie
     */
    record NumberLabel(String key, String label, Pattern pattern, Pattern alone, Set<Integer> lengths) {
    }

    /**
     * Eine gelesene Nummer im Lesetext.
     *
     * @param position 0 für die Nummer hinter der Beschriftung, ab 1 für weitere derselben Aufzählung
     * @param wrapped  ob die Nummer über das Zeilenende läuft
     */
    record NumberHit(String key, int labelStart, int labelEnd, int start, int end, String raw, String digits,
                             int position, boolean wrapped) {
    }

    /**
     * Die Nummern hinter einer Beschriftung im Bereich. Eine Nummer darf über das Zeilenende laufen, wenn sie erst
     * mit dem Anfang der Folgezeile ihre bekannte Stellenzahl erreicht („099 12“, neue Zeile, „345“). Steht der Wert
     * in der nächsten Zeile, darf er keine Nummerierung sein; liegt eine Leerzeile dazwischen, muss er allein stehen.
     */
    static List<NumberHit> numbers(NumberLabel label, String text, int from, int to) {
        List<NumberHit> hits = new ArrayList<>();
        if (to <= from) {
            return hits;
        }
        Matcher m = label.pattern().matcher(text).region(from, to);
        while (m.find()) {
            int start = m.start("value");
            int end = m.end("value");
            int digits = digitCount(text, start, end);
            if (!placed(text, m.end("label"), start, end, digits)
                    || IdentifierNormalizer.germanDate(flat(text.substring(start, end))).isPresent()) {
                continue; // eine Nummerierung, ein Wert aus einem anderen Absatz oder ein Datum
            }
            boolean wrapped = false;
            if (!label.lengths().isEmpty() && !label.lengths().contains(digits)) {
                Matcher rest = WRAPPED_NUMBER.matcher(text).region(end, to);
                if (rest.lookingAt()
                        && label.lengths().contains(digits + digitCount(text, rest.start(1), rest.end(1)))) {
                    end = rest.end(1);
                    digits = digitCount(text, start, end);
                    wrapped = true;
                }
            }
            hit(label, text, m, start, end, 0, wrapped).ifPresent(hits::add);
            int position = 0;
            Matcher more = ENUMERATED_NUMBER.matcher(text).region(end, to);
            while (more.lookingAt() && digitCount(text, more.start(1), more.end(1)) == digits) {
                hit(label, text, m, more.start(1), more.end(1), ++position, false).ifPresent(hits::add);
                more.region(more.end(1), to);
            }
        }
        return hits;
    }

    private static Optional<NumberHit> hit(NumberLabel label, String text, Matcher m, int start, int end,
                                           int position, boolean wrapped) {
        String raw = flat(text.substring(start, end));
        return IdentifierNormalizer.digits(raw).map(digits -> new NumberHit(label.key(), m.start("label"),
                m.end("label"), start, end, raw, digits, position, wrapped));
    }

    private static boolean placed(String text, int labelEnd, int start, int end, int digits) {
        long breaks = text.substring(labelEnd, start).chars().filter(c -> c == '\n').count();
        if (breaks == 0) {
            return true;
        }
        int lineEnd = text.indexOf('\n', end);
        String after = text.substring(end, lineEnd < 0 ? text.length() : lineEnd);
        if (breaks == 1) {
            return !(digits <= NUMBERING_MAX_DIGITS && NUMBERING_AFTER.matcher(after).lookingAt());
        }
        return after.isBlank();
    }

    private static int digitCount(String text, int start, int end) {
        int count = 0;
        for (int i = start; i < end; i++) {
            if (Character.isDigit(text.charAt(i))) {
                count++;
            }
        }
        return count;
    }

    /**
     * Ob die Zeile nur eine Beschriftung trägt („Objektkonto:“). Ihr Wert steht dann in der nächsten Zeile; beide
     * Zeilen gehören zu keinem Satz.
     */
    static boolean isLabelLine(String line) {
        return ACCOUNT_WORD.alone().matcher(line).find()
                || ACCOUNT_LABELS.stream().anyMatch(label -> label.alone().matcher(line).find());
    }

    /**
     * Welches Kennzeichen die Nummer hinter einem Kontowort ist: achtstellig ein Objektkonto, zehnstellig eine
     * Buchungsstelle. Leer bei jeder anderen Stellenzahl.
     */
    static Optional<String> wordKey(NumberHit hit) {
        return switch (hit.digits().length()) {
            case ACCOUNT_DIGITS -> Optional.of(OBJECT_ACCOUNT);
            case BOOKING_DIGITS -> Optional.of(BOOKING_POINT);
            default -> Optional.empty();
        };
    }

    /** Ob eine andere Nummer dieses Kennzeichens einen Sachverhalt beginnen kann. */
    static boolean isBoundary(String key) {
        return BOUNDARY_LABELS.stream().anyMatch(label -> label.key().equals(key));
    }

    /** Ob die Zeile nur eine Nummer trägt. */
    static boolean isNumberLine(String line) {
        return NUMBER_LINE.matcher(line).find();
    }

    private static NumberLabel number(String key, String label, String regex, Set<Integer> lengths) {
        return new NumberLabel(key, label, Pattern.compile("(?i)\\b(?<label>" + regex + ")" + LABEL_END
                + "(?<value>" + DIGITS + ")"), Pattern.compile("(?i)^\\s*(?:" + regex + ")\\s*:?\\s*$"), lengths);
    }
}
