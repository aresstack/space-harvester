package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import com.aresstack.spaceharvester.application.holdings.PageSelection;
import com.aresstack.spaceharvester.application.holdings.Selection;
import com.aresstack.spaceharvester.application.sync.SyncMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Abnahme von ADR 0055, Schritt 2, mit echtem Modell (Ollama, Streaming): Eine erfundene Wissensquelle, deren Antwort
 * Angaben aus drei Seiten braucht. Dieselbe Frage läuft einmal mit „Parallele Agenten (intern)“ 1 und einmal mit 32;
 * gemeldet werden Runden des Chat-Modells, Anfragen der Unteragenten und Dauer. Läuft nur mit
 * {@code -PchatLiveOllama=http://localhost:11434} [{@code -PchatLiveModel=gemma4:12b}]
 * [{@code -PchatLiveContext=32768}]; in der CI übersprungen.
 */
@EnabledIfSystemProperty(named = "chat.live.ollama", matches = "https?://.+")
class ChatSearchParallelLiveTest {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    /** Die Frage des Tests, wörtlich; die drei Angaben stehen auf drei verschiedenen Seiten. */
    static final String QUESTION = "Wann geht das Projekt Kranich in Betrieb, wie hoch ist sein Budget und wer leitet "
            + "es? Nenne die Quellen.";

    @TempDir
    Path home;

    private AppContext context;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    @Test
    void theSameQuestionWithOneAndWithThirtyTwoParallelAgents() throws Exception {
        String model = System.getProperty("chat.live.model", "gemma4:12b");
        Workspace workspace = start(model);
        PageSelection space = space(workspace);
        Run single = run(workspace, space, model, 1);
        Run parallel = run(workspace, space, model, 32);
        for (Run run : List.of(single, parallel)) {
            run.calls.forEach(line -> System.out.println("[live] (" + run.agents + ") " + line));
            System.out.println("[live] Modell " + model + ", Parallele Agenten " + run.agents + ": " + run.rounds
                    + " Runden des Chat-Modells, " + run.subAgents + " Unteragenten, " + run.millis / 1000.0
                    + " s; Werkzeuge " + run.using);
            System.out.println("[live] Quellen (" + run.agents + "): " + run.sources);
            System.out.println("[live] Antwort (" + run.agents + "): " + run.answer);
        }
        // Der Lauf mit 1 ist der Vergleich (bisheriges Verhalten) und wird nur gemeldet; die Abnahme gilt dem Lauf
        // mit Unteragenten: alle drei Angaben mit Quellennummern.
        assertThat(single.failed).isNull();
        assertThat(single.subAgents).isZero();
        assertThat(parallel.failed).isNull();
        assertThat(parallel.answer).as("Inbetriebnahme").contains("17.");
        assertThat(parallel.answer.replace(".", "").replace(" ", "")).as("Budget").contains("480000");
        assertThat(parallel.answer).as("Leitung").contains("Brandauer");
        // Quellennummern vergibt die Freigabe in Abschlussreihenfolge; auch ein ausgewerteter Ablenker bekommt eine
        // Nummer. Geprüft wird daher die Nummer, die jede der drei Fachseiten laut gemeldeten Quellen trägt.
        for (String page : List.of("kranich-zeitplan.md", "kranich-finanzen.md", "kranich-organisation.md")) {
            int number = parallel.sources.indexOf(page) + 1;
            assertThat(number).as("Quellennummer von " + page + " in " + parallel.sources).isPositive();
            assertThat(parallel.answer).as("Zitat von " + page).contains("[" + number + "]");
        }
        assertThat(parallel.subAgents).isPositive();
    }

    /** Ein Durchlauf der Frage mit {@code agents} parallelen Agenten. */
    private Run run(Workspace workspace, PageSelection space, String model, int agents) throws Exception {
        Recording port = new Recording(workspace.aiChat());
        Events events = new Events();
        long started = System.nanoTime();
        new ChatTurn(workspace, port, model, null, List.of(), QUESTION, space, "Projekthandbuch", events,
                Runnable::run).knowledgeByTools(null).searchAgent().parallelAgents(agents)
                .budget(ModelBudget.chat(Integer.valueOf(System.getProperty("chat.live.context", "32768")), null,
                        null))
                .releasing(new ChatTurn.Releases() {
                    @Override
                    public int page(String spaceKey, com.aresstack.spaceharvester.application.snapshot.PageKey key) {
                        return workspace.releasePageForChat(spaceKey, key).size();
                    }
                }).start();
        assertThat(events.done.await(30, TimeUnit.MINUTES)).isTrue();
        long millis = (System.nanoTime() - started) / 1_000_000L;
        long sub = port.requests.stream().filter(r -> ChatKnowledge.SUB_AGENT_PROMPT.equals(
                r.messages().get(0).text())).count();
        return new Run(agents, (int) (port.requests.size() - sub), (int) sub, millis,
                events.completed == null ? "" : events.completed, events.failed, List.copyOf(events.using),
                calls(port), events.sources.accepted().stream().map(ChatKnowledge.Excerpt::title).toList());
    }

    /** Die Werkzeugaufrufe des Chat-Modells samt dem Anfang ihrer Ergebnisse, aus der letzten Anfrage. */
    private static List<String> calls(Recording port) {
        List<AiChat.Request> main = port.requests.stream().filter(r -> !ChatKnowledge.SUB_AGENT_PROMPT.equals(
                r.messages().get(0).text())).toList();
        if (main.isEmpty()) {
            return List.of();
        }
        List<String> lines = new java.util.ArrayList<>();
        for (AiChat.Message message : main.get(main.size() - 1).messages()) {
            if (message.toolCalls() != null) {
                message.toolCalls().forEach(call -> lines.add("Aufruf " + call.name() + " " + call.argumentsJson()));
            }
            if (message.role() == AiChat.Role.TOOL) {
                String text = message.text() == null ? "" : message.text().replaceAll("\\s+", " ");
                lines.add("Ergebnis " + text.substring(0, Math.min(300, text.length())));
            }
        }
        return lines;
    }

    private record Run(int agents, int rounds, int subAgents, long millis, String answer, String failed,
                       List<String> using, List<String> calls, List<String> sources) {
    }

    private Workspace start(String chatModel) throws Exception {
        Path files = Files.createDirectories(home.resolve("projekte"));
        Files.writeString(files.resolve("kranich-zeitplan.md"), "# Projekt Kranich: Zeitplan\n\nDas Projekt Kranich "
                + "ersetzt die Lagerverwaltung des Standorts Nordhafen. Nach dem Probebetrieb im Februar geht Kranich "
                + "am 17. März 2027 in den Betrieb. Die Altanwendung wird drei Monate später abgeschaltet.\n");
        Files.writeString(files.resolve("kranich-finanzen.md"), "# Projekt Kranich: Finanzen\n\nFür das Projekt "
                + "Kranich bewilligte der Lenkungskreis ein Budget von 480.000 Euro. Davon entfallen 300.000 Euro auf "
                + "Lizenzen und 180.000 Euro auf Einführung und Schulung.\n");
        Files.writeString(files.resolve("kranich-organisation.md"), "# Projekt Kranich: Organisation\n\nDie "
                + "Projektleitung von Kranich liegt bei Frau Dr. Ilka Brandauer aus dem Bereich Logistik. Ihr "
                + "Stellvertreter ist Herr Tomasz Wierzba.\n");
        Files.writeString(files.resolve("reiher-zeitplan.md"), "# Projekt Reiher: Zeitplan\n\nDas Projekt Reiher "
                + "geht am 2. Juni 2027 in Betrieb und hat mit Kranich nichts zu tun.\n");
        Files.writeString(files.resolve("kantine.md"), "# Kantine Nordhafen\n\nDie Kantine am Standort Nordhafen "
                + "öffnet werktags von 11 bis 14 Uhr.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  ai:
                    provider: ollama
                    base-url: %s
                    chat-model: %s
                    context-tokens: %s
                  sources:
                    - id: projekte
                      type: files
                      title: Projekthandbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), System.getProperty("chat.live.ollama"), chatModel,
                System.getProperty("chat.live.context", "32768"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(60, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();
        assertThat(workspace.aiChat()).as("Chat-Port").isNotNull();
        return workspace;
    }

    private static PageSelection space(Workspace workspace) throws InterruptedException {
        String key = workspace.spaces("projekte").get(0).key();
        workspace.startSync("projekte", key, SyncMode.FULL);
        long end = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < end) {
            PageSelection resolved = workspace.resolveSelection(Selection.of(Selection.Root.space("projekte", key)));
            if (resolved.counts().stored() >= 5) {
                // Der Suchindex entsteht nach dem Sync im Hintergrund.
                Thread.sleep(5_000);
                return resolved;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Seiten nicht geladen");
    }

    /** Leitet an den echten Port weiter und merkt sich die Anfragen. */
    private static final class Recording implements AiChat {
        private final AiChat delegate;
        final List<Request> requests = new CopyOnWriteArrayList<>();

        Recording(AiChat delegate) {
            this.delegate = delegate;
        }

        @Override
        public Task stream(Request request, Listener listener) {
            requests.add(request);
            return delegate.stream(request, listener);
        }
    }

    private static final class Events implements ChatTurn.Listener {
        final CountDownLatch done = new CountDownLatch(1);
        final List<String> using = new CopyOnWriteArrayList<>();
        volatile String completed;
        volatile String failed;
        volatile ChatKnowledge.Context sources = ChatKnowledge.Context.EMPTY;

        @Override
        public void context(ChatKnowledge.Context context) {
            sources = context;
        }

        @Override
        public void delta(String text) {
        }

        @Override
        public void using(String what) {
            using.add(what);
        }

        @Override
        public void completed(String text) {
            completed = text;
            done.countDown();
        }

        @Override
        public void failed(String message) {
            failed = message;
            done.countDown();
        }

        @Override
        public void cancelled(String partial) {
            done.countDown();
        }
    }
}
