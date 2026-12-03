package com.aresstack.spaceharvester.deck.sqllab;

import java.security.SecureRandom;
import java.util.Objects;

/**
 * Eine Ausführung, wie der Nutzer sie verlangt hat.
 *
 * @param id         Kennung der Ausführung, die dieses Programm vergibt; damit bricht es sie auch wieder ab
 * @param databaseId Datenbankverbindung
 * @param catalog    Katalog, oder {@code null} für den Standard
 * @param schema     Schema, oder {@code null} für den Standard
 * @param sql        die Abfrage
 * @param rowLimit   wie viele Zeilen der Server höchstens liefert
 * @param async      ob der Server die Abfrage im Hintergrund ausführt und das Ergebnis nachliefert
 */
public record SqlRun(String id, int databaseId, String catalog, String schema, String sql, int rowLimit,
                     boolean async) {

    /** Länge der Kennung: Superset speichert sie in einem Feld mit elf Zeichen. */
    private static final int ID_LENGTH = 11;
    private static final String ID_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    public SqlRun {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(sql, "sql");
        catalog = catalog == null || catalog.isBlank() ? null : catalog;
        schema = schema == null || schema.isBlank() ? null : schema;
        if (sql.isBlank()) {
            throw new IllegalArgumentException("Kein SQL");
        }
        if (rowLimit <= 0) {
            throw new IllegalArgumentException("Zeilenlimit muss größer als 0 sein");
        }
    }

    /** Eine Ausführung in dieser Datenbank mit neuer Kennung; {@code async} richtet sich nach der Datenbank. */
    public static SqlRun in(SqlDatabase database, String catalog, String schema, String sql, int rowLimit) {
        return new SqlRun(newId(), database.id(), catalog, schema, sql, rowLimit, database.runsAsync());
    }

    private static String newId() {
        StringBuilder id = new StringBuilder(ID_LENGTH);
        for (int i = 0; i < ID_LENGTH; i++) {
            id.append(ID_ALPHABET.charAt(RANDOM.nextInt(ID_ALPHABET.length())));
        }
        return id.toString();
    }
}
