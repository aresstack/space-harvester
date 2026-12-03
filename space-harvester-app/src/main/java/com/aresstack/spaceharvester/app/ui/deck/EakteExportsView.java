package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.enterpriseai.ui.comic.paint.SidebarIcons;
import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.controls.ComicDivider;
import com.aresstack.spaceharvester.app.ui.controls.RememberedShare;
import com.aresstack.spaceharvester.app.ui.controls.SaveChooser;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.application.deadlines.AnnotatedExports;
import com.aresstack.spaceharvester.application.observe.Subscription;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.BorderFactory;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;

/**
 * Sicht „Exporte“ der E-Akte (Angelo, 03.12.2026: „Es soll an der Stelle, wo ich das beauftragt habe, nachher stehen,
 * dass es fertig ist, beziehungsweise zum Download angeboten werden“, nicht unter den Aufträgen): oben die annotierten
 * Exporte, der jüngste zuerst, mit ihrem Stand; darunter die Dokumente des gewählten Exports mit ihrem Ergebnis, damit
 * sofort zu sehen ist, wo etwas gefunden wurde. Die Knöpfe öffnen die annotierte Kopie, speichern sie an einen Ort
 * nach Wahl, öffnen den Ordner oder die Zusammenfassung und brechen einen laufenden Export ab.
 *
 * <p>Die Sicht liest nur {@link AnnotatedExports#runs()} und folgt den Meldungen des Dienstes (ADR 0027); gerechnet
 * wird im Auftrag, nie hier. Alle Aufrufe auf dem EDT.</p>
 */
final class EakteExportsView extends JPanel {

    static final String EMPTY = "Noch kein Export. Der Knopf rechts in der Leiste oder ein Rechtsklick auf eine Mappe "
            + "startet einen.";
    /** Wortlaut: UX-Manager, 03.12.2026. */
    static final String NOTHING_THERE = "kein PDF und kein Word-Dokument";
    static final String NO_SERVICE = "Der annotierte Export steht bereit, sobald der Analysedienst läuft.";
    static final String OPEN = "Öffnen";
    static final String SAVE = "Speichern unter …";
    static final String FOLDER = "Ordner öffnen";
    static final String SUMMARY = "Zusammenfassung öffnen";
    static final String CANCEL = "Lauf abbrechen";
    /** Unter diesem Schlüssel merkt sich die App die Teilung zwischen Exporten und ihren Dokumenten. */
    static final String SPLIT_KEY = "deck.eakte.exports.split";
    private static final double SPLIT_SHARE = 0.4;
    static final String[] RUN_COLUMNS = {"Export", "Beginn", "Stand"};
    static final String[] ENTRY_COLUMNS = {"Dokument", "Ergebnis", "Angaben", "Schlagworte", "Hinweis"};

    private static final String LIST_CARD = "list";
    private static final String MESSAGE_CARD = "message";
    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private final RunModel runModel = new RunModel();
    private final EntryModel entryModel = new EntryModel();
    private final JTable runTable = Comic.table(new TippedTable(runModel));
    private final JTable entryTable = Comic.table(new TippedTable(entryModel));
    private final JLabel message = Comic.muted(NO_SERVICE);
    private final CardLayout cards = new CardLayout();
    private final JPanel stage = new JPanel(cards);
    private final IconButton open = new IconButton(ComposerIcons.openExternal(), OPEN);
    private final IconButton save = new IconButton(ComposerIcons.download(), SAVE);
    private final IconButton folder = new IconButton(SidebarIcons.folder(), FOLDER);
    private final IconButton summary = new IconButton(ComposerIcons.document(), SUMMARY);
    private final IconButton cancel = new IconButton(ComposerIcons.stop(), CANCEL);
    private AnnotatedExports service;
    private Subscription subscription = Subscription.NONE;
    private Runnable onChange = () -> { };
    private Consumer<StatusNote> status = note -> { };
    private boolean refreshQueued;
    /** Solange {@link #refresh} die Läufe neu lädt: Die Auswahl ändert sich dabei nur technisch. */
    private boolean refreshing;
    /** Öffnen mit dem zugehörigen Programm bzw. im Dateimanager; Tests merken sich nur den Pfad. */
    Consumer<Path> opener = this::openWithDesktop;
    /** „Speichern unter“: Ziel wählen; Tests setzen ein festes Ziel. */
    Function<String, Optional<Path>> saveTarget = this::chooseTarget;

