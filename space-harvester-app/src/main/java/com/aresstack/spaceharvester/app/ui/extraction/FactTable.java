package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.controls.TextContextMenu;
import com.aresstack.spaceharvester.app.ui.theme.AppColors;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.SourceReference;

import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Die Faktentabelle der Extraktion: Information · Wert · Stand · Fundstelle, gruppiert nach Abschnitten. Eine Tabelle
 * für die ganze Analyse (Extraktionsansicht) oder je Sachverhalt im Prüfpfad; überall dieselbe Darstellung, dasselbe
 * Kopieren (Strg+C, Kontextmenü) und derselbe Sprung zur Fundstelle per Klick. Nur auf dem EDT.
 */
final class FactTable {

    static final String[] COLUMNS = {"Information", "Wert", "Stand", "Fundstelle"};
    /** Spalte mit der Fundstelle; ein Klick springt in die Vorschau. */
    static final int SOURCE_COLUMN = 3;
    private static final int[] WIDTHS = {180, 240, 110, 200};

    private final Model model = new Model();
    private final JTable table = Comic.table(new HeadingTable(model));
    private Consumer<SourceReference> onSource;
    private Consumer<String> clipboard = FactTable::systemClipboard;

    /** @param onSource wird mit der Fundstelle gerufen, wenn der Nutzer auf sie klickt */
    FactTable(Consumer<SourceReference> onSource) {
        this.onSource = Objects.requireNonNull(onSource, "onSource");
        for (int column = 0; column < WIDTHS.length; column++) {
            table.getColumnModel().getColumn(column).setPreferredWidth(WIDTHS[column]);
        }
        table.setDefaultRenderer(Object.class, new Renderer());
        table.getAccessibleContext().setAccessibleName("Extrahierte Informationen");
        table.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_C, TextContextMenu.shortcutMask()), "copyValue");
        table.getActionMap().put("copyValue", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                copySelectedValue();
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                popup(event);
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                popup(event);
            }

            @Override
            public void mouseClicked(MouseEvent event) {
                int row = table.rowAtPoint(event.getPoint());
                if (event.getButton() == MouseEvent.BUTTON1
                        && table.columnAtPoint(event.getPoint()) == SOURCE_COLUMN) {
                    openSource(row);
                }
            }
        });
    }

    /** Die Zeilen; leer leert die Tabelle. */
    void rows(List<ExtractionRows.Row> rows) {
        model.rows(rows);
    }

    int rowCount() {
        return model.getRowCount();
    }

    JTable table() {
        return table;
    }

    /** Die Tabelle mit eigenem Scrollbalken, für eine Ansicht, die nur sie zeigt. */
    JComponent scrolling() {
        return Comic.scroll(table);
    }

    /** Die Tabelle samt Kopf ohne eigenen Scrollbalken, für eine Spalte, die als Ganzes scrollt. */
    JComponent embedded() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setOpaque(false);
        panel.add(table.getTableHeader(), BorderLayout.NORTH);
        panel.add(table, BorderLayout.CENTER);
        return panel;
    }

    void onSource(Consumer<SourceReference> action) {
        onSource = Objects.requireNonNull(action, "action");
    }

    void clipboard(Consumer<String> target) {
        clipboard = Objects.requireNonNull(target, "target");
    }

    /** Kopiert den Wert der gewählten Zeile; Überschriften und leere Werte nicht. */
    void copySelectedValue() {
        ExtractedField field = model.field(table.getSelectedRow());
        if (field != null && !field.value().isEmpty()) {
            clipboard.accept(field.value());
        }
    }

    private void popup(MouseEvent event) {
        if (!event.isPopupTrigger()) {
            return;
        }
        int row = table.rowAtPoint(event.getPoint());
        if (row >= 0) {
            table.setRowSelectionInterval(row, row);
        }
        ExtractedField field = model.field(row);
        JPopupMenu menu = new JPopupMenu();
        JMenuItem copy = new JMenuItem(TextContextMenu.COPY);
        copy.setEnabled(field != null && !field.value().isEmpty());
        copy.addActionListener(e -> copySelectedValue());
        menu.add(copy);
        menu.show(table, event.getX(), event.getY());
    }

    private void openSource(int row) {
        ExtractedField field = model.field(row);
        if (field != null && !field.source().isEmpty()) {
            onSource.accept(field.source());
        }
    }

    private static void systemClipboard(String value) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(value), null);
    }

    /**
     * Eine Tabelle, deren Überschriftzeilen über die ganze Breite laufen (UX-Manager 03.12.2026): Die Zellen zeichnen sie
     * leer, die Tabelle schreibt den Text danach über alle Spalten.
     */
    private static final class HeadingTable extends JTable {

        private final Model rows;

        HeadingTable(Model rows) {
            super(rows);
            this.rows = rows;
        }

        @Override
        protected void paintComponent(java.awt.Graphics graphics) {
            super.paintComponent(graphics);
            java.awt.Graphics2D g = (java.awt.Graphics2D) graphics.create();
            try {
                g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                        java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setFont(Comic.semiBold(HEADING_SIZE));
                java.awt.FontMetrics metrics = g.getFontMetrics();
                java.awt.Rectangle clip = g.getClipBounds();
                for (int row = 0; row < rows.getRowCount(); row++) {
                    ExtractionRows.Row shown = rows.row(row);
                    if (shown == null || !shown.isHeading()) {
                        continue;
                    }
                    java.awt.Rectangle cells = getCellRect(row, 0, true)
                            .union(getCellRect(row, getColumnCount() - 1, true));
                    if (clip != null && !clip.intersects(cells)) {
                        continue;
                    }
                    g.setColor(isRowSelected(row) ? getSelectionBackground() : Comic.SURFACE);
                    g.fillRect(cells.x, cells.y, cells.width, cells.height - 1);
                    g.setColor(isRowSelected(row) ? getSelectionForeground() : Comic.INK);
                    int baseline = cells.y + (cells.height - metrics.getHeight()) / 2 + metrics.getAscent();
                    g.drawString(shown.heading(), cells.x + HEADING_INSET, baseline);
                }
            } finally {
                g.dispose();
            }
        }
    }

    /** Schriftgröße der Überschriftzeilen, wie die Zellen. */
    private static final float HEADING_SIZE = 13f;
    /** Linker Abstand der Überschrift, wie der Text der ersten Zelle. */
    private static final int HEADING_INSET = 2;

    /** Zeilen der Tabelle: Überschrift oder Feld. */
    static final class Model extends AbstractTableModel {

        private List<ExtractionRows.Row> rows = List.of();

        void rows(List<ExtractionRows.Row> other) {
            rows = List.copyOf(other);
            fireTableDataChanged();
        }

        ExtractionRows.Row row(int index) {
            return index < 0 || index >= rows.size() ? null : rows.get(index);
        }

        ExtractedField field(int index) {
            ExtractionRows.Row row = row(index);
            return row == null ? null : row.field();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int column) {
            ExtractionRows.Row row = rows.get(rowIndex);
            if (row.isHeading()) {
                // Die Tabelle schreibt die Überschrift über alle Spalten ({@link HeadingTable}).
                return column == 0 ? row.heading() : "";
            }
            ExtractedField field = row.field();
            return switch (column) {
                case 0 -> ExtractionRows.label(field);
                case 1 -> ExtractionRows.value(field);
                case 2 -> ExtractionRows.word(field.status());
                default -> ExtractionRows.source(field.source());
            };
        }
    }

    /** Überschriften halbfett auf der Fläche, Stand in seiner Farbe, Fundstelle als Link mit vollem Auszug im Tooltip. */
    private final class Renderer extends DefaultTableCellRenderer {

        Renderer() {
            putClientProperty("html.disable", Boolean.TRUE);
        }

        @Override
        public Component getTableCellRendererComponent(JTable owner, Object value, boolean selected, boolean focused,
                                                       int row, int column) {
            super.getTableCellRendererComponent(owner, value, selected, focused, row, column);
            setFont(Comic.regular(13f));
            setToolTipText(null);
            setForeground(Comic.INK);
            if (!selected) {
                setBackground(AppColors.of("comic.fieldBg"));
            }
            ExtractionRows.Row shownRow = model.row(row);
            if (shownRow == null) {
                return this;
            }
            if (shownRow.isHeading()) {
                setText("");
                if (!selected) {
                    setBackground(Comic.SURFACE);
                }
                return this;
            }
            ExtractedField field = shownRow.field();
            switch (column) {
                case 1 -> {
                    if (field.value().isEmpty()) {
                        setForeground(Comic.MUTED);
                    } else if (!field.rawValue().equals(field.value())) {
                        setToolTipText("Im Dokument: " + field.rawValue());
                    }
                }
                case 2 -> {
                    setForeground(ExtractionRows.tone(field.status()));
                    setFont(Comic.semiBold(13f));
                    setToolTipText(ExtractionRows.origin(field));
                }
                case SOURCE_COLUMN -> {
                    if (!field.source().isEmpty()) {
                        setForeground(Comic.BLUE);
                        setToolTipText(field.source().excerpt().isEmpty() ? "Klick springt zur Fundstelle"
                                : "„" + field.source().excerpt() + "“ – Klick springt zur Fundstelle");
                    }
                }
                default -> {
                }
            }
            return this;
        }
    }
}
