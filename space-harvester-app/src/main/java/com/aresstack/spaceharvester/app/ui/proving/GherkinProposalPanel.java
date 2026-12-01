package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.provingground.session.DraftProject;
import com.aresstack.spaceharvester.provingground.session.GherkinDraft;
import com.aresstack.spaceharvester.provingground.session.SessionLog;
import com.aresstack.spaceharvester.provingground.session.SessionTimeline;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/**
 * „Gherkin-Vorschlag“ einer Testsitzung (ADR 0050, Schritt 8; Angelo 01.12.2026): oben die Sitzung, darunter die zwei
 * Stufen, die der Chat vorschlägt. Stufe 1 sind die Schritte: je Abschnitt der Aufnahme sein fachlicher Satz mit seinen
 * Aktionen, daneben der Java-Code, der daraus wird (der aufgezeichnete Code mit dem Satz als Annotation), darunter die
 * Aufnahme mit dem Gesagten. Stufe 2 ist das Feature aus bekannten Schritten. Jede Stufe lässt sich annehmen, ändern
 * (Text bearbeiten, „Änderung merken“) oder vom Chat neu erzeugen; ▶ führt den Vorschlag aus, ohne Dateien ins Projekt
 * zu schreiben. Die Ansicht bleibt offen, während der Chat arbeitet, und zeigt seine Änderungen sofort.
 */
final class GherkinProposalPanel extends JPanel {

    static final String TITLE = "Gherkin-Vorschlag aus der Sitzung";
    static final String STEPS_CAPTION = "Stufe 1: Schritte aus der Aufnahme";
    static final String FEATURE_CAPTION = "Stufe 2: Feature";
    static final String ACCEPT = "Annehmen";
    static final String KEEP = "Änderung merken";
    static final String ASK = "Mit dem Chat erzeugen";
    static final String RUN_TIP = "Vorschlag ausführen";
    static final String PROPOSED = "Vorschlag";
    static final String ACCEPTED = "Angenommen";
    static final String NONE = "Noch kein Vorschlag";
    static final String NO_DRAFT = "Zu dieser Sitzung gibt es noch keinen Vorschlag. Klick auf „" + ASK + "“. Erzähl "
            + "dem Chat dazu ruhig, worum es fachlich geht, oder häng Unterlagen an.";
    static final String LOADING = "Sitzung wird gelesen …";
    /** Anteil der Breite für die Sätze und die Aufnahme; der Java-Code rechts bekommt den Rest. */
    private static final double SENTENCES_SHARE = 0.4;
    /** Anteil der Höhe für Stufe 1. */
    private static final double STEPS_SHARE = 0.55;
    /** Who changed a stage when the tester edits it. */
    static final String BY_USER = "Benutzer";

    /** Was die Ansicht von Proving Ground braucht. */
    interface Actions {
        /** Stellt dem Chat {@code question} (öffnet ihn); false, wenn er gerade antwortet. */
        boolean ask(String question);

        /** Führt {@code draft} der Sitzung {@code log} aus; das Ergebnis kommt über {@link #result}. */
        void run(Path log, GherkinDraft draft);
    }

    /** Die Frage an den Chat für Stufe 1 einer Sitzung. */
    static String stepsQuestion(String session) {
        return "Mach aus der Testsitzung " + session + " die Schritte (Stufe 1): Teile die Aufnahme anhand des "
                + "Gesagten in Abschnitte und gib jedem seinen fachlichen Satz.";
    }

    /** Die Frage an den Chat für Stufe 2 einer Sitzung. */
    static String featureQuestion(String session) {
        return "Setz für die Testsitzung " + session + " aus den bekannten Schritten das Feature zusammen (Stufe 2).";
    }

