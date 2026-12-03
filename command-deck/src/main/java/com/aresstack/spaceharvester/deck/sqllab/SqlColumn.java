package com.aresstack.spaceharvester.deck.sqllab;

import java.util.List;

/**
 * Eine Spalte einer Tabelle oder Sicht.
 *
 * @param name     Name
 * @param type     Datentyp ohne Länge, etwa {@code VARCHAR}
 * @param fullType Datentyp mit Länge und Genauigkeit, etwa {@code VARCHAR(255)}; wie {@code type}, wenn der Server
 *                 keinen genaueren nennt
 * @param comment  Kommentar aus der Datenbank, sonst leer
 * @param keys     Schlüssel, an denen die Spalte beteiligt ist, in den Worten des Servers ({@code pk}, {@code fk},
 *                 {@code index})
 */
public record SqlColumn(String name, String type, String fullType, String comment, List<String> keys) {

    public SqlColumn {
        type = type == null ? "" : type;
        fullType = fullType == null || fullType.isBlank() ? type : fullType;
        comment = comment == null ? "" : comment;
        keys = keys == null ? List.of() : List.copyOf(keys);
    }
}
