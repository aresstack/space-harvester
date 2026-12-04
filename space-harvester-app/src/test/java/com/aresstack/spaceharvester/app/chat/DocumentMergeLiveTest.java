package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools;
import com.aresstack.spaceharvester.app.chat.artifact.DocumentMerge;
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
 * Echttest von dokumente_zusammenfuehren (ADR 0057, Schritt 4) gegen einen Ollama-Server, mit zwei erfundenen
 * Dokumenten über den echten Chat-Turn: Das Modell ruft das Werkzeug, das Werkzeug ordnet zu, verbindet die Paare und
 * belegt jede Aussage. Läuft nur mit {@code -PchatLiveOllama=http://localhost:11434}; in der CI übersprungen. Der
 * Bericht des Werkzeugs (die Zahlen) steht in der Konsole.
 */
@EnabledIfSystemProperty(named = "chat.live.ollama", matches = "https?://.+")
class DocumentMergeLiveTest {

    static final String TARGET = """
            # Vereinsheim Sonnenhang

            Das Vereinsheim gehört dem Kleingartenverein Sonnenhang und steht allen 48 Parzellen offen.

            ## Öffnungszeiten

            Das Vereinsheim ist von April bis Oktober samstags von 10 bis 16 Uhr geöffnet. Im Winter bleibt es \
            geschlossen.

            ## Getränke

            Wasser und Apfelschorle kosten je 1,50 Euro. Kaffee gibt es nur bei Festen.

            ## Schlüssel

            Den Schlüssel verwahrt der Kassenwart. Wer ihn ausleiht, trägt sich in die Liste am Brett ein.

            ## Reinigung

            Nach jeder Nutzung wird der Boden gefegt. Der Müll kommt in die grüne Tonne hinter dem Haus.
            """;

    static final String SOURCE = """
            # Notizen der Mitgliederversammlung

            ## Öffnungszeiten

            Das Vereinsheim ist von April bis Oktober samstags von 10 bis 16 Uhr geöffnet. Ab Mai kommt der \
            Sonntag von 14 bis 18 Uhr dazu.

            ## Preise für Getränke

            Wasser und Apfelschorle kosten je 1,50 Euro. Der Preis für Bier steigt auf 2,20 Euro.

            | Getränk | Preis |
            |---|---|
            | Bier | 2,20 Euro |

            ## Grillplatz

            Der Grillplatz hinter dem Vereinsheim darf ab 18 Uhr nicht mehr genutzt werden. Holzkohle bringt jeder \
            selbst mit.

            - Feuerlöscher hängt neben der Tür
            - Asche erst am nächsten Tag entsorgen

            ## Reinigung

            Nach jeder Nutzung wird der Boden gefegt. Einmal im Monat putzt eine Parzelle nach Plan die Küche.
            """;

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
    void theModelMergesTwoDocumentsAndNoClaimIsLost() throws Exception {
        Workspace workspace = start();
        ChatStore chats = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        ChatNode node = new ChatNode("handbuch", null, null);
        Path folder = chats.folder(node);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);
        store.createDocument(folder, chat.id(), "Vereinsheim Sonnenhang", TARGET, ChatArtifact.Origin.USER);
        store.createDocument(folder, chat.id(), "Notizen der Mitgliederversammlung", SOURCE, ChatArtifact.Origin.USER);

        List<String> calls = new CopyOnWriteArrayList<>();
        List<String> reports = new CopyOnWriteArrayList<>();
        Events events = new Events(calls);
        List<String> requests = new CopyOnWriteArrayList<>();
        AiChat port = new AiChat() {
            @Override
            public Task stream(Request request, Listener listener) {
                // Der Bericht des Werkzeugs steht in der nächsten Anfrage des Chat-Modells als Werkzeug-Antwort.
                for (AiChat.Message message : request.messages()) {
                    if (message.text() != null && message.text().startsWith("Zusammengeführt:")
                            && !reports.contains(message.text())) {
                        reports.add(message.text());
                    }
                }
                requests.add(request.messages().get(0).text().lines().findFirst().orElse(""));
                return workspace.aiChat().stream(request, listener);
            }
        };
        DocumentChatTools tools = new DocumentChatTools(store, folder, chat.id(), () -> null, artifact -> { });
        int agents = Integer.parseInt(System.getProperty("chat.live.agents", "2"));
        long started = System.nanoTime();
        ChatTurn turn = new ChatTurn(workspace, port, model(), null, List.of(), "Führe das Dokument D2 in D1 "
                + "zusammen.", null, null, events, Runnable::run).knowledgeByTools(null).parallelAgents(agents)
                .budget(ModelBudget.chat(Integer.valueOf(System.getProperty("chat.live.context", "32768")), null,
                        null));
        turn.writing(tools).start();
        assertThat(events.done.await(30, TimeUnit.MINUTES)).isTrue();
        long seconds = (System.nanoTime() - started) / 1_000_000_000L;
        System.out.println("[live] Aufrufe: " + calls + "\n[live] Antwort: " + events.completed);
        System.out.println("[live] Modellanfragen: " + requests.size() + " (Zusammenführen: Zuordnung "
                + requests.stream().filter(first -> first.startsWith("Du ordnest")).count() + ", Paare "
                + requests.stream().filter(first -> first.startsWith("Du verbindest")).count() + ")");
        reports.forEach(report -> System.out.println("[live] Bericht des Werkzeugs:\n" + report));
        System.out.println("[live] Löschen bestätigt: " + events.deletions);
        assertThat(events.failed).isNull();
        assertThat(calls).contains(DocumentChatTools.MERGE);

        ChatArtifact merged = store.read(folder, chat.id(), "D1");
        System.out.println("[live] Ziel nach dem Zusammenführen (Stand " + merged.revision() + "):\n"
                + merged.content());
        System.out.println("[live] Notiz: " + merged.current().note());
        System.out.println("[live] Info-Zeile Zusammengeführt: " + DocumentMerge.mergedNote(merged));
        System.out.println("[live] Dauer: " + seconds + " s, Parallele Agenten " + agents + ", Modell " + model());
        assertThat(merged.revision()).isEqualTo(2);
        assertThat(store.list(folder, chat.id())).extracting(ChatArtifact::id).containsExactly("D1");
        for (String claim : List.of("48 Parzellen", "Sonntag von 14 bis 18 Uhr", "2,20 Euro", "| Bier | 2,20 Euro |",
                "Feuerlöscher hängt neben der Tür", "Asche erst am nächsten Tag entsorgen", "ab 18 Uhr",
                "Kassenwart", "grüne Tonne", "Küche", "Kaffee gibt es nur bei Festen")) {
            assertThat(merged.content()).as("nichts fehlt: " + claim).contains(claim);
        }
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

        Events(List<String> calls) {
            this.calls = calls;
        }

        @Override
        public void toolStarted(String key, String name, String what) {
            calls.add(name);
        }
        volatile String completed;
        volatile String failed;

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

        final List<String> deletions = new CopyOnWriteArrayList<>();

        @Override
        public void confirmDeletion(String title, String description, java.util.function.Consumer<Boolean> answer) {
            deletions.add(description);
            answer.accept(true);
        }

        @Override
        public void cancelled(String partial) {
            failed = "abgebrochen";
            done.countDown();
        }
    }
}