    private final Path base;
    private final Executor io;
    private final LongSupplier clock;
    private final Actions actions;
    private final JComboBox<Path> logs = Comic.combo(value -> value instanceof Path path
            ? SessionCutPanel.label(path) : "");
    private final JTextArea stepsText = Comic.code();
    private final JTextArea recording = Comic.code();
    private final CaseCode java;
    private final CaseCode feature;
    private final JTextArea stepsCheck = Comic.note(" ");
    private final JTextArea featureCheck = Comic.note(" ");
    private final JLabel stepsState = Comic.muted(NONE);
    private final JLabel featureState = Comic.muted(NONE);
    final JButton acceptSteps = Comic.primary(ACCEPT, null);
    final JButton keepSteps = Comic.button(KEEP, null);
    final JButton askSteps = Comic.button(Glyph.SPARKLE, ASK, null);
    final JButton acceptFeature = Comic.primary(ACCEPT, null);
    final JButton keepFeature = Comic.button(KEEP, null);
    final JButton askFeature = Comic.button(Glyph.SPARKLE, ASK, null);
    final JButton run = Comic.button(com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons.play(), null, RUN_TIP);
    private final JTextArea result = Comic.note(" ");
    /** Der gezeigte Stand und seine Sitzung; null ohne Vorschlag. */
    private GherkinDraft draft;
    private Path shown;
    /** Das Protokoll, das zuletzt zu lesen begonnen wurde; ein älteres Ergebnis kommt nicht mehr an. */
    private Path loading;
    private boolean filling;
    /** Ob eine Änderung gespeichert wird: bis sie neu gelesen ist, nimmt keine Stufe eine weitere an. */
    private boolean saving;

