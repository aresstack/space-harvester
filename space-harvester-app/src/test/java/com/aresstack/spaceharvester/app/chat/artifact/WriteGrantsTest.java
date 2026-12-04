package com.aresstack.spaceharvester.app.chat.artifact;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.ChatNode;
import com.aresstack.spaceharvester.app.chat.ChatRecord;
import com.aresstack.spaceharvester.app.chat.ChatStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Schreibfreigaben und Löschen nur mit Bestätigung (ADR 0058): Der Chat, der ein Artefakt angelegt hat, ändert es ohne
 * Frage; jeder andere fragt einmal je Antwort, „Immer erlauben“ trägt ihn am Artefakt ein; jedes Löschen fragt
 * einzeln. Erfundene Texte, die Rückfragen als Attrappe.
 */
class WriteGrantsTest {

    private static final String OTHER = "anderer-chat";

    @TempDir
    Path home;

    private ChatArtifactStore store;
    private Path folder;
    private String chatId;
    /** Die Fragen der gelben Blase, in Reihenfolge. */
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    /** Die Fragen der roten Blase, in Reihenfolge. */
    private final List<String> deletions = Collections.synchronizedList(new ArrayList<>());
    private volatile DocumentChatTools.Permission answer = DocumentChatTools.Permission.ONCE;
    private volatile boolean confirm;

    @BeforeEach
    void setUp() {
        ChatStore chats = new ChatStore(() -> home.resolve("chats"));
        ChatNode node = new ChatNode("wiki", null, null);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Schreib", 1), 1);
        chats.save(node, chat);
        store = new ChatArtifactStore(chats);
        store.projects(project -> home.resolve("projekt"));
        folder = chats.folder(node);
        chatId = chat.id();
        store.chatProject(chatId, null);
        store.chatProject(OTHER, null);
    }

    /** Die Werkzeuge einer neuen Antwort dieses Chats. */
    private DocumentChatTools answerTools() {
        return new DocumentChatTools(store, folder, chatId, () -> null, artifact -> { })
                .chatTitles(id -> OTHER.equals(id) ? "Gartenplanung" : null)
                .writeConsent((artifact, question) -> {
                    asked.add(question);
                    return answer;
                })
                .deleteConsent((artifact, question) -> {
                    deletions.add(question);
                    return confirm;
                });
    }

    private static String call(DocumentChatTools tools, String name, String json) {
        return tools.run(new AiChat.ToolCall("c" + name, name, json));
    }

    private ChatArtifact foreignDocument() {
        return store.createDocument(folder, OTHER, "Gartenfibel", "## Boden\n\nLocker.\n\n## Ernte\n\nIm Juli.",
                ChatArtifact.Origin.AI);
    }

