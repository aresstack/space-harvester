package com.aresstack.enterpriseai.ui.comic.bubble;

import org.junit.Test;

import javax.swing.SwingUtilities;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Die Zeile vermisst die Blase mit {@code setSize(Breite, Short.MAX_VALUE)} und legt sie danach in ihrer echten Höhe
 * an; jeder Layoutlauf ändert die Höhe also zweimal. Löste das ein neues Layout aus, lief es endlos auf dem
 * Event-Thread, solange die Blase zu sehen war (Messung 01.12.2026). Nur eine neue Breite vermisst neu.
 */
public class ActivityBubbleLayoutLoopTest {

    @Test
    public void onlyAWidthChangeAsksForANewLayout() throws Exception {
        SwingUtilities.invokeAndWait(new Runnable() {
            public void run() {
                ThoughtBubbleTheme theme = ThoughtBubbleTheme.activity(BubblePalette.windowsPhoneInspired());
                check(new AgentActivityBubblePanel(BubbleSide.LEFT, theme, "Wissen wird gesucht", "Suche nach ‚a‘"));
                check(new AgentActivityBubblePanel(BubbleSide.LEFT, theme.plain(), "Wissen wird gesucht",
                        "Suche nach ‚a‘"));
            }
        });
    }

    private static void check(final AgentActivityBubblePanel bubble) {
        final int[] requests = {0};
        javax.swing.RepaintManager previous = javax.swing.RepaintManager.currentManager(bubble);
        javax.swing.RepaintManager.setCurrentManager(new javax.swing.RepaintManager() {
            @Override
            public void addInvalidComponent(javax.swing.JComponent component) {
                if (component == bubble) {
                    requests[0]++;
                }
            }
        });
        javax.swing.JPanel parent = new javax.swing.JPanel(null);
        parent.add(bubble);
        try {
            bubble.setSize(300, 80);
            dispatchResize(bubble);
            int first = requests[0];
            for (int pass = 0; pass < 5; pass++) {
                bubble.setSize(300, Short.MAX_VALUE);
                dispatchResize(bubble);
                bubble.setSize(300, 80);
                dispatchResize(bubble);
            }
            assertTrue("eine neue Höhe vermisst nicht neu", requests[0] == first);
            bubble.setSize(260, 80);
            dispatchResize(bubble);
            assertFalse("eine neue Breite vermisst neu", requests[0] == first);
        } finally {
            javax.swing.RepaintManager.setCurrentManager(previous);
            bubble.stopAnimation();
        }
    }

    private static void dispatchResize(AgentActivityBubblePanel bubble) {
        bubble.dispatchEvent(new java.awt.event.ComponentEvent(bubble, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
    }
}
