package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.PillTabs;
import com.aresstack.spaceharvester.mainframe.outline.Outline;
import com.aresstack.spaceharvester.mainframe.outline.SourceLanguage;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReader;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReading;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;

/**
 * Die Analysen eines Programms im Command Deck (Angelo 28.11.2026): der Programmtext des gezeigten Editors, gelesen
 * als Darstellung seiner Fachlogik ({@link ProgramReader}). Drei Reiter in derselben Reiterzeile und Fußleiste wie im
 * Space Harvester: Datenobjekte (wo gesetzt, wo gelesen), Bezeichner (aus welchen Wörtern die Namen gebaut sind) und
 * Fachregeln (Entscheidungen, Fälle, Wiederholungen, Berechnungen, benannte Zustände aufgelöst). Doppelklick springt
 * zur Zeile im Editor. Gelesen wird nur, solange die Leiste zu sehen ist, und nur aus der Gliederung, die der Editor
 * ohnehin berechnet.
 */
public final class ProgramAnalyses implements AnalysesSource {

    public static final String DATA = "Datenobjekte";
    public static final String IDENTIFIERS = "Bezeichner";
    public static final String RULES = "Fachregeln";
    static final String NO_PROGRAM = "Kein Programm offen. Öffne in NDV, FTP oder Dateien ein Natural- oder "
            + "COBOL-Programm; die Analysen beziehen sich immer auf den gezeigten Editor.";
    static final String READING = "Programm wird gelesen …";
    static final String STATIC = "Statische Analyse des Programmtexts · keine Laufzeitaussage";
    private static final String EMPTY_CARD = "leer";
    private static final String TABS_CARD = "reiter";

    /**
     * Ein Programm, wie es gerade im Editor steht.
     *
     * @param source  wofür das Programm steht (der Editor); ein anderes räumt die Tabellen des vorigen
     * @param name     der Name des Dokuments
     * @param language die Parser-Sprache des Editors; leer, wenn er die Datei mit keinem Parser liest
     * @param outline die zuletzt berechnete Gliederung, leer solange der Editor noch liest bzw. ohne Parser
     * @param text    der Text des Editors
     * @param goTo    springt im Editor zu einer Zeile (ab 1)
     */
    public record Program(Object source, String name, Optional<SourceLanguage> language, Optional<Outline> outline,
                          String text, IntConsumer goTo) {
        public Program {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(name, "name");
            language = language == null ? Optional.empty() : language;
            outline = outline == null ? Optional.empty() : outline;
            text = text == null ? "" : text;
            goTo = goTo == null ? line -> { } : goTo;
        }

        /**
         * Warum es für dieses Programm keine Analyse gibt: kein Parser (dann kommt auch nie eine Gliederung) oder eine
         * andere Sprache als Natural und COBOL. Leer, wenn es eine gibt, auch solange die Gliederung noch berechnet
         * wird.
         */
        public Optional<String> unsupported() {
            if (language.isEmpty()) {
                return Optional.of(name + ": Diese Datei wird mit keinem Parser gelesen, daher gibt es keine "
                        + "Programmanalyse; sie liest Natural- und COBOL-Programme.");
            }
            if (!ProgramReader.supports(language.get())) {
                return Optional.of(name + ": Für " + language.get().label() + " gibt es keine Programmanalyse; sie "
                        + "liest Natural- und COBOL-Programme.");
            }
            return Optional.empty();
        }

        /** Die Programmanalyse, falls es für die Sprache eine gibt und die Gliederung schon da ist. */
        public Optional<ProgramReading> read() {
            return outline.filter(value -> unsupported().isEmpty() && ProgramReader.supports(value.language()))
                    .map(value -> ProgramReader.read(value, text));
        }
    }

    private final PillTabs tabs = new PillTabs();
    /** Spalten mit ihrem Anteil an der Breite (in Schriftgrößen): Namen und Regeln bekommen den Platz. */
    private final View data = new View(new String[]{"Datenobjekt", "Format", "Gesetzt in Zeile", "Gelesen in Zeile"},
            new int[]{4, 2, 2, 2});
    private final View identifiers = new View(new String[]{"Wort", "Vorkommen", "Bezeichner"}, new int[]{3, 2, 6});
    private final View rules = new View(new String[]{"Zeile", "Art", "Regel"}, new int[]{1, 3, 8});
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final JLabel empty = new JLabel();
    private final JPanel foot = new JPanel(new BorderLayout());
    private final JPanel actions = new JPanel();
    private final AnalysisTabRow row;
    private Program program;
    private boolean shown;
    private long ticket;
    /** Was zuletzt gelesen wurde, damit dieselbe Gliederung mit demselben Text nicht noch einmal gelesen wird. */
    private Outline readOutline;
    private String readText;

