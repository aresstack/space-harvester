package com.aresstack.spaceharvester.app.ui.deck.visual;

import com.aresstack.spaceharvester.mainframe.diagram.FlowLabels;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Die Zeilen der Schritte für den Diagramm-Podcast (Angelo 30.11.2026: dem erklärten Code folgen). */
class ProgramMaterialTest {

    private static final String SOURCE = String.join("\n",
            "DEFINE DATA LOCAL",       // 1
            "END-DEFINE",              // 2
            "",                        // 3
            "  IF #A = 1",             // 4
            "    CALLNAT 'P1'",        // 5
            "  END-IF",                // 6
            "  IF #A = 2",             // 7
            "",                        // 8
            "    CALLNAT 'P2'",        // 9
            "  END-IF",                // 10
            "END");                    // 11

    private static Map<String, FlowLabels.Detail> details() {
        Map<String, FlowLabels.Detail> details = new LinkedHashMap<>();
        details.put("n1", new FlowLabels.Detail("Zeilen 4–6", "IF #A = 1\n  CALLNAT 'P1'\nEND-IF", null, 1, "Eins"));
        details.put("n2", new FlowLabels.Detail("Zeilen 7–10", "IF #A = 2\n  CALLNAT 'P2'\nEND-IF", null, 2, "Zwei"));
        return details;
    }

    @Test
    void findsTheLinesOfEveryStepInTheProgram() {
        Map<Integer, int[]> lines = ProgramMaterial.stepLines(SOURCE, details());

        assertThat(lines.get(1)).containsExactly(4, 6);
        assertThat(lines.get(2)).containsExactly(7, 10);
    }

    @Test
    void theStepCodeCarriesTheProgramLineNumbers() {
        var steps = ProgramMaterial.steps(details(), SOURCE);

        assertThat(steps.get(1).code()).contains("7:   IF #A = 2\n9:     CALLNAT 'P2'\n10:   END-IF");
    }

    @Test
    void explainedLinesPickTheStepThatHoldsThem() {
        Map<Integer, int[]> lines = ProgramMaterial.stepLines(SOURCE, details());

        assertThat(ProgramMaterial.stepFor(lines, 5, 5)).isEqualTo(1);
        assertThat(ProgramMaterial.stepFor(lines, 9, 10)).isEqualTo(2);
        assertThat(ProgramMaterial.stepFor(lines, 11, 11)).isEqualTo(2); // nur nah dran: der nächste
        assertThat(ProgramMaterial.stepFor(Map.of(), 1, 1)).isZero();
    }

    @Test
    void nestedStepsLetTheNarrowerOneWin() {
        Map<Integer, int[]> lines = Map.of(1, new int[] {1, 20}, 2, new int[] {5, 8});

        assertThat(ProgramMaterial.stepFor(lines, 6, 7)).isEqualTo(2);
        assertThat(List.of(ProgramMaterial.stepFor(lines, 2, 3))).containsExactly(1);
    }
}
