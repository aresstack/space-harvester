package com.aresstack.spaceharvester.app.chat.artifact;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.ChatNode;
import com.aresstack.spaceharvester.app.chat.ChatRecord;
import com.aresstack.spaceharvester.app.chat.ChatStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Das Werkzeug dokumente_zusammenfuehren am Speicher (ADR 0057 §5, §6); erfundene Texte, Modell als Attrappe. */
class DocumentMergeToolTest {

    @TempDir
    Path home;

    private ChatArtifactStore store;
    private Path folder;
    private String chatId;
    private DocumentMergeTest.Fake tasks;
    private final List<String> asked = new ArrayList<>();
    private boolean allow = true;
    private DocumentChatTools tools;

    @BeforeEach
    void setUp() {
        ChatStore chats = new ChatStore(() -> home.resolve("chats"));
        ChatNode node = new ChatNode("wiki", null, null);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Führe zusammen", 1), 1);
        chats.save(node, chat);
        store = new ChatArtifactStore(chats);
        folder = chats.folder(node);
        chatId = chat.id();
        tasks = new DocumentMergeTest.Fake(2);
        tools = new DocumentChatTools(store, folder, chatId, () -> null, artifact -> { }).subTasks(tasks)
                .deleteConsent((artifact, question) -> {
                    asked.add(artifact.id() + ": " + question);
                    return allow;
                });
        store.createDocument(folder, chatId, "Gartenplan", DocumentMergeTest.TARGET, ChatArtifact.Origin.AI);
        store.createDocument(folder, chatId, "Gartennotizen", DocumentMergeTest.SOURCE, ChatArtifact.Origin.AI);
        tasks.assignments.add("q1 zu a2\nq2 nach a3\nq3 zu a4");
    }

    @AfterEach
    void close() {
        tasks.pool.shutdownNow();
    }

    private String merge(String json) {
        return tools.run(new AiChat.ToolCall("m", DocumentChatTools.MERGE, json));
    }

    @Test
    void theToolIsOfferedOnlyWithSubTasksAndNamedInTheRules() {
        assertThat(tools.definitions()).extracting(AiChat.Tool::name).contains(DocumentChatTools.MERGE);
        assertThat(tools.rules()).contains(DocumentChatTools.MERGE);
        DocumentChatTools plain = new DocumentChatTools(store, folder, chatId, () -> null, artifact -> { });
        assertThat(plain.definitions()).extracting(AiChat.Tool::name).doesNotContain(DocumentChatTools.MERGE);
        assertThat(plain.rules()).doesNotContain(DocumentChatTools.MERGE);
    }

    @Test
    void oneRevisionAtTheTargetThenTheConfirmedSourceGoesToTheBinAndUndoRestores() {
        ChatArtifact before = store.read(folder, chatId, "D1");

        String report = merge("{\"ziel\":\"D1\",\"quelle\":\"D2\",\"titel\":\"Garten\"}");

        assertThat(report).contains("Zusammengeführt: D2 „Gartennotizen“ in D1 „Garten“, jetzt Stand 2.",
                "q1 „Boden“ → zu a2: verbunden, 4 von 4 Aussagen belegt",
                "q2 „Bewässerung“ → neuer Abschnitt", "wörtlich übernommen",
                "q3 „Werkzeug“ → zu a4: ohne Modell übernommen",
                "Summe: 3 Abschnitte, 1 wörtlich übernommen, 1 verbunden (alle Aussagen belegt)",
                "liegt im Papierkorb");
        ChatArtifact after = store.read(folder, chatId, "D1");
        assertThat(after.revision()).as("genau eine neue Revision").isEqualTo(before.revision() + 1);
        assertThat(after.title()).isEqualTo("Garten");
        assertThat(after.current().note()).startsWith("Zusammengeführt mit D2 „Gartennotizen“: 3 Abschnitte");
        assertThat(after.content()).contains("pH-Wert von 6,5", "## Bewässerung", "| Möhren | 4 |");
        assertThat(asked).singleElement().asString().startsWith("D2: Soll D2 „Gartennotizen“ (3 Abschnitte, ")
                .contains("wirklich gelöscht werden? Es steht vollständig in D1 „Garten“");
        assertThat(store.list(folder, chatId)).extracting(ChatArtifact::id).containsExactly("D1");
        assertThat(store.deleted(folder, chatId)).extracting(ChatArtifact::id).containsExactly("D2");
        assertThat(DocumentMerge.mergedNote(after)).startsWith("mit D2 „Gartennotizen“: 3 Abschnitte");
        assertThat(tools.footer()).contains("artefakt:D1").doesNotContain("artefakt:D2");

        store.undo(folder, chatId, "D1", ChatArtifactStore.ANY, ChatArtifact.Origin.USER);
        ChatArtifact undone = store.read(folder, chatId, "D1");
        assertThat(undone.content()).isEqualTo(before.content());
        assertThat(DocumentMerge.mergedNote(undone)).as("nach Rückgängig keine Zeile mehr").isNull();
    }

