package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.provingground.gherkin.StepWriter;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.parser.ParserNotice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.swing.SwingUtilities;

import static org.assertj.core.api.Assertions.assertThat;

/** Der Gherkin-Editor (ADR 0050, Schritt 5) mit den Vorgaben des UX-Managers vom 30.11.2026. */
class GherkinCodeTest {

    @TempDir
    Path directory;

    private static final String FEATURE = """
            # language: de
            Funktionalität: Apfel kaufen

              Szenario: Ein Apfel landet im Korb
                Wenn ich nach "Apfel" suche
                Dann steht 1 Artikel im Korb
            """;

    @Test
    void theStepOfTheChosenLineStandsAtTheTopHighlightedAndALineWithoutStepHighlightsNothing() throws Exception {
        String steps = StepWriter.emptyClass("Schritte");
        for (int i = 0; i < 6; i++) {
            steps = StepWriter.add(steps, "Wenn", "ich Schritt " + i + " mache", null).source();
        }
        StepWriter.Written search = StepWriter.add(steps, "Wenn", "ich nach \"Apfel\" suche",
                "page.getByLabel(\"Suche\").fill(v(\"Apfel\"));");
        String withMore = search.source();
        for (int i = 6; i < 12; i++) {
            withMore = StepWriter.add(withMore, "Wenn", "ich Schritt " + i + " mache", null).source();
        }
        String all = withMore;
        TestCaseEntry entry = TestCaseEntry.of("apfel", "Apfel kaufen", "bestellung/apfel.jsonl")
                .withFeatureFile("bestellung/apfel.feature");
        AtomicReference<GherkinCode> code = new AtomicReference<>();
        var io = Executors.newSingleThreadExecutor();
        SwingUtilities.invokeAndWait(() -> {
            GherkinCode gherkin = new GherkinCode(io, io, sentence -> { });
            gherkin.setSize(900, 700);
            gherkin.show(directory, entry, FEATURE, Map.of("Schritte", all));
            code.set(gherkin);
        });
        await(() -> {
            layoutAll(code.get());
            return code.get().featureEditor().text().contains("Szenario")
                    && code.get().featureEditor().lineProblems().size() == 1;
        });

        // Wellenlinie erst ab dem ersten Zeichen des Schritts, nicht unter der Einrückung.
        SwingUtilities.invokeAndWait(() -> {
            RSyntaxTextArea area = find(code.get().featureEditor(), RSyntaxTextArea.class);
            area.forceReparsing(0);
            List<ParserNotice> notices = area.getParserNotices();
            assertThat(notices).isNotEmpty();
            ParserNotice notice = notices.stream().filter(n -> n.getMessage().equals(GherkinCode.NOT_DONE))
                    .findFirst().orElseThrow();
            assertThat(notice.getOffset()).isEqualTo(FEATURE.indexOf("Dann steht"));
            assertThat(notice.getLength()).isEqualTo("Dann steht 1 Artikel im Korb".length());
        });

        // Schrittzeile gewählt: der Schritt oben im unteren Editor, seine Zeile hervorgehoben.
        SwingUtilities.invokeAndWait(() -> {
            RSyntaxTextArea area = find(code.get().featureEditor(), RSyntaxTextArea.class);
            area.setCaretPosition(FEATURE.indexOf("Wenn ich nach"));
        });
        await(() -> {
            layoutAll(code.get());
            return code.get().stepEditor() != null && code.get().stepEditor().caretLine() == search.line();
        });
        await(() -> {
            int first = code.get().stepEditor().firstVisibleLine();
            return first >= search.line() - 1 && first <= search.line();
        });
        assertThat(code.get().stepEditor().caretLineHighlighted()).isTrue();
        // Die Hervorhebung liegt auf der Zeile der Annotation (RSyntaxTextArea merkt sich ihre Höhe in currentCaretY).
        SwingUtilities.invokeAndWait(() -> {
            RSyntaxTextArea area = find(code.get().stepEditor(), RSyntaxTextArea.class);
            try {
                java.lang.reflect.Field y = org.fife.ui.rtextarea.RTextAreaBase.class.getDeclaredField("currentCaretY");
                y.setAccessible(true);
                int expected = (int) area.modelToView2D(area.getLineStartOffset(search.line() - 1)).getY();
                assertThat(y.getInt(area)).isEqualTo(expected);
            } catch (ReflectiveOperationException | javax.swing.text.BadLocationException broken) {
                throw new AssertionError(broken);
            }
        });

        // Zeile ohne Schritt: unten nichts hervorgehoben, die Meldung reicht.
        SwingUtilities.invokeAndWait(() -> {
            RSyntaxTextArea area = find(code.get().featureEditor(), RSyntaxTextArea.class);
            area.setCaretPosition(FEATURE.indexOf("Dann steht"));
        });
        await(() -> GherkinCode.NOT_DONE.equals(code.get().plate().sentence()));
        assertThat(code.get().stepEditor().caretLineHighlighted()).isFalse();
        io.shutdownNow();
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        boolean[] met = new boolean[1];
        while (System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> met[0] = condition.getAsBoolean());
            if (met[0]) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("condition not met in time");
    }

    private static void layoutAll(java.awt.Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                layoutAll(child);
            }
        }
    }

    private static <T> T find(java.awt.Container root, Class<T> type) {
        for (java.awt.Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof java.awt.Container inner) {
                T found = find(inner, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
