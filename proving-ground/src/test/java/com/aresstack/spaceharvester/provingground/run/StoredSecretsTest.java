package com.aresstack.spaceharvester.provingground.run;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks saved before #1836 that hold a password: found with the password the run typed, cleaned as the recorder
 * does it now, and what cleaning cannot reach is named for removal (the safeguard of a saved test case). All passwords
 * invented.
 */
class StoredSecretsTest {

    private static final String PASSWORD = "Zebra-7319";

    private static TestStep step(String name, String text, String snapshot, String code) {
        JsonObject action = new JsonObject();
        action.addProperty("name", name);
        action.addProperty("selector", "#app");
        if (text != null) {
            action.addProperty("text", text);
        }
        if (snapshot != null) {
            action.addProperty("ariaSnapshot", snapshot);
        }
        return TestStep.action("page@1", action).withCode(code);
    }

    /** As the recorder saved it before: the password as Playwright's pattern in the check. */
    private static TestCase saved(String checkSnapshot) {
        return new TestCase("Anmeldung", List.of(
                step("fill", "{{secret.Passwort}}", null, "page.locator(\"#pw\").fill(\"{{secret.Passwort}}\");"),
                step("assertSnapshot", null, checkSnapshot, "assertThat(page.locator(\"#app\")).matchesAriaSnapshot("
                        + new com.google.gson.Gson().toJson(checkSnapshot) + ");")));
    }

    /** 29.11., rule 2: only where the check compares counts; a short password („app“) in its locator {@code #app} not. */
    @Test
    void aShortPasswordInTheLocatorOfASavedCheckIsNotNamed() {
        TestCase old = saved("- heading \"Willkommen\"");
        assertEquals(List.of(), StoredSecrets.checksWithSecrets(old, Set.of("app")));
        assertEquals(List.of(2), StoredSecrets.checksWithSecrets(saved("- heading \"Hallo app\""), Set.of("app")));
    }

    /**
     * Review of #1838: the password was typed by a login precondition, the case holds only the check. Without the
     * value here the cleaning changes nothing; the check the run named is then never reported clean.
     */
    @Test
    void aNamedCheckTheCleaningLeftAloneStaysNamed() {
        TestCase onlyCheck = new TestCase("Antrag", List.of(saved("- heading \"Zebra-7319\"").step(1)));
        StoredSecrets.Cleaned cleaned = StoredSecrets.clean(onlyCheck, List.of(), List.of(1));
        assertEquals(List.of(1), cleaned.remaining());
        StoredSecrets.Cleaned withValue = StoredSecrets.clean(onlyCheck, List.of(PASSWORD), List.of(1));
        assertEquals(List.of(), withValue.remaining(), "changed by the cleaning: clean");
    }

    /** Review of #1838: the fields typed before the case count, from the project's, suite's and own preconditions. */
    @Test
    void theFieldsOfAllPreconditionsCount() {
        com.aresstack.spaceharvester.provingground.model.TestCaseEntry login =
                com.aresstack.spaceharvester.provingground.model.TestCaseEntry.of("login", "Login", "a/login.jsonl");
        com.aresstack.spaceharvester.provingground.model.TestCaseEntry pin =
                com.aresstack.spaceharvester.provingground.model.TestCaseEntry.of("pin", "PIN", "a/pin.jsonl");
        com.aresstack.spaceharvester.provingground.model.TestCaseEntry antrag =
                com.aresstack.spaceharvester.provingground.model.TestCaseEntry.of("antrag", "Antrag", "b/antrag.jsonl")
                        .withPreconditions(List.of("a/pin"));
        com.aresstack.spaceharvester.provingground.model.TestProject project =
                new com.aresstack.spaceharvester.provingground.model.TestProject("P",
                        com.aresstack.spaceharvester.provingground.model.Scope.EMPTY, List.of("a/login"), List.of(),
                        null, List.of(
                        com.aresstack.spaceharvester.provingground.model.TestSuite.of("a", "A", List.of(login, pin)),
                        com.aresstack.spaceharvester.provingground.model.TestSuite.of("b", "B", List.of(antrag))));
        java.util.Map<String, TestCase> cases = java.util.Map.of(
                "a/login", new TestCase("Login", List.of(step("fill", "{{secret.Passwort}}", null, null))),
                "a/pin", new TestCase("PIN", List.of(step("fill", "{{secret.PIN}}", null, null))),
                "b/antrag", new TestCase("Antrag", List.of()));
        assertEquals(Set.of("Passwort", "PIN"), StoredSecrets.fields(project, "b/antrag", cases::get));
    }

    @Test
    void aSavedCheckWithThePasswordIsFoundAndCleanedWithoutNamingIt() {
        TestCase old = saved("- textbox \"Passwort\": /Zebra-\\d+/\n- heading \"Zebra-7319\" [level=1]");
        assertEquals(List.of(2), StoredSecrets.checksWithSecrets(old, Set.of(PASSWORD)));
        String notice = StoredSecrets.notice(old.name(), List.of(2));
        assertEquals("Prüfung in Schritt 2 von „Anmeldung“ enthält ein Passwort", notice);
        assertFalse(notice.contains("Zebra"));

        StoredSecrets.Cleaned cleaned = StoredSecrets.clean(old, List.of(PASSWORD));
        assertEquals(List.of(), cleaned.remaining());
        assertEquals("- textbox \"Passwort\": /.+/\n- heading /.+/ [level=1]", cleaned.testCase().step(1).ariaSnapshot());
        assertFalse(cleaned.testCase().step(1).code().contains("Zebra"), cleaned.testCase().step(1).code());
        assertEquals(old.step(0).toJson(), cleaned.testCase().step(0).toJson(), "other steps stay");
    }

    /**
     * The safeguard of a saved test case: a form the replacement deliberately does not know (a line outside
     * Playwright's „- key: value“) stays after cleaning; that check is named for removal, and removal takes only it.
     */
    @Test
    void whatCleaningCannotReachIsNamedForRemoval() {
        TestCase old = saved("- paragraph: Anfang\n    Zebra-7319");
        StoredSecrets.Cleaned cleaned = StoredSecrets.clean(old, List.of(PASSWORD));
        assertEquals(List.of(2), cleaned.remaining());
        TestCase removed = StoredSecrets.without(cleaned.testCase(), cleaned.remaining());
        assertEquals(1, removed.size());
        assertEquals("fill", removed.step(0).name());
        assertFalse(removed.steps().stream().anyMatch(s -> s.toJson().toString().contains("Zebra")));
    }

    @Test
    void thePasswordsComeFromTheVaultFieldsTheTestCaseTypes() {
        TestCase old = saved("- text: x");
        assertEquals(Set.of("Passwort"), StoredSecrets.fields(old));
        Credentials vault = user -> new UserCredentials("bea.login", () -> PASSWORD, () -> null,
                field -> "PIN".equals(field) ? "4711" : null);
        assertEquals(List.of(PASSWORD), StoredSecrets.values(old, List.of(new TestUser("sb", "Test/SB", "")), vault));
        assertTrue(StoredSecrets.checksWithSecrets(old, Set.of(PASSWORD)).isEmpty(), "a clean check is not named");
    }
}
