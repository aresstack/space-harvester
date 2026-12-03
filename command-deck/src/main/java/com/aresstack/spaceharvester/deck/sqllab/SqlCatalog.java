package com.aresstack.spaceharvester.deck.sqllab;

import java.io.IOException;
import java.util.List;

/**
 * Port zum Erkunden der Datenquellen: Datenbanken, Kataloge, Schemata, Tabellen, Sichten, Spalten und Datasets.
 * Liest ausschließlich Metadaten und führt nie eine fachliche SQL-Abfrage aus; der Adapter lässt über diesen Zugang
 * keine andere Anfrage zum Server. Jede Methode holt nur die verlangte Ebene (nachladen statt alles lesen) und
 * blockiert, also nie auf dem EDT.
 */
public interface SqlCatalog {

    /** Die Datenbankverbindungen, die für SQL Lab freigegeben sind, nach Namen. */
    List<SqlDatabase> databases() throws IOException;

    /**
     * Die Kataloge einer Datenbank; leer, wenn sie keine hat.
     *
     * @param refresh den Zwischenspeicher des Servers übergehen
     */
    List<String> catalogs(int databaseId, boolean refresh) throws IOException;

    /**
     * Die Schemata einer Datenbank.
     *
     * @param catalog Katalog, oder {@code null} für den Standard
     * @param refresh den Zwischenspeicher des Servers übergehen
     */
    List<String> schemas(int databaseId, String catalog, boolean refresh) throws IOException;

    /**
     * Tabellen und Sichten eines Schemas, nach Namen.
     *
     * @param refresh den Zwischenspeicher des Servers übergehen
     */
    List<SqlTable> tables(SqlSchemaRef schema, boolean refresh) throws IOException;

    /** Spalten, Datentypen und Schlüssel einer Tabelle oder Sicht. */
    SqlTableStructure table(SqlSchemaRef schema, String table) throws IOException;

    /**
     * Eine Seite der Datasets, nach Namen.
     *
     * @param nameContains nur Datasets, deren Name das enthält; leer oder {@code null} für alle
     * @param page         Seite ab 0
     */
    SqlDatasetPage datasets(String nameContains, int page) throws IOException;

    /** Spalten, Kennzahlen und (bei virtuellen Datasets) die Abfrage eines Datasets. */
    SqlDatasetDetails dataset(int datasetId) throws IOException;
}
