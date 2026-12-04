package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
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
 * Echttest von ADR 0058 (Schritt 4) gegen einen Ollama-Server über den echten Chat-Turn, mit erfundenen Dokumenten:
 * Chat A hat die „Gartenfibel“ angelegt, Chat B soll sie ändern (einmal erlauben, abbrechen, immer erlauben, danach
 * ohne Frage), zuletzt löscht Chat B zwei doppelte „Einkaufslisten“, jede mit eigener roter Bestätigung. Läuft nur mit
 * {@code -PchatLiveOllama=http://localhost:11434}; in der CI übersprungen. Jeder Schritt steht in der Konsole.
 */
@EnabledIfSystemProperty(named = "chat.live.ollama", matches = "https?://.+")
class WriteGrantsLiveTest {

    static final String FIBEL = """
            # Gartenfibel

            ## Boden

            Der Boden im Beet ist lehmig und wird im Herbst mit Kompost verbessert.

            ## Aussaat

            Bohnen kommen Mitte Mai ins Beet, Radieschen schon ab März.
            """;

    @TempDir
    Path home;

    private AppContext context;
    private Workspace workspace;
    private ChatArtifactStore store;
    private Path folder;
    private String chatB;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    @Test
    void anotherChatAsksOnceAlwaysOrCancelsAndEveryDeletionIsConfirmed() throws Exception {
        workspace = start();
        ChatStore chats = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        ChatNode node = new ChatNode("handbuch", null, null);
        folder = chats.folder(node);
        ChatRecord a = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1).withTitle("Gartenplanung", 1);
        ChatRecord b = ChatRecord.fresh(2).plus(ChatRecord.Message.user("Start", 2), 2).withTitle("Neuer Chat", 2);
        chats.save(folder, a);
        chats.save(folder, b);
        chatB = b.id();
        store = new ChatArtifactStore(chats);
        // Wie in der App: Die Artefakte gehören dem Projekt (ADR 0047), beide Chats sehen dieselbe Ablage.
        store.projects(project -> home.resolve("data").resolve("projekte")
                .resolve(project == null ? "standard" : project));
        store.chatProject(a.id(), null);
        store.chatProject(b.id(), null);
        ChatArtifact fibel = store.createDocument(folder, a.id(), "Gartenfibel", FIBEL, ChatArtifact.Origin.AI);
        String d = fibel.id();

        // 1. Einmal erlauben: geändert, nicht eingetragen.
        Turn once = turn("Ergänze im Dokument " + d + " „Gartenfibel“ einen kurzen Abschnitt über Schnecken als "
                + "Schädlinge.", DocumentChatTools.Permission.ONCE, false);
        report("1 einmal", once);
        assertThat(once.events.permissions).as("eine Frage").hasSize(1);
        assertThat(store.read(folder, chatB, d).revision()).as("geändert").isGreaterThan(1);
        assertThat(store.read(folder, chatB, d).grants()).isEmpty();
        long afterOnce = store.read(folder, chatB, d).revision();

        // 2. Abbrechen: nichts geändert, keine Kopie angelegt.
        int before = store.list(folder, chatB).size();
        Turn cancel = turn("Ergänze im Dokument " + d + " „Gartenfibel“ einen kurzen Abschnitt über das Gießen.",
                DocumentChatTools.Permission.NO, false);
        report("2 abbrechen", cancel);
        assertThat(cancel.events.permissions).as("eine Frage").hasSize(1);
        assertThat(store.read(folder, chatB, d).revision()).as("nichts geändert").isEqualTo(afterOnce);
        assertThat(store.list(folder, chatB)).as("kein Ersatzdokument").hasSize(before);

        // 3. Immer erlauben: geändert und eingetragen.
        Turn always = turn("Ergänze im Dokument " + d + " „Gartenfibel“ einen kurzen Abschnitt über die Ernte der "
                + "Bohnen.", DocumentChatTools.Permission.ALWAYS, false);
        report("3 immer", always);
        assertThat(always.events.permissions).hasSize(1);
        assertThat(store.read(folder, chatB, d).granted(chatB, ChatArtifact.Right.WRITE)).isTrue();
        long afterAlways = store.read(folder, chatB, d).revision();
        assertThat(afterAlways).isGreaterThan(afterOnce);

        // 4. Danach ohne Frage.
        Turn free = turn("Ergänze in der Gartenfibel einen kurzen Abschnitt über Mulch.",
                DocumentChatTools.Permission.NO, false);
        report("4 freigegeben", free);
        assertThat(free.events.permissions).as("keine Frage mehr").isEmpty();
        assertThat(store.read(folder, chatB, d).revision()).isGreaterThan(afterAlways);

        // 5. Zwei Doppelte löschen: je eine rote Bestätigung.
        String first = store.createDocument(folder, a.id(), "Einkaufsliste", "## Markt\n\n- Brot\n- Äpfel",
                ChatArtifact.Origin.AI).id();
        store.createDocument(folder, a.id(), "Einkaufsliste", "## Markt\n\n- Brot\n- Äpfel", ChatArtifact.Origin.AI);
        store.createDocument(folder, a.id(), "Einkaufsliste", "## Markt\n\n- Brot\n- Äpfel", ChatArtifact.Origin.AI);
        Turn remove = turn("Es gibt das Dokument „Einkaufsliste“ dreimal. Lösche die zwei doppelten und behalte nur "
                + first + ".", DocumentChatTools.Permission.NO, true);
        report("5 löschen", remove);
        assertThat(remove.events.deletions).as("je Dokument eine eigene Frage").hasSize(2);
        assertThat(store.list(folder, chatB).stream().filter(each -> each.title().equals("Einkaufsliste"))
                .map(ChatArtifact::id).toList()).containsExactly(first);
        assertThat(store.deleted(folder, chatB)).hasSize(2);
        System.out.println("[live] Gartenfibel am Ende (Stand " + store.read(folder, chatB, d).revision() + "):\n"
                + store.read(folder, chatB, d).content());
    }

    private record Turn(Events events, List<String> calls, long seconds) {
    }

    private Turn turn(String question, DocumentChatTools.Permission answer, boolean confirm) throws Exception {
        List<String> calls = new CopyOnWriteArrayList<>();
        Events events = new Events(calls, answer, confirm);
        DocumentChatTools tools = new DocumentChatTools(store, folder, chatB, () -> null, artifact -> { })
                .chatTitles(id -> chatB.equals(id) ? "Neuer Chat" : "Gartenplanung");
        long started = System.nanoTime();
        ChatTurn turn = new ChatTurn(workspace, workspace.aiChat(), model(), null, List.of(), question, null, null,
                events, Runnable::run).knowledgeByTools(null)
                .budget(ModelBudget.chat(Integer.valueOf(System.getProperty("chat.live.context", "32768")), null,
                        null));
        turn.writing(tools).start();
        assertThat(events.done.await(20, TimeUnit.MINUTES)).isTrue();
        assertThat(events.failed).isNull();
        return new Turn(events, calls, (System.nanoTime() - started) / 1_000_000_000L);
    }

    private void report(String step, Turn turn) {
        System.out.println("[live] Schritt " + step + " (" + turn.seconds() + " s, Modell " + model() + ")");
        System.out.println("[live]   Aufrufe: " + turn.calls());
        System.out.println("[live]   gelbe Fragen: " + turn.events().permissions);
        System.out.println("[live]   rote Fragen: " + turn.events().deletions);
        System.out.println("[live]   Antwort: " + turn.events().completed);
        System.out.println("[live]   Artefakte: " + store.list(folder, chatB).stream()
                .map(each -> each.id() + " " + each.title() + " Stand " + each.revision()).toList());
    }

    private String model() {
        return System.getProperty("chat.live.model", "gemma4:12b");
    }

    private Workspace start() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("leer.md"), "# Leer\n\nNichts.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  ai:
                    provider: ollama
                    base-url: %s
                    chat-model: %s
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), System.getProperty("chat.live.ollama"), model(), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(60, TimeUnit.SECONDS)).isTrue();
        return context.runtime().workspace();
    }

    private static final class Events implements ChatTurn.Listener {
        final CountDownLatch done = new CountDownLatch(1);
        final List<String> calls;
        final DocumentChatTools.Permission answer;
        final boolean confirm;
        final List<String> permissions = new CopyOnWriteArrayList<>();
        final List<String> deletions = new CopyOnWriteArrayList<>();
        volatile String completed;
        volatile String failed;

        Events(List<String> calls, DocumentChatTools.Permission answer, boolean confirm) {
            this.calls = calls;
            this.answer = answer;
            this.confirm = confirm;
        }

        @Override
        public void toolStarted(String key, String name, String what) {
            calls.add(name);
        }

        @Override
        public void context(ChatKnowledge.Context context) {
        }

        @Override
        public void using(String what) {
        }

        @Override
        public void delta(String text) {
        }

        @Override
        public void completed(String text) {
            completed = text;
            done.countDown();
        }

        @Override
        public void failed(String message) {
            failed = message;
            System.out.println("[live] Fehler: " + message);
            done.countDown();
        }

        @Override
        public void askWritePermission(String title, String description,
                                       java.util.function.Consumer<DocumentChatTools.Permission> reply) {
            permissions.add(title + ": " + description);
            reply.accept(answer);
        }

        @Override
        public void confirmDeletion(String title, String description, java.util.function.Consumer<Boolean> reply) {
            deletions.add(title + ": " + description);
            reply.accept(confirm);
        }

        @Override
        public void cancelled(String partial) {
            failed = "abgebrochen";
            done.countDown();
        }
    }
}
