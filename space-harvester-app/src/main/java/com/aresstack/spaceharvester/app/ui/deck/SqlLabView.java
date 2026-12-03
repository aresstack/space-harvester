package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Dialogs;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.controls.ComicDivider;
import com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane;
import com.aresstack.spaceharvester.app.ui.controls.SaveChooser;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlDataset;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetDetails;
import com.aresstack.spaceharvester.deck.sqllab.SqlDraft;
import com.aresstack.spaceharvester.deck.sqllab.SqlDrafts;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSession;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSessions;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabState;
import com.aresstack.spaceharvester.deck.sqllab.SqlProgress;
import com.aresstack.spaceharvester.deck.sqllab.SqlResult;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunReport;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunState;
import java.awt.BorderLayout;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;

/**
 * Eine SQL-Lab-Verbindung: links der Objektbrowser ({@link SqlLabObjectBrowser}), rechts oben der SQL-Editor mit den
 * Entwürfen ({@link SqlLabEditorPane}), darunter das Ergebnis ({@link SqlLabResultView}). Aktionen stehen in der
 * Leiste mit der Lupe ({@link #footTools()}), Stand und Fehler in der Statuszeile der App.
 *
 * <p>Ausgeführt wird ausschließlich über den Knopf „Ausführen“ und Strg+Eingabe im Editor. Der Chat bekommt von
 * dieser Ansicht nur {@link #drafts()}: Entwurf lesen, schreiben, anlegen. Damit lässt sich nichts ausführen.
 */
final class SqlLabView extends JPanel {

    static final String STOP_TIP = "Laufende Abfrage abbrechen";
    static final String EXPORT_TIP = "Ergebnis als CSV-Datei speichern (Semikolon-getrennt, für Excel)";
    static final String LOGIN_AGAIN = "Erneut anmelden";
    static final String CONNECT_AGAIN = "Erneut verbinden";
    static final String DRAFT_CHANGED = "Der Chat hat den Entwurf geändert (Strg+Z macht es rückgängig)";
    static final String DRAFT_CREATED = "Der Chat hat einen Entwurf angelegt";
    private static final int SIDEBAR_WIDTH = 300;
    /** Anteil des Editors an der Höhe über dem Ergebnis. */
    private static final double EDITOR_WEIGHT = 0.45;
    private static final double MILLIS_PER_SECOND = 1000.0;
    private static final String RESULT_FILE = "Ergebnis";

    private final SqlLabSession session;
    private final SqlLabObjectBrowser browser;
    private final SqlLabEditorPane editor;
    private final SqlLabResultView result = new SqlLabResultView();
    private final IconButton run;
    private final IconButton stop;
    private final JButton export = Comic.exportButton(EXPORT_TIP);
    private final JPanel footTools;
    private final SqlDrafts drafts = new ChatDrafts();
    private Consumer<StatusNote> status = note -> { };
    private StatusNote current = StatusNote.plain(" ");
    private SqlLabState lastState;
    private List<SqlDatabase> knownDatabases = List.of();
    private SqlRunReport shownReport;
    private String shownStep;
    /** „Speichern unter“: Ziel wählen (Dialog im Ausgabeordner der App); Tests setzen ein festes Ziel. */
    Function<String, Optional<Path>> saveTarget = this::chooseTarget;

    SqlLabView(SqlLabSession session) {
        super(new BorderLayout());
        this.session = session;
        setOpaque(false);
        browser = new SqlLabObjectBrowser(session, this::report);
        editor = new SqlLabEditorPane(session, this::report);
        browser.onInsert(editor::insert);
        browser.onOpenDraft(this::openDatasetQuery);

        JSplitPane work = new JSplitPane(JSplitPane.VERTICAL_SPLIT, editor, result);
        work.setResizeWeight(EDITOR_WEIGHT);
        work.setBorder(null);
        work.setOpaque(false);
        work.setContinuousLayout(true);
        ComicDivider.install(work, Comic.PALETTE);
        // Seitenleiste wie in den anderen Bereichen; unter der Arbeitsfläche der Platz für die Leiste mit der Lupe.
        var split = new LeftSidebarPane(browser.component(), DeckBars.withFind(work), SIDEBAR_WIDTH)
                .withDividerToggle();
        add(split, BorderLayout.CENTER);

        run = DeckBars.action(new FtpDatasetsView.PlayIcon(), SqlLabEditorPane.RUN_TIP, editor::run);
        stop = DeckBars.action(ComposerIcons.stop(), STOP_TIP, session::stop);
        export.addActionListener(e -> exportResult());
        footTools = DeckBars.tools(run, stop, editor.editorTools(), export);

        session.observe(changed -> SwingUtilities.invokeLater(this::sessionChanged));
        sessionChanged();
    }

    JComponent footTools() {
        return footTools;
    }

    void onStatus(Consumer<StatusNote> observer) {
        status = observer;
    }

    StatusNote status() {
        return current;
    }

