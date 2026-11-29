package com.aresstack.spaceharvester.provingground.recorder;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The port of Playwright's rules; expected values as Playwright 1.62 writes them (taken from its code and from the
 * live recordings in {@code PasswordInPageStateLiveTest}). All passwords invented.
 */
class AriaSecretsTest {

    private static final AriaSecrets.Secret SECRET = new AriaSecrets.Secret("Zebra-7319", "{{secret.Passwort}}");

    @Test
    void playwrightsGuessedPatterns() {
        assertEquals("/Zebra-\\d+/", AriaSecrets.convertToBestGuessRegex("Zebra-7319"));
        assertEquals("/\\d+/", AriaSecrets.convertToBestGuessRegex("73194628"));
        // no word boundary between digits and letters: only the last group becomes a pattern
        assertEquals("/ab12cd34-\\d+/", AriaSecrets.convertToBestGuessRegex("ab12cd34-56"));
        // a single digit stays: no pattern, the text itself
        assertEquals("Zebra-7", AriaSecrets.convertToBestGuessRegex("Zebra-7"));
        // ".s" between word boundaries is "2s" for Playwright: a pattern ([\\d,.]+[hmsp]+), the rest escaped
        assertEquals("/Pa[\\d,.]+[hmsp]+\\(s\\)\\*w\\/rd\"9/", AriaSecrets.convertToBestGuessRegex("Pa.s(s)*w/rd\"9"));
        assertEquals("/x\\/y\\. \\d+/", AriaSecrets.convertToBestGuessRegex("x/y. 12"));
        assertEquals("/[0-9a-fA-F-]+ \\d+[hmsp]+ [\\d,.]+[bkmBKM]+/",
                AriaSecrets.convertToBestGuessRegex("550e8400-e29b-41d4-a716-446655440000 20ms 2,5mb"));
    }

