package com.aresstack.spaceharvester.application.diagrams;

import com.aresstack.spaceharvester.document.AresStackMermaidImageRenderer;
import com.aresstack.spaceharvester.document.DrawioDiagramRenderer;
import com.aresstack.spaceharvester.document.SvgImageRenderer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import javax.imageio.ImageIO;

/**
 * Diagramm-Rendering des Core (#190): draw.io ({@code mxfile}) wird SVG über drawio-java, Mermaid wird PNG über
 * mermaid-java, beides offline und mit denselben Renderern wie der Enterprise AI Client. Eingabe sind die Quelldaten
 * aus dem Datenbestand, nie eine Adresse; der Dienst ruft nichts ab. Die textuelle Quelle bleibt für Suche und KI
 * maßgeblich, die Grafik ist nur Darstellung. Word, PDF und Markdown nutzen ihn; die Leseansicht kann es ebenso.
 */
public final class Diagrams {

    public static final String SVG = "image/svg+xml";
    public static final String PNG = "image/png";
    private static final String DRAWIO_SUFFIX = ".drawio";
    /** Breite, in der Mermaid gezeichnet wird (wie {@code ExportGraphics}). */
    private static final int MERMAID_WIDTH = 1200;
    /** Wie SVG-Bilder im Export ({@code ExportGraphics.SVG_WIDTH}). */
    private static final int DRAWIO_WIDTH = 1200;

    private Diagrams() {
    }

    /** Ergebnis: die Grafik oder der Grund, warum es keine gibt (ohne Inhalte des Diagramms). */
    public record Rendering(String mediaType, byte[] content, String problem) {

        public Rendering {
            content = content == null ? null : content.clone();
        }

        static Rendering drawn(String mediaType, byte[] content) {
            return new Rendering(mediaType, content, null);
        }

        static Rendering notDrawn(String problem) {
            return new Rendering(null, null, Objects.requireNonNull(problem));
        }

        public boolean drawn() {
            return content != null;
        }

        @Override
        public byte[] content() {
            return content == null ? null : content.clone();
        }
    }

    /** draw.io-Quelldaten, erkannt wie {@code AssetKind.DIAGRAM}: Medientyp {@code application/vnd.jgraph.mxfile} oder {@code *.drawio}. */
    public static boolean isDrawio(String mediaType, String filename) {
        String type = mediaType == null ? "" : mediaType.toLowerCase(Locale.ROOT).split(";", 2)[0].trim();
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        return type.equals("application/vnd.jgraph.mxfile") || name.endsWith(DRAWIO_SUFFIX);
    }

    /** Der Diagrammname, wie ihn das Makro nennt: der Anhangname ohne {@code .drawio}. */
    public static String drawioName(String filename) {
        return filename.toLowerCase(Locale.ROOT).endsWith(DRAWIO_SUFFIX)
                ? filename.substring(0, filename.length() - DRAWIO_SUFFIX.length()) : filename;
    }

    /** Die Vorschau, die das draw.io-Plugin neben dem Diagramm ablegt: {@code <Name>.png}. */
    public static boolean isDrawioPreview(String filename, String diagramName) {
        String name = filename.toLowerCase(Locale.ROOT);
        String diagram = diagramName.toLowerCase(Locale.ROOT);
        return name.equals(diagram + ".png") || name.equals(diagram + DRAWIO_SUFFIX + ".png");
    }

    /** draw.io als SVG; nicht vollständig darstellbare Diagramme werden gemeldet statt geraten. */
    public static Rendering drawio(byte[] mxfile) {
        try {
            return Rendering.drawn(SVG, DrawioDiagramRenderer.toSvg(withPage(new String(mxfile,
                    StandardCharsets.UTF_8))).getBytes(StandardCharsets.UTF_8));
        } catch (DrawioDiagramRenderer.Unsupported e) {
            return Rendering.notDrawn("draw.io nicht darstellbar: " + e.getMessage());
        } catch (RuntimeException e) {
            return Rendering.notDrawn("draw.io nicht darstellbar (" + e.getClass().getSimpleName() + ")");
        }
    }

    /**
     * Ein {@code <mxfile>}, das sein {@code <mxGraphModel>} direkt enthält statt in einer Seite {@code <diagram>}, wie
     * Sprachmodelle es schreiben (Echttest 04.12.2026, gemma4:12b): drawio-java lehnt es als {@code INVALID_DIAGRAM} ab.
     * Das Modell kommt dann unverändert in eine Seite; jedes andere Dokument bleibt, wie es ist.
     */
    static String withPage(String xml) {
        if (xml == null || xml.contains("<diagram") || !xml.contains("<mxGraphModel")) {
            return xml;
        }
        java.util.regex.Matcher open = MXFILE_OPEN.matcher(xml);
        int close = xml.lastIndexOf(MXFILE_CLOSE);
        if (!open.find() || close < open.end()) {
            return xml;
        }
        return xml.substring(0, open.end()) + PAGE_OPEN + xml.substring(open.end(), close) + PAGE_CLOSE
                + xml.substring(close);
    }

    private static final java.util.regex.Pattern MXFILE_OPEN = java.util.regex.Pattern.compile("<mxfile\\b[^>]*>");
    private static final String MXFILE_CLOSE = "</mxfile>";
    private static final String PAGE_OPEN = "<diagram id=\"seite-1\" name=\"Seite-1\">";
    private static final String PAGE_CLOSE = "</diagram>";

    /**
     * draw.io als PNG, für Oberflächen ohne SVG (Swing): das SVG von {@link #drawio}, gerastert mit Batik wie SVG-Bilder
     * im Export ({@link SvgImageRenderer}, gleiche Breite).
     */
    public static Rendering drawioPng(byte[] mxfile) {
        Rendering svg = drawio(mxfile);
        if (!svg.drawn()) {
            return svg;
        }
        BufferedImage image;
        try {
            image = new SvgImageRenderer().render(new String(svg.content(), StandardCharsets.UTF_8), DRAWIO_WIDTH);
        } catch (RuntimeException | LinkageError e) {
            return Rendering.notDrawn("draw.io nicht rasterbar (" + e.getClass().getSimpleName() + ")");
        }
        return png(image, "draw.io nicht rasterbar");
    }

    /**
     * Ein fertiges SVG als PNG, gerastert wie {@link #drawioPng}: etwa die draw.io-Zeichnung, die die Quelle für ein
     * Diagramm einer anderen Seite schon als SVG liefert (Lese-Ansicht).
     */
    public static Rendering svgPng(byte[] svg) {
        BufferedImage image;
        try {
            image = new SvgImageRenderer().render(new String(svg, StandardCharsets.UTF_8), DRAWIO_WIDTH);
        } catch (RuntimeException | LinkageError e) {
            return Rendering.notDrawn("SVG nicht rasterbar (" + e.getClass().getSimpleName() + ")");
        }
        return png(image, "SVG nicht rasterbar");
    }

    /** Mermaid als PNG. */
    public static Rendering mermaid(String source) {
        BufferedImage image;
        try {
            image = new AresStackMermaidImageRenderer().render(source, MERMAID_WIDTH);
        } catch (RuntimeException | LinkageError e) {
            return Rendering.notDrawn("Mermaid nicht darstellbar (" + e.getClass().getSimpleName() + ")");
        }
        return png(image, "Mermaid nicht darstellbar");
    }

    private static Rendering png(BufferedImage image, String problem) {
        if (image == null) {
            return Rendering.notDrawn(problem);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            return Rendering.notDrawn(problem + " (" + e.getClass().getSimpleName() + ")");
        }
        return Rendering.drawn(PNG, out.toByteArray());
    }
}
