package com.aresstack.spaceharvester.app.ui.controls;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Component;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import org.junit.jupiter.api.Test;

/**
 * Angelo 30.11.2026: Beim Verschieben des Trenners neben den Wissensquellen hing die Oberfläche, weil jeder Vorfahr
 * des Baums seine neue Größe einzeln meldete und jede Meldung alle Zeilen neu vermessen ließ. Angelo 01.12.2026: Danach
 * hingen Sterne und Bestandszeichen noch hinterher, weil das Vermessen erst nach dem Zeichnen kam. Eine neue Breite
 * vermisst jetzt gar nichts mehr; die Zeile endet beim Zeichnen am aktuellen Rand.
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
    void aNewWidthMeasuresNoRowAndEachRowEndsAtTheNewEdge() throws Exception {
        AtomicInteger rendered = new AtomicInteger();
        JPanel[] outer = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            DefaultMutableTreeNode root = new DefaultMutableTreeNode("Wurzel");
            for (int i = 0; i < PAGES; i++) {
                root.add(new DefaultMutableTreeNode("Seite " + i));
            }
            NavigationTree tree = new NavigationTree(new DefaultTreeModel(root), "Baum");
            tree.setCellRenderer(new NavigationTreeRenderer() {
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
        NavigationTree tree = (NavigationTree) ((JScrollPane) firstScroll(outer[0])).getViewport().getView();
        SwingUtilities.invokeAndWait(() -> {
            rendered.set(0);
            // Ein Mausschritt am Trenner: alle Vorfahren werden breiter, jeder meldet es dem Baum.
            outer[0].setSize(340, 400);
            layoutAll(outer[0]);
            assertThat(tree.getWidth()).as("der Baum ist so breit wie der sichtbare Bereich")
                    .isEqualTo(tree.getParent().getWidth());
            // So legt der Baum eine Zeile zum Zeichnen, noch im selben Schritt: Sie endet am neuen Rand, und dort
            // steht der Stern.
            int row = 3;
            Component cell = tree.getCellRenderer().getTreeCellRendererComponent(tree,
                    tree.getPathForRow(row).getLastPathComponent(), false, false, true, row, false);
            cell.setBounds(tree.getRowBounds(row));
            assertThat(cell.getX() + cell.getWidth()).as("die Zeile endet am neuen Rand").isEqualTo(tree.rowEnd());
            // Nur der eigene Aufruf zählt nicht: Ein Vermessen während des Legens fiele weiter auf.
            rendered.decrementAndGet();
        });
        settle();
        assertThat(rendered.get()).as("eine neue Breite vermisst keine Zeile").isZero();
        assertThat(tree.getPreferredScrollableViewportSize().width).as("gewünschte Breite: die sichtbare")
                .isEqualTo(tree.getParent().getWidth());
        SwingUtilities.invokeAndWait(() -> {
            // Sehr schmal: Die Zeile behält ihre Mindestbreite und reicht über den Rand; Treffer auf den Stern rechnen
            // mit derselben Kante wie das Zeichnen.
            outer[0].setSize(60, 400);
            layoutAll(outer[0]);
            int row = 3;
            javax.swing.tree.TreePath path = tree.getPathForRow(row);
            Component cell = tree.getCellRenderer().getTreeCellRendererComponent(tree, path.getLastPathComponent(),
                    false, false, true, row, false);
            cell.setBounds(tree.getRowBounds(row));
            int end = cell.getX() + cell.getWidth();
            assertThat(end).as("Mindestbreite").isGreaterThan(tree.rowEnd());
            assertThat(tree.rowEnd(path)).as("Treffer und Zeichnen enden gleich").isEqualTo(end);
            java.awt.Rectangle bounds = tree.getRowBounds(row);
            int y = bounds.y + bounds.height / 2;
            assertThat(tree.onStar(path, new java.awt.Point(end - NavigationTree.STAR_WIDTH / 2, y))).isTrue();
            assertThat(tree.onStar(path, new java.awt.Point(end - NavigationTree.STAR_WIDTH - 2, y))).isFalse();
        });
    }

    private static Component firstScroll(Component component) {
        if (component instanceof JScrollPane) {
            return component;
        }
        return firstScroll(((java.awt.Container) component).getComponent(0));
    }
}
