package com.aresstack.spaceharvester.deck.sqllab;

/**
 * Ein SQL-Entwurf, wie er im Editor steht.
 *
 * @param title    Titel des Entwurfs (Reiter)
 * @param sql      der Text
 * @param database Name der Datenbankverbindung, die für die Ausführung gewählt ist, sonst leer
 * @param catalog  gewählter Katalog, sonst leer
 * @param schema   gewähltes Schema, sonst leer
 */
public record SqlDraft(String title, String sql, String database, String catalog, String schema) {

    public SqlDraft {
        title = title == null ? "" : title;
        sql = sql == null ? "" : sql;
        database = database == null ? "" : database;
        catalog = catalog == null ? "" : catalog;
        schema = schema == null ? "" : schema;
    }
}
