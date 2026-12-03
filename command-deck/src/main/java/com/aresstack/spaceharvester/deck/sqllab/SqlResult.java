package com.aresstack.spaceharvester.deck.sqllab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Ergebnis einer Abfrage.
 *
 * @param columns      Spalten, wie die Abfrage sie liefert
 * @param rows         Zeilen; jede hat einen Wert je Spalte, {@code null} für SQL-NULL. Zahlen, Text und
 *                     Wahrheitswerte kommen als solche, alles andere (Listen, Strukturen) so, wie der Server es
 *                     meldet
 * @param executedSql  was der Server tatsächlich ausgeführt hat (etwa mit ergänztem LIMIT), sonst leer
 * @param rowLimit     das Zeilenlimit, das der Server angewandt hat; 0, wenn er keines nennt
 * @param limitReached ob das Ergebnis am Limit endet, es also weitere Zeilen geben kann
 */
public record SqlResult(List<Column> columns, List<List<Object>> rows, String executedSql, int rowLimit,
                        boolean limitReached) {

    public SqlResult {
        columns = List.copyOf(columns);
        List<List<Object>> copied = new ArrayList<>(rows.size());
        for (List<Object> row : rows) {
            // List.copyOf nimmt kein null, SQL-NULL ist aber ein Wert
            copied.add(Collections.unmodifiableList(new ArrayList<>(row)));
        }
        rows = Collections.unmodifiableList(copied);
        executedSql = executedSql == null ? "" : executedSql;
    }

    /**
     * Eine Spalte des Ergebnisses.
     *
     * @param name     Name
     * @param type     Datentyp, wie der Server ihn nennt, sonst leer
     * @param temporal ob die Spalte eine Zeit ist
     */
    public record Column(String name, String type, boolean temporal) {

        public Column {
            name = name == null ? "" : name;
            type = type == null ? "" : type;
        }
    }
}
