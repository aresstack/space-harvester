package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.deck.access.ServerAccounts;

/**
 * Die Zeile des Anmeldeverfahrens „API-Schlüssel“ im Verbindungsformular des SQL Lab: der KeePass-Eintrag, in dessen
 * Kennwortfeld der persönliche API-Schlüssel steht. Gelesen wird der Schlüssel erst beim Verbinden, von
 * {@link KeePassApiKeys}.
 */
public final class ApiKeyEntryField extends KeePassEntryField {

    /** Kennung des Anmeldeverfahrens; unter ihr merkt sich das Formular die Auswahl. */
    public static final String LOGIN = "api-key";
    /** Name des Verfahrens in der Auswahl. */
    public static final String LOGIN_LABEL = "API-Schlüssel";
    static final String HINT = "Kennwortfeld: der API-Schlüssel. URL-Feld: die Adresse des Superset-Servers.";
    static final String MISSING = "KeePass-Eintrag mit dem API-Schlüssel fehlt";

    public ApiKeyEntryField(ServerAccounts accounts) {
        super(accounts, LOGIN, KeePassApiKeys.ENTRY_KEY, HINT, MISSING, "mit dem API-Schlüssel");
    }
}