    @Test
    void anOldFileWithoutGrantsIsReadAndTheGrantSurvivesEditRenameUndoAndMove() throws Exception {
        // #1737: neue Felder dürfen ältere Dateien nicht unlesbar machen. Die Liste ist ein Verweisfeld.
        Path owner = store.owner(folder, chatId);
        Files.createDirectories(owner);
        Files.writeString(owner.resolve("D7" + ChatArtifactStore.SUFFIX), "{\"id\":\"D7\",\"kind\":\"DOCUMENT\","
                + "\"title\":\"Flyer\",\"createdAt\":1000,\"chatId\":\"" + OTHER + "\",\"revisions\":[{\"number\":1,"
                + "\"parent\":0,\"at\":1000,\"origin\":\"AI\",\"note\":\"angelegt\",\"changed\":[\"a1\"],\"document\":"
                + "{\"sections\":[{\"id\":\"a1\",\"level\":1,\"heading\":\"Flyer\",\"text\":\"Text\"}],\"nextId\":2},"
                + "\"svg\":\"\"}]}");
        ChatArtifact old = store.read(folder, chatId, "D7");
        assertThat(old).isNotNull();
        assertThat(old.grants()).isEmpty();
        assertThat(old.chatId()).isEqualTo(OTHER);

        assertThat(store.grant(folder, chatId, "D7", chatId, ChatArtifact.Right.WRITE).success()).isTrue();
        assertThat(Files.readString(owner.resolve("D7" + ChatArtifactStore.SUFFIX))).contains("\"grants\"")
                .contains(chatId);
        store.edit(folder, chatId, "D7", ChatArtifactStore.ANY, ChatArtifact.Origin.USER, "geändert", List::of,
                doc -> doc.replaceText("a1", "Neuer Text"));
        store.rename(folder, chatId, "D7", "Flyer neu");
        store.undo(folder, chatId, "D7", ChatArtifactStore.ANY, ChatArtifact.Origin.USER);
        ChatArtifact after = store.read(folder, chatId, "D7");
        assertThat(after.title()).isEqualTo("Flyer neu");
        assertThat(after.revision()).isEqualTo(3);
        assertThat(after.granted(chatId, ChatArtifact.Right.WRITE)).isTrue();

        Path p1 = home.resolve("p1");
        store.projects(project -> "p1".equals(project) ? p1 : home.resolve("projekt"));
        store.chatProject(OTHER, null);
        store.moveToProject(folder, OTHER, "p1");
        assertThat(ChatArtifactStore.listIn(p1)).singleElement()
                .satisfies(moved -> assertThat(moved.granted(chatId, ChatArtifact.Right.WRITE)).isTrue());

        ChatArtifact revoked = store.revoke(null, store.projectChat("p1"), ChatArtifactStore.listIn(p1).get(0).id(),
                chatId, ChatArtifact.Right.WRITE).artifact();
        assertThat(revoked.grants()).isEmpty();
    }

    @Test
    void theOwnDocumentChangesWithoutAQuestionReadingAndCreatingNeverAsk() {
        DocumentChatTools tools = answerTools();
        foreignDocument();
        assertThat(call(tools, "dokument_anlegen", "{\"titel\":\"Brief\",\"text\":\"## Anrede\\n\\nHallo.\"}"))
                .contains("D2");
        assertThat(call(tools, "abschnitt_ersetzen", "{\"dokument\":\"D2\",\"abschnitt\":\"a1\",\"text\":\"Moin.\"}"))
                .startsWith("Erledigt");
        assertThat(call(tools, "dokument_gliederung", "{\"dokument\":\"D1\"}")).contains("Boden");
        assertThat(call(tools, "abschnitt_lesen", "{\"dokument\":\"D1\",\"abschnitt\":\"a1\"}")).contains("Locker.");
        assertThat(asked).isEmpty();
    }

    @Test
    void manyCallsOfOneAnswerAskOnceAndTheNextAnswerAsksAgain() throws Exception {
        foreignDocument();
        DocumentChatTools tools = answerTools();
        CountDownLatch waiting = new CountDownLatch(1);
        AtomicInteger questions = new AtomicInteger();
        tools.writeConsent((artifact, question) -> {
            questions.incrementAndGet();
            asked.add(question);
            try {
                // Die Antwort lässt auf sich warten: Die gleichzeitigen Aufrufe dürfen nicht selbst fragen.
                waiting.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return DocumentChatTools.Permission.ONCE;
        });
        List<CompletableFuture<String>> parallel = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            String text = "Satz " + i + ".";
            parallel.add(CompletableFuture.supplyAsync(() -> call(tools, "abschnitt_einfuegen",
                    "{\"dokument\":\"D1\",\"nach\":\"a2\",\"ueberschrift\":\"Teil\",\"text\":\"" + text + "\"}")));
        }
        Thread.sleep(200);
        waiting.countDown();
        for (CompletableFuture<String> each : parallel) {
            assertThat(each.get(5, TimeUnit.SECONDS)).startsWith("Erledigt");
        }
        assertThat(call(tools, "text_ersetzen", "{\"dokument\":\"D1\",\"abschnitt\":\"a1\",\"suchen\":\"Locker\","
                + "\"ersetzen\":\"Fest\"}")).startsWith("Erledigt");
        assertThat(questions).as("eine Frage je Artefakt und Antwort").hasValue(1);
        assertThat(asked.get(0)).contains("D1 „Gartenfibel“").contains("aus dem Chat „Gartenplanung“");

        assertThat(call(answerTools(), "abschnitt_ersetzen", "{\"dokument\":\"D1\",\"abschnitt\":\"a1\","
                + "\"text\":\"Lehmig.\"}")).as("„Einmal“ gilt nur für die eine Antwort").startsWith("Erledigt");
        assertThat(asked).hasSize(2);
        assertThat(store.read(folder, chatId, "D1").grants()).isEmpty();
    }

