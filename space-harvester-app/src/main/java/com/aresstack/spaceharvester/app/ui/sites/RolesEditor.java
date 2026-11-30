package com.aresstack.spaceharvester.app.ui.sites;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.controls.SideHead;
import com.aresstack.spaceharvester.app.ui.controls.Tables;
import com.aresstack.spaceharvester.provingground.model.TestUser;

import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.List;
import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;

/**
 * Die Rollen einer Webseite (ADR 0050 Abschnitt 6; bis dahin die Testbenutzer des Projekts): Name (auf den sich
 * Testfälle und Schritte beziehen), KeePass-Eintrag mit Benutzername, Passwort, gegebenenfalls OTP-Geheimnis und der
 * Adresse im URL-Feld, Beschreibung, und welche die Standardrolle ist. Gespeichert wird nur der Name des Eintrags;
 * gelesen wird er erst im Lauf.
 */
public final class RolesEditor extends JPanel {

    public static final String ADD_TIP = "Rolle hinzufügen";
    public static final String HEADING = "Rollen";
    /** So viele Zeilen zeigt die Tabelle mindestens, auch mit weniger Rollen. */
    public static final int MIN_VISIBLE_ROWS = 3;
    public static final String DELETE_TIP = "Rolle löschen";
    public static final String CHANGE_PASSWORD_TIP = "Passwort dieser Rolle auf der Webseite ändern und in KeePass "
            + "speichern";

    private final Rows rows = new Rows();
    private final JTable table = Tables.commitOnFocusLost(Comic.table(new JTable(rows)));
    private final JComboBox<String> entries = Comic.combo();
    private final IconButton add = new IconButton(ComposerIcons.plus(12), ADD_TIP).compact();
    private final IconButton delete = new IconButton(Glyph.TRASH, DELETE_TIP).compact();
    /** „Passwort ändern“ der gewählten Rolle (Auftrag 3b); wer die Rollen zeigt, schaltet ihn und sagt warum. */
    private final IconButton changePassword = new IconButton(Glyph.KEY_CHANGE, CHANGE_PASSWORD_TIP).compact();
    /** KeePass-Einträge, die während einer Eingabe in der Spalte ankamen. */
    private List<String> pendingEntries;

    public RolesEditor() {
        super(new BorderLayout(0, 4));
        setOpaque(false);
        entries.setEditable(true);
        DefaultCellEditor entryEditor = new DefaultCellEditor(entries);
        entryEditor.addCellEditorListener(new javax.swing.event.CellEditorListener() {
            @Override
            public void editingStopped(javax.swing.event.ChangeEvent event) {
                applyPendingEntries();
            }

            @Override
            public void editingCanceled(javax.swing.event.ChangeEvent event) {
                applyPendingEntries();
            }
        });
        table.getColumnModel().getColumn(Rows.ENTRY).setCellEditor(entryEditor);
        table.getColumnModel().getColumn(Rows.DEFAULT).setMaxWidth(72);
        add.addActionListener(event -> {
            rows.add();
            int last = rows.getRowCount() - 1;
            table.setRowSelectionInterval(last, last);
            table.editCellAt(last, Rows.NAME);
        });
        delete.addActionListener(event -> {
            if (table.isEditing()) {
                table.getCellEditor().cancelCellEditing();
            }
            rows.remove(table.getSelectedRow());
        });
        changePassword.setEnabled(false);
        add(new SideHead(HEADING, null).actions(add, delete, changePassword), BorderLayout.NORTH);
        // So hoch wie die Rollen (mindestens MIN_VISIBLE_ROWS Zeilen), nicht die ganze Resthöhe (UX 28.11.2026).
        JPanel sized = new JPanel(new BorderLayout()) {
            @Override
            public java.awt.Dimension getPreferredSize() {
                java.awt.Dimension size = super.getPreferredSize();
                java.awt.Insets insets = getInsets();
                int header = table.getTableHeader() == null ? 0 : table.getTableHeader().getPreferredSize().height;
                java.awt.Component scroll = getComponent(0);
                java.awt.Insets frame = scroll instanceof javax.swing.JComponent framed ? framed.getInsets()
                        : new java.awt.Insets(0, 0, 0, 0);
                int lines = Math.max(MIN_VISIBLE_ROWS, rows.getRowCount());
                return new java.awt.Dimension(size.width, insets.top + insets.bottom + frame.top + frame.bottom
                        + header + lines * table.getRowHeight());
            }
        };
        sized.setOpaque(false);
        sized.add(Comic.scroll(table), BorderLayout.CENTER);
        add(sized, BorderLayout.CENTER);
    }

    /**
     * @param users       die Rollen
     * @param defaultUser die Standardrolle, oder null
     * @param changed     bekommt nach jeder Änderung Rollen und Standardrolle; null = nur lesen
     */
    public void show(List<TestUser> users, String defaultUser, Changed changed) {
        // Typed but not confirmed: saved into the shown level before another one is shown (Codex #1770)
        Tables.commit(table);
        rows.show(users, defaultUser, changed);
    }

    /** Die Einträge aus KeePass als Auswahl in der Spalte „KeePass-Eintrag“ (eintippen geht immer). */
    public void entries(List<String> titles) {
        if (table.isEditing() && table.getEditingColumn() == Rows.ENTRY) {
            // Refilling the combo now would end the edit and save an empty entry (Codex #1770): after the edit.
            pendingEntries = List.copyOf(titles);
            return;
        }
        entries.removeAllItems();
        titles.forEach(entries::addItem);
    }

