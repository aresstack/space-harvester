package com.aresstack.spaceharvester.deck.metadata;

import com.aresstack.spaceharvester.deck.http.ServerAddress;
import java.net.URI;
import java.util.Objects;

/**
 * Wohin sich der Bereich OpenMetadata verbindet: die Adresse des Servers und die Kennung des Anmeldeverfahrens.
 * Zugangsdaten gehören nicht dazu; wie angemeldet wird, weiß allein der Adapter.
 *
 * @param label  Kurzname für Reiter und Statuszeile (der Rechnername)
 * @param server Adresse des Servers, wie im Browser (ohne {@code /api}), etwa {@code https://rechner:8585}
 * @param login  Kennung des Anmeldeverfahrens ({@link MetadataLogin#id()}); leer für die Vorgabe des Servers
 */
public record MetadataProfile(String label, URI server, String login) {

    public MetadataProfile {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(login, "login");
    }

    /** Dasselbe Ziel mit einem anderen Anmeldeverfahren. */
    public MetadataProfile withLogin(String id) {
        return new MetadataProfile(label, server, id);
    }

    /**
     * Liest eine eingetippte Adresse ({@link ServerAddress}). Es gilt das Anmeldeverfahren, das der Server vorgibt.
     *
     * @throws IllegalArgumentException mit einem lesbaren Grund, wenn die Adresse keine ist
     */
    public static MetadataProfile fromAddress(String address) {
        URI server = ServerAddress.parse(address, "Adresse des OpenMetadata-Servers fehlt");
        return new MetadataProfile(server.getHost(), server, "");
    }
}
