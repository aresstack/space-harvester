package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.session.GherkinDraft;
import com.aresstack.spaceharvester.provingground.session.SessionEntry;
import com.aresstack.spaceharvester.provingground.session.SessionLog;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ADR 0050, step 8 (Angelo 01.12.2026): the chat makes Gherkin from a told test session with its tools, next to its
 * other tools, in two stages: it annotates the recording until it fits, then composes a feature of known steps. Both
 * are kept as a proposal next to the session. Invented session.
 */
class ProvingGroundChatToolsTest {

    @TempDir
    Path home;

    private AppContext context;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    private static TestStep step(String name, String selector, String code) {
        JsonObject action = new JsonObject();
        action.addProperty("name", name);
        action.addProperty("selector", selector);
        return TestStep.action("page@1", action).withCode(code);
    }

    /** A session in which the tester says what he does, with Gherkin words and a named customer number. */
    private Path session(Path project) throws Exception {
        Path log = project.resolve(SessionLog.FOLDER).resolve("20261201-101500" + SessionLog.EXTENSION);
        Files.createDirectories(log.getParent());
        TestStep open = TestStep.navigate("page@1", "http://127.0.0.1/kunden")
                .withCode("page.navigate(\"http://127.0.0.1/kunden\");");
        TestStep number = step("fill", "internal:label=\"Kundennummer\"i",
                "page.getByLabel(\"Kundennummer\").fill(\"42\");");
        TestStep show = step("click", "internal:role=button[name=\"Aufrufen\"i]",
                "page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(\"Aufrufen\")).click();");
        TestStep remove = step("click", "internal:role=button[name=\"Entfernen\"i]",
                "page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(\"Entfernen\")).click();");
        try (SessionLog writer = SessionLog.open(log, 0, null)) {
            for (SessionEntry entry : List.of(new SessionEntry.Started(1_000, "Kundenverwaltung", "sachbearbeitung"),
                    new SessionEntry.Remark(1_200, 2_000, "Gegeben sei ein Kunde 42", true),
                    new SessionEntry.Action(2_000, open, "http://127.0.0.1/kunden"),
                    new SessionEntry.Remark(2_500, 4_000, "und wenn ich den Kunden 42 aufrufe", true),
                    new SessionEntry.Action(3_000, number, "http://127.0.0.1/kunden"),
                    new SessionEntry.Action(3_500, show, "http://127.0.0.1/kunden"),
                    new SessionEntry.Remark(4_500, 6_000, "und den Button Entfernen drücke, dann wird der Kunde "
                            + "gelöscht", true),
                    new SessionEntry.Action(5_000, remove, "http://127.0.0.1/kunden/42"),
                    new SessionEntry.Feedback(6_500, true, null))) {
                writer.append(entry);
            }
        }
        return log;
    }

    @Test
    void theToolsAnnotateTheRecordingUntilItFitsAndComposeAFeatureOfKnownSteps() throws Exception {
        Path project = home.resolve("projekt");
        Path log = session(project);
        List<Path> shown = new ArrayList<>();
        ProvingGroundChatTools tools = new ProvingGroundChatTools(() -> project, () -> 7, shown::add);
        tools.modelSelected("modell");

        assertThat(tools.run(call(ProvingGroundChatTools.SESSIONS, "{}")))
                .startsWith("20261201-101500: 0 min 5 s, 4 Aktionen, 3 Bemerkungen, noch kein Vorschlag");
        String read = tools.run(call(ProvingGroundChatTools.READ, "{\"sitzung\":\"20261201-101500\"}"));
        assertThat(read).contains("gesagt: „Gegeben sei ein Kunde 42“").contains("A2 fill internal:label")
                .doesNotContain("page.getBy");

        // stage 1, first try: the click on „Entfernen“ is left
        String first = tools.run(call(ProvingGroundChatTools.ANNOTATE, """
                {"sitzung":"20261201-101500","schritte":[
                 {"schluessel":"Angenommen","text":"ein Kunde 42","aktionen":[1]},
                 {"schluessel":"Wenn","text":"ich den Kunden 42 aufrufe","aktionen":[2,3]}]}"""));
        assertThat(first).contains("Noch keinem Schritt zugeordnet:\n  A4 click")
                .contains("wird Schritt „ich den Kunden {int} aufrufe“");
        String fitting = tools.run(call(ProvingGroundChatTools.ANNOTATE, """
                {"sitzung":"20261201-101500","schritte":[
                 {"schluessel":"Angenommen","text":"ein Kunde 42","aktionen":[1]},
                 {"schluessel":"Wenn","text":"ich den Kunden 42 aufrufe","aktionen":[2,3]},
                 {"schluessel":"Und","text":"den Button \\"Entfernen\\" drücke","aktionen":[4]}]}"""));
        assertThat(fitting).contains("Die Aufnahme passt").contains("wird Schritt „den Button {string} drücke“");

        // stage 2: a feature of the known steps, another customer, a said expectation without a step yet
        String feature = tools.run(call(ProvingGroundChatTools.COMPOSE, """
                {"sitzung":"20261201-101500","funktionalitaet":"Kunden löschen","szenarien":[
                 {"name":"Kunde löschen","zeilen":[
                  {"schluessel":"Angenommen","text":"ein Kunde 42"},
                  {"schluessel":"Wenn","text":"ich den Kunden 7 aufrufe"},
                  {"schluessel":"Und","text":"den Button \\"Entfernen\\" drücke"},
                  {"schluessel":"Dann","text":"wird der Kunde gelöscht"}]}]}"""));
        assertThat(feature).contains("Funktionalität: Kunden löschen").contains("Wenn ich den Kunden 7 aufrufe")
                .contains("Zeilen ohne Schritt").contains("Kunde löschen: Dann wird der Kunde gelöscht")
                .doesNotContain("Kunde löschen: Wenn");

        GherkinDraft stored = GherkinDraft.read(log).orElseThrow();
        assertThat(stored.steps()).hasSize(3);
        assertThat(stored.scenarios()).hasSize(1);
        assertThat(stored.model()).isEqualTo("modell");
        assertThat(stored.stepsStatus()).isEqualTo(GherkinDraft.Status.PROPOSED);
        assertThat(shown).containsOnly(log).hasSize(3);
        assertThat(tools.run(call(ProvingGroundChatTools.PROPOSAL, "{\"sitzung\":\"20261201-101500\"}")))
                .startsWith("Stand: Schritte vorgeschlagen, Feature vorgeschlagen");
        assertThat(tools.run(call(ProvingGroundChatTools.ANNOTATE, """
                {"sitzung":"20261201-101500","schritte":[{"schluessel":"Gegeben","text":"x","aktionen":[1]}]}""")))
                .startsWith("Abgelehnt: schluessel");
        assertThat(new ProvingGroundChatTools(() -> null, () -> 0, null)
                .run(call(ProvingGroundChatTools.SESSIONS, "{}"))).isEqualTo(ProvingGroundChatTools.NO_PROJECT);
    }

