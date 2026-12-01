package com.aresstack.spaceharvester.provingground.gherkin;

/**
 * The text of new Gherkin files (ADR 0050, step 5): German Gherkin. A suite is the feature, its Gherkin test cases are
 * the scenarios in it (Angelo 01.12.2026, as in Cucumber).
 */
public final class FeatureTemplate {

    private FeatureTemplate() {
    }

    /** A feature and a scenario named {@code name}; a comment says which lines a step starts with. */
    public static String of(String name) {
        return feature(name) + "\n" + scenario(name);
    }

    /** The head of a suite's feature, named {@code name}, without scenarios. */
    public static String feature(String name) {
        return """
                # language: de
                Funktionalität: %s
                """.formatted(title(name));
    }

    /** A scenario named {@code name} to append to a feature; a comment says which lines a step starts with. */
    public static String scenario(String name) {
        return """
                  Szenario: %s
                    # Schritte: Angenommen …, Wenn …, Dann …, Und …
                    # Ein aufgenommener Testfall: Angenommen der Testfall "<Suite>/<Testfall>" wurde abgespielt
                """.formatted(title(name));
    }

    static String title(String name) {
        return name.replace('\n', ' ').strip();
    }
}
