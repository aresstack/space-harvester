package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.access.LoginGuard;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.sqllab.superset.auth.LoginCredentialsSource;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Benutzer und Kennwort für die Anmeldung über Keycloak kommen aus einem KeePass-Eintrag, der den Superset-Server
 * nennt. Rechner, Einträge, Benutzer und Kennwörter sind erfunden.
 */
class KeePassKeycloakAccountsTest {

    private static final URI SERVER = URI.create("https://superset.example.test");
    private static final String ENTRY = "Superset";
    private static final String USER = "ada";
    private static final String PASSWORD = "erfundenes-kennwort";

    private final Vault vault = new Vault();
    private final AtomicReference<String> chosen = new AtomicReference<>(ENTRY);
    private final LoginGuard guard = new LoginGuard(LoginGuard.Store.memory());
    private final KeePassKeycloakAccounts accounts = new KeePassKeycloakAccounts(vault, chosen::get, guard);

    @Test
    void userAndPasswordAreThoseOfTheChosenEntry() throws Exception {
        vault.put(ENTRY, "https://superset.example.test/superset/welcome/", USER, PASSWORD);

        try (ServerCredentials read = accounts.credentials(SERVER)) {
            assertThat(read.user()).isEqualTo(USER);
            assertThat(read.copyPassword()).containsExactly(PASSWORD.toCharArray());
        }
        assertThat(vault.read).containsExactly(ENTRY);
    }

    @Test
    void withoutAChosenEntryNothingIsRead() {
        chosen.set(" ");

        assertThatThrownBy(() -> accounts.credentials(SERVER)).isInstanceOf(IOException.class)
                .hasMessageContaining("Kein KeePass-Eintrag mit Benutzer und Kennwort");
        assertThat(vault.read).isEmpty();
    }

    @Test
    void oneEntryOfTheSingleSignOnServesEveryServer() throws Exception {
        // Der Eintrag nennt ein anderes System; Benutzer und Kennwort sind dank zentraler Anmeldung dieselben.
        vault.put(ENTRY, "https://anderes-system.example.test/start", USER, PASSWORD);

        try (ServerCredentials read = accounts.credentials(SERVER);
             ServerCredentials elsewhere = accounts.credentials(URI.create("https://superset-zwei.example.test"))) {
            assertThat(read.user()).isEqualTo(USER);
            assertThat(elsewhere.copyPassword()).containsExactly(PASSWORD.toCharArray());
        }
    }

    @Test
    void anEntryWithoutAddressIsUsedToo() throws Exception {
        vault.put(ENTRY, "", USER, PASSWORD);

        try (ServerCredentials read = accounts.credentials(SERVER)) {
            assertThat(read.user()).isEqualTo(USER);
        }
    }

    @Test
    void anEntryWithoutUserIsRefusedWithWhatToEnter() {
        vault.put(ENTRY, "https://superset.example.test", "", PASSWORD);
        assertThatThrownBy(() -> accounts.credentials(SERVER)).isInstanceOf(IOException.class)
                .hasMessageContaining("nennt keinen Benutzernamen")
                .satisfies(refused -> assertThat(refused.getMessage()).doesNotContain(PASSWORD));
    }

    @Test
    void rejectedCredentialsLockTheEntryForEveryAttemptWithoutTheUser() throws Exception {
        vault.put(ENTRY, "https://superset.example.test", USER, PASSWORD);
        LoginCredentialsSource connection = accounts.forConnection(SERVER);
        connection.credentials(SERVER).close();
        assertThat(connection.mayRenew(SERVER)).isTrue();

        connection.rejected(SERVER, "Benutzer oder Kennwort abgelehnt");

        assertThat(connection.mayRenew(SERVER)).isFalse();
        assertThat(guard.mayTry(ENTRY)).isFalse();
        assertThat(guard.failure(ENTRY)).hasValueSatisfying(
                failure -> assertThat(failure.reason()).contains("abgelehnt").doesNotContain(PASSWORD));

        connection.accepted(SERVER);
        assertThat(connection.mayRenew(SERVER)).isTrue();
    }

    @Test
    void aConnectionKeepsItsEntryWhenAnotherIsChosenForAnotherTab() throws Exception {
        vault.put(ENTRY, "https://superset.example.test", USER, PASSWORD);
        vault.put("Superset Verwaltung", "https://superset.example.test", "verwaltung", "erfundenes-kennwort-zwei");
        LoginCredentialsSource first = accounts.forConnection(SERVER);
        first.credentials(SERVER).close();
        chosen.set("Superset Verwaltung");
        LoginCredentialsSource second = accounts.forConnection(SERVER);

        try (ServerCredentials again = first.credentials(SERVER);
             ServerCredentials other = second.credentials(SERVER)) {
            assertThat(again.user()).isEqualTo(USER);
            assertThat(other.user()).isEqualTo("verwaltung");
        }
    }

    /** Ein Passwortspeicher im Test: Titel, Adresse, Benutzer, Kennwort. */
    private static final class Vault implements ServerAccounts {

        private final Map<String, String[]> entries = new LinkedHashMap<>();
        private final List<String> read = new ArrayList<>();

        void put(String entry, String location, String user, String password) {
            entries.put(entry, new String[] {location, user, password});
        }

        @Override
        public List<ServerAccount> accounts() {
            return entries.entrySet().stream()
                    .map(each -> new ServerAccount(each.getKey(), each.getValue()[0], each.getValue()[1])).toList();
        }

        @Override
        public ServerCredentials credentials(String entry) {
            read.add(entry);
            String[] found = entries.get(entry);
            if (found == null) {
                throw new IllegalArgumentException("Kein Eintrag „" + entry + "“");
            }
            return new ServerCredentials(new ServerAccount(entry, found[0], found[1]), found[2].toCharArray());
        }
    }
}