    @Test
    void alwaysEntersTheChatAndNeverAsksAgain() {
        foreignDocument();
        answer = DocumentChatTools.Permission.ALWAYS;
        assertThat(call(answerTools(), "abschnitt_ersetzen", "{\"dokument\":\"D1\",\"abschnitt\":\"a1\","
                + "\"text\":\"Lehmig.\"}")).startsWith("Erledigt");
        ChatArtifact granted = store.read(folder, chatId, "D1");
        assertThat(granted.grants()).containsExactly(new ChatArtifact.Grant(chatId, ChatArtifact.Right.WRITE));

        answer = DocumentChatTools.Permission.NO;
        DocumentChatTools next = answerTools();
        assertThat(call(next, "abschnitt_ersetzen", "{\"dokument\":\"D1\",\"abschnitt\":\"a2\",\"text\":\"Im Mai.\"}"))
                .startsWith("Erledigt");
        assertThat(asked).hasSize(1);
        assertThat(call(next, "dokumente_auflisten", "{}")).as("jetzt bei den eigenen")
                .startsWith(DocumentChatTools.OWN + "\nD1 Dokument");
    }

    @Test
    void cancelChangesNothingAndSaysSoOncePerAnswer() {
        foreignDocument();
        answer = DocumentChatTools.Permission.NO;
        DocumentChatTools tools = answerTools();
        String refused = call(tools, "abschnitt_ersetzen", "{\"dokument\":\"D1\",\"abschnitt\":\"a1\","
                + "\"text\":\"Lehmig.\"}");
        assertThat(refused).startsWith("Nicht geändert").contains("D1 „Gartenfibel“")
                .contains("kein Ersatzdokument").contains("in einem Satz");
        assertThat(call(tools, "abschnitt_loeschen", "{\"dokument\":\"D1\",\"abschnitt\":\"a2\"}"))
                .startsWith("Nicht geändert");
        assertThat(asked).as("Abbrechen gilt für die laufende Antwort").hasSize(1);
        assertThat(store.read(folder, chatId, "D1").revision()).isEqualTo(1);
    }

    @Test
    void aDocumentWithoutCreatorAsksAndWithoutASurfaceNothingForeignChanges() throws Exception {
        // Angelo 04.12.2026: Dokumente ohne Ersteller „haben einfach gar keine Freigabe“; jeder Chat fragt.
        Path owner = store.owner(folder, chatId);
        Files.createDirectories(owner);
        Files.writeString(owner.resolve("D1" + ChatArtifactStore.SUFFIX), "{\"id\":\"D1\",\"kind\":\"DOCUMENT\","
                + "\"title\":\"Altbestand\",\"createdAt\":1000,\"revisions\":[{\"number\":1,\"parent\":0,\"at\":1000,"
                + "\"origin\":\"USER\",\"note\":\"\",\"changed\":[],\"document\":{\"sections\":[{\"id\":\"a1\","
                + "\"level\":2,\"heading\":\"Teil\",\"text\":\"Alt.\"}],\"nextId\":2},\"svg\":\"\"}]}");
        assertThat(call(answerTools(), "abschnitt_ersetzen", "{\"dokument\":\"D1\",\"abschnitt\":\"a1\","
                + "\"text\":\"Neu.\"}")).startsWith("Erledigt");
        assertThat(asked).hasSize(1);
        assertThat(asked.get(0)).contains("ohne Ersteller");

        DocumentChatTools bare = new DocumentChatTools(store, folder, chatId, () -> null, artifact -> { });
        assertThat(call(bare, "abschnitt_ersetzen", "{\"dokument\":\"D1\",\"abschnitt\":\"a1\",\"text\":\"Ganz neu.\"}"))
                .startsWith("Nicht geändert");
        assertThat(store.read(folder, chatId, "D1").document().markdown()).contains("Neu.").doesNotContain("Ganz");
    }

