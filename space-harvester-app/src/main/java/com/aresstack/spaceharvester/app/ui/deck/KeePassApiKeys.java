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
 * das der gemeinsame {@link LoginGuard} am Eintrag, wie bei den anderen Bereichen. Jede Verbindung behält den
 * Eintrag, mit dem sie verbunden wurde ({@link #forConnection}).
 */
public final class KeePassApiKeys implements BearerTokenSource {

    /** Der Titel des zuletzt im Formular gewählten Eintrags; nie der Schlüssel. */
    static final String ENTRY_KEY = "deck.sqllab.api-key.keepass-entry";

    private final ServerAccounts accounts;
    private final Supplier<String> chosen;
    private final LoginGuard guard;
    /** Der Eintrag, dessen Schlüssel ein Server zuletzt angenommen hat; gilt, wenn der gewählte einem anderen gehört. */
    private final Map<String, String> acceptedFor = new ConcurrentHashMap<>();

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

    /**
     * Hält für eine Verbindung fest, welcher Eintrag gilt: der jetzt im Formular gewählte. Die Verbindung liest
     * danach immer diesen Eintrag neu, auch wenn inzwischen für eine andere Verbindung ein anderer gewählt wurde.
     * Gehört der gewählte Eintrag einem anderen Server (mehrere Server zugleich, „Erneut anmelden“ in einem älteren
     * Reiter), gilt der Eintrag, dessen Schlüssel dieser Server zuletzt angenommen hat.
     */
    @Override
    public BearerTokenSource forConnection(URI server) throws IOException {
        String now = chosen.get() == null ? "" : chosen.get().strip();
        String before = acceptedFor.get(key(server));
        if (now.isEmpty() && before == null) {
            throw new IOException("Kein KeePass-Eintrag mit dem API-Schlüssel gewählt");
        }
        return new Connection(now.isEmpty() ? before : now, before);
    }

    /** Ohne Verbindung: der Schlüssel des jetzt gewählten Eintrags. */
    @Override
    public BearerSecret token(URI server) throws IOException {
        return forConnection(server).token(server);
    }

    /** Die Quelle einer Verbindung: ein Eintrag, einmal festgelegt. */
    private final class Connection implements BearerTokenSource {

        private final String fallback;
        private volatile String entry;
        /** Der Eintrag steht fest, sobald einmal ein Schlüssel für den Server aus ihm gelesen wurde. */
        private volatile boolean settled;

        Connection(String entry, String fallback) {
            this.entry = entry;
            this.fallback = fallback;
        }

        @Override
        public BearerSecret token(URI server) throws IOException {
            try {
                BearerSecret secret = read(entry, server);
                settled = true;
                return secret;
            } catch (WrongServerException other) {
                if (settled || fallback == null || fallback.equals(entry)) {
                    throw other;
                }
                BearerSecret secret = read(fallback, server);
                entry = fallback;
                settled = true;
                return secret;
            }
        }

        @Override
        public void accepted(URI server) {
            acceptedFor.put(key(server), entry);
            guard.succeeded(entry);
        }

        @Override
        public void rejected(URI server, String reason) {
            guard.failed(entry, reason);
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
            if (!host.equalsIgnoreCase(host(server))) {
                throw new WrongServerException("Der KeePass-Eintrag „" + entry + "“ gehört zu " + host + ", nicht zu "
                        + host(server) + "; sein Kennwort wurde nicht gesendet");
            }
            char[] key = read.copyPassword();
            try {
                return BearerSecret.of(key);
            } catch (IllegalArgumentException unusable) {
                throw new IOException("Kennwortfeld des KeePass-Eintrags „" + entry + "“: " + unusable.getMessage());
            } finally {
                Arrays.fill(key, '\0');
            }
        }
    }

    /** Der Rechnername wie in {@code ServerAccount.host()}: eine IPv6-Adresse ohne ihre eckigen Klammern. */
    private static String host(URI server) {
        String host = server.getHost() == null ? "" : server.getHost();
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    private static String key(URI server) {
        return (host(server) + ":" + server.getPort()).toLowerCase(Locale.ROOT);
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
