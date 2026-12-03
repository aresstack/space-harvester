/**
 * Fachmodell des Bereichs „OpenMetadata“ im Command Deck (ADR 0052): fachliche Metadaten eines Datenkatalogs lesen –
 * Dienste, Datenbanken, Schemata, Tabellen und Spalten mit ihren Beschreibungen, dazu Glossare, Tags, Domänen,
 * Herkunft (Lineage), Datenqualität und Versionen. Nur lesen: Das Fachmodell hat keinen Weg, Metadaten zu ändern.
 *
 * <p>Ports: {@link com.aresstack.spaceharvester.deck.metadata.MetadataServer} (verbinden) und
 * {@link com.aresstack.spaceharvester.deck.metadata.MetadataCatalog} (lesen). Der Adapter für OpenMetadata liegt im
 * Gradle-Subprojekt {@code openmetadata-adapter} und kapselt dort das offizielle Java-SDK; Oberfläche und Fachmodell
 * kennen weder das SDK noch seine Typen.
 */
package com.aresstack.spaceharvester.deck.metadata;
