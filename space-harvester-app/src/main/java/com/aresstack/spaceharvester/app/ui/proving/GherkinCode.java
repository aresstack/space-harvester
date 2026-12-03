package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.controls.ComicDivider;
import com.aresstack.spaceharvester.app.ui.controls.MessagePlate;
import com.aresstack.spaceharvester.app.ui.controls.RememberedShare;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.provingground.compile.InMemoryCompiler;
import com.aresstack.spaceharvester.provingground.compile.JavaSource;
import com.aresstack.spaceharvester.provingground.gherkin.StepIndex;
import com.aresstack.spaceharvester.provingground.gherkin.StepWriter;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;

import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;

/**
 * A Gherkin test case in Proving Ground's centre (ADR 0050, step 5): its {@code .feature} text on top, below it the Java
 * step behind the line of the caret (a step definition of cucumber-java in the project's folder {@code schritte}). A
 * line no step matches is underlined „Noch nicht umgesetzt“; for it the plate offers to write the step, and recording
 * while it is chosen writes the step with the recorded code. Both editors save with Ctrl+S.
 */
final class GherkinCode extends JPanel {

    /** What a line without a step is told, underlined and on the plate (as the run reports it). */
    static final String NOT_DONE = com.aresstack.spaceharvester.provingground.run.ProjectRunner.NOT_IMPLEMENTED;
    static final String WRITE_STEP = "Schritt anlegen";
    static final String BUILT_IN = "Diese Zeile spielt einen aufgenommenen Testfall ab und braucht keinen eigenen "
            + "Java-Code.";
    static final String NO_STEP_LINE = "Setz die Schreibmarke in eine Schrittzeile (Angenommen, Wenn, Dann, Und, "
            + "Aber), dann siehst du ihren Java-Code.";

    /** How much of the height the Gherkin text gets at first; the step below the rest (UX 30.11.2026). */
    private static final double FEATURE_SHARE = 0.5;
    /** Where the share the user dragged to is remembered. */
    static final String FEATURE_SHARE_KEY = "provingGround.featureShare";

    private final Executor io;
    private final Consumer<String> told;
    private final CaseCode feature;
    private final CaseCode step;
    private final MessagePlate plate = new MessagePlate();
    private final JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
    /** The project's step classes by simple name, as they stand in the editors. */
    private final Map<String, String> steps = new TreeMap<>();
    private Path base;
    private String location;
    private StepIndex index = new StepIndex(List.of());
    private String shownClass;
    private boolean marking;
    private final RememberedShare share;

    /**
     * @param told gets a sentence for the status line (a step written, a file not written)
     */
    GherkinCode(Executor io, Executor background, Consumer<String> told) {
        super(new BorderLayout());
        setOpaque(false);
        this.io = io;
        this.told = told;
        feature = new CaseCode(background);
        step = new CaseCode(background);
        feature.onEdit(() -> SwingUtilities.invokeLater(this::markUndefined));
        step.onEdit(() -> {
            if (shownClass != null && step.shown()) {
                steps.put(shownClass, step.text());
                index = new StepIndex(List.copyOf(steps.values()));
                SwingUtilities.invokeLater(this::markUndefined);
            }
        });
        JPanel below = new JPanel(new BorderLayout());
        below.setOpaque(false);
        below.add(plate, BorderLayout.NORTH);
        below.add(step, BorderLayout.CENTER);
        feature.setMinimumSize(new java.awt.Dimension(0, 0));
        below.setMinimumSize(new java.awt.Dimension(0, 0));
        split.setTopComponent(feature);
        split.setBottomComponent(below);
        split.setBorder(null);
        split.setResizeWeight(FEATURE_SHARE);
        split.setContinuousLayout(true);
        ComicDivider.install(split, Comic.PALETTE);
        add(split, BorderLayout.CENTER);
        share = new RememberedShare(split, FEATURE_SHARE_KEY, FEATURE_SHARE);
    }