    public ProgramAnalyses() {
        rules.rowTipEverywhere = true;
        tabs.tab(DATA, data.panel).tab(IDENTIFIERS, identifiers.panel).tab(RULES, rules.panel);
        tabs.select(RULES);
        tabs.detachBar();
        Map<String, javax.swing.Icon> icons = new LinkedHashMap<>();
        icons.put(DATA, AnalysisTabIcons.dataObjects());
        icons.put(IDENTIFIERS, AnalysisTabIcons.identifiers());
        icons.put(RULES, AnalysisTabIcons.rules());
        row = new AnalysisTabRow(icons);
        row.follow(tabs);
        // Dieselbe Fußleiste wie überall: links die Lupe, die in der gezeigten Tabelle sucht, mittig die Reiter.
        com.aresstack.spaceharvester.app.ui.FindBar bar = new com.aresstack.spaceharvester.app.ui.FindBar(() -> content);
        bar.tools(row.bar());
        row.onChange(() -> SwingUtilities.invokeLater(bar::viewChanged));
        foot.setOpaque(false);
        foot.add(bar, BorderLayout.CENTER);
        actions.setOpaque(false);
        content.setOpaque(false);
        empty.setVerticalAlignment(JLabel.TOP);
        empty.setBorder(javax.swing.BorderFactory.createEmptyBorder(12, 12, 12, 12));
        content.add(empty, EMPTY_CARD);
        content.add(tabs, TABS_CARD);
        row.level(tabs);
        message(NO_PROGRAM);
    }

    /** Das Programm des gezeigten Editors; {@code null}, wenn keiner zu sehen ist. Nur auf dem EDT. */
    public void program(Program next) {
        if (next == null || program == null || next.source() != program.source()) {
            readOutline = null;
            readText = null;
        }
        program = next;
        refresh();
    }

    /** Das Programm, auf das sich die Analysen gerade beziehen. */
    public Optional<Program> program() {
        return Optional.ofNullable(program);
    }

    @Override
    public JComponent content() {
        return content;
    }

    @Override
    public JComponent foot() {
        return foot;
    }

    @Override
    public JComponent actions() {
        return actions;
    }

    @Override
    public List<JMenuItem> menu() {
        return List.of();
    }

    @Override
    public void shown(boolean visible) {
        if (shown == visible) {
            return;
        }
        shown = visible;
        refresh();
    }

    private void refresh() {
        Program current = program;
        if (current == null) {
            message(NO_PROGRAM);
            return;
        }
        Optional<String> unsupported = current.unsupported();
        if (unsupported.isPresent()) {
            message(unsupported.get());
            return;
        }
        Optional<Outline> outline = current.outline().filter(value -> ProgramReader.supports(value.language()));
        if (outline.isEmpty()) {
            message(READING);
            return;
        }
        if (!shown || outline.get() == readOutline && current.text().equals(readText)) {
            return;
        }
        long mine = ++ticket;
        Outline read = outline.get();
        if (readOutline == null) {
            // Noch nichts von diesem Programm gezeigt: nicht die Tabellen des vorigen stehen lassen.
            empty.setText("<html>" + escape(READING) + "</html>");
            cards.show(content, EMPTY_CARD);
        }
        String text = current.text();
        Thread.ofVirtual().name("deck-program-reading").start(() -> {
            ProgramReading result;
            try {
                result = ProgramReader.read(read, text);
            } catch (RuntimeException failed) {
                SwingUtilities.invokeLater(() -> {
                    if (mine == ticket) {
                        message(current.name() + ": Programmanalyse fehlgeschlagen ("
                                + failed.getClass().getSimpleName() + ").");
                    }
                });
                return;
            }
            SwingUtilities.invokeLater(() -> {
                if (mine == ticket) {
                    readOutline = read;
                    readText = text;
                    render(current, result);
                }
            });
        });
    }

    private void message(String text) {
        ticket++;
        readOutline = null;
        readText = null;
        empty.setText("<html>" + escape(text) + "</html>");
        cards.show(content, EMPTY_CARD);
    }

    private void render(Program current, ProgramReading reading) {
        data.clear(current.name() + " · " + reading.dataObjects().size() + " Datenobjekte");
        for (ProgramReading.DataObject item : reading.dataObjects()) {
            int declared = item.line();
            // Ein Klick springt zur Stelle: Name und Format zur Deklaration, die Zeilenlisten zu ihrer ersten Zeile.
            data.add(new Object[]{item.name(), item.format(), lines(item.writes()), lines(item.reads())},
                    new int[]{declared, declared, first(item.writes(), declared), first(item.reads(), declared)},
                    tooltip(item));
        }
        identifiers.clear(current.name() + " · " + reading.words().size() + " Wörter aus den Bezeichnern");
        for (ProgramReading.Word word : reading.words()) {
            identifiers.add(new Object[]{word.word(), word.occurrences(), String.join(", ", word.identifiers())},
                    new int[0], "<html>" + escape(String.join(", ", word.identifiers())) + "</html>");
        }
        rules.clear(current.name() + " · " + reading.rules().size() + " Stellen mit Fachlogik");
        for (ProgramReading.Rule rule : reading.rules()) {
            rules.add(new Object[]{rule.line() <= 0 ? "" : rule.line(), rule.kind().label(), rule.meaning()},
                    new int[]{rule.line(), rule.line(), rule.line()}, "<html>" + escape(rule.meaning()) + (rule.objects().isEmpty() ? ""
                            : "<br>Beteiligte Datenobjekte: " + escape(String.join(", ", rule.objects())))
                            + "</html>");
        }
        dataGoTo = current.goTo();
        cards.show(content, TABS_CARD);
        row.refresh();
    }

