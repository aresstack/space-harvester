package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools;
import com.aresstack.spaceharvester.app.chat.artifact.SectionDocument;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Echttest der Schreibumgebung (ADR 0045) gegen einen Ollama-Server, mit erfundenem Text: Das Modell legt über den
 * echten Chat-Turn ein Dokument an, füllt es Abschnitt für Abschnitt und ändert danach gezielt einen Abschnitt, ohne
 * die anderen anzufassen. Läuft nur mit {@code -PchatLiveOllama=http://localhost:11434}; in der CI übersprungen.
 * Das Protokoll (Aufrufe, Zeiten, Dokument) steht in der Konsole.
 */
@EnabledIfSystemProperty(named = "chat.live.ollama", matches = "https?://.+")
class WritingLiveTest {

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
    void theModelWritesSectionBySectionAndChangesOnlyTheMeantSection() throws Exception {
        Workspace workspace = start();
        ChatStore chats = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        ChatNode node = new ChatNode("handbuch", null, null);
        Path folder = chats.folder(node);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);

        Turn first = turn(workspace, store, folder, chat.id(), List.of(), "Schreib mir ein kurzes Dokument "
                + "„Gartenfibel“ über Bohnen im Kleingarten mit den Abschnitten Boden, Aussaat und Ernte, je zwei bis "
                + "drei Sätze.");
        List<ChatArtifact> artifacts = store.list(folder, chat.id());
        assertThat(artifacts).as("ein Dokument angelegt").isNotEmpty();
        ChatArtifact written = artifacts.get(0);
        System.out.println("[live] Dokument nach Auftrag 1 (Stand " + written.revision() + "):\n" + written.content());
        assertThat(written.document().sections().size()).isGreaterThanOrEqualTo(3);
        assertThat(written.document().words()).isGreaterThan(20);
        assertThat(first.answer).contains("artefakt:" + written.id());

        SectionDocument before = written.document();
        String harvest = sectionWith(before, "ernte");
        assertThat(harvest).as("Abschnitt Ernte").isNotNull();
        List<ChatRecord.Message> history = new ArrayList<>(List.of(ChatRecord.Message.user(first.question, 1),
                ChatRecord.Message.assistant(first.answer, false, 2)));
        Turn second = turn(workspace, store, folder, chat.id(), history, "Ändere im Dokument nur den Abschnitt "
                + "Ernte: Geerntet wird ab Mitte Juli, alle zwei Tage pflücken.");
        ChatArtifact after = store.read(folder, chat.id(), written.id());
        System.out.println("[live] Dokument nach Auftrag 2 (Stand " + after.revision() + "):\n" + after.content());
        assertThat(after.document().section(harvest).text().toLowerCase(Locale.ROOT)).contains("juli");
        for (SectionDocument.Section section : before.sections()) {
            if (!section.id().equals(harvest)) {
                assertThat(after.document().section(section.id())).as("unberührt: " + section.id())
                        .isEqualTo(section);
            }
        }
        System.out.println("[live] Auftrag 1: " + first.calls + " Aufrufe, " + first.seconds + " s; Auftrag 2: "
                + second.calls + " Aufrufe, " + second.seconds + " s");
    }

    @Test
    void followUpsKeepWorkingOnTheOneDocumentInsteadOfCreatingAnother() throws Exception {
        // Angelo 04.12.2026: „Der Normalfall ist, dass er ein Dokument ändert“; der Chat legte bei Änderungswünschen
        // stattdessen neue Dokumente mit demselben Namen an. Jeder Folgeauftrag muss im einen Dokument landen.
        Workspace workspace = start();
        ChatStore chats = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        ChatNode node = new ChatNode("handbuch", null, null);
        Path folder = chats.folder(node);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);

        Turn first = turn(workspace, store, folder, chat.id(), List.of(), "Schreib mir ein kurzes Dokument "
                + "„Gartenfibel“ über Bohnen im Kleingarten mit den Abschnitten Boden, Aussaat und Ernte, je zwei bis "
                + "drei Sätze.");
        assertThat(store.list(folder, chat.id())).as("ein Dokument angelegt").hasSize(1);
        String id = store.list(folder, chat.id()).get(0).id();
        List<ChatRecord.Message> history = new ArrayList<>(List.of(ChatRecord.Message.user(first.question, 1),
                ChatRecord.Message.assistant(first.answer, false, 2)));
        List<String> followUps = List.of(
                "Ergänze noch einen Abschnitt über Schädlinge, zwei bis drei Sätze.",
                "Schreib den Teil zum Boden ausführlicher, etwa doppelt so lang.",
                "Füge noch etwas zum Gießen hinzu.",
                "Mach die Einleitung zur Aussaat lockerer im Ton.",
                "Überarbeite die Gartenfibel: Am Ende soll ein kurzes Fazit stehen.");
        List<String> report = new ArrayList<>();
        int stamp = 3;
        for (String followUp : followUps) {
            long revision = store.read(folder, chat.id(), id).revision();
            // Ein Zug, den das Modell abbricht (etwa finish_reason=LENGTH), zählt hier nicht: Er schreibt nichts und
            // kommt wie in der App nicht in den Verlauf. Geprüft wird, wohin die geschriebenen Änderungen gehen.
            Turn next = turn(workspace, store, folder, chat.id(), history, followUp, true);
            if (next.answer != null) {
                history.add(ChatRecord.Message.user(followUp, stamp++));
                history.add(ChatRecord.Message.assistant(next.answer, false, stamp++));
            }
            List<ChatArtifact> documents = store.list(folder, chat.id()).stream()
                    .filter(artifact -> artifact.kind() == ChatArtifact.Kind.DOCUMENT).toList();
            report.add("[live] Folgeauftrag „" + followUp + "“: Dokumente " + documents.stream()
                    .map(artifact -> artifact.id() + " „" + artifact.title() + "“").toList() + ", " + id + " Stand "
                    + revision + " → " + store.read(folder, chat.id(), id).revision() + ", Aufrufe " + next.calls
                    + (next.answer == null ? ", Zug abgebrochen" : ""));
            System.out.println(report.get(report.size() - 1));
        }
        ChatArtifact after = store.read(folder, chat.id(), id);
        System.out.println("[live] Dokument am Ende (Stand " + after.revision() + "):\n" + after.content());
        assertThat(report).as("kein Folgeauftrag legt ein Dokument an").noneMatch(line -> line.contains(
                DocumentChatTools.CREATE));
        assertThat(store.list(folder, chat.id())).as("es bleibt bei dem einen Dokument").hasSize(1);
        assertThat(after.content().toLowerCase(Locale.ROOT)).as("die Ergänzungen stehen im einen Dokument")
                .contains("schädling", "gieß");
    }

    @Test
    void aFlyerEmbedsTheExistingGraphicAndTheAnswerOnlyLinksIt() throws Exception {
        // Angelo 27.11.2026: Flyer mit vorhandener Grafik; die Antwort verweist nur, sie wiederholt nichts.
        Workspace workspace = start();
        ChatStore chats = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        ChatNode node = new ChatNode("handbuch", null, null);
        Path folder = chats.folder(node);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);
        store.createGraphic(folder, chat.id(), "Beetplan", "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"80\" "
                + "height=\"40\"><rect width=\"80\" height=\"30\" fill=\"#8c8\"/><text x=\"2\" y=\"38\">Legende: grün = Beet"
                + "</text></svg>", ChatArtifact.Origin.AI);

        Turn flyer = turn(workspace, store, folder, chat.id(), List.of(), "Erstelle einen kurzen Flyer „Gartenfest "
                + "im Kleingartenverein“ (Termin Samstag 14 Uhr, Kuchenbuffet, Pflanzentausch) und binde die Grafik G1 "
                + "ein.");
        ChatArtifact document = store.list(folder, chat.id()).stream()
                .filter(artifact -> artifact.kind() == ChatArtifact.Kind.DOCUMENT).findFirst().orElse(null);
        assertThat(document).as("Flyer als Dokument").isNotNull();
        System.out.println("[live] Flyer:\n" + document.content());
        assertThat(document.content()).as("Grafik eingebunden").contains("artefakt:G1");
        assertThat(flyer.answer).contains("artefakt:" + document.id());
        assertThat(flyer.answer.length()).as("Antwort verweist nur").isLessThan(document.content().length());
        assertThat(flyer.calls).as("nicht erst suchen").doesNotContain(ChatTools.SEARCH);

        // Angelo 27.11.2026: Legende entfernen änderte nicht G1, sondern legte eine zweite Grafik an; im Dokument
        // standen dann alte und neue Grafik untereinander.
        List<ChatRecord.Message> history = new ArrayList<>(List.of(ChatRecord.Message.user(flyer.question, 1),
                ChatRecord.Message.assistant(flyer.answer, false, 2)));
        Turn legend = turn(workspace, store, folder, chat.id(), history, "Entferne in der Grafik die Legende.");
        List<ChatArtifact> graphics = store.list(folder, chat.id()).stream()
                .filter(artifact -> artifact.kind() == ChatArtifact.Kind.GRAPHIC).toList();
        System.out.println("[live] Grafik nach Legende: " + store.read(folder, chat.id(), "G1").current().svg());
        assertThat(graphics).as("keine zweite Grafik").hasSize(1);
        assertThat(store.read(folder, chat.id(), "G1").current().svg()).doesNotContain("Legende");
        String after = store.read(folder, chat.id(), document.id()).content();
        assertThat(after.split("artefakt:G", -1)).as("die Grafik genau einmal im Dokument").hasSize(2);
        assertThat(legend.calls).doesNotContain(DocumentChatTools.GRAPHIC_CREATE, DocumentChatTools.GRAPHIC_DRAW);
    }

    @Test
    void withoutWritingTheModelClaimsNoArtifactAndPointsToTheSwitch() throws Exception {
        Workspace workspace = start();
        List<String> calls = new CopyOnWriteArrayList<>();
        Events events = new Events(calls);
        AiChat port = new AiChat() {
            @Override
            public Task stream(Request request, Listener listener) {
                return workspace.aiChat().stream(request, listener);
            }
        };
        new ChatTurn(workspace, port, model(), null, List.of(), "Erstelle mir als Dokument einen kurzen Flyer "
                + "„Gartenfest“ für Samstag 14 Uhr.", null, null, events, Runnable::run)
                .knowledgeByTools(null).searchAgent().start();
        assertThat(events.done.await(15, TimeUnit.MINUTES)).isTrue();
        System.out.println("[live] Ohne Schreiben: " + events.completed);
        assertThat(events.completed).contains("Schreiben").doesNotContain("artefakt:");
    }

    /**
     * Angelo 04.12.2026: Der Chat behauptete, er könne draw.io nicht im Chat erzeugen, und wich auf ein Mermaid-Diagramm
     * aus, das sich nicht zeichnen ließ. Ohne „Schreiben“ steht das Diagramm als zeichenbarer Block in der Antwort.
     */
    @Test
    void aDrawioWishGivesADrawableDrawioBlockAndMermaidIsDrawableToo() throws Exception {
        Workspace workspace = start();
        String drawio = plainAnswer(workspace, "Erstelle mir ein draw.io-Diagramm der Architektur: Browser ruft "
                + "Webserver, Webserver liest Datenbank und schreibt in eine Warteschlange.");
        assertThat(drawio.toLowerCase(Locale.ROOT)).as("draw.io-XML in der Antwort").containsAnyOf("<mxfile",
                "<mxgraphmodel");
        assertThat(com.aresstack.spaceharvester.app.ui.markdown.DiagramSources.problems(drawio)).as("zeichenbar")
                .isEmpty();
        String mermaid = plainAnswer(workspace, "Zeichne denselben Ablauf als Mermaid-Diagramm: Browser ruft "
                + "Webserver (Apache/Tomcat), Webserver liest Datenbank (PostgreSQL) und schreibt in eine "
                + "Warteschlange (RabbitMQ).");
        assertThat(mermaid).contains("```mermaid");
        assertThat(com.aresstack.spaceharvester.app.ui.markdown.DiagramSources.problems(mermaid)).as("zeichenbar")
                .isEmpty();
    }

    /** Mit „Schreiben“ wird ein gewünschtes draw.io-Diagramm eine Grafik des Chats (gespeichert als SVG). */
    @Test
    void withWritingADrawioWishBecomesAGraphic() throws Exception {
        Workspace workspace = start();
        ChatStore chats = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        ChatNode node = new ChatNode("handbuch", null, null);
        Path folder = chats.folder(node);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);

        Turn turn = turn(workspace, store, folder, chat.id(), List.of(), "Lege eine draw.io-Grafik „Architektur“ an: "
                + "Browser ruft Webserver, Webserver liest Datenbank.");
        List<ChatArtifact> graphics = store.list(folder, chat.id()).stream()
                .filter(artifact -> artifact.kind() == ChatArtifact.Kind.GRAPHIC).toList();
        System.out.println("[live] Grafiken: " + graphics.stream().map(ChatArtifact::id).toList());
        assertThat(turn.calls).contains(DocumentChatTools.GRAPHIC_CREATE);
        assertThat(graphics).isNotEmpty();
        assertThat(graphics.get(0).current().svg()).contains("<svg");
    }

    /** Der KI-Dienst, der je Runde zeigt, was das Modell zuletzt schrieb (Text und Werkzeugaufrufe). */
    private static AiChat logging(Workspace workspace) {
        return new AiChat() {
            @Override
            public Task stream(Request request, Listener listener) {
                List<AiChat.Message> messages = request.messages();
                for (int i = Math.max(1, messages.size() - 3); i < messages.size(); i++) {
                    AiChat.Message message = messages.get(i);
                    System.out.println("[live] Verlauf " + message.role() + ": " + message.text()
                            + (message.toolCalls() == null ? "" : " " + message.toolCalls().stream()
                            .map(call -> call.name() + " " + call.argumentsJson()).toList()));
                }
                return workspace.aiChat().stream(request, listener);
            }
        };
    }

    private String plainAnswer(Workspace workspace, String question) throws Exception {
        List<String> calls = new CopyOnWriteArrayList<>();
        Events events = new Events(calls);
        AiChat port = logging(workspace);
        long started = System.nanoTime();
        new ChatTurn(workspace, port, model(), null, List.of(), question, null, null, events, Runnable::run)
                .knowledgeByTools(null).searchAgent().start();
        assertThat(events.done.await(15, TimeUnit.MINUTES)).isTrue();
        System.out.println("[live] Frage: " + question + "\n[live] Antwort (" + (System.nanoTime() - started)
                / 1_000_000_000L + " s): " + events.completed);
        assertThat(events.failed).isNull();
        return events.completed;
    }

    /**
     * Angelo 04.12.2026: Zwei doppelt angelegte Dokumente mit gleichem Titel, aus der Leiste in den Chat gezogen. Das
     * Modell liest beide über ihre Kennung (ohne „Schreiben“, nur Lesewerkzeuge) und nennt richtig, welches was enthält.
     */
    @Test
    void twoDraggedDocumentsWithTheSameTitleAreToldApart() throws Exception {
        Workspace workspace = start();
        ChatStore chats = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        ChatNode node = new ChatNode("handbuch", null, null);
        Path folder = chats.folder(node);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);
        ChatArtifact sowing = store.createDocument(folder, chat.id(), "Gartenfibel", "## Aussaat\n\nBohnen legt man "
                + "Mitte Mai, fünf Zentimeter tief.", ChatArtifact.Origin.AI);
        ChatArtifact harvest = store.createDocument(folder, chat.id(), "Gartenfibel", "## Ernte\n\nBohnen pflückt "
                + "man ab Mitte Juli alle zwei Tage.", ChatArtifact.Origin.AI);
        List<ChatRecord.ArtifactReference> dragged = List.of(
                new ChatRecord.ArtifactReference(sowing.id(), false, sowing.title()),
                new ChatRecord.ArtifactReference(harvest.id(), false, harvest.title()));
        String question = ChatTurn.withArtifactMarks("Die beiden angehängten Dokumente heißen gleich. Welches "
                + "behandelt die Ernte und welches die Aussaat? Antworte in genau zwei Zeilen: „Aussaat: <Kennung>“ und "
                + "„Ernte: <Kennung>“.", dragged);
        List<String> calls = new CopyOnWriteArrayList<>();
        Events events = new Events(calls);
        AiChat port = new AiChat() {
            @Override
            public Task stream(Request request, Listener listener) {
                return workspace.aiChat().stream(request, listener);
            }
        };
        long started = System.nanoTime();
        new ChatTurn(workspace, port, model(), null, List.of(), question, null, null, events, Runnable::run)
                .knowledgeByTools(null).artifactReferences(dragged)
                .artifactReader(new DocumentChatTools(store, folder, chat.id(), null, null)).start();
        assertThat(events.done.await(15, TimeUnit.MINUTES)).isTrue();
        System.out.println("[live] Frage: " + question + "\n[live] Aufrufe: " + calls + "\n[live] Antwort: "
                + events.completed + "\n[live] Dauer: " + (System.nanoTime() - started) / 1_000_000_000L + " s");
        assertThat(events.failed).isNull();
        assertThat(calls).as("liest die Dokumente selbst").isNotEmpty();
        String answer = events.completed;
        assertThat(idOnLineWith(answer, "aussaat")).as("Aussaat gehört zu " + sowing.id()).isEqualTo(sowing.id());
        assertThat(idOnLineWith(answer, "ernte")).as("Ernte gehört zu " + harvest.id()).isEqualTo(harvest.id());
    }

    /** Die Kennung, die in derselben Antwortzeile wie das Thema steht (Format „Thema: Kennung“). */
    private static String idOnLineWith(String answer, String topic) {
        return answer.lines().filter(line -> line.toLowerCase(Locale.ROOT).contains(topic))
                .map(ARTIFACT_ID::matcher).filter(Matcher::find).map(Matcher::group).findFirst().orElse(null);
    }

    private static final Pattern ARTIFACT_ID = Pattern.compile("\\b[DGB]\\d+\\b");

    private static String sectionWith(SectionDocument document, String heading) {
        return document.sections().stream()
                .filter(section -> section.heading().toLowerCase(Locale.ROOT).contains(heading))
                .map(SectionDocument.Section::id).findFirst().orElse(null);
    }

    private record Turn(String question, String answer, List<String> calls, long seconds) {
    }

    private Turn turn(Workspace workspace, ChatArtifactStore store, Path folder, String chatId,
                      List<ChatRecord.Message> history, String question) throws Exception {
        return turn(workspace, store, folder, chatId, history, question, false);
    }

    /** @param lenient ein gescheiterter Zug bricht den Test nicht ab; seine Antwort ist dann {@code null} */
    private Turn turn(Workspace workspace, ChatArtifactStore store, Path folder, String chatId,
                      List<ChatRecord.Message> history, String question, boolean lenient) throws Exception {
        List<String> calls = new CopyOnWriteArrayList<>();
        Events events = new Events(calls);
        AiChat port = new AiChat() {
            @Override
            public Task stream(Request request, Listener listener) {
                return workspace.aiChat().stream(request, listener);
            }
        };
        if (question.contains("draw.io")) {
            port = logging(workspace);
        }
        DocumentChatTools tools = new DocumentChatTools(store, folder, chatId, () -> null, artifact -> { });
        long started = System.nanoTime();
        new ChatTurn(workspace, port, model(), null, history, question, null, null, events, Runnable::run)
                .knowledgeByTools(null).writing(tools).start();
        assertThat(events.done.await(15, TimeUnit.MINUTES)).isTrue();
        long seconds = (System.nanoTime() - started) / 1_000_000_000L;
        System.out.println("[live] Frage: " + question + "\n[live] Aufrufe: " + calls + "\n[live] Antwort: "
                + events.completed);
        if (!lenient) {
            assertThat(events.failed).isNull();
        }
        return new Turn(question, events.completed, calls, seconds);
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

        @Override
        public void cancelled(String partial) {
            failed = "abgebrochen";
            done.countDown();
        }
    }
}
