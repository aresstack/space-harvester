package com.aresstack.spaceharvester.app.ui.markdown;

import com.aresstack.spaceharvester.application.diagrams.VectorDiagram;
import javax.swing.JOptionPane;
import javax.swing.SwingWorker;
import java.awt.Component;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/**
 * draw.io-Diagramme und SVG-Grafiken der Antwort als Vektor in den Diagramm-Betrachtern ({@link MermaidViewerPanel},
 * {@link MermaidViewerDialog}), wie der Bildbetrachter der Leseansicht sie zeichnet: Die Fläche zeichnet bei jedem
 * Zoom neu aus dem {@link VectorDiagram} statt ein Rasterbild fester Breite zu vergrößern, und Kopieren und Speichern
 * liefern das Bild in Exportgröße ({@link VectorDiagram#export}). Mermaid bleibt beim Rasterbild in hoher Auflösung.
 */
final class DiagramVector {

    private DiagramVector() {
    }

    /**
     * Liest das SVG abseits des EDT als Vektor; danach auf dem EDT {@code drawn}, oder {@code otherwise}, wenn es keins
     * gibt ({@code svg} ist {@code null}) oder es sich nicht als Vektor lesen lässt.
     */
    static void load(Callable<String> svg, Consumer<VectorDiagram> drawn, Runnable otherwise) {
        if (svg == null) {
            otherwise.run();
            return;
        }
        new SwingWorker<VectorDiagram, Void>() {
            @Override
            protected VectorDiagram doInBackground() throws Exception {
                String source = svg.call();
                return source == null ? null : VectorDiagram.of(source.getBytes(StandardCharsets.UTF_8)).orElse(null);
            }

            @Override
            protected void done() {
                VectorDiagram vector = null;
                try {
                    vector = get();
                } catch (Exception ignored) {
                    // kein Vektor: dann das Rasterbild
                }
                if (vector == null) {
                    otherwise.run();
                } else {
                    drawn.accept(vector);
                }
            }
        }.execute();
    }

    /**
     * Das Bild zum Kopieren oder Speichern: ein Vektor in Exportgröße (mindestens doppelte Eigengröße oder die
     * gezeigte, wenn weiter hineingezoomt ist), sonst das Rasterbild. Rechnet, also nicht auf dem EDT.
     */
    static BufferedImage exported(VectorDiagram vector, BufferedImage image, double zoom) {
        return vector != null ? vector.export(zoom) : image;
    }

    /** Legt das Bild ({@link #exported}) abseits des EDT gerastert in die Zwischenablage. */
    static void copy(Component parent, VectorDiagram vector, BufferedImage image, double zoom) {
        if (vector == null && image == null) {
            return;
        }
        new SwingWorker<BufferedImage, Void>() {
            @Override
            protected BufferedImage doInBackground() {
                return exported(vector, image, zoom);
            }

            @Override
            protected void done() {
                try {
                    Toolkit.getDefaultToolkit().getSystemClipboard()
                            .setContents(MermaidDiagramPanel.imageTransferable(get()), null);
                } catch (Exception | OutOfMemoryError ex) {
                    JOptionPane.showMessageDialog(parent, "Das Diagramm konnte nicht kopiert werden: " + reason(ex),
                            "Kopieren fehlgeschlagen", JOptionPane.WARNING_MESSAGE);
                }
            }
        }.execute();
    }

    /** Schreibt das Bild ({@link #exported}) abseits des EDT als PNG nach {@code target}. */
    static void save(Component parent, File target, VectorDiagram vector, BufferedImage image, double zoom) {
        if (vector == null && image == null) {
            return;
        }
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws java.io.IOException {
                javax.imageio.ImageIO.write(exported(vector, image, zoom), "png", target);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                } catch (Exception | OutOfMemoryError ex) {
                    JOptionPane.showMessageDialog(parent, "Das Diagramm konnte nicht gespeichert werden: "
                            + reason(ex), "Speichern fehlgeschlagen", JOptionPane.WARNING_MESSAGE);
                }
            }
        }.execute();
    }

    /** Der Grund eines Fehlers ohne die Hülle des SwingWorkers. */
    private static String reason(Throwable error) {
        Throwable cause = error instanceof ExecutionException && error.getCause() != null ? error.getCause() : error;
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }
}
