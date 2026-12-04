package com.aresstack.spaceharvester.app.ui.controls;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import org.junit.jupiter.api.Test;

/** Der Tooltip steht nie unter der Maus, sonst schluckt er den nächsten Klick (Angelo 04.12.2026). */
class TipAboveMouseTest {

    private static final Rectangle SCREEN = new Rectangle(0, 0, 1280, 800);
    private static final Dimension TIP = new Dimension(380, 17);

    @Test
    void swingKeepsItsPlaceWhenTheTipFitsBelowTheMouse() {
        assertThat(TipAboveMouse.location(new Point(10, 10), new Point(354, 300), TIP, SCREEN)).isNull();
        // Genau bis zum Rand passt er noch.
        int lastFitting = SCREEN.height - TIP.height - TipAboveMouse.SWING_OFFSET_BELOW;
        assertThat(TipAboveMouse.location(new Point(10, 10), new Point(354, lastFitting), TIP, SCREEN)).isNull();
    }

    @Test
    void atTheBottomEdgeTheTipGoesAboveTheMouseInsteadOfOverIt() {
        // Die Lage aus dem nachgestellten Fehler: Maus auf y=791, Swing hätte den Tooltip auf 783..800 geschoben.
        Point mouse = new Point(14, 13);
        Point place = TipAboveMouse.location(mouse, new Point(354, 791), TIP, SCREEN);
        assertThat(place).isEqualTo(new Point(14, 13 - TipAboveMouse.GAP_ABOVE - TIP.height));
        int tipBottomOnScreen = 791 + (place.y - mouse.y) + TIP.height;
        assertThat(tipBottomOnScreen).isLessThan(791);
    }

    @Test
    void theTaskbarCountsAsEdge() {
        Rectangle aboveTaskbar = new Rectangle(0, 0, 1280, 760);
        assertThat(TipAboveMouse.location(new Point(0, 0), new Point(0, 730), TIP, SCREEN)).isNull();
        assertThat(TipAboveMouse.location(new Point(0, 0), new Point(0, 730), TIP, aboveTaskbar)).isNotNull();
    }
}
