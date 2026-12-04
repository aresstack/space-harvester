package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.control.ComposerToggleButton;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import javax.swing.ButtonGroup;
import javax.swing.JPanel;

/**
 * Eine Reiterzeile nur für Artefakte, für Orte ohne eigene Kopfzeile mit Reitern (ADR 0056 §2 und §6): die Übersicht
 * des Command Deck und der Proving Ground. Sie steht oben über der Arbeitsfläche und ist nur sichtbar, solange ein
 * Artefakt-Reiter offen ist; sie sieht aus wie die Kopfzeilen der Bereiche. Links steht ein fester Reiter für die
 * eigene Fläche des Ortes (Architekt, 04.12.2026): Ein Klick zeigt sie wieder, die Artefakt-Reiter bleiben stehen.
 */
public final class ArtifactRow implements DeckBars.HeadTabs {

    private final JPanel pills = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final ButtonGroup group = new ButtonGroup();
    private final JPanel head;
    private final JPanel area;
    /** Der feste, nicht schließbare Reiter der eigenen Fläche, etwa „Übersicht“ oder „Testprojekt“. */
    private final ComposerToggleButton home;
    private DeckArtifactTabs tabs;

    /**
     * Setzt die (unsichtbare) Zeile oben in {@code area}; dort muss {@link BorderLayout#NORTH} frei sein.
     *
     * @param homeLabel die Beschriftung des festen Reiters der eigenen Fläche
     * @param homeTip   sein Tooltip
     */
    public ArtifactRow(JPanel area, String homeLabel, String homeTip) {
        this.area = area;
        pills.setOpaque(false);
        home = new ComposerToggleButton(null, homeLabel, homeTip);
        home.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        group.add(home);
        pills.add(home);
        // Vorn, solange kein Artefakt-Reiter vorn steht: Schließt der vordere, kommt dieser Reiter zurück.
        home.setSelected(true);
        head = DeckBars.head(pills, null);
        head.setVisible(false);
        area.add(head, BorderLayout.NORTH);
    }

    /**
     * Macht die Zeile zum Ort der Artefakte (ADR 0056 §6): Ein Verweis im Chat öffnet hier einen Reiter, die
     * Arbeitsfläche darunter ({@link BorderLayout#CENTER} von {@code area}) zeigt dann das Artefakt, die Leiste mit der
     * Lupe seine Bedienelemente. Einmal, auf dem EDT.
     *
     * @param findBar   die Leiste mit der Lupe unter der Arbeitsfläche
     * @param areaTools was sonst in dieser Leiste steht
     * @param reveal    holt den Ort nach vorn, bevor ein Reiter öffnet
     * @param active    ob der Ort gerade zu sehen ist (nur dann meldet die Statuszeile Änderungen der KI)
     */
    public com.aresstack.spaceharvester.app.ui.content.ArtifactPlaces.Place place(
            com.aresstack.spaceharvester.app.ui.content.ChatPanel chat,
            com.aresstack.spaceharvester.app.ui.FindBar findBar, javax.swing.JComponent areaTools,
            java.util.function.Consumer<String> status, java.util.function.Supplier<java.nio.file.Path> output,
            Runnable reveal, java.util.function.BooleanSupplier active) {
        return place(chat.artifactStore(),
                () -> new com.aresstack.spaceharvester.app.ui.content.ArtifactPane(chat, status, output), findBar,
                areaTools, status, reveal, active);
    }

    /** Wie {@link #place(com.aresstack.spaceharvester.app.ui.content.ChatPanel,
     * com.aresstack.spaceharvester.app.ui.FindBar, javax.swing.JComponent, java.util.function.Consumer,
     * java.util.function.Supplier, Runnable, java.util.function.BooleanSupplier)}, mit eigener Ansicht (Tests). */
    public com.aresstack.spaceharvester.app.ui.content.ArtifactPlaces.Place place(
            com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore store,
            java.util.function.Supplier<com.aresstack.spaceharvester.app.ui.content.ArtifactPane> panes,
            com.aresstack.spaceharvester.app.ui.FindBar findBar, javax.swing.JComponent areaTools,
            java.util.function.Consumer<String> status, Runnable reveal, java.util.function.BooleanSupplier active) {
        tabs = new DeckArtifactTabs(area, this, store, panes, findBar, areaTools);
        DeckArtifactTabs placed = tabs;
        return new DeckArtifacts(store, () -> placed, status, reveal, active);
    }

    /** Holt die eigene Fläche nach vorn; die Artefakt-Reiter bleiben stehen. */
    public void showArea() {
        if (!home.isSelected()) {
            home.setSelected(true); // die Gruppe wählt den Artefakt-Reiter ab, der gibt die Fläche frei
        }
    }

    /** Die Ansicht des vorderen Artefakts; {@code null}, solange die eigene Fläche vorn ist (Suche mit der Lupe). */
    public javax.swing.JComponent shownArtifact() {
        return tabs == null || tabs.front() == null || tabs.pane() == null ? null : tabs.pane().component();
    }

    /** Der feste Reiter der eigenen Fläche (für Tests). */
    public javax.swing.AbstractButton home() {
        return home;
    }

    /** Die Artefakt-Reiter, sobald die Zeile ein Ort ist (für Tests). */
    DeckArtifactTabs tabs() {
        return tabs;
    }

    @Override
    public JPanel headTabs() {
        return pills;
    }

    @Override
    public ButtonGroup headTabGroup() {
        return group;
    }

    @Override
    public boolean endsWithNewConnection() {
        return false;
    }

    @Override
    public void artifactTabsShown(boolean any) {
        head.setVisible(any);
        area.revalidate();
        area.repaint();
    }
}
