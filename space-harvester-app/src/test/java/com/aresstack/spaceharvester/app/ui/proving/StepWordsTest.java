package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Schritte in Worten (UX-Manager 29.11.2026); was sich nicht sicher lesen lässt, bleibt Playwrights Rohtext. */
class StepWordsTest {

    private static TestStep step(String name, String selector, String text) {
        JsonObject action = new JsonObject();
        action.addProperty("name", name);
        action.addProperty("selector", selector);
        if (text != null) {
            action.addProperty("text", text);
        }
        return TestStep.action("page@1", action);
    }

    @Test
    void readableWhereTheLocatorSaysItAndRawOtherwise() {
        assertThat(StepWords.of(TestStep.navigate("page@1", "https://bibliothek.example/konto")))
                .isEqualTo("Seite öffnen: https://bibliothek.example/konto");
        assertThat(StepWords.of(step("click", "internal:role=link[name=\"Suche\"i]", null)))
                .isEqualTo("Klick auf Link ‚Suche‘");
        assertThat(StepWords.of(step("click", "internal:role=button[name=\"Suchen\"s]", null)))
                .isEqualTo("Klick auf Knopf ‚Suchen‘");
        assertThat(StepWords.of(step("fill", "internal:label=\"Titel\"i", "Der kleine Drache")))
                .isEqualTo("Eingabe in ‚Titel‘: Der kleine Drache");
        assertThat(StepWords.of(step("click", "internal:text=\"Mehr \\\"Infos\\\"\"i", null)))
                .isEqualTo("Klick auf Text ‚Mehr \"Infos\"‘");
        assertThat(StepWords.of(step("check", "internal:role=checkbox[name=\"Merken\"i]", null)))
                .isEqualTo("Ankreuzen: Kästchen ‚Merken‘");

        TestStep css = step("click", "#suche >> nth=2", null);
        assertThat(StepWords.of(css)).isEqualTo(css.describe());
        TestStep unknownRole = step("click", "internal:role=tree[name=\"Ordner\"i]", null);
        assertThat(StepWords.of(unknownRole)).isEqualTo(unknownRole.describe());
        TestStep press = step("press", "internal:label=\"Titel\"i", null);
        assertThat(StepWords.of(press)).isEqualTo(press.describe());
    }
}
