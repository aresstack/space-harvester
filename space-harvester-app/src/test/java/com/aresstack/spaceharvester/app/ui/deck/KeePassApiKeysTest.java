package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.access.LoginGuard;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.sqllab.superset.auth.BearerSecret;
import com.aresstack.spaceharvester.deck.sqllab.superset.auth.BearerTokenSource;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Der API-Schlüssel kommt aus dem Kennwortfeld eines KeePass-Eintrags und geht nur an den Server, den der Eintrag
 * nennt. Rechner, Einträge und Schlüssel sind erfunden.
 */
class KeePassApiKeysTest {

    private static final URI SERVER = URI.create("https://superset.example.test");
    private static final URI OTHER_SERVER = URI.create("https://superset-zwei.example.test");
    private static final String ENTRY = "Superset API";
    private static final String KEY = "erfundener-schluessel-eins";

    private final Vault vault = new Vault();
    private final AtomicReference<String> chosen = new AtomicReference<>(ENTRY);
    private final LoginGuard guard = new LoginGuard(LoginGuard.Store.memory());
    private final KeePassApiKeys keys = new KeePassApiKeys(vault, chosen::get, guard);

    @Test
    void theKeyIsThePasswordOfTheChosenEntry() throws Exception {
        vault.put(ENTRY, "https://superset.example.test/superset/welcome/", KEY);

        try (BearerSecret secret = keys.token(SERVER);
             BearerSecret expected = BearerSecret.of(KEY.toCharArray())) {
            assertThat(expected.sameAs(secret)).isTrue();
        }
        assertThat(vault.read).containsExactly(ENTRY);
    }

    @Test
    void theKeyIsReadFreshEveryTime() throws Exception {
        vault.put(ENTRY, "https://superset.example.test", KEY);
        keys.token(SERVER).close();
        vault.put(ENTRY, "https://superset.example.test", "erfundener-schluessel-zwei");

        try (BearerSecret secret = keys.token(SERVER);
             BearerSecret expected = BearerSecret.of("erfundener-schluessel-zwei".toCharArray())) {
            assertThat(expected.sameAs(secret)).isTrue();
        }
    }

    @Test
    void withoutAChosenEntryNothingIsRead() {
        chosen.set("  ");

        assertThatThrownBy(() -> keys.token(SERVER)).isInstanceOf(IOException.class)
                .hasMessageContaining("Kein KeePass-Eintrag");
        assertThat(vault.read).isEmpty();
    }

    @Test
    void anEntryOfAnotherHostIsNotSentToTheServer() {
        vault.put(ENTRY, "tn3270://grossrechner.example.test:23", "kennwort-des-grossrechners");

        assertThatThrownBy(() -> keys.token(SERVER)).isInstanceOf(IOException.class)
                .hasMessageContaining("gehört zu grossrechner.example.test")
                .hasMessageContaining("nicht gesendet")
                .satisfies(refused -> assertThat(refused.getMessage()).doesNotContain("kennwort-des-grossrechners"));
    }

    @Test
    void anEntryWithoutAddressIsRefusedWithWhatToEnter() {
        vault.put(ENTRY, "", KEY);

        assertThatThrownBy(() -> keys.token(SERVER)).isInstanceOf(IOException.class)
                .hasMessageContaining("URL-Feld")
                .satisfies(refused -> assertThat(refused.getMessage()).doesNotContain(KEY));
    }

    @Test
    void theHostIsComparedWithoutCase() throws Exception {
        vault.put(ENTRY, "https://SuperSet.Example.Test", KEY);

        keys.token(SERVER).close();
    }

    @Test
    void anEmptyOrUnusablePasswordFieldIsNamedWithoutItsContent() {
        vault.put(ENTRY, "https://superset.example.test", "");
        assertThatThrownBy(() -> keys.token(SERVER)).isInstanceOf(IOException.class)
                .hasMessageContaining("Kennwortfeld des KeePass-Eintrags „" + ENTRY + "“");

        vault.put(ENTRY, "https://superset.example.test", "geheim mit leerzeichen");
        assertThatThrownBy(() -> keys.token(SERVER)).isInstanceOf(IOException.class)
                .satisfies(refused -> assertThat(refused.getMessage()).doesNotContain("geheim"));
    }

    @Test
    void anUnreadableVaultEndsWithItsReason() {
        vault.failure = new IllegalStateException(KeePassServerAccounts.NOT_PAIRED);

        assertThatThrownBy(() -> keys.token(SERVER)).isInstanceOf(IOException.class)
                .hasMessageContaining(KeePassServerAccounts.NOT_PAIRED);
    }

