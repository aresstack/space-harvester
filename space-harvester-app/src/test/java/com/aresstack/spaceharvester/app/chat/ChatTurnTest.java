package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.ai.AiChatException;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import com.aresstack.spaceharvester.application.holdings.PageSelection;
import com.aresstack.spaceharvester.application.holdings.Selection;
import com.aresstack.spaceharvester.application.sync.SyncMode;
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
 * Ein Turn holt das Wissen der Auswahl aus dem Bestand (wenige Seiten: ganz), streamt die Antwort und meldet Deltas,
 * Abschluss und Fehler auf dem UI-Thread; der Verlauf geht ohne abgebrochene Antworten an das Modell.
 */
class ChatTurnTest {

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
    void theSelectedPagesGoIntoTheSystemPromptAndTheAnswerStreams() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("datenhaus.md"), "# Datenhaus\n\nJedes Datenprodukt hat ein "
                + "Berechtigungsmanagement.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();
        assertThat(workspace.aiChat()).as("ohne Chat-Modell kein Port").isNull();
        String space = workspace.spaces("handbuch").get(0).key();
        // Vollständiger Abgleich lädt die Inhalte sofort; SYNC_CACHE katalogisiert nur, der Inhalt käme erst über die
        // Hintergrundfüllung nach ihrer Anlaufzeit (30 s) – ein Wettlauf mit dem Warten unten.
        workspace.startSync("handbuch", space, SyncMode.FULL);
        PageSelection scope = await(() -> {
            PageSelection resolved = workspace.resolveSelection(Selection.of(Selection.Root.space("handbuch", space)));
            return resolved.counts().stored() > 0 ? resolved : null;
        });

        FakeAiChat port = new FakeAiChat(List.of("Ein ", "Berechtigungs", "management."), null);
        Events events = new Events();
        List<ChatRecord.Message> history = List.of(ChatRecord.Message.user("Hallo", 1),
                ChatRecord.Message.assistant("abgebrochen", true, 2), ChatRecord.Message.assistant("Hi", false, 3));
        ChatTurn turn = new ChatTurn(workspace, port, "modell", "low", history, "Was hat jedes Datenprodukt?", scope,
                "Handbuch · alle Spaces · 1 Seite", events, Runnable::run);
        turn.start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();

