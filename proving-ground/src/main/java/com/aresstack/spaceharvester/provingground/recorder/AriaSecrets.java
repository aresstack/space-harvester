package com.aresstack.spaceharvester.provingground.recorder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Takes passwords out of Playwright's ARIA snapshots (the page state of an action, and the expected state of an
 * {@code assertSnapshot}). Where a value of the snapshot holds a password, it is found the way Playwright wrote it:
 * as YAML ({@code yamlEscapeValueIfNeeded}) and, in a check, as the pattern Playwright guesses from it
 * ({@code convertToBestGuessRegex} with {@code escapeRegExp} and the {@code /…/} form of a JavaScript RegExp), all
 * three ported 1:1 from Playwright 1.62 ({@code packages/injected/src/ariaSnapshot.ts},
 * {@code packages/isomorphic/stringUtils.ts}).
 *
 * <p>In a page state that is only shown, the password becomes its variable ({@code {{secret.<Feld>}}}). In a check it
 * becomes {@code .+} inside a pattern: the check stays valid YAML and a valid pattern whatever the password contains,
 * compares the rest of the value as before and asks at that place only that something is there.</p>
 */
final class AriaSecrets {

    /** What was typed into a password field, and its variable. */
    record Secret(String typed, String variable) {
    }

    /** What a password becomes inside the pattern of a check. */
    static final String HIDDEN = ".+";

    private AriaSecrets() {
    }

    /** {@code snapshot} of a step with every secret replaced by its variable (a page state that is only shown). */
    static String shown(String snapshot, Collection<Secret> secrets) {
        return replaced(snapshot, secrets, false);
    }

    /** {@code snapshot} of a check with every secret hidden in a pattern. */
    static String checked(String snapshot, Collection<Secret> secrets) {
        return replaced(snapshot, secrets, true);
    }

    private static final Pattern LINE = Pattern.compile("^(\\s*- )(.*)$");