    @Test
    void anIpv6AddressMatchesWithItsBrackets() throws Exception {
        vault.put(ENTRY, "https://[::1]:8088", KEY);

        keys.token(URI.create("https://[::1]:8088")).close();
    }

    @Test
    void aRejectedKeyLocksItsEntryUntilALoginSucceeds() throws Exception {
        vault.put(ENTRY, "https://superset.example.test", KEY);
        BearerTokenSource connection = keys.forConnection(SERVER);
        connection.token(SERVER).close();

        connection.rejected(SERVER, "Der Server lehnt das Token ab (HTTP 401)");
        assertThat(guard.mayTry(ENTRY)).isFalse();
        assertThat(guard.failure(ENTRY)).hasValueSatisfying(
                failure -> assertThat(failure.reason()).contains("HTTP 401").doesNotContain(KEY));

        connection.token(SERVER).close();
        connection.accepted(SERVER);
        assertThat(guard.mayTry(ENTRY)).isTrue();
    }

    @Test
    void aVerdictWithoutAConnectionLocksNothing() {
        keys.rejected(SERVER, "abgelehnt");
        keys.accepted(SERVER);

        assertThat(guard.mayTry(ENTRY)).isTrue();
    }

    @Test
    void aConnectionKeepsItsEntryWhenAnotherAccountIsChosenForTheSameServer() throws Exception {
        vault.put(ENTRY, "https://superset.example.test", KEY);
        vault.put("Superset Verwaltung", "https://superset.example.test", "erfundener-schluessel-verwaltung");
        BearerTokenSource first = keys.forConnection(SERVER);
        first.token(SERVER).close();
        first.accepted(SERVER);
        // Ein zweiter Reiter verbindet sich mit einem anderen Konto am selben Server.
        chosen.set("Superset Verwaltung");
        BearerTokenSource second = keys.forConnection(SERVER);
        second.token(SERVER).close();
        second.accepted(SERVER);

        // Der erste Reiter liest seinen Schlüssel neu (abgelaufene Anmeldung): weiter aus seinem Eintrag.
        try (BearerSecret again = first.token(SERVER);
             BearerSecret expected = BearerSecret.of(KEY.toCharArray())) {
            assertThat(expected.sameAs(again)).isTrue();
        }
        first.rejected(SERVER, "abgelehnt");
        assertThat(guard.mayTry(ENTRY)).isFalse();
        assertThat(guard.mayTry("Superset Verwaltung")).isTrue();
    }

    @Test
    void twoServersKeepTheirOwnEntries() throws Exception {
        vault.put(ENTRY, "https://superset.example.test", KEY);
        vault.put("Superset zwei", "https://superset-zwei.example.test", "erfundener-schluessel-zwei");
        BearerTokenSource first = keys.forConnection(SERVER);
        first.token(SERVER).close();
        first.accepted(SERVER);
        // Im Formular wird danach der Eintrag des zweiten Servers gewählt und dorthin verbunden.
        chosen.set("Superset zwei");
        BearerTokenSource second = keys.forConnection(OTHER_SERVER);
        second.token(OTHER_SERVER).close();
        second.accepted(OTHER_SERVER);

        // „Erneut anmelden“ am ersten Server: mit dem Eintrag, den er zuletzt angenommen hat, nicht dem gewählten.
        try (BearerSecret again = keys.forConnection(SERVER).token(SERVER);
             BearerSecret expected = BearerSecret.of(KEY.toCharArray())) {
            assertThat(expected.sameAs(again)).isTrue();
        }
        second.rejected(OTHER_SERVER, "abgelehnt");
        assertThat(guard.mayTry("Superset zwei")).isFalse();
        assertThat(guard.mayTry(ENTRY)).isTrue();
    }

    /** Ein Passwortspeicher im Test: Titel, Adresse, Kennwort. */
    private static final class Vault implements ServerAccounts {

        private final Map<String, String[]> entries = new LinkedHashMap<>();
        private final List<String> read = new ArrayList<>();
        private volatile RuntimeException failure;

        void put(String entry, String location, String password) {
            entries.put(entry, new String[] {location, password});
        }

        @Override
        public List<ServerAccount> accounts() {
            return entries.entrySet().stream()
                    .map(each -> new ServerAccount(each.getKey(), each.getValue()[0], "")).toList();
        }

        @Override
        public ServerCredentials credentials(String entry) {
            if (failure != null) {
                throw failure;
            }
            read.add(entry);
            String[] found = entries.get(entry);
            if (found == null) {
                throw new IllegalArgumentException("Kein Eintrag „" + entry + "“");
            }
            return new ServerCredentials(new ServerAccount(entry, found[0], ""), found[1].toCharArray());
        }
    }
}
