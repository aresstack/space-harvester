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
