package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.chat.ChatStore;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.ui.content.ArtifactPane;
import com.aresstack.spaceharvester.app.ui.content.ChatPanel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Component;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Artefakt-Reiter im Command Deck (ADR 0056 §1–3): Ein Verweis im Chat öffnet das Artefakt als Reiter in der
 * Kopfzeile des gezeigten Bereichs, derselbe Verweis zweimal ergibt einen Reiter, Löschen schließt ihn, Umbenennen
 * ändert die Beschriftung, und die Verbindung des Bereichs bleibt. Nur erfundene Daten.
 */
class DeckArtifactTabsTest {

    @TempDir
    Path home;

    private ChatArtifactStore store() {
        ChatArtifactStore store = new ChatArtifactStore(new ChatStore(() -> home.resolve("chats")));
        store.projects(id -> home.resolve("projekte").resolve(id).resolve("artefakte"));
        return store;
    }

    private static void edt(Runnable work) throws Exception {
        SwingUtilities.invokeAndWait(work);
    }

    private static List<String> texts(JComponent row) {
        return Arrays.stream(row.getComponents()).filter(AbstractButton.class::isInstance)
                .map(button -> ((AbstractButton) button).getText()).toList();
    }

    @Test
    void aLinkOpensATabInTheShownAreaRightOfTheConnectionsAndOnlyOnce() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        ChatArtifact flyer = store.createDocument(null, chat, "Flyer Sommerfest", "# Flyer\n\nGrillen am See.",
                ChatArtifact.Origin.AI);
        AtomicInteger revealed = new AtomicInteger();
        List<String> status = new ArrayList<>();
        CommandDeck[] deck = new CommandDeck[1];
        ChatPanel.ArtifactHost[] host = new ChatPanel.ArtifactHost[1];
        edt(() -> {
            deck[0] = new CommandDeck();
            host[0] = deck[0].artifacts(store, () -> new ArtifactPane(store, status::add, () -> null), status::add,
                    revealed::incrementAndGet, () -> true);
            host[0].chat(null, chat);
            deck[0].show(DeckArea.EAKTE);
        });
        try {
            edt(() -> {
                host[0].open(flyer.id().toLowerCase());
                host[0].open(flyer.id());
            });
            edt(() -> {
                DeckArtifactTabs tabs = deck[0].artifactTabs(DeckArea.EAKTE);
                assertThat(tabs.tabs()).hasSize(1);
                assertThat(tabs.front()).isNotNull();
                assertThat(tabs.front().title()).isEqualTo("Flyer Sommerfest");
                assertThat(revealed.get()).isEqualTo(2);
                // Rechts neben den Verbindungen, vor „Neue Verbindung“.
                List<String> row = texts(deck[0].eakte().headTabs());
                assertThat(row).containsExactly("Flyer Sommerfest", "Neue Verbindung");
                assertThat(tabs.pane().shows("garten", flyer.id())).isTrue();
                assertThat(tabs.pane().component().isShowing() || tabs.pane().component().getParent() != null)
                        .isTrue();
                // Die Leiste mit der Lupe zeigt die Bedienelemente des Artefakts.
                assertThat(SwingUtilities.isDescendingFrom(tabs.pane().toggle(), deck[0].findBar())).isTrue();
                assertThat(host[0].focus()).isEqualTo(flyer.id());
                // Ein anderer Bereich hat seine eigenen Reiter; der Reiter bleibt in der E-Akte stehen.
                deck[0].show(DeckArea.FILES);
                assertThat(deck[0].artifactTabs(DeckArea.FILES).tabs()).isEmpty();
                assertThat(host[0].focus()).isNull();
                deck[0].show(DeckArea.EAKTE);
                assertThat(deck[0].artifactTabs(DeckArea.EAKTE).tabs()).hasSize(1);
            });

            // Umbenennen ändert die Beschriftung, Löschen schließt den Reiter.
            store.renameInProject("garten", flyer.id(), "Flyer Herbstfest");
            edt(() -> { });
            edt(() -> assertThat(texts(deck[0].eakte().headTabs()))
                    .containsExactly("Flyer Herbstfest", "Neue Verbindung"));
            store.delete(null, chat, flyer.id());
            edt(() -> { });
            edt(() -> {
                assertThat(deck[0].artifactTabs(DeckArea.EAKTE).tabs()).isEmpty();
                assertThat(deck[0].artifactTabs(DeckArea.EAKTE).front()).isNull();
                assertThat(texts(deck[0].eakte().headTabs())).containsExactly("Neue Verbindung");
                assertThat(SwingUtilities.isDescendingFrom(deck[0].eakte().footTools(),
                        deck[0].findBar())).as("wieder die Werkzeuge des Bereichs").isTrue();
            });
        } finally {
            edt(() -> deck[0].shutdown());
        }
    }

    @Test
    void closingTheArtifactBringsBackTheTabThatWasInFrontAndTheAreaStays() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        ChatArtifact plan = store.createDocument(null, chat, "Beetplan", "# Beetplan\n\nTomaten.",
                ChatArtifact.Origin.AI);
        CommandDeck[] deck = new CommandDeck[1];
        ChatPanel.ArtifactHost[] host = new ChatPanel.ArtifactHost[1];
        edt(() -> {
            deck[0] = new CommandDeck();
            host[0] = deck[0].artifacts(store, () -> new ArtifactPane(store, text -> { }, () -> null), text -> { },
                    () -> { }, () -> true);
            host[0].chat(null, chat);
            deck[0].show(DeckArea.FILES);
        });
        try {
            AbstractButton[] before = new AbstractButton[1];
            edt(() -> {
                FilesWorkspace files = deck[0].files();
                javax.swing.ButtonModel selected = files.headTabGroup().getSelection();
                for (Component each : files.headTabs().getComponents()) {
                    if (each instanceof AbstractButton button && button.getModel() == selected) {
                        before[0] = button;
                    }
                }
                assertThat(before[0]).as("im Bereich Dateien steht ein Reiter vorn").isNotNull();
                host[0].open(plan.id());
            });
            edt(() -> {
                DeckArtifactTabs tabs = deck[0].artifactTabs(DeckArea.FILES);
                assertThat(tabs.front()).isNotNull();
                assertThat(before[0].isSelected()).isFalse();
                assertThat(deck[0].chatHints()).as("der Chat bleibt beim Bereich").isNotNull();
                tabs.close(tabs.front());
                assertThat(tabs.tabs()).isEmpty();
                assertThat(before[0].isSelected()).as("der Reiter von vorher steht wieder vorn").isTrue();
                assertThat(tabs.pane().shows("garten", plan.id())).as("die Ansicht hält nichts mehr").isFalse();
            });
        } finally {
            edt(() -> deck[0].shutdown());
        }
    }

    @Test
    void theOverviewShowsTheTabRowOnlyWhileAnArtifactIsOpen() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        ChatArtifact note = store.createDocument(null, chat, "Notiz", "# Notiz\n\nGießen.", ChatArtifact.Origin.AI);
        CommandDeck[] deck = new CommandDeck[1];
        ChatPanel.ArtifactHost[] host = new ChatPanel.ArtifactHost[1];
        edt(() -> {
            deck[0] = new CommandDeck();
            host[0] = deck[0].artifacts(store, () -> new ArtifactPane(store, text -> { }, () -> null), text -> { },
                    () -> { }, () -> true);
            host[0].chat(null, chat);
            deck[0].show(DeckArea.HOME);
        });
        try {
            edt(() -> {
                JComponent row = deck[0].home().headTabs();
                assertThat(row.getParent().isVisible() && row.getParent().getParent().isVisible()
                        && headVisible(row)).as("ohne Reiter keine Zeile").isFalse();
                host[0].open(note.id());
                assertThat(headVisible(row)).isTrue();
                DeckArtifactTabs tabs = deck[0].artifactTabs(DeckArea.HOME);
                tabs.close(tabs.front());
                assertThat(headVisible(row)).isFalse();
            });
        } finally {
            edt(() -> deck[0].shutdown());
        }
    }

    /** Ob die Kopfzeile, in der {@code row} steht, eingeblendet ist. */
    private static boolean headVisible(JComponent row) {
        for (Component up = row; up != null; up = up.getParent()) {
            if (!up.isVisible()) {
                return false;
            }
            if (up instanceof DeckHome) {
                return true;
            }
        }
        return false;
    }

    @Test
    void anAreaWithoutTabRowIsNoPlaceAndALinkDoesNotFail() throws Exception {
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        ChatArtifact note = store.createDocument(null, chat, "Notiz", "# Notiz\n\nGießen.", ChatArtifact.Origin.AI);
        AtomicInteger revealed = new AtomicInteger();
        DeckArtifacts host = new DeckArtifacts(store, () -> null, text -> { },
                revealed::incrementAndGet, () -> true);
        host.chat(null, chat);
        assertThat(host.available()).isFalse();
        host.open(note.id());
        assertThat(host.focus()).isNull();
        assertThat(revealed.get()).isZero();
    }

    @Test
    void anArtifactRowAboveAnyWorkspaceIsAPlaceAndHiddenWithoutTabs() throws Exception {
        // ADR 0056 §6 (Proving Ground): dieselbe Zeile wie in der Übersicht, nur sichtbar mit Reiter.
        ChatArtifactStore store = store();
        String chat = store.projectChat("garten");
        ChatArtifact note = store.createDocument(null, chat, "Testnotiz", "# Testnotiz\n\nLogin prüfen.",
                ChatArtifact.Origin.AI);
        edt(() -> {
            javax.swing.JPanel area = new javax.swing.JPanel(new java.awt.BorderLayout());
            javax.swing.JLabel steps = new javax.swing.JLabel("Schritte");
            area.add(steps, java.awt.BorderLayout.CENTER);
            ArtifactRow row = new ArtifactRow(area, "Testprojekt", "Die Schritte");
            com.aresstack.spaceharvester.app.ui.FindBar findBar =
                    new com.aresstack.spaceharvester.app.ui.FindBar(() -> area);
            javax.swing.JLabel stepTools = new javax.swing.JLabel("Umschalter");
            findBar.tools(stepTools);
            var place = row.place(store, () -> new ArtifactPane(store, text -> { }, () -> null), findBar, stepTools,
                    text -> { }, () -> { }, () -> true);
            place.chat(null, chat);
            assertThat(place.available()).isTrue();
            assertThat(visibleIn(row.headTabs(), area)).as("ohne Reiter keine Zeile").isFalse();
            place.open(note.id());
            assertThat(visibleIn(row.headTabs(), area)).isTrue();
            assertThat(place.focus()).isEqualTo(note.id());
            assertThat(SwingUtilities.isDescendingFrom(row.tabs().pane().toggle(), findBar)).isTrue();
            assertThat(visibleIn(steps, area)).as("die Schritte liegen verdeckt darunter").isFalse();
            // Der feste Reiter links zeigt die eigene Fläche wieder; der Artefakt-Reiter bleibt stehen.
            assertThat(visibleIn(row.home(), area)).isTrue();
            DeckArtifactTabs.Tab open = row.tabs().front();
            row.home().doClick();
            assertThat(visibleIn(steps, area)).isTrue();
            assertThat(row.tabs().tabs()).containsExactly(open);
            assertThat(row.tabs().front()).isNull();
            assertThat(SwingUtilities.isDescendingFrom(stepTools, findBar)).isTrue();
            open.pill.doClick();
            assertThat(visibleIn(steps, area)).isFalse();
            row.tabs().close(row.tabs().front());
            assertThat(row.home().isSelected()).as("der feste Reiter kommt nach vorn").isTrue();
            assertThat(visibleIn(row.headTabs(), area)).isFalse();
            assertThat(visibleIn(steps, area)).isTrue();
            assertThat(SwingUtilities.isDescendingFrom(stepTools, findBar)).isTrue();
        });
    }

    /** Ob {@code part} samt allen Eltern bis {@code top} sichtbar ist. */
    private static boolean visibleIn(Component part, Component top) {
        for (Component up = part; up != null && up != top; up = up.getParent()) {
            if (!up.isVisible()) {
                return false;
            }
        }
        return true;
    }
}
