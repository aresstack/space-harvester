package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.chat.browser.BrowserSettings;
import com.aresstack.spaceharvester.app.chat.ChatNode;
import com.aresstack.spaceharvester.app.chat.ChatRecord;
import com.aresstack.spaceharvester.app.chat.ChatStore;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import com.aresstack.spaceharvester.app.ui.content.ExportPanel.Selection;
import com.aresstack.spaceharvester.application.holdings.HoldingCounts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Die Statuszeile des Wissens im Chat sagt ehrlich, was links gewählt ist, was fehlt und was die KI sehen darf; die
 * Kopfzeile nennt den Chat des gewählten Bereichs, Umbenennen hält die Kennung, Senden ohne Chat-Modell sagt das.
 */
class ChatPanelTest {

    @TempDir
    Path home;

    private AppContext context;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    private static void layoutAll(java.awt.Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                layoutAll(child);
            }
        }
    }

    private static java.util.List<String> menuTexts(ChatPanel panel) {
        return panel.chatMenuItems().stream()
                .map(item -> item instanceof javax.swing.JMenuItem menu ? marked(menu) : "—").toList();
    }

    /** Der Titel eines Eintrags; der gezeichnete Haken des offenen Chats steht hier als „✓ “, sein leerer Platz als Lücke. */
    private static String marked(javax.swing.JMenuItem menu) {
        return menu.getIcon() instanceof com.aresstack.spaceharvester.app.ui.controls.CheckMark mark
                ? (mark.checked() ? "✓ " : "    ") + menu.getText() : menu.getText();
    }

    @Test
    void theOpenChatStaysWhileNavigatingAndRenamingKeepsTheId() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("seite.md"), "# Seite\n\nText.\n");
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
        String space = context.runtime().workspace().spaces("handbuch").get(0).key();
        ChatStore store = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        ChatNode spaceNode = new ChatNode("handbuch", space, null);
        // Ein Chat, dessen zweite Frage aus einem anderen Bereich kam; dazwischen hat der Bestand nur nachgeladen.
        ChatRecord earlier = ChatRecord.fresh(1_000)
                .plus(ChatRecord.Message.user("Frühere Frage", 1_000, "Space Handbuch · 1 Seite", null), 1_000)
                .plus(ChatRecord.Message.assistant("Frühere Antwort", false, 1_500), 1_500)
                .plus(ChatRecord.Message.user("Noch eine", 1_600, "Space Handbuch · 3 Seiten · 1 davon nicht geladen",
                        null), 1_600)
                .plus(ChatRecord.Message.user("Und im Ganzen?", 1_700, "Handbuch · alle Spaces · 3 Seiten", null), 1_700)
                .plus(ChatRecord.Message.assistant("Antwort im Ganzen [1]", false, 1_800, java.util.List.of(
                        new ChatRecord.Source("Seite", "handbuch", "seite.md", null),
                        new ChatRecord.Source("notiz.txt", "handbuch", null, null),
                        new ChatRecord.Source("Ein sehr langer Titel, der in der schmalen Leiste nicht in eine Zeile "
                                + "passt", "handbuch", "lang.md", null))), 1_800);
        store.save(spaceNode, earlier);
        ChatNode sourceNode = new ChatNode("handbuch", null, null);
        ChatRecord other = ChatRecord.fresh(500).plus(ChatRecord.Message.user("Ganz andere Frage", 500), 500);
        store.save(sourceNode, other);
        assertThat(store.all()).extracting(entry -> entry.record().id()).containsExactly(earlier.id(), other.id());
        assertThat(ChatPanel.areaName("Space Handbuch · 3 Seiten · 1 davon nicht geladen")).isEqualTo("Space Handbuch");
        // Zwei gleich benannte Spaces sind verschiedene Bereiche: es zählt die Kennung, nicht der Name.
        ChatRecord.Message asked = ChatRecord.Message.user("Frage", 1, "Space Handbuch · 2 Seiten",
                ChatPanel.scopeKey(new ChatNode("a", "HB", null), false));
        assertThat(ChatPanel.sameArea(asked, "Space Handbuch · 5 Seiten",
                ChatPanel.scopeKey(new ChatNode("a", "HB", null), false))).isTrue();
        assertThat(ChatPanel.sameArea(asked, "Space Handbuch · 2 Seiten",
                ChatPanel.scopeKey(new ChatNode("b", "HB", null), false))).isFalse();
        assertThat(ChatPanel.sameArea(asked, "Space Handbuch · 2 Seiten",
                ChatPanel.scopeKey(new ChatNode("a", "HB", "p1"), true))).isFalse();
        // Die Adresse eines Chats ist relativ zum Chat-Ordner und gilt auch nach einem Wechsel des Datenordners;
        // nichts außerhalb wird geschrieben.
        assertThat(store.folder(spaceNode)).isRelative();
        store.save(Path.of("..", "draussen"), earlier);
        assertThat(home.resolve("data").resolve("draussen")).doesNotExist();
        assertThat(ChatPanel.areaName("Handbuch · alle Spaces · " + ChatPanel.NOT_LOADED))
                .isEqualTo("Handbuch · alle Spaces");

        ChatPanel[] panel = new ChatPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new ChatPanel(context);
            assertThat(panel[0].knowledge()).isEqualTo(ChatPanel.NO_SELECTION);
            assertThat(panel[0].chat().isEmpty()).isTrue();
            // Der Space zeigt seinen zuletzt geänderten Chat samt Verlauf.
            panel[0].selection(new Selection.Node("handbuch", space, null, "Handbuch"));
            assertThat(panel[0].chat().id()).isEqualTo(earlier.id());
            assertThat(panel[0].chatName()).isEqualTo("Frühere Frage");
            assertThat(panel[0].bubbles()).isEqualTo(5);
            // Preserve the user speech bubble and put the assistant actions below the Markdown body.
            java.util.List<com.aresstack.spaceharvester.app.ui.markdown.AssistantMarkdownMessage> answers =
                    new java.util.ArrayList<>();
            collect(panel[0], com.aresstack.spaceharvester.app.ui.markdown.AssistantMarkdownMessage.class, answers);
            assertThat(answers).isNotEmpty().allSatisfy(answer -> assertThat(answer.isOpaque()).isFalse());
            java.util.List<com.aresstack.enterpriseai.ui.comic.bubble.SpeechBubblePanel> questions =
                    new java.util.ArrayList<>();
            collect(panel[0], com.aresstack.enterpriseai.ui.comic.bubble.SpeechBubblePanel.class, questions);
            assertThat(questions).isNotEmpty();
            // Preserve timestamps and copy the original message text or Markdown.
            for (long at : new long[] {1_000, 1_500, 1_600, 1_700, 1_800}) {
                assertThat(labelsWithTooltip(panel[0],
                        com.aresstack.enterpriseai.ui.comic.bubble.BubbleTimestamps.tooltip(at))).isNotZero();
            }
            java.util.List<com.aresstack.spaceharvester.app.ui.controls.CopyButton> copies =
                    new java.util.ArrayList<>();
            collect(panel[0], com.aresstack.spaceharvester.app.ui.controls.CopyButton.class, copies);
            assertThat(copies).hasSize(5);
            java.util.List<String> copied = new java.util.ArrayList<>();
            panel[0].setClipboard(copied::add);
            copies.get(0).doClick();
            copies.get(1).doClick();
            assertThat(copied).containsExactly("Frühere Frage", "Frühere Antwort");
            assertThat(copies.get(1).copiedShown()).isTrue();
            // Angelo, 26.11.2026: Uhrzeit vor dem QR-Knopf; Kopieren liegt nie neben dem QR-Knopf. Bei der Frage
            // steht es direkt hinter dem Namen, bei der Antwort abgesetzt ganz links, der Export hinter dem QR-Knopf.
            java.util.List<com.aresstack.enterpriseai.ui.comic.bubble.MessageQrButton> qrs = new java.util.ArrayList<>();
            collect(panel[0], com.aresstack.enterpriseai.ui.comic.bubble.MessageQrButton.class, qrs);
            assertThat(qrs).hasSize(5);
            for (int i = 0; i < qrs.size(); i++) {
                java.awt.Container controls = qrs.get(i).getParent();
                int index = controls.getComponentZOrder(qrs.get(i));
                assertThat(index).isPositive();
                assertThat(controls.getComponent(index - 1))
                        .isInstanceOf(com.aresstack.spaceharvester.app.ui.markdown.MessageTimestamp.class);
                boolean question = javax.swing.SwingUtilities.getAncestorOfClass(
                        com.aresstack.enterpriseai.ui.comic.bubble.SpeechBubblePanel.class, controls) != null;
                if (question) {
                    // Hinter dem QR-Knopf nur noch das „…“-Menü (Angelo 01.12.2026).
                    assertThat(index).isEqualTo(controls.getComponentCount() - 2);
                    assertThat(((javax.swing.JComponent) controls.getComponent(index + 1)).getToolTipText())
                            .isEqualTo(ChatPanel.MESSAGE_MORE);
                    java.awt.Container header = copies.get(i).getParent();
                    assertThat(header).isNotSameAs(controls);
                    int copyIndex = header.getComponentZOrder(copies.get(i));
                    // Name, Lücke, Kopieren.
                    assertThat(header.getComponent(copyIndex - 2)).isInstanceOf(javax.swing.JLabel.class);
                    assertThat(((javax.swing.JLabel) header.getComponent(copyIndex - 2)).getText()).isEqualTo("Du");
                } else {
                    assertThat(copies.get(i).getParent()).isSameAs(controls);
                    assertThat(controls.getComponentZOrder(copies.get(i))).isZero();
                    assertThat(controls.getComponent(1)).isInstanceOf(javax.swing.Box.Filler.class);
                    // Hinter dem QR-Knopf nur noch der Export.
                    assertThat(index).isEqualTo(controls.getComponentCount() - 2);
                }
            }
            // Ein Export-Menü; die Quellen allein sind sein letzter Eintrag, kein eigenes Menü daneben.
            java.util.List<javax.swing.JMenuItem> menus = panel[0].exportMenus();
            assertThat(menus).hasSize(2);
            javax.swing.JMenu export = (javax.swing.JMenu) menus.get(0);
            assertThat(export.getItem(export.getItemCount() - 1).getText()).isEqualTo(ChatPanel.SOURCES_ONLY);
            java.util.List<String> shown = new java.util.ArrayList<>();
            panel[0].setQrCodes((name, text) -> shown.add(text));
            qrs.get(0).doClick();
            qrs.get(1).doClick();
            assertThat(shown).containsExactly("Frühere Frage", "Frühere Antwort");
            // Bereichswechsel im Verlauf: eine Marke vor der Frage aus dem anderen Bereich, keine beim Nachladen.
            assertThat(panel[0].areaMarks()).containsExactly(ChatPanel.FROM_HERE + "Handbuch · alle Spaces · 3 Seiten");
            // Quellen stehen als Links unter ihrer Antwort, in der Nummer der Antwort; ohne Quellen keine Zeile. Ein
            // Klick öffnet die Seite links, ein Anhang ohne Seite ist nur Text, lange Titel kürzt „…“.
            java.util.List<String> opened = new java.util.ArrayList<>();
            Runnable[] revealed = {() -> opened.add("gezeigt")};
            context.setNavigator((AppContext.Navigator) java.lang.reflect.Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {AppContext.Navigator.class}, (proxy, method, args) -> {
                        if (method.getName().equals("openPage")) {
                            opened.add(args[0] + "/" + args[1]);
                        }
                        return null;
                    }));
            panel[0].onSourceOpened(() -> revealed[0].run());
            java.util.List<ChatPanel.SourceLinks> links = panel[0].sourceLinks();
            assertThat(links).hasSize(2);
            assertThat(links.get(0).isVisible()).isFalse();
            assertThat(links.get(1).isVisible()).isTrue();
            assertThat(links.get(1).texts()).containsExactly("[1] Seite", "[2] notiz.txt",
                    "[3] Ein sehr langer Titel, der in der schmalen Leis…");
            assertThat(links.get(1).getComponent(1)).isInstanceOf(javax.swing.JLabel.class);
            javax.swing.JButton first = (javax.swing.JButton) links.get(1).getComponent(0);
            assertThat(first.getToolTipText()).isEqualTo("Seite öffnen");
            first.doClick();
            assertThat(opened).containsExactly("handbuch/seite.md", "gezeigt");
            // Umbenennen an Ort und Stelle: der Name wechselt, die Kennung und die Datei bleiben.
            panel[0].startRename();
            assertThat(panel[0].renamingShown()).isTrue();
            panel[0].chatNameEditor().setText("Zugriffsrechte");
            panel[0].finishRename(true);
            assertThat(panel[0].renamingShown()).isFalse();
            assertThat(panel[0].chatName()).isEqualTo("Zugriffsrechte");
            assertThat(panel[0].chat().id()).isEqualTo(earlier.id());
            // Die ganze Quelle ist ein anderer Bereich: der offene Chat bleibt stehen (Angelo, 21.11.2026), nur der
            // Bereich der nächsten Frage wandert.
            panel[0].selection(new Selection.Node("handbuch", null, null, "Handbuch"));
            assertThat(panel[0].chat().id()).isEqualTo(earlier.id());
            assertThat(panel[0].bubbles()).isEqualTo(5);
            assertThat(panel[0].knowledge()).startsWith("Wissen: Handbuch · alle Spaces");
            // Unter ▼ zuerst die Chats des gewählten Bereichs, darunter abgetrennt alle übrigen; der offene mit Haken.
            assertThat(menuTexts(panel[0])).containsExactly(ChatPanel.CHATS_HERE, "    Ganz andere Frage", "—",
                    ChatPanel.CHATS_ELSEWHERE, "✓ Zugriffsrechte");
            // Ein Chat aus der Liste öffnet sich aus seinem eigenen Bereich und bleibt dort gespeichert.
            ((javax.swing.JMenuItem) panel[0].chatMenuItems().get(1)).doClick();
            assertThat(panel[0].chat().id()).isEqualTo(other.id());
            assertThat(panel[0].areaMarks()).isEmpty();
            panel[0].selection(new Selection.Node("handbuch", space, null, "Handbuch"));
            assertThat(panel[0].chat().id()).isEqualTo(other.id());
            assertThat(menuTexts(panel[0])).containsExactly(ChatPanel.CHATS_HERE, "    Zugriffsrechte", "—",
                    ChatPanel.CHATS_ELSEWHERE, "✓ Ganz andere Frage");
            // Ein neuer, leerer Chat gehört noch keinem Bereich: er zieht mit der Auswahl mit.
            javax.swing.AbstractButton fresh = (javax.swing.AbstractButton)
                    ((java.awt.Container) panel[0].headerActions()).getComponent(0);
            fresh.doClick();
            assertThat(panel[0].chat().isEmpty()).isTrue();
            panel[0].selection(new Selection.Node("handbuch", null, null, "Handbuch"));
            assertThat(panel[0].chat().isEmpty()).as("kein gespeicherter Chat springt mehr herein").isTrue();
            assertThat(panel[0].bubbles()).isZero();
            assertThat(panel[0].chatName()).isEqualTo("Neuer Chat");
        });
        // Senden geht erst, wenn der Core die Auswahl aufgelöst hat (im Hintergrund); ohne Chat-Modell bleibt die
        // Frage stehen und die Statuszeile sagt, was fehlt.
        long end = System.currentTimeMillis() + 30_000;
        while (!panel[0].sendButton().isEnabled() && System.currentTimeMillis() < end) {
            Thread.sleep(50);
        }
        SwingUtilities.invokeAndWait(() -> {
            ((javax.swing.JTextArea) panel[0].editor()).setText("Worum geht es hier?");
            panel[0].send();
            assertThat(panel[0].status()).isEqualTo(ChatPanel.NO_CHAT_MODEL);
            assertThat(panel[0].bubbles()).isZero();
            // Die Sprechblase der Code-Boxen (UX 30.11.2026) fragt dieselbe Prüfung ab und geht über denselben Weg:
            // ausgegraut ohne Modell, und eine angefangene Eingabe wird nie überschrieben oder abgeschickt.
            assertThat(panel[0].unavailable()).isEqualTo(ChatPanel.NO_CHAT_MODEL);
            assertThat(panel[0].askAbout("Erkläre", "WRITE #A", "Code (Natural)")).isFalse();
            assertThat(((javax.swing.JTextArea) panel[0].editor()).getText()).isEqualTo("Worum geht es hier?");
            assertThat(panel[0].bubbles()).isZero();
            ((javax.swing.JTextArea) panel[0].editor()).setText("");
            assertThat(panel[0].askAbout("Erkläre", "WRITE #B", "Code (Natural)")).isTrue();
            assertThat(panel[0].status()).isEqualTo(ChatPanel.NO_CHAT_MODEL);
            assertThat(panel[0].bubbles()).isZero();
            ((javax.swing.JTextArea) panel[0].editor()).setText("");
        });
        assertThat(store.load(spaceNode, earlier.id()).title()).isEqualTo("Zugriffsrechte");
        // Die Fußzeile der Eingabe in der schmalen Leiste: erst die Modellwahl, dann der Denkaufwand nur als Symbol,
        // der Name steht im Tooltip; „Senden“ und die Symbole rechts überlappen nie.
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.AbstractButton sendButton = panel[0].sendButton();
            java.awt.Container footer = sendButton.getParent().getParent();
            java.awt.Container west = (java.awt.Container) footer.getComponent(0);
            javax.swing.AbstractButton model = (javax.swing.AbstractButton) west.getComponent(0);
            javax.swing.AbstractButton effort = (javax.swing.AbstractButton) west.getComponent(1);
            for (int width : new int[] {900, 420, 320, 300, 900}) {
                panel[0].setSize(width, 700);
                for (int pass = 0; pass < 3; pass++) {
                    layoutAll(panel[0]);
                    for (java.awt.event.ComponentListener listener : footer.getComponentListeners()) {
                        listener.componentResized(null);
                    }
                }
                layoutAll(panel[0]);
                assertThat(west.getPreferredSize().width + sendButton.getParent().getPreferredSize().width)
                        .as("Breite " + width).isLessThanOrEqualTo(footer.getWidth());
                assertThat(sendButton.getText()).isEqualTo(ChatPanel.SEND);
                assertThat(model.getToolTipText()).startsWith(ChatPanel.MODEL_TIP);
                assertThat(effort.getToolTipText()).isEqualTo(ChatPanel.EFFORT_TIP + ": Mittel");
                if (width == 900) {
                    assertThat(panel[0].footerStage()).isZero();
                    assertThat(model.getText()).isEqualTo(ChatPanel.NO_MODEL);
                    assertThat(effort.getText()).isEqualTo("Mittel");
                } else {
                    assertThat(panel[0].footerStage()).isPositive();
                    assertThat(model.getText()).isNullOrEmpty();
                    assertThat(model.getToolTipText()).isEqualTo(ChatPanel.MODEL_TIP + ": " + ChatPanel.NO_MODEL);
                }
            }
        });
        // Der Composer wächst mit dem Text bis zu zwei Fünfteln der Höhe und schrumpft danach wieder.
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JTextArea editor = (javax.swing.JTextArea) panel[0].editor();
            javax.swing.JScrollPane scroll = (javax.swing.JScrollPane) editor.getParent().getParent();
            panel[0].setSize(900, 700);
            panel[0].setNormalEditorHeight(64);
            assertThat(panel[0].resizeGrip().shown()).isFalse();
            editor.setText("");
            int small = scroll.getPreferredSize().height;
            editor.setText("Erste Zeile\nZweite Zeile\nDritte Zeile\nVierte Zeile");
            int grown = scroll.getPreferredSize().height;
            editor.setText("Zeile\n".repeat(80));
            int capped = scroll.getPreferredSize().height;
            editor.setText("");
            assertThat(grown).isGreaterThan(small);
            assertThat(capped).isEqualTo(700 * 2 / 5);
            assertThat(scroll.getPreferredSize().height).isEqualTo(small);
            // Der Ziehgriff legt die Normalhöhe des leeren Editors fest; lange Texte wachsen trotzdem weiter.
            panel[0].setNormalEditorHeight(150);
            assertThat(scroll.getPreferredSize().height).isEqualTo(150);
            editor.setText("Kurz");
            assertThat(scroll.getPreferredSize().height).isEqualTo(150);
            editor.setText("Zeile\n".repeat(80));
            assertThat(scroll.getPreferredSize().height).isEqualTo(700 * 2 / 5);
            editor.setText("");
            assertThat(scroll.getPreferredSize().height).isEqualTo(150);
            panel[0].setNormalEditorHeight(10);
            assertThat(panel[0].normalEditorHeight()).isEqualTo(64);
            panel[0].setNormalEditorHeight(5000);
            assertThat(panel[0].normalEditorHeight()).isEqualTo(700 * 2 / 5);
            panel[0].resizeGrip().setShown(true);
            assertThat(panel[0].resizeGrip().shown()).isTrue();
        });
    }

    @Test
    void theViewInFrontDecidesTheScopeAndTheTreeIsNeverTouched() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        Selection source = new Selection.Node("tickets", null, null, "Tickets");
        Selection ticket = new Selection.Node("tickets", "PRJ", "PRJ-7", "PRJ-7 Nachtlauf bricht ab");
        Selection space = new Selection.Node("tickets", "PRJ", null, "PRJ");
        Selection[] seen = new Selection[7];
        String[] quick = new String[1];
        int[] graphUpdates = new int[3];
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            panel.onResolved(resolved -> graphUpdates[0]++);
            // In der Suche: der Filter im Baum.
            panel.selection(source);
            seen[0] = panel.scope();
            graphUpdates[1] = graphUpdates[0];
            // Aus der Suche geöffnet, der Baum bleibt auf der Quelle; vorne ist jetzt die Leseansicht.
            panel.reading(ticket);
            seen[1] = panel.scope();
            panel.readingFront(true);
            seen[2] = panel.scope();
            // Der Graph bleibt auf der Auswahl im Baum: die gelesene Seite meldet ihm nichts.
            graphUpdates[2] = graphUpdates[0];
            quick[0] = String.join(" | ", panel.quickActionLabels());
            // Zurück in die Suche: wieder der Filter, auch wenn die Suche ihn neu setzt.
            panel.readingFront(false);
            panel.selection(space);
            seen[3] = panel.scope();
            // Wieder in der Leseansicht: das offene Dokument.
            panel.readingFront(true);
            seen[4] = panel.scope();
            // Die Leseansicht zeigt eine Quelle statt einer Seite: der Baum.
            panel.reading(null);
            seen[5] = panel.scope();
            panel.reading(Selection.ALL);
            seen[6] = panel.scope();
        });
        assertThat(seen).containsExactly(source, source, ticket, space, ticket, space, space);
        assertThat(graphUpdates[1]).isPositive();
        assertThat(graphUpdates[2]).isEqualTo(graphUpdates[1]);
        assertThat(quick[0]).as("Vorschläge folgen dem Bereich").contains(ChatPanel.SUMMARIZE_PAGE)
                .doesNotContain(ChatPanel.SUMMARIZE_AREA);
    }

    @Test
    void withoutSelectionTheChatStillSendsAndOffersANewChat() throws Exception {
        // Angelo 24.11.2026: Die Lupe hebt die Auswahl auf, und der Chat arbeitet trotzdem weiter.
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        boolean[] state = new boolean[4];
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            panel.selection(new Selection.Node("handbuch", "HB", null, "Handbuch"));
            panel.selection(null);
            state[0] = panel.sendButton().isEnabled();
            state[1] = panel.newChatEnabled();
            state[2] = ChatPanel.NO_SELECTION.equals(panel.knowledge());
            state[3] = panel.quickActionLabels().isEmpty();
        });
        assertThat(state).containsExactly(true, true, true, true);
    }

    @Test
    void theWritingToolsOfATurnOnlyFollowTheMiddleWhileItShowsTheirChat() throws Exception {
        // Codex zu #1610: Wechselt der Benutzer den Chat, darf ein laufender Zug nicht den Fokus des neuen Chats nehmen.
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        boolean[] state = new boolean[4];
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            Path[] folder = new Path[1];
            String[] chat = new String[1];
            ChatPanel.ArtifactHost host = new ChatPanel.ArtifactHost() {
                @Override
                public void chat(Path shown, String chatId) {
                    folder[0] = shown;
                    chat[0] = chatId;
                }

                @Override
                public void open(String artifactId) {
                }

                @Override
                public String focus() {
                    return "D1";
                }
            };
            panel.artifactHost(host);
            state[0] = panel.showsArtifactsOf(host, folder[0], chat[0]);
            state[1] = panel.showsArtifactsOf(host, folder[0], "anderer-chat");
            state[2] = panel.showsArtifactsOf(ChatPanel.ArtifactHost.NONE, folder[0], chat[0]);
            panel.artifactHost(null);
            state[3] = panel.showsArtifactsOf(host, folder[0], chat[0]);
        });
        assertThat(state).containsExactly(true, false, false, false);
    }

    @Test
    void theMenuAtTheTriangleOffersTheParallelLimitsAndTheRoundsWithoutAnythingNewWithTheChoicesOfTheJobs()
            throws Exception {
        // Angelo 24.11.2026: nicht in den Einstellungen, sondern im Dreieck-Menü, mit dem Code der Aufträge; dazu seit
        // 26.11.2026 die „Runden ohne Neues“ (Stillstand wie askai statt fester Rundengrenze).
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        List<List<String>> menus = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            for (javax.swing.JMenu menu : new ChatPanel(context).parallelMenus()) {
                List<String> labels = new ArrayList<>(List.of(menu.getText()));
                for (int i = 0; i < menu.getItemCount(); i++) {
                    if (menu.getItem(i) != null) {
                        labels.add(menu.getItem(i).getText());
                    }
                }
                menus.add(labels);
            }
        });
        assertThat(menus).extracting(labels -> labels.get(0).substring(0, labels.get(0).indexOf(':')))
                .containsExactly(ChatPanel.PARALLEL_TABS, ChatPanel.PARALLEL_AGENTS, ChatPanel.PARALLEL_FILES,
                        ChatPanel.QUIET_ROUNDS, ChatPanel.SEARCH_EXCERPTS);
        assertThat(menus).allSatisfy(labels -> assertThat(labels.subList(1, 8))
                .containsExactly("1", "2", "4", "8", "16", "32", "64"))
                .allSatisfy(labels -> assertThat(labels.get(8))
                        .startsWith(com.aresstack.spaceharvester.app.ui.ParallelChoice.CUSTOM));
    }

    @Test
    void theButtonsOfTheHeadSitVerticallyCenteredInFullSize() throws Exception {
        // Angelo 24.11.2026: Neuer Chat, Löschen und Groß anzeigen klebten oben, darunter war Luft.
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        List<java.awt.Rectangle> buttons = new ArrayList<>();
        int[] head = new int[1];
        SwingUtilities.invokeAndWait(() -> {
            ChatSidebar sidebar = new ChatSidebar(new ChatPanel(context));
            sidebar.setSize(ChatSidebar.DEFAULT_WIDTH, 400);
            layoutAll(sidebar);
            java.awt.Component top = ((java.awt.BorderLayout) sidebar.getLayout())
                    .getLayoutComponent(java.awt.BorderLayout.NORTH);
            head[0] = top.getHeight() - 1;
            List<java.awt.Component> parts = new ArrayList<>(List.of(
                    sidebar.chat().headerActions().getComponents()));
            parts.add(sidebar.enlargeButton());
            for (java.awt.Component part : parts) {
                buttons.add(SwingUtilities.convertRectangle(part.getParent(), part.getBounds(), top));
            }
        });
        assertThat(buttons).hasSize(3).allSatisfy(bounds -> {
            assertThat(bounds.height).isEqualTo(com.aresstack.spaceharvester.app.ui.RoundHover.SIZE);
            assertThat(Math.abs(bounds.y + bounds.height / 2 - head[0] / 2)).isLessThanOrEqualTo(1);
        });
    }

    private static void layoutAll(java.awt.Container container) {
        container.doLayout();
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof java.awt.Container inner) {
                layoutAll(inner);
            }
        }
    }

    @Test
    void anotherBrowserChoiceUnlocksTheGlobeWithoutRestart() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        String before = BrowserSettings.shared().executable(BrowserSettings.DEFAULT_CHANNEL);
        // Erst fehlt der Browser (der gewählte Ort existiert nicht), dann ist er da.
        BrowserSettings.shared().saveExecutable(BrowserSettings.DEFAULT_CHANNEL, home.resolve("fehlt").toString());
        try {
            boolean[] enabled = new boolean[2];
            ChatPanel[] panel = new ChatPanel[1];
            SwingUtilities.invokeAndWait(() -> {
                panel[0] = new ChatPanel(context);
                enabled[0] = panel[0].webSearchEnabled();
            });
            BrowserSettings.shared().saveExecutable(BrowserSettings.DEFAULT_CHANNEL,
                    Files.writeString(home.resolve("firefox"), "").toString());
            SwingUtilities.invokeAndWait(() -> {
                context.browserChannelChanged();
                enabled[1] = panel[0].webSearchEnabled();
            });
            assertThat(enabled).containsExactly(false, true);
        } finally {
            BrowserSettings.shared().saveExecutable(BrowserSettings.DEFAULT_CHANNEL, before);
        }
    }

    @Test
    void withWebSearchAndInternalSearchBothOnTheMessageAboveWarnsAndGoesAwayWhenOneIsOff() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        // Ein Firefox, den nichts startet: Die Weltkugel braucht nur seinen Pfad.
        Path browser = Files.writeString(home.resolve("firefox"), "");
        String before = BrowserSettings.shared().executable(BrowserSettings.DEFAULT_CHANNEL);
        BrowserSettings.shared().saveExecutable(BrowserSettings.DEFAULT_CHANNEL, browser.toString());
        try {
            String[] texts = new String[3];
            boolean[] visible = new boolean[3];
            SwingUtilities.invokeAndWait(() -> {
                ChatPanel panel = new ChatPanel(context);
                panel.webSearch(true);
                visible[0] = panel.feedback().isVisible();
                panel.appSearch(true);
                visible[1] = panel.feedback().isVisible();
                texts[1] = panel.feedback().text();
                panel.webSearch(false);
                visible[2] = panel.feedback().isVisible();
                // Ersetzt eine andere Meldung die Warnung, bleibt sie beim Ausschalten stehen.
                panel.webSearch(true);
                panel.feedback().warning("Download ließ sich nicht starten", null);
                panel.appSearch(false);
                texts[2] = panel.feedback().isVisible() ? panel.feedback().text() : "";
            });
            assertThat(visible).containsExactly(false, true, false);
            assertThat(texts[1]).contains(ChatPanel.BOTH_ON_WARNING);
            assertThat(texts[2]).contains("Download ließ sich nicht starten");
        } finally {
            BrowserSettings.shared().saveExecutable(BrowserSettings.DEFAULT_CHANNEL, before);
        }
    }

    @Test
    void theOpenChatIsDeletedWithoutQuestionStaysStruckThroughUntilRestartAndOpeningRestoresIt() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        ChatStore store = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        ChatNode spaceNode = new ChatNode("handbuch", "HB", null);
        ChatNode sourceNode = new ChatNode("handbuch", null, null);
        ChatRecord first = ChatRecord.fresh(1_000).plus(ChatRecord.Message.user("Erste Frage", 1_000), 1_000);
        ChatRecord second = ChatRecord.fresh(2_000).plus(ChatRecord.Message.user("Zweite Frage", 2_000), 2_000);
        ChatRecord third = ChatRecord.fresh(3_000).plus(ChatRecord.Message.user("Dritte Frage", 3_000), 3_000);
        store.save(spaceNode, first);
        store.save(spaceNode, second);
        store.save(sourceNode, third);
        java.util.List<String> asked = new java.util.ArrayList<>();
        boolean[] enabled = new boolean[2];
        String[] deletedId = new String[1];
        java.util.List<String> struck = new java.util.ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            panel.confirm = (title, question) -> {
                asked.add(question);
                return true;
            };
            // Der Chat aus dem Space ist offen, gewählt ist die ganze Quelle: Er steht unter „Übrige Chats“ und bleibt
            // trotzdem löschbar.
            panel.selection(new Selection.Node("handbuch", null, null, "Handbuch"));
            for (Component item : panel.chatMenuItems()) {
                if (item instanceof javax.swing.JMenuItem menuItem && menuItem.getText().endsWith("Zweite Frage")) {
                    menuItem.doClick();
                }
            }
            deletedId[0] = panel.chat().id();
            assertThat(deletedId[0]).isEqualTo(second.id());
            javax.swing.AbstractButton trash = (javax.swing.AbstractButton)
                    ((java.awt.Container) panel.headerActions()).getComponent(1);
            enabled[0] = trash.isEnabled();
            trash.doClick();
            enabled[1] = trash.isEnabled();
            assertThat(panel.chat().id()).isNotEqualTo(deletedId[0]);
            // Bis zum Neustart steht er durchgestrichen unter ▼; ein Klick holt ihn zurück.
            for (Component item : panel.chatMenuItems()) {
                if (item instanceof javax.swing.JMenuItem menuItem && menuItem.getText().startsWith("<html><s>")) {
                    struck.add(menuItem.getText());
                    menuItem.doClick();
                }
            }
            assertThat(panel.chat().id()).isEqualTo(deletedId[0]);
            // Alle Chats löschen fragt „wirklich“ und löscht alles endgültig.
            for (Component item : new ChatSidebar(panel).moreMenu().getComponents()) {
                if (item instanceof javax.swing.JMenuItem menuItem
                        && ChatSidebar.DELETE_ALL.equals(menuItem.getText())) {
                    menuItem.doClick();
                }
            }
            assertThat(panel.chat().isEmpty()).isTrue();
        });
        assertThat(enabled).containsExactly(true, true);
        assertThat(struck).hasSize(1);
        assertThat(asked).containsExactly(ChatPanel.DELETE_ALL_QUESTION);
        assertThat(store.all()).isEmpty();
        assertThat(store.deleted()).isEmpty();
    }

    @Test
    void aChatDeletedInAnEarlierRunIsGoneForGoodAfterTheRestart() throws Exception {
        Path chats = home.resolve("chats");
        ChatNode node = new ChatNode("handbuch", "HB", null);
        ChatRecord record = ChatRecord.fresh(1_000).plus(ChatRecord.Message.user("Frage", 1_000), 1_000);
        // Ein früherer Programmlauf hat den Chat vorläufig gelöscht (Datei mit Endung .deleted).
        ChatStore before = new ChatStore(() -> chats);
        before.save(node, record);
        Path folder = chats.resolve(before.folder(node));
        Files.move(folder.resolve(record.id() + ".json"), folder.resolve(record.id() + ".json.deleted"));
        // Dieser Programmlauf sieht den Ordner zum ersten Mal: Was dort gelöscht liegt, geht endgültig.
        assertThat(new ChatStore(() -> chats).deleted()).isEmpty();
        assertThat(folder.resolve(record.id() + ".json.deleted")).doesNotExist();
        // Was in diesem Lauf gelöscht wird, bleibt bis zum nächsten Start wiederherstellbar.
        ChatStore store = new ChatStore(() -> chats);
        store.save(node, record);
        store.trash(store.folder(node), record.id());
        assertThat(store.list(node)).isEmpty();
        assertThat(store.deleted()).extracting(entry -> entry.record().id()).containsExactly(record.id());
        assertThat(store.restore(store.folder(node), record.id())).isNotNull();
        assertThat(store.list(node)).extracting(ChatRecord::id).containsExactly(record.id());
    }

    @Test
    void theSwitchesComeBackAsTheyWereClickedLast() throws Exception {
        // Angelo 27.11.2026: Schreiben und interne Suche bleiben über einen Neustart so, wie zuletzt geklickt.
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        boolean[] on = new boolean[4];
        try {
            SwingUtilities.invokeAndWait(() -> {
                ChatPanel first = new ChatPanel(context);
                first.writing(true);
                on[0] = new ChatPanel(context).writingOn();
                clickAccessible(first, ChatPanel.WRITE_LABEL);
                clickAccessible(first, ChatPanel.APP_SEARCH_LABEL);
                ChatPanel restarted = new ChatPanel(context);
                on[1] = restarted.writingOn();
                on[2] = restarted.appSearchOn();
                clickAccessible(restarted, ChatPanel.WRITE_LABEL);
                on[3] = new ChatPanel(context).writingOn();
            });
        } finally {
            com.aresstack.spaceharvester.app.ui.AppState.shared().put(ChatPanel.SWITCH_WRITE, (String) null);
            com.aresstack.spaceharvester.app.ui.AppState.shared().put(ChatPanel.SWITCH_APP_SEARCH, (String) null);
        }
        assertThat(on).as("nur Klicks werden gemerkt").containsExactly(false, false, true, true);
    }

    @Test
    void theChosenEffortIsRememberedGloballyAcrossRestarts() throws Exception {
        // Angelo 30.11.2026: Die Denkstufe gilt einmal global (Bedienzustand), nicht je Chat, und überlebt den Neustart.
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        String[] level = new String[3];
        try {
            com.aresstack.spaceharvester.app.ui.AppState.shared().put(ChatPanel.EFFORT_KEY, (String) null);
            SwingUtilities.invokeAndWait(() -> {
                level[0] = new ChatPanel(context).effortLevel();
                new ChatPanel(context).chooseEffort("Hoch");
                level[1] = new ChatPanel(context).effortLevel();
                level[2] = com.aresstack.spaceharvester.app.ui.AppState.shared().get(ChatPanel.EFFORT_KEY);
            });
        } finally {
            com.aresstack.spaceharvester.app.ui.AppState.shared().put(ChatPanel.EFFORT_KEY, (String) null);
        }
        assertThat(level).containsExactly("Mittel", "Hoch", "high");
    }

    /** Klickt den Knopf mit diesem zugänglichen Namen. */
    private static void clickAccessible(java.awt.Container root, String name) {
        javax.swing.AbstractButton button = accessible(root, name);
        assertThat(button).as(name).isNotNull();
        button.doClick();
    }

    private static javax.swing.AbstractButton accessible(java.awt.Component component, String name) {
        if (component instanceof javax.swing.AbstractButton button
                && name.equals(button.getAccessibleContext().getAccessibleName())) {
            return button;
        }
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                javax.swing.AbstractButton found = accessible(child, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    void theInternalSearchSwitchTogglesAndIsOffAtFirst() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        boolean[] on = new boolean[3];
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            on[0] = panel.appSearchOn();
            panel.appSearch(true);
            on[1] = panel.appSearchOn();
            panel.appSearch(false);
            on[2] = panel.appSearchOn();
        });
        assertThat(on).containsExactly(false, true, false);
        assertThat(ChatPanel.appSearchSources(context.settings(), null)).isEmpty();
    }

    @Test
    void aBrowserQuestionInTheTranscriptTakesOnlyTheFirstClickAndTheWebPopupHasAllRows() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        java.util.List<com.aresstack.enterpriseai.astu.approval.ApprovalDecision.Outcome> answers =
                new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            // Die Browser-Rückfrage kommt nur im Whitelist-Modus: kein „Immer verbieten“, dort ist ohnehin alles verboten.
            panel.showApproval("Bestätigung nötig", "example.org möchte geöffnet werden", true, false, answers::add);
            java.util.List<javax.swing.JButton> buttons = new java.util.ArrayList<>();
            collect(panel, buttons);
            buttons.forEach(button -> labels.add(button.getText()));
            buttons.stream().filter(b -> ChatPanel.APPROVE_ALWAYS_TEXT.equals(b.getText())).findFirst()
                    .orElseThrow().doClick();
            buttons.stream().filter(b -> ChatPanel.REJECT_TEXT.equals(b.getText())).findFirst()
                    .orElseThrow().doClick();
        });
        assertThat(labels).containsExactly(ChatPanel.APPROVE_ONCE_TEXT, ChatPanel.APPROVE_ALWAYS_TEXT,
                ChatPanel.REJECT_TEXT);
        assertThat(answers).containsExactly(
                com.aresstack.enterpriseai.astu.approval.ApprovalDecision.Outcome.APPROVED_ALWAYS);
    }

    @Test
    void theAnalysisQuestionHasOnlyIndexAndNotNow() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        java.util.List<com.aresstack.enterpriseai.astu.approval.ApprovalDecision.Outcome> answers =
                new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            panel.showApproval("Analyse fehlt", "Für 4 Seiten gibt es noch keine Analyse", false, false,
                    com.aresstack.spaceharvester.app.chat.AreaAnalysisChatTools.INDEX,
                    com.aresstack.spaceharvester.app.chat.AreaAnalysisChatTools.NOT_NOW, answers::add);
            java.util.List<javax.swing.JButton> buttons = new java.util.ArrayList<>();
            collect(panel, buttons);
            buttons.forEach(button -> labels.add(button.getText()));
            buttons.stream().filter(b -> "Nicht jetzt".equals(b.getText())).findFirst().orElseThrow().doClick();
        });
        assertThat(labels).containsExactly("Indexieren", "Nicht jetzt");
        assertThat(answers).containsExactly(com.aresstack.enterpriseai.astu.approval.ApprovalDecision.Outcome.REJECTED);
    }

    /**
     * Angelo 30.11.2026: Zwischen Frage und Antwort darf keine leere Fläche stehen. Eine beantwortete Rückfrage platzt
     * und ist danach leer; ihre Zeile verschwindet wie im EAC ({@code ChatTranscriptPanel.showApproval}), statt mit
     * ihrer alten Höhe als weißer Block im Verlauf zu bleiben.
     */
    @Test
    void anAnsweredQuestionLeavesNoEmptyRowBehind() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        ChatPanel[] panel = new ChatPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new ChatPanel(context);
            var handle = panel[0].showApproval("Bestätigung nötig", "example.org möchte geöffnet werden", true, false,
                    outcome -> { });
            assertThat(approvalRows(panel[0])).isEqualTo(1);
            handle.close(true, "Erlaubt");
        });
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        int[] rows = new int[1];
        do {
            Thread.sleep(50);
            SwingUtilities.invokeAndWait(() -> rows[0] = approvalRows(panel[0]));
        } while (rows[0] != 0 && System.nanoTime() < until);
        assertThat(rows[0]).as("die geplatzte Rückfrage steht nicht mehr im Verlauf").isZero();
    }

    /**
     * ADR 0058 §3: Die gelbe Blase vor dem Ändern eines fremden Artefakts hat genau „Einmal erlauben“, „Immer
     * erlauben“ und „Abbrechen“; jeder Knopf gibt seine Antwort, die Blase nennt sie danach.
     */
    @Test
    void theWritePermissionQuestionAnswersOnceAlwaysOrNo() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        java.util.List<com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.Permission> answers =
                new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        java.util.List<String> summaries = new java.util.ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            ChatPanel.TurnApprovals approvals = panel.new TurnApprovals(() -> false);
            for (String click : java.util.List.of(ChatPanel.APPROVE_ONCE_TEXT, ChatPanel.APPROVE_ALWAYS_TEXT,
                    ChatPanel.REJECT_TEXT)) {
                approvals.askWritePermission("Bestätigung nötig", "Dieser Chat möchte das Dokument D1 ändern.",
                        answers::add);
                java.util.List<javax.swing.JButton> buttons = new java.util.ArrayList<>();
                collect(panel, buttons);
                labels.add(buttons.stream().map(javax.swing.JButton::getText).toList().toString());
                buttons.stream().filter(b -> click.equals(b.getText())).findFirst().orElseThrow().doClick();
                summaries.add(lastBubble(panel).getResultSummary());
            }
        });
        String three = java.util.List.of(ChatPanel.APPROVE_ONCE_TEXT, ChatPanel.APPROVE_ALWAYS_TEXT,
                ChatPanel.REJECT_TEXT).toString();
        assertThat(labels).containsExactly(three, three, three);
        assertThat(answers).containsExactly(
                com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.Permission.ONCE,
                com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.Permission.ALWAYS,
                com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.Permission.NO);
        assertThat(summaries).containsExactly(ChatPanel.APPROVE_ONCE_TEXT, ChatPanel.APPROVE_ALWAYS_TEXT,
                ChatPanel.REJECT_TEXT);
    }

    /** ADR 0058 §3: Stopp oder Chatwechsel beenden eine offene Schreibfrage ohne Antwort, danach fragt nichts mehr. */
    @Test
    void stoppingEndsAnOpenWritePermissionQuestionWithoutAnAnswer() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        java.util.List<com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools.Permission> answers =
                new java.util.ArrayList<>();
        String[] summary = new String[1];
        int[] buttonsAfter = new int[1];
        int[] rowsAfterLate = new int[1];
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            ChatPanel.TurnApprovals approvals = panel.new TurnApprovals(() -> false);
            approvals.askWritePermission("Bestätigung nötig", "Dieser Chat möchte das Dokument D1 ändern.",
                    answers::add);
            approvals.end();
            summary[0] = lastBubble(panel).getResultSummary();
            java.util.List<javax.swing.JButton> buttons = new java.util.ArrayList<>();
            collect(panel, buttons);
            buttonsAfter[0] = buttons.size();
            int rowsBefore = approvalRows(panel);
            approvals.askWritePermission("Bestätigung nötig", "Noch eine Frage nach dem Stopp", answers::add);
            rowsAfterLate[0] = approvalRows(panel) - rowsBefore;
        });
        assertThat(answers).as("ohne Klick keine Antwort, nach dem Stopp keine neue Frage").containsExactly(null, null);
        assertThat(summary[0]).isEqualTo(ChatPanel.CONSENT_ENDED).isEqualTo("abgebrochen, nicht ausgeführt");
        assertThat(buttonsAfter[0]).as("die Knöpfe der beendeten Frage sind weg").isZero();
        assertThat(rowsAfterLate[0]).as("keine neue Blase nach dem Stopp").isZero();
    }

    /**
     * Angelo 04.12.2026: Vor jedem Löschen eine rote Blase mit „Löschen“ als rotem Knopf und „Abbrechen“; ohne
     * „Immer“. Stopp beendet auch sie ohne Antwort.
     */
    @Test
    void theDeletionQuestionHasARedDeleteButtonAndEndsOnStop() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        java.util.List<Boolean> answers = new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        java.awt.Color[] accent = new java.awt.Color[1];
        boolean[] primary = new boolean[1];
        String[] summaries = new String[2];
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            ChatPanel.TurnApprovals approvals = panel.new TurnApprovals(() -> false);
            approvals.confirmDeletion("Löschen bestätigen", "Soll das Dokument D3 gelöscht werden?", answers::add);
            java.util.List<javax.swing.JButton> buttons = new java.util.ArrayList<>();
            collect(panel, buttons);
            buttons.forEach(button -> labels.add(button.getText()));
            var delete = (com.aresstack.enterpriseai.ui.comic.control.ComposerButton) buttons.get(0);
            accent[0] = delete.getAccent();
            primary[0] = delete.isPrimary();
            delete.doClick();
            summaries[0] = lastBubble(panel).getResultSummary();
            approvals.confirmDeletion("Löschen bestätigen", "Soll das Dokument D4 gelöscht werden?", answers::add);
            approvals.end();
            summaries[1] = lastBubble(panel).getResultSummary();
        });
        assertThat(labels).containsExactly(ChatPanel.DELETE_APPROVE, ChatPanel.DELETE_REJECT)
                .containsExactly("Löschen", "Abbrechen");
        assertThat(primary[0]).as("gefüllte Platte").isTrue();
        assertThat(accent[0]).isEqualTo(com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette.DANGER_RED);
        assertThat(answers).containsExactly(true, null);
        assertThat(summaries).containsExactly(ChatPanel.DELETE_APPROVE, ChatPanel.CONSENT_ENDED);
    }

    private static com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel lastBubble(ChatPanel panel) {
        java.util.List<com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel> bubbles =
                new java.util.ArrayList<>();
        collect(panel, com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel.class, bubbles);
        return bubbles.get(bubbles.size() - 1);
    }

    private static int approvalRows(ChatPanel panel) {
        return (int) panel.transcriptRows().stream().filter(row -> "transcript.approval".equals(row.getName())).count();
    }

    private static void collect(java.awt.Container container, java.util.List<javax.swing.JButton> into) {
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof javax.swing.JButton button && button.getText() != null
                    && "transcript.approval".equals(nameOfApprovalRow(button))) {
                into.add(button);
            }
            if (child instanceof java.awt.Container inner) {
                collect(inner, into);
            }
        }
    }

    private static String nameOfApprovalRow(java.awt.Component component) {
        for (java.awt.Container parent = component.getParent(); parent != null; parent = parent.getParent()) {
            if ("transcript.approval".equals(parent.getName())) {
                return parent.getName();
            }
        }
        return null;
    }

    @Test
    void aFolderGivesTheChatItsSubfoldersOnlyWithSubpagesAndOnlyFavoritesOfTheResolvedCollection() {
        com.aresstack.spaceharvester.app.ui.Favorites favorites =
                new com.aresstack.spaceharvester.app.ui.Favorites(() -> home.resolve("favorites.json"));
        String top = favorites.createFolder("Betrieb", null);
        String sub = favorites.createFolder("Nachtlauf", top);
        String deeper = favorites.createFolder("Spool", sub);
        String other = favorites.createFolder("Anderes", null);
        var seite = new com.aresstack.spaceharvester.app.ui.Favorites.Favorite("wiki", "DEV", "42", "Seite",
                java.util.List.of(), java.util.List.of());
        var space = com.aresstack.spaceharvester.app.ui.Favorites.Favorite.space("wiki", "OPS", "Betrieb", "Wiki");
        var spaeter = new com.aresstack.spaceharvester.app.ui.Favorites.Favorite("wiki", "DEV", "77", "Später",
                java.util.List.of(), java.util.List.of());
        favorites.toggle(seite, top);
        favorites.toggle(space, sub);
        var roots = favorites.favoritesIn(top, true).stream()
                .map(com.aresstack.spaceharvester.app.ui.Favorites.Favorite::root).toList();
        // Nach dem Senden dazugekommen: steht nicht in der aufgelösten Sammlung, also nicht im Bereich.
        favorites.toggle(spaeter, top);

        var with = ChatPanel.collectionNodes(favorites, new Selection.Collection(top, "Betrieb", roots, true));
        var without = ChatPanel.collectionNodes(favorites, new Selection.Collection(top, "Betrieb", roots, false));

        assertThat(with.content(null).folders()).extracting(
                com.aresstack.spaceharvester.app.chat.CollectionNodes.Folder::id).containsExactly(sub);
        assertThat(with.content(null).roots()).containsExactly(seite.root());
        assertThat(with.content(sub).roots()).containsExactly(space.root());
        assertThat(with.content(deeper)).as("auch tiefer").isNotNull();
        assertThat(with.content(other)).as("ein Ordner außerhalb").isNull();
        assertThat(without.content(null).folders()).isEmpty();
        assertThat(without.content(sub)).as("ohne Unterordner kein Zugriff").isNull();
        assertThat(ChatPanel.scopeKey(ChatNode.collection(top), false))
                .isNotEqualTo(ChatPanel.scopeKey(ChatNode.collection(other), false))
                .isNotEqualTo(ChatPanel.scopeKey(ChatNode.ALL, false));
    }

    @Test
    void aFolderIsTheAreaAndAChangedFolderCountsFromTheNextQuestion() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("datenhaus.md"), "# Datenhaus\n\nText.\n");
        Files.writeString(files.resolve("nachtlauf.md"), "# Nachtlauf\n\nText.\n");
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
        var workspace = context.runtime().workspace();
        String space = workspace.spaces("handbuch").get(0).key();
        workspace.startSync("handbuch", space,
                com.aresstack.spaceharvester.application.sync.SyncMode.FULL);
        var whole = com.aresstack.spaceharvester.application.holdings.Selection.of(
                com.aresstack.spaceharvester.application.holdings.Selection.Root.space("handbuch", space));
        java.util.List<String> pageIds = new java.util.ArrayList<>();
        for (int i = 0; i < 300 && pageIds.size() < 2; i++) {
            pageIds.clear();
            workspace.resolveSelection(whole).pages().asMap().getOrDefault("handbuch", java.util.Set.of())
                    .forEach(pageIds::add);
            Thread.sleep(100);
        }
        assertThat(pageIds).hasSize(2);
        java.util.Collections.sort(pageIds);
        var first = com.aresstack.spaceharvester.application.holdings.Selection.Root.subtree("handbuch", space,
                pageIds.get(0));
        var second = com.aresstack.spaceharvester.application.holdings.Selection.Root.subtree("handbuch", space,
                pageIds.get(1));
        var gone = com.aresstack.spaceharvester.application.holdings.Selection.Root.subtree("handbuch", space,
                "gibt-es-nicht.md");
        ChatPanel[] panel = new ChatPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new ChatPanel(context);
            panel[0].selection(new Selection.Collection("f-1", "Betrieb", java.util.List.of(first, second, gone),
                    true));
        });
        awaitResolved(panel[0], 2);
        String[] line = new String[1];
        SwingUtilities.invokeAndWait(() -> line[0] = panel[0].knowledge());
        assertThat(line[0]).startsWith("Wissen: Ordner Betrieb samt Unterordnern · 2 Seiten")
                .contains("1 Favorit nicht verfügbar");

        // Ein Favorit wird entfernt: Die neue Sammlung ist eine andere Auswahl, die nächste Frage kennt die Seite nicht.
        SwingUtilities.invokeAndWait(() -> panel[0].selection(new Selection.Collection("f-1", "Betrieb",
                java.util.List.of(first), true)));
        awaitResolved(panel[0], 1);
        SwingUtilities.invokeAndWait(() -> {
            assertThat(panel[0].resolved().contains("handbuch", pageIds.get(1))).isFalse();
            assertThat(panel[0].resolved().contains("handbuch", pageIds.get(0))).isTrue();
        });
    }

    /** Wartet, bis der Chat die Auswahl mit {@code pages} Seiten aufgelöst hat. */
    private static void awaitResolved(ChatPanel panel, int pages) throws Exception {
        int[] seen = {-1};
        for (int i = 0; i < 300 && seen[0] != pages; i++) {
            SwingUtilities.invokeAndWait(() -> seen[0] = panel.resolved() == null ? -1
                    : panel.resolved().counts().pages());
            Thread.sleep(50);
        }
        assertThat(seen[0]).isEqualTo(pages);
    }

    @Test
    void theThoughtBubbleNamesOnlyTheAreaNeverTheHintsOfTheStatusLine() {
        // Angelo 30.11.2026: Ohne Auswahl stand „Keine Wissensquelle gewählt: Der Chat nutzt nur Websuche …“ in der
        // Blase, obwohl die Websuche aus war; Hinweise sind keine Tätigkeit.
        assertThat(ChatPanel.bubbleKnowledge(null, null)).isEmpty();
        assertThat(ChatPanel.NO_SELECTION).doesNotContain("Websuche").doesNotContain("interne Suche");
        Selection source = new Selection.Node("wiki", null, null, "Beta");
        assertThat(ChatPanel.bubbleKnowledge(source, new HoldingCounts(2010, 176, 8, 0)))
                .isEqualTo("Wissen: Beta · alle Spaces · 2010 Seiten · 1826 davon nicht geladen")
                .doesNotContain(ChatPanel.NOT_ALLOWED);
        assertThat(ChatPanel.notLoadedAnchor(ChatPanel.bubbleKnowledge(source, new HoldingCounts(2010, 176, 8, 0))))
                .isEqualTo("1826 davon nicht geladen");
        KnowledgeCard card = new KnowledgeCard(true, (title, body) -> null);
        card.knowledge(ChatPanel.bubbleKnowledge(null, null));
        card.step("Interne Suche nach ‚Spool‘");
        assertThat(card.body()).isEqualTo("Interne Suche nach ‚Spool‘");
    }

    @Test
    void theKnowledgeLineNamesTheSelectionItsPagesAndWhatIsMissing() {
        assertThat(ChatPanel.knowledgeText(null, null, true, true, 0)).isEqualTo(ChatPanel.NO_SELECTION);
        Selection page = new Selection.Node("wiki", "DEV", "42", "Handbuch");
        assertThat(ChatPanel.knowledgeText(page, new HoldingCounts(120, 120, 0, 0), true, true, 0))
                .isEqualTo("Wissen: Handbuch samt Unterseiten · 120 Seiten");
        assertThat(ChatPanel.knowledgeText(page, new HoldingCounts(120, 80, 0, 0), true, true, 0))
                .isEqualTo("Wissen: Handbuch samt Unterseiten · 120 Seiten · 40 davon nicht geladen");
        assertThat(ChatPanel.knowledgeText(page, new HoldingCounts(1, 1, 0, 0), true, true, 0))
                .isEqualTo("Wissen: Handbuch samt Unterseiten · 1 Seite");
        Selection space = new Selection.Node("wiki", "DEV", null, "Entwicklung");
        assertThat(ChatPanel.knowledgeText(space, HoldingCounts.ZERO, true, true, 0))
                .isEqualTo("Wissen: Space Entwicklung · " + ChatPanel.NOT_LOADED);
        assertThat(ChatPanel.knowledgeText(page, new HoldingCounts(3, 3, 0, 0), false, true, 0))
                .isEqualTo("Wissen: Handbuch samt Unterseiten · 3 Seiten · " + ExportPanel.INCOMPLETE);
        assertThat(ChatPanel.knowledgeText(space, null, true, true, 0))
                .isEqualTo("Wissen: Space Entwicklung · " + ChatPanel.NOT_LOADED);
        Selection source = new Selection.Node("wiki", null, null, "Beta");
        // Der Chat ist die Ausnahme der KI-Freigabe (Angelo, 13.11.2026): genannt, nicht gesperrt.
        assertThat(ChatPanel.knowledgeText(source, new HoldingCounts(2010, 176, 8, 0), true, false, 0))
                .isEqualTo("Wissen: Beta · alle Spaces · 2010 Seiten · 1826 davon nicht geladen · "
                        + ChatPanel.NOT_ALLOWED);
        // Die globale Auswahl (Überschrift „Wissensquellen“, Angelo 16.11.2026).
        assertThat(Selection.ALL.global()).isTrue();
        assertThat(ChatPanel.knowledgeText(Selection.ALL, new HoldingCounts(10, 10, 0, 0), true, true, 0))
                .isEqualTo("Wissen: alle Wissensquellen · 10 Seiten");
        // Ein Favoriten-Ordner (ADR 0034 §5): Ordnername und Seitenzahl, veraltete Favoriten nur gezählt.
        Selection folder = new Selection.Collection("f-1", "Betrieb", java.util.List.of(
                com.aresstack.spaceharvester.application.holdings.Selection.Root.subtree("wiki", "DEV", "42")), true);
        assertThat(ChatPanel.knowledgeText(folder, new HoldingCounts(4, 4, 0, 0), true, true, 2))
                .isEqualTo("Wissen: Ordner Betrieb samt Unterordnern · 4 Seiten · 2 Favoriten nicht verfügbar");
        assertThat(ChatPanel.knowledgeText(new Selection.Collection("f-1", "Betrieb", java.util.List.of(), false),
                HoldingCounts.ZERO, true, true, 1))
                .isEqualTo("Wissen: Ordner Betrieb · " + ChatPanel.NOT_LOADED + " · 1 Favorit nicht verfügbar");
        assertThat(ChatPanel.allowed(null, null, folder)).as("Quelle des Favoriten nicht freigegeben").isFalse();
    }

    private static <T> void collect(java.awt.Container container, Class<T> type, java.util.List<T> found) {
        for (java.awt.Component child : container.getComponents()) {
            if (type.isInstance(child)) {
                found.add(type.cast(child));
            }
            if (child instanceof java.awt.Container nested) {
                collect(nested, type, found);
            }
        }
    }

    private static long labelsWithTooltip(java.awt.Container container, String tooltip) {
        java.util.List<javax.swing.JLabel> labels = new java.util.ArrayList<>();
        collect(container, javax.swing.JLabel.class, labels);
        return labels.stream().filter(label -> tooltip.equals(label.getToolTipText())).count();
    }

    /** Bildanhang (Angelo 27.11.2026): Das Vision-Modell liest das Bild, sein Text steht unter „--- Anhang: …“. */
    @Test
    void quotesGoAheadOfTheQuestionAsMarkdownQuotes() {
        assertThat(ChatPanel.withQuotes("Warum?", List.of())).isEqualTo("Warum?");
        assertThat(ChatPanel.withQuotes("Was heißt das?", List.of("Der Nachtlauf\n\nbricht ab", "Team 10")))
                .isEqualTo("> Der Nachtlauf\n>\n> bricht ab\n\n> Team 10\n\nWas heißt das?");
    }

    @Test
    void markedPassagesAreCollectedAsQuoteChips() throws Exception {
        List<String> seen = new ArrayList<>();
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            panel.quote("  Der Nachtlauf bricht ab  ");
            panel.quote("Team 10 ist zuständig");
            panel.quote("Der Nachtlauf bricht ab"); // derselbe Ausschnitt nur einmal
            // Aus einem Artefakt mit Bezug (ADR 0045 §7): erste Zeile des Zitats.
            panel.quote("Humus.", "Dokument D1 \u201EGartenfibel\u201C, Abschnitt a2");
            seen.addAll(panel.quotes());
        });
        assertThat(seen).containsExactly("Der Nachtlauf bricht ab", "Team 10 ist zuständig",
                "(Bezug: Dokument D1 \u201EGartenfibel\u201C, Abschnitt a2)\nHumus.");
        assertThat(ChatPanel.withQuotes("Kürzer, bitte.", List.of(seen.get(2))))
                .isEqualTo("> (Bezug: Dokument D1 \u201EGartenfibel\u201C, Abschnitt a2)\n> Humus.\n\nKürzer, bitte.");
    }

    /** Dateianhänge sehen aus wie die Zitat-Pillen (Angelo 30.11.2026): dieselbe Komponente, ✕ entfernt. */
    @Test
    void fileAttachmentsUseTheQuotePill() throws Exception {
        Path notes = Files.writeString(home.resolve("notiz.txt"), "Termin Freitag");
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        List<java.awt.Component> found = new ArrayList<>();
        List<Integer> after = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            panel.attach(notes);
            collectNamed(panel, "chat.attachmentChip", found);
            ((com.aresstack.spaceharvester.app.ui.controls.QuoteChip) found.get(0)).removeButton().doClick();
            List<java.awt.Component> left = new ArrayList<>();
            collectNamed(panel, "chat.attachmentChip", left);
            after.add(left.size());
        });
        assertThat(found).singleElement().isInstanceOf(com.aresstack.spaceharvester.app.ui.controls.QuoteChip.class);
        assertThat(after).containsExactly(0);
    }

    /**
     * Angelo 02.12.2026: Knoten aus dem Quellenbaum in den Chat ziehen. Derselbe Empfang wie für Dateien nimmt die
     * Verweise an (vor dem Text, den der Baum zusätzlich liefert); sie erscheinen als Anhang-Pille mit eigenem Namen,
     * derselbe Knoten nur einmal, ✕ entfernt.
     */
    @Test
    void treeNodesDropInAsReferencePills() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        ChatRecord.Reference page = new ChatRecord.Reference("Betriebshandbuch", "wiki", "OPS", "42");
        ChatRecord.Reference space = new ChatRecord.Reference("Operations", "wiki", "OPS", null);
        java.awt.datatransfer.Transferable dragged = new java.awt.datatransfer.Transferable() {
            @Override
            public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
                return new java.awt.datatransfer.DataFlavor[]{ChatPanel.REFERENCES,
                        java.awt.datatransfer.DataFlavor.stringFlavor};
            }

            @Override
            public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor flavor) {
                return List.of(getTransferDataFlavors()).contains(flavor);
            }

            @Override
            public Object getTransferData(java.awt.datatransfer.DataFlavor flavor) {
                return ChatPanel.REFERENCES.equals(flavor) ? new ChatPanel.References(List.of(page, space))
                        : "Betriebshandbuch\nOperations";
            }
        };
        List<Object> seen = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            javax.swing.TransferHandler.TransferSupport drop = new javax.swing.TransferHandler.TransferSupport(panel,
                    dragged);
            seen.add(panel.getTransferHandler().canImport(drop));
            seen.add(panel.getTransferHandler().importData(drop));
            panel.reference(page); // derselbe Knoten nur einmal
            seen.add(panel.references());
            List<java.awt.Component> found = new ArrayList<>();
            collectNamed(panel, "chat.referenceChip", found);
            seen.add(found.size());
            ((com.aresstack.spaceharvester.app.ui.controls.QuoteChip) found.get(0)).removeButton().doClick();
            seen.add(panel.references());
        });
        assertThat(seen).containsExactly(true, true, List.of(page, space), 2, List.of(space));
    }

    /**
     * Angelo 03.12.2026: Elemente aus den Bäumen des Command Deck (E-Akte, Dateien, FTP, NDV) kommen über denselben
     * Empfang als virtuelle Dateianhänge an: eine Anhang-Pille mit ihrem Namen, dasselbe Element nur einmal; sie laufen
     * als Anhang mit, obwohl es keine Datei gibt.
     */
    @Test
    void deckItemsDropInAsVirtualAttachments() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        com.aresstack.spaceharvester.app.chat.VirtualAttachments.Item letter =
                new com.aresstack.spaceharvester.app.chat.VirtualAttachments.Item("Bescheid.pdf", "E-Akte",
                        "/akte/Bescheid.pdf", () -> "Frist 31.12.");
        com.aresstack.spaceharvester.app.chat.VirtualAttachments.Item member =
                new com.aresstack.spaceharvester.app.chat.VirtualAttachments.Item("PGM01.cbl", "FTP",
                        "'HLQ.SRC(PGM01)'", () -> "IDENTIFICATION DIVISION.");
        java.awt.datatransfer.Transferable dragged = new java.awt.datatransfer.Transferable() {
            @Override
            public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
                return new java.awt.datatransfer.DataFlavor[]{
                        com.aresstack.spaceharvester.app.chat.VirtualAttachments.FLAVOR,
                        java.awt.datatransfer.DataFlavor.stringFlavor};
            }

            @Override
            public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor flavor) {
                return List.of(getTransferDataFlavors()).contains(flavor);
            }

            @Override
            public Object getTransferData(java.awt.datatransfer.DataFlavor flavor) {
                return com.aresstack.spaceharvester.app.chat.VirtualAttachments.FLAVOR.equals(flavor)
                        ? new com.aresstack.spaceharvester.app.chat.VirtualAttachments.Drop(List.of(letter, member))
                        : "Bescheid.pdf\nPGM01.cbl";
            }
        };
        List<Object> seen = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            javax.swing.TransferHandler.TransferSupport drop = new javax.swing.TransferHandler.TransferSupport(panel,
                    dragged);
            seen.add(panel.getTransferHandler().canImport(drop));
            seen.add(panel.getTransferHandler().importData(drop));
            panel.attach(letter); // dasselbe Element nur einmal
            seen.add(panel.attachments().stream().map(file -> file.getFileName().toString()).toList());
            seen.add(panel.attachments().stream()
                    .allMatch(com.aresstack.spaceharvester.app.chat.VirtualAttachments::isVirtual));
            List<java.awt.Component> found = new ArrayList<>();
            collectNamed(panel, "chat.attachmentChip", found);
            seen.add(found.size());
        });
        assertThat(seen).containsExactly(true, true, List.of("Bescheid.pdf", "PGM01.cbl"), true, 2);
    }

    /**
     * Angelo 04.12.2026: Artefakte aus der Leiste in den Chat ziehen. Sie werden dieselbe Kettenglied-Pille wie Knoten
     * des Quellenbaums, im Tooltip Art und Kennung; dasselbe Artefakt nur einmal, auch bei gleichem Titel zwei Pillen.
     */
    @Test
    void artifactsDropInAsReferencePills() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        ChatRecord.ArtifactReference first = new ChatRecord.ArtifactReference("D2", false, "Fibel");
        ChatRecord.ArtifactReference second = new ChatRecord.ArtifactReference("D5", false, "Fibel");
        java.awt.datatransfer.Transferable dragged = new java.awt.datatransfer.Transferable() {
            @Override
            public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
                return new java.awt.datatransfer.DataFlavor[]{ChatPanel.ARTIFACTS};
            }

            @Override
            public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor flavor) {
                return ChatPanel.ARTIFACTS.equals(flavor);
            }

            @Override
            public Object getTransferData(java.awt.datatransfer.DataFlavor flavor) {
                return new ChatPanel.Artifacts(List.of(first, second));
            }
        };
        List<Object> seen = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            javax.swing.TransferHandler.TransferSupport drop = new javax.swing.TransferHandler.TransferSupport(panel,
                    dragged);
            seen.add(panel.getTransferHandler().canImport(drop));
            seen.add(panel.getTransferHandler().importData(drop));
            panel.reference(first);
            seen.add(panel.artifactReferences());
            List<java.awt.Component> found = new ArrayList<>();
            collectNamed(panel, "chat.referenceChip", found);
            seen.add(found.size());
        });
        assertThat(seen).containsExactly(true, true, List.of(first, second), 2);
        assertThat(com.aresstack.spaceharvester.app.chat.ChatTurn.withArtifactMarks("Leg sie zusammen.",
                List.of(first, second))).isEqualTo("Leg sie zusammen.\n\n(Verweis: Dokument D2 \u201EFibel\u201C)"
                + "\n(Verweis: Dokument D5 \u201EFibel\u201C)");
    }

    private static void collectNamed(java.awt.Container root, String name, List<java.awt.Component> into) {
        for (java.awt.Component child : root.getComponents()) {
            if (name.equals(child.getName())) {
                into.add(child);
            }
            if (child instanceof java.awt.Container container) {
                collectNamed(container, name, into);
            }
        }
    }

    /** Angelo 30.11.2026: Ein Anhang geht nur mit seinem Namen in die Frage, nie mit seinem Inhalt. */
    @Test
    void attachmentsGoOnlyByNameIntoTheQuestion() throws Exception {
        Path notes = Files.writeString(home.resolve("notiz.txt"), "Termin Freitag");

        String asked = com.aresstack.spaceharvester.app.chat.AttachmentChatTools.withMarks("Was steht da?",
                List.of(notes));

        assertThat(asked).isEqualTo("Was steht da?\n\n(Anhang: notiz.txt)").doesNotContain("Termin Freitag");
    }

    @Test
    void imageAttachmentsAreReadByTheVisionModel() throws Exception {
        Path png = home.resolve("tafel.png");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB),
                "png", png.toFile());
        List<String> questions = new ArrayList<>();

        String read = ChatPanel.imageText(png, 10_000, "Was steht auf der Tafel?",
                new ChatPanel.AttachmentImageReading("gemma4:12b", (bytes, type, instruction) -> {
                    questions.add(instruction);
                    return "Sprint-Ziele: Login fertig";
                }), null);

        assertThat(read).isEqualTo("(Bildinhalt, abgelesen vom Vision-Modell gemma4:12b)\nSprint-Ziele: Login fertig");
        assertThat(questions).singleElement().asString().endsWith("Was steht auf der Tafel?");
    }

    /** Ohne Vision-Modell sagt der Anhang, wo es eingestellt wird, statt „nicht als Text lesbar“. */
    @Test
    void withoutVisionModelTheAttachmentSaysWhereToSetIt() throws Exception {
        Path png = home.resolve("tafel.png");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB),
                "png", png.toFile());

        String read = ChatPanel.imageText(png, 10_000, "?",
                new ChatPanel.AttachmentImageReading(null, (bytes, type, instruction) -> {
                    throw new AssertionError("ohne Modell geht nichts hinaus");
                }), null);

        assertThat(read).isEqualTo(ChatPanel.NO_VISION_MODEL);
    }

    /** Antwortet das Vision-Modell nicht, steht der Grund im Anhang. */
    @Test
    void aFailingVisionModelIsNamedWithItsReason() throws Exception {
        Path png = home.resolve("tafel.png");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB),
                "png", png.toFile());

        String read = ChatPanel.imageText(png, 10_000, "?",
                new ChatPanel.AttachmentImageReading("gemma", (bytes, type, instruction) -> {
                    throw new IllegalStateException("Zeitüberschreitung");
                }), null);

        assertThat(read).isEqualTo("(Bild: Das Vision-Modell gemma hat nicht geantwortet: Zeitüberschreitung)");
    }

    /** Angelo 27.11.2026: Das Bild wird schon beim Anhängen gelesen; liest das Modell es, wird nur darauf gewartet. */
    @Test
    void anImageReadWhenAttachedIsNotReadAgainWhenSent() throws Exception {
        Path png = home.resolve("tafel.png");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB),
                "png", png.toFile());
        List<String> instructions = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.CompletableFuture<String> early = ChatPanel.readImageEarly(png,
                new ChatPanel.AttachmentImageReading("gemma4:12b", (bytes, type, instruction) -> {
                    instructions.add(instruction);
                    return "Sprint-Ziele: Login fertig";
                }), Runnable::run);

        String read = ChatPanel.imageText(png, 10_000, "Was steht da?",
                new ChatPanel.AttachmentImageReading("gemma4:12b", (bytes, type, instruction) -> {
                    throw new AssertionError("nicht noch einmal lesen");
                }), early);

        assertThat(read).endsWith("(Bildinhalt, abgelesen vom Vision-Modell gemma4:12b)\nSprint-Ziele: Login fertig");
        // Beim Anhängen steht die Frage noch nicht fest: das Modell liest mit der allgemeinen Anweisung.
        assertThat(instructions).containsExactly(com.aresstack.spaceharvester.app.chat.AttachmentImages.PROMPT);
    }

    /**
     * Angelo 30.11. und 01.12.2026: Die aktuelle Seite steht als gestrichelte Pille mit kleinem Schieberegler ganz
     * links über der Eingabe, ohne gemerkten Wert an. Aus schrumpft sie auf den Regler, bleibt aber stehen; der Regler
     * schaltet „Aktuelle Seite mitsenden“ und merkt es sich.
     */
    @Test
    void theCurrentPageShowsAsDashedPillWithASliderOnTheFarLeft() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        List<Object> seen = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            seen.add(panel.sendingPageOn());
            panel.reading(ExportPanel.Selection.of("src", "SP", "42", "Betriebshandbuch"));
            panel.readingFront(true);
            com.aresstack.spaceharvester.app.ui.controls.PagePill pill = pagePill(panel);
            seen.add(pill.getParent().getComponent(0) == pill);
            seen.add(SwingUtilities.isDescendingFrom(pill, panel.composerSurface()));
            seen.add(pill.full());
            seen.add(pageTitle(pill));
            pill.slider().doClick();
            seen.add(panel.sendingPageOn());
            seen.add(pill.isShowing() || pill.getParent() != null);
            seen.add(pill.full());
            pill.slider().doClick();
            seen.add(panel.sendingPageOn());
        });
        assertThat(seen).containsExactly(true, true, false, true, "Betriebshandbuch", false, true, false, true);
    }

    /**
     * Angelo 01.12.2026: Anhänge stehen über der Eingabefläche rechts neben der Seiten-Pille, nicht darin; mit einem
     * Anhang verschwinden die Vorschläge, ohne ihn kommen sie wieder. Die Seiten-Pille bleibt immer stehen.
     */
    @Test
    void attachmentsSitAboveTheComposerAndHideTheSuggestions() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        Path notes = Files.writeString(home.resolve("notiz.txt"), "Termin Freitag");
        List<Boolean> shown = new ArrayList<>();
        List<Boolean> inside = new ArrayList<>();
        List<Boolean> pill = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            panel.selection(new Selection.Node("handbuch", "HB", null, "Handbuch"));
            shown.add(panel.quickActionsShown());
            panel.attach(notes);
            shown.add(panel.quickActionsShown());
            pill.add(pagePill(panel).isVisible());
            List<java.awt.Component> found = new ArrayList<>();
            collectNamed(panel, "chat.attachmentChip", found);
            for (java.awt.Component chip : found) {
                inside.add(SwingUtilities.isDescendingFrom(chip, panel.composerSurface()));
                ((com.aresstack.spaceharvester.app.ui.controls.QuoteChip) chip).removeButton().doClick();
            }
            shown.add(panel.quickActionsShown());
        });
        assertThat(inside).containsExactly(false);
        assertThat(shown).containsExactly(true, false, true);
        assertThat(pill).containsExactly(true);
    }

    /** Angelo 01.12.2026: Auch im Command Deck steht die offene Datei in der gestrichelten Seiten-Pille. */
    @Test
    void theOpenFileOfAPerspectiveShowsAsDashedPill() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, "space-harvester-app:\n  data-directory: %s\n".formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        List<Object> shown = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ChatPanel panel = new ChatPanel(context);
            panel.sendingPage(true);
            panel.toolScope(() -> new ChatPanel.ToolScope("Command Deck › Dateien", "command-deck/files", null,
                    "mit Ansicht", "ohne Ansicht"), () -> new ChatPanel.ToolHints("Hinweis", List.of(), "bericht.pdf"));
            com.aresstack.spaceharvester.app.ui.controls.PagePill pill = pagePill(panel);
            shown.add(pageTitle(pill));
            panel.sendingPage(false);
            shown.add(pill.full());
        });
        assertThat(shown).containsExactly("bericht.pdf", false);
        ChatPanel.ToolScope scope = new ChatPanel.ToolScope("a", "k", null, "mit Ansicht", "ohne Ansicht");
        assertThat(scope.system(true)).isEqualTo("mit Ansicht");
        assertThat(scope.system(false)).isEqualTo("ohne Ansicht");
    }

    private static com.aresstack.spaceharvester.app.ui.controls.PagePill pagePill(java.awt.Container panel) {
        List<java.awt.Component> found = new ArrayList<>();
        collectNamed(panel, "chat.pageChip", found);
        assertThat(found).hasSize(1);
        return (com.aresstack.spaceharvester.app.ui.controls.PagePill) found.get(0);
    }

    private static String pageTitle(java.awt.Container pill) {
        List<java.awt.Component> found = new ArrayList<>();
        collectNamed(pill, "chat.pageChip.title", found);
        return ((javax.swing.JLabel) found.get(0)).getText();
    }

    @Test
    void enterDoesNotStopARunningAnswer() {
        assertThat(ChatPanel.enterSends(false)).isTrue();
        assertThat(ChatPanel.enterSends(true)).isFalse();
    }

    @Test
    void modelChoicesListServiceTextModelsWithCurrentFirst() {
        List<com.aresstack.spaceharvester.ai.AiModel> loaded = List.of(
                new com.aresstack.spaceharvester.ai.AiModel("openai/gpt-oss-120b", null,
                        java.util.Set.of(com.aresstack.spaceharvester.ai.AiModel.CHAT)),
                new com.aresstack.spaceharvester.ai.AiModel("qwen3-coder", null,
                        java.util.Set.of(com.aresstack.spaceharvester.ai.AiModel.CHAT)),
                new com.aresstack.spaceharvester.ai.AiModel("bge-m3", null,
                        java.util.Set.of(com.aresstack.spaceharvester.ai.AiModel.EMBEDDING)));

        assertThat(ChatPanel.modelChoices(loaded, "openai/gpt-oss-120b"))
                .contains("openai/gpt-oss-120b", "qwen3-coder")
                .doesNotContain("bge-m3")
                .doesNotHaveDuplicates()
                .startsWith("openai/gpt-oss-120b");
        assertThat(ChatPanel.modelChoices(loaded, "eigenes-modell")).startsWith("eigenes-modell")
                .contains("qwen3-coder");
        assertThat(ChatPanel.modelChoices(null, "openai/gpt-oss-120b")).containsExactly("openai/gpt-oss-120b");
        assertThat(ChatPanel.modelChoices(null, null)).isEmpty();
    }
}
