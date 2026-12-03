package com.aresstack.spaceharvester.deck.keycloak;

/**
 * Keycloak hat Benutzer oder Kennwort abgelehnt: Nach dem Absenden zeigt es das Anmeldeformular erneut. Das Kennwort
 * wird danach nicht noch einmal gesendet (Schutz vor der Kontosperre).
 */
public final class KeycloakLoginRefusedException extends KeycloakLoginException {

    private static final long serialVersionUID = 1L;

    public KeycloakLoginRefusedException(String message) {
        super(message);
    }
}