    @Test
    void graphicToolsAndEmbeddingAskTheSameWay() {
        String g = store.createGraphic(folder, OTHER, "Beet", "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect "
                + "width=\"4\" height=\"4\"/></svg>", ChatArtifact.Origin.AI).id();
        String d = foreignDocument().id();
        answer = DocumentChatTools.Permission.NO;
        DocumentChatTools tools = answerTools();
        assertThat(call(tools, "grafik_ersetzen", "{\"grafik\":\"" + g + "\",\"svg\":\"<svg></svg>\"}"))
                .startsWith("Nicht geändert").contains(g + " „Beet“");
        assertThat(call(tools, "grafik_elemente", "{\"grafik\":\"" + g + "\"}")).as("lesen fragt nie").contains(g);
        assertThat(call(tools, "grafik_einbinden", "{\"dokument\":\"" + d + "\",\"grafik\":\"" + g + "\"}"))
                .as("Einbinden ändert das Dokument").startsWith("Nicht geändert").contains(d);
        assertThat(asked).hasSize(2);
        assertThat(asked.get(0)).contains("die Grafik " + g);
    }

    @Test
    void everyDeletionAsksOnItsOwnEvenForTheOwnDocument() {
        DocumentChatTools tools = answerTools();
        call(tools, "dokument_anlegen", "{\"titel\":\"Brief\",\"text\":\"## Anrede\\n\\nHallo.\"}");
        call(tools, "dokument_anlegen", "{\"titel\":\"Brief\",\"neu\":true}");
        confirm = false;
        assertThat(call(tools, "artefakt_loeschen", "{\"kennung\":\"D2\"}")).startsWith("Nicht gelöscht");
        assertThat(store.list(folder, chatId)).hasSize(2);

        confirm = true;
        assertThat(call(tools, "artefakt_loeschen", "{\"kennung\":\"D2\"}")).startsWith("Gelöscht")
                .contains("Papierkorb");
        assertThat(store.list(folder, chatId)).extracting(ChatArtifact::id).containsExactly("D1");
        assertThat(store.deleted(folder, chatId)).extracting(ChatArtifact::id).containsExactly("D2");
        assertThat(deletions).as("jede Löschung eine eigene Frage, auch beim eigenen Dokument").hasSize(2);
        assertThat(deletions.get(0)).contains("D2 „Brief“").contains("Abschnitte").contains("zuletzt geändert");
        assertThat(asked).as("Löschen fragt rot, nicht gelb").isEmpty();
    }

    @Test
    void aGrantedDocumentStillAsksBeforeDeletionAndABookIsRefused() {
        String d = foreignDocument().id();
        store.grant(folder, chatId, d, chatId, ChatArtifact.Right.WRITE);
        ChatArtifact graphic = store.createGraphic(folder, chatId, "Beet",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"/>", ChatArtifact.Origin.AI);
        store.edit(folder, chatId, d, ChatArtifactStore.ANY, ChatArtifact.Origin.USER, "eingebunden", List::of,
                doc -> doc.replaceText("a2", "Im Juli.\n\n" + GraphicReferences.reference(graphic)));
        String book = store.createBook(null, "Garten", "# Boden\n\nLocker.").id();
        confirm = true;
        DocumentChatTools tools = answerTools();

        assertThat(call(tools, "artefakt_loeschen", "{\"kennung\":\"" + graphic.id() + "\"}")).startsWith("Gelöscht");
        assertThat(deletions.get(0)).contains("die Grafik " + graphic.id())
                .contains("Eingebunden in " + d + " „Gartenfibel“");
        assertThat(call(tools, "artefakt_loeschen", "{\"kennung\":\"" + d + "\"}")).startsWith("Gelöscht");
        assertThat(deletions.get(1)).contains("aus dem Chat „Gartenplanung“");
        assertThat(call(tools, "artefakt_loeschen", "{\"kennung\":\"" + book + "\"}")).startsWith("Nicht gelöscht")
                .contains("Buch");
        assertThat(deletions).hasSize(2);
        assertThat(store.read(folder, chatId, book)).isNotNull();
    }

