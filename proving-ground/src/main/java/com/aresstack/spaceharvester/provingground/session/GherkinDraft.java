package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.gherkin.StepIndex;
import com.aresstack.spaceharvester.provingground.gherkin.StepWriter;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.player.JUnitExport;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The chat's proposal for a test session (ADR 0050, step 8; Angelo 01.12.2026), in two stages:
 * <ol>
 *   <li><b>Steps:</b> the recorded actions cut into sections by what the tester said, each section named with its
 *       business sentence ({@link Step}: keyword, text, the numbers of its actions in the {@link SessionTimeline}).
 *       Rendered as Java, each becomes a step definition whose annotation is the sentence and whose body is the code
 *       Playwright recorded ({@link #steps}).</li>
 *   <li><b>Feature:</b> scenarios put together from steps known by their meaning, of this session, of other sessions
 *       and the project's own ({@link #featureText}).</li>
 * </ol>
 * Stored next to the session log as {@code <session>.gherkin.json}; the recording and its transcript stay the source.
 * Each stage is accepted, made anew or changed on its own. The model never writes Java.
 */
public record GherkinDraft(String feature, Status stepsStatus, Status featureStatus, long changed, String model,
                           List<Step> steps, List<Scenario> scenarios) {

    /** Proposed by the chat, or accepted by the tester. */
    public enum Status { PROPOSED, ACCEPTED }

    /** Stage 1: a section of the recording with its business sentence. */
    public record Step(String keyword, String text, List<Integer> actions) {
        public Step {
            keyword = keywordOf(keyword);
            text = text == null ? "" : text.strip();
            actions = actions == null ? List.of() : List.copyOf(actions);
        }

        public String sentence() {
            return keyword + " " + text;
        }
    }

    /** Stage 2: a scenario of the feature. */
    public record Scenario(String name, List<Line> lines) {
        public Scenario {
            name = name == null ? "" : name.strip();
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    /** A line of a scenario. */
    public record Line(String keyword, String text) {
        public Line {
            keyword = keywordOf(keyword);
            text = text == null ? "" : text.strip();
        }

        public String sentence() {
            return keyword + " " + text;
        }
    }

    /** The keywords a step or line may start with (German Gherkin). */
    public static final List<String> KEYWORDS = List.of("Angenommen", "Wenn", "Dann", "Und", "Aber");
    /** File extension of a proposal, next to the session log ({@link SessionLog#EXTENSION}). */
    public static final String EXTENSION = ".gherkin.json";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public GherkinDraft {
        feature = feature == null ? "" : feature.strip();
        stepsStatus = stepsStatus == null ? Status.PROPOSED : stepsStatus;
        featureStatus = featureStatus == null ? Status.PROPOSED : featureStatus;
        model = model == null ? "" : model;
        steps = steps == null ? List.of() : List.copyOf(steps);
        scenarios = scenarios == null ? List.of() : List.copyOf(scenarios);
    }

    /** A draft of stage 1 only. */
    public static GherkinDraft ofSteps(List<Step> steps, String model, long at) {
        return new GherkinDraft("", Status.PROPOSED, Status.PROPOSED, at, model, steps, List.of());
    }

    private static String keywordOf(String keyword) {
        return keyword == null || keyword.isBlank() ? "Wenn" : keyword.strip();
    }

    /** Stage 1 anew (proposed again); the feature stays. */
    public GherkinDraft withSteps(List<Step> now, String by, long at) {
        return new GherkinDraft(feature, Status.PROPOSED, featureStatus, at, by, now, scenarios);
    }

    /** Stage 2 anew (proposed again); the steps stay. */
    public GherkinDraft withFeature(String name, List<Scenario> now, String by, long at) {
        return new GherkinDraft(name, stepsStatus, Status.PROPOSED, at, by, steps, now);
    }

    public GherkinDraft withStepsStatus(Status now, long at) {
        return new GherkinDraft(feature, now, featureStatus, at, model, steps, scenarios);
    }

    public GherkinDraft withFeatureStatus(Status now, long at) {
        return new GherkinDraft(feature, stepsStatus, now, at, model, steps, scenarios);
    }

    // ---- Datei ----

    /** Where the proposal of the session log {@code log} is kept. */
    public static Path fileOf(Path log) {
        String name = log.getFileName().toString();
        String base = name.endsWith(SessionLog.EXTENSION) ? name.substring(0, name.length()
                - SessionLog.EXTENSION.length()) : name;
        return log.resolveSibling(base + EXTENSION);
    }

    /** The proposal of the session log {@code log}, or empty when there is none yet. */
    public static Optional<GherkinDraft> read(Path log) throws IOException {
        Path file = fileOf(log);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(fromJson(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                .getAsJsonObject()));
    }

    /** Keeps the proposal of {@code log} (written whole, then moved in place). */
    public void write(Path log) throws IOException {
        Path file = fileOf(log);
        Path temporary = file.resolveSibling(file.getFileName() + ".neu");
        Files.writeString(temporary, GSON.toJson(toJson()) + "\n", StandardCharsets.UTF_8);
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("feature", feature);
        json.addProperty("stepsStatus", word(stepsStatus));
        json.addProperty("featureStatus", word(featureStatus));
        json.addProperty("changed", changed);
        json.addProperty("model", model);
        JsonArray all = new JsonArray();
        for (Step step : steps) {
            JsonObject s = new JsonObject();
            s.addProperty("keyword", step.keyword());
            s.addProperty("text", step.text());
            JsonArray actions = new JsonArray();
            step.actions().forEach(actions::add);
            s.add("actions", actions);
            all.add(s);
        }
        json.add("steps", all);
        JsonArray scenes = new JsonArray();
        for (Scenario scenario : scenarios) {
            JsonObject s = new JsonObject();
            s.addProperty("name", scenario.name());
            JsonArray lines = new JsonArray();
            for (Line line : scenario.lines()) {
                JsonObject l = new JsonObject();
                l.addProperty("keyword", line.keyword());
                l.addProperty("text", line.text());
                lines.add(l);
            }
            s.add("lines", lines);
            scenes.add(s);
        }
        json.add("scenarios", scenes);
        return json;
    }

    public static GherkinDraft fromJson(JsonObject json) {
        List<Step> steps = new ArrayList<>();
        for (JsonElement each : array(json, "steps")) {
            JsonObject s = each.getAsJsonObject();
            List<Integer> actions = new ArrayList<>();
            array(s, "actions").forEach(number -> actions.add(number.getAsInt()));
            steps.add(new Step(string(s, "keyword"), string(s, "text"), actions));
        }
        List<Scenario> scenarios = new ArrayList<>();
        for (JsonElement each : array(json, "scenarios")) {
            JsonObject s = each.getAsJsonObject();
            List<Line> lines = new ArrayList<>();
            for (JsonElement row : array(s, "lines")) {
                JsonObject l = row.getAsJsonObject();
                lines.add(new Line(string(l, "keyword"), string(l, "text")));
            }
            scenarios.add(new Scenario(string(s, "name"), lines));
        }
        return new GherkinDraft(string(json, "feature"), status(string(json, "stepsStatus")),
                status(string(json, "featureStatus")), json.has("changed") ? json.get("changed").getAsLong() : 0,
                string(json, "model"), steps, scenarios);
    }

    private static String word(Status status) {
        return status == Status.ACCEPTED ? "angenommen" : "vorschlag";
    }

    private static Status status(String word) {
        return "angenommen".equals(word) ? Status.ACCEPTED : Status.PROPOSED;
    }

    private static JsonArray array(JsonObject json, String field) {
        return json.has(field) && json.get(field).isJsonArray() ? json.getAsJsonArray(field) : new JsonArray();
    }

    private static String string(JsonObject json, String field) {
        JsonElement value = json.get(field);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    // ---- Prüfen ----

    /**
     * Stage 1 against the recording: numbers that are no action, actions in two sections, actions in none, sentences
     * twice. {@link StepsCheck#fits()} when every action stands in exactly one section.
     */
    public record StepsCheck(List<Integer> unknown, List<Integer> twice, List<SessionTimeline.Action> left,
                             List<String> repeated) {

        public boolean fits() {
            return unknown.isEmpty() && twice.isEmpty() && left.isEmpty() && repeated.isEmpty();
        }

        public String render() {
            StringBuilder text = new StringBuilder();
            if (fits()) {
                text.append("Die Aufnahme passt: jede Aktion gehört zu genau einem Schritt.\n");
            }
            if (!unknown.isEmpty()) {
                text.append("Keine Aktion dieser Nummer: ").append(numbers(unknown)).append('\n');
            }
            if (!twice.isEmpty()) {
                text.append("In mehr als einem Schritt: ").append(numbers(twice)).append('\n');
            }
            if (!repeated.isEmpty()) {
                text.append("Derselbe Satz für zwei Abschnitte (ein Satz, ein Schritt): ")
                        .append(String.join("; ", repeated)).append('\n');
            }
            if (!left.isEmpty()) {
                text.append("Noch keinem Schritt zugeordnet:\n");
                for (SessionTimeline.Action action : left) {
                    text.append("  A").append(action.number()).append(' ')
                            .append(action.step().describe().replace('\n', ' ')).append('\n');
                }
            }
            return text.toString();
        }

        private static String numbers(List<Integer> list) {
            return String.join(", ", list.stream().map(n -> "A" + n).toList());
        }
    }

    /** Checks stage 1 against {@code timeline}. */
    public StepsCheck checkSteps(SessionTimeline timeline) {
        List<Integer> unknown = new ArrayList<>();
        List<Integer> twice = new ArrayList<>();
        java.util.Set<Integer> used = new java.util.HashSet<>();
        java.util.Set<String> sentences = new java.util.HashSet<>();
        List<String> repeated = new ArrayList<>();
        for (Step step : steps) {
            if (!sentences.add(step.text())) {
                repeated.add(step.text());
            }
            for (int number : step.actions()) {
                if (timeline.action(number) == null) {
                    unknown.add(number);
                } else if (!used.add(number)) {
                    twice.add(number);
                }
            }
        }
        List<SessionTimeline.Action> left = timeline.actions().stream()
                .filter(action -> !used.contains(action.number())).toList();
        return new StepsCheck(unknown, twice, left, repeated);
    }

    /** Stage 2: the lines of the feature no step says (of this draft, of {@code known}). */
    public record FeatureCheck(List<String> missing, List<String> opening) {
        public boolean fits() {
            return missing.isEmpty();
        }

        public String render() {
            StringBuilder text = new StringBuilder();
            if (fits()) {
                text.append("Jede Zeile hat einen Schritt.\n");
            } else {
                text.append("Zeilen ohne Schritt (laufen als „noch nicht umgesetzt“):\n");
                missing.forEach(line -> text.append("  ").append(line).append('\n'));
            }
            if (!opening.isEmpty()) {
                text.append("Szenarien, deren erster Schritt keine Seite öffnet (läuft nur nach einem anderen "
                        + "Szenario): ").append(String.join("; ", opening)).append('\n');
            }
            return text.toString();
        }
    }

    /**
     * Checks stage 2: every line needs a step, of this draft or of {@code known} (step classes of the project and of
     * other sessions, as source).
     */
    public FeatureCheck checkFeature(SessionTimeline timeline, List<String> known) {
        List<String> sources = new ArrayList<>(known);
        sources.add(steps("Pruefung", timeline, List.of()));
        StepIndex index = new StepIndex(sources);
        List<String> missing = new ArrayList<>();
        List<String> opening = new ArrayList<>();
        for (Scenario scenario : scenarios) {
            for (Line line : scenario.lines()) {
                if (index.match(line.text()).isEmpty()) {
                    missing.add(scenario.name() + ": " + line.sentence());
                }
            }
            if (!scenario.lines().isEmpty()) {
                Step first = step(scenario.lines().get(0).text());
                if (first != null && !opensPage(first, timeline)) {
                    opening.add(scenario.name());
                }
            }
        }
        return new FeatureCheck(missing, opening);
    }

    private Step step(String text) {
        return steps.stream().filter(each -> each.text().equals(text)).findFirst().orElse(null);
    }

    private static boolean opensPage(Step step, SessionTimeline timeline) {
        return step.actions().stream().sorted().findFirst().map(timeline::action)
                .map(action -> SessionCut.opens(action.step())).orElse(false);
    }

    // ---- Darstellen ----

    /** The name of the draft's step class, from its session: {@code 20261201-101500} → {@code Sitzung20261201101500}. */
    public static String stepsClass(String session) {
        return "Sitzung" + session.replaceAll("[^A-Za-z0-9]", "");
    }

    /** The feature (stage 2) as German Gherkin. */
    public String featureText() {
        StringBuilder text = new StringBuilder("# language: de\nFunktionalität: ").append(feature).append('\n');
        for (Scenario scenario : scenarios) {
            text.append("\n  Szenario: ").append(scenario.name()).append('\n');
            for (Line line : scenario.lines()) {
                text.append("    ").append(line.sentence()).append('\n');
            }
        }
        return text.toString();
    }

    /** Stage 1 as the tester edits it: one step a line, its sentence and its actions, e.g. {@code Wenn ich suche   [A3, A4]}. */
    public String stepsText() {
        StringBuilder text = new StringBuilder();
        for (Step step : steps) {
            text.append(step.sentence()).append("   [").append(String.join(", ", step.actions().stream()
                    .map(number -> "A" + number).toList())).append("]\n");
        }
        return text.toString();
    }

    private static final java.util.regex.Pattern STEP_LINE = java.util.regex.Pattern.compile(
            "(\\S+)\\s+(.*?)\\s*\\[([^\\]]*)]\\s*");
    private static final java.util.regex.Pattern ACTION = java.util.regex.Pattern.compile("A?\\s*(\\d+)");

    /**
     * Stage 1 from {@link #stepsText()} as the tester changed it (proposed again, by {@code by}).
     *
     * @throws IllegalArgumentException naming the first line that is no step
     */
    public GherkinDraft withStepsText(String text, String by, long at) {
        List<Step> now = new ArrayList<>();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty()) {
                continue;
            }
            java.util.regex.Matcher step = STEP_LINE.matcher(line);
            if (!step.matches() || !KEYWORDS.contains(step.group(1)) || step.group(2).isBlank()) {
                throw new IllegalArgumentException("Zeile " + (i + 1) + " ist kein Schritt. So sieht einer aus: "
                        + "Wenn ich suche   [A3, A4]");
            }
            List<Integer> actions = new ArrayList<>();
            java.util.regex.Matcher action = ACTION.matcher(step.group(3));
            while (action.find()) {
                actions.add(Integer.parseInt(action.group(1)));
            }
            now.add(new Step(step.group(1), step.group(2), actions));
        }
        return withSteps(now, by, at);
    }

    /**
     * Stage 2 from {@link #featureText()} as the tester changed it (proposed again, by {@code by}): the name after
     * „Funktionalität:“, each „Szenario:“ with its step lines.
     *
     * @throws IllegalArgumentException naming the first step line outside a scenario
     */
    public GherkinDraft withFeatureText(String text, String by, long at) {
        String name = feature;
        List<Scenario> now = new ArrayList<>();
        String scenario = null;
        List<Line> lines = new ArrayList<>();
        String[] all = text.split("\n", -1);
        for (int i = 0; i < all.length; i++) {
            String line = all[i].strip();
            if (line.startsWith("Funktionalität:")) {
                name = line.substring("Funktionalität:".length()).strip();
            } else if (line.startsWith("Szenario:") || line.startsWith("Beispiel:")) {
                if (scenario != null) {
                    now.add(new Scenario(scenario, lines));
                }
                scenario = line.substring(line.indexOf(':') + 1).strip();
                lines = new ArrayList<>();
            } else {
                StepIndex.FeatureLine step = StepIndex.lineAt(line, 1);
                if (step != null) {
                    if (scenario == null) {
                        throw new IllegalArgumentException("Zeile " + (i + 1) + " steht vor dem ersten Szenario.");
                    }
                    lines.add(new Line(step.keyword().startsWith("Gegeben") ? "Angenommen" : step.keyword(),
                            step.text()));
                }
            }
        }
        if (scenario != null) {
            now.add(new Scenario(scenario, lines));
        }
        return withFeature(name, now, by, at);
    }

    /**
     * The steps (stage 1) as one Java class {@code simpleName} in the package of the project's steps: for every section
     * whose sentence no step of {@code existing} says yet, a step definition annotated with the sentence, its body the
     * code Playwright recorded for the section's actions (in their order).
     */
    public String steps(String simpleName, SessionTimeline timeline, List<String> existing) {
        String source = StepWriter.emptyClass(simpleName);
        for (Step step : steps) {
            List<String> known = new ArrayList<>(existing);
            known.add(source);
            if (new StepIndex(known).match(step.text()).isEmpty()) {
                source = StepWriter.addWithValues(source, step.keyword(), step.text(), code(step, timeline))
                        .source();
            }
        }
        return source;
    }

    /** The recorded code of {@code step} (as it stands in its step definition), or null without actions. */
    public static String code(Step step, SessionTimeline timeline) {
        List<TestStep> recorded = new ArrayList<>();
        for (int number : step.actions().stream().sorted().toList()) {
            SessionTimeline.Action action = timeline.action(number);
            if (action != null) {
                recorded.add(action.step());
            }
        }
        if (recorded.isEmpty()) {
            return null;
        }
        String code = JUnitExport.snippet(recorded, StepWriter.PREAMBLE);
        // eine Aktion ohne Java-Code (etwa eine Prüfung, die wegen eines Geheimnisses leer blieb) darf nie still als
        // bestanden durchgehen: der Schritt endet „noch nicht umgesetzt“ und nennt sie
        List<String> missing = code.lines().map(String::strip).filter(line -> line.startsWith(JUnitExport.NOT_EXPORTED))
                .map(line -> line.substring(JUnitExport.NOT_EXPORTED.length())).toList();
        if (!missing.isEmpty()) {
            code = code.stripTrailing() + "\nthrow new PendingException("
                    + TestStep.javaString("Ohne Java-Code: " + String.join("; ", missing)) + ");\n";
        }
        return code;
    }
}
