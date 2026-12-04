package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.deck.access.LoginGuard;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Die Zugänge eines Anmeldeverfahrens von SQL Lab aus KeePass, über dieselbe Kopplung wie alle Zugänge des Command
 * Deck; es gibt keinen zweiten Speicher. Ein Zugang ist ein eigener Eintrag, dessen URL-Feld den Superset-Server
 * nennt. Er wird bei jedem Gebrauch frisch gelesen und nie gemerkt; gemerkt wird nur der Titel des Eintrags.
 *
 * <p>Ein Zugang gilt nur für den Rechner, den sein Eintrag nennt: Wer versehentlich den Eintrag eines anderen
 * Systems wählt, schickt dessen Kennwort nicht los. Lehnt die Gegenseite den Zugang ab, merkt sich das der
 * gemeinsame {@link LoginGuard} am Eintrag, wie bei den anderen Bereichen. Jede Verbindung behält den Eintrag, mit
 * dem sie verbunden wurde ({@link #forConnection}).
 *
 * <p>Ein Zugang der zentralen Anmeldung (ein Benutzer und ein Kennwort für viele Server) ist an keinen Rechner
 * gebunden: Sein Eintrag gilt für jeden Server, sein URL-Feld spielt keine Rolle.
 */
final class KeePassServerEntries {

    private final ServerAccounts accounts;
    private final Supplier<String> chosen;
    private final LoginGuard guard;
    private final String missing;
    private final String addressNeeded;
    /** Ob ein Eintrag nur für den Rechner gilt, den sein URL-Feld nennt. */
    private final boolean boundToServer;
    /** Der Eintrag, den ein Server zuletzt angenommen hat; gilt, wenn der gewählte einem anderen gehört. */
    private final Map<String, String> acceptedFor = new ConcurrentHashMap<>();

    /**
     * @param accounts      der Passwortspeicher
     * @param chosen        der Titel des im Formular gewählten Eintrags, leer wenn keiner
     * @param guard         der gemeinsame Wächter gegen wiederholte abgelehnte Anmeldungen
     * @param missing       die Meldung, wenn kein Eintrag gewählt ist
     * @param addressNeeded der Satz, warum der Eintrag die Adresse des Servers nennen muss
     */
    KeePassServerEntries(ServerAccounts accounts, Supplier<String> chosen, LoginGuard guard, String missing,
                         String addressNeeded) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.chosen = Objects.requireNonNull(chosen, "chosen");
        this.guard = Objects.requireNonNull(guard, "guard");
        this.missing = missing;
        this.addressNeeded = addressNeeded;
        this.boundToServer = true;
    }

    /**
     * Zugänge der zentralen Anmeldung: Ein Eintrag gilt für jeden Server, sein URL-Feld wird nicht geprüft.
     *
     * @param missing die Meldung, wenn kein Eintrag gewählt ist
     */
    KeePassServerEntries(ServerAccounts accounts, Supplier<String> chosen, LoginGuard guard, String missing) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.chosen = Objects.requireNonNull(chosen, "chosen");
        this.guard = Objects.requireNonNull(guard, "guard");
        this.missing = missing;
        this.addressNeeded = "";
        this.boundToServer = false;
    }

    /**
     * Hält für eine Verbindung fest, welcher Eintrag gilt: der jetzt im Formular gewählte. Die Verbindung liest
     * danach immer diesen Eintrag neu, auch wenn inzwischen für eine andere Verbindung ein anderer gewählt wurde.
     * Gehört der gewählte Eintrag einem anderen Server (mehrere Server zugleich, „Erneut anmelden“ in einem älteren
     * Reiter), gilt der Eintrag, den dieser Server zuletzt angenommen hat.
     */
    Binding forConnection(URI server) throws IOException {
        String now = chosen.get() == null ? "" : chosen.get().strip();
        String before = acceptedFor.get(key(server));
        if (now.isEmpty() && before == null) {
            throw new IOException(missing);
        }
        return new Binding(now.isEmpty() ? before : now, before);
    }

    /** Der Eintrag einer Verbindung, einmal festgelegt. */
    final class Binding {

        private final String fallback;
        private volatile String entry;
        /** Der Eintrag steht fest, sobald er einmal für den Server gelesen wurde. */
        private volatile boolean settled;

        private Binding(String entry, String fallback) {
            this.entry = entry;
            this.fallback = fallback;
        }

        /** Der Titel des Eintrags, der gilt. */
        String entry() {
            return entry;
        }

        /** Liest den Eintrag frisch; der Aufrufer schließt das Ergebnis. */
        ServerCredentials read(URI server) throws IOException {
            try {
                ServerCredentials read = KeePassServerEntries.this.read(entry, server);
                settled = true;
                return read;
            } catch (WrongServerException other) {
                if (settled || fallback == null || fallback.equals(entry)) {
                    throw other;
                }
                ServerCredentials read = KeePassServerEntries.this.read(fallback, server);
                entry = fallback;
                settled = true;
                return read;
            }
        }

        /** Ob der Eintrag ohne Zutun des Menschen versucht werden darf ({@link LoginGuard#mayTry}). */
        boolean mayTry() {
            return guard.mayTry(entry);
        }

        void accepted(URI server) {
            acceptedFor.put(key(server), entry);
            guard.succeeded(entry);
        }

        void rejected(String reason) {
            guard.failed(entry, reason);
        }
    }

    private ServerCredentials read(String entry, URI server) throws IOException {
        ServerCredentials read;
        try {
            read = accounts.credentials(entry);
        } catch (Exception unreadable) {
            throw new IOException("KeePass-Eintrag „" + entry + "“ nicht lesbar: " + reason(unreadable), unreadable);
        }
        if (!boundToServer) {
            return read;
        }
        try {
            String host = read.account().host();
            if (host.isEmpty()) {
                throw new WrongServerException("Der KeePass-Eintrag „" + entry + "“ nennt keine Adresse. Bitte die "
                        + "Adresse des Superset-Servers in sein URL-Feld eintragen; " + addressNeeded);
            }
            if (!host.equalsIgnoreCase(host(server))) {
                throw new WrongServerException("Der KeePass-Eintrag „" + entry + "“ gehört zu " + host + ", nicht zu "
                        + host(server) + "; sein Kennwort wurde nicht gesendet");
            }
            return read;
        } catch (IOException | RuntimeException refused) {
            read.close();
            throw refused;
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

    /** Der Eintrag gehört nicht zu dem Server, für den er gelesen wird. */
    private static final class WrongServerException extends IOException {

        private static final long serialVersionUID = 1L;

        WrongServerException(String message) {
            super(message);
        }
    }
}
