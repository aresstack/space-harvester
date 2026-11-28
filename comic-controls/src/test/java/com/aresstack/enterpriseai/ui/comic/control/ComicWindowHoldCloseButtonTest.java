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
}
