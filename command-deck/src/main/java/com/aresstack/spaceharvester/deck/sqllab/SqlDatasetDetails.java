package com.aresstack.spaceharvester.deck.sqllab;

import java.util.List;

/**
 * Metadaten eines Datasets.
 *
 * @param dataset    das Dataset
 * @param sql        bei einem virtuellen Dataset seine Abfrage, sonst leer
 * @param timeColumn die Zeitspalte, die das Dataset als Standard nennt, sonst leer
 * @param columns    Spalten, auch berechnete
 * @param metrics    Kennzahlen
 */
public record SqlDatasetDetails(SqlDataset dataset, String sql, String timeColumn, List<Column> columns,
                                List<Metric> metrics) {

    public SqlDatasetDetails {
        sql = sql == null ? "" : sql;
        timeColumn = timeColumn == null ? "" : timeColumn;
        columns = List.copyOf(columns);
        metrics = List.copyOf(metrics);
    }

    /**
     * Eine Spalte des Datasets.
     *
     * @param name        Name
     * @param type        Datentyp, sonst leer
     * @param label       Anzeigename, sonst leer
     * @param description Beschreibung, sonst leer
     * @param expression  bei einer berechneten Spalte ihr SQL-Ausdruck, sonst leer
     * @param temporal    ob die Spalte eine Zeit ist
     */
    public record Column(String name, String type, String label, String description, String expression,
                         boolean temporal) {

        public Column {
            type = type == null ? "" : type;
            label = label == null ? "" : label;
            description = description == null ? "" : description;
            expression = expression == null ? "" : expression;
        }
    }

    /**
     * Eine Kennzahl des Datasets.
     *
     * @param name        Name
     * @param label       Anzeigename, sonst leer
     * @param expression  SQL-Ausdruck
     * @param description Beschreibung, sonst leer
     */
    public record Metric(String name, String label, String expression, String description) {

        public Metric {
            label = label == null ? "" : label;
            expression = expression == null ? "" : expression;
            description = description == null ? "" : description;
        }
    }
}
