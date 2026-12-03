package com.aresstack.spaceharvester.deck.metadata;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * Port zum Metadaten-Server (OpenMetadata). Der Adapter im Subprojekt {@code openmetadata-adapter} spricht dessen
 * REST-API über das offizielle Java-SDK; das Fachmodell kennt davon nichts.
 */
public interface MetadataServer {

    /** Die Anmeldeverfahren, die der Adapter anbietet; das erste ist die Vorgabe. Nie leer. */
    List<MetadataLogin> logins();

    /**
     * Öffnet eine Verbindung mit dem Verfahren, das das Profil nennt, und prüft sie mit einer ersten Anfrage.
     * Blockiert, also nie auf dem EDT. Wird der Thread unterbrochen, bricht das Verbinden ab.
     *
     * @param step nimmt kurze Hinweise, was gerade geschieht
     * @throws MetadataException wenn der Server nicht erreichbar ist oder die Anmeldung scheitert
     */
    MetadataConnection connect(MetadataProfile profile, Consumer<String> step) throws IOException;
}