    /**
     * ADR 0058 §5: Zusammenführen in ein fremdes Ziel fragt vor jeder Arbeit; „Abbrechen“ lässt Ziel und Quelle
     * unverändert, kein Unterauftrag läuft und keine rote Frage kommt.
     */
    @Test
    void mergingIntoAForeignTargetAsksFirstAndCancelChangesNothing() {
        ChatArtifact target = store.createDocument(folder, OTHER, "Gartenplan", DocumentMergeTest.TARGET,
                ChatArtifact.Origin.AI);
        ChatArtifact source = store.createDocument(folder, chatId, "Gartennotizen", DocumentMergeTest.SOURCE,
                ChatArtifact.Origin.AI);
        DocumentMergeTest.Fake tasks = new DocumentMergeTest.Fake(2);
        try {
            tasks.assignments.add("q1 zu a2\nq2 nach a3\nq3 zu a4");
            answer = DocumentChatTools.Permission.NO;
            confirm = true;
            DocumentChatTools tools = answerTools().subTasks(tasks);

            String reply = call(tools, DocumentChatTools.MERGE,
                    "{\"ziel\":\"" + target.id() + "\",\"quelle\":\"" + source.id() + "\"}");

            assertThat(reply).startsWith("Nicht geändert").contains("Gartenplan");
            assertThat(asked).as("die gelbe Frage nennt das Ziel").singleElement().asString()
                    .contains(target.id(), "Gartenplan", "aus dem Chat „Gartenplanung“");
            assertThat(tasks.assignCalls).as("vor der Frage keine Arbeit, nach Abbrechen auch nicht").isEmpty();
            assertThat(deletions).as("keine rote Frage").isEmpty();
            ChatArtifact targetAfter = store.read(folder, chatId, target.id());
            ChatArtifact sourceAfter = store.read(folder, chatId, source.id());
            assertThat(targetAfter.revision()).isEqualTo(target.revision());
            assertThat(targetAfter.content()).isEqualTo(target.content());
            assertThat(targetAfter.grants()).isEmpty();
            assertThat(sourceAfter.revision()).isEqualTo(source.revision());
            assertThat(sourceAfter.content()).isEqualTo(source.content());
            assertThat(store.deleted(folder, chatId)).isEmpty();
        } finally {
            tasks.pool.shutdownNow();
        }
    }

    /** Die rote Blase spricht bei einer Anzahl von 1 in der Einzahl: „1 Abschnitt“, „1 Wort“, „1 Element“. */
    @Test
    void theDeletionQuestionUsesTheSingularForOne() {
        assertThat(DocumentChatTools.count(1, "Abschnitt", "Abschnitte")).isEqualTo("1 Abschnitt");
        assertThat(DocumentChatTools.count(1, "Wort", "Wörter")).isEqualTo("1 Wort");
        assertThat(DocumentChatTools.count(0, "Element", "Elemente")).isEqualTo("0 Elemente");
        assertThat(DocumentChatTools.count(2, "Wort", "Wörter")).isEqualTo("2 Wörter");
        String note = store.createDocument(folder, chatId, "Notiz", "## Notiz\n\nKurz.", ChatArtifact.Origin.AI).id();
        String dot = store.createGraphic(folder, chatId, "Punkt",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><circle id=\"p\" r=\"2\"/></svg>",
                ChatArtifact.Origin.AI).id();
        DocumentChatTools tools = answerTools();

        call(tools, DocumentChatTools.REMOVE, "{\"kennung\":\"" + note + "\"}");
        call(tools, DocumentChatTools.REMOVE, "{\"kennung\":\"" + dot + "\"}");

        assertThat(deletions).hasSize(2);
        assertThat(deletions.get(0)).contains("(1 Abschnitt, ").doesNotContain("Abschnitte");
        assertThat(deletions.get(1)).contains("(1 Element, ").doesNotContain("Elemente");
    }
}
