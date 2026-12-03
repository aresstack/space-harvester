package com.aresstack.spaceharvester.deck.sqllab;

/**
 * Eine offene Verbindung zu SQL Lab. Sie gibt zwei getrennte Zugänge heraus: den Katalog (nur Metadaten lesen) und
 * den Executor (SQL ausführen). Wer nur den Katalog hat, kann nichts ausführen.
 */
public interface SqlLabConnection extends AutoCloseable {

    /** Kurzname für Reiter und Statuszeile. */
    String label();

    /** Metadaten lesen: Datenbanken, Kataloge, Schemata, Tabellen, Spalten, Datasets. */
    SqlCatalog catalog();

    /** SQL ausführen und abbrechen. Nur die Sitzung ruft das auf, und nur nach einer Nutzeraktion. */
    SqlExecutor executor();

    @Override
    void close();
}
