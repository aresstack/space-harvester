/**
 * Adapter von SQL Lab zu Apache Superset über dessen REST-API (ADR 0051). Nur dieses Paket nutzt den erzeugten
 * Client ({@code :superset-api-client}); Fachmodell und Oberfläche sehen ihn nicht.
 *
 * <p>Jede Anfrage geht durch {@link com.aresstack.spaceharvester.deck.sqllab.superset.SupersetHttp}: Der Zugang des
 * Katalogs darf nur die Metadaten-Endpunkte lesen, der Zugang des Executors nur ausführen, Ergebnis holen, Zustand
 * lesen und abbrechen ({@link com.aresstack.spaceharvester.deck.sqllab.superset.SupersetAccess}). Alles andere
 * verlässt das Programm nicht. Die Anmeldung ist austauschbar
 * ({@link com.aresstack.spaceharvester.deck.sqllab.superset.SupersetAuthentication}).
 */
package com.aresstack.spaceharvester.deck.sqllab.superset;
