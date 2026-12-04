package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.chat.ChatStore;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.chat.artifact.GraphicReferences;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Die Karten eines Artefakt-Reiters (ADR 0053 §2): Leseansicht mit Hervorhebung, Rückgängig und Bearbeiten, Anhänge,
 * Info und Löschen nach Rückfrage. Gelesen und geschrieben wird im Projekt des Artefakts.
 */
class ArtifactPageTest {

    @TempDir
    Path home;

    private ChatArtifactStore store() {
        ChatArtifactStore store = new ChatArtifactStore(new ChatStore(() -> home.resolve("chats")));
        store.projects(id -> home.resolve("projekte").resolve(id).resolve("artefakte"));
        return store;
    }

    @Test
    void theReadingViewHighlightsTheLastChangeAndUndoAndEditingWriteIntoTheProject() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        store.createDocument(null, chat, "Gartenfibel", "# Gartenfibel\n\n## Boden\n\nHumus.", ChatArtifact.Origin.AI);
        ArtifactPage[] page = new ArtifactPage[1];
        List<String> status = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            page[0] = new ArtifactPage(store, status::add, () -> null);
            page[0].show("garten", "d1");
        });
        assertThat(page[0].shows("garten", "D1")).isTrue();
        assertThat(page[0].shows("umzug", "D1")).as("ein anderes Projekt").isFalse();
        assertThat(page[0].view().sectionOrder()).containsExactly("a1", "a2");
        // Markieren und zitieren (ADR 0045 §7): jedes Textfeld eines Abschnitts trägt Artefakt und Abschnitt.
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.text.JTextComponent text = textIn(page[0].view().block("a2"));
            assertThat(text).isNotNull();
            assertThat(com.aresstack.spaceharvester.app.ui.controls.TextContextMenu.quoteReference(text))
                    .isEqualTo("Dokument D1 „Gartenfibel“, Abschnitt a2");
        });

        store.edit(null, chat, "D1", ChatArtifactStore.ANY, ChatArtifact.Origin.AI, "",
                document -> document.replaceText("a2", "Lockerer Humus."));
        SwingUtilities.invokeAndWait(() -> { });
        assertThat(page[0].view().highlighted()).containsExactly("a2");
        assertThat(page[0].view().artifact().revision()).isEqualTo(2);

        SwingUtilities.invokeAndWait(() -> page[0].undo());
        assertThat(store.readInProject("garten", "D1").document().section("a2").text())
                .as("Rückgängig holt den alten Stand als neue Revision").isEqualTo("Humus.");
        assertThat(store.readInProject("garten", "D1").revision()).isEqualTo(3);

        SwingUtilities.invokeAndWait(() -> {
            page[0].view().edit("a2");
            page[0].view().editor().setText("## Boden\n\nSandiger Boden.");
            page[0].view().saveEdit();
        });
        ChatArtifact edited = store.readInProject("garten", "D1");
        assertThat(edited.document().section("a2").text()).isEqualTo("Sandiger Boden.");
        assertThat(edited.current().origin()).isEqualTo(ChatArtifact.Origin.USER);
    }

    @Test
    void theCopyButtonTakesTheWholeTextOfTheArtifact() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        store.createDocument(null, chat, "Mail", "# Mail\n\nHallo,\n\nbis morgen.", ChatArtifact.Origin.AI);
        ArtifactPage[] page = new ArtifactPage[1];
        SwingUtilities.invokeAndWait(() -> {
            page[0] = new ArtifactPage(store, text -> { }, () -> null);
            page[0].show("garten", "D1");
        });
        assertThat(page[0].copyButton().isEnabled()).isTrue();
        assertThat(java.util.Arrays.asList(((javax.swing.JPanel) page[0].footBar()).getComponents()))
                .contains(page[0].copyButton());
        assertThat(page[0].copyText()).isEqualTo(store.readInProject("garten", "D1").content())
                .contains("Hallo,").contains("bis morgen.");
        SwingUtilities.invokeAndWait(page[0]::clear);
        assertThat(page[0].copyButton().isEnabled()).isFalse();
        assertThat(page[0].copyText()).isNull();
    }

    @Test
    void attachmentsListTheEmbeddedGraphicsAndInfoNamesKindTitleAndId() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        ChatArtifact graphic = store.createGraphic(null, chat, "Beetplan",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"4\" height=\"4\"/></svg>",
                ChatArtifact.Origin.AI);
        ChatArtifact document = store.createDocument(null, chat, "Gartenfibel",
                "# Gartenfibel\n\n" + GraphicReferences.reference(graphic), ChatArtifact.Origin.AI);
        ArtifactPage[] page = new ArtifactPage[1];
        List<String> opened = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            page[0] = new ArtifactPage(store, text -> { }, () -> null);
            page[0].zone(ZoneOffset.UTC);
            page[0].onOpen((project, id) -> opened.add(project + "/" + id));
            page[0].show("garten", document.id());
        });
        javax.swing.JButton attachment = (javax.swing.JButton) named(page[0].attachments(), "artifact.attachment." + graphic.id());
        assertThat(attachment).isNotNull();
        SwingUtilities.invokeAndWait(attachment::doClick);
        assertThat(opened).containsExactly("garten/" + graphic.id());
        List<String> rows = page[0].infoRows(page[0].artifact()).stream().map(row -> row[0] + "=" + row[1]).toList();
        assertThat(rows).contains("Art=Dokument", "Titel=Gartenfibel", "Stand=1");
        assertThat(rows).as("die Kennung ist intern (UX-Strang)").noneMatch(row -> row.startsWith("Kennung"));
        assertThat(rows).as("ohne gespeicherten Chat keine Chat-Zeile").noneMatch(row -> row.startsWith(ArtifactPage.CHAT));
        assertThat(page[0].footBar().getComponentCount())
                .as("Kopieren, Abstand, Rückgängig, Löschen, Abstand, Formate").isEqualTo(6);
    }

    /** ADR 0058 §6: Die Info-Karte nennt die dauerhaft freigegebenen Chats; „Entfernen“ nimmt die Freigabe zurück. */
    @Test
    void theInfoCardListsTheWriteGrantsAndRemovesOne() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        ChatArtifact document = store.createDocument(null, chat, "Gartenfibel", "# Gartenfibel", ChatArtifact.Origin.AI);
        store.grant(null, chat, document.id(), "chat-beete", ChatArtifact.Right.WRITE);
        store.grant(null, chat, document.id(), "chat-weg", ChatArtifact.Right.WRITE);
        ArtifactPage[] page = new ArtifactPage[1];
        SwingUtilities.invokeAndWait(() -> {
            page[0] = new ArtifactPage(store, text -> { }, () -> null);
            page[0].chats(id -> "chat-beete".equals(id) ? "Beetplanung" : null, id -> { });
            page[0].show("garten", document.id());
        });
        List<String> rows = page[0].infoRows(page[0].artifact()).stream().map(row -> row[0] + "=" + row[1]).toList();
        assertThat(rows).as("ein Chat, den es nicht mehr gibt, steht nicht da")
                .contains(ArtifactPage.GRANTS + "=Beetplanung");
        javax.swing.JButton remove = (javax.swing.JButton) named(page[0].info(), "artifact.grant.remove.0");
        assertThat(remove).isNotNull();
        assertThat(remove.getText()).isEqualTo(ArtifactPage.REVOKE);
        SwingUtilities.invokeAndWait(remove::doClick);
        assertThat(store.readInProject("garten", document.id()).granted("chat-beete", ChatArtifact.Right.WRITE))
                .isFalse();
        assertThat(page[0].infoRows(page[0].artifact())).noneMatch(row -> ArtifactPage.GRANTS.equals(row[0]));
    }

    /** ADR 0053 §5: Ein Artefakt, das der Benutzer links unter ein Dokument zieht, steht in dessen Reiter „Anhänge“. */
    @Test
    void anArtifactFiledUnderADocumentIsOneOfItsAttachments() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        ChatArtifact document = store.createDocument(null, chat, "Gartenfibel", "# Gartenfibel", ChatArtifact.Origin.AI);
        ChatArtifact notes = store.createDocument(null, chat, "Pflanzliste", "# Pflanzliste", ChatArtifact.Origin.AI);
        ArtifactPage[] page = new ArtifactPage[1];
        List<String> opened = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            page[0] = new ArtifactPage(store, text -> { }, () -> null);
            page[0].onOpen((project, id) -> opened.add(project + "/" + id));
            page[0].show("garten", document.id());
        });
        assertThat(named(page[0].attachments(), "artifact.attachment." + notes.id())).isNull();

        List<String> live = store.listInProject("garten").stream().map(ChatArtifact::id).toList();
        assertThat(com.aresstack.spaceharvester.app.chat.artifact.ArtifactShelf.move(store.projectOwner("garten"),
                live, List.of(document.id()), List.of(notes.id()), document.id(), -1)).isTrue();
        SwingUtilities.invokeAndWait(() -> { });
        javax.swing.JButton attachment =
                (javax.swing.JButton) named(page[0].attachments(), "artifact.attachment." + notes.id());
        assertThat(attachment).as("die Seite folgt der Ordnung links").isNotNull();
        SwingUtilities.invokeAndWait(attachment::doClick);
        assertThat(opened).containsExactly("garten/" + notes.id());
        assertThat(store.readInProject("garten", document.id()).document().markdown())
                .as("der Text des Dokuments ändert sich nicht").isEqualTo(document.document().markdown());
    }

    @Test
    void anUnsavedEditSurvivesLeavingTheTabAndComingBack() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        store.createDocument(null, chat, "Gartenfibel", "# Gartenfibel\n\n## Boden\n\nHumus.", ChatArtifact.Origin.AI);
        ArtifactPage[] page = new ArtifactPage[1];
        SwingUtilities.invokeAndWait(() -> {
            page[0] = new ArtifactPage(store, text -> { }, () -> null);
            page[0].show("garten", "D1");
            page[0].view().edit("a2");
            page[0].view().editor().setText("## Boden\n\nHalb fertig");
            // Ein anderer Reiter kommt nach vorn: Die Karten lassen das Artefakt los.
            page[0].clear();
        });
        assertThat(store.readInProject("garten", "D1").revision()).as("nichts gespeichert").isEqualTo(1);
        SwingUtilities.invokeAndWait(() -> page[0].show("garten", "D1"));
        assertThat(page[0].view().editor()).as("der Editor ist wieder offen").isNotNull();
        assertThat(page[0].view().editor().getText()).isEqualTo("## Boden\n\nHalb fertig");
    }

    @Test
    void infoNamesTheCreatingChatAndAClickOpensIt() throws Exception {
        ChatArtifactStore store = store();
        store.chatProject("chat-7", "garten");
        store.createDocument(null, "chat-7", "Gartenfibel", "# Gartenfibel", ChatArtifact.Origin.AI);
        ArtifactPage[] page = new ArtifactPage[1];
        List<String> opened = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            page[0] = new ArtifactPage(store, text -> { }, () -> null);
            page[0].chats(id -> "chat-7".equals(id) ? "Beete planen" : null, opened::add);
            page[0].show("garten", "D1");
        });
        assertThat(page[0].infoRows(page[0].artifact()).stream().map(row -> row[0] + "=" + row[1]).toList())
                .contains(ArtifactPage.CHAT + "=Beete planen");
        javax.swing.JButton link = null;
        for (int i = 0; i < 10 && link == null; i++) {
            java.awt.Component found = named(page[0].info(), "artifact.info." + i);
            if (found instanceof javax.swing.JButton button) {
                link = button;
            }
        }
        assertThat(link).isNotNull();
        assertThat(link.getText()).isEqualTo("Beete planen");
        SwingUtilities.invokeAndWait(link::doClick);
        assertThat(opened).containsExactly("chat-7");
    }

    @Test
    void deletingAsksFirstAndTheGoneListenerClosesTheTab() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        store.createDocument(null, chat, "Gartenfibel", "# Gartenfibel", ChatArtifact.Origin.AI);
        ArtifactPage[] page = new ArtifactPage[1];
        List<String> asked = new ArrayList<>();
        boolean[] answer = {false};
        int[] gone = {0};
        SwingUtilities.invokeAndWait(() -> {
            page[0] = new ArtifactPage(store, text -> { }, () -> null);
            page[0].confirm = (title, question) -> {
                asked.add(question);
                return answer[0];
            };
            page[0].onGone(() -> gone[0]++);
            page[0].show("garten", "D1");
            page[0].deleteShown();
        });
        assertThat(asked).containsExactly(ArtifactPage.deleteQuestion("Gartenfibel"));
        assertThat(store.listInProject("garten")).as("Nein lässt es stehen").hasSize(1);
        answer[0] = true;
        SwingUtilities.invokeAndWait(() -> page[0].deleteShown());
        SwingUtilities.invokeAndWait(() -> { });
        assertThat(store.listInProject("garten")).isEmpty();
        assertThat(gone[0]).isEqualTo(1);
        assertThat(page[0].artifact()).isNull();
    }

    private static java.awt.Component named(java.awt.Component component, String name) {
        if (name.equals(component.getName())) {
            return component;
        }
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                java.awt.Component found = named(child, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static javax.swing.text.JTextComponent textIn(java.awt.Component component) {
        if (component instanceof javax.swing.text.JTextComponent text) {
            return text;
        }
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                javax.swing.text.JTextComponent found = textIn(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
