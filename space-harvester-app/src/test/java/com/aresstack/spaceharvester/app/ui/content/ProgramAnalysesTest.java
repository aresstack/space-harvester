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
                Optional.of(SourceLanguage.NATURAL),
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
                Optional.of(SourceLanguage.JCL),
                Optional.of(Outline.parse(SourceLanguage.JCL, "//JOB1 JOB\n", "JOB.JCL")), "//JOB1 JOB\n", null);
        SwingUtilities.invokeAndWait(() -> analyses.program(jcl));
        assertThat(onEdt(analyses::emptyText)).contains("keine Programmanalyse");

        SwingUtilities.invokeAndWait(() -> analyses.program(null));
        assertThat(onEdt(analyses::emptyText)).contains("Kein Programm offen");
    }

    @Test
    void tablesHaveHeadersFullTextTooltipsAndOneClickJumps() throws Exception {
        ProgramAnalyses analyses = onEdt(ProgramAnalyses::new);
        List<Integer> jumps = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            analyses.program(new ProgramAnalyses.Program(new Object(), "LIB/RABATT",
                    Optional.of(SourceLanguage.NATURAL),
                    Optional.of(Outline.parse(SourceLanguage.NATURAL, NATURAL, "LIB/RABATT")), NATURAL, jumps::add));
            analyses.shown(true);
        });
        awaitRows(analyses, ProgramAnalyses.DATA);
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JTable data = analyses.table(ProgramAnalyses.DATA);
            // Der Kopf: Spaltennamen, und in der Scrollfläche als Kopfzeile eingehängt, sobald die Tabelle angezeigt wird.
            assertThat(java.util.stream.IntStream.range(0, data.getColumnCount()).mapToObj(data::getColumnName))
                    .containsExactly("Datenobjekt", "Format", "Gesetzt in Zeile", "Gelesen in Zeile");
            data.addNotify();
            javax.swing.JScrollPane scroll = (javax.swing.JScrollPane) SwingUtilities.getAncestorOfClass(
                    javax.swing.JScrollPane.class, data);
            assertThat(scroll.getColumnHeader().getView()).isSameAs(data.getTableHeader());

            data.setSize(400, 200);
            data.doLayout();
            java.awt.Rectangle readCell = data.getCellRect(0, 3, true);
            java.awt.Point inRead = new java.awt.Point(readCell.x + 2, readCell.y + 2);
            // Der volle Text als Tooltip, auch wenn die Zelle ihn abschneidet.
            assertThat(data.getToolTipText(mouse(data, inRead, 0))).isEqualTo("<html>5</html>");
            // Ein Klick springt: „Gesetzt in“ von #RABATT zur ersten Schreibstelle.
            java.awt.Rectangle writeCell = data.getCellRect(1, 2, true);
            data.dispatchEvent(mouse(data, new java.awt.Point(writeCell.x + 2, writeCell.y + 2), 1));
            java.awt.Rectangle nameCell = data.getCellRect(0, 0, true);
            data.dispatchEvent(mouse(data, new java.awt.Point(nameCell.x + 2, nameCell.y + 2), 1));
        });
        assertThat(jumps).containsExactly(6, 2);
    }

    private static java.awt.event.MouseEvent mouse(java.awt.Component on, java.awt.Point at, int clicks) {
        return new java.awt.event.MouseEvent(on, clicks == 0 ? java.awt.event.MouseEvent.MOUSE_MOVED
                : java.awt.event.MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(),
                clicks == 0 ? 0 : java.awt.event.InputEvent.BUTTON1_DOWN_MASK, at.x, at.y, clicks, false,
                java.awt.event.MouseEvent.BUTTON1);
    }

    @Test
    void waitsForTheOutlineOfTheEditor() throws Exception {
        ProgramAnalyses analyses = onEdt(ProgramAnalyses::new);
        SwingUtilities.invokeAndWait(() -> {
            analyses.shown(true);
            analyses.program(new ProgramAnalyses.Program(new Object(), "NEU",
                    Optional.of(SourceLanguage.NATURAL), Optional.empty(),
                    NATURAL, null));
        });
        assertThat(onEdt(analyses::emptyText)).contains(ProgramAnalyses.READING);

        // Ohne Parser kommt nie eine Gliederung: Hinweis statt „wird gelesen“ für immer.
        SwingUtilities.invokeAndWait(() -> analyses.program(new ProgramAnalyses.Program(new Object(), "NOTIZ.TXT",
                Optional.empty(), Optional.empty(), "Text", null)));
        assertThat(onEdt(analyses::emptyText)).contains("keinem Parser").doesNotContain(ProgramAnalyses.READING);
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
