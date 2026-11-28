package com.aresstack.spaceharvester.app.ui.controls;

import javax.swing.JTable;

/** Tabellen der Editoren: was getippt ist, wird gespeichert, auch ohne Enter. */
public final class Tables {

    private Tables() {
    }

    /** Speichert eine offene Eingabe in die bisherige Zeile (vor dem Wechsel zu anderem Inhalt); ungültig: verwirft. */
    public static void commit(JTable table) {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) {
            table.getCellEditor().cancelCellEditing();
        }
    }

    /** Eine Eingabe endet beim Verlassen der Tabelle mit Speichern, nicht erst mit Enter. */
    public static JTable commitOnFocusLost(JTable table) {
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        return table;
    }
}
