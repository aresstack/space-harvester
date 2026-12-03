/**
 * SQL Lab im Command Deck (ADR 0051): Fachmodell, Anwendungsfälle und Ports, ohne Swing, ohne HTTP und ohne die
 * erzeugten Klassen des Superset-Clients. Der Adapter {@code ...sqllab.superset} spricht die REST-API von Apache
 * Superset.
 *
 * <p>Die Ports trennen Lesen und Ausführen: {@link com.aresstack.spaceharvester.deck.sqllab.SqlCatalog} erkundet nur
 * Metadaten, {@link com.aresstack.spaceharvester.deck.sqllab.SqlDrafts} verwaltet die Entwürfe im Editor, und nur
 * {@link com.aresstack.spaceharvester.deck.sqllab.SqlExecutor} führt SQL aus. Der Executor ist allein über
 * {@link com.aresstack.spaceharvester.deck.sqllab.SqlLabSession#run} erreichbar, und die Sitzung verlangt dafür eine
 * ausdrückliche Nutzeraktion ({@link com.aresstack.spaceharvester.deck.sqllab.UserActionCheck}). Die Werkzeuge des
 * KI-Assistenten bekommen nur Katalog und Entwürfe.
 */
package com.aresstack.spaceharvester.deck.sqllab;
