package com.aresstack.spaceharvester.app.ui.controls;

import javax.swing.JComponent;
import javax.swing.JToolTip;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.MouseEvent;

/**
 * Hält den Tooltip unter der Maus weg. Swing setzt ihn 20 Pixel unter die Maus; ragt er dort über den unteren Rand des
 * Bildschirms (etwa an der Fußleiste eines maximierten Fensters), schiebt der {@link javax.swing.ToolTipManager} ihn
 * nach oben, auch über die Maus. Dann landet der nächste Klick im Tooltip-Fenster und blendet nur den Tooltip aus; erst
 * der zweite Klick erreicht den Knopf darunter (Angelo 04.12.2026: Kreispfeile „Klick: Änderungen aus der Quelle
 * nachholen“ brauchten einen Doppelklick). In diesem Fall steht der Tooltip stattdessen über der Maus.
 *
 * <p>Gedacht für {@link JComponent#getToolTipLocation(MouseEvent)}: {@code null} heißt Swings eigene Stelle.
 */
public final class TipAboveMouse {

    /** So weit setzt der {@link javax.swing.ToolTipManager} den Tooltip unter die Maus (fest in Swing). */
    static final int SWING_OFFSET_BELOW = 20;
    /** Abstand zwischen Tooltip-Unterkante und Mausspitze, wenn er darüber steht. */
    static final int GAP_ABOVE = 4;

    private TipAboveMouse() {
    }

    /** Die Stelle des Tooltips für {@code event} relativ zu {@code component}, oder {@code null} für Swings eigene. */
    public static Point location(JComponent component, MouseEvent event) {
        if (component == null || event == null || !component.isShowing()) {
            return null;
        }
        String text = component.getToolTipText(event);
        GraphicsConfiguration screen = component.getGraphicsConfiguration();
        if (text == null || text.isEmpty() || screen == null) {
            return null;
        }
        JToolTip tip = component.createToolTip();
        tip.setTipText(text);
        Point onScreen = event.getPoint();
        javax.swing.SwingUtilities.convertPointToScreen(onScreen, component);
        return location(event.getPoint(), onScreen, tip.getPreferredSize(), usable(screen));
    }

    /**
     * Reine Rechnung: {@code mouse} ist die Maus in Koordinaten der Komponente, {@code mouseOnScreen} dieselbe auf dem
     * Bildschirm, {@code tip} die Größe des Tooltips, {@code screen} der nutzbare Bildschirm (ohne Taskleiste).
     */
    static Point location(Point mouse, Point mouseOnScreen, Dimension tip, Rectangle screen) {
        int below = mouseOnScreen.y + SWING_OFFSET_BELOW;
        if (below + tip.height <= screen.y + screen.height) {
            return null;
        }
        return new Point(mouse.x, mouse.y - GAP_ABOVE - tip.height);
    }

    /** Der Bildschirm ohne Taskleiste, wie ihn auch der {@link javax.swing.ToolTipManager} rechnet. */
    private static Rectangle usable(GraphicsConfiguration screen) {
        Rectangle bounds = screen.getBounds();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(screen);
        return new Rectangle(bounds.x + insets.left, bounds.y + insets.top,
                bounds.width - insets.left - insets.right, bounds.height - insets.top - insets.bottom);
    }
}
