package com.aresstack.spaceharvester.provingground.recorder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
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
public final class AriaSecrets {

    /** What was typed into a password field, and its variable. */
    public record Secret(String typed, String variable) {
    }

    private static final String ARIA_CHECK = ".matchesAriaSnapshot(";

    /**
     * A check of the page state ({@code assertSnapshot}) with every secret hidden ({@link #checked}); its code written
     * anew from the cleaned state as Playwright's generator writes it ({@code matchesAriaSnapshot(quote(snapshot))}).
     * Any other step comes back as it is.
     */
    public static com.aresstack.spaceharvester.provingground.model.TestStep cleanedCheck(
            com.aresstack.spaceharvester.provingground.model.TestStep step, Collection<Secret> secrets) {
        String snapshot = step.ariaSnapshot();
        if (!"assertSnapshot".equals(step.name()) || snapshot == null || secrets.isEmpty()) {
            return step;
        }
        String clean = checked(snapshot, secrets);
        if (clean.equals(snapshot)) {
            return step;
        }
        com.aresstack.spaceharvester.provingground.model.TestStep result = step.withAriaSnapshot(clean);
        String code = result.code();
        int call = code == null ? -1 : code.indexOf(ARIA_CHECK);
        if (call >= 0 && code.stripTrailing().endsWith(");")) {
            result = result.withCode(code.substring(0, call + ARIA_CHECK.length()) + QUOTE.toJson(clean) + ");");
        }
        return result;
    }

    /**
     * Whether a check of the page state still holds one of {@code values} where the check compares: its page state and
     * the state in its code ({@code matchesAriaSnapshot(...)}). Its locator is not looked at; a password there is
     * only {@link #resembles resembling} (29.11.: a short password is part of many a locator).
     */
    public static boolean checkLeaks(com.aresstack.spaceharvester.provingground.model.TestStep step,
                                     Collection<String> values) {
        String code = step.code();
        int call = code == null ? -1 : code.indexOf(ARIA_CHECK);
        List<String> texts = new ArrayList<>();
        if (step.ariaSnapshot() != null) {
            texts.add(step.ariaSnapshot());
        }
        if (call >= 0) {
            texts.add(code.substring(call + ARIA_CHECK.length()));
        }
        return anyLeaks(texts, values);
    }

    /**
     * Whether a field of {@code step} other than its page state (locator, address, text, code) holds one of the typed
     * {@code secrets}, the variables put in for them aside. Such a field is never changed (29.11.); this only says
     * that the step should be looked at.
     */
    public static boolean resembles(com.aresstack.spaceharvester.provingground.model.TestStep step,
                                    Collection<Secret> secrets) {
        com.google.gson.JsonObject action = step.actionJson();
        action.remove(com.aresstack.spaceharvester.provingground.model.TestStep.ARIA_SNAPSHOT);
        List<String> texts = new ArrayList<>();
        strings(action, texts);
        String code = step.code();
        if (code != null) {
            int call = "assertSnapshot".equals(step.name()) ? code.indexOf(ARIA_CHECK) : -1;
            texts.add(call >= 0 ? code.substring(0, call) : code);
        }
        List<String> cleared = new ArrayList<>();
        for (String text : texts) {
            String rest = text;
            for (Secret secret : secrets) {
                if (secret.variable() != null && !secret.variable().isEmpty()) {
                    rest = rest.replace(secret.variable(), "");
                }
            }
            cleared.add(rest);
        }
        return anyLeaks(cleared, secrets.stream().map(Secret::typed).toList());
    }

