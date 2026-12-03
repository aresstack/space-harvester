package com.aresstack.spaceharvester.provingground.site;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules of a new password (Auftrag 3b), moved from WD4J's LoginTool; all data invented. */
class PasswordRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);
    private static final String USER = "obstladen";
    private static final String OLD = "Apfel.Kern";

    @Test
    void theDefaultsAreWd4jsValues() {
        PasswordRules rules = PasswordRules.DEFAULTS;
        assertEquals(8, rules.length());
        assertEquals("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789.<>*%_?=#$-+", rules.allowed());
        assertTrue(rules.noMonthYear() && rules.limitUserChars() && rules.limitDigitRun() && rules.differFromOld());
        assertEquals(3, rules.maxUserChars());
        assertEquals(3, rules.maxDigitRun());
        assertEquals(3, rules.differFrom());
        assertEquals(1000, rules.attempts());
    }

    @Test
    void aSuggestionMeetsTheRules() {
        Random random = new Random(7);
        for (int i = 0; i < 200; i++) {
            String suggested = PasswordRules.DEFAULTS.suggest(USER, OLD, TODAY, random);
            assertTrue(PasswordRules.DEFAULTS.violations(suggested, USER, OLD, TODAY).isEmpty(), suggested);
        }
    }

    @Test
    void everyBrokenRuleIsNamedOneBelowTheOtherWithoutTheCandidate() {
        // too long, a space, the month „11“, five letters of the user name, digits 1234, „e“ at place 4 as in the old
        String candidate = "olse a11234";
        List<String> broken = PasswordRules.DEFAULTS.violations(candidate, USER, OLD, TODAY);
        assertEquals(List.of("Das Passwort muss genau 8 Zeichen lang sein.",
                "Es enthält ein Zeichen, das nicht erlaubt ist. Erlaubt sind: " + PasswordRules.DEFAULT_ALLOWED,
                "Es enthält den Monat oder das Jahr zweistellig.",
                "Es enthält mehr als 3 Zeichen aus dem Benutzernamen.",
                "Es enthält eine Ziffernfolge mit mehr als 3 Ziffern.",
                "Ab Stelle 4 darf kein Zeichen an derselben Stelle stehen wie im alten Passwort."), broken);
        broken.forEach(sentence -> assertFalse(sentence.contains(candidate)));
    }

    @Test
    void aRuleSwitchedOffIsNotChecked() {
        PasswordRules lax = new PasswordRules(8, null, false, false, 3, false, 3, false, 3, 1000);
        assertTrue(lax.violations("Kern1234", "Kern", "Kern1234", TODAY).isEmpty());
        assertFalse(PasswordRules.DEFAULTS.violations("Kern1234", "Kern", "Kern1234", TODAY).isEmpty());
    }

    @Test
    void theNumbersAreSettings() {
        PasswordRules longer = PasswordRules.DEFAULTS;
        longer = new PasswordRules(12, longer.allowed(), true, true, 1, true, 2, true, 0, 5000);
        assertEquals(12, longer.suggest(USER, OLD, TODAY, new Random(3)).length());
        assertTrue(longer.violations("Xy9zQw8vRt7u", USER, OLD, TODAY).isEmpty());
        assertEquals(List.of("Es enthält eine Ziffernfolge mit mehr als 2 Ziffern."),
                longer.violations("Xy9zQw8vR123", USER, OLD, TODAY));
    }

    @Test
    void noSuggestionAfterTheAttemptsSaysSo() {
        PasswordRules impossible = new PasswordRules(4, "1", true, false, 3, false, 3, false, 3, 10);
        IllegalStateException none = assertThrows(IllegalStateException.class,
                () -> impossible.suggest(USER, OLD, LocalDate.of(2011, 11, 11), new Random(1)));
        assertTrue(none.getMessage().contains("10 Versuchen"));
    }

    @Test
    void digitRunsAsInWd4j() {
        assertFalse(PasswordRules.hasDigitRun("a123b", 3));
        assertTrue(PasswordRules.hasDigitRun("a1234b", 3));
        assertTrue(PasswordRules.hasDigitRun("x9876", 3));
        assertFalse(PasswordRules.hasDigitRun("1357", 3));
    }

    @Test
    void thePageOfTheChangeIsAPathOnTheHostOfTheEntry() {
        PasswordChange change = PasswordChange.NONE.withPath("konto/passwort");
        assertEquals("https://obst.example:8443/konto/passwort", change.address("https://obst.example:8443/start?x=1"));
        assertEquals(PasswordChange.NO_PAGE, PasswordChange.NONE.missing());
        assertEquals("Es fehlt: Feld neues Passwort, Feld Wiederholung, Knopf Absenden (Erweitert › Passwortwechsel).",
                change.missing());
        assertEquals("Es fehlt: Feld neues Passwort, Feld Wiederholung (Erweitert › Passwortwechsel).",
                change.withFields("", "", "", "#ok").missing(), "nur die fehlenden");
        assertEquals(null, change.withFields("", "#neu", "#wdh", "#ok").missing());
    }
}
