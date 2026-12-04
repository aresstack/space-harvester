package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.deck.access.LoginGuard;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.sqllab.superset.auth.BearerSecret;
import com.aresstack.spaceharvester.deck.sqllab.superset.auth.BearerTokenSource;
import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.function.Supplier;

/**
 * Der persönliche API-Schlüssel für einen Superset-Server aus KeePass ({@link KeePassServerEntries}). Der Schlüssel
 * steht im Kennwortfeld eines eigenen Eintrags, dessen URL-Feld den Superset-Server nennt. Er wird bei jedem
 * Verbinden frisch gelesen und nie gemerkt, weder in den Einstellungen noch im Zustandsspeicher; gemerkt wird nur
 * der Titel des Eintrags.
 *
 * <p>Ein Schlüssel geht nur an den Rechner, den sein Eintrag nennt. Lehnt der Server den Schlüssel ab, merkt sich
 * das der gemeinsame {@link LoginGuard} am Eintrag. Jede Verbindung behält den Eintrag, mit dem sie verbunden wurde
 * ({@link #forConnection}).
 */
public final class KeePassApiKeys implements BearerTokenSource {

    /** Der Titel des zuletzt im Formular gewählten Eintrags; nie der Schlüssel. */
    static final String ENTRY_KEY = "deck.sqllab.api-key.keepass-entry";

    private final KeePassServerEntries entries;

    /**
     * @param accounts der Passwortspeicher
     * @param chosen   der Titel des im Formular gewählten Eintrags, leer wenn keiner
     * @param guard    der gemeinsame Wächter gegen wiederholte abgelehnte Anmeldungen
     */
    KeePassApiKeys(ServerAccounts accounts, Supplier<String> chosen, LoginGuard guard) {
        this.entries = new KeePassServerEntries(accounts, chosen, guard,
                "Kein KeePass-Eintrag mit dem API-Schlüssel gewählt",
                "der Schlüssel geht nur an den Server, den der Eintrag nennt");
    }

    /** Die Quelle der App: der im Verbindungsformular gewählte Eintrag und der gemeinsame Wächter. */
    public static KeePassApiKeys of(ServerAccounts accounts) {
        return new KeePassApiKeys(accounts, KeePassApiKeys::savedEntry, DeckLogin.guard());
    }

    /** Der gemerkte Eintrag des API-Schlüssels; leer, wenn noch keiner gewählt wurde. */
    static String savedEntry() {
        String saved = AppState.shared().get(ENTRY_KEY);
        return saved == null ? "" : saved.strip();
    }

    @Override
    public BearerTokenSource forConnection(URI server) throws IOException {
        return new Connection(entries.forConnection(server));
    }

    /** Ohne Verbindung: der Schlüssel des jetzt gewählten Eintrags. */
    @Override
    public BearerSecret token(URI server) throws IOException {
        return forConnection(server).token(server);
    }

    /** Die Quelle einer Verbindung: ein Eintrag, einmal festgelegt. */
    private static final class Connection implements BearerTokenSource {

        private final KeePassServerEntries.Binding binding;

        Connection(KeePassServerEntries.Binding binding) {
            this.binding = binding;
        }

        @Override
        public BearerSecret token(URI server) throws IOException {
            try (ServerCredentials read = binding.read(server)) {
                char[] key = read.copyPassword();
                try {
                    return BearerSecret.of(key);
                } catch (IllegalArgumentException unusable) {
                    throw new IOException("Kennwortfeld des KeePass-Eintrags „" + binding.entry() + "“: "
                            + unusable.getMessage());
                } finally {
                    Arrays.fill(key, '\0');
                }
            }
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
