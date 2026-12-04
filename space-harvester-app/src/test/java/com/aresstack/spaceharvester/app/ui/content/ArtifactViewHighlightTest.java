package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.ChatNode;
import com.aresstack.spaceharvester.app.chat.ChatRecord;
import com.aresstack.spaceharvester.app.chat.ChatStore;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Gelb markiert ist alles, was eine Antwort geschrieben hat, nicht nur ihr letzter Aufruf; erfundenes Dokument. */
class ArtifactViewHighlightTest {

    @TempDir
    Path home;

    @Test
    void aDocumentWrittenInOneAnswerIsMarkedInEverySection() throws Exception {
        // Angelo 04.12.2026: Dokument in einer Antwort neu angelegt und gefüllt, gelb war nur ein Abschnitt.
        ChatStore chats = new ChatStore(() -> home.resolve("chats"));
        ChatNode node = new ChatNode("wiki", null, null);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Schreib", 1), 1);
        chats.save(node, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);
        Path folder = chats.folder(node);
        DocumentChatTools tools = new DocumentChatTools(store, folder, chat.id(), () -> null, artifact -> { });
        tools.run(new AiChat.ToolCall("c1", "dokument_anlegen",
                "{\"titel\":\"Erntefibel\",\"text\":\"# Erntefibel\\n\\n## Aussaat\\n\\n## Ernte\"}"));
        AtomicReference<ArtifactView> view = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> view.set(new ArtifactView(store, folder, chat.id(), "D1")));
        tools.run(new AiChat.ToolCall("c2", "abschnitt_ersetzen", "{\"abschnitt\":\"a2\",\"text\":\"Im April.\"}"));
        tools.run(new AiChat.ToolCall("c3", "abschnitt_ersetzen", "{\"abschnitt\":\"a3\",\"text\":\"Im August.\"}"));
        SwingUtilities.invokeAndWait(() -> { });

        AtomicReference<java.util.List<String>> open = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> open.set(view.get().highlighted()));
        assertThat(open.get()).as("offene Ansicht").containsExactlyInAnyOrder("a1", "a2", "a3");
        SwingUtilities.invokeAndWait(() -> {
            ArtifactView later = new ArtifactView(store, folder, chat.id(), "D1");
            assertThat(later.highlighted()).as("später geöffnet").containsExactlyInAnyOrder("a1", "a2", "a3");
            later.dispose();
        });
        SwingUtilities.invokeAndWait(() -> view.get().dispose());
    }
}