    private void applyPendingEntries() {
        List<String> titles = pendingEntries;
        if (titles != null) {
            pendingEntries = null;
            SwingUtilities.invokeLater(() -> entries(titles));
        }
    }

    /** Der Knopf „Passwort ändern“ der gewählten Rolle. */
    public IconButton changePassword() {
        return changePassword;
    }

    /** {@code listener} hört jede Änderung der gewählten Rolle. */
    public void onSelection(Runnable listener) {
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                listener.run();
            }
        });
    }

    /** Der Name der gewählten Rolle, oder null. */
    public String selectedName() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= rows.getRowCount()) {
            return null;
        }
        String name = rows.getValueAt(row, Rows.NAME).toString();
        return name.isBlank() ? null : name;
    }

    public Rows rows() {
        return rows;
    }

    /** Bekommt nach jeder Änderung Rollen, Standardrolle und umbenannte Rollen (alter Name → neuer). */
    @FunctionalInterface
    public interface Changed {
        void accept(List<TestUser> users, String defaultUser, java.util.Map<String, String> renamed);
    }

    /** Eine Zeile; der Name darf beim Bearbeiten kurz leer sein. */
    record Row(String name, String vaultEntry, String description, boolean standard) {
    }

    public static final class Rows extends AbstractTableModel {

        public static final int NAME = 0;
        public static final int ENTRY = 1;
        public static final int DESCRIPTION = 2;
        public static final int DEFAULT = 3;
        private static final String[] COLUMNS = {"Name", "KeePass-Eintrag", "Beschreibung", "Standard"};

        private final List<Row> rows = new ArrayList<>();
        /** Je Zeile der Name, unter dem der Benutzer zuletzt gespeichert wurde ("" = neu): so wird Umbenennen erkannt. */
        private final List<String> saved = new ArrayList<>();
        private Changed changed;

        public void show(List<TestUser> users, String defaultUser, Changed listener) {
            rows.clear();
            saved.clear();
            changed = listener;
            for (TestUser user : users) {
                rows.add(new Row(user.name(), user.vaultEntry(), user.description(), user.name().equals(defaultUser)));
                saved.add(user.name());
            }
            fireTableDataChanged();
        }

        public void add() {
            rows.add(new Row("", "", "", false));
            saved.add("");
            int index = rows.size() - 1;
            fireTableRowsInserted(index, index);
        }

        public void remove(int row) {
            if (row < 0 || row >= rows.size()) {
                return;
            }
            rows.remove(row);
            saved.remove(row);
            fireTableRowsDeleted(row, row);
            publish();
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return changed != null;
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == DEFAULT ? Boolean.class : Object.class;
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            if (row < 0 || row >= rows.size()) {
                return;
            }
            Row old = rows.get(row);
            String text = value == null ? "" : value.toString().strip();
            Row next = switch (column) {
                case NAME -> new Row(text, old.vaultEntry(), old.description(), old.standard());
                case ENTRY -> new Row(old.name(), text, old.description(), old.standard());
                case DESCRIPTION -> new Row(old.name(), old.vaultEntry(), text, old.standard());
                case DEFAULT -> new Row(old.name(), old.vaultEntry(), old.description(), Boolean.TRUE.equals(value));
                default -> old;
            };
            if (next.equals(old)) {
                return;
            }
            if (column == DEFAULT && next.standard()) {
                // nur einer ist Standard
                for (int i = 0; i < rows.size(); i++) {
                    Row other = rows.get(i);
                    if (other.standard()) {
                        rows.set(i, new Row(other.name(), other.vaultEntry(), other.description(), false));
                    }
                }
            }
            rows.set(row, next);
            fireTableDataChanged();
            publish();
        }

        /** Benutzer mit Namen (ohne Namen noch in Arbeit, nicht gespeichert); der Standard, falls er einen Namen hat. */
        private void publish() {
            if (changed == null) {
                return;
            }
            List<TestUser> users = new ArrayList<>();
            String standard = null;
            List<String> seen = new ArrayList<>();
            for (Row row : rows) {
                if (row.name().isBlank() || seen.contains(row.name())) {
                    continue;
                }
                seen.add(row.name());
                users.add(new TestUser(row.name(), row.vaultEntry(), row.description()));
                if (row.standard()) {
                    standard = row.name();
                }
            }
            java.util.Map<String, String> renamed = new java.util.LinkedHashMap<>();
            for (int i = 0; i < rows.size(); i++) {
                String before = saved.get(i);
                String now = rows.get(i).name();
                if (!before.isBlank() && !now.isBlank() && !before.equals(now)) {
                    renamed.put(before, now);
                }
                if (!now.isBlank()) {
                    saved.set(i, now);
                }
            }
            changed.accept(users, standard, renamed);
        }

        @Override
        public Object getValueAt(int row, int column) {
            Row r = rows.get(row);
            return switch (column) {
                case NAME -> r.name();
                case ENTRY -> r.vaultEntry();
                case DESCRIPTION -> r.description();
                case DEFAULT -> r.standard();
                default -> "";
            };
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
    }
}
