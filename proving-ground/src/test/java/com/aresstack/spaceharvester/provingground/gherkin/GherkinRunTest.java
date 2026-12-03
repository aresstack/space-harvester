package com.aresstack.spaceharvester.provingground.gherkin;

import com.microsoft.playwright.Page;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The proof of ADR 0050, section 9: a German {@code .feature} with invented content runs on the real Cucumber-JVM with
 * a step class compiled at run time; a line without a step is recognizable as not implemented; a recorded test case
 * plays as a step; a failing step names its error and the lines after it are skipped.
 */
class GherkinRunTest {

    @TempDir
    Path folder;

    private static final String STEPS = """
            package schritte;

            import io.cucumber.java.de.Angenommen;
            import io.cucumber.java.de.Dann;
            import io.cucumber.java.de.Wenn;
            import com.aresstack.spaceharvester.provingground.gherkin.Browser;

            public class Warenkorb {
                private int anzahl;

                @Angenommen("ein leerer Warenkorb")
                public void leer() {
                    anzahl = 0;
                }

                @Wenn("ich {int} Äpfel hineinlege")
                public void hinein(int stueck) {
                    anzahl += stueck;
                }

                @Dann("liegen {int} Stück darin")
                public void darin(int stueck) {
                    if (anzahl != stueck) {
                        throw new AssertionError("Erwartet " + stueck + ", im Warenkorb " + anzahl);
                    }
                }

                @Dann("heißt der Kunde {string}")
                public void kunde(String name) {
                    if (!name.equals(Browser.value("{{user.login}}"))) {
                        throw new AssertionError("Kunde " + Browser.value("{{user.login}}"));
                    }
                }
            }
            """;

    /** A session without a browser: values and played test cases are written down. */
    private static final class Written implements Browser.Session {
        final List<String> played = new ArrayList<>();

        @Override
        public Page page(String role) {
            throw new UnsupportedOperationException("kein Browser im Test");
        }

        @Override
        public String value(String text, String role) {
            return text.replace("{{user.login}}", "erika");
        }

        @Override
        public void testCase(String reference) {
            played.add(reference);
        }
    }

    @Test
    void aGermanFeatureRunsWithStepsCompiledAtRunTime() throws Exception {
        Path feature = folder.resolve("warenkorb.feature");
        Files.writeString(feature, """
                # language: de
                Funktionalität: Warenkorb

                  Szenario: Äpfel in den Warenkorb
                    Angenommen der Testfall "anmeldung/anmelden" wurde abgespielt
                    Und ein leerer Warenkorb
                    Wenn ich 3 Äpfel hineinlege
                    Dann liegen 3 Stück darin
                    Und heißt der Kunde "erika"

                  Szenario: Noch nicht fertig
                    Angenommen ein leerer Warenkorb
                    Wenn ich den Warenkorb bezahle
                    Dann liegen 0 Stück darin

                  Szenario: Falsch gezählt
                    Angenommen ein leerer Warenkorb
                    Wenn ich 2 Äpfel hineinlege
                    Dann liegen 5 Stück darin
                    Und heißt der Kunde "erika"
                """);
        Written session = new Written();

        GherkinRun.Outcome outcome = GherkinRun.run(feature, List.of(STEPS), session);

        assertEquals(null, outcome.failure(), String.valueOf(outcome));
        assertEquals(3, outcome.scenarios().size(), String.valueOf(outcome));
        GherkinRun.Scenario apples = outcome.scenarios().get(0);
        assertEquals("Äpfel in den Warenkorb", apples.name());
        assertTrue(apples.passed(), String.valueOf(apples));
        assertEquals(List.of(5, 6, 7, 8, 9), apples.lines().stream().map(GherkinRun.Line::line).toList());
        assertEquals("Angenommen", apples.lines().get(0).keyword());
        assertEquals(List.of("anmeldung/anmelden"), session.played, "a recorded test case plays as a step");

        GherkinRun.Scenario unfinished = outcome.scenarios().get(1);
        assertFalse(unfinished.passed());
        GherkinRun.Line pay = unfinished.lines().get(1);
        assertEquals("ich den Warenkorb bezahle", pay.text());
        assertTrue(pay.undefined(), "a line without a step: not implemented");
        assertEquals(GherkinRun.Status.SKIPPED, unfinished.lines().get(2).status());

        GherkinRun.Scenario wrong = outcome.scenarios().get(2);
        assertEquals(GherkinRun.Status.FAILED, wrong.lines().get(2).status());
        assertNotNull(wrong.lines().get(2).error());
        assertTrue(wrong.lines().get(2).error().contains("Erwartet 5, im Warenkorb 2"), wrong.lines().get(2).error());
        assertEquals(GherkinRun.Status.SKIPPED, wrong.lines().get(3).status());
        assertFalse(outcome.passed());
    }

    @Test
    void stepsThatDoNotCompileComeWithTheirLine() {
        var errors = GherkinRun.check(List.of(STEPS.replace("anzahl += stueck;", "anzahl += stueck")));
        assertEquals(1, errors.size(), String.valueOf(errors));
        assertEquals("schritte.Warenkorb", errors.get(0).unit());
        assertEquals(18, errors.get(0).line());
    }

    @Test
    void aFailingHookFailsTheScenario() throws Exception {
        Path feature = folder.resolve("vorbereitung.feature");
        Files.writeString(feature, """
                # language: de
                Funktionalität: Vorbereitung

                  Szenario: Die Vorbereitung bricht ab
                    Angenommen ein leerer Warenkorb
                """);
        String hook = """
                package schritte;

                import io.cucumber.java.After;

                public class Aufraeumen {
                    @After
                    public void aufraeumen() {
                        throw new IllegalStateException("Korb klemmt");
                    }
                }
                """;

        GherkinRun.Outcome outcome = GherkinRun.run(feature, List.of(STEPS, hook), new Written());

        assertFalse(outcome.passed(), String.valueOf(outcome));
        GherkinRun.Scenario scenario = outcome.scenarios().get(0);
        assertFalse(scenario.passed());
        GherkinRun.Line failed = scenario.lines().get(scenario.lines().size() - 1);
        assertEquals(GherkinRun.Status.FAILED, failed.status());
        assertTrue(failed.keyword().startsWith(GherkinRun.HOOK), failed.keyword());
        assertTrue(failed.error().contains("Korb klemmt"), failed.error());
    }

    @Test
    void aProjectWithoutOwnStepsRunsTheBuiltInOnes() throws Exception {
        Path feature = folder.resolve("nur-testfall.feature");
        Files.writeString(feature, """
                # language: de
                Funktionalität: Nur ein Testfall

                  Szenario: Anmelden
                    Angenommen der Testfall "anmeldung/anmelden" wurde abgespielt
                """);
        Written session = new Written();

        assertTrue(GherkinRun.check(List.of()).isEmpty());
        GherkinRun.Outcome outcome = GherkinRun.run(feature, List.of(), session);

        assertTrue(outcome.passed(), String.valueOf(outcome));
        assertEquals(List.of("anmeldung/anmelden"), session.played);
    }

    @Test
    void aStepOutsideARunSaysSo() {
        IllegalStateException outside = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                Browser::page);
        assertEquals(Browser.OUTSIDE, outside.getMessage());
    }
}
