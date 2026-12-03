package com.aresstack.spaceharvester.app.ui.deck.visual;

import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseWheelEvent;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Diagramm-Ansicht „Visuell“: Mermaid-Quelltext wird zum Bild mit Knoten, das Mausrad blättert, Strg zoomt. */
class MermaidDiagramPanelTest {

    private static final String FLOW = "graph TD\n  A[JOB1] --> B[STEP1]\n  B --> C[STEP2]\n";

    @Test
    void rendersFlowchartWithNodes() throws Exception {
        MermaidDiagramPanel panel = renderedPanel(FLOW);

        assertThat(panel.hasDiagram()).isTrue();
        assertThat(panel.getDiagram().getNodes()).extracting(n -> n.getLabel())
                .contains("JOB1", "STEP1", "STEP2");
        assertThat(panel.getSvg()).contains("<svg");
    }

    @Test
    void wheelScrollsAndControlWheelZooms() throws Exception {
        MermaidDiagramPanel panel = renderedPanel(FLOW);
        Component image = imagePanel(panel);
        double zoom = onEdt(panel::getZoom);

        SwingUtilities.invokeAndWait(() -> image.dispatchEvent(wheel(image, 0, -1)));
        assertThat(onEdt(panel::getZoom)).isEqualTo(zoom);

        SwingUtilities.invokeAndWait(() -> image.dispatchEvent(wheel(image, InputEvent.CTRL_DOWN_MASK, -1)));
        assertThat(onEdt(panel::getZoom)).isGreaterThan(zoom);
    }

