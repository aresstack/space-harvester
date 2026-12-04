package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.deck.access.LoginGuard;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.sqllab.superset.auth.LoginCredentialsSource;
import java.io.IOException;
import java.net.URI;
import java.util.function.Supplier;

/**
 * Benutzer und Kennwort für die Anmeldung an einem Superset-Server über Keycloak, aus KeePass
 * ({@link KeePassServerEntries}): ein Eintrag mit Benutzername und Kennwort. Es ist der Zugang der zentralen
 * Anmeldung, derselbe für jeden Server dahinter; sein URL-Feld wird deshalb nicht geprüft, und ein vorhandener
 * Eintrag genügt für alle Server. Er wird erst gelesen, wenn der Anmeldedienst nach Benutzer und Kennwort fragt,
 * und nie gemerkt; gemerkt wird nur der Titel des Eintrags.
 *
 * <p>Lehnt der Anmeldedienst die Zugangsdaten ab, merkt sich das der gemeinsame {@link LoginGuard} am Eintrag: Sie
 * werden dann nirgends von selbst erneut gesendet (Schutz vor der Kontosperre). Jede Verbindung behält den Eintrag,
 * mit dem sie verbunden wurde ({@link #forConnection}).
 */
public final class KeePassKeycloakAccounts implements LoginCredentialsSource {

    /** Der Titel des zuletzt im Formular gewählten Eintrags; nie Benutzer oder Kennwort. */
    static final String ENTRY_KEY = "deck.sqllab.keycloak.keepass-entry";

    private final KeePassServerEntries entries;

    /**
     * @param accounts der Passwortspeicher
     * @param chosen   der Titel des im Formular gewählten Eintrags, leer wenn keiner
     * @param guard    der gemeinsame Wächter gegen wiederholte abgelehnte Anmeldungen
     */
    KeePassKeycloakAccounts(ServerAccounts accounts, Supplier<String> chosen, LoginGuard guard) {
        this.entries = new KeePassServerEntries(accounts, chosen, guard,
                "Kein KeePass-Eintrag mit Benutzer und Kennwort gewählt");
    }

    /** Die Quelle der App: der im Verbindungsformular gewählte Eintrag und der gemeinsame Wächter. */
    public static KeePassKeycloakAccounts of(ServerAccounts accounts) {
        return new KeePassKeycloakAccounts(accounts, KeePassKeycloakAccounts::savedEntry, DeckLogin.guard());
    }

    /** Der gemerkte Eintrag; leer, wenn noch keiner gewählt wurde. */
    static String savedEntry() {
        String saved = AppState.shared().get(ENTRY_KEY);
        return saved == null ? "" : saved.strip();
    }

    @Override
    public LoginCredentialsSource forConnection(URI server) throws IOException {
        return new Connection(entries.forConnection(server));
    }

    /** Ohne Verbindung: die Zugangsdaten des jetzt gewählten Eintrags. */
    @Override
    public ServerCredentials credentials(URI server) throws IOException {
        return forConnection(server).credentials(server);
    }

    /** Die Quelle einer Verbindung: ein Eintrag, einmal festgelegt. */
    private static final class Connection implements LoginCredentialsSource {

        private final KeePassServerEntries.Binding binding;

        Connection(KeePassServerEntries.Binding binding) {
            this.binding = binding;
        }

        @Override
        public ServerCredentials credentials(URI server) throws IOException {
            ServerCredentials read = binding.read(server);
            if (read.user().isEmpty()) {
                read.close();
                throw new IOException("Der KeePass-Eintrag „" + binding.entry() + "“ nennt keinen Benutzernamen");
            }
            return read;
        }

        @Override
        public boolean mayRenew(URI server) {
            return binding.mayTry();
        }

        @Override
        public void accepted(URI server) {
            binding.accepted(server);
        }

        @Override
        public void rejected(URI server, String reason) {
            binding.rejected(reason);
        }
    }
}