    GherkinProposalPanel(Path base, List<Path> files, Path chosen, Executor io, LongSupplier clock, Actions actions) {
        super(new BorderLayout(0, 8));
        this.base = base;
        this.io = io;
        this.clock = clock;
        this.actions = actions;
        java = new CaseCode(io);
        feature = new CaseCode(io);
        setOpaque(false);
        files.forEach(logs::addItem);
        if (chosen != null && files.contains(chosen)) {
            logs.setSelectedItem(chosen);
        }
        recording.setEditable(false);
        JPanel top = row(Comic.formLabel("Sitzung"), logs);
        add(top, BorderLayout.NORTH);

        JSplitPane stepsLeft = new JSplitPane(JSplitPane.VERTICAL_SPLIT, Comic.scroll(stepsText),
                Comic.scroll(recording));
        stepsLeft.setResizeWeight(STEPS_SHARE);
        stepsLeft.setBorder(null);
        JSplitPane stepsBody = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, stepsLeft, java);
        stepsBody.setResizeWeight(SENTENCES_SHARE);
        stepsBody.setBorder(null);
        JComponent steps = stage(STEPS_CAPTION, stepsState, stepsBody, stepsCheck, acceptSteps, keepSteps, askSteps);
        JComponent whole = stage(FEATURE_CAPTION, featureState, feature, featureCheck, acceptFeature, keepFeature,
                askFeature, run);
        JPanel featureArea = new JPanel(new BorderLayout(0, 4));
        featureArea.setOpaque(false);
        featureArea.add(whole, BorderLayout.CENTER);
        featureArea.add(result, BorderLayout.SOUTH);
        JSplitPane stages = new JSplitPane(JSplitPane.VERTICAL_SPLIT, steps, featureArea);
        stages.setResizeWeight(STEPS_SHARE);
        stages.setBorder(null);
        add(stages, BorderLayout.CENTER);
        // die Anteile, sobald die Ansicht ihre Größe hat (einmal; danach zieht der Benutzer)
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent event) {
                if (getWidth() > 0 && getHeight() > 0) {
                    removeComponentListener(this);
                    stages.setDividerLocation(STEPS_SHARE);
                    stepsBody.setDividerLocation(SENTENCES_SHARE);
                }
            }
        });

        logs.addActionListener(event -> load());
        stepsText.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent event) {
                buttons();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent event) {
                buttons();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent event) {
                buttons();
            }
        });
        feature.onEdit(this::buttons);
        acceptSteps.addActionListener(event -> changeSteps(GherkinDraft.Status.ACCEPTED));
        keepSteps.addActionListener(event -> changeSteps(null));
        askSteps.addActionListener(event -> ask(stepsQuestion(SessionLog.name(selected()))));
        acceptFeature.addActionListener(event -> changeFeature(GherkinDraft.Status.ACCEPTED));
        keepFeature.addActionListener(event -> changeFeature(null));
        askFeature.addActionListener(event -> ask(featureQuestion(SessionLog.name(selected()))));
        run.addActionListener(event -> {
            if (draft != null && shown != null) {
                result.setText("Vorschlag läuft …");
                actions.run(shown, draft);
            }
        });
        load();
    }

    private static JPanel row(JComponent... parts) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        for (JComponent part : parts) {
            row.add(part);
        }
        return row;
    }

    private static JComponent stage(String caption, JLabel state, JComponent body, JTextArea check,
                                    JButton... buttons) {
        JPanel stage = new JPanel(new BorderLayout(0, 4));
        stage.setOpaque(false);
        JPanel head = new JPanel(new BorderLayout(8, 0));
        head.setOpaque(false);
        head.add(row(Comic.caption(caption), state), BorderLayout.WEST);
        head.add(row(buttons), BorderLayout.EAST);
        stage.add(head, BorderLayout.NORTH);
        stage.add(body, BorderLayout.CENTER);
        stage.add(check, BorderLayout.SOUTH);
        stage.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
        return stage;
    }

    /** Die gewählte Sitzung, oder null. */
    Path selected() {
        return (Path) logs.getSelectedItem();
    }

    /** Zeigt {@code log} (der Chat hat seinen Vorschlag geändert): nimmt es in die Auswahl und liest neu. */
    void reload(Path log) {
        boolean known = false;
        for (int i = 0; i < logs.getItemCount(); i++) {
            known |= logs.getItemAt(i).equals(log);
        }
        if (!known) {
            logs.insertItemAt(log, 0);
        }
        if (log.equals(selected())) {
            load();
        } else {
            logs.setSelectedItem(log); // liest über die Auswahl
        }
    }

    /** Das Ergebnis eines Laufs von ▶. */
    void result(String text) {
        result.setText(text);
    }

    private void ask(String question) {
        if (!actions.ask(question)) {
            stepsCheck.setText("Der Chat antwortet gerade. Frag ihn danach noch einmal.");
        }
    }

    /** What a session shows, read in the background. */
    private record Loaded(Path log, GherkinDraft draft, String timeline, String java, String stepsCheck,
                          String featureCheck, String problem) {
    }

    private void load() {
        Path log = selected();
        loading = log;
        if (log == null) {
            return;
        }
        stepsCheck.setText(LOADING);
        io.execute(() -> {
            Loaded loaded;
            try {
                loaded = read(base, log);
            } catch (IOException | RuntimeException broken) {
                loaded = new Loaded(log, null, "", "", "", "", "Die Sitzung ist nicht lesbar: "
                        + broken.getMessage());
            }
            Loaded done = loaded;
            SwingUtilities.invokeLater(() -> {
                if (done.log().equals(loading)) {
                    fill(done);
                }
            });
        });
    }

    /** Liest Sitzung, Vorschlag und die Prüfungen beider Stufen (im Hintergrund). */
    static Loaded read(Path base, Path log) throws IOException {
        SessionTimeline timeline = SessionTimeline.of(SessionLog.read(log));
        Optional<GherkinDraft> stored = GherkinDraft.read(log);
        if (stored.isEmpty()) {
            return new Loaded(log, null, timeline.render(), "", NO_DRAFT, "", null);
        }
        GherkinDraft draft = stored.get();
        List<String> known = DraftProject.known(base, SessionLog.name(log));
        String java = draft.steps().isEmpty() ? "" : draft.steps(GherkinDraft.stepsClass(SessionLog.name(log)),
                timeline, known);
        String steps = draft.steps().isEmpty() ? "Noch keine Schritte." : draft.checkSteps(timeline).render();
        String whole = draft.scenarios().isEmpty() ? "Noch kein Feature."
                : draft.checkFeature(timeline, known).render();
        return new Loaded(log, draft, timeline.render(), java, steps.strip(), whole.strip(), null);
    }

    private void fill(Loaded loaded) {
        filling = true;
        try {
            shown = loaded.log();
            draft = loaded.draft();
            recording.setText(loaded.timeline());
            recording.setCaretPosition(0);
            stepsText.setText(draft == null ? "" : draft.stepsText());
            String name = SessionLog.name(loaded.log());
            if (loaded.java().isEmpty()) {
                java.clear();
            } else {
                java.show("vorschlag/" + name + "/schritte", GherkinDraft.stepsClass(name) + ".java", loaded.java(),
                        false, null, null);
            }
            if (draft == null || draft.scenarios().isEmpty()) {
                feature.clear();
            } else {
                feature.show("vorschlag/" + name + "/feature", GherkinDraft.stepsClass(name) + CaseCode.FEATURE,
                        draft.featureText(), false, null, edited -> { });
            }
            stepsCheck.setText(loaded.problem() != null ? loaded.problem() : loaded.stepsCheck());
            featureCheck.setText(loaded.featureCheck().isEmpty() ? " " : loaded.featureCheck());
            stepsState.setText(state(draft == null || draft.steps().isEmpty(), draft == null ? null
                    : draft.stepsStatus()));
            featureState.setText(state(draft == null || draft.scenarios().isEmpty(), draft == null ? null
                    : draft.featureStatus()));
        } finally {
            filling = false;
            saving = false;
        }
        buttons();
    }

    private static String state(boolean empty, GherkinDraft.Status status) {
        return empty ? NONE : status == GherkinDraft.Status.ACCEPTED ? ACCEPTED : PROPOSED;
    }

    private boolean stepsChanged() {
        return draft != null && !stepsText.getText().equals(draft.stepsText())
                || draft == null && !stepsText.getText().isBlank();
    }

    private boolean featureChanged() {
        return draft != null && feature.shown() && !feature.text().equals(draft.featureText());
    }

    private void buttons() {
        if (filling) {
            return;
        }
        boolean hasSteps = draft != null && !draft.steps().isEmpty();
        boolean hasFeature = draft != null && !draft.scenarios().isEmpty();
        boolean stepsDirty = stepsChanged();
        boolean featureDirty = featureChanged();
        keepSteps.setEnabled(!saving && stepsDirty);
        acceptSteps.setEnabled(!saving && (stepsDirty || hasSteps
                && draft.stepsStatus() != GherkinDraft.Status.ACCEPTED));
        keepFeature.setEnabled(!saving && featureDirty);
        acceptFeature.setEnabled(!saving && (featureDirty || hasFeature
                && draft.featureStatus() != GherkinDraft.Status.ACCEPTED));
        askSteps.setEnabled(selected() != null);
        askFeature.setEnabled(selected() != null);
        run.setEnabled(!saving && hasFeature);
    }

    /** „Annehmen“ ({@code status} angenommen) oder „Änderung merken“ (null) für Stufe 1, mit dem bearbeiteten Text. */
    private void changeSteps(GherkinDraft.Status status) {
        GherkinDraft now;
        try {
            GherkinDraft current = draft != null ? draft : GherkinDraft.ofSteps(List.of(), BY_USER,
                    clock.getAsLong());
            now = stepsChanged() ? current.withStepsText(stepsText.getText(), BY_USER, clock.getAsLong()) : current;
        } catch (IllegalArgumentException wrong) {
            stepsCheck.setText(wrong.getMessage());
            return;
        }
        save(status == null ? now : now.withStepsStatus(status, clock.getAsLong()));
    }

    private void changeFeature(GherkinDraft.Status status) {
        if (draft == null) {
            return;
        }
        GherkinDraft now;
        try {
            now = featureChanged() ? draft.withFeatureText(feature.text(), BY_USER, clock.getAsLong()) : draft;
        } catch (IllegalArgumentException wrong) {
            featureCheck.setText(wrong.getMessage());
            return;
        }
        save(status == null ? now : now.withFeatureStatus(status, clock.getAsLong()));
    }

    private void save(GherkinDraft now) {
        Path log = shown;
        if (log == null || saving) {
            return;
        }
        // der neue Stand gilt sofort: eine folgende Änderung baut auf ihm auf, nicht auf dem alten
        draft = now;
        saving = true;
        buttons();
        io.execute(() -> {
            try {
                now.write(log);
                SwingUtilities.invokeLater(() -> reload(log));
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> {
                    saving = false;
                    buttons();
                    stepsCheck.setText("Nicht gespeichert: " + broken.getMessage());
                });
            }
        });
    }

    /** Für Tests und Bildschirmfotos: der Text der Schritte, wie er im Feld steht. */
    JTextArea stepsField() {
        return stepsText;
    }
}
