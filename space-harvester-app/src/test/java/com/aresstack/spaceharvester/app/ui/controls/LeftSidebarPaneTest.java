package com.aresstack.spaceharvester.app.ui.controls;

import static org.assertj.core.api.Assertions.assertThat;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/**
 * Angelo 28.11.2026: Eine zugeklappte Seitenleiste zeigt keinen Trenner mehr. Vorher blieb links ein Griff, der sich
 * aufziehen ließ und die Leiste falsch stehen ließ.
 */
class LeftSidebarPaneTest {

    @Test
    void aCollapsedSidebarHasNoDividerAndComesBackWithIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            LeftSidebarPane pane = new LeftSidebarPane(new JPanel(), new JPanel(), 280);
            assertThat(pane.getDividerSize()).isEqualTo(ComicDivider.THICKNESS);

            pane.toggle();
            assertThat(pane.isLeftCollapsed()).isTrue();
            assertThat(pane.hiddenByUser()).isTrue();
            assertThat(pane.getDividerSize()).as("kein Trenner, also nichts zum Aufziehen").isZero();
            assertThat(pane.getDividerLocation()).isZero();

            pane.toggle();
            assertThat(pane.isLeftCollapsed()).isFalse();
            assertThat(pane.hiddenByUser()).isFalse();
            assertThat(pane.getDividerSize()).isEqualTo(ComicDivider.THICKNESS);

            // Eine Perspektive ohne Leiste nimmt sie weg, ohne dass der Mensch sie zugeklappt hätte.
            pane.collapseLeft();
            assertThat(pane.hiddenByUser()).isFalse();
            assertThat(pane.getDividerSize()).isZero();

            // Auch nach einem Zuklappen durch den Menschen (etwa in den Einstellungen) gilt das Wegnehmen nicht
            // als seine Wahl: Sonst überschriebe es den gemerkten Zustand der Leiste davor.
            pane.openLeft();
            pane.collapseByUser();
            assertThat(pane.hiddenByUser()).isTrue();
            pane.collapseLeft();
            assertThat(pane.hiddenByUser()).isFalse();
        });
    }

    /**
     * Angelo 30.11.2026: Seitenleisten haben keine Höchstbreite. Nur die Arbeitsfläche daneben behält ihre kleinste
     * Breite; die Breite des Benutzers geht im schmalen Fenster nicht verloren.
     */
    @Test
    void aSidebarHasNoMaximumWidthButLeavesTheWorkspaceItsMinimum() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            java.util.List<Integer> remembered = new java.util.ArrayList<>();
            LeftSidebarPane pane = new LeftSidebarPane(new JPanel(), new JPanel(), 280);
            pane.setLeftWidthListener(remembered::add);
            pane.setPreferredLeftWidth(WIDE);

            pane.setSize(WIDE + WIDE, 400);
            pane.doLayout();
            assertThat(pane.getDividerLocation()).as("keine Höchstbreite").isEqualTo(WIDE);

            pane.setSize(WIDE, 400);
            pane.doLayout();
            assertThat(pane.getDividerLocation()).as("die Arbeitsfläche behält ihre kleinste Breite")
                    .isEqualTo(WIDE - pane.getDividerSize() - com.aresstack.spaceharvester.app.ui.Comic.WORKSPACE_MIN_WIDTH);
            assertThat(pane.getPreferredLeftWidth()).as("die Breite des Benutzers bleibt").isEqualTo(WIDE);
            assertThat(remembered).as("Einpassen ist kein Ziehen").isEmpty();

            pane.setSize(WIDE + WIDE, 400);
            pane.doLayout();
            assertThat(pane.getDividerLocation()).isEqualTo(WIDE);
        });
    }

    private static final int WIDE = 1500;
}