    private IntConsumer dataGoTo = line -> { };

    private static String tooltip(ProgramReading.DataObject item) {
        List<String> parts = new ArrayList<>();
        if (!item.area().isEmpty()) parts.add(item.area());
        if (!item.level().isEmpty()) parts.add("Stufe " + item.level());
        if (!item.parent().isEmpty()) parts.add("in " + item.parent());
        if (!item.value().isEmpty()) parts.add("Wert " + item.value());
        parts.add(item.line() <= 0 ? "deklariert im Copybook" : "deklariert in Zeile " + item.line());
        return String.join(" · ", parts);
    }

    private static int first(List<Integer> lines, int otherwise) {
        return lines.isEmpty() ? otherwise : lines.getFirst();
    }

    private static String lines(List<Integer> lines) {
        return lines.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Für Tests: die Reiter und ihre Tabellen. */
    PillTabs tabs() {
        return tabs;
    }

    DefaultTableModel model(String tab) {
        return switch (tab) {
            case DATA -> data.model;
            case IDENTIFIERS -> identifiers.model;
            default -> rules.model;
        };
    }

    JTable table(String tab) {
        return switch (tab) {
            case DATA -> data.table;
            case IDENTIFIERS -> identifiers.table;
            default -> rules.table;
        };
    }

    String status(String tab) {
        return switch (tab) {
            case DATA -> data.status.getText();
            case IDENTIFIERS -> identifiers.status.getText();
            default -> rules.status.getText();
        };
    }

    String emptyText() {
        return empty.getText();
    }

    /** Eine Tabelle mit Hinweiszeile; Doppelklick springt zur Zeile, Tooltip je Zeile. */
    private final class View {
        final JPanel panel = new JPanel(new BorderLayout(0, 6));
        final JLabel status = Comic.muted(" ");
        final DefaultTableModel model;
        /** Je Zeile und Spalte die Programmzeile, zu der ein Klick springt; {@code 0} springt nicht. */
        final List<int[]> lines = new ArrayList<>();
        final List<String> tips = new ArrayList<>();
        final JTable table;

        View(String[] columns, int[] shares) {
            model = new DefaultTableModel(columns, 0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return false;
                }
            };
            table = new JTable(model) {
                @Override
                public String getToolTipText(MouseEvent event) {
                    int row = rowAtPoint(event.getPoint());
                    if (row < 0) {
                        return null;
                    }
                    int column = columnAtPoint(event.getPoint());
                    String tip = tips.get(convertRowIndexToModel(row));
                    // Die erste Spalte (bzw. jede, wenn es nur die Zeilenangabe gibt) erklärt die Zeile; die übrigen
                    // zeigen ihren vollen Text, falls die Zelle ihn abschneidet.
                    if (tip != null && (column <= 0 || rowTipEverywhere)) {
                        return tip;
                    }
                    Object value = column < 0 ? null : getValueAt(row, column);
                    String text = value == null ? "" : value.toString();
                    return text.isBlank() ? null : "<html>" + escape(text) + "</html>";
                }
            };
            Comic.table(table);
            table.setAutoCreateRowSorter(true);
            // Mehr Breite geht an die letzte Spalte (Regel, Bezeichner, Lesestellen), nicht an die Zeilennummer.
            table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
            for (int column = 0; column < shares.length; column++) {
                table.getColumnModel().getColumn(column).setPreferredWidth(shares[column] * table.getFont().getSize());
            }
            table.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent event) {
                    // Ein Klick öffnet, wie überall: er springt im Editor zur Stelle.
                    if (event.getClickCount() != 1 || !SwingUtilities.isLeftMouseButton(event)) {
                        return;
                    }
                    int row = table.rowAtPoint(event.getPoint());
                    int column = table.columnAtPoint(event.getPoint());
                    if (row < 0 || column < 0) {
                        return;
                    }
                    int target = lineAt(table.convertRowIndexToModel(row), table.convertColumnIndexToModel(column));
                    if (target > 0) {
                        dataGoTo.accept(target);
                    }
                }
            });
            panel.setOpaque(false);
            status.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 2, 0, 2));
            status.setToolTipText(STATIC);
            panel.add(status, BorderLayout.NORTH);
            panel.add(Comic.scroll(table), BorderLayout.CENTER);
        }

        /** Ob der Tooltip der Zeile in jeder Spalte gilt (Fachregeln: die Regel mit ihren Datenobjekten). */
        boolean rowTipEverywhere;

        int lineAt(int modelRow, int modelColumn) {
            int[] row = lines.get(modelRow);
            return modelColumn < row.length ? row[modelColumn] : 0;
        }

        void clear(String message) {
            model.setRowCount(0);
            lines.clear();
            tips.clear();
            status.setText(message);
        }

        void add(Object[] values, int[] at, String tip) {
            model.addRow(values);
            lines.add(at);
            tips.add(tip);
        }
    }
}