    EakteExportsView() {
        super(new BorderLayout());
        setBackground(Comic.SURFACE);

        runTable.getAccessibleContext().setAccessibleName("Annotierte Exporte");
        runTable.getColumnModel().getColumn(0).setPreferredWidth(260);
        runTable.getColumnModel().getColumn(1).setPreferredWidth(120);
        runTable.getColumnModel().getColumn(2).setPreferredWidth(360);
        runTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && !refreshing) {
                showEntries(Optional.empty());
            }
        });
        entryTable.getAccessibleContext().setAccessibleName("Dokumente des gewählten Exports");
        entryTable.getColumnModel().getColumn(0).setPreferredWidth(300);
        entryTable.getColumnModel().getColumn(1).setPreferredWidth(110);
        entryTable.getColumnModel().getColumn(2).setPreferredWidth(70);
        entryTable.getColumnModel().getColumn(3).setPreferredWidth(90);
        entryTable.getColumnModel().getColumn(4).setPreferredWidth(320);
        entryTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                updateActions();
            }
        });
        entryTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2 && event.getButton() == MouseEvent.BUTTON1) {
                    openChosen();
                }
            }
        });
        runTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2 && event.getButton() == MouseEvent.BUTTON1) {
                    openChosen();
                }
            }
        });

        open.addActionListener(e -> openChosen());
        save.addActionListener(e -> saveChosen());
        folder.addActionListener(e -> chosenRun().ifPresent(run -> opener.accept(run.folder())));
        summary.addActionListener(e -> chosenRun().flatMap(AnnotatedExports.Run::overview).ifPresent(opener));
        cancel.addActionListener(e -> chosenRun().ifPresent(run -> service.cancel(run.id())));
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4));
        actions.setOpaque(false);
        actions.add(open);
        actions.add(save);
        actions.add(folder);
        actions.add(summary);
        actions.add(cancel);
        JLabel title = new JLabel(EakteBrowser.EXPORTS);
        title.setFont(Comic.semiBold(13f));
        title.setForeground(Comic.INK);
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Comic.LINE),
                BorderFactory.createEmptyBorder(0, 10, 0, 4)));
        head.add(title, BorderLayout.WEST);
        head.add(actions, BorderLayout.EAST);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, Comic.scroll(runTable), Comic.scroll(entryTable));
        split.setBorder(null);
        split.setOpaque(false);
        split.setResizeWeight(SPLIT_SHARE);
        ComicDivider.install(split, Comic.PALETTE);
        // Die Teilung bleibt, wie der Benutzer sie gezogen hat (UX-Manager, 03.12.2026).
        RememberedShare share = new RememberedShare(split, SPLIT_KEY, SPLIT_SHARE);
        split.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && split.isShowing()) {
                share.restore();
            }
        });
        JPanel list = new JPanel(new BorderLayout());
        list.setOpaque(false);
        list.add(head, BorderLayout.NORTH);
        list.add(split, BorderLayout.CENTER);

        message.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel messagePanel = new JPanel(new BorderLayout());
        messagePanel.setOpaque(false);
        messagePanel.add(message, BorderLayout.CENTER);
        stage.setOpaque(false);
        stage.add(messagePanel, MESSAGE_CARD);
        stage.add(list, LIST_CARD);
        add(stage, BorderLayout.CENTER);
        refresh();
    }

    /** Schließt den Dienst an; {@code null} trennt ihn (etwa beim Neustart des Core). */
    void service(AnnotatedExports exports) {
        subscription.close();
        subscription = Subscription.NONE;
        service = exports;
        if (exports != null) {
            subscription = exports.observe(run -> SwingUtilities.invokeLater(() -> changed(run)));
        }
        refresh();
    }

    /** Meldet sich beim Dienst ab. */
    void close() {
        subscription.close();
        subscription = Subscription.NONE;
    }

    /** Ruft nach jeder Änderung der Liste, etwa für die Zahl am Reiter. */
    void onChange(Runnable observer) {
        onChange = observer;
    }

    /** Meldet das Ende eines Exports und Fehler beim Öffnen oder Speichern für die Statuszeile. */
    void onStatus(Consumer<StatusNote> observer) {
        status = observer;
    }

    /** Wie viele Exporte gerade laufen. */
    int running() {
        return (int) runModel.runs.stream().filter(run -> run.state() == AnnotatedExports.State.RUNNING).count();
    }

    /** Wählt den Export {@code id}, etwa den gerade gestarteten. */
    void select(String id) {
        refresh();
        for (int row = 0; row < runModel.runs.size(); row++) {
            if (runModel.runs.get(row).id().equals(id)) {
                runTable.getSelectionModel().setSelectionInterval(row, row);
                runTable.scrollRectToVisible(runTable.getCellRect(row, 0, true));
                return;
            }
        }
    }

    /** Die Tabelle der Dokumente des gewählten Exports (für Tests). */
    JTable entries() {
        return entryTable;
    }

    /** Die gezeigten Exporte (für Tests). */
    List<AnnotatedExports.Run> runs() {
        return List.copyOf(runModel.runs);
    }

    /** Der Stand eines Exports als Satz, wie die Tabelle und die Statuszeile ihn schreiben. */
    static String state(AnnotatedExports.Run run) {
        return switch (run.state()) {
            case RUNNING -> "läuft · " + run.entries().size() + " geprüft, "
                    + run.count(AnnotatedExports.Outcome.ANNOTATED) + " annotiert";
            case DONE -> "fertig · " + counts(run);
            case CANCELLED -> "abgebrochen · " + counts(run);
            case FAILED -> "fehlgeschlagen: " + run.message() + (run.entries().isEmpty() ? "" : " · " + counts(run));
        };
    }

    /** Die Ergebnisse in Worten; nur, was vorkommt. Der Grund steht unten beim Dokument, nicht in dieser Zeile. */
    private static String counts(AnnotatedExports.Run run) {
        if (run.entries().isEmpty()) {
            return NOTHING_THERE;
        }
        if (run.single() && run.entries().size() == 1) {
            return AnnotatedExports.word(run.entries().get(0).outcome());
        }
        List<String> parts = new ArrayList<>();
        for (AnnotatedExports.Outcome outcome : AnnotatedExports.Outcome.values()) {
            int count = run.count(outcome);
            if (count > 0) {
                parts.add(count + " " + AnnotatedExports.word(outcome));
            }
        }
        return String.join(", ", parts);
    }

    /** Für die Statuszeile: Ein einzeln bestelltes Dokument ohne Kopie nennt dort gleich seinen Grund. */
    private static String reason(AnnotatedExports.Run run) {
        if (!run.single() || run.entries().size() != 1) {
            return "";
        }
        AnnotatedExports.Entry only = run.entries().get(0);
        return only.file() != null || only.reason().isEmpty() ? "" : ". " + only.reason();
    }

    private void changed(AnnotatedExports.Run run) {
        if (run.state() != AnnotatedExports.State.RUNNING) {
            StatusNote.Tone tone = run.state() == AnnotatedExports.State.FAILED ? StatusNote.Tone.ERROR
                    : run.count(AnnotatedExports.Outcome.FAILED) > 0 ? StatusNote.Tone.WARNING : StatusNote.Tone.PLAIN;
            status.accept(new StatusNote("Annotierter Export „" + run.title() + "“: " + state(run) + reason(run), tone,
                    null, null));
        }
        // Ein Lauf über eine große Mappe meldet jedes Dokument: mehrere Meldungen in einem Zug zu einem Neuzeichnen
        // bündeln.
        if (!refreshQueued) {
            refreshQueued = true;
            SwingUtilities.invokeLater(() -> {
                refreshQueued = false;
                refresh();
            });
        }
    }

    private void refresh() {
        String chosen = chosenRun().map(AnnotatedExports.Run::id).orElse(null);
        Optional<AnnotatedExports.Entry> entry = chosenEntry();
        // Das Neuladen der Läufe leert kurz ihre Auswahl. Die Liste der Dokumente folgt deshalb erst am Ende, einmal,
        // und
        // behält das gewählte Dokument: Während ein Export läuft, kommt mit jedem Dokument eine Meldung.
        refreshing = true;
        try {
            runModel.runs = service == null ? List.of() : service.runs();
            runModel.fireTableDataChanged();
            if (runModel.runs.isEmpty()) {
                message.setText(service == null ? NO_SERVICE : EMPTY);
                cards.show(stage, MESSAGE_CARD);
            } else {
                cards.show(stage, LIST_CARD);
                int row = 0;
                for (int i = 0; i < runModel.runs.size(); i++) {
                    if (runModel.runs.get(i).id().equals(chosen)) {
                        row = i;
                    }
                }
                runTable.getSelectionModel().setSelectionInterval(row, row);
            }
        } finally {
            refreshing = false;
        }
        showEntries(entry);
        onChange.run();
    }

    /** Zeigt die Dokumente des gewählten Exports; {@code keep} bleibt gewählt, wenn der Export es noch führt. */
    private void showEntries(Optional<AnnotatedExports.Entry> keep) {
        entryModel.entries = chosenRun().map(AnnotatedExports.Run::entries).orElse(List.of());
        entryModel.fireTableDataChanged();
        keep.ifPresent(kept -> {
            for (int row = 0; row < entryModel.entries.size(); row++) {
                AnnotatedExports.Entry entry = entryModel.entries.get(row);
                if (entry.path().equals(kept.path()) && java.util.Objects.equals(entry.file(), kept.file())) {
                    entryTable.getSelectionModel().setSelectionInterval(row, row);
                }
            }
        });
        updateActions();
    }

    private void updateActions() {
        Optional<AnnotatedExports.Run> run = chosenRun();
        open.setEnabled(run.isPresent());
        save.setEnabled(chosenFile().isPresent());
        folder.setEnabled(run.isPresent());
        summary.setEnabled(run.flatMap(AnnotatedExports.Run::overview).isPresent());
        // Abbrechen gibt es nur, solange der gewählte Export läuft.
        cancel.setVisible(run.filter(shown -> shown.state() == AnnotatedExports.State.RUNNING).isPresent());
    }

    private Optional<AnnotatedExports.Run> chosenRun() {
        int row = runTable.getSelectedRow();
        return row >= 0 && row < runModel.runs.size() ? Optional.of(runModel.runs.get(row)) : Optional.empty();
    }

    private Optional<AnnotatedExports.Entry> chosenEntry() {
        int row = entryTable.getSelectedRow();
        return row >= 0 && row < entryModel.entries.size() ? Optional.of(entryModel.entries.get(row))
                : Optional.empty();
    }

    /** Die annotierte Kopie, um die es geht: die des gewählten Dokuments, sonst die einzige des Exports. */
    private Optional<Path> chosenFile() {
        Optional<Path> chosen = chosenEntry().map(AnnotatedExports.Entry::file);
        if (chosen.isPresent() || chosenEntry().isPresent()) {
            return chosen;
        }
        return chosenRun().map(AnnotatedExports.Run::files).filter(files -> files.size() == 1)
                .map(files -> files.get(0));
    }

    void openChosen() {
        Optional<Path> file = chosenFile();
        if (file.isPresent()) {
            opener.accept(file.get());
        } else {
            chosenRun().ifPresent(run -> opener.accept(run.folder()));
        }
    }

    void saveChosen() {
        chosenFile().ifPresent(file -> saveTarget.apply(file.getFileName().toString()).ifPresent(target ->
                Background.execute(() -> Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING),
                        () -> status.accept(StatusNote.plain("Gespeichert: " + target)),
                        error -> problem("Speichern", error))));
    }

    private void openWithDesktop(Path path) {
        Background.execute(() -> {
            if (!java.awt.Desktop.isDesktopSupported()) {
                throw new java.io.IOException("Öffnen wird von diesem System nicht unterstützt");
            }
            java.awt.Desktop.getDesktop().open(path.toFile());
        }, () -> { }, error -> problem("Öffnen", error));
    }

    private void problem(String what, Throwable error) {
        String reason = error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName() : error.getMessage();
        status.accept(new StatusNote(what + " nicht möglich: " + reason, StatusNote.Tone.ERROR, null, null));
    }

    private Optional<Path> chooseTarget(String name) {
        JFileChooser chooser = SaveChooser.create(name);
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return Optional.empty();
        }
        Path target = chooser.getSelectedFile().toPath();
        if (Files.exists(target) && !com.aresstack.spaceharvester.app.ui.Dialogs.confirm(this, "Speichern unter",
                "„" + target.getFileName() + "“ gibt es schon. Wirklich überschreiben?")) {
            return Optional.empty();
        }
        return Optional.of(target);
    }

    /** Tabelle, deren abgeschnittene Zellen ihren ganzen Text als Tooltip zeigen. */
    private static final class TippedTable extends JTable {

        TippedTable(AbstractTableModel model) {
            super(model);
        }

        @Override
        public String getToolTipText(MouseEvent event) {
            int row = rowAtPoint(event.getPoint());
            int column = columnAtPoint(event.getPoint());
            if (row < 0 || column < 0) {
                return null;
            }
            Object value = getValueAt(row, column);
            java.awt.Component cell = prepareRenderer(getCellRenderer(row, column), row, column);
            boolean cut = cell.getPreferredSize().width > getCellRect(row, column, false).width;
            return cut && value != null ? value.toString() : null;
        }
    }

    private static final class RunModel extends AbstractTableModel {

        private List<AnnotatedExports.Run> runs = List.of();

        @Override
        public int getRowCount() {
            return runs.size();
        }

        @Override
        public int getColumnCount() {
            return RUN_COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return RUN_COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            AnnotatedExports.Run run = runs.get(row);
            return switch (column) {
                case 0 -> run.title();
                case 1 -> WHEN.format(run.started());
                default -> state(run);
            };
        }
    }

    private static final class EntryModel extends AbstractTableModel {

        private List<AnnotatedExports.Entry> entries = List.of();

        @Override
        public int getRowCount() {
            return entries.size();
        }

        @Override
        public int getColumnCount() {
            return ENTRY_COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return ENTRY_COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            AnnotatedExports.Entry entry = entries.get(row);
            boolean counted = entry.outcome() == AnnotatedExports.Outcome.ANNOTATED && entry.facts() >= 0;
            return switch (column) {
                case 0 -> entry.path();
                case 1 -> AnnotatedExports.word(entry.outcome());
                case 2 -> counted ? String.valueOf(entry.facts()) : "";
                case 3 -> counted ? String.valueOf(entry.keywords()) : "";
                default -> entry.reason();
            };
        }
    }
}
