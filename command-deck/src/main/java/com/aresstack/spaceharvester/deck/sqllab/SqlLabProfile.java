package com.aresstack.spaceharvester.deck.sqllab;

import com.aresstack.spaceharvester.deck.http.ServerAddress;
import java.net.URI;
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
        URI server = ServerAddress.parse(address, "Adresse des Superset-Servers fehlt");
        return new SqlLabProfile(server.getHost(), server, "");
    }
}