    /** Shows the Gherkin test case {@code entry} of the project in {@code base} with the project's steps. */
    void show(Path base, TestCaseEntry entry, String text, Map<String, String> steps) {
        String location = entry.featureFile();
        show(base, location, text, steps, -1, (where, edited) -> ProjectFile.writeText(base, location, edited));
    }

    /**
     * Shows the feature {@code location} (relative to {@code base}) with the project's steps: the feature of a suite,
     * whose scenarios are its Gherkin test cases (Angelo 01.12.2026). The caret goes to {@code line} (from 1; none when
     * not positive), the scenario of the chosen test case; edits are saved through {@code write}.
     */
    void show(Path base, String location, String text, Map<String, String> steps, int line, CaseCode.Writer write) {
        clear();
        this.base = base;
        this.location = location;
        this.steps.putAll(steps);
        index = new StepIndex(List.copyOf(this.steps.values()));
        feature.show(location, location.substring(location.lastIndexOf('/') + 1), text, true, write, null);
        feature.editor().onCaretLine(caret -> lineChosen());
        markUndefined();
        if (line > 0) {
            feature.showLine(line);
        }
        lineChosen();
        share.restore();
    }

    void clear() {
        saveStep();
        feature.clear();
        step.clear();
        plate.dismiss();
        steps.clear();
        shownClass = null;
        location = null;
        base = null;
    }

    boolean shown() {
        return feature.shown();
    }

    /** The shown feature file, relative to the project directory; null when none is shown. */
    String featureLocation() {
        return location;
    }

    DocumentEditor featureEditor() {
        return feature.editor();
    }

    DocumentEditor stepEditor() {
        return step.editor();
    }

    MessagePlate plate() {
        return plate;
    }

    /** The Gherkin text as it stands in the editor. */
    String featureText() {
        return feature.text();
    }

    /** The project's step classes (source) as they stand in the editors. */
    List<String> stepSources() {
        return List.copyOf(steps.values());
    }

    /** The project's step classes by simple name, as they stand in the editors. */
    Map<String, String> stepFiles() {
        return new LinkedHashMap<>(steps);
    }

    /** Saves what changed in the editors; an unchanged text is not written again (it may be older than the file). */
    void saveDirty() {
        if (feature.shown() && feature.dirty()) {
            feature.save();
        }
        saveStep();
    }

    /** Saves both editors' texts (before a run). */
    void saveAll() {
        feature.save();
        saveStep();
    }

    /** The step line of the caret, or null when the caret is on no step line. */
    StepIndex.FeatureLine chosenLine() {
        return feature.shown() ? StepIndex.lineAt(feature.text(), feature.editor().caretLine()) : null;
    }

    /** Whether a step of the project (not a built-in one) is behind {@code line}. */
    boolean ownStep(StepIndex.FeatureLine line) {
        return index.match(line.text()).filter(each -> !each.builtIn()).isPresent();
    }

    /** Whether {@code line} plays a recorded test case (a built-in step). */
    boolean builtIn(StepIndex.FeatureLine line) {
        return index.match(line.text()).filter(StepIndex.Definition::builtIn).isPresent();
    }

    /**
     * Puts recorded {@code code} into the step behind {@code line} (its feature line), or writes the step with it when
     * the line has none yet. Returns false when the line no longer stands in the feature.
     */
    boolean takeRecorded(StepIndex.FeatureLine line, String code) {
        StepIndex.FeatureLine now = StepIndex.lines(feature.text()).stream()
                .filter(each -> each.text().equals(line.text())).findFirst().orElse(null);
        if (now == null) {
            return false;
        }
        Optional<StepIndex.Definition> definition = index.match(now.text()).filter(each -> !each.builtIn());
        if (definition.isEmpty()) {
            writeStep(now, code);
            return true;
        }
        String simple = simple(definition.get().className());
        StepWriter.Written written = StepWriter.fill(steps.get(simple), definition.get().line(), code);
        store(simple, written);
        return true;
    }

