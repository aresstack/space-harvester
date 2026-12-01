package com.aresstack.enterpriseai.ui.comic.bubble;

import org.junit.Test;

import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;

import static org.junit.Assert.assertTrue;

/**
 * Der Titel der gelben Blase wird nie abgeschnitten, auch nicht auf skalierten Bildschirmen: Nach dem Auslegen
 * im Verlauf ist der Platz des Titels mindestens so breit wie der Titel bei 100, 125, 150 und 200 % gezeichnet
 * wird. Fall: „Internes Wissen durchsuchen“ war bei 200 % am letzten Buchstaben abgeschnitten.
 */
public class ActivityBubbleTitleTest {

    private static final double[] SCALES = {1d, 1.25d, 1.5d, 2d};

    @Test
    public void theTitleFitsAtEveryScreenScaleWithAndWithoutTimestamp() throws Exception {
        SwingUtilities.invokeAndWait(new Runnable() {
            public void run() {
                for (String title : new String[]{"Internes Wissen durchsuchen", "Werkzeugaufrufe",
                        "Antwort wird vorbereitet"}) {
                    for (int variant = 0; variant < 4; variant++) {
                        boolean stamp = variant % 2 == 1;
                        ThoughtBubbleTheme theme = ThoughtBubbleTheme.activity(BubblePalette.windowsPhoneInspired());
                        AgentActivityBubblePanel bubble = new AgentActivityBubblePanel(BubbleSide.LEFT,
                                variant < 2 ? theme : theme.plain(), title, "Liest ‚a‘");
                        try {
                            if (stamp) {
                                bubble.setHeaderTimestamp(0L);
                            }
                            bubble.setMaximumBubbleWidth(400);
                            JPanel transcript = new JPanel();
                            transcript.setLayout(new BoxLayout(transcript, BoxLayout.Y_AXIS));
                            transcript.add(new BubbleMessageRow(bubble, BubbleSide.LEFT));
                            transcript.setSize(460, 400);
                            layOut(transcript);
                            JLabel label = titleOf(bubble, title);
                            for (double scale : SCALES) {
                                double drawn = drawnWidth(label.getFont(), title, scale);
                                assertTrue(title + (stamp ? " mit Zeitstempel" : "") + " bei " + (int) (scale * 100)
                                                + " %: Platz " + label.getWidth() + " px, gezeichnet " + drawn + " px",
                                        label.getWidth() >= drawn);
                            }
                        } finally {
                            bubble.stopAnimation();
                        }
                    }
                }
            }
        });
    }

    /** So breit wird der Text auf einem Bildschirm dieser Skalierung gezeichnet, in logischen Pixeln. */
    private static double drawnWidth(Font font, String text, double scale) {
        double widest = 0d;
        for (boolean fractional : new boolean[]{false, true}) {
            FontRenderContext context = new FontRenderContext(AffineTransform.getScaleInstance(scale, scale), true,
                    fractional);
            widest = Math.max(widest, Math.max(font.getStringBounds(text, context).getWidth(),
                    new TextLayout(text, font, context).getBounds().getMaxX()));
        }
        return widest;
    }

    private static JLabel titleOf(Container container, String title) {
        for (Component child : container.getComponents()) {
            if (child instanceof JLabel && title.equals(((JLabel) child).getText())) {
                return (JLabel) child;
            }
            if (child instanceof Container) {
                JLabel found = titleOf((Container) child, title);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void layOut(Component component) {
        component.doLayout();
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                layOut(child);
            }
        }
    }
}
