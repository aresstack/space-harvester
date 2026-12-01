package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.provingground.gherkin.StepIndex;
import com.aresstack.spaceharvester.provingground.session.DraftProject;
import com.aresstack.spaceharvester.provingground.session.GherkinDraft;
import com.aresstack.spaceharvester.provingground.session.SessionEntry;
import com.aresstack.spaceharvester.provingground.session.SessionLog;
import com.aresstack.spaceharvester.provingground.session.SessionTimeline;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The chat's tools for Gherkin from a test session (ADR 0050, step 8; Angelo 01.12.2026): the tester records a session
 * and tells what he does; the chat reads the recording and the transcript on one time line and understands what was
 * tested (with the user's words, attachments and the knowledge tools of the same question). Stage 1: it cuts the
 * recorded actions into sections by what was said and gives each its business sentence (the annotation of the recorded
 * code; values named in the sentence and used by the code become parameters), until every action has its step. Stage 2:
 * it composes a feature of the known steps (this session's, other sessions', the project's). Both are kept as a
 * proposal next to the session ({@link GherkinDraft}); the tester accepts, has them made anew or changes them. The chat
 * never writes Java: the code of every step is the code Playwright recorded.
 *
 * <p>Bound to the test project open in Proving Ground when the question was sent; without one the tools say so.
 */
public final class ProvingGroundChatTools implements ChatToolset {

    public static final String SESSIONS = "sitzungen_auflisten";
    public static final String READ = "sitzung_lesen";
    public static final String STEPS = "schritte_auflisten";
    public static final String ANNOTATE = "schritte_annotieren";
    public static final String COMPOSE = "feature_zusammensetzen";
    public static final String PROPOSAL = "vorschlag_lesen";

    static final String NO_PROJECT = "In Proving Ground ist kein Testprojekt offen. Der Benutzer soll erst eines öffnen.";
    static final String NO_SESSIONS = "Das Testprojekt hat noch keine Testsitzung. Eine Sitzung nimmt der Benutzer mit "
            + "dem Knopf „Testsitzung“ auf und erzählt dabei, was er tut.";

    /** The rules for the system message, for the questions while Proving Ground is shown. */
    public static final String RULES = """
            Proving Ground: Aus einer Testsitzung (Aufnahme und gesprochenes Transkript auf einer Zeitachse) machst du             Gherkin als Vorschlag, in zwei Stufen.
            - Lies die Sitzung mit %s und %s. Verstehe fachlich, was getestet wurde: aus dem Gesagten, den             Rückmeldungen, den Anhängen des Chats und, wenn nötig, den Wissensquellen (Suche, Seiten, Tickets).
            - Stufe 1 mit %s: Teile die Aktionen (A1, A2, …) anhand des Gesagten in Abschnitte und gib jedem Abschnitt             seinen fachlichen Satz (Angenommen, Wenn, Dann). Jede Aktion gehört zu genau einem Abschnitt. Gesprochene             Schlüsselwörter wie „gegeben sei“, „angenommen“, „wenn“, „und“, „dann“ sind starke Grenzen, und der Satz             danach ist die Vorlage für den Schritt. Ohne solche Wörter (freie Rede) schneidest du nach Sinn, Pausen und             Seitenwechseln. Werte, die der Tester nennt, schreibst du so in den Satz, wie sie in der Aufnahme             vorkommen: Text in Anführungszeichen ("Rückruf am Montag"), Zahlen ohne (Kunde 42). Nutzt der Code den             Wert, wird er zum Parameter des Schritts. Nimm Sätze vorhandener Schritte (%s) wörtlich, wenn sie dasselbe             tun. Bessere nach, bis das Werkzeug „Die Aufnahme passt“ meldet.
            - Stufe 2 mit %s: Setze aus bekannten Schritten (dieser Sitzung, anderer Sitzungen, des Projekts) eine             Funktionalität mit Szenarien zusammen. Ein Szenario ist ein Testfall, beginnt mit einem Schritt, der die             Seite öffnet, und darf Werte ändern. Dann-Zeilen nur für Erwartungen, die der Tester gesagt oder als             Rückmeldung gegeben hat. Zeilen ohne Schritt meldet das Werkzeug; sie laufen als „noch nicht umgesetzt“.
            - Schreib nie Java-Code und nie Zugangsdaten, nur die Rolle. Der Benutzer nimmt jede Stufe in Proving             Ground an, lässt sie neu erzeugen oder ändert sie; %s liest den aktuellen Stand mit seinen             Änderungen.""".formatted(SESSIONS, READ, ANNOTATE, STEPS, COMPOSE, PROPOSAL);

    private static final String SESSION_PROPERTY = "\"sitzung\":{\"type\":\"string\",\"description\":\"Name der "
            + "Sitzung aus " + SESSIONS + ", etwa 20261201-101500\"}";
    private static final String KEYWORD_PROPERTY = "\"schluessel\":{\"type\":\"string\",\"enum\":[\"Angenommen\","
            + "\"Wenn\",\"Dann\",\"Und\",\"Aber\"]},\"text\":{\"type\":\"string\",\"description\":\"der Satz ohne "
            + "Schlüsselwort\"}";

    private final Supplier<Path> project;
    private final LongSupplier clock;
    private final Consumer<Path> proposed;
    private volatile String model = "";

    /**
     * @param project  the folder of the test project open in Proving Ground, or null
     * @param clock    the time of a change
     * @param proposed hears the session log whose proposal the chat changed (to show it)
     */
    public ProvingGroundChatTools(Supplier<Path> project, LongSupplier clock, Consumer<Path> proposed) {
        this.project = project;
        this.clock = clock;
        this.proposed = proposed == null ? log -> { } : proposed;
    }

    @Override
    public void modelSelected(String model) {
        this.model = model == null ? "" : model;
    }

    @Override
    public List<AiChat.Tool> definitions() {
        return List.of(
                new AiChat.Tool(SESSIONS, "Listet die Testsitzungen des offenen Testprojekts, die neueste zuerst: "
                        + "Name, Dauer, Zahl der Aktionen und Bemerkungen, Stand des Gherkin-Vorschlags.",
                        "{\"type\":\"object\",\"properties\":{}}"),
                new AiChat.Tool(READ, "Liest eine Testsitzung als Zeitachse: Aktionen mit Nummer (A1, A2, …) und "
                        + "Seite, Gesagtes mit Anfang und Ende, Rückmeldungen; " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{" + SESSION_PROPERTY + ","
                                + "\"ab\":{\"type\":\"integer\",\"description\":\"ab diesem Zeichen, Vorgabe 0\"}},"
                                + "\"required\":[\"sitzung\"]}"),
                new AiChat.Tool(STEPS, "Listet die bekannten Gherkin-Schritte: die des Testprojekts und die der "
                        + "anderen Sitzungen (Satz als Cucumber Expression, {string} und {int} sind Parameter).",
                        "{\"type\":\"object\",\"properties\":{\"sitzung\":{\"type\":\"string\",\"description\":"
                                + "\"ohne die Schritte dieser Sitzung, optional\"}}}"),
                new AiChat.Tool(ANNOTATE, "Stufe 1: teilt die Aktionen der Sitzung in Abschnitte und gibt jedem "
                        + "seinen fachlichen Satz; ersetzt die Schritte des Vorschlags und meldet, welche Aktionen noch "
                        + "fehlen und welche Schritte daraus werden.",
                        "{\"type\":\"object\",\"properties\":{" + SESSION_PROPERTY + ","
                                + "\"schritte\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{"
                                + KEYWORD_PROPERTY + ","
                                + "\"aktionen\":{\"type\":\"array\",\"items\":{\"type\":\"integer\"},"
                                + "\"description\":\"Nummern der Aktionen, etwa [3,4,5] für A3 bis A5\"}},"
                                + "\"required\":[\"schluessel\",\"text\",\"aktionen\"]}}},"
                                + "\"required\":[\"sitzung\",\"schritte\"]}"),
                new AiChat.Tool(COMPOSE, "Stufe 2: setzt aus bekannten Schritten eine Funktionalität mit Szenarien "
                        + "zusammen; ersetzt das Feature des Vorschlags und meldet Zeilen ohne Schritt.",
                        "{\"type\":\"object\",\"properties\":{" + SESSION_PROPERTY + ","
                                + "\"funktionalitaet\":{\"type\":\"string\",\"description\":\"Name der "
                                + "Funktionalität\"},"
                                + "\"szenarien\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{"
                                + "\"name\":{\"type\":\"string\"},"
                                + "\"zeilen\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{"
                                + KEYWORD_PROPERTY + "},\"required\":[\"schluessel\",\"text\"]}}},"
                                + "\"required\":[\"name\",\"zeilen\"]}}},"
                                + "\"required\":[\"sitzung\",\"funktionalitaet\",\"szenarien\"]}"),
                new AiChat.Tool(PROPOSAL, "Liest den Gherkin-Vorschlag einer Sitzung mit den Änderungen des "
                        + "Benutzers: Schritte mit ihren Aktionen, Feature, Stand jeder Stufe und die Prüfungen.",
                        "{\"type\":\"object\",\"properties\":{" + SESSION_PROPERTY + "},"
                                + "\"required\":[\"sitzung\"]}"));
    }

    @Override
    public String describe(AiChat.ToolCall call) {
        return switch (call.name()) {
            case SESSIONS -> "Listet die Testsitzungen";
            case READ -> "Liest die Testsitzung";
            case STEPS -> "Listet die bekannten Schritte";
            case ANNOTATE -> "Annotiert die Aufnahme mit Schritten";
            case COMPOSE -> "Setzt das Feature zusammen";
            case PROPOSAL -> "Liest den Gherkin-Vorschlag";
            default -> "Werkzeug";
        };
    }

    /** Whether {@code name} is one of these tools. */
    public static boolean owns(String name) {
        return List.of(SESSIONS, READ, STEPS, ANNOTATE, COMPOSE, PROPOSAL).contains(name);
    }

    @Override
    public String run(AiChat.ToolCall call) {
        Path base = project.get();
        if (base == null) {
            return NO_PROJECT;
        }
        JsonNode arguments = DeckChatTools.arguments(call);
        try {
            return switch (call.name()) {
                case SESSIONS -> sessions(base);
                case READ -> read(base, arguments);
                case STEPS -> steps(base, arguments);
                case ANNOTATE -> annotate(base, arguments);
                case COMPOSE -> compose(base, arguments);
                case PROPOSAL -> proposal(base, arguments);
                default -> "Unbekanntes Werkzeug.";
            };
        } catch (IOException | RuntimeException failed) {
            return "Das Werkzeug ist gescheitert: " + (failed.getMessage() == null ? failed.getClass().getSimpleName()
                    : failed.getMessage());
        }
    }

    // ---- Werkzeuge ----

    private String sessions(Path base) throws IOException {
        List<Path> logs = logs(base);
        if (logs.isEmpty()) {
            return NO_SESSIONS;
        }
        StringBuilder text = new StringBuilder();
        for (Path log : logs) {
            List<SessionEntry> entries = SessionLog.read(log);
            SessionTimeline timeline = SessionTimeline.of(entries);
            long remarks = entries.stream().filter(SessionEntry.Remark.class::isInstance).count();
            long seconds = entries.isEmpty() ? 0 : (entries.get(entries.size() - 1).at() - entries.get(0).at()) / 1000;
            text.append(SessionLog.name(log)).append(": ").append(seconds / 60).append(" min ").append(seconds % 60)
                    .append(" s, ").append(timeline.actions().size()).append(" Aktionen, ").append(remarks)
                    .append(" Bemerkungen, ").append(state(GherkinDraft.read(log))).append('\n');
        }
        return text.toString();
    }

    private static String state(Optional<GherkinDraft> draft) {
        if (draft.isEmpty()) {
            return "noch kein Vorschlag";
        }
        GherkinDraft each = draft.get();
        return "Schritte " + (each.steps().isEmpty() ? "fehlen" : label(each.stepsStatus())) + ", Feature "
                + (each.scenarios().isEmpty() ? "fehlt" : label(each.featureStatus()));
    }

    private static String label(GherkinDraft.Status status) {
        return status == GherkinDraft.Status.ACCEPTED ? "angenommen" : "vorgeschlagen";
    }

    private String read(Path base, JsonNode arguments) throws IOException {
        Path log = log(base, arguments);
        if (log == null) {
            return unknown(base, arguments);
        }
        return DeckChatTools.page("Sitzung " + SessionLog.name(log), timeline(log).render(),
                arguments.path("ab").asInt(0));
    }

    private String steps(Path base, JsonNode arguments) throws IOException {
        List<StepIndex.Definition> all = new StepIndex(DraftProject.known(base,
                arguments.path("sitzung").asText(""))).definitions();
        StringBuilder text = new StringBuilder();
        for (StepIndex.Definition each : all) {
            String owner = each.className().substring(each.className().lastIndexOf('.') + 1);
            text.append(each.keyword()).append(' ').append(each.expression()).append("  (")
                    .append(each.builtIn() ? "eingebaut" : owner.startsWith(GherkinDraft.stepsClass(""))
                            ? "Sitzung " + owner.substring(GherkinDraft.stepsClass("").length()) : owner)
                    .append(")\n");
        }
        return text.toString();
    }

    private String annotate(Path base, JsonNode arguments) throws IOException {
        Path log = log(base, arguments);
        if (log == null) {
            return unknown(base, arguments);
        }
        List<GherkinDraft.Step> steps = new ArrayList<>();
        for (JsonNode step : arguments.path("schritte")) {
            String refused = refused(step);
            if (refused != null) {
                return refused;
            }
            List<Integer> numbers = new ArrayList<>();
            step.path("aktionen").forEach(number -> numbers.add(number.asInt()));
            steps.add(new GherkinDraft.Step(step.path("schluessel").asText("").strip(),
                    step.path("text").asText("").strip(), numbers));
        }
        if (steps.isEmpty()) {
            return "Abgelehnt: Kein Schritt.";
        }
        Optional<GherkinDraft> stored = GherkinDraft.read(log);
        GherkinDraft draft = stored.map(each -> each.withSteps(steps, model, clock.getAsLong()))
                .orElseGet(() -> GherkinDraft.ofSteps(steps, model, clock.getAsLong()));
        draft.write(log);
        proposed.accept(log);
        return "Schritte als Vorschlag gemerkt.\n" + stepsReport(base, log, draft);
    }

    private String compose(Path base, JsonNode arguments) throws IOException {
        Path log = log(base, arguments);
        if (log == null) {
            return unknown(base, arguments);
        }
        List<GherkinDraft.Scenario> scenarios = new ArrayList<>();
        for (JsonNode scenario : arguments.path("szenarien")) {
            List<GherkinDraft.Line> lines = new ArrayList<>();
            for (JsonNode line : scenario.path("zeilen")) {
                String refused = refused(line);
                if (refused != null) {
                    return refused;
                }
                lines.add(new GherkinDraft.Line(line.path("schluessel").asText("").strip(),
                        line.path("text").asText("").strip()));
            }
            if (lines.isEmpty()) {
                return "Abgelehnt: Das Szenario „" + scenario.path("name").asText("") + "“ hat keine Zeile.";
            }
            scenarios.add(new GherkinDraft.Scenario(scenario.path("name").asText(""), lines));
        }
        if (scenarios.isEmpty()) {
            return "Abgelehnt: Kein Szenario.";
        }
        String name = arguments.path("funktionalitaet").asText("");
        Optional<GherkinDraft> stored = GherkinDraft.read(log);
        GherkinDraft draft = stored.orElseGet(() -> GherkinDraft.ofSteps(List.of(), model, clock.getAsLong()))
                .withFeature(name, scenarios, model, clock.getAsLong());
        draft.write(log);
        proposed.accept(log);
        return "Feature als Vorschlag gemerkt.\n" + featureReport(base, log, draft);
    }

    private String proposal(Path base, JsonNode arguments) throws IOException {
        Path log = log(base, arguments);
        if (log == null) {
            return unknown(base, arguments);
        }
        Optional<GherkinDraft> stored = GherkinDraft.read(log);
        if (stored.isEmpty()) {
            return "Zu dieser Sitzung gibt es noch keinen Vorschlag.";
        }
        GherkinDraft draft = stored.get();
        StringBuilder text = new StringBuilder("Stand: ").append(state(stored)).append("\n\n");
        if (!draft.steps().isEmpty()) {
            text.append(stepsReport(base, log, draft)).append('\n');
        }
        if (!draft.scenarios().isEmpty()) {
            text.append(featureReport(base, log, draft));
        }
        return text.toString();
    }

    // ---- Hilfen ----

    private static String refused(JsonNode line) {
        String keyword = line.path("schluessel").asText("").strip();
        if (!GherkinDraft.KEYWORDS.contains(keyword)) {
            return "Abgelehnt: schluessel muss eines von " + GherkinDraft.KEYWORDS + " sein, nicht „" + keyword + "“.";
        }
        if (line.path("text").asText("").isBlank()) {
            return "Abgelehnt: Ein Satz ist leer.";
        }
        return null;
    }

    /** Stage 1 as the model reads it: each step with its actions and the step it becomes, then the check. */
    private static String stepsReport(Path base, Path log, GherkinDraft draft) throws IOException {
        SessionTimeline timeline = timeline(log);
        List<String> known = DraftProject.known(base, SessionLog.name(log));
        StepIndex before = new StepIndex(known);
        StepIndex made = new StepIndex(List.of(draft.steps(GherkinDraft.stepsClass(SessionLog.name(log)), timeline,
                known)));
        StringBuilder text = new StringBuilder("Schritte:\n");
        for (int i = 0; i < draft.steps().size(); i++) {
            GherkinDraft.Step step = draft.steps().get(i);
            text.append("  ").append(i + 1).append(". ").append(step.sentence()).append("   [")
                    .append(String.join(", ", step.actions().stream().map(n -> "A" + n).toList())).append("]  ");
            Optional<StepIndex.Definition> existing = before.match(step.text());
            Optional<StepIndex.Definition> own = made.match(step.text());
            if (existing.isPresent()) {
                text.append("nutzt den vorhandenen Schritt „").append(existing.get().expression()).append('“');
            } else if (own.isPresent()) {
                text.append("wird Schritt „").append(own.get().expression()).append('“');
            }
            text.append('\n');
        }
        return text.append(draft.checkSteps(timeline).render()).toString();
    }

    /** Stage 2 as the model reads it: the feature, then the check against the known steps. */
    private static String featureReport(Path base, Path log, GherkinDraft draft) throws IOException {
        return draft.featureText() + "\n" + draft.checkFeature(timeline(log), DraftProject.known(base,
                SessionLog.name(log))).render();
    }

    private static SessionTimeline timeline(Path log) throws IOException {
        return SessionTimeline.of(SessionLog.read(log));
    }

    /** The session logs of the project in {@code base}, the newest first. */
    public static List<Path> logs(Path base) throws IOException {
        return SessionLog.logs(base.resolve(SessionLog.FOLDER));
    }

    private static Path log(Path base, JsonNode arguments) throws IOException {
        String wanted = arguments.path("sitzung").asText("").strip();
        if (wanted.endsWith(SessionLog.EXTENSION)) {
            wanted = wanted.substring(0, wanted.length() - SessionLog.EXTENSION.length());
        }
        for (Path log : logs(base)) {
            if (SessionLog.name(log).equals(wanted)) {
                return log;
            }
        }
        return null;
    }

    private String unknown(Path base, JsonNode arguments) throws IOException {
        return "Keine Sitzung „" + arguments.path("sitzung").asText("") + "“. Vorhanden:\n" + sessions(base);
    }
}
