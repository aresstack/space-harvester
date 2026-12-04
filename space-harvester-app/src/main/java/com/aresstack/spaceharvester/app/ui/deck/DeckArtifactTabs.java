package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.ui.FindBar;
import com.aresstack.spaceharvester.app.ui.content.ArtifactPane;
import com.aresstack.spaceharvester.app.ui.controls.ClosableTab;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.event.ItemEvent;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;
import javax.swing.AbstractButton;
import javax.swing.ButtonGroup;
import javax.swing.ButtonModel;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Die Artefakt-Reiter eines Bereichs des Command Deck (ADR 0056 §2): Sie stehen in der Kopfzeile des Bereichs rechts
 * neben den Verbindungen und vor „Neue Verbindung“, so wie im Bereich Dateien die Dokumentreiter.
 * <ul>
 *   <li>Je Artefakt ein eigener Reiter; dasselbe Artefakt steht in einem Bereich nie zweimal, ein weiterer Klick holt
 *       seinen Reiter nach vorn.</li>
 *   <li>Der Reiter gehört dem Bereich und bleibt, wenn die Verbindung wechselt oder schließt.</li>
 *   <li>Steht ein Artefakt-Reiter vorn, zeigt die Arbeitsfläche unter der Kopfzeile das Artefakt und die Leiste mit der
 *       Lupe dessen Bedienelemente. Die gewählte Verbindung bleibt die Verbindung des Bereichs (und des Chats); ein
 *       Klick auf ihren Reiter zeigt sie wieder.</li>
 *   <li>Wird das Artefakt gelöscht, schließt sein Reiter; wird es umbenannt, ändert sich die Beschriftung.</li>
 *   <li>Reiter merken nur Projekt, Kennung und Titel. Die Ansicht ({@link ArtifactPane}) gibt es je Bereich höchstens
 *       einmal und erst ab dem ersten Öffnen; sie zeigt das Artefakt des vorderen Reiters.</li>
 * </ul>
 */
final class DeckArtifactTabs {

    static final String CLOSE = "Artefakt-Reiter schließen (auch Mittelklick auf den Reiter)";
    private static final String AREA = "area";
    private static final String ARTIFACT = "artifact";

    /** Ein Reiter: nur Projekt, Kennung und Titel, keine Ansicht. */
    static final class Tab {
        final String projectId;
        final String artifactId;
        final ClosableTab pill;

        private Tab(String projectId, String artifactId, ClosableTab pill) {
            this.projectId = projectId;
            this.artifactId = artifactId;
            this.pill = pill;
        }

        /** Der ganze Titel (die Beschriftung kürzt lange Titel mit „…“). */
        String title() {
            return pill.getToolTipText();
        }
    }

    private final DeckBars.HeadTabs head;
    private final ChatArtifactStore store;
    private final Supplier<ArtifactPane> factory;
    private final FindBar findBar;
    private final JComponent areaTools;
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final JPanel artifactCard = new JPanel(new BorderLayout());
    private final List<Tab> tabs = new ArrayList<>();
    private final java.util.function.Consumer<ChatArtifactStore.Event> listener = this::changed;
    private ArtifactPane pane;
    private JComponent paneTools;
    private Tab front;
    /** Der Reiter (meist die Verbindung), der vorn stand, bevor ein Artefakt-Reiter nach vorn kam. */
    private ButtonModel before;

    /**
     * Setzt die Artefakt-Reiter in den Bereich {@code area}: Die Arbeitsfläche unter seiner Kopfzeile (die Mitte seines
     * {@link BorderLayout}) kommt mit der Artefakt-Ansicht in einen Kartenstapel.
     *
     * @param area     der Bereich; er trägt oben seine Kopfzeile und in der Mitte seine Arbeitsfläche
     * @param findBar  die Leiste mit der Lupe des Bereichs
     * @param areaTools die Bedienelemente des Bereichs in dieser Leiste
     */
    DeckArtifactTabs(JPanel area, DeckBars.HeadTabs head, ChatArtifactStore store, Supplier<ArtifactPane> factory,
                     FindBar findBar, JComponent areaTools) {
        this.head = Objects.requireNonNull(head, "head");
        this.store = Objects.requireNonNull(store, "store");
        this.factory = Objects.requireNonNull(factory, "factory");
        this.findBar = Objects.requireNonNull(findBar, "findBar");
        this.areaTools = areaTools;
        BorderLayout layout = (BorderLayout) area.getLayout();
        Component center = layout.getLayoutComponent(BorderLayout.CENTER);
        body.setOpaque(false);
        artifactCard.setOpaque(false);
        if (center != null) {
            area.remove(center);
            body.add(center, AREA);
        } else {
            JPanel none = new JPanel();
            none.setOpaque(false);
            body.add(none, AREA);
        }
        body.add(artifactCard, ARTIFACT);
        area.add(body, BorderLayout.CENTER);
        cards.show(body, AREA);
        store.addListener(listener);
    }

    /**
     * Öffnet das Artefakt als Reiter und holt ihn nach vorn; steht es schon in einem Reiter dieses Bereichs, kommt
     * dieser nach vorn.
     */
    void open(String projectId, String artifactId, String title) {
        String id = artifactId.strip().toUpperCase(Locale.ROOT);
        Tab tab = find(projectId, id);
        if (tab == null) {
            tab = add(projectId, id, title == null || title.isBlank() ? id : title);
        }
        bringToFront(tab);
    }

