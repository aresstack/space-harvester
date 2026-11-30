package com.aresstack.enterpriseai.ui.comic.control;

import com.aresstack.enterpriseai.ui.comic.theme.ComicPalette;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Release before the hold time minimizes, a full hold requests closing after the current event with the button
 * already released; hover shows the minimize glyph and the hold tooltip.
 */
public class ComicWindowHoldCloseButtonTest {

    private final AtomicInteger minimized = new AtomicInteger();
    private final AtomicInteger closed = new AtomicInteger();
    private final AtomicInteger hold = new AtomicInteger(250);
    private final AtomicReference<ComicWindowHoldCloseButton> button =
            new AtomicReference<ComicWindowHoldCloseButton>();

    @Test
    public void clickMinimizesAndHoldCloses() throws Exception {
        onEdt(new Runnable() {
            public void run() {
                ComicWindowHoldCloseButton b = create();
                assertEquals("Gedrückt halten zum Schließen", b.getToolTipText());
                b.getModel().setRollover(true);
                assertTrue(b.showsMinimize());

                b.doClick();
                assertEquals(1, minimized.get());
                assertEquals(0, closed.get());

                b.startHold();
                b.getModel().setArmed(true);
                b.getModel().setPressed(true);
                b.completeHold();
                // Closing is requested only after this event, so a confirmation opens with the button released.
                assertEquals(0, closed.get());
                assertFalse(b.getModel().isPressed());
                assertFalse(b.getModel().isArmed());
                assertEquals(0f, b.holdProgress(), 0f);
            }
        });
        onEdt(new Runnable() {
            public void run() {
                assertEquals(1, closed.get());
                // The release after the completed hold neither clicks nor minimizes.
                button.get().getModel().setPressed(false);
                assertEquals(1, minimized.get());
                button.get().doClick(); // a later click without a new press after the hold is ignored once
                assertEquals(1, minimized.get());
            }
        });
    }

    @Test
    public void holdTimeIsReadOnEveryPress() throws Exception {
        onEdt(new Runnable() {
            public void run() {
                ComicWindowHoldCloseButton b = create();
                hold.set(5_000);
                b.startHold();
                b.completeHold();
                hold.set(1);
                b.startHold();
                b.completeHold();
            }
        });
        onEdt(new Runnable() {
            public void run() {
                assertEquals(2, closed.get());
                assertEquals(0, minimized.get());
            }
        });
    }

    @Test
    public void withoutSettingTheDefaultHoldTimeApplies() throws Exception {
        onEdt(new Runnable() {
            public void run() {
                ComicWindowHoldCloseButton b = new ComicWindowHoldCloseButton(ComicPalette.defaultPalette(),
                        minimized::incrementAndGet, closed::incrementAndGet, 24);
                b.startHold();
                b.completeHold();
            }
        });
        onEdt(new Runnable() {
            public void run() {
                assertEquals(1, closed.get());
            }
        });
    }

    private ComicWindowHoldCloseButton create() {
        ComicWindowHoldCloseButton b = new ComicWindowHoldCloseButton(ComicPalette.defaultPalette(),
                minimized::incrementAndGet, closed::incrementAndGet, 24, hold::get);
        button.set(b);
        return b;
    }

    private static void onEdt(Runnable step) throws Exception {
        SwingUtilities.invokeAndWait(step);
    }

    /**
     * A hold counts from the press and release event times, not from when the (possibly busy) event dispatch thread
     * gets to them: events handled late after a long hold still close, a short hold still only minimizes.
     */
    @Test
    public void holdIsMeasuredByEventTimesSoABusyDispatchThreadDoesNotTurnItIntoAMinimize() throws Exception {
        final AtomicInteger minimized = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final ComicWindowHoldCloseButton[] holder = new ComicWindowHoldCloseButton[1];
        SwingUtilities.invokeAndWait(new Runnable() {
            public void run() {
                holder[0] = new ComicWindowHoldCloseButton(ComicPalette.defaultPalette(), minimized::incrementAndGet,
                        closed::incrementAndGet, 24, () -> 400);
                holder[0].setSize(24, 24);
            }
        });
        ComicWindowHoldCloseButton button = holder[0];
        long start = System.currentTimeMillis() - 5000;

        // pressed and released 600 ms apart by the clock of the events, both handled at once (late)
        post(button, java.awt.event.MouseEvent.MOUSE_PRESSED, start);
        post(button, java.awt.event.MouseEvent.MOUSE_RELEASED, start + 600);
        flush();
        assertEquals("a long hold closes even when its events are handled late", 1, closed.get());
        assertEquals(0, minimized.get());

        // 100 ms apart: a short press only minimizes
        post(button, java.awt.event.MouseEvent.MOUSE_PRESSED, start + 1000);
        post(button, java.awt.event.MouseEvent.MOUSE_RELEASED, start + 1100);
        flush();
        assertEquals(1, closed.get());
        assertEquals(1, minimized.get());
    }

    private static void post(ComicWindowHoldCloseButton button, int id, long when) {
        java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(new java.awt.event.MouseEvent(button, id,
                when, id == java.awt.event.MouseEvent.MOUSE_PRESSED ? java.awt.event.InputEvent.BUTTON1_DOWN_MASK : 0,
                10, 10, 1, false, java.awt.event.MouseEvent.BUTTON1));
    }

    private static void flush() throws Exception {
        SwingUtilities.invokeAndWait(new Runnable() {
            public void run() {
            }
        });
        SwingUtilities.invokeAndWait(new Runnable() {
            public void run() {
            }
        });
    }
}
