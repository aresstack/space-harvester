package com.aresstack.spaceharvester.mainframe.diagram;

import com.aresstack.spaceharvester.mainframe.dependency.CallNode;
import com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter.DiagramType;
import com.aresstack.spaceharvester.mainframe.outline.SourceLanguage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Die Zweige der Übersichts-Mindmap (UX-Manager 28.11.2026): Namen nach Art gruppiert, „Aufgerufen von“. */
class MindmapBranchesTest {

    private static final String NATURAL = """
            DEFINE DATA LOCAL
            1 #A (A10)
            END-DEFINE
            CALLNAT 'KUNDE01' #A
            FETCH 'MENUE'
            CALLNAT 'KUNDE02' #A
            CALLNAT 'KUNDE01' #A
            END
            """;

    @Test
    void externalCallsShowTheirNamesGroupedByKind() {
        String mindmap = SourceDiagrams.generate(NATURAL, "MAIN.NSP", Optional.of(SourceLanguage.NATURAL),
                DiagramType.MINDMAP, 0, true, false, null).mermaid().orElseThrow();

        assertThat(mindmap).contains("    4 externe Aufrufe\n")
                .contains("      CALLNAT: 2\n        KUNDE01\n        KUNDE02\n")
                .contains("      FETCH: 1\n        MENUE\n");
        // Arten ohne Einträge erscheinen nicht: genau die beiden Gruppen, KUNDE01 nur einmal
        assertThat(mindmap.lines().filter(line -> line.matches("\\s+[A-Z-]+: \\d+"))).hasSize(2);
        assertThat(mindmap.lines().filter(line -> line.strip().equals("KUNDE01"))).hasSize(1);
    }

    @Test
    void callersBecomeTheirOwnBranchGroupedByKind() {
        CallNode callers = CallNode.root("MAIN", List.of(
                new CallNode("▶ START [Zeile 4]", "ndv://LIB/START", false, 4, null, "CALLNAT", List.of(
                        new CallNode("▶ MENU", "ndv://LIB/MENU", false, 2, null, "FETCH", List.of()))),
                new CallNode("▶ BATCH", "ndv://LIB/BATCH", false, 9, null, "CALLNAT", List.of()),
                new CallNode("▶ START", "ndv://LIB/START", false, 7, null, "CALLNAT", List.of())));

        String flat = OutlineToMermaidConverter.withCallers("mindmap\n  root((MAIN))\n", callers, 0);
        String deep = OutlineToMermaidConverter.withCallers("mindmap\n  root((MAIN))\n", callers, 1);

        assertThat(flat).endsWith("    2 Aufgerufen von\n      CALLNAT: 2\n        START\n        BATCH\n");
        assertThat(deep).contains("        START\n          MENU\n");
    }

    @Test
    void withoutCallersTheMindmapStaysAsItIs() {
        String mindmap = "mindmap\n  root((MAIN))\n";

        assertThat(OutlineToMermaidConverter.withCallers(mindmap, CallNode.root("MAIN", List.of()), 3))
                .isEqualTo(mindmap);
        assertThat(OutlineToMermaidConverter.withCallers(mindmap, null, 3)).isEqualTo(mindmap);
    }
}