    /** Underlines the step lines of the compile errors that belong to the shown step class; tells the first. */
    void compileErrors(List<InMemoryCompiler.UnitError> errors) {
        if (errors.isEmpty()) {
            return;
        }
        InMemoryCompiler.UnitError first = errors.get(0);
        String simple = first.unit() == null ? "" : simple(first.unit());
        if (steps.containsKey(simple)) {
            showClass(simple, (int) first.line());
            step.problems(errors.stream().filter(each -> each.unit() != null && simple(each.unit()).equals(simple))
                    .map(each -> new DocumentEditor.LineProblem((int) each.line(), each.message())).toList());
        }
    }

    private void lineChosen() {
        StepIndex.FeatureLine line = chosenLine();
        if (line == null) {
            plate.show(NO_STEP_LINE, null, null);
            step.highlightCaretLine(false);
            return;
        }
        Optional<StepIndex.Definition> definition = index.match(line.text());
        if (definition.isEmpty()) {
            // nichts unten hervorheben, was nach Zusammenhang aussieht: die Meldung reicht (UX 30.11.2026)
            plate.show(NOT_DONE, WRITE_STEP, () -> writeStep(line, null));
            step.highlightCaretLine(false);
            return;
        }
        if (definition.get().builtIn()) {
            plate.show(BUILT_IN, null, null);
            step.highlightCaretLine(false);
            return;
        }
        plate.dismiss();
        String simple = simple(definition.get().className());
        if (!simple.equals(shownClass)) {
            showClass(simple, definition.get().line());
        } else {
            step.showLine(definition.get().line());
        }
    }

    /** Writes the step of {@code line} (with {@code code}, or not done yet) into the first step class. */
    private void writeStep(StepIndex.FeatureLine line, String code) {
        String simple = shownClass != null ? shownClass : steps.isEmpty() ? StepWriter.FIRST_CLASS
                : steps.keySet().iterator().next();
        String source = steps.getOrDefault(simple, StepWriter.emptyClass(simple));
        store(simple, StepWriter.add(source, line.keyword(), line.text(), code));
        told.accept("Schritt angelegt: " + ProjectFile.STEPS_FOLDER + "/" + simple + ".java");
    }

    private void store(String simple, StepWriter.Written written) {
        saveStep();
        steps.put(simple, written.source());
        index = new StepIndex(List.copyOf(steps.values()));
        Path folder = base;
        String source = written.source();
        io.execute(() -> {
            try {
                ProjectFile.writeStep(folder, simple, source);
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> told.accept("Schritt nicht gespeichert: " + broken.getMessage()));
            }
        });
        shownClass = null;
        showClass(simple, written.line());
        plate.dismiss();
        markUndefined();
    }

    private void showClass(String simple, int line) {
        saveStep();
        Path folder = base;
        shownClass = simple;
        String location = ProjectFile.STEPS_FOLDER + "/" + simple + ".java";
        step.show(location, simple + ".java", steps.get(simple), true,
                (where, edited) -> ProjectFile.writeStep(folder, simple, edited), null);
        step.showLine(line);
    }

    private void saveStep() {
        if (step.shown() && step.dirty()) {
            step.save();
        }
    }

    /** Underlines every step line no step matches, without moving the caret. */
    private void markUndefined() {
        if (!feature.shown() || marking) {
            return;
        }
        marking = true;
        try {
            List<DocumentEditor.LineProblem> lines = new ArrayList<>();
            for (StepIndex.FeatureLine each : index.undefined(feature.text())) {
                lines.add(new DocumentEditor.LineProblem(each.line(), NOT_DONE));
            }
            feature.editor().markLines(lines);
        } finally {
            marking = false;
        }
    }

    /** The project's step classes in {@code base}, by simple name. */
    static Map<String, String> readSteps(Path base) throws IOException {
        Map<String, String> found = new LinkedHashMap<>();
        for (String source : ProjectFile.readSteps(base)) {
            String name = JavaSource.className(source);
            if (name != null) {
                found.put(simple(name), source);
            }
        }
        return found;
    }

    private static String simple(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }
}
