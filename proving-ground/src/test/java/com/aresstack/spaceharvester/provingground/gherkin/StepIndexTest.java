package com.aresstack.spaceharvester.provingground.gherkin;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StepIndexTest {

    private static final String FEATURE = """
            # language: de
            Funktionalität: Bestellung

              Szenario: Artikel in den Korb
                Angenommen der Testfall "konto/anmelden" wurde abgespielt
                Wenn ich nach "Apfel" suche
                Und ich den ersten Treffer (oben) in den Korb lege
                Dann steht 1 Artikel im Korb
                  \"""
                  Wenn das kein Schritt ist
                  \"""
            """;

    @Test
    void findsTheStepBehindEachLineAndTheLinesWithoutOne() {
        String steps = StepWriter.emptyClass("Bestellung");
        steps = StepWriter.add(steps, "Wenn", "ich nach \"Apfel\" suche", null).source()
                .replace("ich nach \\\"Apfel\\\" suche", "ich nach {string} suche");
        StepIndex index = new StepIndex(List.of(steps));

        assertEquals(4, StepIndex.lines(FEATURE).size(), "the doc string is no step line");
        assertTrue(index.match("der Testfall \"konto/anmelden\" wurde abgespielt").orElseThrow().builtIn());
        StepIndex.Definition search = index.match("ich nach \"Birne\" suche").orElseThrow();
        assertEquals("schritte.Bestellung", search.className());
        assertFalse(search.builtIn());
        assertEquals(List.of(7, 8), index.undefined(FEATURE).stream().map(StepIndex.FeatureLine::line).toList());
        assertEquals("ich den ersten Treffer (oben) in den Korb lege", StepIndex.lineAt(FEATURE, 7).text());
    }

    @Test
    void aWrittenStepMatchesExactlyItsLine() {
        String text = "ich den ersten Treffer (oben) in den Korb lege";
        StepWriter.Written written = StepWriter.add(StepWriter.emptyClass("Schritte"), "Und", text,
                "page.getByText(\"Treffer\").first().click();");
        StepIndex index = new StepIndex(List.of(written.source()));

        StepIndex.Definition step = index.match(text).orElseThrow();
        assertEquals("Wenn", step.keyword());
        assertEquals(written.line(), step.line());
        assertTrue(written.source().contains("public void ichDenErstenTrefferObenInDenKorbLege()"));
        assertTrue(written.source().contains("        page.getByText(\"Treffer\").first().click();"));
        assertTrue(index.match("ich den ersten Treffer oben in den Korb lege").isEmpty());
    }

    @Test
    void aSecondStepWithTheSameWordsGetsItsOwnNameAndAHandWrittenClassItsImports() {
        String source = "package schritte;\n\npublic class Eigene {\n}\n";
        String once = StepWriter.add(source, "Dann", "ist alles grün", null).source();
        String twice = StepWriter.add(once, "Dann", "ist alles grün!", null).source();

        assertTrue(twice.contains("void istAllesGruen()"));
        assertTrue(twice.contains("void istAllesGruen2()"));
        assertTrue(twice.contains("import io.cucumber.java.de.Dann;"));
        assertTrue(twice.contains("throw new PendingException("));
        assertEquals(1, twice.split("import io.cucumber.java.de.Dann;", -1).length - 1);
        assertTrue(GherkinRun.check(List.of(twice)).isEmpty(), () -> GherkinRun.check(List.of(twice)).toString());
    }

    @Test
    void recordedCodeReplacesTheNotDoneLineAndOtherwiseGoesToTheEndOfTheStep() {
        String text = "ich mich abmelde";
        StepWriter.Written pending = StepWriter.add(StepWriter.emptyClass("Schritte"), "Wenn", text, null);
        StepWriter.Written filled = StepWriter.fill(pending.source(), pending.line(),
                "page.getByText(\"Abmelden\").click();");
        assertFalse(filled.source().contains("PendingException(\""));
        assertTrue(filled.source().contains("        Page page = Browser.page();\n"
                + "        BrowserContext context = page.context();\n"
                + "        page.getByText(\"Abmelden\").click();\n    }\n"), filled.source());

        String again = StepWriter.fill(filled.source(), pending.line(), "assertThat(page).hasTitle(\"Start\");")
                .source();
        assertEquals(1, again.split("Browser.page\\(\\)", -1).length - 1, again);
        assertTrue(again.contains("click();\n        assertThat(page).hasTitle(\"Start\");\n    }\n"), again);
        assertTrue(GherkinRun.check(List.of(again)).isEmpty(), () -> GherkinRun.check(List.of(again)).toString());
    }

    @Test
    void recordedCodeGoesIntoTheBodyEvenWhenTheAnnotationHasBraces() {
        String source = """
                package schritte;

                import io.cucumber.java.de.Wenn;
                import io.cucumber.java.PendingException;

                public class Mengen {

                    @Wenn("ich {int} Birnen nehme")
                    public void birnen(int stueck) {
                        throw new PendingException("Noch nicht umgesetzt");
                    }
                }
                """;
        String filled = StepWriter.fill(source, 8, "page.getByText(\"Birne\").click();").source();
        assertTrue(filled.contains("@Wenn(\"ich {int} Birnen nehme\")\n    public void birnen(int stueck) {\n"
                + "        Page page = Browser.page();\n"), filled);
        assertFalse(filled.contains("PendingException(\""), filled);
        assertTrue(GherkinRun.check(List.of(filled)).isEmpty(), () -> GherkinRun.check(List.of(filled)).toString());
    }
}
