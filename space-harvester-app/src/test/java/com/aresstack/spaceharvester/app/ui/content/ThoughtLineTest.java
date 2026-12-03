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
 * auf und wieder zu, der Komet zieht durch die Überschrift selbst (Angelo 03.12.2026) und hält mit der Antwort an.
 * Legt dazu Bilder mit erfundenen Daten unter build/thought-line ab: gleich nach dem Senden, Werkzeugblase mit
 * Gedankenzeile, Gedanken aufgeklappt.
 */
class ThoughtLineTest {

    private static final String THOUGHT = "Der Nutzer fragt nach dem Nachtlauf. Ich suche zuerst intern nach "
            + "„Nachtlauf Spool“ und lese dann die Betriebsanleitung, weil dort die Abbruchgründe stehen. Danach prüfe "
            + "ich, ob der Spool-Grenzwert in der Konfiguration steht.";
    /** Mitten im Lauf: Der Komet steht in der Mitte seines Weges. */
    private static final long MID_SWEEP = ThoughtLine.SWEEP_MILLIS / 2;
    /** Ein Farbkanal bei Weiß; die Bilder der Tests sind grau auf weiß, ein Kanal genügt. */
    private static final int WHITE_LEVEL = 0xFF;
    /** In der Pause am Rand ist kein Komet zu sehen. */
    private static final long IN_PAUSE = ThoughtLine.SWEEP_MILLIS + ThoughtLine.PAUSE_MILLIS / 2;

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

    /**
     * Angelo 01.12.2026: ein einzelner Komet wie bei den klassischen Fortschrittsleisten, sanft anfahren, in der Mitte
     * schneller, am Ende abbremsen, kurz am Rand verweilen; ruhig, höchstens etwa einmal je Sekunde.
     */
    @Test
    void theCometStartsGentlyRunsFasterInTheMiddleSlowsDownAndPausesAtTheEdge() {
        int step = ThoughtLine.SWEEP_MILLIS / 10;
        float start = ThoughtLine.cometPosition(step) - ThoughtLine.cometPosition(0);
        float middle = ThoughtLine.cometPosition(ThoughtLine.SWEEP_MILLIS / 2 + step / 2)
                - ThoughtLine.cometPosition(ThoughtLine.SWEEP_MILLIS / 2 - step / 2);
        float end = ThoughtLine.cometPosition(ThoughtLine.SWEEP_MILLIS - 1)
                - ThoughtLine.cometPosition(ThoughtLine.SWEEP_MILLIS - 1 - step);
        assertThat(middle).as("in der Mitte schneller als am Anfang").isGreaterThan(2 * start);
        assertThat(middle).as("in der Mitte schneller als am Ende").isGreaterThan(2 * end);
        assertThat(ThoughtLine.cometPosition(0)).isEqualTo(0f);
        assertThat(ThoughtLine.cometPosition(ThoughtLine.SWEEP_MILLIS + 1)).as("Pause am Rand").isEqualTo(-1f);
        assertThat(ThoughtLine.cometPosition(ThoughtLine.SWEEP_MILLIS + ThoughtLine.PAUSE_MILLIS))
                .as("danach fährt er wieder von vorne an").isEqualTo(0f);
        assertThat(ThoughtLine.SWEEP_MILLIS + ThoughtLine.PAUSE_MILLIS).as("ruhig: höchstens ein Lauf je Sekunde")
                .isGreaterThanOrEqualTo(1000);
    }

