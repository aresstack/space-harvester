package com.aresstack.spaceharvester.document;

import com.aresstack.drawio.DrawioRenderer;
import com.aresstack.drawio.api.PageSelector;
import com.aresstack.drawio.api.RenderException;
import com.aresstack.drawio.api.RenderLimits;
import com.aresstack.drawio.api.RenderOptions;
import com.aresstack.drawio.api.RenderResult;
import com.aresstack.drawio.api.ResourcePolicy;
import com.aresstack.drawio.api.UnsupportedFeaturePolicy;

import java.time.Duration;

/**
 * Zeichnet ein draw.io-Diagramm ({@code mxfile}-Quelldaten aus dem Datenbestand) ohne Browser und ohne Netz mit
 * drawio-java (Original-draw.io-JavaScript auf GraalJS, gezeichnet mit Java2D) als SVG, wie der Enterprise AI Client
 * ({@code source-confluence}); Aufrufer ist {@code Diagrams} im Core.
 *
 * <p>Was drawio-java nicht originalgetreu zeichnen kann (unbekannte Formen und Schablonen, Bilder, die nicht als
 * {@code data:}-URI eingebettet sind, nicht lesbare Daten, Zeit- und Größengrenzen), macht das Diagramm „nicht
 * vollständig darstellbar“ ({@link Unsupported}); dann nimmt der Export die abgelegte PNG-Vorschau. Der Renderer
 * ruft nie eine Adresse ab. Die Meldung nennt nur Fehlercode und Fähigkeit (etwa
 * {@code stencil:mxgraph.aws4.lambda}), nie Beschriftungen, IDs oder XML.</p>
 */
public final class DrawioDiagramRenderer {

    /** Das Diagramm ist nicht vollständig darstellbar; die Meldung nennt nur Code und Fähigkeit, keine Inhalte. */
    public static final class Unsupported extends Exception {
        private static final long serialVersionUID = 1L;

        Unsupported(String message) {
            super(message);
        }
    }

    /** Erste Seite, nur eingebettete Bilder, nichts stillschweigend weglassen, höchstens 30 s je Diagramm (Export). */
    private static final RenderOptions OPTIONS = RenderOptions.builder()
            .page(PageSelector.first())
            .resourcePolicy(ResourcePolicy.dataUrisOnly())
            .unsupportedFeaturePolicy(UnsupportedFeaturePolicy.FAIL)
            .limits(RenderLimits.builder().timeout(Duration.ofSeconds(30)).build())
            .build();

    /**
     * Ein Renderer je JVM, beim ersten Diagramm angelegt; seine Threads sind Daemon-Threads. Vorgaben von drawio-java:
     * min(4, CPUs) gleichzeitig, 64 wartend, danach {@code OVERLOADED}.
     */
    private static final class Holder {
        static final DrawioRenderer RENDERER = DrawioRenderer.create();
    }

    private DrawioDiagramRenderer() {
    }

    /**
     * @param xml {@code mxfile} (erste Seite; komprimiert oder nicht) oder ein {@code mxGraphModel}
     * @return SVG-Dokument als Text
     * @throws Unsupported wenn das Diagramm nicht lesbar oder nicht vollständig darstellbar ist
     */
    public static String toSvg(String xml) throws Unsupported {
        if (xml == null || xml.trim().isEmpty()) {
            throw new Unsupported("Diagrammdaten fehlen");
        }
        RenderResult<String> result;
        try {
            result = Holder.RENDERER.renderSvg(withPage(xml), OPTIONS);
        } catch (RenderException e) {
            throw new Unsupported(reason(e));
        }
        if (result.getWidth() <= 1 && result.getHeight() <= 1) {
            // Leere Seite: drawio-java liefert ein 1×1-SVG; wie bisher „nicht darstellbar“.
            throw new Unsupported("Diagramm ohne Elemente");
        }
        return result.getOutput();
    }

    /**
     * Ob ein Codeblock ein draw.io-Diagramm ist (Chat, Dokumente, Word, PDF und Markdown gleich): Sprache {@code drawio},
     * {@code draw.io}, {@code mxgraph} oder {@code mxfile}, oder {@code xml} bzw. ohne Sprache, jeweils nur mit
     * {@code <mxfile} oder {@code <mxGraphModel} als Wurzel.
     */
    public static boolean isDrawioFence(String info, String code) {
        String language = info == null ? "" : info.strip().split("\\s+")[0].toLowerCase(java.util.Locale.ROOT);
        switch (language) {
            case "drawio":
            case "draw.io":
            case "mxgraph":
            case "mxfile":
            case "xml":
            case "":
                return rooted(code);
            default:
                return false;
        }
    }

    private static boolean rooted(String code) {
        if (code == null) {
            return false;
        }
        String text = XML_PROLOG.matcher(code).replaceFirst("").strip();
        return text.startsWith("<mxfile") || text.startsWith("<mxGraphModel");
    }

    /**
     * Ein {@code <mxfile>}, das sein {@code <mxGraphModel>} direkt enthält statt in einer Seite {@code <diagram>}, wie
     * Sprachmodelle es schreiben (Echttest 04.12.2026, gemma4:12b): drawio-java lehnt es als {@code INVALID_DIAGRAM} ab.
     * Das Modell kommt dann unverändert in eine Seite; jedes andere Dokument bleibt, wie es ist.
     */
    public static String withPage(String xml) {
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

    private static final java.util.regex.Pattern XML_PROLOG =
            java.util.regex.Pattern.compile("^\\s*<\\?xml.*?\\?>", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern MXFILE_OPEN = java.util.regex.Pattern.compile("<mxfile\\b[^>]*>");
    private static final String MXFILE_CLOSE = "</mxfile>";
    private static final String PAGE_OPEN = "<diagram id=\"seite-1\" name=\"Seite-1\">";
    private static final String PAGE_CLOSE = "</diagram>";

    /** Nur Code und Fähigkeit; {@link RenderException#getMessage()} wird bewusst nicht übernommen (nennt Zell-IDs). */
    static String reason(RenderException e) {
        String capability = e.getCapabilityId();
        switch (e.getCode()) {
            case UNSUPPORTED_STENCIL:
            case UNSUPPORTED_FEATURE:
            case MISSING_RESOURCE:
                return "nicht unterstützt: " + (capability == null ? e.getCode().name() : capability);
            default:
                return e.getCode().name() + (capability == null ? "" : " (" + capability + ")");
        }
    }
}