    /** Was der Chat an dieser Verbindung darf: Entwurf lesen, schreiben, anlegen. Aus jedem Thread. */
    SqlDrafts drafts() {
        return drafts;
    }

    void dispose() {
        browser.dispose();
    }

    SqlLabObjectBrowser browser() {
        return browser;
    }

    SqlLabEditorPane editor() {
        return editor;
    }

    SqlLabResultView result() {
        return result;
    }

    JButton runButton() {
        return run;
    }

    JButton stopButton() {
        return stop;
    }

    JButton exportButton() {
        return export;
    }

    /**
     * Öffnet die Abfrage eines virtuellen Datasets als neuen Entwurf. Er läuft dort, wo das Dataset liegt (Datenbank,
     * Katalog, Schema), nicht dort, wo der gezeigte Entwurf läuft. Steht die Datenbank des Datasets in SQL Lab nicht
     * zur Wahl, bleibt die Datenbank des Entwurfs offen, und die Statuszeile sagt es.
     */
    void openDatasetQuery(SqlDatasetDetails details) {
        SqlDataset dataset = details.dataset();
        SqlDraft opened = editor.create(dataset, details.sql());
        String done = "Abfrage des Datasets „" + dataset.name() + "“ als Entwurf geöffnet";
        if (opened.database().isEmpty()) {
            report(new StatusNote(done + " · seine Datenbank"
                    + (dataset.databaseName().isEmpty() ? "" : " „" + dataset.databaseName() + "“")
                    + " steht in SQL Lab nicht zur Wahl, bitte eine Datenbank wählen", StatusNote.Tone.WARNING, null,
                    null));
            return;
        }
        report(StatusNote.plain(done));
    }

    /** Folgt der Sitzung: Zustand, Datenbankliste, Lauf und Ende einer Ausführung. Auf dem EDT. */
    void sessionChanged() {
        SqlLabState state = session.state();
        String step = session.step().orElse(null);
        if (state != lastState) {
            lastState = state;
            shownStep = step;
            stateChanged(state);
        } else if (state == SqlLabState.CONNECTING && step != null && !step.equals(shownStep)) {
            shownStep = step;
            report(StatusNote.plain(connecting() + " · " + step));
        }
        if (state == SqlLabState.CONNECTED && !session.databases().equals(knownDatabases)) {
            knownDatabases = session.databases();
            editor.databases(knownDatabases);
        }
        boolean running = session.running().isPresent();
        run.setEnabled(state == SqlLabState.CONNECTED && !running);
        stop.setEnabled(running && !session.stopping());
        if (running) {
            SqlProgress progress = session.progress().orElse(new SqlProgress(SqlRunState.PENDING, 0));
            result.running(progress, session.stopping());
            report(session.stopProblem()
                    .map(problem -> new StatusNote("Der Abbruch kam nicht an: " + problem, StatusNote.Tone.ERROR,
                            null, null))
                    .orElse(StatusNote.plain(title() + (session.stopping() ? "Abbruch verlangt …"
                            : progress.state().label() + (progress.percent() > 0 ? " · " + progress.percent() + " %"
                            : " …")))));
        } else {
            SqlRunReport last = session.lastRun().orElse(null);
            if (last != null && last != shownReport) {
                shownReport = last;
                result.show(last);
                report(summary(last));
            }
        }
        export.setEnabled(result.result().isPresent());
    }

    private void stateChanged(SqlLabState state) {
        switch (state) {
            case CONNECTING -> report(StatusNote.plain(shownStep == null ? connecting()
                    : connecting() + " · " + shownStep));
            case CONNECTED -> {
                knownDatabases = session.databases();
                browser.connected();
                editor.databases(knownDatabases);
            }
            // Den Weg zurück („Erneut anmelden“, „Erneut verbinden“) hängt report() an: an diese Meldung und an
            // jede spätere, solange der Zustand bleibt.
            case LOGIN_REQUIRED, FAILED -> report(new StatusNote(session.failure().orElse(state.label()),
                    StatusNote.Tone.ERROR, null, null));
            case DISCONNECTED -> report(StatusNote.plain(state.label()));
        }
    }

    /** Verbindet neu mit neuer Anmeldung; die Entwürfe bleiben. Solange eine Abfrage läuft, geht das nicht. */
    void reconnect() {
        try {
            session.reconnect();
        } catch (IllegalStateException refused) {
            report(new StatusNote(refused.getMessage(), StatusNote.Tone.WARNING, null, null));
        }
    }

    private String connecting() {
        return "Verbinde mit " + session.profile().label() + " …";
    }

    private String title() {
        return editor.ranTitle().isEmpty() ? "" : "„" + editor.ranTitle() + "“: ";
    }

