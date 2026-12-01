package com.aresstack.enterpriseai.ui.comic.bubble;

import org.junit.Test;

import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Eine schlichte Karte zeichnet statt des Zahnrads ein eigenes Symbol, etwa das des Werkzeugs; null bringt das Zahnrad zurück. */
public class ActivitySymbolTest {

    @Test
    public void thePlainCardPaintsItsOwnSymbolInsteadOfTheGear() throws Exception {
        SwingUtilities.invokeAndWait(new Runnable() {
            public void run() {
                final int[] painted = {0, 0};
                AgentActivityBubblePanel card = new AgentActivityBubblePanel(BubbleSide.LEFT,
                        ThoughtBubbleTheme.activity(BubblePalette.windowsPhoneInspired()).plain(), "Interne Suche",
                        "Suche nach ‚a‘");
                try {
                    card.setActivitySymbol(new ActivitySymbol() {
                        public void paint(Graphics2D graphics, int size, Color color) {
                            painted[0]++;
                            painted[1] = size;
                        }
                    });
                    render(card);
                    assertEquals("das Symbol wird einmal gezeichnet", 1, painted[0]);
                    assertTrue("in der Höhe der Titelschrift", painted[1] >= 10);
                    card.setActivitySymbol(null);
                    render(card);
                    assertEquals("ohne Symbol wieder das Zahnrad", 1, painted[0]);
                } finally {
                    card.stopAnimation();
                }
            }
        });
    }

    @Test
    public void aPlainCardWithoutTextIsJustItsTitleLine() throws Exception {
        SwingUtilities.invokeAndWait(new Runnable() {
            public void run() {
                ThoughtBubbleTheme theme = ThoughtBubbleTheme.activity(BubblePalette.windowsPhoneInspired());
                AgentActivityBubblePanel empty = new AgentActivityBubblePanel(BubbleSide.LEFT, theme.plain(),
                        "Interne Suche", "");
                AgentActivityBubblePanel text = new AgentActivityBubblePanel(BubbleSide.LEFT, theme.plain(),
                        "Interne Suche", "Liest ‚a‘");
                try {
                    assertTrue("ohne Text keine leere Zeile: " + empty.getPreferredSize().height + " < "
                                    + text.getPreferredSize().height,
                            empty.getPreferredSize().height < text.getPreferredSize().height);
                } finally {
                    empty.stopAnimation();
                    text.stopAnimation();
                }
            }
        });
    }

    private static void render(AgentActivityBubblePanel card) {
        card.setSize(card.getPreferredSize());
        layOut(card);
        BufferedImage image = new BufferedImage(card.getWidth(), card.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        card.printAll(graphics);
        graphics.dispose();
    }

    private static void layOut(java.awt.Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container) {
            for (java.awt.Component child : ((java.awt.Container) component).getComponents()) {
                layOut(child);
            }
        }
    }
}
