package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.deck.access.ServerAccounts;

/**
 * Die Zeile des Anmeldeverfahrens „Keycloak“ im Verbindungsformular des SQL Lab: der KeePass-Eintrag mit Benutzer
 * und Kennwort. Gelesen werden sie erst, wenn der Anmeldedienst des Servers danach fragt, von
 * {@link KeePassKeycloakAccounts}.
 */
public final class KeycloakEntryField extends KeePassEntryField {

    /** Kennung des Anmeldeverfahrens; unter ihr merkt sich das Formular die Auswahl. */
    public static final String LOGIN = "keycloak";
    /** Name des Verfahrens in der Auswahl. */
    public static final String LOGIN_LABEL = "Keycloak (Benutzer und Kennwort)";
    static final String HINT = "Benutzername und Kennwort: die Anmeldung bei Keycloak. Derselbe Eintrag gilt für jeden "
            + "Server mit dieser Anmeldung.";
    static final String MISSING = "KeePass-Eintrag mit Benutzer und Kennwort fehlt";

    public KeycloakEntryField(ServerAccounts accounts) {
        super(accounts, LOGIN, KeePassKeycloakAccounts.ENTRY_KEY, HINT, MISSING, "mit Benutzer und Kennwort");
    }
}