    @Test
    void aDeclinedDeletionKeepsTheSourceAndTheMergedTarget() {
        allow = false;

        String report = merge("{\"ziel\":\"D1\",\"quelle\":\"D2\"}");

        assertThat(report).contains("D2 „Gartennotizen“ bleibt erhalten").doesNotContain("Papierkorb");
        assertThat(store.list(folder, chatId)).extracting(ChatArtifact::id).containsExactly("D1", "D2");
        assertThat(store.read(folder, chatId, "D1").content()).contains("pH-Wert von 6,5");
    }

    @Test
    void aDeclinedDeletionLeavesTheAttachmentsWhereTheyAre() {
        allow = false;
        String graphic = store.createGraphic(folder, chatId, "Beetplan", "<svg/>", ChatArtifact.Origin.AI).id();
        Path owner = store.owner(folder, chatId);
        assertThat(ArtifactShelf.move(owner, List.of(graphic, "D2", "D1"), Set.of("D1", "D2"), List.of(graphic), "D2",
                -1)).isTrue();

        assertThat(merge("{\"ziel\":\"D1\",\"quelle\":\"D2\"}")).contains("bleibt erhalten")
                .doesNotContain("Anhang");

        assertThat(ArtifactShelf.attachments(owner, "D2", id -> true)).containsExactly(graphic);
        assertThat(ArtifactShelf.attachments(owner, "D1", id -> true)).isEmpty();
    }

    @Test
    void withoutAConfirmationSurfaceNothingIsDeleted() {
        DocumentChatTools unasked = new DocumentChatTools(store, folder, chatId, () -> null, artifact -> { })
                .subTasks(tasks);
        assertThat(unasked.run(new AiChat.ToolCall("m", DocumentChatTools.MERGE,
                "{\"ziel\":\"D1\",\"quelle\":\"D2\"}"))).contains("bleibt erhalten");
        assertThat(store.list(folder, chatId)).extracting(ChatArtifact::id).containsExactly("D1", "D2");
        assertThat(store.read(folder, chatId, "D1").revision()).as("das Ziel ist trotzdem zusammengeführt")
                .isEqualTo(2);
    }

    @Test
    void theAttachmentsOfTheSourceMoveUnderTheTarget() {
        String graphic = store.createGraphic(folder, chatId, "Beetplan", "<svg/>", ChatArtifact.Origin.AI).id();
        Path owner = store.owner(folder, chatId);
        List<String> live = List.of(graphic, "D2", "D1");
        assertThat(ArtifactShelf.move(owner, live, Set.of("D1", "D2"), List.of(graphic), "D2", -1)).isTrue();

        assertThat(merge("{\"ziel\":\"D1\",\"quelle\":\"D2\"}")).contains("1 Anhang steht jetzt unter D1.");

        assertThat(ArtifactShelf.attachments(owner, "D1", id -> true)).containsExactly(graphic);
    }

