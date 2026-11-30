package com.aresstack.spaceharvester.provingground.gherkin;

/** The text of a new Gherkin test case (ADR 0050, step 5): German Gherkin, one scenario, the steps still to write. */
public final class FeatureTemplate {

    private FeatureTemplate() {
    }

    /** A feature and a scenario named {@code name}; a comment says which lines a step starts with. */
    public static String of(String name) {
        String title = name.replace('\n', ' ').strip();
        return """
                # language: de
                Funktionalität: %s

                  Szenario: %s
                    # Schritte: Angenommen …, Wenn …, Dann …, Und …
                    # Ein aufgenommener Testfall: Angenommen der Testfall "<Suite>/<Testfall>" wurde abgespielt
                """.formatted(title, title);
    }
}
