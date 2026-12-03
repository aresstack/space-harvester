/**
 * Adapter zu OpenMetadata (ADR 0052): setzt die Ports {@link com.aresstack.spaceharvester.deck.metadata.MetadataServer}
 * und {@link com.aresstack.spaceharvester.deck.metadata.MetadataCatalog} mit dem offiziellen Java-SDK um.
 *
 * <ul>
 *   <li>{@link com.aresstack.spaceharvester.deck.metadata.openmetadata.OpenMetadataServer}: verbindet, meldet an und
 *       prüft die Verbindung über {@code GET /api/v1/system/version}.</li>
 *   <li>{@link com.aresstack.spaceharvester.deck.metadata.openmetadata.OpenMetadataHttp}: die HTTP-Schicht, die das SDK
 *       benutzt (java.net.http mit Proxy und TLS der App). Sie lässt nur GET hinaus, nur zum eigenen Server, folgt
 *       keiner Weiterleitung und erneuert bei HTTP 401 einmal die Anmeldung.</li>
 *   <li>{@link com.aresstack.spaceharvester.deck.metadata.openmetadata.OpenMetadataAuthentication}: Erweiterungspunkt
 *       für das Anmeldeverfahren. Gebaut ist nur „Ohne Anmeldung“; ein echtes Verfahren kommt in einem eigenen
 *       Auftrag, sobald feststeht, was der Server verlangt.</li>
 * </ul>
 *
 * <p>Nur dieses Paket darf Klassen des SDK ({@code org.openmetadata..}) benutzen (ArchUnit).
 */
package com.aresstack.spaceharvester.deck.metadata.openmetadata;
