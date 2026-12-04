package com.aresstack.spaceharvester.app.ui.markdown;

import com.aresstack.Mermaid;
import com.aresstack.mermaid.JsExecutionResult;
import com.aresstack.spaceharvester.application.diagrams.Diagrams;
import com.vladsch.flexmark.ast.FencedCodeBlock;
import com.vladsch.flexmark.util.ast.Node;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Diagramm-Quelltexte (Mermaid, draw.io) als SVG mit denselben Bibliotheken wie die Anzeige (mermaid-java, drawio-java),
 * samt dem Grund, wenn eines sich nicht zeichnen lässt (Angelo 04.12.2026: ein falsches Mermaid-Diagramm zeigte nur
 * „konnte nicht gerendert werden“, und das Modell erfuhr nichts davon). Die Anzeige ({@link MermaidDiagramPanel}), die
 * Prüfung einer fertigen Chat-Antwort ({@link #problems}) und das Anlegen einer Grafik aus draw.io oder Mermaid nutzen
 * dieselben Wege. Rechnet (GraalJS), also nie auf dem EDT aufrufen.
 */
public final class DiagramSources {

    /** Höchstens so viele Zeichen des Mermaid-Fehlers, damit Anzeige und Hinweis an das Modell lesbar bleiben. */
    private static final int MAX_PROBLEM_CHARS = 600;
    private static final String ERROR_PREFIX = "ERROR:";
    private static final String STACK_MARK = "\nSTACK:";
    private static final String JS_ERROR_PREFIX = "Error: ";

    /** Ein Diagramm einer Antwort, das sich nicht zeichnen lässt: seine Art, der Anfang des Quelltexts und der Grund. */
    public record Problem(MermaidDiagramPanel.Kind kind, String start, String reason) {
    }

    private DiagramSources() {
    }

    /**
     * Das Diagramm als SVG; ein SVG unverändert. Mermaid geht wie in der Anzeige erst über die Reparatur nicht
     * zitierter Beschriftungen ({@link MermaidRenderingSourceNormalizer}).
     *
     * @throws IllegalStateException mit dem Grund, wenn es sich nicht zeichnen lässt
     */
    public static String svg(MermaidDiagramPanel.Kind kind, String code) {
        String source = code == null ? "" : code;
        return switch (kind) {
            case SVG -> source.strip();
            case MERMAID -> mermaidSvg(source);
            case DRAWIO -> {
                Diagrams.Rendering rendering = Diagrams.drawio(source.strip().getBytes(StandardCharsets.UTF_8));
                if (!rendering.drawn()) {
                    throw new IllegalStateException(rendering.problem());
                }
                yield new String(rendering.content(), StandardCharsets.UTF_8);
            }
        };
    }

    private static String mermaidSvg(String code) {
        String normalized = new MermaidRenderingSourceNormalizer().normalize(code);
        String svg = Mermaid.render(normalized);
        if ((svg == null || svg.isBlank()) && !normalized.equals(code)) {
            svg = Mermaid.render(code);
        }
        if (svg == null || svg.isBlank()) {
            throw new IllegalStateException(mermaidProblem(code));
        }
        return svg;
    }

    /**
     * Warum mermaid-java ein Diagramm nicht zeichnet, mit der Meldung des Mermaid-Parsers (etwa „Parse error on line
     * 3: … Expecting 'SQE', got 'PS'“), ohne JavaScript-Aufrufstapel.
     */
    public static String mermaidProblem(String code) {
        String message;
        try {
            JsExecutionResult result = Mermaid.renderDetailed(code == null ? "" : code);
            if (!result.isSuccessful()) {
                message = result.getErrorMessage();
            } else {
                String output = result.getOutput() == null ? "" : result.getOutput();
                message = output.startsWith(ERROR_PREFIX) ? output.substring(ERROR_PREFIX.length())
                        : "Mermaid lieferte kein darstellbares Bild.";
            }
        } catch (RuntimeException | LinkageError e) {
            message = "Mermaid nicht darstellbar (" + e.getClass().getSimpleName() + ")";
        }
        return cleaned(message);
    }

    static String cleaned(String message) {
        String text = message == null || message.isBlank() ? "Mermaid lieferte kein darstellbares Bild." : message;
        int stack = text.indexOf(STACK_MARK);
        if (stack >= 0) {
            text = text.substring(0, stack);
        }
        text = text.strip();
        if (text.startsWith(JS_ERROR_PREFIX)) {
            text = text.substring(JS_ERROR_PREFIX.length()).strip();
        }
        return text.length() <= MAX_PROBLEM_CHARS ? text : text.substring(0, MAX_PROBLEM_CHARS).strip() + " …";
    }

    /**
     * Die Diagramme einer fertigen Antwort, die die Anzeige nicht zeichnen könnte: Mermaid- und draw.io-Codeblöcke,
     * erkannt wie in {@link FlexmarkSwingRenderer} (derselbe Parser, dieselben Vorstufen), auch in Listen und Zitaten.
     */
    public static List<Problem> problems(String markdown) {
        List<Problem> problems = new ArrayList<>();
        if (!mayContainDiagram(markdown)) {
            return problems;
        }
        Node document = MarkdownParsing.parseComplete(MarkdownParsing.parser(), markdown);
        collect(document, problems);
        return problems;
    }

    /** Schnelle Vorprüfung ohne Parser: Nur dann lohnt sich {@link #problems}. */
    static boolean mayContainDiagram(String markdown) {
        if (markdown == null || markdown.indexOf("```") < 0 && markdown.indexOf("~~~") < 0) {
            return false;
        }
        String lower = markdown.toLowerCase(Locale.ROOT);
        return lower.contains("mermaid") || lower.contains("<mxfile") || lower.contains("<mxgraphmodel");
    }

    private static void collect(Node node, List<Problem> problems) {
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof FencedCodeBlock block) {
                check(block, problems);
            } else if (child.hasChildren()) {
                collect(child, problems);
            }
        }
    }

    private static void check(FencedCodeBlock block, List<Problem> problems) {
        String language = block.getInfo().toString().strip();
        String code = block.getContentChars().toString();
        MermaidDiagramPanel.Kind kind = "mermaid".equalsIgnoreCase(language) ? MermaidDiagramPanel.Kind.MERMAID
                : DrawioImageRenderer.isDrawioBlock(language, code) ? MermaidDiagramPanel.Kind.DRAWIO : null;
        if (kind == null || code.isBlank()) {
            return;
        }
        try {
            svg(kind, code);
        } catch (IllegalStateException e) {
            problems.add(new Problem(kind, firstLine(code), e.getMessage()));
        }
    }

    private static String firstLine(String code) {
        String trimmed = code.strip();
        int end = trimmed.indexOf('\n');
        return end < 0 ? trimmed : trimmed.substring(0, end).strip();
    }
}