    /**
     * JFR 01.12.2026: Jedes Gedanken-Stück vermaß über {@code revalidate()} den ganzen Verlauf neu. Zugeklappt bleibt
     * die Zeile einzeilig, also bleibt das Layout gültig. Seit der Komet durch die Schrift zieht (Angelo 03.12.2026),
     * ändert auch das Ende des Denkens die Höhe nicht mehr; nur die Leiste ohne Gedanken gibt ihre Höhe frei.
     */
    @Test
    void furtherThoughtsKeepTheLayoutValidWhileCollapsed() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ThoughtLine line = new ThoughtLine();
            int[] requests = {0};
            javax.swing.RepaintManager previous = javax.swing.RepaintManager.currentManager(line);
            javax.swing.RepaintManager.setCurrentManager(new javax.swing.RepaintManager() {
                @Override
                public void addInvalidComponent(javax.swing.JComponent component) {
                    if (component == line) {
                        requests[0]++;
                    }
                }
            });
            JPanel parent = new JPanel(null);
            parent.add(line);
            try {
                line.append("Erster Gedanke.");
                line.setSize(400, line.preferredHeightForWidth(400));
                int first = requests[0];
                for (int i = 0; i < 200; i++) {
                    line.append(" Noch ein Gedanke " + i + ".");
                }
                assertThat(requests[0]).as("kein Neuvermessen je Stück").isEqualTo(first);
            } finally {
                javax.swing.RepaintManager.setCurrentManager(previous);
            }
            int height = line.preferredHeightForWidth(400);
            line.stop();
            assertThat(line.preferredHeightForWidth(400)).as("keine eigene Leiste unter der Schrift").isEqualTo(height);
            ThoughtLine bar = new ThoughtLine();
            int working = bar.preferredHeightForWidth(400);
            bar.stop();
            assertThat(bar.preferredHeightForWidth(400)).as("ohne Gedanken: die Leiste gibt ihre Höhe frei")
                    .isEqualTo(working - ThoughtLine.BAR_HEIGHT);
        });
    }

    /**
     * Angelo 03.12.2026: Die Schrift selbst ist die Fortschrittsanzeige, keine eigene Leiste mehr darunter. Der Komet
     * hellt die grauen Buchstaben der Überschrift dort auf, wo er gerade steht („weiß“, nicht schwarz), und wandert mit
     * der Zeit nach hinten; in der Pause und nach dem Ende steht die Schrift ruhig.
     */
    @Test
    void theCometRunsThroughTheLettersOfTheHeadline() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            long[] now = {IN_PAUSE};
            ThoughtLine line = new ThoughtLine(() -> now[0]);
            line.append(THOUGHT);
            line.setForeground(java.awt.Color.BLACK);
            line.setSize(400, line.preferredHeightForWidth(400));
            BufferedImage calm = paint(line);
            now[0] = ThoughtLine.SWEEP_MILLIS / 4;
            BufferedImage early = paint(line);
            now[0] = ThoughtLine.SWEEP_MILLIS * 3L / 4;
            BufferedImage late = paint(line);
            int[] earlySpan = changedColumns(calm, early);
            int[] lateSpan = changedColumns(calm, late);
            assertThat(earlySpan).as("im Lauf hellen sich Buchstaben auf").isNotNull();
            assertThat(lateSpan).isNotNull();
            assertThat(lateSpan[0]).as("der Komet ist weitergezogen").isGreaterThan(earlySpan[1]);
            assertThat(ink(early, earlySpan)).as("im Kometen heller als die graue Schrift, nie dunkler")
                    .isLessThan(ink(calm, earlySpan));
            assertThat(darkest(early)).as("nirgends dunkler als die ruhige Schrift").isGreaterThanOrEqualTo(darkest(calm));
            assertThat(inkedRows(calm)).as("keine Leiste unter der Schrift").isEqualTo(inkedRows(early));
            line.stop();
            now[0] = MID_SWEEP;
            assertThat(changedColumns(calm, paint(line))).as("nach dem Ende ruhig").isNull();
        });
    }

    /** Angelo 03.12.2026: Aufgeklappt zieht der Komet nur durch die oberste Zeile, der Text darunter bleibt ruhig. */
    @Test
    void expandedOnlyTheTopLineCarriesTheComet() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            long[] now = {IN_PAUSE};
            ThoughtLine line = new ThoughtLine(() -> now[0]);
            line.append(THOUGHT);
            line.setForeground(java.awt.Color.BLACK);
            line.setSize(400, 40);
            int collapsed = line.preferredHeightForWidth(400);
            click(line);
            line.setSize(400, line.preferredHeightForWidth(400));
            int rowHeight = line.getFontMetrics(javax.swing.UIManager.getFont("Label.font")).getHeight();
            assertThat(line.getHeight()).as("mehrere Zeilen").isGreaterThan(3 * rowHeight);
            BufferedImage calm = paint(line);
            now[0] = MID_SWEEP;
            BufferedImage running = paint(line);
            // Zugeklappt steht genau eine Zeile zwischen gleichen Rändern: Daraus ergibt sich ihre Unterkante.
            int firstRowBottom = (collapsed + rowHeight) / 2;
            boolean top = false;
            for (int y = 0; y < calm.getHeight(); y++) {
                for (int x = 0; x < calm.getWidth(); x++) {
                    if (calm.getRGB(x, y) != running.getRGB(x, y)) {
                        assertThat(y).as("nur die oberste Zeile verändert sich").isLessThan(firstRowBottom);
                        top = true;
                    }
                }
            }
            assertThat(top).as("die oberste Zeile trägt den Kometen").isTrue();
        });
    }

    private static BufferedImage paint(ThoughtLine line) {
        BufferedImage image = new BufferedImage(line.getWidth(), line.getHeight(), BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = image.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        line.paint(g);
        g.dispose();
        return image;
    }

    /** Erste und letzte Spalte, in der sich zwei Bilder unterscheiden, oder {@code null}. */
    private static int[] changedColumns(BufferedImage a, BufferedImage b) {
        int first = -1;
        int last = -1;
        for (int x = 0; x < a.getWidth(); x++) {
            for (int y = 0; y < a.getHeight(); y++) {
                if (a.getRGB(x, y) != b.getRGB(x, y)) {
                    first = first < 0 ? x : first;
                    last = x;
                    break;
                }
            }
        }
        return first < 0 ? null : new int[]{first, last};
    }

    /** Wie viel Farbe in den Spalten auf dem weißen Grund liegt: je weniger, desto heller die Schrift. */
    private static long ink(BufferedImage image, int[] columns) {
        long ink = 0;
        for (int x = columns[0]; x <= columns[1]; x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                ink += WHITE_LEVEL - (image.getRGB(x, y) & WHITE_LEVEL);
            }
        }
        return ink;
    }

    /** Der dunkelste Punkt des Bildes. */
    private static int darkest(BufferedImage image) {
        int darkest = WHITE_LEVEL;
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                darkest = Math.min(darkest, image.getRGB(x, y) & WHITE_LEVEL);
            }
        }
        return darkest;
    }

    /** Zeilen des Bildes, in denen überhaupt etwas gezeichnet ist: eine Leiste unter der Schrift käme hinzu. */
    private static int inkedRows(BufferedImage image) {
        int rows = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                    rows++;
                    break;
                }
            }
        }
        return rows;
    }


    /** Ein „…“ im Gedankentext ist keine Kürzung; Leerraum vorn kostet keinen Platz (Review #1927). */
    @Test
    void theCollapsedLineFollowsTextEndingInAnEllipsisAndSkipsLeadingWhitespace() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FontMetrics metrics = new ThoughtLine().getFontMetrics(javax.swing.UIManager.getFont("Label.font"));
            ThoughtLine line = new ThoughtLine();
            line.append("Hmm…");
            assertThat(line.head(metrics, 300)).isEqualTo("Hmm…");
            line.append(" weiter.");
            assertThat(line.head(metrics, 300)).isEqualTo("Hmm… weiter.");
            ThoughtLine spaced = new ThoughtLine();
            spaced.append(" ".repeat(150) + "Ich prüfe   die\nDoku.");
            assertThat(spaced.head(metrics, 300)).isEqualTo("Ich prüfe die Doku.");
            spaced.stop();
            line.stop();
        });
    }

    @Test
    void picturesOfTheThreeStates() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BubblePalette palette = BubblePalette.windowsPhoneInspired();
            // 1. gleich nach dem Senden: Frage, darunter die Leiste mit dem Kometen
            JPanel sent = transcript();
            sent.add(question(palette));
            ThoughtLine bar = new ThoughtLine(() -> MID_SWEEP);
            sent.add(bar);
            shot(sent, "1-gesendet");
            bar.stop();

            // 2. Werkzeugblase mit Gedankenzeile (zugeklappt, der Komet zieht durch die Schrift)
            JPanel tools = transcript();
            tools.add(question(palette));
            ThoughtLine thinking = new ThoughtLine(() -> MID_SWEEP);
            thinking.append(THOUGHT);
            tools.add(thinking);
            AgentActivityBubblePanel bubble = new AgentActivityBubblePanel(BubbleSide.LEFT,
                    com.aresstack.enterpriseai.ui.comic.bubble.ThoughtBubbleTheme.activity(palette).plain(),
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