    /**
     * Review of #1836 (29.11.): next to word characters, digits, comma, point or unit letters Playwright guesses
     * another pattern for the page text than for the password alone (a border of the password melts with its
     * neighbour into one replacement). Whatever it guesses, no part of the password stays in the check or in a shown
     * state, the check still matches the page, and the safeguard finds what the replacement would have missed.
     */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, value = {
            "Zebra-7319|Bestand |kb", "Zebra-7319|Dauer |ms", "Zebra-7319|Wert |,5", "Zebra-7319|Preis |.50",
            "Zebra-7319|42|", "Zebra-7319|x|", "Zebra-7319|_|_", "12-ab-34|x|", "12-ab-34|Nr. |kb",
            "ab12cd34-56||ms", "ab12cd34-56|Q|,75", "ab-7.5|Dauer |ms", "ab-7|Wert |,5", "ab-7|Preis |.50",
            "7-ab|1|", "7-ab|_|_"})
    void noPartOfThePasswordStaysWhateverItsNeighbours(String password, String before, String after) {
        String page = (before == null ? "" : before) + password + (after == null ? "" : after);
        String guessed = AriaSecrets.convertToBestGuessRegex(page);
        AriaSecrets.Secret secret = new AriaSecrets.Secret(password, "{{secret.Passwort}}");
        String check = "- paragraph: " + AriaSecrets.yamlEscapeValueIfNeeded(guessed);
        String hidden = AriaSecrets.checked(check, List.of(secret));
        String value = AriaSecrets.unquoted(hidden.substring("- paragraph: ".length()));
        assertFalse(AriaSecrets.leaks(hidden, password), guessed + " -> " + hidden);
        for (String part : parts(password)) {
            assertFalse(literals(value).contains(part), "part „" + part + "“ of the password stays: " + guessed
                    + " -> " + hidden);
        }
        assertTrue(java.util.regex.Pattern.compile(value.substring(1, value.length() - 1).replace("\\/", "/"))
                .matcher(page).find(), "the check still matches the page: " + value);
        // the safeguard alone (before replacing) sees the password in the guessed pattern
        assertTrue(AriaSecrets.leaks(check, password), "safeguard: " + check);
        String shown = AriaSecrets.shown(check, List.of(secret));
        for (String part : parts(password)) {
            assertFalse(literals(AriaSecrets.unquoted(shown.substring("- paragraph: ".length()))).contains(part),
                    "shown: " + shown);
        }
    }

    /**
     * Review of #1840: a hidden place ({@code .+}) gives nothing away and is a border no place runs across: a check
     * cleaned to „Z.+“ (the page showed „ZZebra-7319“) does not count as leaking for its literal „Z“.
     */
    @Test
    void aHiddenPlaceIsABorder() {
        assertFalse(AriaSecrets.leaks("- paragraph: /Z.+/", "Zebra-7319"));
        assertFalse(AriaSecrets.leaks("- paragraph: /.+9/", "Zebra-7319"));
        assertEquals("- paragraph: /Z.+/", AriaSecrets.checked("- paragraph: /Z.+/", List.of(SECRET)));
    }

    /** Characters already hidden give no evidence: the rest next to a hidden place is no password (review of #1840). */
    @Test
    void whatIsLeftNextToAHiddenPlaceIsNoPassword() {
        String checked = AriaSecrets.checked("- paragraph: abcbc", List.of(new AriaSecrets.Secret("abc", "{{secret.P}}")));
        assertFalse(checked.contains("abc"), checked);
        assertFalse(AriaSecrets.leaks(checked, "abc"), checked);
    }

    /** A place that overlaps an earlier one is hidden too, nothing of the password stays (review of #1840). */
    @Test
    void overlappingPlacesAreHiddenTogether() {
        String password = "12-ab12";
        String checked = AriaSecrets.checked("- paragraph: /[\\d,.]+[bkmBKM]+-ab12-ab12/",
                List.of(new AriaSecrets.Secret(password, "{{secret.P}}")));
        assertFalse(checked.contains("ab12"), checked);
        assertFalse(AriaSecrets.leaks(checked, password), checked);
    }

    /** The counter-test: patterns without the password stay as Playwright wrote them. */
    @Test
    void aPatternWithoutThePasswordStays() {
        String check = String.join("\n", "- paragraph: /Bestellung \\d+ vom \\d+\\.\\d+/",
                "- text: /Bestand [\\d,.]+[bkmBKM]+/", "- cell: /Zebra-Streifen \\d+/", "- cell: /ra-\\d+/");
        assertEquals(check, AriaSecrets.checked(check, List.of(SECRET)));
        assertEquals(check, AriaSecrets.checked(check, List.of(new AriaSecrets.Secret("1234", "{{secret.PIN}}"))));
        assertFalse(AriaSecrets.leaks(check, "1234"), "a pattern of digits gives no digit away");
    }

    /** The parts of {@code password} of two characters and more that hold a letter or a digit. */
    private static List<String> parts(String password) {
        List<String> parts = new java.util.ArrayList<>();
        for (int i = 0; i < password.length(); i++) {
            for (int j = i + 2; j <= password.length(); j++) {
                String part = password.substring(i, j);
                if (part.chars().anyMatch(Character::isLetterOrDigit)) {
                    parts.add(part);
                }
            }
        }
        return parts;
    }

    /** The text a pattern source keeps literally (escapes resolved, the replacements of Playwright and .+ taken out). */
    private static String literals(String pattern) {
        String source = pattern.startsWith("/") && pattern.endsWith("/") && pattern.length() > 1
                ? pattern.substring(1, pattern.length() - 1) : pattern;
        for (String token : List.of("[0-9a-fA-F-]+", "[\\d,.]+[bkmBKM]+", "[\\d,.]+[hmsp]+", "\\d+[hmsp]+",
                "\\d+\\.\\d+", "\\d+,\\d+", "\\d+", ".+")) {
            source = source.replace(token, "\u0000");
        }
        return source.replaceAll("\\\\(.)", "$1");
    }

    @Test
    void playwrightsYamlQuoting() {
        assertEquals("Zebra-7319", AriaSecrets.yamlEscapeValueIfNeeded("Zebra-7319"));
        assertEquals("\"-Ab 12: #x\"", AriaSecrets.yamlEscapeValueIfNeeded("-Ab 12: #x"));
        assertEquals("\"73194628\"", AriaSecrets.yamlEscapeValueIfNeeded("73194628"));
        assertEquals("\"{{secret.Passwort}}\"", AriaSecrets.yamlEscapeValueIfNeeded("{{secret.Passwort}}"));
        assertEquals("\"a\\\"b\\\\c\\nd\"", AriaSecrets.yamlEscapeValueIfNeeded("a\"b\\c\nd"));
        assertEquals("a\"b\\c\nd", AriaSecrets.unquoted(AriaSecrets.yamlEscapeValueIfNeeded("a\"b\\c\nd")));
    }

    @Test
    void aCheckHidesThePasswordAndKeepsTheRest() {
        String check = String.join("\n", "- textbox \"Passwort\": /Zebra-\\d+/",
                "- paragraph: \"/Eingegeben: Zebra-\\\\d+/\"",
                "- 'heading \"x: y\"': Zebra-7319 bestätigt",
                "- text: Bestellung 4711",
                "- textbox \"Name\": /Kunde \\d+/");
        String hidden = AriaSecrets.checked(check, List.of(SECRET));
        assertEquals(String.join("\n", "- textbox \"Passwort\": /.+/",
                "- paragraph: \"/Eingegeben: .+/\"",
                "- 'heading \"x: y\"': /.+ bestätigt/",
                "- text: Bestellung 4711",
                "- textbox \"Name\": /Kunde \\d+/"), hidden);
    }

    @Test
    void aPasswordOfDigitsOnlyIsHiddenAsTextButItsPatternGivesNothingAway() {
        AriaSecrets.Secret digits = new AriaSecrets.Secret("73194628", "{{secret.Passwort}}");
        assertEquals(List.of("73194628"), AriaSecrets.patternForms("73194628"));
        assertEquals("- textbox \"Passwort\": /\\d+/\n- text: /.+/",
                AriaSecrets.checked("- textbox \"Passwort\": /\\d+/\n- text: \"73194628\"", List.of(digits)));
    }

    @Test
    void charactersWithAMeaningStayValidInPatternAndYaml() {
        AriaSecrets.Secret special = new AriaSecrets.Secret("Pa.s(s)*w/rd\"9", "{{secret.Passwort}}");
        // the forms Playwright writes: the password inside a longer text with a pattern, and alone
        String inText = AriaSecrets.yamlEscapeValueIfNeeded(AriaSecrets.convertToBestGuessRegex("Nr. 12: Pa.s(s)*w/rd\"9"));
        String alone = AriaSecrets.yamlEscapeValueIfNeeded(AriaSecrets.convertToBestGuessRegex("Pa.s(s)*w/rd\"9"));
        String hidden = AriaSecrets.checked("- text: " + inText + "\n- textbox \"Passwort\": " + alone, List.of(special));
        assertFalse(hidden.contains("w\\/rd") || hidden.contains("w/rd"), hidden);
        assertEquals("- text: \"/Nr\\\\. \\\\d+: .+/\"\n- textbox \"Passwort\": /.+/", hidden);
    }

    @Test
    void aShownPageStateGetsTheVariable() {
        String shown = AriaSecrets.shown("- textbox \"Passwort\" [ref=e4]: Zebra-7319\n- paragraph: \"Eingegeben: Zebra-7319\"",
                List.of(SECRET));
        assertEquals("- textbox \"Passwort\" [ref=e4]: \"{{secret.Passwort}}\"\n"
                + "- paragraph: \"Eingegeben: {{secret.Passwort}}\"", shown);
        assertTrue(AriaSecrets.shown("- text: nichts", List.of(SECRET)).equals("- text: nichts"));
    }
}
