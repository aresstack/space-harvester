package com.aresstack.spaceharvester.deck.keycloak;

import java.io.IOException;

/**
 * Ein Server des Anmeldewegs hat nicht geantwortet (nicht erreichbar, Zertifikat, Frist). Die Ursache ist der Fehler
 * des HTTP-Clients; {@link #host()} sagt, welcher Server es war.
 */
public final class KeycloakTransportException extends IOException {

    private static final long serialVersionUID = 1L;

    private final String host;

    public KeycloakTransportException(String host, IOException cause) {
        super("Keine Antwort von " + host, cause);
        this.host = host;
    }

    public String host() {
        return host;
    }

    @Override
    public synchronized IOException getCause() {
        return (IOException) super.getCause();
    }
}
