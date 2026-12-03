package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.deck.sqllab.SqlResult;
import com.aresstack.spaceharvester.deck.sqllab.SqlValues;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Schreibt ein Ergebnis als CSV-Datei, so, dass Excel sie auf einem deutschen Windows ohne Umweg öffnet: UTF-8 mit
 * Kennung am Anfang, Semikolon als Trenner, Dezimalkomma, Zeilenende CR LF. Erste Zeile sind die Spaltennamen;
 * SQL-NULL ist ein leeres Feld. Geschrieben wird genau das, was die Tabelle zeigt, kein neuer Abruf beim Server.
 */
final class SqlLabResultExport {

    /** Endung und Vorschlag für den Dateinamen. */
    static final String EXTENSION = ".csv";
    static final char SEPARATOR = ';';
    static final String LINE_END = "\r\n";
    /** Kennung am Dateianfang, an der Excel UTF-8 erkennt. */
    static final char BYTE_ORDER_MARK = '﻿';
    private static final char QUOTE = '"';
    private static final char DECIMAL_POINT = '.';
    private static final char DECIMAL_COMMA = ',';

    private SqlLabResultExport() {
    }

    static void write(SqlResult result, Path target) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            out.write(BYTE_ORDER_MARK);
            out.write(text(result));
        }
    }

    /** Der Inhalt der Datei ohne die Kennung am Anfang. */
    static String text(SqlResult result) {
        StringBuilder out = new StringBuilder();
        line(out, result.columns().stream().map(column -> field(column.name())).toList());
        for (List<Object> row : result.rows()) {
            line(out, row.stream().map(SqlLabResultExport::cell).toList());
        }
        return out.toString();
    }

    /** Ein Wert als Feld: Zahlen mit Dezimalkomma, Text nur dann in Anführungszeichen, wenn er sie braucht. */
    static String cell(Object value) {
        String text = SqlValues.text(value);
        if (text == null) {
            return "";
        }
        return SqlValues.numeric(value) ? text.replace(DECIMAL_POINT, DECIMAL_COMMA) : field(text);
    }

    private static String field(String text) {
        boolean quote = text.indexOf(SEPARATOR) >= 0 || text.indexOf(QUOTE) >= 0 || text.indexOf('\n') >= 0
                || text.indexOf('\r') >= 0 || !text.equals(text.strip());
        return quote ? QUOTE + text.replace(String.valueOf(QUOTE), "" + QUOTE + QUOTE) + QUOTE : text;
    }

    private static void line(StringBuilder out, List<String> fields) {
        out.append(String.join(String.valueOf(SEPARATOR), fields)).append(LINE_END);
    }
}