    @Test
    void inAChatTurnTheToolsComeNextToTheOthersWithTheirRules() throws Exception {
        Path project = home.resolve("projekt");
        Path log = session(project);
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: " + home.resolve("data") + "\n");
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();

        ScriptedChat port = new ScriptedChat(List.of(
                (request, listener) -> listener.toolCalls("", List.of(call(ProvingGroundChatTools.READ,
                        "{\"sitzung\":\"20261201-101500\"}"))),
                (request, listener) -> listener.toolCalls("", List.of(call(ProvingGroundChatTools.ANNOTATE, """
                        {"sitzung":"20261201-101500","schritte":[
                         {"schluessel":"Angenommen","text":"ein Kunde 42","aktionen":[1]},
                         {"schluessel":"Wenn","text":"ich den Kunden 42 aufrufe","aktionen":[2,3]},
                         {"schluessel":"Und","text":"den Button \\"Entfernen\\" drücke","aktionen":[4]}]}"""))),
                (request, listener) -> listener.completed("Die Schritte stehen als Vorschlag bereit.")));
        ProvingGroundChatTools tools = new ProvingGroundChatTools(() -> project, () -> 7, null);
        Done done = new Done();
        new ChatTurn(context.runtime().workspace(), port, "modell", null, List.of(),
                "Mach aus der Testsitzung 20261201-101500 die Schritte", null, null, done, Runnable::run)
                .extraTools(tools, ProvingGroundChatTools.RULES).start();
        assertThat(done.latch.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(done.failed).isNull();

        AiChat.Request first = port.requests.get(0);
        assertThat(first.tools()).extracting(AiChat.Tool::name).contains(ProvingGroundChatTools.SESSIONS,
                ProvingGroundChatTools.ANNOTATE, ProvingGroundChatTools.COMPOSE);
        assertThat(first.messages().get(0).text()).contains("Stufe 1 mit " + ProvingGroundChatTools.ANNOTATE)
                .contains("„gegeben sei“");
        List<AiChat.Message> afterAnnotate = port.requests.get(2).messages();
        assertThat(afterAnnotate.get(afterAnnotate.size() - 1).text()).contains("Die Aufnahme passt");
        assertThat(GherkinDraft.read(log).orElseThrow().steps()).hasSize(3);
    }

    private static AiChat.ToolCall call(String name, String arguments) {
        return new AiChat.ToolCall(name, name, arguments);
    }

    private static final class Done implements ChatTurn.Listener {
        final CountDownLatch latch = new CountDownLatch(1);
        String failed;

        @Override
        public void context(ChatKnowledge.Context context) {
        }

        @Override
        public void delta(String text) {
        }

        @Override
        public void completed(String text) {
            latch.countDown();
        }

        @Override
        public void failed(String message) {
            failed = message;
            latch.countDown();
        }

        @Override
        public void cancelled(String partial) {
            latch.countDown();
        }
    }
}
