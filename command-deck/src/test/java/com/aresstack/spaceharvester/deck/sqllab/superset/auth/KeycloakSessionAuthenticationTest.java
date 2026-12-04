package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.http.SessionCookies;
import com.aresstack.spaceharvester.deck.keycloak.FakeKeycloak;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabProfile;
import com.aresstack.spaceharvester.deck.sqllab.SqlRun;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetOAuth;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetServer;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetLogin;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetSqlLabServer;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Die Anmeldung am Superset-Server über Keycloak gegen die nachgestellten Server: Superset meldet über den
 * OAuth-Anbieter {@code keycloak} an, nimmt kein Bearer-Token und verlangt für die REST-API das Sitzungs-Cookie,
 * zum Schreiben dazu das CSRF-Token. Kein Browser; Benutzer, Kennwort und Rechner sind erfunden.
 */
class KeycloakSessionAuthenticationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int LIMIT = 100;
    private static final int OK = 200;
    private static final String DATABASES = "/api/v1/database/";
    private static final String EXECUTE = "/api/v1/sqllab/execute/";
    private static final String USER = "ada";
    private static final String PASSWORD = "erfundenes-kennwort-eins";
    private static final String NEW_PASSWORD = "erfundenes-kennwort-zwei";
    private static final SqlDatabase WAREHOUSE = new SqlDatabase(FakeSupersetServer.WAREHOUSE,
            FakeSupersetServer.WAREHOUSE_NAME, "postgresql", false, false);

    private FakeSupersetServer fake;
    private FakeKeycloak keycloak;
    private FakeSupersetOAuth oauth;
    private Accounts accounts;
    private final List<String> trace = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() {
        fake = new FakeSupersetServer();
        keycloak = new FakeKeycloak(USER, PASSWORD);
        oauth = new FakeSupersetOAuth(fake, keycloak);
        accounts = new Accounts(PASSWORD);
    }

    @AfterEach
    void stop() {
        fake.close();
        keycloak.close();
    }

    // ---- Verbinden ------------------------------------------------------------------------------------------------

    @Test
    void connectingSignsInThroughKeycloakAndNamesTheUser() throws Exception {
        List<String> steps = new ArrayList<>();

        try (SqlLabConnection connection = server().connect(profile(), steps::add)) {
            assertThat(connection.catalog().databases()).hasSize(2);
        }

        assertThat(steps).containsExactly("Rufe die Anmeldung von " + fake.address().getHost() + " auf",
                "Sende Benutzer und Kennwort an localhost", "Prüfe die Anmeldung am Server",
                "Angemeldet als Ada Lovelace");
        assertThat(fake.count("GET", FakeSupersetOAuth.ME)).as("geprüft an einem geschützten Endpunkt der REST-API")
                .isEqualTo(1);
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(accounts.accepted).hasValue(1);
        assertThat(accounts.rejected).isEmpty();
        assertThat(fake.requests()).allSatisfy(request ->
                assertThat(request.headers()).doesNotContainKey("authorization"));
        assertThat(lastOf(DATABASES).headers().get("cookie")).startsWith("session=sitzung-");
    }

    @Test
    void thePageAddressOfSqlLabConnectsToTheApplicationTheServerNames() throws Exception {
        // Eingetippt ist die Adresse der Seite aus dem Browser; der Server schickt Unbekanntes zur Anmeldung.
        oauth.sendStrayPathsToLogin(true);
        oauth.redirectUnknown(true);
        SqlLabProfile page = SqlLabProfile.fromAddress(fake.address() + "/sqllab/");

        try (SqlLabConnection connection = server().connect(page, step -> { })) {
            assertThat(connection.catalog().databases()).hasSize(2);
            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
        }

        assertThat(fake.count("GET", FakeSupersetOAuth.ME)).as("geprüft unter der Adresse der Anwendung")
                .isEqualTo(1);
        assertThat(fake.requests()).extracting(FakeSupersetServer.Request::path)
                .as("keine Anfrage an die REST-API geht unter den Pfad der Seite")
                .noneMatch(path -> path.startsWith("/sqllab/api/"));
        assertThat(lastOf(EXECUTE).headers()).containsEntry("referer", fake.address() + "/");
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(trace).anySatisfy(line -> assertThat(line).startsWith("Adresse der Anwendung laut Server"));
    }

    @Test
    void aPageAddressAlsoConnectsWhenTheServerAnswersUnknownAddressesWith404() throws Exception {
        SqlLabProfile page = SqlLabProfile.fromAddress(fake.address() + "/sqllab/history/");

        try (SqlLabConnection connection = server().connect(page, step -> { })) {
            assertThat(connection.catalog().databases()).hasSize(2);
        }

        assertThat(fake.requests()).extracting(FakeSupersetServer.Request::path)
                .as("die Anmeldeadresse wird von der eingetippten Adresse aufwärts gesucht")
                .containsSubsequence("/sqllab/history/login/keycloak", "/sqllab/login/keycloak",
                        FakeSupersetOAuth.LOGIN, FakeSupersetOAuth.CALLBACK, FakeSupersetOAuth.ME);
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
    }

    @Test
    void anApplicationBelowASubPathKeepsItsPathWhenAPageAddressIsTyped() throws Exception {
        fake.close();
        fake = new FakeSupersetServer("/analyse");
        oauth = new FakeSupersetOAuth(fake, keycloak);
        SqlLabProfile page = SqlLabProfile.fromAddress(fake.address() + "/sqllab/");

        try (SqlLabConnection connection = server().connect(page, step -> { })) {
            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
        }

        assertThat(lastOf(EXECUTE).headers()).containsEntry("referer", fake.address() + "/");
    }

    @Test
    void loginAndRestApiAppearAsTheSameClient() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.executor().execute(run("SELECT 1"), progress -> { });
        }

        String atLogin = lastOf(FakeSupersetOAuth.CALLBACK).headers().get("user-agent");
        assertThat(atLogin).isNotBlank();
        assertThat(List.of(FakeSupersetOAuth.ME, FakeSupersetOAuth.CSRF, EXECUTE))
                .allSatisfy(path -> assertThat(lastOf(path).headers()).containsEntry("user-agent", atLogin));
    }

    @Test
    void aSessionTheRestApiDoesNotKnowIsToldApartFromARefusedLogin() {
        fake.route(FakeSupersetOAuth.ME, exchange -> {
            exchange.getResponseHeaders().add("Location", FakeSupersetOAuth.LOGIN);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("hat die Anmeldung übernommen")
                    .hasMessageContaining("weiter zu /superset/welcome/, gesetzte Cookies: session)")
                    .as("wohin die REST-API weiterleitet")
                    .hasMessageContaining("(HTTP 302, weiter zu /login/keycloak)")
                    .hasMessageContaining("REST-API unter /api/v1/me/ erkennt die Sitzung aber nicht, auch nicht nach "
                            + "dem Laden der Seite (Weg: /superset/welcome/ → HTTP 200)")
                    .as("welche Cookies die Anfrage trug, nur Namen")
                    .hasMessageContaining("Mitgeschickte Cookies: session (Pfad /).");
            assertThat(refused.getMessage()).doesNotContain("sitzung-");
        });
        assertThat(accounts.rejected).isEmpty();
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
    }

    @Test
    void aRestApiThatKnowsTheSessionOnlyAfterThePageWasLoadedConnectsLikeABrowser() throws Exception {
        oauth.redirectUnknown(true);
        oauth.apiNeedsThePageFirst(true);

        try (SqlLabConnection connection = connect()) {
            assertThat(connection.catalog().databases()).hasSize(2);
        }

        assertThat(fake.requests()).extracting(FakeSupersetServer.Request::path)
                .as("erst die REST-API, dann die Seite wie ein Browser, dann noch einmal die REST-API")
                .startsWith(FakeSupersetOAuth.LOGIN, FakeSupersetOAuth.CALLBACK, FakeSupersetOAuth.ME,
                        FakeSupersetOAuth.WELCOME, FakeSupersetOAuth.ME);
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(accounts.accepted.get()).isEqualTo(1);
        assertThat(trace).anySatisfy(line -> assertThat(line)
                .startsWith("Die REST-API erkennt die Sitzung nach dem Laden der Seite"));
    }

    @Test
    void aSessionTheServerLostIsSetUpAgainOnTheWayOfABrowserWithoutSendingThePasswordTwice() throws Exception {
        oauth.redirectUnknown(true);
        oauth.loseNextSessions(1);

        try (SqlLabConnection connection = connect()) {
            assertThat(connection.catalog().databases()).hasSize(2);
        }

        assertThat(fake.requests()).extracting(FakeSupersetServer.Request::path)
                .as("die Seite schickt erneut zur Anmeldung; Keycloak kennt den Benutzer noch und leitet zurück")
                .startsWith(FakeSupersetOAuth.LOGIN, FakeSupersetOAuth.CALLBACK, FakeSupersetOAuth.ME,
                        FakeSupersetOAuth.WELCOME, FakeSupersetOAuth.LOGIN, FakeSupersetOAuth.CALLBACK,
                        FakeSupersetOAuth.WELCOME, FakeSupersetOAuth.ME);
        assertThat(keycloak.passwordPosts()).as("das Kennwort geht genau einmal hinaus").isEqualTo(1);
    }

    @Test
    void whatTheRestApiAnswersAfterThePageIsReportedAsWhatItIs() {
        // Erst zur Anmeldung, nach dem Laden der Seite dann „keine Berechtigung“: Das ist kein Urteil „nicht angemeldet“.
        AtomicInteger asked = new AtomicInteger();
        fake.route(FakeSupersetOAuth.ME, exchange -> {
            if (asked.incrementAndGet() == 1) {
                exchange.getResponseHeaders().add("Location", FakeSupersetOAuth.LOGIN);
                exchange.sendResponseHeaders(302, -1);
            } else {
                exchange.sendResponseHeaders(403, -1);
            }
            exchange.close();
        });

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.DENIED);
            assertThat(refused).hasMessageContaining("Keine Berechtigung (HTTP 403)");
        });
        assertThat(asked).hasValue(2);
    }

    @Test
    void whenKeycloakAsksAgainOnTheWayOfABrowserNothingIsSentAndTheMessageSaysSo() {
        oauth.redirectUnknown(true);
        oauth.loseNextSessions(1);
        // Bis die REST-API gefragt wird, hat Keycloak den Benutzer vergessen: Es zeigt sein Formular erneut.
        fake.route(FakeSupersetOAuth.ME, exchange -> {
            keycloak.endSingleSignOn();
            exchange.getResponseHeaders().add("Location", FakeSupersetOAuth.LOGIN);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused ->
                assertThat(refused).hasMessageContaining("(Anmeldeformular, nichts gesendet)"));
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
    }

    @Test
    void theLoginAddressIsTriedFromTheTypedAddressUpToTheRoot() {
        assertThat(KeycloakSession.entries(URI.create("https://superset.example.test/analyse/sqllab"), "keycloak"))
                .extracting(URI::toString).containsExactly(
                        "https://superset.example.test/analyse/sqllab/login/keycloak",
                        "https://superset.example.test/analyse/login/keycloak",
                        "https://superset.example.test/login/keycloak");
        assertThat(KeycloakSession.entries(URI.create("https://superset.example.test:8088"), "keycloak"))
                .extracting(URI::toString).containsExactly("https://superset.example.test:8088/login/keycloak");
    }

    @Test
    void connectingAlsoWorksBelowASubPath() throws Exception {
        fake.close();
        fake = new FakeSupersetServer("/superset");
        oauth = new FakeSupersetOAuth(fake, keycloak);

        try (SqlLabConnection connection = connect()) {
            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
        }

        assertThat(lastOf(EXECUTE).headers()).containsEntry("referer", fake.address() + "/");
    }

    @Test
    void aWrongPasswordEndsTheConnectingIsReportedOnceAndNeverNamed() {
        accounts.password = "falsches-kennwort";

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("Benutzer oder Kennwort abgelehnt");
            assertThat(everyMessageOf(refused)).doesNotContain("falsches-kennwort");
        });
        assertThat(keycloak.passwordPosts()).as("ein abgelehntes Kennwort wird nicht noch einmal gesendet")
                .isEqualTo(1);
        assertThat(accounts.rejected).hasSize(1);
        assertThat(accounts.accepted).hasValue(0);
        assertThat(fake.count("GET", FakeSupersetOAuth.ME)).isZero();
    }

    @Test
    void aSourceWithoutCredentialsEndsTheConnectingWithItsReason() {
        accounts.failure = "Kein KeePass-Eintrag gewählt";

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("Kein KeePass-Eintrag gewählt");
        });
        assertThat(keycloak.passwordPosts()).isZero();
        assertThat(accounts.rejected).isEmpty();
    }

    @Test
    void aUserTheServerDoesNotAdmitIsNoRejectedPassword() {
        oauth.allowUsers(false);

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("nimmt die Sitzung nicht an (HTTP 401)")
                    .hasMessageContaining("localhost hat Benutzer und Kennwort angenommen")
                    .hasMessageContaining("keine Sitzung angelegt");
        });
        assertThat(accounts.rejected).as("das Kennwort war richtig: der Zugang wird nicht gesperrt").isEmpty();
        assertThat(accounts.accepted).hasValue(0);
    }

    @Test
    void aServerThatDoesNotSendToAnIdentityServiceIsNamed() {
        fake.route(FakeSupersetOAuth.LOGIN, exchange -> page(exchange, "<p>Seite nicht gefunden</p>"));

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("nicht zu einem Anmeldedienst weitergeleitet")
                    .hasMessageContaining(FakeSupersetOAuth.LOGIN);
        });
        assertThat(accounts.reads).as("ohne Anmeldeformular werden die Zugangsdaten nicht gelesen").hasValue(0);
    }

    @Test
    void anIdentityServiceThatWantsMoreThanThePasswordIsNamed() {
        keycloak.requireOtp(true);

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("weiteren Schritt");
        });
        assertThat(accounts.rejected).isEmpty();
    }

    @Test
    void anUnreachableServerIsNoVerdictOnTheCredentials() {
        URI gone = fake.address();
        fake.close();

        assertThatThrownBy(() -> server().connect(new SqlLabProfile("test", gone, ""), step -> { }))
                .isInstanceOfSatisfying(SqlLabException.class,
                        unreachable -> assertThat(unreachable.reason()).isEqualTo(Reason.UNREACHABLE));
        assertThat(accounts.reads).hasValue(0);
        assertThat(accounts.rejected).isEmpty();
    }

    // ---- Lesen und Schreiben --------------------------------------------------------------------------------------

    @Test
    void readingNeedsNoCsrfToken() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.catalog().databases();
        }

        assertThat(fake.count("GET", FakeSupersetOAuth.CSRF)).isZero();
        assertThat(lastOf(DATABASES).headers()).doesNotContainKeys("x-csrftoken", "referer");
    }

    @Test
    void executingSendsCsrfTokenRefererAndTheSessionCookie() throws Exception {
        try (SqlLabConnection connection = connect()) {
            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
            connection.executor().execute(run("SELECT 2"), progress -> { });
        }

        assertThat(fake.count("GET", FakeSupersetOAuth.CSRF)).as("einmal geholt, dann gemerkt").isEqualTo(1);
        assertThat(oauth.executed()).isEqualTo(2);
        assertThat(lastOf(EXECUTE).headers()).containsEntry("x-csrftoken", "csrf-1")
                .containsEntry("referer", fake.address() + "/").containsKey("cookie");
    }

    @Test
    void aRefusedCsrfTokenIsFetchedAgainButSqlIsNotRepeated() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.executor().execute(run("SELECT 1"), progress -> { });
            oauth.rotateCsrf();

            assertThatThrownBy(() -> connection.executor().execute(run("SELECT 2"), progress -> { }))
                    .isInstanceOfSatisfying(SqlLabException.class,
                            notRepeated -> assertThat(notRepeated.reason()).isEqualTo(Reason.NOT_REPEATED));
            assertThat(oauth.executed()).as("das abgelehnte SQL lief nicht und wurde nicht wiederholt").isEqualTo(1);
            assertThat(keycloak.passwordPosts()).as("ein abgelehntes CSRF-Token ist kein Anlass, neu anzumelden")
                    .isEqualTo(1);

            assertThat(connection.executor().execute(run("SELECT 2"), progress -> { }).rows()).hasSize(1);
            assertThat(oauth.executed()).isEqualTo(2);
        }
    }

    // ---- Abgelaufene Sitzung --------------------------------------------------------------------------------------

    @Test
    void anExpiredSessionIsRenewedWithoutPasswordWhileKeycloakStillKnowsTheUser() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.catalog().databases();
            oauth.expireSessions();

            assertThat(connection.catalog().databases()).as("die lesende Anfrage geht einmal neu hinaus").hasSize(2);
        }

        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(accounts.reads).hasValue(1);
    }

    @Test
    void aServerThatRedirectsToItsLoginInsteadOfAnswering401IsRenewedTheSameWay() throws Exception {
        oauth.redirectUnknown(true);
        try (SqlLabConnection connection = connect()) {
            oauth.expireSessions();

            assertThat(connection.catalog().databases()).hasSize(2);
        }

        assertThat(keycloak.passwordPosts()).isEqualTo(1);
    }

    @Test
    void aSessionThatExpiredBeforeTheFirstSqlIsRenewedWhileFetchingTheCsrfToken() throws Exception {
        oauth.redirectUnknown(true);
        try (SqlLabConnection connection = connect()) {
            oauth.expireSessions();

            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
        }

        assertThat(oauth.executed()).as("das SQL ging genau einmal hinaus, erst nach der neuen Anmeldung")
                .isEqualTo(1);
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
    }

    @Test
    void aSessionThatExpiredBeforeTheFirstSqlIsAlsoRenewedAfterHttp401() throws Exception {
        try (SqlLabConnection connection = connect()) {
            oauth.expireSessions();

            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
        }

        assertThat(oauth.executed()).isEqualTo(1);
    }

    @Test
    void whenKeycloakForgotTheUserThePasswordIsReadFreshAndSentOnce() throws Exception {
        try (SqlLabConnection connection = connect()) {
            oauth.expireSessions();
            keycloak.endSingleSignOn();
            keycloak.password(NEW_PASSWORD);
            accounts.password = NEW_PASSWORD;

            assertThat(connection.catalog().databases()).hasSize(2);
        }

        assertThat(keycloak.passwordPosts()).isEqualTo(2);
        assertThat(accounts.accepted).hasValue(2);
        assertThat(accounts.rejected).isEmpty();
    }

    @Test
    void aRenewalThatFailsIsNotTriedAgain() throws Exception {
        try (SqlLabConnection connection = connect()) {
            oauth.expireSessions();
            keycloak.endSingleSignOn();
            keycloak.password(NEW_PASSWORD);

            assertThatThrownBy(() -> connection.catalog().databases()).isInstanceOfSatisfying(SqlLabException.class,
                    expired -> assertThat(expired.reason()).isEqualTo(Reason.LOGIN_REQUIRED));
            assertThatThrownBy(() -> connection.catalog().databases()).isInstanceOf(SqlLabException.class);
        }

        assertThat(keycloak.passwordPosts()).as("das abgelaufene Kennwort ging genau einmal hinaus").isEqualTo(2);
        assertThat(accounts.rejected).hasSize(1);
    }

    @Test
    void aLockedAccountIsNotSentAgainWithoutTheUser() throws Exception {
        try (SqlLabConnection connection = connect()) {
            oauth.expireSessions();
            keycloak.endSingleSignOn();
            accounts.mayRenew = false;

            assertThatThrownBy(() -> connection.catalog().databases()).isInstanceOf(SqlLabException.class);
        }

        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(accounts.reads).hasValue(1);
    }

    @Test
    void sqlIsNeverRepeatedAfterTheSessionWasRenewed() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.executor().execute(run("SELECT 1"), progress -> { });
            oauth.expireSessions();

            assertThatThrownBy(() -> connection.executor().execute(run("SELECT 2"), progress -> { }))
                    .isInstanceOfSatisfying(SqlLabException.class,
                            notRepeated -> assertThat(notRepeated.reason()).isEqualTo(Reason.NOT_REPEATED));
            assertThat(oauth.executed()).isEqualTo(1);

            assertThat(connection.executor().execute(run("SELECT 2"), progress -> { }).rows()).hasSize(1);
            assertThat(oauth.executed()).isEqualTo(2);
        }
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
    }

    // ---- Schutz ---------------------------------------------------------------------------------------------------

    @Test
    void thePasswordOnlyReachesTheIdentityServiceAndNoMessageOrTraceNamesIt() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.executor().execute(run("SELECT 1"), progress -> { });
        }

        assertThat(fake.requests()).allSatisfy(request -> {
            assertThat(request.body()).doesNotContain(PASSWORD);
            assertThat(String.valueOf(request.query())).doesNotContain(PASSWORD);
            assertThat(request.headers().values()).noneMatch(value -> value.contains(PASSWORD));
        });
        assertThat(String.join("\n", trace)).isNotEmpty().doesNotContain(PASSWORD, "sitzung-", "einmalcode-", "csrf-");
    }

    @Test
    void closingForgetsCookiesAndCsrfToken() throws Exception {
        KeycloakSessionAuthentication authentication = new KeycloakSessionAuthentication(accounts, trace::add);
        HttpClient.Builder builder = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(TIMEOUT);
        authentication.configure(builder);
        try (HttpClient client = builder.build()) {
            KeycloakSession session = (KeycloakSession) authentication.open(client, fake.address());
            URI execute = URI.create(fake.address() + EXECUTE);
            session.apply(HttpRequest.newBuilder(execute), "POST", execute);
            SessionCookies cookies = (SessionCookies) client.cookieHandler().orElseThrow();
            assertThat(session.holdsCsrf()).isTrue();
            assertThat(cookies.holdsAnyFor(execute)).isTrue();

            session.close();

            assertThat(session.holdsCsrf()).isFalse();
            assertThat(cookies.holdsAnyFor(execute)).isFalse();
            assertThat(cookies.holdsAnyFor(URI.create(keycloak.address() + FakeKeycloak.AUTH))).isFalse();
            assertThatThrownBy(() -> session.apply(HttpRequest.newBuilder(execute), "GET", execute))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(session.renew()).as("eine getrennte Verbindung meldet sich nicht neu an").isFalse();
        }
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
    }

    @Test
    void aClientThatWasNotConfiguredIsRefusedBeforeAnythingIsSent() {
        KeycloakSessionAuthentication authentication = new KeycloakSessionAuthentication(accounts, trace::add);
        try (HttpClient unconfigured = HttpClient.newHttpClient()) {
            assertThatThrownBy(() -> authentication.open(unconfigured, fake.address()))
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThat(fake.requests()).isEmpty();
        assertThat(accounts.reads).hasValue(0);
    }

    @Test
    void theProviderNameIsPartOfTheLoginAddressAndMustBeASimpleName() throws Exception {
        fake.route("/login/hausdienst", exchange -> page(exchange, "<p>anderer Anbieter</p>"));
        SupersetSqlLabServer other = new SupersetSqlLabServer(HttpClientFactory.direct(), () -> TIMEOUT,
                List.of(new SupersetLogin("keycloak", "Keycloak",
                        new KeycloakSessionAuthentication(accounts, "hausdienst", trace::add))));

        assertThatThrownBy(() -> other.connect(profile(), step -> { })).isInstanceOf(SqlLabException.class);

        assertThat(fake.count("GET", "/login/hausdienst")).isEqualTo(1);
        assertThatThrownBy(() -> new KeycloakSessionAuthentication(accounts, "../admin", trace::add))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- Hilfen ---------------------------------------------------------------------------------------------------

    private SqlLabConnection connect() throws IOException {
        return server().connect(profile(), step -> { });
    }

    private SupersetSqlLabServer server() {
        return new SupersetSqlLabServer(HttpClientFactory.direct(), () -> TIMEOUT,
                List.of(new SupersetLogin("keycloak", "Keycloak",
                        new KeycloakSessionAuthentication(accounts, trace::add))));
    }

    private SqlLabProfile profile() {
        return new SqlLabProfile("test", fake.address(), "");
    }

    private static SqlRun run(String sql) {
        return SqlRun.in(WAREHOUSE, null, "lager", sql, LIMIT);
    }

    private FakeSupersetServer.Request lastOf(String path) {
        return fake.requests().stream().filter(request -> request.path().equals(path))
                .reduce((first, second) -> second).orElseThrow();
    }

    /** Alle Meldungen eines Fehlers samt seiner Ursachen: Nirgends darf ein Kennwort stehen. */
    private static String everyMessageOf(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable each = failure; each != null; each = each.getCause()) {
            all.append(each).append('\n');
        }
        return all.toString();
    }

    private static void page(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = ("<html><body>" + body + "</body></html>").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(OK, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    /** Die Quelle des Tests: gibt die hinterlegten Zugangsdaten heraus und merkt sich, was ihr gemeldet wird. */
    private static final class Accounts implements LoginCredentialsSource {

        private final AtomicInteger reads = new AtomicInteger();
        private final AtomicInteger accepted = new AtomicInteger();
        private final List<String> rejected = new CopyOnWriteArrayList<>();
        private volatile String password;
        private volatile String failure;
        private volatile boolean mayRenew = true;

        Accounts(String password) {
            this.password = password;
        }

        @Override
        public ServerCredentials credentials(URI server) throws IOException {
            if (failure != null) {
                throw new IOException(failure);
            }
            reads.incrementAndGet();
            return new ServerCredentials(new ServerAccount("Superset", server.toString(), USER),
                    password.toCharArray());
        }

        @Override
        public boolean mayRenew(URI server) {
            return mayRenew;
        }

        @Override
        public void accepted(URI server) {
            accepted.incrementAndGet();
        }

        @Override
        public void rejected(URI server, String reason) {
            rejected.add(reason);
        }
    }
}
