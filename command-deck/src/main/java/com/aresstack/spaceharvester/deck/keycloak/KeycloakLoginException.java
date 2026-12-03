package com.aresstack.spaceharvester.deck.keycloak;

import java.io.IOException;

/**
 * Der Anmeldeweg über Keycloak endete anders als erwartet (kein Anmeldeformular, ein unbekannter weiterer Schritt,
 * eine Kette von Weiterleitungen ohne Ende). Die Meldung sagt, wo; sie nennt nie Zugangsdaten, Codes oder Cookies.
 * Fehler des Netzes (nicht erreichbar, Zertifikat, Frist) bleiben gewöhnliche {@link IOException}.
 */
public class KeycloakLoginException extends IOException {

    private static final long serialVersionUID = 1L;

    public KeycloakLoginException(String message) {
        super(message);
    }
}
