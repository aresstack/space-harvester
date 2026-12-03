package com.aresstack.spaceharvester.deck.sqllab;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Objects;

/**
 * Wohin sich SQL Lab verbindet: die Adresse des Servers und die Kennung des Anmeldeverfahrens. Zugangsdaten gehören
 * nicht dazu; die Anmeldung ist Sache der Anmeldekomponente des Adapters.
 *
 * @param label  Kurzname für Reiter und Statuszeile (der Rechnername)
 * @param server Basisadresse ohne Pfad der API, etwa {@code https://rechner:8088}
 * @param login  Kennung des Anmeldeverfahrens ({@link SqlLabLogin#id()}); leer für die Vorgabe des Servers
 */
public record SqlLabProfile(String label, URI server, String login) {

    private static final String HTTPS = "https";
    private static final String HTTP = "http";
    private static final String SCHEME_MARK = "://";

    public SqlLabProfile {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(login, "login");
    }

    /** Dasselbe Ziel mit einem anderen Anmeldeverfahren. */
    public SqlLabProfile withLogin(String id) {
        return new SqlLabProfile(label, server, id);
    }

    /**
     * Liest eine eingetippte Adresse. Ohne Schema gilt {@code https}; ein Pfad (Superset unter einem Unterpfad)
     * bleibt erhalten, ein Schrägstrich am Ende fällt weg. Es gilt das Anmeldeverfahren, das der Server vorgibt.
     *
     * @throws IllegalArgumentException mit einem lesbaren Grund, wenn die Adresse keine ist
     */
    public static SqlLabProfile fromAddress(String address) {
        String typed = address == null ? "" : address.strip();
        if (typed.isEmpty()) {
            throw new IllegalArgumentException("Adresse des Superset-Servers fehlt");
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
        return new SqlLabProfile(server.getHost(), server, "");
    }
}
