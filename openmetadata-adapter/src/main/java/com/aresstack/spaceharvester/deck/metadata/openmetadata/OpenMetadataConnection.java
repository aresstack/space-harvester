package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import com.aresstack.spaceharvester.deck.metadata.MetadataCatalog;
import com.aresstack.spaceharvester.deck.metadata.MetadataConnection;

/** Eine offene Verbindung: Kurzname, Version des Servers und der Katalog über das SDK. */
final class OpenMetadataConnection implements MetadataConnection {

    private final String label;
    private final String version;
    private final MetadataCatalog catalog;
    private final java.net.http.HttpClient http;

    OpenMetadataConnection(String label, String version, MetadataCatalog catalog, java.net.http.HttpClient http) {
        this.label = label;
        this.version = version == null ? "" : version;
        this.catalog = catalog;
        this.http = http;
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public String serverVersion() {
        return version;
    }

    @Override
    public MetadataCatalog catalog() {
        return catalog;
    }

    @Override
    public void close() {
        // Gibt Verbindungen und Threads des Clients frei (java.net.http.HttpClient ist seit Java 21 AutoCloseable).
        http.shutdownNow();
    }
}
