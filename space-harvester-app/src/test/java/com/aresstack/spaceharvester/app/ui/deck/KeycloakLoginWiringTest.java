package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.controls.WrappedText;
import com.aresstack.spaceharvester.deck.access.LoginGuard;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.keycloak.FakeKeycloak;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabProfile;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetOAuth;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetServer;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetLogin;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetSqlLabServer;
import com.aresstack.spaceharvester.deck.sqllab.superset.auth.KeycloakSessionAuthentication;
import java.awt.Component;
import java.awt.Container;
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
 * Das Anmeldeverfahren „Keycloak“ vom Formular „Neue Verbindung zu SQL Lab“ bis zum Server: Das Formular zeigt die
 * Zeile des KeePass-Eintrags nur für dieses Verfahren, und das Verbinden meldet mit Benutzer und Kennwort aus dem
 * Eintrag über den nachgestellten Keycloak an. Kein Browser; Server, Eintrag, Benutzer und Kennwort sind erfunden.
 */
class KeycloakLoginWiringTest {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final int FORM_WIDTH = 560;
    private static final int FORM_HEIGHT = 520;
    /** Eine Meldung, wie sie eine gescheiterte Prüfung der Anmeldung schreibt (Rechner erfunden). */
    private static final String LONG_FAILURE = "Anmeldung prüfen: Der Server leitet zur Anmeldeseite weiter (HTTP 302, "
            + "weiter zu /login/keycloak); die Sitzung gilt dort nicht. Der Anmeldedienst keycloak.example.test hat "
            + "Benutzer und Kennwort angenommen, und der Server hat die Anmeldung übernommen (Antwort auf die Rückkehr: "
            + "HTTP 302, weiter zu /, gesetzte Cookies: session). Seine REST-API unter /api/v1/me/ erkennt die Sitzung "
            + "aber nicht, auch nicht nach dem Laden der Seite (Weg: / → HTTP 302, /superset/welcome/ → HTTP 200). "
            + "Mitgeschickte Cookies: session (Pfad /).";
    private static final String ENTRY = "Superset";
    private static final String USER = "ada";
    private static final String PASSWORD = "erfundenes-kennwort-eins";
    private static final List<String> STATE_KEYS = List.of(SqlLabConnectForm.SERVER_KEY, SqlLabConnectForm.LOGIN_KEY,
            SqlLabConnectForm.USE_PROXY_KEY, KeePassKeycloakAccounts.ENTRY_KEY);

    private final Map<String, String> before = new HashMap<>();
    private final LoginGuard guard = new LoginGuard(LoginGuard.Store.memory());
    private final List<SqlLabProfile> profiles = new ArrayList<>();
    private final List<String> trace = new ArrayList<>();
    private FakeSupersetServer fake;
    private FakeKeycloak keycloak;
    private SupersetSqlLabServer server;
    private KeycloakEntryField field;
    private SqlLabConnectForm form;
    private volatile String location;
    private volatile String vaultPassword = PASSWORD;

    @BeforeEach
    void start() throws Exception {
        STATE_KEYS.forEach(key -> {
            before.put(key, AppState.shared().get(key));
            AppState.shared().put(key, (String) null);
        });
        fake = new FakeSupersetServer();
        keycloak = new FakeKeycloak(USER, PASSWORD);
        new FakeSupersetOAuth(fake, keycloak);
        location = fake.address().toString();
        ServerAccounts vault = new ServerAccounts() {
            @Override
            public List<ServerAccount> accounts() {
                return List.of(new ServerAccount(ENTRY, location, USER));
            }

            @Override
            public ServerCredentials credentials(String entry) {
                if (!ENTRY.equals(entry)) {
                    throw new IllegalArgumentException("Kein Eintrag „" + entry + "“");
                }
                return new ServerCredentials(new ServerAccount(ENTRY, location, USER), vaultPassword.toCharArray());
            }
        };
        KeePassKeycloakAccounts accounts = new KeePassKeycloakAccounts(vault, KeePassKeycloakAccounts::savedEntry,
                guard);
        server = new SupersetSqlLabServer(HttpClientFactory.direct(), () -> WAIT, List.of(SupersetLogin.none(),
                new SupersetLogin(KeycloakEntryField.LOGIN, KeycloakEntryField.LOGIN_LABEL,
                        new KeycloakSessionAuthentication(accounts, trace::add))));
        SwingUtilities.invokeAndWait(() -> {
            field = new KeycloakEntryField(vault);
            form = new SqlLabConnectForm(server::logins, () -> List.of(field), profiles::add);
            form.offerLogins();
            form.address.setText(fake.address().toString());
        });
    }

    @AfterEach
    void stop() {
        fake.close();
        keycloak.close();
        before.forEach((key, value) -> AppState.shared().put(key, value));
    }

