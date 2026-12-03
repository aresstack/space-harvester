package com.aresstack.spaceharvester.deck.sqllab;

import java.util.Objects;

/**
 * Ein Schema einer Datenbank.
 *
 * @param databaseId Kennung der Datenbankverbindung
 * @param catalog    Katalog, oder {@code null}, wenn die Datenbank keine Kataloge hat oder der Standard gilt
 * @param schema     Name des Schemas
 */
public record SqlSchemaRef(int databaseId, String catalog, String schema) {

    public SqlSchemaRef {
        Objects.requireNonNull(schema, "schema");
        catalog = catalog == null || catalog.isBlank() ? null : catalog;
    }
}
