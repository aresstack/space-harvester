package com.aresstack.spaceharvester.app.ui.controls;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Component;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import org.junit.jupiter.api.Test;

/**
 * Angelo 30.11.2026: Beim Verschieben des Trenners neben den Wissensquellen hing die Oberfläche. Jeder Vorfahr des
 * Baums meldete seine neue Größe einzeln, und jede Meldung ließ den Baum alle aufgeklappten Zeilen zweimal neu
 * vermessen. Der Baum vermisst jetzt einmal je neuer Breite.
 */
class NavigationTreeMeasureTest {

    private static final int PAGES = 500;
    /** Vorfahren zwischen dem Bildlauf und der äußersten Fläche, die alle mit dem Trenner breiter werden. */
    private static final int NESTING = 6;

    /**
     * Wartet, bis die Oberfläche alles verarbeitet hat, was ein Legen anstößt: Größenänderungen kommen als Ereignisse
     * aus der Warteschlange und stoßen ihrerseits das Vermessen an.
     */
    /** Legt alles von oben nach unten, wie das Validieren eines sichtbaren Fensters. */
    private static void layoutAll(Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) {
                layoutAll(child);
            }
        }
    }

    private static void settle() throws Exception {
        for (int i = 0; i < 3; i++) {
            SwingUtilities.invokeAndWait(() -> { });
        }
    }

    @Test
    void manyResizedAncestorsMeasureTheRowsOnceForTheNewWidth() throws Exception {
        AtomicInteger rendered = new AtomicInteger();
        JPanel[] outer = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            DefaultMutableTreeNode root = new DefaultMutableTreeNode("Wurzel");
            for (int i = 0; i < PAGES; i++) {
                root.add(new DefaultMutableTreeNode("Seite " + i));
            }
            NavigationTree tree = new NavigationTree(new DefaultTreeModel(root), "Baum");
            tree.setCellRenderer(new DefaultTreeCellRenderer() {
                @Override
                public Component getTreeCellRendererComponent(JTree t, Object value, boolean selected,
                        boolean expanded, boolean leaf, int row, boolean focus) {
                    rendered.incrementAndGet();
                    return super.getTreeCellRendererComponent(t, value, selected, expanded, leaf, row, focus);
                }
            });
            tree.stars(new NavigationTree.Stars() {
                @Override
                public boolean starrable(Object node) {
                    return true;
                }

                @Override
                public boolean favorite(Object node) {
                    return false;
                }

                @Override
                public void toggle(Object node) {
                }
            });
            tree.expandRow(0);
            Component inner = new JScrollPane(tree);
            for (int i = 0; i < NESTING; i++) {
                JPanel wrap = new JPanel(new java.awt.BorderLayout());
                wrap.add(inner);
                inner = wrap;
            }
            outer[0] = (JPanel) inner;
            outer[0].setSize(300, 400);
            layoutAll(outer[0]);
        });
        // Was das erste Legen angestoßen hat, ist durch.
        settle();
        SwingUtilities.invokeAndWait(() -> {
            rendered.set(0);
            // Ein Mausschritt am Trenner: alle Vorfahren werden breiter, jeder meldet es dem Baum.
            outer[0].setSize(340, 400);
            layoutAll(outer[0]);
        });
        settle();
        int once = rendered.get();
        assertThat(once).as("die neue Breite wird vermessen").isPositive();
        assertThat(once).as("einmal je Zeile, nicht einmal je Vorfahr").isLessThan(3 * (PAGES + 1));

        SwingUtilities.invokeAndWait(() -> {
            rendered.set(0);
            // Dieselbe Breite noch einmal gelegt: nichts neu zu vermessen.
            layoutAll(outer[0]);
        });
        settle();
        assertThat(rendered.get()).as("ohne neue Breite kein Vermessen").isLessThan(PAGES);
    }
}