        assertThat(events.context.accepted()).hasSize(1);
        assertThat(events.context.accepted().get(0).text()).contains("Berechtigungsmanagement");
        assertThat(events.deltas).containsExactly("Ein ", "Berechtigungs", "management.");
        assertThat(events.completed).isEqualTo("Ein Berechtigungsmanagement.");
        AiChat.Request request = port.lastRequest;
        assertThat(request.model()).isEqualTo("modell");
        assertThat(request.reasoningEffort()).isEqualTo("low");
        List<AiChat.Message> messages = request.messages();
        assertThat(messages.get(0).text()).startsWith(ChatKnowledge.SYSTEM_PROMPT)
                .contains("Gewählter Bereich: Handbuch · alle Spaces · 1 Seite")
                .contains("[1] ").contains("Berechtigungsmanagement").doesNotContain(ChatKnowledge.NO_CONTEXT);
        assertThat(messages).extracting(AiChat.Message::text)
                .containsSubsequence("Hallo", "Hi", "Was hat jedes Datenprodukt?").doesNotContain("abgebrochen");
    }

    @Test
    void withoutKnowledgeTheModelStillAnswersAndErrorsAreReadable() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: " + home.resolve("data") + "\n");
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();

        FakeAiChat port = new FakeAiChat(List.of(),
                new AiChatException(AiChatException.Kind.AUTHENTICATION, 401, "HTTP 401", null));
        Events events = new Events();
        new ChatTurn(workspace, port, "modell", null, List.of(), "Frage", null, null, events, Runnable::run).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(events.context.isEmpty()).isTrue();
        // Ohne Bereich antwortet das Modell aus eigenem Wissen (Angelo 24.11.2026).
        assertThat(port.lastRequest.messages().get(0).text()).isEqualTo(ChatKnowledge.OWN_KNOWLEDGE_PROMPT);
        assertThat(port.lastRequest.reasoningEffort()).isNull();
        assertThat(events.failed).startsWith("Anmeldung am KI-Dienst fehlgeschlagen. (Status 401)")
                .contains("Technische Ursache: HTTP 401");
        assertThat(ChatTurn.describe(new AiChatException(AiChatException.Kind.TRANSPORT, 503, "HTTP 503", null)))
                .startsWith("Der KI-Dienst ist nicht erreichbar. (Status 503)").contains("Technische Ursache: HTTP 503");
    }

    @Test
    void theToolsHearTheEndOfTheQuestionExactlyOnce() throws Exception {
        // ADR 0054: Am Ende der Frage räumen die Werkzeuge auf (BetaView schließt den eigenen Reiter), auch nach Fehlern.
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: " + home.resolve("data") + "\n");
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();
        for (boolean fails : new boolean[] {false, true}) {
            java.util.concurrent.atomic.AtomicInteger ended = new java.util.concurrent.atomic.AtomicInteger();
            ChatToolset tools = new ChatToolset() {
                @Override
                public List<AiChat.Tool> definitions() {
                    return List.of();
                }

                @Override
                public String run(AiChat.ToolCall call) {
                    return "";
                }

                @Override
                public String describe(AiChat.ToolCall call) {
                    return "";
                }

                @Override
                public void questionEnded() {
                    ended.incrementAndGet();
                }
            };
            AiChat port = (request, listener) -> {
                if (fails) {
                    listener.failed(new AiChatException(AiChatException.Kind.AUTHENTICATION, 401, "HTTP 401", null));
                } else {
                    listener.delta("Antwort");
                    listener.completed("Antwort");
                }
                return () -> { };
            };
            Events events = new Events();
            new ChatTurn(workspace, port, "modell", null, List.of(), "Frage", null, "Bereich", events, Runnable::run)
                    .withToolset(tools, "System").start();
            assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
            assertThat(ended).as(fails ? "nach Fehler" : "nach Antwort").hasValue(1);
        }
    }

    @Test
    void anUnreachableServiceIsAskedAgainWithAVisibleNoteInsteadOfFailing() throws Exception {
        // Angelo 02.12.2026: „SocketTimeoutException“ beendete die Antwort; KI-Fehler nie abbrechen, sondern mit
        // wachsender Pause neu versuchen (30.11.2026). Kam vor dem Abriss schon Text, beginnt die Antwort von vorn.
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: " + home.resolve("data") + "\n");
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();
        long before = com.aresstack.spaceharvester.ai.ModelRetry.defaultBackoffMillis;
        com.aresstack.spaceharvester.ai.ModelRetry.defaultBackoffMillis = 10;
        try {
            java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
            AiChat port = (request, listener) -> {
                if (calls.incrementAndGet() < 3) {
                    listener.delta("Halb");
                    listener.failed(new AiChatException(AiChatException.Kind.TRANSPORT, 0,
                            "connection to dienst failed: SocketTimeoutException (Read timed out)", null));
                } else {
                    listener.delta("Ganze ");
                    listener.delta("Antwort");
                    listener.completed("Ganze Antwort");
                }
                return () -> { };
            };
            Events events = new Events();
            List<String> notes = new java.util.concurrent.CopyOnWriteArrayList<>();
            List<String> replaced = new java.util.concurrent.CopyOnWriteArrayList<>();
            ChatTurn.Listener listener = new ChatTurn.Listener() {
                @Override
                public void context(ChatKnowledge.Context context) {
                    events.context(context);
                }

                @Override
                public void delta(String text) {
                    events.delta(text);
                }

                @Override
                public void replaced(String text) {
                    replaced.add(text);
                }

                @Override
                public void retrying(String note) {
                    notes.add(String.valueOf(note));
                }

                @Override
                public void completed(String text) {
                    events.completed(text);
                }

                @Override
                public void failed(String message) {
                    events.failed(message);
                }

                @Override
                public void cancelled(String partial) {
                    events.cancelled(partial);
                }
            };
            new ChatTurn(workspace, port, "modell", null, List.of(), "Frage", null, null, listener, Runnable::run)
                    .start();
            assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
            assertThat(events.failed).isNull();
            assertThat(events.completed).isEqualTo("Ganze Antwort");
            assertThat(calls.get()).isEqualTo(3);
            assertThat(notes).hasSize(4);
            assertThat(notes.get(0)).startsWith("KI-Dienst gerade nicht erreichbar (connection to dienst failed: "
                    + "SocketTimeoutException (Read timed out)) – neuer Versuch in ").endsWith(" s.");
            assertThat(notes.get(1)).isEqualTo("null");
            assertThat(replaced).allMatch(String::isEmpty);
        } finally {
            com.aresstack.spaceharvester.ai.ModelRetry.defaultBackoffMillis = before;
        }
    }

    @Test
    void aDeletedMessageNoLongerGoesToTheModel() throws Exception {
        // Angelo 01.12.2026: Jede Frage schickt den gespeicherten Verlauf neu; was gelöscht ist, geht nicht mehr mit.
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: " + home.resolve("data") + "\n");
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();
        ChatRecord chat = ChatRecord.fresh(1)
                .plus(ChatRecord.Message.user("Erste Frage", 1), 1)
                .plus(ChatRecord.Message.assistant("Komische Antwort", false, 2), 2)
                .plus(ChatRecord.Message.user("Zweite Frage", 3), 3)
                .plus(ChatRecord.Message.assistant("Gute Antwort", false, 4), 4);
        chat = chat.without(chat.indexOf(ChatRecord.Message.assistant("Komische Antwort", false, 2)));

        FakeAiChat port = new FakeAiChat(List.of("Ja."), null);
        Events events = new Events();
        new ChatTurn(workspace, port, "modell", null, chat.messages(), "Dritte Frage", null, null, events,
                Runnable::run).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(port.lastRequest.messages()).extracting(AiChat.Message::text)
                .containsSubsequence("Erste Frage", "Zweite Frage", "Gute Antwort", "Dritte Frage")
                .doesNotContain("Komische Antwort");
    }

    @Test
    void aTurnOfTheOpenViewHoldsBackOrdinaryJobsUntilItsAnswerIsThere() throws Exception {
        // Angelo 24.11.2026: Das Fenster, auf das ich warte, hat immer Vorrang.
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: " + home.resolve("data") + "\n");
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();
        java.util.concurrent.atomic.AtomicBoolean workingDuringTheCall = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<String> viewDuringTheCall =
                new java.util.concurrent.atomic.AtomicReference<>();
        AiChat port = (request, listener) -> {
            workingDuringTheCall.set(com.aresstack.spaceharvester.application.jobs.Foreground.working());
            viewDuringTheCall.set(com.aresstack.spaceharvester.application.jobs.Foreground.view());
            listener.completed("Antwort");
            return () -> { };
        };
        com.aresstack.spaceharvester.application.jobs.Foreground.open("ansicht-test");
        try {
            Events events = new Events();
            new ChatTurn(workspace, port, "modell", null, List.of(), "Frage", null, null, events, Runnable::run)
                    .inView("ansicht-test").start();
            assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();

            assertThat(workingDuringTheCall).as("KI-Anfragen gewöhnlicher Aufträge warten").isTrue();
            assertThat(viewDuringTheCall.get()).as("Aufträge des Turns bekommen Vorrang").isEqualTo("ansicht-test");
            assertThat(com.aresstack.spaceharvester.application.jobs.Foreground.working())
                    .as("nach der Antwort nicht mehr").isFalse();
        } finally {
            com.aresstack.spaceharvester.application.jobs.Foreground.close("ansicht-test");
        }
    }

    @Test
    void anOverviewQuestionWithoutHitsGetsTheStartPagesOfTheArea() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        for (int i = 1; i <= 5; i++) {
            Files.writeString(files.resolve("kapitel-" + i + ".md"), "# Kapitel " + i + "\n\nInhalt des Kapitels "
                    + i + " über das Datenhaus.\n");
        }
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();
        String space = workspace.spaces("handbuch").get(0).key();
        workspace.startSync("handbuch", space, SyncMode.FULL);
        PageSelection scope = await(() -> {
            PageSelection resolved = workspace.resolveSelection(Selection.of(Selection.Root.space("handbuch", space)));
            return resolved.counts().stored() >= 5 ? resolved : null;
        });

        FakeAiChat port = new FakeAiChat(List.of("Ein Handbuch."), null);
        Events events = new Events();
        // Mehr als drei Seiten: die Suche läuft, findet zu „xyzzy“ aber nichts; dann kommt der Überblick.
        new ChatTurn(workspace, port, "modell", null, List.of(), "xyzzy?", scope, "Space " + space, events,
                Runnable::run).start();
        assertThat(events.done.await(60, TimeUnit.SECONDS)).isTrue();
        assertThat(events.context.accepted()).isNotEmpty();
        assertThat(events.context.accepted().get(0).title()).startsWith("Überblick: Startseiten");
        assertThat(events.context.accepted().get(0).text()).contains("kapitel-1.md").contains("kapitel-5.md");
        String system = port.lastRequest.messages().get(0).text();
        assertThat(system).contains("Gewählter Bereich: Space " + space).contains("Inhalt des Kapitels")
                .doesNotContain(ChatKnowledge.NO_CONTEXT);
    }

    /**
     * Angelo 22.11.2026: Ohne Werkzeuge trug das Senden die ganze links gewählte Auswahl auf die Liste freigegebener
     * Seiten ein, und die KI-Anreicherung bettete danach alle ihre Seiten ein. Jetzt kommt nur auf die Liste, wessen Text
     * im Kontextblock an das Modell geht (ADR 0033 Punkt 8, wie mit Werkzeugen).
     */
    @Test
    void withoutToolsOnlyThePagesWhoseTextGoesToTheModelAreReleased() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("zollstock.md"), "# Zollstock\n\nDer Zollstock misst zwei Meter.\n");
        for (int i = 1; i <= 5; i++) {
            Files.writeString(files.resolve("kapitel-" + i + ".md"), "# Kapitel " + i + "\n\nInhalt des Kapitels "
                    + i + " über das Datenhaus.\n");
        }
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();
        String space = workspace.spaces("handbuch").get(0).key();
        workspace.startSync("handbuch", space, SyncMode.FULL);
        PageSelection scope = await(() -> {
            PageSelection resolved = workspace.resolveSelection(Selection.of(Selection.Root.space("handbuch", space)));
            return resolved.counts().stored() >= 6 ? resolved : null;
        });
        // Der Volltextindex kommt nach dem Speichern: erst fragen, wenn die Suche den Zollstock findet.
        ChatTools probe = new ChatTools(workspace, scope, java.util.Set.of(), new ChatTools.Sources() {
            @Override
            public int cite(ChatKnowledge.Excerpt excerpt,
                            com.aresstack.spaceharvester.application.snapshot.PageKey key) {
                return 1;
            }

            @Override
            public void delivered(String spaceKey, com.aresstack.spaceharvester.application.snapshot.PageKey key) {
            }
        });
        await(() -> probe.search("Zollstock").contains("zollstock") ? true : null);

        String model = "modell-ohne-werkzeuge-" + System.nanoTime();
        ChatTurn.WITHOUT_TOOLS.add(model);
        try {
            List<com.aresstack.spaceharvester.application.snapshot.PageKey> released =
                    java.util.Collections.synchronizedList(new ArrayList<>());
            FakeAiChat port = new FakeAiChat(List.of("Zwei Meter."), null);
            Events events = new Events();
            new ChatTurn(workspace, port, model, null, List.of(), "Wie lang ist der Zollstock?", scope,
                    "Space " + space, events, Runnable::run).releasing((spaceKey, key) -> {
                        assertThat(spaceKey).isEqualTo(space);
                        released.add(key);
                        return 1;
                    }).start();
            assertThat(events.done.await(60, TimeUnit.SECONDS)).isTrue();

            assertThat(events.context.accepted()).isNotEmpty();
            assertThat(events.context.accepted().get(0).text()).contains("zwei Meter");
            assertThat(released).as("genau die Seiten im Kontextblock, nicht die ganze Auswahl")
                    .containsExactlyInAnyOrderElementsOf(events.context.accepted().stream()
                            .map(excerpt -> new com.aresstack.spaceharvester.application.snapshot.PageKey(
                                    excerpt.sourceId(), excerpt.pageId()))
                            .toList())
                    .hasSizeLessThan((int) scope.counts().stored());
        } finally {
            ChatTurn.WITHOUT_TOOLS.remove(model);
        }
    }

    @Test
    void whatsNewListsOnlyChangedPagesOfTheSelectionSinceEachSourcesOwnMark() throws Exception {
        Path a = Files.createDirectories(home.resolve("a"));
        Path b = Files.createDirectories(home.resolve("b"));
        Files.writeString(a.resolve("alt-a.md"), "# Alt A\n\nSteht schon lange da.\n");
        Files.writeString(b.resolve("alt-b.md"), "# Alt B\n\nSteht schon lange da.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: a
                      type: files
                      title: Quelle A
                      options:
                        directory: %s
                    - id: b
                      type: files
                      title: Quelle B
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), a, b));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        Workspace workspace = context.runtime().workspace();
        String spaceA = workspace.spaces("a").get(0).key();
        String spaceB = workspace.spaces("b").get(0).key();

        // Noch kein Abgleich: keine Marke, mit der sich vergleichen ließe; das Modell bleibt ungerufen.
        PageSelection fresh = workspace.resolveSelection(Selection.of(Selection.Root.source("a")));
        FakeAiChat port = new FakeAiChat(List.of("Antwort"), null);
        Events events = new Events();
        new ChatTurn(workspace, port, "modell", null, List.of(), "Was ist neu?", fresh, "Quelle A",
                ChatTurn.Kind.WHATS_NEW, events, Runnable::run).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(events.completed).isEqualTo(ChatTurn.NO_MARK);
        assertThat(port.lastRequest).isNull();

        // Erster (manueller) Abgleich beider Quellen: Erstladen zählt nicht als Änderung.
        workspace.startSync("a", spaceA, SyncMode.FULL);
        workspace.startSync("b", spaceB, SyncMode.FULL);
        awaitMarks(workspace, "a", 1);
        awaitMarks(workspace, "b", 1);
        PageSelection onlyA = await(() -> {
            PageSelection resolved = workspace.resolveSelection(Selection.of(Selection.Root.source("a")));
            return resolved.counts().stored() > 0 ? resolved : null;
        });
        events = new Events();
        new ChatTurn(workspace, port, "modell", null, List.of(), "Was ist neu?", onlyA, "Quelle A",
                ChatTurn.Kind.WHATS_NEW, events, Runnable::run).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(events.completed).isEqualTo(ChatTurn.NOTHING_NEW);
        assertThat(port.lastRequest).as("ohne Änderung kein Modellaufruf").isNull();

        // Je Quelle eine neue Seite und ein eigener Abgleich: zwei Quellen, zwei verschiedene Marken.
        Files.writeString(a.resolve("neu-a.md"), "# Neu A\n\nDie neue Seite der Quelle A.\n");
        workspace.startSync("a", spaceA, SyncMode.FULL);
        awaitMarks(workspace, "a", 2);
        Files.writeString(b.resolve("neu-b.md"), "# Neu B\n\nDie neue Seite der Quelle B.\n");
        workspace.startSync("b", spaceB, SyncMode.FULL);
        awaitMarks(workspace, "b", 2);

        // Nur Quelle A gewählt: die Änderung in B kommt nicht vor.
        onlyA = await(() -> {
            PageSelection resolved = workspace.resolveSelection(Selection.of(Selection.Root.source("a")));
            return resolved.counts().stored() >= 2 ? resolved : null;
        });
        events = new Events();
        new ChatTurn(workspace, port, "modell", null, List.of(), "Was ist neu?", onlyA, "Quelle A",
                ChatTurn.Kind.WHATS_NEW, events, Runnable::run).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(events.completed).isEqualTo("Antwort");
        assertThat(events.context.accepted()).extracting(ChatKnowledge.Excerpt::title)
                .anySatisfy(title -> assertThat(title).startsWith("neu-a.md (geändert am "))
                .noneSatisfy(title -> assertThat(title).contains("neu-b.md"))
                .noneSatisfy(title -> assertThat(title).contains("alt-a.md"));
        String asked = port.lastRequest.messages().get(port.lastRequest.messages().size() - 1).text();
        assertThat(asked).startsWith("Was ist neu?").contains("Grundlage: 1 geänderte Seite seit dem ")
                .contains("Erfinde keine Unterschiede");

        // Ein Fehler des Änderungsprotokolls behauptet nie „nichts geändert“: der Turn endet lesbar als Fehler.
        events = new Events();
        AiChat.Request before = port.lastRequest;
        new ChatTurn(workspace, port, "modell", null, List.of(), "Was ist neu?", onlyA, "Quelle A",
                ChatTurn.Kind.WHATS_NEW, events, Runnable::run).changeLog(new ChatTurn.ChangeLogReader() {
                    @Override
                    public List<com.aresstack.spaceharvester.application.changelog.ChangeUpdate> updates(
                            String sourceId) {
                        throw new IllegalStateException("Index geschlossen");
                    }

                    @Override
                    public java.util.Map<com.aresstack.spaceharvester.application.snapshot.PageKey, java.time.Instant>
                            latestContentChanges(String sourceId, String spaceKey, java.time.Instant from) {
                        throw new IllegalStateException("Index geschlossen");
                    }
                }).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(events.failed).startsWith(ChatTurn.CHANGE_LOG_UNREADABLE).contains("Index geschlossen");
        assertThat(events.completed).isNull();
        assertThat(port.lastRequest).isSameAs(before);

        // Beide Quellen: jede seit ihrer eigenen Marke, die jüngste Änderung zuerst.
        PageSelection both = workspace.resolveSelection(Selection.of(Selection.Root.source("a"),
                Selection.Root.source("b")));
        events = new Events();
        new ChatTurn(workspace, port, "modell", null, List.of(), "Was ist neu?", both, "alle Wissensquellen",
                ChatTurn.Kind.WHATS_NEW, events, Runnable::run).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(events.context.accepted()).extracting(ChatKnowledge.Excerpt::title).hasSize(2)
                .satisfies(titles -> {
                    assertThat(titles.get(0)).startsWith("neu-b.md (geändert am ");
                    assertThat(titles.get(1)).startsWith("neu-a.md (geändert am ");
                });
        asked = port.lastRequest.messages().get(port.lastRequest.messages().size() - 1).text();
        assertThat(asked).contains("Grundlage: 2 geänderte Seiten seit dem ");

        // Zwei Abgleiche ohne Änderung am selben Tag: Es gibt ein Update je Tag (Angelo, 21.11.2026), beide gehören
        // zum Update von heute; Grundlage bleibt dessen Anfang, die Änderung von heute gilt weiter als neu.
        java.time.Instant day = latestMark(workspace, "a");
        workspace.startSync("a", spaceA, SyncMode.FULL);
        day = awaitLaterMark(workspace, "a", day);
        workspace.startSync("a", spaceA, SyncMode.FULL);
        awaitLaterMark(workspace, "a", day);
        assertThat(workspace.changeUpdates("a").stream().filter(update -> !update.open()).count())
                .as("Erstbefüllung und ein Update für heute").isEqualTo(2);
        events = new Events();
        new ChatTurn(workspace, port, "modell", null, List.of(), "Was ist neu?", onlyA, "Quelle A",
                ChatTurn.Kind.WHATS_NEW, events, Runnable::run).start();
        assertThat(events.done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(events.completed).isEqualTo("Antwort");
        asked = port.lastRequest.messages().get(port.lastRequest.messages().size() - 1).text();
        assertThat(asked).contains("Grundlage: 1 geänderte Seite seit dem ");
    }

    /** Ende des jüngsten abgeschlossenen Updates der Quelle. */
    private static java.time.Instant latestMark(Workspace workspace, String sourceId) {
        return workspace.changeUpdates(sourceId).stream().filter(update -> !update.open()).findFirst()
                .map(com.aresstack.spaceharvester.application.changelog.ChangeUpdate::to).orElseThrow();
    }

    /** Wartet, bis eine neue Runde das jüngste Update der Quelle über {@code after} hinaus verlängert hat. */
    private static java.time.Instant awaitLaterMark(Workspace workspace, String sourceId, java.time.Instant after)
            throws InterruptedException {
        return await(() -> {
            java.time.Instant latest = latestMark(workspace, sourceId);
            return latest.isAfter(after) ? latest : null;
        });
    }

    /** Wartet, bis die Quelle so viele abgeschlossene Updates (Marken) im Änderungsprotokoll hat. */
    private static void awaitMarks(Workspace workspace, String sourceId, int marks) throws InterruptedException {
        await(() -> workspace.changeUpdates(sourceId).stream().filter(update -> !update.open()).count() >= marks
                ? Boolean.TRUE : null);
    }

    /** Chat-Modell für Tests (wie {@code FakeChatCompletionPort} im Client): Deltas oder ein Fehler, Anfrage gemerkt. */
    private static final class FakeAiChat implements AiChat {

        private final List<String> deltas;
        private final AiChatException error;
        volatile Request lastRequest;

        FakeAiChat(List<String> deltas, AiChatException error) {
            this.deltas = deltas;
            this.error = error;
        }

        @Override
        public Task stream(Request request, Listener listener) {
            lastRequest = request;
            if (error != null) {
                listener.failed(error);
            } else {
                deltas.forEach(listener::delta);
                listener.completed(String.join("", deltas));
            }
            return () -> { };
        }
    }

    private static final class Events implements ChatTurn.Listener {

        final List<String> deltas = new ArrayList<>();
        final CountDownLatch done = new CountDownLatch(1);
        ChatKnowledge.Context context;
        String completed;
        String failed;
        String cancelled;

        @Override
        public void context(ChatKnowledge.Context context) {
            this.context = context;
        }

        @Override
        public void delta(String text) {
            deltas.add(text);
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
            cancelled = partial;
            done.countDown();
        }
    }

    private static <T> T await(java.util.function.Supplier<T> probe) throws InterruptedException {
        long end = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < end) {
            T value = probe.get();
            if (value != null) {
                return value;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("nicht eingetreten");
    }
}
