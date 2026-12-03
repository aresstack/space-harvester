package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.deck.sqllab.SqlProgress;
import com.aresstack.spaceharvester.deck.sqllab.SqlResult;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunReport;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunState;
import com.aresstack.spaceharvester.deck.sqllab.SqlValues;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GridBagLayout;
import java.util.Optional;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.plaf.basic.BasicHTML;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumn;

/**
 * Das Ergebnis der letzten Abfrage, die der Nutzer ausgeführt hat: eine Tabelle mit den Spalten, die die Abfrage
 * liefert (Datentyp im Tooltip der Spalte), Zahlen rechtsbündig, SQL-NULL als blasses „NULL“. Solange die Abfrage
 * läuft, steht hier ihr Zustand mit Fortschritt; scheitert sie, die Meldung der Datenbank im Wortlaut. Zeilenzahl,
 * Dauer und ein erreichtes Limit stehen in der Statuszeile der App.
 */
final class SqlLabResultView extends JPanel {

    static final String NULL_TEXT = "NULL";
    static final String HINT = "Abfrage oben schreiben und mit ► ausführen (Strg+Eingabe). Das Ergebnis erscheint hier.";
    private static final String HINT_CARD = "hint";
    private static final String RUNNING_CARD = "running";
    private static final String TABLE_CARD = "table";
    private static final String ERROR_CARD = "error";
    private static final int FULL = 100;
    /** Spaltenbreite: aus Kopf und den ersten Zeilen vermessen, in diesen Grenzen. */
    private static final int WIDTH_SAMPLE_ROWS = 50;
    private static final int MIN_COLUMN_WIDTH = 60;
    private static final int MAX_COLUMN_WIDTH = 360;
    private static final int COLUMN_PADDING = 24;
    /** So viele Zeichen zeigt der Tooltip einer Zelle höchstens. */
    private static final int TIP_LIMIT = 2000;

    private final CardLayout cards = new CardLayout();
    private final ResultModel model = new ResultModel();
    /** Tooltip je Spaltenkopf: Name und Datentyp, wie der Server ihn nennt. */
    private String[] headTips = new String[0];
    private final JTable table = Comic.table(new JTable(model) {
        @Override
        public String getToolTipText(java.awt.event.MouseEvent event) {
            int row = rowAtPoint(event.getPoint());
            int column = columnAtPoint(event.getPoint());
            if (row < 0 || column < 0) {
                return null;
            }
            // Lange Werte sind in der Zelle gekürzt: der Wert als Tooltip.
            return plainTip(SqlValues.text(getValueAt(row, column)));
        }

        @Override
        protected JTableHeader createDefaultTableHeader() {
            return new JTableHeader(columnModel) {
                @Override
                public String getToolTipText(java.awt.event.MouseEvent event) {
                    return plainTip(headTip(columnAtPoint(event.getPoint())));
                }
            };
        }
    });
    private final JLabel runningLabel = Comic.muted(" ");
    private final JProgressBar progress = new JProgressBar(0, FULL);
    private final JLabel errorTitle = new JLabel(" ");
    private final JTextArea errorText = Comic.code();
    private String shown = HINT_CARD;

    SqlLabResultView() {
        setLayout(cards);
        setOpaque(false);

        JPanel hint = new JPanel(new GridBagLayout());
        hint.setOpaque(false);
        hint.add(Comic.muted(HINT));
        add(hint, HINT_CARD);

        JPanel running = new JPanel(new GridBagLayout());
        running.setOpaque(false);
        JPanel runningBody = new JPanel(new BorderLayout(0, 8));
        runningBody.setOpaque(false);
        runningLabel.setHorizontalAlignment(SwingConstants.CENTER);
        progress.setStringPainted(true);
        runningBody.add(runningLabel, BorderLayout.NORTH);
        runningBody.add(progress, BorderLayout.CENTER);
        running.add(runningBody);
        add(running, RUNNING_CARD);

        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setDefaultRenderer(Object.class, new ValueRenderer());
        table.getAccessibleContext().setAccessibleName("Ergebnis der Abfrage");
        add(Comic.scroll(table), TABLE_CARD);

        JPanel error = new JPanel(new BorderLayout(0, 6));
        error.setOpaque(false);
        error.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        errorTitle.setFont(Comic.semiBold(13f));
        errorTitle.setForeground(Comic.RED);
        errorText.setLineWrap(true);
        errorText.setWrapStyleWord(true);
        errorText.getAccessibleContext().setAccessibleName("Meldung zur Abfrage");
        error.add(errorTitle, BorderLayout.NORTH);
        error.add(Comic.scroll(errorText), BorderLayout.CENTER);
        add(error, ERROR_CARD);
        getAccessibleContext().setAccessibleName("Ergebnis");
    }

    /** Die Abfrage läuft: Zustand und, soweit der Server ihn nennt, der Fortschritt. */
    void running(SqlProgress state, boolean stopping) {
        runningLabel.setText(stopping ? "Abbruch verlangt …" : state.state().label() + " …");
        boolean known = state.percent() > 0;
        progress.setIndeterminate(!known);
        progress.setValue(state.percent());
        progress.setString(known ? state.percent() + " %" : "");
        card(RUNNING_CARD);
    }

