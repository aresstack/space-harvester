package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Ein Bearer-Token (etwa ein API-Schlüssel von Superset), nur im Arbeitsspeicher. Der Wert erscheint nie in
 * {@link #toString()} und nie in einer Fehlermeldung; {@link #close()} überschreibt ihn.
 *
 * <p>Angenommen werden nur sichtbare ASCII-Zeichen ohne Leerraum: So kann ein Wert keine zweite Kopfzeile in eine
 * Anfrage schmuggeln, und ein versehentlich gewählter Eintrag mit Zeilenumbruch fällt auf, bevor etwas gesendet wird.
 */
public final class BearerSecret implements AutoCloseable {

    private static final String SCHEME = "Bearer ";
    private static final char FIRST_VISIBLE = '!';
    private static final char LAST_VISIBLE = '~';

    private final char[] value;

    private BearerSecret(char[] value) {
        this.value = value;
    }

    /**
     * Übernimmt eine Kopie des Tokens; Leerraum am Rand fällt weg. Der Aufrufer löscht sein Feld selbst.
     *
     * @throws IllegalArgumentException wenn das Token leer ist oder ein Zeichen enthält, das in keiner Kopfzeile
     *                                  stehen darf; die Meldung nennt den Wert nicht
     */
    public static BearerSecret of(char[] token) {
        if (token == null) {
            throw new IllegalArgumentException("Das Token fehlt");
        }
        int from = 0;
        int to = token.length;
        while (from < to && Character.isWhitespace(token[from])) {
            from++;
        }
        while (to > from && Character.isWhitespace(token[to - 1])) {
            to--;
        }
        if (from == to) {
            throw new IllegalArgumentException("Das Token ist leer");
        }
        for (int i = from; i < to; i++) {
            if (token[i] < FIRST_VISIBLE || token[i] > LAST_VISIBLE) {
                throw new IllegalArgumentException(
                        "Das Token enthält ein Zeichen, das in einem Bearer-Token nicht vorkommen darf (Leerraum, "
                                + "Zeilenumbruch oder Sonderzeichen)");
            }
        }
        return new BearerSecret(Arrays.copyOfRange(token, from, to));
    }

    /** Der Wert der Kopfzeile {@code Authorization}. */
    String authorization() {
        return SCHEME + new String(value);
    }

    /** Ob beide dasselbe Token halten; die Dauer des Vergleichs verrät nicht, wo sie sich unterscheiden. */
    public boolean sameAs(BearerSecret other) {
        byte[] mine = bytes(value);
        byte[] theirs = bytes(other.value);
        try {
            return MessageDigest.isEqual(mine, theirs);
        } finally {
            Arrays.fill(mine, (byte) 0);
            Arrays.fill(theirs, (byte) 0);
        }
    }

    private static byte[] bytes(char[] chars) {
        ByteBuffer encoded = StandardCharsets.US_ASCII.encode(CharBuffer.wrap(chars));
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        if (encoded.hasArray()) {
            Arrays.fill(encoded.array(), (byte) 0);
        }
        return bytes;
    }

    @Override
    public void close() {
        Arrays.fill(value, '\0');
    }

    @Override
    public String toString() {
        return "BearerSecret[verborgen]";
    }
}
