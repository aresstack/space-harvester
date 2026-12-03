package com.aresstack.spaceharvester.deck.sqllab;

/**
 * Ein Superset-Dataset: eine Tabelle (physisch) oder eine gespeicherte Abfrage (virtuell) mit eigenen Spalten und
 * Kennzahlen.
 *
 * @param id           Kennung beim Server
 * @param name         Name
 * @param virtual      ob das Dataset eine Abfrage ist statt einer Tabelle
 * @param databaseId   Kennung der Datenbankverbindung
 * @param databaseName ihr Name
 * @param catalog      Katalog, sonst leer
 * @param schema       Schema, sonst leer
 * @param description  Beschreibung, sonst leer
 */
public record SqlDataset(int id, String name, boolean virtual, int databaseId, String databaseName, String catalog,
                         String schema, String description) {

    public SqlDataset {
        name = name == null ? "" : name;
        databaseName = databaseName == null ? "" : databaseName;
        catalog = catalog == null ? "" : catalog;
        schema = schema == null ? "" : schema;
        description = description == null ? "" : description;
    }
}
