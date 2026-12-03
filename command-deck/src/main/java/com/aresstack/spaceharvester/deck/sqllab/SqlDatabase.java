package com.aresstack.spaceharvester.deck.sqllab;

/**
 * Eine Datenbankverbindung, die der Server für SQL Lab freigibt.
 *
 * @param id          Kennung beim Server
 * @param name        Anzeigename
 * @param backend     Art der Datenbank, wie der Server sie nennt (etwa {@code postgresql}); leer, wenn unbekannt
 * @param runsAsync   ob der Server Abfragen dieser Datenbank im Hintergrund ausführt und das Ergebnis nachliefert
 * @param hasCatalogs ob die Datenbank über dem Schema noch Kataloge hat
 */
public record SqlDatabase(int id, String name, String backend, boolean runsAsync, boolean hasCatalogs) {
}