    /** Das Ende einer Ausführung: Tabelle oder Meldung. */
    void show(SqlRunReport report) {
        progress.setIndeterminate(false);
        if (report.state() == SqlRunState.SUCCESS && report.result() != null) {
            model.show(report.result());
            fitColumns();
            card(TABLE_CARD);
            return;
        }
        model.show(null);
        errorTitle.setText(switch (report.state()) {
            case STOPPED -> "Die Abfrage wurde abgebrochen";
            case TIMED_OUT -> "Die Abfrage lief länger, als der Server erlaubt";
            default -> "Die Abfrage ist gescheitert";
        });
        errorText.setText(report.error() == null ? "" : report.error());
        errorText.setCaretPosition(0);
        card(ERROR_CARD);
    }

    /** Das gezeigte Ergebnis, solange die Tabelle zu sehen ist. */
    Optional<SqlResult> result() {
        return TABLE_CARD.equals(shown) ? Optional.ofNullable(model.result) : Optional.empty();
    }

    JTable table() {
        return table;
    }

    /** Welche Karte gezeigt wird (für Tests): Hinweis, Lauf, Tabelle oder Meldung. */
    String shownCard() {
        return shown;
    }

    String errorTitle() {
        return errorTitle.getText();
    }

    String errorText() {
        return errorText.getText();
    }

    static boolean isTable(String card) {
        return TABLE_CARD.equals(card);
    }

    static boolean isError(String card) {
        return ERROR_CARD.equals(card);
    }

    static boolean isRunning(String card) {
        return RUNNING_CARD.equals(card);
    }

    private void card(String name) {
        shown = name;
        cards.show(this, name);
    }

    /** Jede Spalte so breit wie ihr Kopf und ihre ersten Zeilen, in Grenzen; die Tabelle rollt waagerecht. */
    private void fitColumns() {
        FontMetrics cellFont = table.getFontMetrics(table.getFont());
        FontMetrics headFont = table.getTableHeader().getFontMetrics(Comic.semiBold(12.5f));
        int rows = Math.min(model.getRowCount(), WIDTH_SAMPLE_ROWS);
        for (int index = 0; index < table.getColumnCount(); index++) {
            int width = headFont.stringWidth(model.getColumnName(index));
            for (int row = 0; row < rows; row++) {
                String text = SqlValues.text(model.getValueAt(row, index));
                width = Math.max(width, cellFont.stringWidth(text == null ? NULL_TEXT : text));
            }
            TableColumn column = table.getColumnModel().getColumn(index);
            column.setPreferredWidth(Math.max(MIN_COLUMN_WIDTH, Math.min(MAX_COLUMN_WIDTH, width + COLUMN_PADDING)));
            SqlResult.Column described = model.result.columns().get(index);
            headTips[index] = described.type().isEmpty() ? described.name()
                    : described.name() + " · " + described.type();
        }
    }

    /** Der Tooltip eines Spaltenkopfs: Name und Datentyp, wie der Server ihn nennt. */
    String headTip(int column) {
        return column >= 0 && column < headTips.length ? headTips[column] : null;
    }

    /**
     * Ein Tooltip mit Text aus der Datenbank: gekürzt, und nie als HTML gelesen (ein Wert, der mit {@code <html>}
     * beginnt, könnte sonst etwa ein Bild von außen laden).
     */
    static String plainTip(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        String cut = text.length() > TIP_LIMIT ? text.substring(0, TIP_LIMIT) + " …" : text;
        return BasicHTML.isHTMLString(cut) ? " " + cut : cut;
    }

    /** Die Zeilen und Spalten des Ergebnisses, unverändert. */
    private final class ResultModel extends AbstractTableModel {

        private SqlResult result;

        void show(SqlResult next) {
            result = next;
            headTips = new String[next == null ? 0 : next.columns().size()];
            fireTableStructureChanged();
        }

        @Override
        public int getRowCount() {
            return result == null ? 0 : result.rows().size();
        }

        @Override
        public int getColumnCount() {
            return result == null ? 0 : result.columns().size();
        }

        @Override
        public String getColumnName(int column) {
            return result.columns().get(column).name();
        }

        @Override
        public Object getValueAt(int row, int column) {
            java.util.List<Object> values = result.rows().get(row);
            return column < values.size() ? values.get(column) : null;
        }
    }

    /** Zeichnet einen Wert: Zahlen rechtsbündig, NULL blass und kursiv, alles andere wörtlich. */
    private static final class ValueRenderer extends DefaultTableCellRenderer {

        ValueRenderer() {
            putClientProperty("html.disable", Boolean.TRUE);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
                                                       int row, int column) {
            String text = SqlValues.text(value);
            super.getTableCellRendererComponent(table, text == null ? NULL_TEXT : text, selected, focus, row, column);
            setHorizontalAlignment(SqlValues.numeric(value) ? SwingConstants.RIGHT : SwingConstants.LEFT);
            setFont(text == null ? table.getFont().deriveFont(Font.ITALIC) : table.getFont());
            if (!selected) {
                setForeground(text == null ? Comic.MUTED : Comic.INK);
            }
            return this;
        }
    }
}