    @Test
    void anAbortOrAFailedCallOrAConcurrentChangeChangesNothing() {
        tasks.failure = "Abgebrochen.";
        assertThat(merge("{\"ziel\":\"D1\",\"quelle\":\"D2\"}"))
                .isEqualTo("Nicht zusammengeführt, nichts wurde geändert: Abgebrochen.");
        assertThat(store.read(folder, chatId, "D1").revision()).isEqualTo(1);
        assertThat(store.list(folder, chatId)).hasSize(2);
        assertThat(asked).isEmpty();

        tasks.failure = null;
        tasks.assignments.add("q1 zu a2\nq2 nach a3\nq3 zu a4");
        tasks.joiner = messages -> {
            // Der Benutzer schreibt während des Zusammenführens selbst in das Ziel.
            store.edit(folder, chatId, "D1", ChatArtifactStore.ANY, ChatArtifact.Origin.USER, "Hand",
                    doc -> doc.replaceText("a3", "Möhren im Mai."));
            return DocumentMergeTest.JOINED_SOIL;
        };
        assertThat(merge("{\"ziel\":\"D1\",\"quelle\":\"D2\"}")).startsWith("Nicht zusammengeführt");
        assertThat(store.read(folder, chatId, "D1").content()).doesNotContain("pH-Wert");
        assertThat(store.list(folder, chatId)).as("die Quelle bleibt").hasSize(2);
        assertThat(asked).isEmpty();
    }

    @Test
    void aSourceChangedDuringTheMergeIsNotDeleted() {
        tasks.joiner = messages -> {
            store.edit(folder, chatId, "D2", ChatArtifactStore.ANY, ChatArtifact.Origin.USER, "Hand",
                    doc -> doc.replaceText(doc.sections().get(1).id(), "Gegossen wird abends."));
            return DocumentMergeTest.JOINED_SOIL;
        };
        assertThat(merge("{\"ziel\":\"D1\",\"quelle\":\"D2\"}")).contains("während des Zusammenführens geändert");
        assertThat(asked).as("keine Rückfrage für einen Stand, der nicht eingearbeitet ist").isEmpty();
        assertThat(store.list(folder, chatId)).extracting(ChatArtifact::id).containsExactly("D1", "D2");
    }

    @Test
    void graphicsAndTheSameDocumentTwiceAreRefused() {
        String graphic = store.createGraphic(folder, chatId, "Beetplan", "<svg/>", ChatArtifact.Origin.AI).id();
        assertThat(merge("{\"ziel\":\"D1\",\"quelle\":\"" + graphic + "\"}")).contains(graphic + " ist eine Grafik");
        assertThat(merge("{\"ziel\":\"D1\",\"quelle\":\"d1\"}")).contains("dasselbe Dokument");
        assertThat(merge("{\"ziel\":\"D1\"}")).contains("'ziel' und 'quelle' angeben");
        assertThat(merge("{\"ziel\":\"D1\",\"quelle\":\"D9\"}")).contains("D9").contains("gibt es in diesem Chat nicht");
        assertThat(tasks.assignCalls).isEmpty();
    }

    @Test
    void aBookIsRefused() {
        Path standard = home.resolve("projekte").resolve("standard").resolve("artefakte");
        store.projects(id -> "standard".equals(id) ? standard : null);
        ChatStore chats = new ChatStore(() -> home.resolve("chats"));
        ChatNode node = new ChatNode("wiki", null, null);
        ChatRecord chat = ChatRecord.fresh(2).plus(ChatRecord.Message.user("Buch", 2), 2);
        chats.save(node, chat);
        store.createBook(null, "Garten", "# Boden\n\nLocker.");
        store.createDocument(folder, chat.id(), "Notiz", "# Notiz\n\nKurz.", ChatArtifact.Origin.AI);
        DocumentChatTools inProject = new DocumentChatTools(store, folder, chat.id(), () -> null, artifact -> { })
                .subTasks(tasks);
        assertThat(inProject.run(new AiChat.ToolCall("m", DocumentChatTools.MERGE,
                "{\"ziel\":\"B1\",\"quelle\":\"D1\"}"))).contains("B1 ist ein Buch");
        assertThat(tasks.assignCalls).isEmpty();
    }
}
