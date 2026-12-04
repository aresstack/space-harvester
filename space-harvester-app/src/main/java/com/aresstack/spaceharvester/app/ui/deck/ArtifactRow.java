package com.aresstack.spaceharvester.app.ui.deck;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import javax.swing.ButtonGroup;
import javax.swing.JPanel;

/**
 * Eine Reiterzeile nur für Artefakte, für Orte ohne eigene Kopfzeile mit Reitern (ADR 0056 §2 und §6): die Übersicht
 * des Command Deck und der Proving Ground. Sie steht oben über der Arbeitsfläche und ist nur sichtbar, solange ein
 * Artefakt-Reiter offen ist; sie sieht aus wie die Kopfzeilen der Bereiche.
 */
public final class ArtifactRow implements DeckBars.HeadTabs {

    private final JPanel pills = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final ButtonGroup group = new ButtonGroup();
    private final JPanel head;
    private final JPanel area;
    private DeckArtifactTabs tabs;

    /** Setzt die (unsichtbare) Zeile oben in {@code area}; dort muss {@link BorderLayout#NORTH} frei sein. */
    public ArtifactRow(JPanel area) {
        this.area = area;
        pills.setOpaque(false);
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
    com.aresstack.spaceharvester.app.ui.content.ArtifactPlaces.Place place(
            com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore store,
            java.util.function.Supplier<com.aresstack.spaceharvester.app.ui.content.ArtifactPane> panes,
            com.aresstack.spaceharvester.app.ui.FindBar findBar, javax.swing.JComponent areaTools,
            java.util.function.Consumer<String> status, Runnable reveal, java.util.function.BooleanSupplier active) {
        tabs = new DeckArtifactTabs(area, this, store, panes, findBar, areaTools);
        DeckArtifactTabs placed = tabs;
        return new DeckArtifacts(store, () -> placed, status, reveal, active);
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
    public void artifactTabsShown(boolean any) {
        head.setVisible(any);
        area.revalidate();
        area.repaint();
    }
}