    private Tab add(String projectId, String id, String title) {
        Tab[] holder = new Tab[1];
        ClosableTab pill = new ClosableTab(null, title, title, CLOSE, () -> close(holder[0]));
        pill.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        label(pill, title);
        pill.putClientProperty(DeckBars.ARTIFACT_TAB, Boolean.TRUE);
        Tab tab = new Tab(projectId, id, pill);
        holder[0] = tab;
        // Ein Klick wählt den Reiter, bevor er meldet: Welcher Reiter vorher vorn stand, gilt beim Drücken.
        pill.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent event) {
                rememberBefore();
            }
        });
        pill.addActionListener(event -> bringToFront(tab));
        pill.addItemListener(event -> {
            if (event.getStateChange() == ItemEvent.DESELECTED && front == tab) {
                // Ein anderer Reiter der Zeile (etwa die Verbindung) ist vorn: dessen Arbeitsfläche zeigen.
                leave();
            }
        });
        JPanel row = head.headTabs();
        row.add(pill, head.endsWithNewConnection() ? DeckBars.artifactIndex(row) : row.getComponentCount());
        head.headTabGroup().add(pill);
        tabs.add(tab);
        head.artifactTabsShown(true);
        row.revalidate();
        row.repaint();
        return tab;
    }

    /** Merkt den Reiter, der vorn steht, solange es keiner der Artefakt-Reiter ist. */
    private void rememberBefore() {
        ButtonModel selection = head.headTabGroup().getSelection();
        if (front == null && selection != null && !isArtifact(selection)) {
            before = selection;
        }
    }

    private void bringToFront(Tab tab) {
        rememberBefore();
        front = tab;
        tab.pill.setSelected(true);
        if (pane == null) {
            pane = factory.get();
            pane.onOpen((project, id) -> SwingUtilities.invokeLater(() -> {
                ChatArtifact artifact = store.readInProject(project, id);
                open(project, id, artifact == null ? null : artifact.title());
            }));
            paneTools = DeckBars.tools(pane.toggle(), pane.footBar());
            artifactCard.add(pane.component(), BorderLayout.CENTER);
        }
        if (!pane.shows(tab.projectId, tab.artifactId)) {
            pane.show(tab.projectId, tab.artifactId);
        }
        cards.show(body, ARTIFACT);
        findBar.tools(paneTools);
        findBar.viewChanged();
        body.revalidate();
        body.repaint();
    }

    /** Kein Artefakt-Reiter mehr vorn: die Arbeitsfläche des Bereichs; die Ansicht gibt ihr Artefakt frei. */
    private void leave() {
        front = null;
        if (pane != null) {
            pane.clear();
        }
        cards.show(body, AREA);
        findBar.tools(areaTools);
        findBar.viewChanged();
        body.revalidate();
        body.repaint();
    }

    /** Das Kreuz am Reiter (oder Mittelklick). Stand er vorn, kommt der Reiter von vorher wieder nach vorn. */
    void close(Tab tab) {
        if (tab == null || !tabs.remove(tab)) {
            return;
        }
        boolean wasFront = front == tab;
        head.headTabGroup().remove(tab.pill);
        JPanel row = head.headTabs();
        row.remove(tab.pill);
        row.revalidate();
        row.repaint();
        head.artifactTabsShown(!tabs.isEmpty());
        if (!wasFront) {
            return;
        }
        leave();
        AbstractButton back = button(before);
        if (back != null) {
            back.doClick(0);
        }
    }

    private AbstractButton button(ButtonModel model) {
        if (model == null) {
            return null;
        }
        for (Enumeration<AbstractButton> all = head.headTabGroup().getElements(); all.hasMoreElements(); ) {
            AbstractButton candidate = all.nextElement();
            if (candidate.getModel() == model) {
                return candidate;
            }
        }
        return null;
    }

    private boolean isArtifact(ButtonModel model) {
        return tabs.stream().anyMatch(tab -> tab.pill.getModel() == model);
    }

    private Tab find(String projectId, String id) {
        java.nio.file.Path owner = store.projectOwner(projectId);
        for (Tab tab : tabs) {
            if (tab.artifactId.equals(id) && Objects.equals(store.projectOwner(tab.projectId), owner)) {
                return tab;
            }
        }
        return null;
    }

    /** Löschen schließt den Reiter, Umbenennen ändert die Beschriftung; die Ansicht zeigt den neuen Stand selbst. */
    private void changed(ChatArtifactStore.Event event) {
        Runnable update = () -> {
            for (Tab tab : List.copyOf(tabs)) {
                if (!tab.artifactId.equals(event.artifact().id())
                        || !Objects.equals(event.owner(), store.projectOwner(tab.projectId))) {
                    continue;
                }
                if (event.deleted()) {
                    close(tab);
                } else if (!event.artifact().title().equals(tab.title())) {
                    label(tab.pill, event.artifact().title());
                    head.headTabs().revalidate();
                    head.headTabs().repaint();
                }
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            SwingUtilities.invokeLater(update);
        }
    }

    /** Beschriftet wie die übrigen Reiter: höchstens {@link com.aresstack.spaceharvester.app.ui.controls.TabStrip#MAX_LABEL} Zeichen, der ganze Titel im Tooltip. */
    private static void label(ClosableTab pill, String title) {
        String full = title.strip();
        int max = com.aresstack.spaceharvester.app.ui.controls.TabStrip.MAX_LABEL;
        pill.setText(full.length() > max ? full.substring(0, max - 1).strip() + "…" : full);
        pill.setToolTipText(full);
        pill.getAccessibleContext().setAccessibleName(full);
    }

    /** Der vordere Artefakt-Reiter; {@code null}, wenn keiner vorn steht. */
    Tab front() {
        return front;
    }

    /** Alle Artefakt-Reiter des Bereichs, von links nach rechts. */
    List<Tab> tabs() {
        return List.copyOf(tabs);
    }

    /** Für Tests: die Ansicht; {@code null} vor dem ersten Öffnen. */
    ArtifactPane pane() {
        return pane;
    }
}
