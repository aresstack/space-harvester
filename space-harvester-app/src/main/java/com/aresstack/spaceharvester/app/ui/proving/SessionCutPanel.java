package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.session.SessionCut;
import com.aresstack.spaceharvester.provingground.session.SessionEntry;
import com.aresstack.spaceharvester.provingground.session.SessionLog;

import javax.swing.DefaultListModel;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * „Abschnitt als Testfall übernehmen“ (Auftrag 3, Punkt 6): ein Sitzungsprotokoll des Projekts wählen (das neueste
 * zuerst), darin einen zusammenhängenden Abschnitt markieren und benennen; darunter stehen die Rückmeldungen und
 * Bemerkungen des Abschnitts. Aus dem Abschnitt macht {@link SessionCut} einen Testfall im heutigen Format.
 */
final class SessionCutPanel extends JPanel {

    /** Ordner der Sitzungsprotokolle im Testprojekt. */
    static final String FOLDER = "sitzungen";
    static final String ACCEPT = "Als Testfall übernehmen";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    /** Wie ein Protokoll in der Auswahl heißt: sein Beginn, lesbar. */
    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    /** Abstand zwischen Beschriftung und Feld. */
    private static final int GAP = 12;
    /** Der Knopf „Als Testfall übernehmen“, sobald das Fenster ihn gibt; wählbar nur mit Abschnitt und Name. */
    private javax.swing.JButton accept;
    private final javax.swing.JLabel missing = Comic.muted(" ");

    private final JComboBox<Path> logs = Comic.combo(value -> value instanceof Path path ? label(path) : "");
    private final DefaultListModel<SessionEntry> model = new DefaultListModel<>();
    private final JList<SessionEntry> list = Comic.list(new JList<>(model));
    private final JTextField name = Comic.field(28);
    private final JTextArea notes = Comic.note(" ");
    /** Der gemeinsame drehende Kreis über der Liste, solange ein Protokoll gelesen wird. */
    final com.aresstack.spaceharvester.app.ui.controls.BusyOverlay busy =
            new com.aresstack.spaceharvester.app.ui.controls.BusyOverlay(Comic.scroll(list));
    private final ZoneId zone;
    private final java.util.concurrent.Executor io;
    /** Das Protokoll, das zuletzt zu lesen begonnen wurde; ein älteres Ergebnis kommt nicht mehr an. */
    private Path loading;
    static final String LOADING = "Protokoll wird geladen …";
    private List<SessionEntry> entries = List.of();
    private String problem;

