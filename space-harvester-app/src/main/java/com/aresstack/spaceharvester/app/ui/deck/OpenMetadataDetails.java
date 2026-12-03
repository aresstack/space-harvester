package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.deck.metadata.MetadataAsset;
import com.aresstack.spaceharvester.deck.metadata.MetadataColumn;
import com.aresstack.spaceharvester.deck.metadata.MetadataTableDetails;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.table.AbstractTableModel;

/**
 * Rechts neben dem Objektbrowser: das gewählte Objekt mit Weg, fachlicher Beschreibung und – bei Tabellen – den
 * Spalten mit Datentyp, Schlüssel, Beschreibung und Tags, darunter Tags, Verantwortliche und Domänen. Nur Anzeige;
 * ändern lässt sich hier nichts.
 */
final class OpenMetadataDetails extends JPanel {

    static final String HINT = "Links ein Objekt wählen: Beschreibung und Spalten erscheinen hier.";
    static final String NO_DESCRIPTION = "Keine Beschreibung gepflegt.";
    static final String[] HEADS = {"Spalte", "Datentyp", "Schlüssel", "Beschreibung", "Tags"};
    private static final int GAP = 8;
    private static final int PADDING = 12;
    private static final float TITLE_SIZE = 16f;

    private final JLabel title = new JLabel(" ");
    private final JLabel path = Comic.muted(" ");
    private final JTextArea description = Comic.note(HINT);
    private final JTextArea facts = Comic.note("");
    private final ColumnModel columns = new ColumnModel();
    private final JTable table = Comic.table(new JTable(columns));
    private final JPanel tableHolder = new JPanel(new BorderLayout());

    OpenMetadataDetails() {
        super(new BorderLayout(0, GAP));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING));
        title.setFont(Comic.semiBold(TITLE_SIZE));
        title.setForeground(Comic.INK);
        JPanel head = new JPanel();
        head.setOpaque(false);
        head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
        for (javax.swing.JComponent part : new javax.swing.JComponent[] {title, path, description, facts}) {
            part.setAlignmentX(LEFT_ALIGNMENT);
            head.add(part);
        }
        description.setBorder(BorderFactory.createEmptyBorder(GAP, 0, 0, 0));
        facts.setForeground(Comic.MUTED);
        facts.setVisible(false);
        add(head, BorderLayout.NORTH);
        tableHolder.setOpaque(false);
        tableHolder.add(Comic.scroll(table), BorderLayout.CENTER);
        tableHolder.setVisible(false);
        add(tableHolder, BorderLayout.CENTER);
    }

    /** Zeigt ein Objekt; {@code null} zeigt den Hinweis. */
    void show(OpenMetadataObjectBrowser.Shown shown) {
        if (shown == null || shown.asset() == null && shown.column() == null) {
            title.setText(" ");
            path.setText(" ");
            description.setText(HINT);
            facts.setVisible(false);
            columns.show(List.of());
            tableHolder.setVisible(false);
            return;
        }
        MetadataColumn column = shown.column();
        MetadataAsset asset = shown.asset();
        MetadataTableDetails details = shown.table();
        title.setText(column != null ? column.name() + (column.dataType().isEmpty() ? "" : "  " + column.dataType())
                : asset.label());
        path.setText(shown.path());
        String text = column != null ? column.description() : asset.description();
        description.setText(text.isBlank() ? NO_DESCRIPTION : text.strip());
        List<String> lines = new ArrayList<>();
        if (column != null) {
            add(lines, "Schlüssel", column.constraint().isEmpty() ? List.of() : List.of(column.constraint()));
            add(lines, "Tags", column.tags());
        } else if (details != null) {
            if (!details.tableType().isEmpty()) {
                lines.add("Art: " + details.tableType());
            }
            add(lines, "Tags", details.tags());
            add(lines, "Verantwortlich", details.owners());
            add(lines, "Domänen", details.domains());
        }
        if (asset != null && column == null && !asset.fqn().isEmpty()) {
            lines.add("Vollständiger Name: " + asset.fqn());
        }
        facts.setText(String.join("\n", lines));
        facts.setVisible(!lines.isEmpty());
        boolean withColumns = column == null && details != null && !details.columns().isEmpty();
        columns.show(withColumns ? details.columns() : List.of());
        tableHolder.setVisible(withColumns);
        revalidate();
        repaint();
    }

    private static void add(List<String> lines, String label, List<String> values) {
        if (!values.isEmpty()) {
            lines.add(label + ": " + String.join(", ", values));
        }
    }

    String titleText() {
        return title.getText();
    }

    String descriptionText() {
        return description.getText();
    }

    String factsText() {
        return facts.getText();
    }

    JTable table() {
        return table;
    }

    /** Die Spalten einer Tabelle, je Zeile eine; Unterspalten eingerückt mit ihrem Weg. */
    private static final class ColumnModel extends AbstractTableModel {

        private List<String[]> rows = List.of();

        void show(List<MetadataColumn> columns) {
            List<String[]> next = new ArrayList<>();
            columns.forEach(column -> flatten(column, "", next));
            rows = next;
            fireTableDataChanged();
        }

        private static void flatten(MetadataColumn column, String prefix, List<String[]> into) {
            into.add(new String[] {prefix + column.name(), column.dataType(), column.constraint(),
                    column.description().strip(), String.join(", ", column.tags())});
            column.children().forEach(child -> flatten(child, prefix + column.name() + ".", into));
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return HEADS.length;
        }

        @Override
        public String getColumnName(int column) {
            return HEADS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            return rows.get(row)[column];
        }
    }
}
