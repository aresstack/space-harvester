package com.aresstack.spaceharvester.provingground.gherkin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Edits the text of a feature file line by line, without parsing it fully: a suite is the feature, its Gherkin test
 * cases are the scenarios in it, found by their name (Angelo 01.12.2026, as in Cucumber). German and English keywords.
 */
public final class FeatureText {

    /** What a feature line starts with. */
    static final List<String> FEATURE = List.of("Funktionalität:", "Funktion:", "Feature:");
    /** What a scenario line starts with (outlines too). */
    static final List<String> SCENARIO = List.of("Szenariogrundriss:", "Szenarien:", "Szenario:", "Grundriss:",
            "Beispiel:", "Scenario Outline:", "Scenario Template:", "Scenario:", "Example:");
    /** Lines that end a scenario besides the next scenario. */
    static final List<String> SECTION = List.of("Regel:", "Rule:", "Hintergrund:", "Background:");

    private FeatureText() {
    }

    /** The names of the scenarios in order. */
    public static List<String> scenarios(String text) {
        List<String> names = new ArrayList<>();
        List<String> lines = lines(text);
        boolean[] payload = docStrings(lines);
        for (int i = 0; i < lines.size(); i++) {
            String name = payload[i] ? null : after(lines.get(i), SCENARIO);
            if (name != null) {
                names.add(name);
            }
        }
        return names;
    }

    /** The line (from 1) of the scenario named {@code name}, or -1. */
    public static int scenarioLine(String text, String name) {
        List<String> lines = lines(text);
        String wanted = FeatureTemplate.title(name);
        boolean[] payload = docStrings(lines);
        for (int i = 0; i < lines.size(); i++) {
            if (!payload[i] && wanted.equals(after(lines.get(i), SCENARIO))) {
                return i + 1;
            }
        }
        return -1;
    }

    /** {@code text} with a scenario named {@code name} at the end. */
    public static String withScenario(String text, String name) {
        String base = text == null ? "" : text;
        if (!base.isEmpty() && !base.endsWith("\n")) {
            base += "\n";
        }
        return base + "\n" + FeatureTemplate.scenario(name);
    }

    /** {@code text} with the scenario {@code from} named {@code to}; unchanged when there is none. */
    public static String renameScenario(String text, String from, String to) {
        int line = scenarioLine(text, from);
        return line < 0 ? text : retitle(text, line - 1, SCENARIO, to);
    }

    /** {@code text} with the feature named {@code name}; unchanged when it has no feature line. */
    public static String renameFeature(String text, String name) {
        List<String> lines = lines(text);
        boolean[] payload = docStrings(lines);
        for (int i = 0; i < lines.size(); i++) {
            if (!payload[i] && after(lines.get(i), FEATURE) != null) {
                return retitle(text, i, FEATURE, name);
            }
        }
        return text;
    }

    /**
     * {@code text} without the scenario {@code name}: its tags above it, its line and everything up to the next
     * scenario (or rule, background), without that one's tags. Unchanged when there is none.
     */
    public static String removeScenario(String text, String name) {
        int line = scenarioLine(text, name);
        if (line < 0) {
            return text;
        }
        List<String> lines = new ArrayList<>(lines(text));
        int start = line - 1;
        while (start > 0 && tag(lines.get(start - 1))) {
            start--;
        }
        boolean[] payload = docStrings(lines);
        int end = line;
        while (end < lines.size() && (payload[end] || after(lines.get(end), SCENARIO) == null
                && after(lines.get(end), SECTION) == null)) {
            end++;
        }
        while (end > line && (tag(lines.get(end - 1)) || lines.get(end - 1).isBlank())) {
            end--;
        }
        // eine Leerzeile vor dem entfernten Szenario gehört zu ihm
        if (start > 0 && lines.get(start - 1).isBlank()) {
            start--;
        }
        lines.subList(start, end).clear();
        String joined = String.join("\n", lines);
        return text.endsWith("\n") && !joined.endsWith("\n") ? joined + "\n" : joined;
    }

    private static String retitle(String text, int index, List<String> keywords, String name) {
        List<String> lines = new ArrayList<>(lines(text));
        String line = lines.get(index);
        String stripped = line.stripLeading();
        String indent = line.substring(0, line.length() - stripped.length());
        for (String keyword : keywords) {
            if (stripped.toLowerCase(Locale.ROOT).startsWith(keyword.toLowerCase(Locale.ROOT))) {
                lines.set(index, indent + stripped.substring(0, keyword.length()) + " "
                        + FeatureTemplate.title(name));
                break;
            }
        }
        String joined = String.join("\n", lines);
        return text.endsWith("\n") && !joined.endsWith("\n") ? joined + "\n" : joined;
    }

    /**
     * Which lines belong to a doc string (its delimiters included): their text is a step's argument, never a keyword,
     * as in {@link StepIndex}.
     */
    private static boolean[] docStrings(List<String> lines) {
        boolean[] inside = new boolean[lines.size()];
        String open = null;
        for (int i = 0; i < lines.size(); i++) {
            String stripped = lines.get(i).strip();
            if (open == null) {
                if (stripped.startsWith("\"\"\"") || stripped.startsWith("```")) {
                    open = stripped.substring(0, 3);
                    inside[i] = true;
                }
            } else {
                inside[i] = true;
                if (stripped.startsWith(open)) {
                    open = null;
                }
            }
        }
        return inside;
    }

    private static boolean tag(String line) {
        return line.strip().startsWith("@");
    }

    /** The title after one of {@code keywords} at the start of {@code line}, or null. */
    private static String after(String line, List<String> keywords) {
        String stripped = line.strip();
        for (String keyword : keywords) {
            if (stripped.toLowerCase(Locale.ROOT).startsWith(keyword.toLowerCase(Locale.ROOT))) {
                return stripped.substring(keyword.length()).strip();
            }
        }
        return null;
    }

    private static List<String> lines(String text) {
        return text == null || text.isEmpty() ? List.of() : List.of(text.split("\n", -1));
    }
}
