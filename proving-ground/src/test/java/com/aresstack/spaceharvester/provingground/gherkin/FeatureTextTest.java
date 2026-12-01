package com.aresstack.spaceharvester.provingground.gherkin;

import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Angelo 01.12.2026: Die Suite ist das Feature, ihre Gherkin-Testfälle sind die Szenarien darin (wie bei Cucumber). */
class FeatureTextTest {

    @TempDir
    Path directory;

    @Test
    void scenariosAreAddedRenamedAndRemovedInTheSuitesFeature() {
        String text = FeatureText.withScenario(FeatureTemplate.feature("Anmeldung"), "Gültiges Passwort");
        text = FeatureText.withScenario(text, "Falsches Passwort");
        assertEquals(List.of("Gültiges Passwort", "Falsches Passwort"), FeatureText.scenarios(text));
        assertTrue(text.startsWith("# language: de\nFunktionalität: Anmeldung\n"));
        assertEquals(4, FeatureText.scenarioLine(text, "Gültiges Passwort"));

        text = FeatureText.renameScenario(text, "Falsches Passwort", "Gesperrtes Konto");
        assertEquals(List.of("Gültiges Passwort", "Gesperrtes Konto"), FeatureText.scenarios(text));

        text = FeatureText.renameFeature(text, "Login");
        assertTrue(text.contains("Funktionalität: Login\n"));

        String without = FeatureText.removeScenario(text, "Gültiges Passwort");
        assertEquals(List.of("Gesperrtes Konto"), FeatureText.scenarios(without));
        assertFalse(without.contains("Gültiges Passwort"));
        assertTrue(without.contains("Funktionalität: Login"));
        assertEquals(-1, FeatureText.scenarioLine(without, "Gültiges Passwort"));
    }

    @Test
    void removingAScenarioKeepsTheTagsOfTheNextOne() {
        String text = """
                # language: de
                Funktionalität: Konto

                  @schnell
                  Szenario: Eins
                    Angenommen etwas

                  @langsam
                  Szenario: Zwei
                    Wenn etwas anderes
                """;
        String without = FeatureText.removeScenario(text, "Eins");
        assertEquals("""
                # language: de
                Funktionalität: Konto

                  @langsam
                  Szenario: Zwei
                    Wenn etwas anderes
                """, without);
    }

    @Test
    void theSuitesFeatureFileIsStoredInTheProjectAndGetsAFreeName() throws Exception {
        TestCaseEntry own = TestCaseEntry.of("konto", "Konto", "konto/konto.jsonl")
                .withFeatureFile("konto/konto.feature");
        String file = ProjectFile.defaultSuiteFeature(directory, "konto", List.of(own.featureFile()));
        assertEquals("konto/konto-2.feature", file);
        TestSuite suite = TestSuite.of("konto", "Konto", List.of(own)).withFeatureFile(file);
        ProjectFile.write(TestProject.of("P", List.of(suite)), directory);
        assertEquals(file, ProjectFile.read(directory).suite("konto").featureFile());
        assertEquals("Neu", ProjectFile.read(directory).suite("konto").withName("Neu").name());
    }

    @Test
    void keywordsInsideDocStringsAreText() {
        String text = String.join("\n", "Funktionalität: Notizen", "", "  Szenario: Eins",
                "    Wenn ich schreibe", "      \"\"\"", "      Szenario: kein Szenario", "      \"\"\"",
                "    Dann steht es da", "", "  Szenario: Zwei", "    Dann gut", "");
        assertEquals(List.of("Eins", "Zwei"), FeatureText.scenarios(text));
        assertEquals(-1, FeatureText.scenarioLine(text, "kein Szenario"));
        assertEquals(String.join("\n", "Funktionalität: Notizen", "", "  Szenario: Zwei", "    Dann gut", ""),
                FeatureText.removeScenario(text, "Eins"));
    }
}
