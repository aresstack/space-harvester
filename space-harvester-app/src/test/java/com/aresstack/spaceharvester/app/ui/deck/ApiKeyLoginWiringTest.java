package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.deck.access.LoginGuard;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabLogin;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabProfile;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetServer;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetLogin;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetSqlLabServer;
import com.aresstack.spaceharvester.deck.sqllab.superset.auth.BearerTokenAuthentication;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Das Anmeldeverfahren „API-Schlüssel“ vom Formular „Neue Verbindung zu SQL Lab“ bis zum Server: Das Formular zeigt
 * die Zeile des KeePass-Eintrags nur für dieses Verfahren, und das Verbinden sendet den Schlüssel aus dem Eintrag.
 * Server, Eintrag und Schlüssel sind erfunden.
 */
class ApiKeyLoginWiringTest {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String ENTRY = "Superset API";
    private static final String KEY = "erfundener-schluessel-eins";
    private static final String ME = "/api/v1/me/";
    private static final int OK = 200;
    private static final int UNAUTHORIZED = 401;
    private static final List<String> STATE_KEYS = List.of(SqlLabConnectForm.SERVER_KEY, SqlLabConnectForm.LOGIN_KEY,
            SqlLabConnectForm.USE_PROXY_KEY, KeePassApiKeys.ENTRY_KEY);

    private final Map<String, String> before = new HashMap<>();
    private FakeSupersetServer fake;
    private ServerAccounts vault;
    private SupersetSqlLabServer server;
    private ApiKeyEntryField field;
    private SqlLabConnectForm form;
    private final List<SqlLabProfile> profiles = new ArrayList<>();

    @BeforeEach
    void start() throws Exception {
        STATE_KEYS.forEach(key -> {
            before.put(key, AppState.shared().get(key));
            AppState.shared().put(key, (String) null);
        });
        fake = new FakeSupersetServer();
        fake.requireBearer(KEY);
        fake.route(ME, exchange -> {
            boolean known = ("Bearer " + KEY).equals(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = (known ? "{\"result\":{\"username\":\"ada\",\"is_anonymous\":false}}"
                    : "{\"msg\":\"Missing Authorization Header\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(known ? OK : UNAUTHORIZED, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        ServerAccount account = new ServerAccount(ENTRY, fake.address().toString(), "");
        vault = new ServerAccounts() {
            @Override
            public List<ServerAccount> accounts() {
                return List.of(account);
            }

            @Override
            public ServerCredentials credentials(String entry) {
                if (!ENTRY.equals(entry)) {
                    throw new IllegalArgumentException("Kein Eintrag „" + entry + "“");
                }
                return new ServerCredentials(account, KEY.toCharArray());
            }
        };
        KeePassApiKeys keys = new KeePassApiKeys(vault, KeePassApiKeys::savedEntry,
                new LoginGuard(LoginGuard.Store.memory()));
        server = new SupersetSqlLabServer(HttpClientFactory.direct(), () -> WAIT, List.of(SupersetLogin.none(),
                new SupersetLogin(ApiKeyEntryField.LOGIN, ApiKeyEntryField.LOGIN_LABEL,
                        new BearerTokenAuthentication(keys))));
        SwingUtilities.invokeAndWait(() -> {
            field = new ApiKeyEntryField(vault);
            form = new SqlLabConnectForm(server::logins, () -> List.of(field), profiles::add);
            form.offerLogins();
            form.address.setText(fake.address().toString());
        });
    }

    @AfterEach
    void stop() {
        fake.close();
        before.forEach((key, value) -> AppState.shared().put(key, value));
    }

    @Test
    void theEntryRowBelongsToTheApiKeyLoginOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertThat(form.login.getItemCount()).isEqualTo(2);
            assertThat(((SqlLabLogin) form.login.getSelectedItem()).id())
                    .as("die Vorgabe bleibt, was sie vor diesem Verfahren war").isEqualTo(SupersetLogin.NONE);
            assertThat(form.shownFields()).isEmpty();

            choose(ApiKeyEntryField.LOGIN);

            assertThat(form.shownFields()).containsExactly(field);
            assertThat(form.isAncestorOf(field.field())).isTrue();
        });
    }

    @Test
    void withoutAnEntryTheFormDoesNotConnect() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            choose(ApiKeyEntryField.LOGIN);

            form.submit();

            assertThat(form.problemText()).isEqualTo(ApiKeyEntryField.MISSING);
            assertThat(profiles).isEmpty();
        });
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void connectingSendsTheKeyOfTheChosenEntry() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            choose(ApiKeyEntryField.LOGIN);
            field.entry.getEditor().setItem(ENTRY);

            form.submit();

            assertThat(form.problemText()).isBlank();
            assertThat(profiles).hasSize(1);
            assertThat(profiles.get(0).login()).isEqualTo(ApiKeyEntryField.LOGIN);
        });
        assertThat(AppState.shared().get(SqlLabConnectForm.LOGIN_KEY)).isEqualTo(ApiKeyEntryField.LOGIN);
        assertThat(KeePassApiKeys.savedEntry()).isEqualTo(ENTRY);
        assertThat(String.valueOf(AppState.shared().get(KeePassApiKeys.ENTRY_KEY))).doesNotContain(KEY);

        List<String> steps = new ArrayList<>();
        try (SqlLabConnection connection = server.connect(profiles.get(0), steps::add)) {
            assertThat(connection.catalog().databases()).hasSize(2);
        }

        assertThat(steps).last().isEqualTo("Angemeldet als ada");
        assertThat(fake.requests()).isNotEmpty().allSatisfy(request -> assertThat(request.headers())
                .containsEntry("authorization", "Bearer " + KEY));
    }

    @Test
    void theNextStartConnectsWithTheRememberedLoginAndEntry() throws Exception {
        AppState.shared().putAll(Map.of(SqlLabConnectForm.SERVER_KEY, fake.address().toString(),
                SqlLabConnectForm.LOGIN_KEY, ApiKeyEntryField.LOGIN, KeePassApiKeys.ENTRY_KEY, ENTRY));
        List<String> failures = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            ApiKeyEntryField again = new ApiKeyEntryField(vault);
            SqlLabConnectForm restarted = new SqlLabConnectForm(server::logins, () -> List.of(again), profiles::add);

            restarted.connectDirectly(failures::add);
        });

        assertThat(failures).isEmpty();
        assertThat(profiles).hasSize(1);
        assertThat(profiles.get(0).login()).isEqualTo(ApiKeyEntryField.LOGIN);
    }

    private void choose(String loginId) {
        for (int index = 0; index < form.login.getItemCount(); index++) {
            if (form.login.getItemAt(index).id().equals(loginId)) {
                form.login.setSelectedIndex(index);
            }
        }
    }
}