    @Test
    void theEntryRowBelongsToTheKeycloakLoginOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertThat(((com.aresstack.spaceharvester.deck.sqllab.SqlLabLogin) form.login.getSelectedItem()).id())
                    .as("die Vorgabe bleibt „Ohne Anmeldung“").isEqualTo(SupersetLogin.NONE);
            assertThat(form.shownFields()).isEmpty();

            choose();

            assertThat(form.shownFields()).containsExactly(field);
            assertThat(form.isAncestorOf(field.field())).isTrue();
        });
    }

    @Test
    void withoutAnEntryTheFormDoesNotConnect() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            choose();

            form.submit();

            assertThat(form.problemText()).isEqualTo(KeycloakEntryField.MISSING);
            assertThat(profiles).isEmpty();
        });
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void connectingSignsInWithUserAndPasswordOfTheChosenEntry() throws Exception {
        submitWithEntry();
        assertThat(AppState.shared().get(SqlLabConnectForm.LOGIN_KEY)).isEqualTo(KeycloakEntryField.LOGIN);
        assertThat(KeePassKeycloakAccounts.savedEntry()).isEqualTo(ENTRY);
        assertThat(String.valueOf(AppState.shared().get(KeePassKeycloakAccounts.ENTRY_KEY))).doesNotContain(PASSWORD);

        List<String> steps = new ArrayList<>();
        try (SqlLabConnection connection = server.connect(profiles.get(0), steps::add)) {
            assertThat(connection.catalog().databases()).hasSize(2);
        }

        assertThat(steps).last().isEqualTo("Angemeldet als Ada Lovelace");
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(guard.mayTry(ENTRY)).isTrue();
        assertThat(String.join("\n", trace)).isNotEmpty().doesNotContain(PASSWORD);
    }

    @Test
    void aRejectedPasswordLocksTheEntryAgainstEveryAttemptWithoutTheUser() throws Exception {
        vaultPassword = "abgelaufenes-kennwort";
        submitWithEntry();

        assertThatThrownBy(() -> server.connect(profiles.get(0), step -> { }))
                .isInstanceOf(SqlLabException.class).hasMessageContaining("Benutzer oder Kennwort abgelehnt");

        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(guard.mayTry(ENTRY)).isFalse();
        assertThat(guard.failure(ENTRY)).hasValueSatisfying(failure -> assertThat(failure.reason())
                .contains("abgelehnt").doesNotContain("abgelaufenes-kennwort"));
    }

    @Test
    void anEntryThatNamesAnotherSystemStillSignsIn() throws Exception {
        // Zentrale Anmeldung: derselbe Benutzer und dasselbe Kennwort, der Eintrag gehört zu einem anderen System.
        location = "https://anderes-system.example.test";
        submitWithEntry();

        try (var connection = server.connect(profiles.get(0), step -> { })) {
            assertThat(connection.catalog().databases()).isNotEmpty();
        }

        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(guard.mayTry(ENTRY)).isTrue();
    }

    @Test
    void aLongFailureStandsCompletelyInTheFormOnSeveralLines() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            form.setSize(FORM_WIDTH, FORM_HEIGHT);
            layout(form);
            form.failed("Kurz");
            layout(form);
            int oneLine = shown(form, "Kurz").getHeight();

            form.failed(LONG_FAILURE);
            layout(form);

            WrappedText problem = shown(form, LONG_FAILURE);
            assertThat(form.problemText()).isEqualTo(LONG_FAILURE);
            assertThat(problem.getWidth()).as("die Meldung drückt das Formular nicht breiter")
                    .isPositive().isLessThanOrEqualTo(FORM_WIDTH);
            assertThat(problem.getHeight()).as("so hoch wie der umbrochene Text, nichts abgeschnitten")
                    .isEqualTo(problem.heightFor(problem.getWidth())).isGreaterThan(2 * oneLine);
        });
    }

    /** Legt den Baum aus wie ein sichtbares Fenster: zweimal, weil umbrechender Text seine Höhe erst mit seiner
     * Breite kennt. */
    private static void layout(Container root) {
        for (int pass = 0; pass < 2; pass++) {
            layoutOnce(root);
        }
    }

    private static void layoutOnce(Container container) {
        container.invalidate();
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container inner) {
                layoutOnce(inner);
            }
        }
    }

    private static WrappedText shown(Container container, String text) {
        for (Component child : container.getComponents()) {
            if (child instanceof WrappedText wrapped && wrapped.getText().equals(text)) {
                return wrapped;
            }
            if (child instanceof Container inner) {
                WrappedText found = shown(inner, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void submitWithEntry() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            choose();
            field.entry.getEditor().setItem(ENTRY);

            form.submit();

            assertThat(form.problemText()).isBlank();
            assertThat(profiles).hasSize(1);
            assertThat(profiles.get(0).login()).isEqualTo(KeycloakEntryField.LOGIN);
        });
    }

    private void choose() {
        for (int index = 0; index < form.login.getItemCount(); index++) {
            if (form.login.getItemAt(index).id().equals(KeycloakEntryField.LOGIN)) {
                form.login.setSelectedIndex(index);
            }
        }
    }
}
