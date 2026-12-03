package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.chat.ChatRecord;
import com.aresstack.spaceharvester.app.chat.ChatStore;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Das „…“-Menü an jeder Nachricht (Angelo 01.12.2026): eigene Fragen und Antworten der KI nach Rückfrage löschen, und
 * „Ab hier in neuem Chat fortsetzen“ mit dem Verlauf bis einschließlich dieser Nachricht.
 */
class ChatMessageMenuTest {

    @TempDir
    Path home;

    private AppContext context;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    private static List<String> texts(JPopupMenu menu) {
        List<String> texts = new ArrayList<>();
        for (Component item : menu.getComponents()) {
            texts.add(item instanceof JMenuItem entry ? entry.getText() : "—");
        }
        return texts;
    }

    private static JMenuItem item(JPopupMenu menu, String text) {
        for (Component item : menu.getComponents()) {
            if (item instanceof JMenuItem entry && text.equals(entry.getText())) {
                return entry;
            }
        }
        throw new AssertionError(text);
    }

    @Test
    void questionsAndAnswersCanBeDeletedAndContinuedInANewChat() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        ChatStore store = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        Path folder = Path.of("_alle");
        ChatRecord chat = ChatRecord.fresh(1_000)
                .plus(ChatRecord.Message.user("Erste Frage", 1_000), 1_000)
                .plus(ChatRecord.Message.assistant("Komische Antwort", false, 1_100), 1_100)
                .plus(ChatRecord.Message.user("Zweite Frage", 1_200), 1_200)
                .plus(ChatRecord.Message.assistant("Gute Antwort", false, 1_300), 1_300)
                .withTitle("Mein Chat", 1_300);
        store.save(folder, chat);
        List<String> asked = new ArrayList<>();
        boolean[] yes = {false};
        List<List<String>> menus = new ArrayList<>();
        int[] rows = new int[4];
        String[] opened = new String[2];
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            panel.confirm = (title, question) -> {
                asked.add(question);
                return yes[0];
            };
            panel.open(store.load(folder, chat.id()), folder);
            List<Component> shown = panel.messageRows();
            rows[0] = shown.size();
            menus.add(texts(panel.messageMenu(shown.get(0))));
            menus.add(texts(panel.messageMenu(shown.get(1))));
            // Nein bei der Rückfrage: nichts geschieht.
            item(panel.messageMenu(shown.get(1)), ChatPanel.DELETE_MESSAGE).doClick();
            rows[1] = panel.messageRows().size();
            // Ja: nur die komische Antwort fällt weg, in der Ansicht und in der Datei.
            yes[0] = true;
            item(panel.messageMenu(shown.get(1)), ChatPanel.DELETE_MESSAGE).doClick();
            rows[2] = panel.messageRows().size();
            assertThat(panel.chat().messages()).extracting(ChatRecord.Message::text)
                    .containsExactly("Erste Frage", "Zweite Frage", "Gute Antwort");
            // Auch eine eigene Frage lässt sich löschen.
            item(panel.messageMenu(panel.messageRows().get(0)), ChatPanel.DELETE_MESSAGE).doClick();
            rows[3] = panel.bubbles();
            // Ab der zweiten Frage in einem neuen Chat weiter; der alte bleibt.
            opened[0] = panel.chat().id();
            item(panel.messageMenu(panel.messageRows().get(0)), ChatPanel.CONTINUE_HERE).doClick();
            opened[1] = panel.chat().id();
            assertThat(panel.chat().title()).isEqualTo("Mein Chat (Fortsetzung)");
            assertThat(panel.chat().messages()).extracting(ChatRecord.Message::text).containsExactly("Zweite Frage");
            assertThat(panel.messageRows()).hasSize(1);
        });
        assertThat(rows).containsExactly(4, 4, 3, 2);
        assertThat(menus.get(0)).containsExactly(ChatPanel.EDIT_MESSAGE, ChatPanel.CONTINUE_HERE, "—",
                ChatPanel.DELETE_MESSAGE);
        assertThat(menus.get(1)).containsExactly(ChatPanel.RETRY, ChatPanel.CONTINUE_HERE, "—",
                ChatPanel.DELETE_MESSAGE);
        assertThat(asked).containsOnly(ChatPanel.DELETE_MESSAGE_QUESTION).hasSize(3);
        assertThat(store.load(folder, chat.id()).messages()).extracting(ChatRecord.Message::text)
                .containsExactly("Zweite Frage", "Gute Antwort");
        assertThat(opened[1]).isNotEqualTo(opened[0]);
        ChatRecord continued = store.load(folder, opened[1]);
        assertThat(continued.messages()).extracting(ChatRecord.Message::text).containsExactly("Zweite Frage");
    }

    /** Beim Bearbeiten und erneut Senden stehen die Zeilen „(Anhang: …)“ und „(Verweis: …)“ nicht im Feld. */
    @Test
    void editableTextLeavesOutTheMarks() {
        assertThat(ChatPanel.unmarked("Frage\nzweite Zeile\n\n(Anhang: bericht.pdf)\n(Verweis: Seite)"))
                .isEqualTo("Frage\nzweite Zeile");
        assertThat(ChatPanel.unmarked("Nur Text")).isEqualTo("Nur Text");
    }
}