    private static String replaced(String snapshot, Collection<Secret> secrets, boolean check) {
        if (snapshot == null || secrets.isEmpty()) {
            return snapshot;
        }
        String[] lines = snapshot.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            lines[i] = line(lines[i], secrets, check);
        }
        return String.join("\n", lines);
    }

    /** One line {@code - key: value}: the value with the secrets replaced, written again as Playwright writes it. */
    private static String line(String line, Collection<Secret> secrets, boolean check) {
        Matcher item = LINE.matcher(line);
        if (!item.matches()) {
            return line;
        }
        String rest = item.group(2);
        int keyEnd = keyEnd(rest);
        if (keyEnd < 0 || !rest.startsWith(": ", keyEnd)) {
            return line;
        }
        String raw = rest.substring(keyEnd + 2);
        String value = unquoted(raw);
        String clean = value;
        for (Secret secret : secrets) {
            clean = check ? hidden(clean, secret.typed()) : shown(clean, secret);
        }
        return clean.equals(value) ? line : item.group(1) + rest.substring(0, keyEnd) + ": " + yamlEscapeValueIfNeeded(clean);
    }

    /** Where the key ends: after Playwright's single-quoted key ({@code yamlEscapeKeyIfNeeded}), else at ": ". */
    private static int keyEnd(String rest) {
        if (rest.startsWith("'")) {
            for (int i = 1; i < rest.length(); i++) {
                if (rest.charAt(i) == '\'') {
                    if (i + 1 < rest.length() && rest.charAt(i + 1) == '\'') {
                        i++;
                    } else {
                        return i + 1;
                    }
                }
            }
            return -1;
        }
        return rest.indexOf(": ");
    }

    private static String shown(String value, Secret secret) {
        String typed = secret.typed();
        if (isPattern(value)) {
            String source = value.substring(1, value.length() - 1);
            String clean = source;
            for (String form : patternForms(typed)) {
                clean = clean.replace(form, secret.variable());
            }
            return clean.equals(source) ? value : "/" + clean + "/";
        }
        return value.replace(typed, secret.variable());
    }

    private static String hidden(String value, String typed) {
        if (isPattern(value)) {
            String source = value.substring(1, value.length() - 1);
            String clean = source;
            for (String form : patternForms(typed)) {
                clean = clean.replace(form, HIDDEN);
            }
            return clean.equals(source) ? value : "/" + clean + "/";
        }
        if (!value.contains(typed)) {
            return value;
        }
        // a text with the password: the same text as a pattern, the password hidden
        List<String> parts = new ArrayList<>();
        int from = 0;
        for (int at = value.indexOf(typed); at >= 0; at = value.indexOf(typed, from)) {
            parts.add(regExpSource(escapeRegExp(value.substring(from, at))));
            from = at + typed.length();
        }
        parts.add(regExpSource(escapeRegExp(value.substring(from))));
        return "/" + String.join(HIDDEN, parts) + "/";
    }

    /** Playwright's own test whether a template value is a pattern ({@code cachedRegex}). */
    private static boolean isPattern(String value) {
        return value.length() > 1 && value.startsWith("/") && value.endsWith("/");
    }

    /**
     * How a password can stand inside the source of a pattern Playwright wrote: escaped as text (part of a longer
     * text, or without anything Playwright turns into a pattern), or as the pattern Playwright guesses from it. A form
     * that keeps no character of the password (only {@code \d+} …) gives nothing away and is left alone, so other
     * numbers of the check stay.
     */
    static List<String> patternForms(String typed) {
        List<String> forms = new ArrayList<>();
        forms.add(regExpSource(escapeRegExp(typed)));
        String guessed = convertToBestGuessRegex(typed);
        if (isPattern(guessed) && !guessed.equals(typed)) {
            String source = guessed.substring(1, guessed.length() - 1);
            String literal = source;
            for (Dynamic dynamic : DYNAMIC_CONTENT) {
                literal = literal.replace(dynamic.replacement(), "");
            }
            if (!literal.isEmpty()) {
                forms.add(source);
            }
        }
        forms.removeIf(String::isEmpty);
        // the longer form first: the guessed pattern may contain the escaped text of a part
        forms.sort((a, b) -> b.length() - a.length());
        return forms;
    }

    // --- Playwright 1.62, ported ---

    private record Dynamic(Pattern regex, String replacement) {
    }

    /** JavaScript's {@code \b}: between a word character [A-Za-z0-9_] and none (Java's own {@code \b} knows more). */
    private static final String B = "(?:(?<=[A-Za-z0-9_])(?![A-Za-z0-9_])|(?<![A-Za-z0-9_])(?=[A-Za-z0-9_]))";

    /** {@code convertToBestGuessRegex}'s {@code dynamicContent}, in its order. */
    private static final List<Dynamic> DYNAMIC_CONTENT = List.of(
            dynamic(B + "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}" + B,
                    "[0-9a-fA-F-]+"),
            dynamic(B + "[\\d,.]+[bkmBKM]+" + B, "[\\d,.]+[bkmBKM]+"),
            dynamic(B + "\\d+[hmsp]+" + B, "\\d+[hmsp]+"),
            dynamic(B + "[\\d,.]+[hmsp]+" + B, "[\\d,.]+[hmsp]+"),
            dynamic(B + "\\d+,\\d+" + B, "\\d+,\\d+"),
            dynamic(B + "\\d+\\.\\d{2,}" + B, "\\d+\\.\\d+"),
            dynamic(B + "\\d{2,}\\.\\d+" + B, "\\d+\\.\\d+"),
            dynamic(B + "\\d{2,}" + B, "\\d+"));

    private static final Pattern COMBINED;

    static {
        StringBuilder combined = new StringBuilder();
        for (Dynamic dynamic : DYNAMIC_CONTENT) {
            combined.append(combined.length() == 0 ? "" : "|").append('(').append(dynamic.regex().pattern()).append(')');
        }
        COMBINED = Pattern.compile(combined.toString());
    }

    private static Dynamic dynamic(String regex, String replacement) {
        return new Dynamic(Pattern.compile(regex), replacement);
    }

    /** Playwright's {@code convertToBestGuessRegex}: the text, or {@code /pattern/} when it has dynamic parts. */
    static String convertToBestGuessRegex(String text) {
        StringBuilder pattern = new StringBuilder();
        int last = 0;
        Matcher match = COMBINED.matcher(text);
        while (match.find()) {
            pattern.append(escapeRegExp(text.substring(last, match.start())));
            for (int group = 1; group <= DYNAMIC_CONTENT.size(); group++) {
                if (match.group(group) != null) {
                    pattern.append(DYNAMIC_CONTENT.get(group - 1).replacement());
                    break;
                }
            }
            last = match.end();
        }
        if (pattern.isEmpty()) {
            return text;
        }
        pattern.append(escapeRegExp(text.substring(last)));
        return "/" + regExpSource(pattern.toString()) + "/";
    }

    /** Playwright's {@code escapeRegExp}. */
    static String escapeRegExp(String text) {
        return text.replaceAll("[.*+?^${}()|\\[\\]\\\\]", "\\\\$0");
    }

    /**
     * The source as {@code String(new RegExp(pattern))} shows it: an unescaped {@code /} and line breaks escaped
     * (EscapeRegExpPattern), outside character classes.
     */
    static String regExpSource(String pattern) {
        StringBuilder source = new StringBuilder();
        boolean inClass = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\\' && i + 1 < pattern.length()) {
                source.append(c).append(pattern.charAt(++i));
                continue;
            }
            switch (c) {
                case '[' -> {
                    inClass = true;
                    source.append(c);
                }
                case ']' -> {
                    inClass = false;
                    source.append(c);
                }
                case '/' -> source.append(inClass ? "/" : "\\/");
                case '\n' -> source.append("\\n");
                case '\r' -> source.append("\\r");
                case ' ' -> source.append("\\u2028");
                case ' ' -> source.append("\\u2029");
                default -> source.append(c);
            }
        }
        return source.toString();
    }

    /** Playwright's {@code yamlEscapeValueIfNeeded}. */
    static String yamlEscapeValueIfNeeded(String text) {
        if (!yamlStringNeedsQuotes(text)) {
            return text;
        }
        StringBuilder quoted = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '\\' -> quoted.append("\\\\");
                case '"' -> quoted.append("\\\"");
                case '\b' -> quoted.append("\\b");
                case '\f' -> quoted.append("\\f");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                default -> {
                    if (c <= 0x1f || c >= 0x7f && c <= 0x9f) {
                        quoted.append("\\x").append(String.format("%02x", (int) c));
                    } else {
                        quoted.append(c);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }

    private static final Pattern NUMBER = Pattern.compile(
            "\\s*([+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?|0[xX][0-9a-fA-F]+|0[oO][0-7]+|0[bB][01]+|[+-]?Infinity)?\\s*");

    /** Playwright's {@code yamlStringNeedsQuotes}. */
    static boolean yamlStringNeedsQuotes(String text) {
        if (text.isEmpty()) {
            return true;
        }
        if (Pattern.compile("^\\s|\\s$").matcher(text).find()
                || Pattern.compile("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f\\x7f-\\x9f]").matcher(text).find()
                || text.startsWith("-")
                || Pattern.compile("[\\n:](\\s|$)").matcher(text).find()
                || Pattern.compile("\\s#").matcher(text).find()
                || Pattern.compile("[\\n\\r]").matcher(text).find()
                || Pattern.compile("^[&*\\],?!>|@\"'#%]").matcher(text).find()
                || Pattern.compile("[{}`]").matcher(text).find()
                || text.startsWith("[")) {
            return true;
        }
        // JavaScript's !isNaN(Number(str)): a number, also with spaces around it (an empty one is caught above)
        return NUMBER.matcher(text).matches() || List.of("y", "n", "yes", "no", "true", "false", "on", "off", "null")
                .contains(text.toLowerCase(java.util.Locale.ROOT));
    }

    /** The text of a value as YAML reads it: Playwright's double-quoted form decoded, else as it stands. */
    static String unquoted(String raw) {
        if (raw.length() < 2 || !raw.startsWith("\"") || !raw.endsWith("\"")) {
            return raw;
        }
        StringBuilder text = new StringBuilder();
        for (int i = 1; i < raw.length() - 1; i++) {
            char c = raw.charAt(i);
            if (c != '\\' || i + 1 >= raw.length() - 1) {
                text.append(c);
                continue;
            }
            char next = raw.charAt(++i);
            switch (next) {
                case 'b' -> text.append('\b');
                case 'f' -> text.append('\f');
                case 'n' -> text.append('\n');
                case 'r' -> text.append('\r');
                case 't' -> text.append('\t');
                case 'x' -> {
                    text.append((char) Integer.parseInt(raw.substring(i + 1, i + 3), 16));
                    i += 2;
                }
                default -> text.append(next);
            }
        }
        return text.toString();
    }
}
