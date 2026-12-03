package com.aresstack.spaceharvester.deck.sqllab;

import java.math.BigDecimal;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Werte eines Ergebnisses als Text, überall gleich: in der Tabelle, im Export und für den Chat. Zahlen ohne
 * Tausendertrennung und ohne Exponent, Wahrheitswerte als {@code true}/{@code false}, Listen und Strukturen in
 * JSON-Schreibweise. SQL-NULL hat keinen Text: Wer anzeigt, entscheidet selbst, wie NULL aussieht.
 */
public final class SqlValues {

    private static final char QUOTE = '"';
    private static final char ESCAPE = '\\';
    private static final int FIRST_PRINTABLE = 0x20;

    private SqlValues() {
    }

    /** Der Wert als Text; {@code null} für SQL-NULL. */
    public static String text(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            StringBuilder json = new StringBuilder();
            json(json, value);
            return json.toString();
        }
        return plain(value);
    }

    /** Ob der Wert eine Zahl ist (rechtsbündig in der Tabelle, ohne Anführungszeichen im Export). */
    public static boolean numeric(Object value) {
        return value instanceof Number;
    }

    private static String plain(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof Double || value instanceof Float) {
            double number = ((Number) value).doubleValue();
            // Was toString mit Exponent schriebe, steht ohne Exponent da; NaN und Unendlich bleiben, wie sie sind.
            return Double.isFinite(number) ? new BigDecimal(String.valueOf(number)).toPlainString()
                    : String.valueOf(number);
        }
        return String.valueOf(value);
    }

    private static void json(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            Iterator<? extends Map.Entry<?, ?>> entries = map.entrySet().iterator();
            while (entries.hasNext()) {
                Map.Entry<?, ?> entry = entries.next();
                quoted(out, String.valueOf(entry.getKey()));
                out.append(": ");
                json(out, entry.getValue());
                if (entries.hasNext()) {
                    out.append(", ");
                }
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            Iterator<?> items = list.iterator();
            while (items.hasNext()) {
                json(out, items.next());
                if (items.hasNext()) {
                    out.append(", ");
                }
            }
            out.append(']');
        } else if (value instanceof Number || value instanceof Boolean) {
            out.append(plain(value));
        } else {
            quoted(out, String.valueOf(value));
        }
    }

    private static void quoted(StringBuilder out, String text) {
        out.append(QUOTE);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case QUOTE, ESCAPE -> out.append(ESCAPE).append(c);
                case '\n' -> out.append(ESCAPE).append('n');
                case '\r' -> out.append(ESCAPE).append('r');
                case '\t' -> out.append(ESCAPE).append('t');
                default -> {
                    if (c < FIRST_PRINTABLE) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append(QUOTE);
    }
}
