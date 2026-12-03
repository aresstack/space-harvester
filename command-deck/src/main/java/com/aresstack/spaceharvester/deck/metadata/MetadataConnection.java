package com.aresstack.spaceharvester.deck.metadata;

/** Eine offene Verbindung zu OpenMetadata. Sie gibt nur einen Lesezugang heraus ({@link #catalog()}). */
public interface MetadataConnection extends AutoCloseable {

    /** Kurzname für Reiter und Statuszeile. */
    String label();

    /** Die Version des Servers, wie er sie beim Verbinden nennt; leer, wenn er keine nennt. */
    String serverVersion();

    /** Metadaten lesen. */
    MetadataCatalog catalog();

    @Override
    void close();
}
