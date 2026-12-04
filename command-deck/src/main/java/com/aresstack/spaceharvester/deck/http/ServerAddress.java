package com.aresstack.spaceharvester.deck.http;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Liest die Adresse eines Servers, wie sie ein Nutzer ins Verbindungsformular tippt (SQL Lab, OpenMetadata). Ohne
 * Schema gilt {@code https}; ein Pfad (Server unter einem Unterpfad) bleibt erhalten, Schrägstriche am Ende fallen
 * weg. Nur Rechner, Port und Pfad sind erlaubt: keine Anmeldedaten, keine Abfrage, kein Anker.
 */
public final class ServerAddress {

    private static final String HTTPS = "https";
    private static final String HTTP = "http";
    private static final String SCHEME_MARK = "://";

    private ServerAddress() {
    }

    /**
     * @param missing die Meldung, wenn nichts eingetippt ist (sie nennt den Server, etwa „Adresse des
     *                Superset-Servers fehlt“)
     * @throws IllegalArgumentException mit einem lesbaren Grund, wenn die Adresse keine ist
     */
    public static URI parse(String address, String missing) {
        String typed = address == null ? "" : address.strip();
        if (typed.isEmpty()) {
            throw new IllegalArgumentException(missing);
        }
        String full = typed.contains(SCHEME_MARK) ? typed : HTTPS + SCHEME_MARK + typed;
        while (full.endsWith("/")) {
            full = full.substring(0, full.length() - 1);
        }
        URI server;
        try {
            server = new URI(full);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Keine gültige Adresse: " + typed, e);
        }
        String scheme = server.getScheme() == null ? "" : server.getScheme().toLowerCase(Locale.ROOT);
        if (!HTTPS.equals(scheme) && !HTTP.equals(scheme)) {
            throw new IllegalArgumentException("Die Adresse muss mit http:// oder https:// beginnen: " + typed);
        }
        if (server.getHost() == null || server.getHost().isBlank()) {
            throw new IllegalArgumentException("In der Adresse fehlt der Rechnername: " + typed);
        }
        if (server.getRawQuery() != null || server.getRawFragment() != null || server.getRawUserInfo() != null) {
            throw new IllegalArgumentException("Nur Rechner, Port und Pfad angeben: " + typed);
        }
        return server;
    }
}