    /**
     * @param io liest das gewählte Protokoll im Hintergrund (ein Protokoll kann groß sein); das Ergebnis kommt auf dem
     *           Swing-Thread an
     */
    SessionCutPanel(List<Path> files, Path chosen, ZoneId zone, java.util.concurrent.Executor io) {
        super(new BorderLayout(0, 8));
        this.zone = zone;
        this.io = io;
        setOpaque(false);
        files.forEach(logs::addItem);
        list.setSelectionMode(ListSelectionModel.SINGLE_INTERVAL_SELECTION);
        list.setCellRenderer((owner, entry, index, selected, focused) -> {
            javax.swing.JLabel row = new javax.swing.JLabel(line(entry));
            row.setFont(owner.getFont());
            row.setOpaque(selected);
            row.setBackground(owner.getSelectionBackground());
            row.setForeground(selected ? owner.getSelectionForeground() : Comic.INK);
            row.setBorder(javax.swing.BorderFactory.createEmptyBorder(1, 4, 1, 4));
            // Playwrights Rohtext steht im Tooltip der Zeile
            row.setToolTipText(entry instanceof SessionEntry.Action action ? action.step().describe() : null);
            return row;
        });
        list.addListSelectionListener(event -> {
            showNotes();
            check();
        });
        javax.swing.ToolTipManager.sharedInstance().registerComponent(list);
        name.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent event) {
                check();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent event) {
                check();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent event) {
            }
        });
        logs.addActionListener(event -> load());
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.setOpaque(false);
        JPanel choosing = new JPanel(new BorderLayout(GAP, 0));
        choosing.setOpaque(false);
        choosing.add(label("Protokoll"), BorderLayout.WEST);
        JPanel combo = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        combo.setOpaque(false);
        combo.add(logs);
        choosing.add(combo, BorderLayout.CENTER);
        top.add(choosing, BorderLayout.NORTH);
        top.add(Comic.muted("Den Abschnitt markieren: ersten Eintrag anklicken, letzten mit Umschalt"),
                BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);
        busy.setText(LOADING);
        add(busy, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout(0, 4));
        bottom.setOpaque(false);
        bottom.add(Comic.row(Comic.caption("Rückmeldungen und Bemerkungen im Abschnitt")), BorderLayout.NORTH);
        bottom.add(notes, BorderLayout.CENTER);
        JPanel naming = new JPanel(new BorderLayout(GAP, 4));
        naming.setOpaque(false);
        naming.add(label("Name des Testfalls"), BorderLayout.WEST);
        naming.add(name, BorderLayout.CENTER);
        naming.add(missing, BorderLayout.SOUTH);
        bottom.add(naming, BorderLayout.SOUTH);
        add(bottom, BorderLayout.SOUTH);
        if (chosen != null) {
            logs.setSelectedItem(chosen);
        }
        load();
    }

    /** Die Protokolle im Ordner {@code folder}, das neueste zuerst; leer, wenn es keinen gibt. */
    static List<Path> logs(Path folder) throws IOException {
        if (folder == null || !Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> file.getFileName().toString().endsWith(SessionLog.EXTENSION))
                    .sorted(Comparator.comparing((Path file) -> file.getFileName().toString()).reversed())
                    .toList();
        }
    }

    /** Die Datei für eine neue Sitzung, benannt nach ihrem Beginn. */
    static Path newLog(Path folder, java.time.LocalDateTime now) {
        return folder.resolve(now.format(STAMP) + SessionLog.EXTENSION);
    }

    /** Der markierte Abschnitt als Testfall, oder null mit {@link #problem()}. */
    TestCase testCase() {
        problem = null;
        if (list.isSelectionEmpty()) {
            problem = "Kein Abschnitt markiert";
            return null;
        }
        if (name.getText().isBlank()) {
            problem = "Der Testfall braucht einen Namen";
            return null;
        }
        TestCase cut = SessionCut.testCase(name.getText().strip(), entries, list.getMinSelectionIndex(),
                list.getMaxSelectionIndex());
        if (cut.size() == 0) {
            problem = "Im markierten Abschnitt ist keine Aktion";
            return null;
        }
        return cut;
    }

    /** Gibt den Knopf „Als Testfall übernehmen“; er ist nur mit Abschnitt, Aktion darin und Name wählbar. */
    void accept(javax.swing.JButton button) {
        accept = button;
        check();
    }

    /** Ob „Als Testfall übernehmen“ jetzt geht; sonst sagt die Zeile unter dem Namen, was fehlt. */
    boolean acceptable() {
        return testCase() != null;
    }

    private void check() {
        boolean ready = acceptable();
        missing.setText(ready ? " " : problem);
        if (accept != null) {
            accept.setEnabled(ready);
        }
    }

    /** Die Rolle, als die die gewählte Sitzung lief, oder null. */
    String role() {
        return entries.stream().filter(SessionEntry.Started.class::isInstance).map(SessionEntry.Started.class::cast)
                .map(SessionEntry.Started::role).findFirst().orElse(null);
    }

    /** Warum {@link #testCase()} keinen Testfall ergab. */
    String problem() {
        return problem;
    }

    /** Markiert die Einträge {@code from} bis {@code to} und setzt den Namen (für Tests und das Bild an UX). */
    void choose(int from, int to, String caseName) {
        list.setSelectionInterval(from, to);
        name.setText(caseName);
    }

    private void load() {
        list.clearSelection();
        model.clear();
        entries = List.of();
        Path file = (Path) logs.getSelectedItem();
        loading = file;
        if (file == null) {
            notes.setText("Noch kein Sitzungsprotokoll in diesem Projekt");
            check();
            return;
        }
        notes.setText(" ");
        busy.setBusy(true);
        check();
        io.execute(() -> {
            List<SessionEntry> read;
            String failure = null;
            try {
                read = SessionLog.read(file);
            } catch (IOException broken) {
                read = List.of();
                failure = "Protokoll nicht lesbar: " + broken.getMessage();
            }
            List<SessionEntry> result = read;
            String problemText = failure;
            onEdt(() -> loaded(file, result, problemText));
        });
    }

    private void loaded(Path file, List<SessionEntry> read, String failure) {
        if (!file.equals(loading)) {
            return; // inzwischen ein anderes Protokoll gewählt
        }
        busy.setBusy(false);
        entries = read;
        read.forEach(model::addElement);
        if (failure != null) {
            notes.setText(failure);
        } else {
            showNotes();
        }
        check();
    }

    private static void onEdt(Runnable action) {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            javax.swing.SwingUtilities.invokeLater(action);
        }
    }

    private void showNotes() {
        if (list.isSelectionEmpty()) {
            notes.setText("Erst einen Abschnitt markieren");
            return;
        }
        List<String> lines = new ArrayList<>();
        for (SessionEntry note : SessionCut.notes(entries, list.getMinSelectionIndex(), list.getMaxSelectionIndex())) {
            lines.add(line(note));
        }
        notes.setText(lines.isEmpty() ? "Keine im Abschnitt" : String.join("\n", lines));
    }

    /** Eine Zeile der Liste: Uhrzeit und was geschah. */
    String line(SessionEntry entry) {
        String time = TIME.format(Instant.ofEpochMilli(entry.at()).atZone(zone));
        return time + "  " + switch (entry) {
            case SessionEntry.Started started -> "Beginn: " + started.website() + ", Rolle " + started.role();
            case SessionEntry.Action action -> StepWords.of(action.step());
            case SessionEntry.Feedback feedback -> feedback.passed() ? "Bestanden"
                    : "Nicht bestanden" + (feedback.reason() == null ? "" : ": " + feedback.reason());
            case SessionEntry.Remark remark -> (remark.spoken() ? "Gesprochen bis "
                    + TIME.format(Instant.ofEpochMilli(remark.end()).atZone(zone)) + ": " : "Bemerkung: ")
                    + remark.text();
            case SessionEntry.Ended ended -> "Ende";
        };
    }

    /** Beschriftung vor einem Feld, mit Luft dahinter (Schriftbreiten weichen je Darstellung etwas ab). */
    private static javax.swing.JLabel label(String text) {
        javax.swing.JLabel label = Comic.formLabel(text);
        label.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 0, 0, GAP));
        return label;
    }

    /** Der Beginn der Sitzung aus dem Dateinamen, lesbar („29.11.2026 09:30“); sonst der Dateiname. */
    static String label(Path file) {
        String name = file.getFileName().toString();
        String stamp = name.endsWith(SessionLog.EXTENSION)
                ? name.substring(0, name.length() - SessionLog.EXTENSION.length()) : name;
        try {
            return java.time.LocalDateTime.parse(stamp, STAMP).format(SHOWN);
        } catch (java.time.format.DateTimeParseException other) {
            return stamp;
        }
    }
}
