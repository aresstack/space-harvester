package com.aresstack.spaceharvester.app.ui.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel;
import com.aresstack.enterpriseai.ui.comic.bubble.BubbleMessageRow;
import com.aresstack.enterpriseai.ui.comic.bubble.BubblePalette;
import com.aresstack.enterpriseai.ui.comic.bubble.BubbleSide;
import com.aresstack.enterpriseai.ui.comic.bubble.SpeechBubblePanel;
import java.awt.Component;
import java.awt.FontMetrics;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.BoxLayout;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/**
 * Die Gedankenzeile (Angelo 30.11.2026, UX): nur echter Gedankentext, zugeklappt der Anfang mit „…“, ein Klick klappt
 * auf und wieder zu, der Schimmer hält mit der Antwort an. Legt dazu Bilder mit erfundenen Daten unter
 * build/thought-line ab: gleich nach dem Senden, Werkzeugblase mit Gedankenzeile, Gedanken aufgeklappt.
 */
class ThoughtLineTest {

    private static final String THOUGHT = "Der Nutzer fragt nach dem Nachtlauf. Ich suche zuerst intern nach "
            + "„Nachtlauf Spool“ und lese dann die Betriebsanleitung, weil dort die Abbruchgründe stehen. Danach prüfe "
            + "ich, ob der Spool-Grenzwert in der Konfiguration steht.";

    @Test
    void theLineShowsTheStartOfTheThoughtExpandsOnClickAndStopsShimmering() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ThoughtLine line = new ThoughtLine();
            assertThat(line.thinking()).isTrue();
            assertThat(line.hasText()).isFalse();
            assertThat(line.getToolTipText()).as("ohne Gedanken nichts aufzuklappen").isNull();
            line.append(THOUGHT);
            assertThat(line.getToolTipText()).isEqualTo(ThoughtLine.EXPAND);
            line.setSize(400, 40);
            FontMetrics metrics = line.getFontMetrics(javax.swing.UIManager.getFont("Label.font"));
            String shown = ThoughtLine.head(THOUGHT, metrics, 200);
            assertThat(shown).startsWith("Der Nutzer fragt").endsWith("…");
            assertThat(metrics.stringWidth(shown)).isLessThanOrEqualTo(200);
            int collapsed = line.preferredHeightForWidth(400);
            click(line);
            assertThat(line.getToolTipText()).isEqualTo(ThoughtLine.COLLAPSE);
            assertThat(line.preferredHeightForWidth(400)).as("aufgeklappt mehrzeilig").isGreaterThan(collapsed);
            click(line);
            assertThat(line.preferredHeightForWidth(400)).isEqualTo(collapsed);
            line.stop();
            assertThat(line.thinking()).isFalse();
            assertThat(line.text()).isEqualTo(THOUGHT);
        });
    }

    /**
     * Angelo 30.11.2026 („die ganze UI hängt“): Wird der Zug vom Verlauf gelöst, bevor die Antwort schreibt, endet er
     * ohne {@link ThoughtLine#stop()}. Der Schimmer hält trotzdem an, sobald die Zeile den Verlauf verlässt, und läuft
     * nur weiter, wenn sie zurückkommt, solange das Modell noch denkt.
     */
    @Test
    void theShimmerStopsWhenTheLineLeavesTheTranscript() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel transcript = new JPanel();
            ThoughtLine line = new ThoughtLine();
            transcript.add(line);
            transcript.addNotify();
            assertThat(line.shimmering()).isTrue();
            transcript.remove(line);
            assertThat(line.shimmering()).as("nach dem Verlassen des Verlaufs kein Zeitgeber mehr").isFalse();
            transcript.add(line);
            assertThat(line.shimmering()).as("zurück im Verlauf, das Modell denkt noch").isTrue();
            line.stop();
            transcript.remove(line);
            transcript.add(line);
            assertThat(line.shimmering()).as("nach dem Ende schimmert nichts mehr").isFalse();
            transcript.removeNotify();
        });
    }

    @Test
    void picturesOfTheThreeStates() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BubblePalette palette = BubblePalette.windowsPhoneInspired();
            // 1. gleich nach dem Senden: Frage, darunter der schimmernde Balken
            JPanel sent = transcript();
            sent.add(question(palette));
            ThoughtLine bar = new ThoughtLine();
            sent.add(bar);
            shot(sent, "1-gesendet");
            bar.stop();

            // 2. Werkzeugblase mit Gedankenzeile (zugeklappt, schimmert)
            JPanel tools = transcript();
            tools.add(question(palette));
            ThoughtLine thinking = new ThoughtLine();
            thinking.append(THOUGHT);
            tools.add(thinking);
            AgentActivityBubblePanel bubble = new AgentActivityBubblePanel(BubbleSide.LEFT, palette,
                    KnowledgeCard.KNOWLEDGE_TITLE, "Interne Suche nach ‚Nachtlauf Spool‘\nLiest ‚Betriebsanleitung "
                    + "Nachtlauf‘");
            bubble.setMaximumBubbleWidth(400);
            BubbleMessageRow row = new BubbleMessageRow(bubble, BubbleSide.LEFT);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            tools.add(row);
            shot(tools, "2-werkzeugblase");

            // 3. Gedanken aufgeklappt
            JPanel open = transcript();
            open.add(question(palette));
            ThoughtLine expanded = new ThoughtLine();
            expanded.append(THOUGHT);
            expanded.stop();
            open.add(expanded);
            expanded.setSize(460, 40);
            click(expanded);
            shot(open, "3-aufgeklappt");
            thinking.stop();
            bubble.stopAnimation();
        });
        assertThat(Path.of("build", "thought-line", "3-aufgeklappt.png")).exists();
    }

    private static JPanel transcript() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(javax.swing.UIManager.getColor("Panel.background"));
        return panel;
    }

    private static Component question(BubblePalette palette) {
        SpeechBubblePanel bubble = new SpeechBubblePanel(BubbleSide.RIGHT, palette.getUserBackground(),
                palette.getUserForeground(), "Du", "Warum bricht der Nachtlauf ab?");
        bubble.setMaximumBubbleWidth(400);
        BubbleMessageRow row = new BubbleMessageRow(bubble, BubbleSide.RIGHT);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        return row;
    }

    private static void click(ThoughtLine line) {
        line.dispatchEvent(new java.awt.event.MouseEvent(line, java.awt.event.MouseEvent.MOUSE_CLICKED,
                System.currentTimeMillis(), 0, 5, 5, 1, false, java.awt.event.MouseEvent.BUTTON1));
    }

    private static void shot(JPanel panel, String name) {
        try {
            panel.setSize(460, 10);
            panel.invalidate();
            panel.validate();
            int height = panel.getPreferredSize().height;
            panel.setSize(460, height);
            panel.invalidate();
            panel.validate();
            layoutAll(panel);
            BufferedImage image = new BufferedImage(panel.getWidth() * 2, panel.getHeight() * 2,
                    BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = image.createGraphics();
            g.scale(2, 2);
            panel.paint(g);
            g.dispose();
            Path dir = Files.createDirectories(Path.of("build", "thought-line"));
            javax.imageio.ImageIO.write(image, "png", dir.resolve(name + ".png").toFile());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void layoutAll(Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) {
                layoutAll(child);
            }
        }
    }
}