    private static boolean anyLeaks(List<String> texts, Collection<String> values) {
        for (String value : values) {
            for (String text : texts) {
                if (leaks(text, value)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void strings(com.google.gson.JsonElement element, List<String> into) {
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            into.add(element.getAsString());
        } else if (element.isJsonObject()) {
            element.getAsJsonObject().entrySet().forEach(entry -> strings(entry.getValue(), into));
        } else if (element.isJsonArray()) {
            element.getAsJsonArray().forEach(item -> strings(item, into));
        }
    }

    /** What a password becomes inside the pattern of a check. */
    static final String HIDDEN = ".+";

    private AriaSecrets() {
    }

    /** {@code snapshot} of a step with every secret replaced by its variable (a page state that is only shown). */
    public static String shown(String snapshot, Collection<Secret> secrets) {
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

    /**
     * One line {@code - key}, {@code - key:} or {@code - key: value}: the name in the key and the value with the
     * secrets replaced, written again as Playwright writes them ({@code yamlEscapeKeyIfNeeded}, {@code createKey},
     * {@code yamlEscapeValueIfNeeded}).
     */
    private static String line(String line, Collection<Secret> secrets, boolean check) {
        Matcher item = LINE.matcher(line);
        if (!item.matches()) {
            return line;
        }
        String rest = item.group(2);
        int keyEnd = keyEnd(rest);
        if (keyEnd < 0) {
            return line;
        }
        String keyRaw = rest.substring(0, keyEnd);
        String tail = rest.substring(keyEnd);
        String key = keyRaw.startsWith("'") ? keyRaw.substring(1, keyRaw.length() - 1).replace("''", "'") : keyRaw;
        String cleanKey = key(key, secrets, check);
        String keyOut = cleanKey.equals(key) ? keyRaw : yamlEscapeKeyIfNeeded(cleanKey);
        if (!tail.startsWith(": ")) {
            return item.group(1) + keyOut + tail;
        }
        String value = unquoted(tail.substring(2));
        String clean = value;
        for (Secret secret : secrets) {
            clean = check ? hidden(clean, secret.typed()) : shown(clean, secret);
        }
        String valueOut = clean.equals(value) ? tail.substring(2) : yamlEscapeValueIfNeeded(clean);
        return item.group(1) + keyOut + ": " + valueOut;
    }

    /**
     * Where the key ends: after Playwright's single-quoted key ({@code yamlEscapeKeyIfNeeded}), else at ": " or at
     * the ":" ending the line (an unquoted key holds neither, it would have been quoted).
     */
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
        int colon = rest.indexOf(": ");
        if (colon >= 0) {
            return colon;
        }
        return rest.endsWith(":") ? rest.length() - 1 : rest.length();
    }

    /**
     * A key as {@code createKey} writes it: the role, then the name as JSON text or as {@code /pattern/}, then the
     * attributes; the name with the secrets replaced.
     */
    private static String key(String key, Collection<Secret> secrets, boolean check) {
        int space = key.indexOf(' ');
        if (space < 0 || space + 1 >= key.length()) {
            return key;
        }
        char start = key.charAt(space + 1);
        int end = start == '"' ? jsonEnd(key, space + 1) : start == '/' ? patternEnd(key, space + 1) : -1;
        if (end < 0) {
            return key;
        }
        String rendered = key.substring(space + 1, end);
        String name = start == '"' ? QUOTE.fromJson(rendered, String.class) : rendered;
        String clean = name;
        for (Secret secret : secrets) {
            clean = check ? hidden(clean, secret.typed()) : shown(clean, secret);
        }
        if (clean.equals(name)) {
            return key;
        }
        String out = isPattern(clean) ? clean : QUOTE.toJson(clean);
        return key.substring(0, space + 1) + out + key.substring(end);
    }

    /** The end (exclusive) of the JSON string starting at {@code from}, or -1. */
    private static int jsonEnd(String text, int from) {
        for (int i = from + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '"') {
                return i + 1;
            }
        }
        return -1;
    }

    /** The end (exclusive) of the {@code /pattern/} starting at {@code from}: its first unescaped "/", or -1. */
    private static int patternEnd(String text, int from) {
        for (int i = from + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '/') {
                return i + 1;
            }
        }
        return -1;
    }

    /**
     * The safeguard after replacing (a foreign format is never surely replaced completely): whether {@code text}
     * still holds {@code typed} or one of the forms Playwright may give it, plain, as JSON or Java text, or in a
     * pattern, also with the escaping of the step's code.
     */
    static boolean leaks(String text, String typed) {
        if (text == null || typed == null || typed.isEmpty()) {
            return false;
        }
        List<String> forms = new ArrayList<>(patternForms(typed));
        forms.add(typed);
        forms.add(yamlEscapeValueIfNeeded(typed));
        for (String form : List.copyOf(forms)) {
            String quoted = QUOTE.toJson(form);
            forms.add(quoted.substring(1, quoted.length() - 1));
        }
        for (String form : forms) {
            if (!form.isEmpty() && text.contains(form)) {
                return true;
            }
        }
        // in a pattern, whatever Playwright made of the password and its neighbours; also YAML's or JSON's escaping
        return !spans(text, typed).isEmpty()
                || !spans(text.replace("\\\\", "\\").replace("\\\"", "\""), typed).isEmpty();
    }

    private static final com.google.gson.Gson QUOTE = new com.google.gson.GsonBuilder().disableHtmlEscaping().create();

    /** Playwright's {@code yamlEscapeKeyIfNeeded}. */
    static String yamlEscapeKeyIfNeeded(String text) {
        return yamlStringNeedsQuotes(text) ? "'" + text.replace("'", "''") + "'" : text;
    }

    private static String shown(String value, Secret secret) {
        String typed = secret.typed();
        if (isPattern(value)) {
            String source = value.substring(1, value.length() - 1);
            String clean = replaceSpans(source, typed, secret.variable());
            return clean.equals(source) ? value : "/" + clean + "/";
        }
        return value.replace(typed, secret.variable());
    }

    private static String hidden(String value, String typed) {
        if (isPattern(value)) {
            String source = value.substring(1, value.length() - 1);
            String clean = replaceSpans(source, typed, HIDDEN);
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

    private static final String DIGITS = "0123456789";

    /**
     * What each replacement can stand for, longest first: the characters its pattern matches. A replacement may also
     * take in characters of a neighbour (a border of the password melts with it), so only the characters count.
     */
    private static final List<Map.Entry<String, String>> SWALLOWS = List.of(
            Map.entry("[\\d,.]+[bkmBKM]+", DIGITS + ",.bkmBKM"),
            Map.entry("[\\d,.]+[hmsp]+", DIGITS + ",.hmsp"),
            Map.entry("[0-9a-fA-F-]+", DIGITS + "abcdefABCDEF-"),
            Map.entry("\\d+[hmsp]+", DIGITS + "hmsp"),
            Map.entry("\\d+\\.\\d+", DIGITS + "."),
            Map.entry("\\d+,\\d+", DIGITS + ","),
            Map.entry("\\d+", DIGITS),
            Map.entry(HIDDEN, ""));

    /** {@code source} cut into its pieces (an unknown escape counts as its character). */
    private static List<Token> tokens(String source) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < source.length()) {
            Map.Entry<String, String> found = null;
            for (Map.Entry<String, String> swallow : SWALLOWS) {
                if (source.startsWith(swallow.getKey(), i)) {
                    found = swallow;
                    break;
                }
            }
            if (found != null) {
                int end = i + found.getKey().length();
                tokens.add(new Token(i, end, '\0', found.getKey().equals(HIDDEN) ? null : found.getValue(), true));
                i = end;
                continue;
            }
            char c = source.charAt(i);
            if (c == '\\' && i + 1 < source.length()) {
                char next = source.charAt(i + 1);
                if (next == 'u' && i + 6 <= source.length() && source.substring(i + 2, i + 6).matches("[0-9a-fA-F]{4}")) {
                    tokens.add(new Token(i, i + 6, (char) Integer.parseInt(source.substring(i + 2, i + 6), 16), null,
                            false));
                    i += 6;
                    continue;
                }
                char literal = next == 'n' ? '\n' : next == 'r' ? '\r' : next == 't' ? '\t' : next;
                tokens.add(new Token(i, i + 2, literal, null, false));
                i += 2;
                continue;
            }
            tokens.add(new Token(i, i + 1, c, null, false));
            i++;
        }
        return tokens;
    }

    /**
     * A piece of a pattern source: a literal character, or a replacement ({@code swallows}: the characters it stands
     * for; {@code null} for {@link #HIDDEN}, a border, see {@link #matchFrom}).
     */
    private record Token(int start, int end, char literal, String swallows, boolean replacement) {
        boolean takes(char c) {
            return swallows != null && swallows.indexOf(c) >= 0;
        }
    }

    /**
     * Where {@code typed} stands in the pattern source {@code source}, derived from Playwright's rules: each of its
     * characters is either there literally or taken in by one of the replacements of {@code dynamicContent}, at any
     * place, and a replacement at either border may reach into the neighbours. A place made only of replacements gives
     * no character away and is not counted (other numbers of the check stay). Answers {start, end} in the source.
     */
    static List<int[]> spans(String source, String typed) {
        List<int[]> spans = new ArrayList<>();
        if (source == null || typed == null || typed.isEmpty()) {
            return spans;
        }
        List<Token> tokens = tokens(source);
        // every start counts: a place may begin inside an earlier one; overlapping places are merged (review of #1840)
        for (int i = 0; i < tokens.size(); i++) {
            int end = matchFrom(tokens, i, typed);
            if (end < 0) {
                continue;
            }
            int start = tokens.get(i).start();
            int stop = tokens.get(end).end();
            int[] last = spans.isEmpty() ? null : spans.get(spans.size() - 1);
            if (last != null && start < last[1]) {
                last[1] = Math.max(last[1], stop);
            } else {
                spans.add(new int[]{start, stop});
            }
        }
        return spans;
    }

    /**
     * The last piece of the shortest place from piece {@code first} that holds all of {@code typed} with at least one
     * literal character, or -1. States: how much of {@code typed} is placed, and whether a literal was among it.
     */
    private static int matchFrom(List<Token> tokens, int first, String typed) {
        int n = typed.length();
        // reached[p][l]: p characters placed, l = 1 when a literal was among them
        boolean[][] reached = new boolean[n + 1][2];
        reached[0][0] = true;
        for (int k = first; k < tokens.size(); k++) {
            Token token = tokens.get(k);
            if (token.replacement() && token.swallows() == null) {
                // a hidden place (.+) gives nothing away: a border no place runs across (review of #1840)
                return -1;
            }
            boolean[][] next = new boolean[n + 1][2];
            boolean any = false;
            for (int p = 0; p < n; p++) {
                for (int l = 0; l < 2; l++) {
                    if (!reached[p][l]) {
                        continue;
                    }
                    if (!token.replacement()) {
                        if (typed.charAt(p) == token.literal()) {
                            next[p + 1][1] = true;
                            any = true;
                        }
                        continue;
                    }
                    for (int q = p; q < n && token.takes(typed.charAt(q)); q++) {
                        next[q + 1][l] = true;
                        any = true;
                    }
                }
            }
            if (next[n][1]) {
                return k;
            }
            if (!any) {
                return -1;
            }
            reached = next;
        }
        return -1;
    }

    /** {@code source} with every place of {@code typed} ({@link #spans}) replaced by {@code by}. */
    private static String replaceSpans(String source, String typed, String by) {
        List<int[]> spans = spans(source, typed);
        if (spans.isEmpty()) {
            return source;
        }
        StringBuilder clean = new StringBuilder();
        int from = 0;
        for (int[] span : spans) {
            clean.append(source, from, span[0]).append(by);
            from = span[1];
        }
        String result = clean.append(source.substring(from)).toString();
        // two hidden places next to each other are one
        while (result.contains(HIDDEN + HIDDEN)) {
            result = result.replace(HIDDEN + HIDDEN, HIDDEN);
        }
        return result;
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
