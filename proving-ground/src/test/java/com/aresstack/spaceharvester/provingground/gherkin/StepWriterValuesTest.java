package com.aresstack.spaceharvester.provingground.gherkin;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ADR 0050, step 8 (Angelo 01.12.2026): values the tester named in a sentence („ein Kunde 42“, „nach "Märchen"“) and
 * that the recorded code uses become parameters of the step, so the step runs with other values in other lines. A value
 * the code does not use stays text. Invented data.
 */
class StepWriterValuesTest {

    @Test
    void aNamedNumberUsedInTheCodeBecomesAnIntParameter() {
        String source = StepWriter.addWithValues(StepWriter.emptyClass("Kunden"), "Wenn",
                "ich den Kunden 42 aufrufe", "page.getByLabel(\"Kundennummer\").fill(\"42\");\n"
                        + "page.getByText(\"Aufrufen\").click();").source();
        assertTrue(source.contains("@Wenn(\"ich den Kunden {int} aufrufe\")"), source);
        assertTrue(source.contains("(int zahl1)"), source);
        assertTrue(source.contains("fill(String.valueOf(zahl1))"), source);
        assertFalse(source.contains("\"42\""), source);
        assertEquals(List.of(), GherkinRun.check(List.of(source)));
        StepIndex index = new StepIndex(List.of(source));
        assertTrue(index.match("ich den Kunden 7 aufrufe").isPresent(), "runs with another number");
    }

    @Test
    void aQuotedValueBecomesAStringParameterAndAValueTheCodeDoesNotUseStaysText() {
        String source = StepWriter.addWithValues(StepWriter.emptyClass("Kunden"), "Wenn",
                "ich bei Kunde 42 den Button \"Entfernen\" drücke",
                "page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(\"Entfernen\")).click();")
                .source();
        assertTrue(source.contains("@Wenn(\"ich bei Kunde 42 den Button {string} drücke\")"), source);
        assertTrue(source.contains("setName(text1)"), source);
        assertEquals(List.of(), GherkinRun.check(List.of(source)));
        StepIndex index = new StepIndex(List.of(source));
        assertTrue(index.match("ich bei Kunde 42 den Button \"Sperren\" drücke").isPresent());
        assertFalse(index.match("ich bei Kunde 7 den Button \"Sperren\" drücke").isPresent(), "42 is text");
    }

    @Test
    void freeSpeechWithoutValuesStaysOneFixedSentence() {
        String source = StepWriter.addWithValues(StepWriter.emptyClass("Kunden"), "Dann",
                "ist der Kunde gelöscht", "assertThat(page.getByText(\"Gelöscht\")).isVisible();").source();
        assertTrue(source.contains("@Dann(\"ist der Kunde gelöscht\")"), source);
        assertEquals(List.of(), GherkinRun.check(List.of(source)));
    }

    @Test
    void aNumberWithLeadingZerosStaysTextSoTheRecordingIsUnchanged() {
        String source = StepWriter.addWithValues(StepWriter.emptyClass("Kunden"), "Wenn",
                "ich den Kunden 0042 aufrufe", "page.getByLabel(\"Kundennummer\").fill(\"0042\");").source();
        assertTrue(source.contains("@Wenn(\"ich den Kunden 0042 aufrufe\")"), source);
        assertTrue(source.contains("fill(\"0042\")"), source);
        assertEquals(List.of(), GherkinRun.check(List.of(source)));
    }
}
