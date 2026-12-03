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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Der persönliche API-Schlüssel für einen Superset-Server aus KeePass, über dieselbe Kopplung wie alle Zugänge des
 * Command Deck; es gibt keinen zweiten Speicher. Der Schlüssel steht im Kennwortfeld eines eigenen Eintrags, dessen
 * URL-Feld den Superset-Server nennt. Er wird bei jedem Verbinden frisch gelesen und nie gemerkt, weder in den
 * Einstellungen noch im Zustandsspeicher; gemerkt wird nur der Titel des Eintrags.
 *
 * <p>Ein Schlüssel geht nur an den Rechner, den sein Eintrag nennt: Wer versehentlich den Eintrag eines anderen
 * Systems wählt, schickt dessen Kennwort nicht an den Superset-Server. Lehnt der Server den Schlüssel ab, merkt sich
 * das der gemeinsame {@link LoginGuard} am Eintrag, wie bei den anderen Bereichen.
 */
public final class KeePassApiKeys implements BearerTokenSource {

    /** Der Titel des zuletzt im Formular gewählten Eintrags; nie der Schlüssel. */
    static final String ENTRY_KEY = "deck.sqllab.api-key.keepass-entry";

    private final ServerAccounts accounts;
    private final Supplier<String> chosen;
    private final LoginGuard guard;
    /** Der Eintrag, mit dem zuletzt für einen Server gelesen wurde: An ihm meldet sich Erfolg oder Ablehnung. */
    private final Map<String, String> used = new ConcurrentHashMap<>();

    /**
     * @param accounts der Passwortspeicher
     * @param chosen   der Titel des im Formular gewählten Eintrags, leer wenn keiner
     * @param guard    der gemeinsame Wächter gegen wiederholte abgelehnte Anmeldungen
     */
    KeePassApiKeys(ServerAccounts accounts, Supplier<String> chosen, LoginGuard guard) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.chosen = Objects.requireNonNull(chosen, "chosen");
        this.guard = Objects.requireNonNull(guard, "guard");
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
    public BearerSecret token(URI server) throws IOException {
        String now = chosen.get() == null ? "" : chosen.get().strip();
        String before = used.get(key(server));
        if (now.isEmpty() && before == null) {
            throw new IOException("Kein KeePass-Eintrag mit dem API-Schlüssel gewählt");
        }
        if (now.isEmpty()) {
            return read(before, server);
        }
        try {
            return read(now, server);
        } catch (WrongServerException other) {
            // Mehrere Server zugleich: Der gewählte Eintrag gehört inzwischen einem anderen; für diesen Server gilt
            // weiter der Eintrag, mit dem er verbunden wurde.
            if (before == null || before.equals(now)) {
                throw other;
            }
            return read(before, server);
        }
    }

    private BearerSecret read(String entry, URI server) throws IOException {
        ServerCredentials read;
        try {
            read = accounts.credentials(entry);
        } catch (Exception unreadable) {
            throw new IOException("KeePass-Eintrag „" + entry + "“ nicht lesbar: " + reason(unreadable), unreadable);
        }
        try (read) {
            String host = read.account().host();
            if (host.isEmpty()) {
                throw new WrongServerException("Der KeePass-Eintrag „" + entry + "“ nennt keine Adresse. Bitte die "
                        + "Adresse des Superset-Servers in sein URL-Feld eintragen; der Schlüssel geht nur an den "
                        + "Server, den der Eintrag nennt");
            }
            if (!host.equalsIgnoreCase(server.getHost())) {
                throw new WrongServerException("Der KeePass-Eintrag „" + entry + "“ gehört zu " + host + ", nicht zu "
                        + server.getHost() + "; sein Kennwort wurde nicht gesendet");
            }
            char[] key = read.copyPassword();
            try {
                BearerSecret secret = BearerSecret.of(key);
                used.put(key(server), entry);
                return secret;
            } catch (IllegalArgumentException unusable) {
                throw new IOException("Kennwortfeld des KeePass-Eintrags „" + entry + "“: " + unusable.getMessage());
            } finally {
                Arrays.fill(key, '\0');
            }
        }
    }

    @Override
    public void accepted(URI server) {
        String entry = used.get(key(server));
        if (entry != null) {
            guard.succeeded(entry);
        }
    }

    @Override
    public void rejected(URI server, String reason) {
        String entry = used.get(key(server));
        if (entry != null) {
            guard.failed(entry, reason);
        }
    }

    private static String key(URI server) {
        return (server.getHost() + ":" + server.getPort()).toLowerCase(Locale.ROOT);
    }

    private static String reason(Throwable error) {
        return error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName() : error.getMessage();
    }

    /** Der Eintrag gehört nicht zu dem Server, an den der Schlüssel gehen soll. */
    private static final class WrongServerException extends IOException {

        private static final long serialVersionUID = 1L;

        WrongServerException(String message) {
            super(message);
        }
    }
}
