package com.aresstack.spaceharvester.provingground.site;

import java.time.LocalDate;
import java.util.random.RandomGenerator;

/**
 * The rules a new password of a website's role has to meet (Auftrag 3b), moved from WD4J's {@code LoginTool}
 * ({@code generateCompliantPassword8}, {@code isManualPasswordCompliant}, {@code hasNumericAscendingOrDescendingRun}).
 * Each rule there is a setting here, the defaults are WD4J's values; no number is fixed in the code.
 *
 * @param length         exact length of a password
 * @param allowed        the characters a password may consist of
 * @param noMonthYear    whether the current month and year (two digits each) may not occur
 * @param limitUserChars whether at most {@code maxUserChars} characters may come from the user name
 * @param maxUserChars   how many characters of the password may occur in the user name
 * @param limitDigitRun  whether ascending or descending digit runs longer than {@code maxDigitRun} are forbidden
 * @param maxDigitRun    the longest allowed run of ascending or descending digits
 * @param differFromOld  whether from position {@code differFrom} on no character may equal the old one at that place
 * @param differFrom     the first position (from 0, as in WD4J) that has to differ from the old password
 * @param attempts       how many random candidates a suggestion tries before it gives up
 */
public record PasswordRules(int length, String allowed, boolean noMonthYear, boolean limitUserChars, int maxUserChars,
                            boolean limitDigitRun, int maxDigitRun, boolean differFromOld, int differFrom,
                            int attempts) {

    public static final int DEFAULT_LENGTH = 8;
    public static final String DEFAULT_ALLOWED =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789.<>*%_?=#$-+";
    public static final int DEFAULT_MAX_USER_CHARS = 3;
    public static final int DEFAULT_MAX_DIGIT_RUN = 3;
    public static final int DEFAULT_DIFFER_FROM = 3;
    public static final int DEFAULT_ATTEMPTS = 1000;
    /** Two digits of the month and the year, as WD4J compares them. */
    private static final String TWO_DIGITS = "%02d";
    private static final int CENTURY = 100;

    /** WD4J's rules. */
    public static final PasswordRules DEFAULTS = new PasswordRules(DEFAULT_LENGTH, DEFAULT_ALLOWED, true, true,
            DEFAULT_MAX_USER_CHARS, true, DEFAULT_MAX_DIGIT_RUN, true, DEFAULT_DIFFER_FROM, DEFAULT_ATTEMPTS);

    public PasswordRules {
        if (length <= 0) {
            throw new IllegalArgumentException("Die Länge muss größer als 0 sein");
        }
        allowed = allowed == null || allowed.isEmpty() ? DEFAULT_ALLOWED : allowed;
        if (attempts <= 0) {
            throw new IllegalArgumentException("Die Zahl der Versuche muss größer als 0 sein");
        }
    }

    /**
     * Every rule {@code candidate} breaks, each as a sentence for the dialog (UX 30.11.2026: all of them, one below the
     * other), or none when it meets all. A sentence never repeats the candidate or a character of it.
     */
    public java.util.List<String> violations(String candidate, String userName, String oldPassword, LocalDate today) {
        java.util.List<String> broken = new java.util.ArrayList<>();
        String text = candidate == null ? "" : candidate;
        if (text.length() != length) {
            broken.add("Das Passwort muss genau " + length + " Zeichen lang sein.");
        }
        if (text.chars().anyMatch(c -> allowed.indexOf(c) < 0)) {
            broken.add("Es enthält ein Zeichen, das nicht erlaubt ist. Erlaubt sind: " + allowed);
        }
        if (noMonthYear && containsMonthOrYear(text, today)) {
            broken.add("Es enthält den Monat oder das Jahr zweistellig.");
        }
        if (limitUserChars && userChars(text, userName) > maxUserChars) {
            broken.add("Es enthält mehr als " + maxUserChars + " Zeichen aus dem Benutzernamen.");
        }
        if (limitDigitRun && hasDigitRun(text, maxDigitRun)) {
            broken.add("Es enthält eine Ziffernfolge mit mehr als " + maxDigitRun + " Ziffern.");
        }
        if (differFromOld && matchesOld(text, oldPassword)) {
            broken.add("Ab Stelle " + (differFrom + 1) + " darf kein Zeichen an derselben Stelle stehen wie im alten "
                    + "Passwort.");
        }
        return broken;
    }

    /**
     * A random password that meets the rules (WD4J's suggestion), from {@code random} (a secure one in the app).
     *
     * @throws IllegalStateException when none was found within {@link #attempts()}
     */
    public String suggest(String userName, String oldPassword, LocalDate today, RandomGenerator random) {
        for (int attempt = 0; attempt < attempts; attempt++) {
            StringBuilder candidate = new StringBuilder(length);
            for (int i = 0; i < length; i++) {
                candidate.append(allowed.charAt(random.nextInt(allowed.length())));
            }
            if (violations(candidate.toString(), userName, oldPassword, today).isEmpty()) {
                return candidate.toString();
            }
        }
        throw new IllegalStateException("Nach " + attempts + " Versuchen kein Passwort gefunden, das die Regeln erfüllt");
    }

    private static boolean containsMonthOrYear(String candidate, LocalDate today) {
        String month = String.format(TWO_DIGITS, today.getMonthValue());
        String year = String.format(TWO_DIGITS, today.getYear() % CENTURY);
        return candidate.contains(month) || candidate.contains(year);
    }

    private static int userChars(String candidate, String userName) {
        if (userName == null) {
            return 0;
        }
        int count = 0;
        for (char c : candidate.toCharArray()) {
            if (userName.indexOf(c) >= 0) {
                count++;
            }
        }
        return count;
    }

    private boolean matchesOld(String candidate, String oldPassword) {
        if (oldPassword == null) {
            return false;
        }
        for (int i = differFrom; i < candidate.length() && i < oldPassword.length(); i++) {
            if (candidate.charAt(i) == oldPassword.charAt(i)) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code text} has an ascending or descending run of digits longer than {@code longest} (WD4J). */
    static boolean hasDigitRun(String text, int longest) {
        if (text == null || text.length() <= 1) {
            return false;
        }
        int ascending = 1;
        int descending = 1;
        for (int i = 1; i < text.length(); i++) {
            char before = text.charAt(i - 1);
            char now = text.charAt(i);
            if (!Character.isDigit(before) || !Character.isDigit(now)) {
                ascending = 1;
                descending = 1;
                continue;
            }
            int step = now - before;
            if (step == 1) {
                ascending++;
                descending = 1;
            } else if (step == -1) {
                descending++;
                ascending = 1;
            } else {
                ascending = 1;
                descending = 1;
            }
            if (ascending > longest || descending > longest) {
                return true;
            }
        }
        return false;
    }
}
