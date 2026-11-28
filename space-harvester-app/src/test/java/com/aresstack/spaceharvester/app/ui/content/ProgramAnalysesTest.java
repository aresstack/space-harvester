package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.mainframe.outline.Outline;
import com.aresstack.spaceharvester.mainframe.outline.SourceLanguage;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProgramAnalysesTest {

    static final String NATURAL = """
            DEFINE DATA LOCAL
            1 #BETRAG (P7.2)
            1 #RABATT (P3)
            END-DEFINE
            IF #BETRAG > 1000
              #RABATT := 5
            END-IF
            END
            """;

    @Test
    void showsTheProgramOfTheShownEditorOnlyWhileVisible() throws Exception {
        ProgramAnalyses analyses = onEdt(ProgramAnalyses::new);
        assertThat(onEdt(analyses::emptyText)).contains("Kein Programm offen");
        Object editor = new Object();
        List<Integer> jumps = new ArrayList<>();
        ProgramAnalyses.Program program = new ProgramAnalyses.Program(editor, "LIB/RABATT",
                Optional.of(Outline.parse(SourceLanguage.NATURAL, NATURAL, "LIB/RABATT")), NATURAL, jumps::add);

        SwingUtilities.invokeAndWait(() -> analyses.program(program));
        // Verdeckt rechnet sie nicht: die Tabellen bleiben leer.
        assertThat(onEdt(() -> analyses.model(ProgramAnalyses.RULES).getRowCount())).isZero();

        SwingUtilities.invokeAndWait(() -> analyses.shown(true));
        awaitRows(analyses, ProgramAnalyses.RULES);
        assertThat(onEdt(() -> analyses.model(ProgramAnalyses.RULES).getValueAt(0, 2)))
                .isEqualTo("IF #BETRAG > 1000");
        assertThat(onEdt(() -> analyses.model(ProgramAnalyses.DATA).getRowCount())).isEqualTo(2);
        assertThat(onEdt(() -> analyses.model(ProgramAnalyses.DATA).getValueAt(1, 2))).isEqualTo("6");
        assertThat(onEdt(() -> analyses.status(ProgramAnalyses.DATA))).startsWith("LIB/RABATT");

        // Ein anderes Dokument ohne Programmanalyse: Hinweis statt der Tabellen des vorigen.
        ProgramAnalyses.Program jcl = new ProgramAnalyses.Program(new Object(), "JOB.JCL",
                Optional.of(Outline.parse(SourceLanguage.JCL, "//JOB1 JOB\n", "JOB.JCL")), "//JOB1 JOB\n", null);
        SwingUtilities.invokeAndWait(() -> analyses.program(jcl));
        assertThat(onEdt(analyses::emptyText)).contains("keine Programmanalyse");

        SwingUtilities.invokeAndWait(() -> analyses.program(null));
        assertThat(onEdt(analyses::emptyText)).contains("Kein Programm offen");
    }

    @Test
    void waitsForTheOutlineOfTheEditor() throws Exception {
        ProgramAnalyses analyses = onEdt(ProgramAnalyses::new);
        SwingUtilities.invokeAndWait(() -> {
            analyses.shown(true);
            analyses.program(new ProgramAnalyses.Program(new Object(), "NEU", Optional.empty(), NATURAL, null));
        });
        assertThat(onEdt(analyses::emptyText)).contains(ProgramAnalyses.READING);
    }

    private static void awaitRows(ProgramAnalyses analyses, String tab) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (onEdt(() -> analyses.model(tab).getRowCount()) == 0) {
            assertThat(System.nanoTime()).as("Analyse erscheint").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    private static <T> T onEdt(java.util.function.Supplier<T> supplier) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> result.set(supplier.get()));
        return result.get();
    }
}
