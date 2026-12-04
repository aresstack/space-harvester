package com.aresstack.spaceharvester.app.ui.markdown;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Diagramme einer Antwort mit dem Grund, wenn sie sich nicht zeichnen lassen (Angelo 04.12.2026: ein falsches
 * Mermaid-Diagramm zeigte nur „konnte nicht gerendert werden“).
 */
class DiagramSourcesTest {

    @Test
    void aBrokenMermaidDiagramNamesTheParserReason() {
        String reason = DiagramSources.mermaidProblem("flowchart TD\n  A[Start] --> B{Ende\n");

        assertThat(reason).contains("Parse error").doesNotContain("STACK");
    }

    @Test
    void theReasonLosesTheJavaScriptStackAndPrefix() {
        assertThat(DiagramSources.cleaned("Error: Parse error on line 2:\nA-->\n---^\nSTACK: at x (y.js:1)"))
                .isEqualTo("Parse error on line 2:\nA-->\n---^");
        assertThat(DiagramSources.cleaned(null)).isEqualTo("Mermaid lieferte kein darstellbares Bild.");
    }

    @Test
    void onlyBrokenMermaidAndDrawioBlocksOfAnAnswerAreReported() {
        String answer = "Gut:\n\n```mermaid\nflowchart TD\n  A --> B\n```\n\n- Liste\n\n  ```mermaid\n"
                + "  flowchart TD\n    A[Start] --> B{Ende\n  ```\n\n```drawio\n<mxfile>kaputt\n```\n\n"
                + "```java\nint mermaid = 1;\n```\n";

        List<DiagramSources.Problem> problems = DiagramSources.problems(answer);

        assertThat(problems).hasSize(2);
        assertThat(problems.get(0).kind()).isEqualTo(MermaidDiagramPanel.Kind.MERMAID);
        assertThat(problems.get(0).start()).isEqualTo("flowchart TD");
        assertThat(problems.get(1).kind()).isEqualTo(MermaidDiagramPanel.Kind.DRAWIO);
        assertThat(problems.get(1).reason()).startsWith("draw.io nicht darstellbar");
    }

    @Test
    void anAnswerWithoutDiagramsIsNotParsed() {
        assertThat(DiagramSources.mayContainDiagram("Kein Diagramm, nur Text über Mermaid.")).isFalse();
        assertThat(DiagramSources.problems("```java\nint a;\n```")).isEmpty();
    }

    @Test
    void drawioBecomesSvgAndABrokenOneFailsWithTheReason() {
        assertThat(DiagramSources.svg(MermaidDiagramPanel.Kind.DRAWIO, DrawioImageRendererTest.MXFILE))
                .contains("<svg");
        assertThatThrownBy(() -> DiagramSources.svg(MermaidDiagramPanel.Kind.DRAWIO, "<mxfile>kaputt"))
                .isInstanceOf(IllegalStateException.class).hasMessageStartingWith("draw.io nicht darstellbar");
    }
}