    /**
     * UX-Manager 30.11.2026: Kommen die Titel der KI nachträglich, wird das Diagramm neu ausgelegt (Blöcke werden
     * breiter). Zoom und Ausschnitt bleiben, der gewählte Block steht danach an derselben Stelle, nichts springt an den
     * Anfang.
     */
    @Test
    void aNewVersionKeepsZoomAndTheChosenBlockInPlace() throws Exception {
        MermaidDiagramPanel panel = renderedPanel("graph TD\n  A[\"(1) …\"] --> B[\"(2) …\"]\n  B --> C[\"(3) …\"]\n");
        SwingUtilities.invokeAndWait(() -> {
            panel.markNodes(java.util.List.of("C"));
            imagePanel0(panel).dispatchEvent(wheel(imagePanel0(panel), InputEvent.CTRL_DOWN_MASK, -1));
        });
        java.awt.geom.Point2D before = onEdt(() -> panel.screenCenterOf("C"));
        double scale = onEdt(panel::scale);

        java.util.concurrent.CountDownLatch drawn = new java.util.concurrent.CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> panel.updateMermaidSource("graph TD\n  A[\"(1) Eingabedaten prüfen und "
                + "zählen\"] --> B[\"(2) Satzart erkennen und weiterleiten\"]\n  B --> C[\"(3) Ergebnis "
                + "schreiben\"]\n", drawn::countDown));
        assertThat(drawn.await(120, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        java.awt.geom.Point2D after = onEdt(() -> panel.screenCenterOf("C"));
        assertThat(onEdt(() -> panel.getDiagram().getNodes().stream()
                .filter(n -> n.getId().equals("A")).findFirst().orElseThrow().getLabel())).contains("Eingabedaten");
        assertThat(after.distance(before)).as("der gewählte Block bleibt an seiner Stelle").isLessThanOrEqualTo(1.0);
        assertThat(onEdt(panel::scale)).as("derselbe Maßstab, kein Einpassen")
                .isCloseTo(scale, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void aBlockChosenWhileTheNewVersionIsDrawnStaysChosen() throws Exception {
        // Codex-Hinweis zu #1855: die Auswahl vom Start des Zeichnens überschrieb einen späteren Klick
        MermaidDiagramPanel panel = renderedPanel("graph TD\n  A[\"(1) …\"] --> B[\"(2) …\"]\n  B --> C[\"(3) …\"]\n");
        java.util.concurrent.CountDownLatch drawn = new java.util.concurrent.CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            panel.markNodes(java.util.List.of("C"));
            panel.updateMermaidSource("graph TD\n  A[\"(1) Prüfen\"] --> B[\"(2) Weiterleiten\"]\n  B --> C[\"(3) Schreiben\"]\n",
                    drawn::countDown);
            panel.markNodes(java.util.List.of("A"));
        });
        assertThat(drawn.await(120, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(onEdt(() -> panel.getSelectedNode().getId())).isEqualTo("A");
        assertThat(onEdt(() -> panel.getSelectedNode().getLabel())).contains("Prüfen");
    }

    @Test
    void aNewVersionArrivingBeforeTheFirstPictureWaitsForIt() throws Exception {
        // Codex-Hinweis zu #1855: eine früh kommende Fassung überholte das erste Bild, das dann nie erschien
        java.util.concurrent.atomic.AtomicInteger firstPictures = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.CountDownLatch drawn = new java.util.concurrent.CountDownLatch(1);
        AtomicReference<MermaidDiagramPanel> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            MermaidDiagramPanel panel = new MermaidDiagramPanel(false);
            panel.setSize(800, 600);
            panel.doLayout();
            panel.setRenderedListener(firstPictures::incrementAndGet);
            panel.setMermaidSource("graph TD\n  A[\"(1) …\"] --> B[\"(2) …\"]\n");
            panel.updateMermaidSource("graph TD\n  A[\"(1) Prüfen\"] --> B[\"(2) Schreiben\"]\n", drawn::countDown);
            ref.set(panel);
        });
        assertThat(drawn.await(120, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        MermaidDiagramPanel panel = ref.get();
        assertThat(firstPictures.get()).as("das erste Bild stand").isEqualTo(1);
        assertThat(onEdt(() -> panel.getDiagram().getNodes().stream()
                .filter(n -> "A".equals(n.getId())).findFirst().orElseThrow().getLabel())).contains("Prüfen");
    }

    /** Die Sanduhr ist gezeichnet (kein Zeichen im Text), dreht sich und rieselt: jede Stellung sieht anders aus. */
    @Test
    void theHourglassIsDrawnAndChangesAlongItsTurn() {
        java.util.Set<String> pictures = new java.util.HashSet<>();
        for (double phase = 0; phase < 1; phase += 0.1) {
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(32, 32,
                    java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = image.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(java.awt.Color.BLACK);
            MermaidDiagramPanel.paintHourglass(g, 32, phase);
            g.dispose();
            int[] pixels = image.getRGB(0, 0, 32, 32, null, 0, 32);
            assertThat(java.util.Arrays.stream(pixels).filter(p -> (p >>> 24) != 0).count())
                    .as("Sanduhr bei " + phase + " ist gezeichnet").isGreaterThan(20);
            pictures.add(java.util.Arrays.toString(pixels));
        }
        assertThat(pictures).as("Stellungen der Sanduhr").hasSizeGreaterThan(6);
    }

    /** Die Sanduhr läuft nur, solange Knoten auf ihre Beschriftung warten. */
    @Test
    void theHourglassRunsOnlyWhileNodesAreWaiting() throws Exception {
        MermaidDiagramPanel panel = renderedPanel(FLOW);
        assertThat(onEdt(panel::hourglassRunning)).isFalse();

        SwingUtilities.invokeAndWait(() -> panel.setWaitingNodes(java.util.List.of("B")));
        assertThat(onEdt(panel::hourglassRunning)).isTrue();

        SwingUtilities.invokeAndWait(() -> panel.setWaitingNodes(java.util.List.of()));
        assertThat(onEdt(panel::hourglassRunning)).isFalse();
    }


    private static Component imagePanel0(MermaidDiagramPanel panel) {
        try {
            return imagePanel(panel);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static MermaidDiagramPanel renderedPanel(String source) throws Exception {
        AtomicReference<MermaidDiagramPanel> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            MermaidDiagramPanel panel = new MermaidDiagramPanel(false);
            panel.setSize(800, 600);
            panel.doLayout();
            panel.setMermaidSource(source);
            ref.set(panel);
        });
        MermaidDiagramPanel panel = ref.get();
        long until = System.currentTimeMillis() + 120_000;
        while (!onEdt(panel::hasDiagram) && System.currentTimeMillis() < until) {
            Thread.sleep(200);
        }
        return panel;
    }

    private static Component imagePanel(MermaidDiagramPanel panel) throws Exception {
        java.lang.reflect.Field field = MermaidDiagramPanel.class.getDeclaredField("imagePanel");
        field.setAccessible(true);
        return (JPanel) field.get(panel);
    }

    private static MouseWheelEvent wheel(Component source, int modifiers, int rotation) {
        return new MouseWheelEvent(source, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(), modifiers,
                100, 100, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, rotation);
    }

    private static <T> T onEdt(java.util.concurrent.Callable<T> call) throws Exception {
        AtomicReference<T> ref = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                ref.set(call.call());
            } catch (Exception e) {
                failure.set(e);
            }
        });
        if (failure.get() != null) {
            throw failure.get();
        }
        return ref.get();
    }
}
