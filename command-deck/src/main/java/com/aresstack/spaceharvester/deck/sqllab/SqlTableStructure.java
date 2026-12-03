package com.aresstack.spaceharvester.deck.sqllab;

import java.util.List;

/**
 * Aufbau einer Tabelle oder Sicht.
 *
 * @param schema  wo sie liegt
 * @param name    Name der Tabelle oder Sicht
 * @param columns Spalten in der Reihenfolge der Datenbank
 * @param comment Kommentar aus der Datenbank, sonst leer
 */
public record SqlTableStructure(SqlSchemaRef schema, String name, List<SqlColumn> columns, String comment) {

    public SqlTableStructure {
        columns = List.copyOf(columns);
        comment = comment == null ? "" : comment;
    }
}