    /** Das Ende einer Ausführung in einer Zeile: Zeilenzahl, Dauer und ein erreichtes Limit, oder der Grund. */
    private StatusNote summary(SqlRunReport report) {
        String took = String.format(Locale.GERMANY, "%.1f s", report.took().toMillis() / MILLIS_PER_SECOND);
        if (report.state() == SqlRunState.SUCCESS && report.result() != null) {
            SqlResult rows = report.result();
            NumberFormat number = NumberFormat.getIntegerInstance(Locale.GERMANY);
            String count = number.format(rows.rows().size()) + (rows.rows().size() == 1 ? " Zeile" : " Zeilen");
            if (rows.limitReached()) {
                return new StatusNote(title() + count + " · " + took + " · Limit"
                        + (rows.rowLimit() > 0 ? " " + number.format(rows.rowLimit()) : "")
                        + " erreicht, es kann weitere Zeilen geben", StatusNote.Tone.WARNING, null, null);
            }
            return StatusNote.plain(title() + count + " · " + took);
        }
        if (report.state() == SqlRunState.STOPPED) {
            return StatusNote.plain(title() + report.state().label() + " nach " + took);
        }
        String reason = report.error() == null || report.error().isBlank() ? report.state().label()
                : report.error().strip().lines().findFirst().orElse(report.state().label());
        return new StatusNote(title() + reason, StatusNote.Tone.ERROR, null, null);
    }

    /** Speichert die gezeigte Tabelle als CSV-Datei; es wird nichts neu abgerufen. */
    void exportResult() {
        SqlResult shown = result.result().orElse(null);
        if (shown == null) {
            report(new StatusNote("Kein Ergebnis zum Speichern", StatusNote.Tone.WARNING, null, null));
            return;
        }
        String name = (editor.ranTitle().isEmpty() ? RESULT_FILE : EakteBrowser.safeName(editor.ranTitle()))
                + SqlLabResultExport.EXTENSION;
        saveTarget.apply(name).ifPresent(target -> Background.execute(
                () -> SqlLabResultExport.write(shown, target),
                () -> report(StatusNote.plain("Gespeichert: " + target)),
                error -> report(new StatusNote("Nicht gespeichert: " + SqlLabSessions.describe(error),
                        StatusNote.Tone.ERROR, null, null))));
    }

    private Optional<Path> chooseTarget(String name) {
        JFileChooser chooser = SaveChooser.create(name);
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return Optional.empty();
        }
        Path target = chooser.getSelectedFile().toPath();
        if (Files.exists(target) && !Dialogs.confirm(this, "Speichern unter",
                "„" + target.getFileName() + "“ gibt es schon. Wirklich überschreiben?")) {
            return Optional.empty();
        }
        return Optional.of(target);
    }

    private void report(StatusNote note) {
        current = withWayBack(note);
        status.accept(current);
    }

    /**
     * Solange die Anmeldung fehlt oder das Verbinden gescheitert ist, trägt jede Meldung den Weg zurück als Link.
     * Sonst nähme ihn die nächste Meldung (das Ende der gescheiterten Abfrage, ein Fehler des Objektbrowsers) wieder
     * aus der Statuszeile, und es bliebe nur, die Verbindung samt Entwürfen zu schließen.
     */
    private StatusNote withWayBack(StatusNote note) {
        String again = switch (session.state()) {
            case LOGIN_REQUIRED -> LOGIN_AGAIN;
            case FAILED -> CONNECT_AGAIN;
            case CONNECTING, CONNECTED, DISCONNECTED -> null;
        };
        if (again == null || note.action() != null) {
            return note;
        }
        return new StatusNote(note.text() + " · " + again, note.tone(), again, this::reconnect, note.marks(),
                note.icon());
    }

    /**
     * Die Entwürfe für den Chat. Jeder Aufruf geht auf den EDT und wartet dort auf sein Ergebnis; er kommt dort als
     * Aufruf an, nicht als Eingabe, und kann darum nichts ausführen ({@link UserGesture}).
     */
    private final class ChatDrafts implements SqlDrafts {

        @Override
        public Optional<SqlDraft> current() {
            return onEdt(editor::current);
        }

        @Override
        public SqlDraft write(String sql) {
            return onEdt(() -> {
                SqlDraft written = editor.write(sql);
                report(StatusNote.plain(DRAFT_CHANGED));
                return written;
            });
        }

        @Override
        public SqlDraft create(String title, String sql) {
            return onEdt(() -> {
                SqlDraft created = editor.create(title, sql);
                report(StatusNote.plain(DRAFT_CREATED + ": „" + created.title() + "“"));
                return created;
            });
        }

        private <T> T onEdt(Supplier<T> work) {
            if (SwingUtilities.isEventDispatchThread()) {
                return work.get();
            }
            Object[] holder = new Object[1];
            try {
                SwingUtilities.invokeAndWait(() -> holder[0] = work.get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Abgebrochen", e);
            } catch (InvocationTargetException e) {
                throw e.getCause() instanceof RuntimeException known ? known
                        : new IllegalStateException(e.getCause());
            }
            @SuppressWarnings("unchecked")
            T done = (T) holder[0];
            return done;
        }
    }
}
