package com.aresstack.spaceharvester.deck.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.http.SessionCookies;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetOAuth;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetServer;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Der Anmeldeweg über Keycloak gegen nachgestellte Server: eine Anwendung, die zur Anmeldung weiterleitet (hier der
 * nachgestellte Superset-Server), und ein Keycloak mit Anmeldeformular. Kein Browser; Benutzer, Kennwort, Realm und
 * Rechner sind erfunden.
 */
class KeycloakFormLoginTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String USER = "ada";
    private static final String PASSWORD = "erfundenes Kennwort & mehr=1";
    private static final int OK = 200;
    private static final int FOUND = 302;

    private FakeSupersetServer application;
    private FakeKeycloak keycloak;
    private FakeSupersetOAuth oauth;
    private HttpClient client;
    private SessionCookies cookies;
    private final List<String> trace = new CopyOnWriteArrayList<>();
    private final AtomicInteger credentialReads = new AtomicInteger();

    @BeforeEach
    void start() {
        application = new FakeSupersetServer();
        keycloak = new FakeKeycloak(USER, PASSWORD);
        oauth = new FakeSupersetOAuth(application, keycloak);
        cookies = new SessionCookies();
        client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).cookieHandler(cookies).build();
    }

    @AfterEach
    void stop() {
        client.close();
        application.close();
        keycloak.close();
    }

    @Test
    void theWayLeadsThroughTheFormAndBackToTheApplication() throws Exception {
        KeycloakFormLogin.Outcome outcome = signIn(PASSWORD);

        assertThat(outcome.landed().getPath()).isEqualTo(FakeSupersetOAuth.CALLBACK);
        assertThat(outcome.status()).isEqualTo(FOUND);
        assertThat(outcome.credentialsSent()).isTrue();
        assertThat(outcome.identityService()).isEqualTo("localhost");
        assertThat(oauth.sessions()).as("die Anwendung hat den Code eingelöst und die Sitzung angelegt").isEqualTo(1);
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        FakeKeycloak.Request posted = keycloak.requests().get(keycloak.requests().size() - 1);
        assertThat(posted.path()).isEqualTo(FakeKeycloak.AUTHENTICATE);
        assertThat(posted.parameters()).containsKeys("session_code", "execution", "tab_id");
        assertThat(posted.form()).containsEntry("username", USER).containsEntry("password", PASSWORD)
                .containsEntry("credentialId", "");
        assertThat(posted.cookies()).containsKeys(FakeKeycloak.SESSION_COOKIE, "KC_RESTART");
        assertThat(posted.headers()).containsEntry("content-type", "application/x-www-form-urlencoded");
        assertThat(cookies.holdsAnyFor(application.address())).isTrue();
        assertThat(application.requests()).extracting(FakeSupersetServer.Request::path)
                .containsExactly(FakeSupersetOAuth.LOGIN, FakeSupersetOAuth.CALLBACK);
    }

    @Test
    void aFormAddressWithoutServerIsResolvedAgainstThePage() throws Exception {
        keycloak.relativeAction(true);

        assertThat(signIn(PASSWORD).credentialsSent()).isTrue();
        assertThat(oauth.sessions()).isEqualTo(1);
    }

    @Test
    void aWrongPasswordIsRefusedAndNeverSentAgain() {
        assertThatThrownBy(() -> signIn("falsches Kennwort"))
                .isInstanceOf(KeycloakLoginRefusedException.class)
                .hasMessageContaining("Benutzer oder Kennwort abgelehnt")
                .satisfies(refused -> assertThat(refused.getMessage()).doesNotContain("falsches Kennwort"));

        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(oauth.sessions()).isZero();
    }

    @Test
    void aFurtherStepAfterThePasswordIsNamedAndNotARefusal() {
        keycloak.requireOtp(true);

        assertThatThrownBy(() -> signIn(PASSWORD)).isInstanceOf(KeycloakLoginException.class)
                .isNotInstanceOf(KeycloakLoginRefusedException.class)
                .hasMessageContaining("weiteren Schritt").hasMessageContaining("Einmalkennwort")
                .hasMessageContaining(FakeKeycloak.AUTHENTICATE + " → HTTP 200");
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
    }

    @Test
    void aFormThatPointsToAnotherServerGetsNoCredentials() {
        keycloak.formPointsTo(URI.create("https://anderswo.example.test"));

        assertThatThrownBy(() -> signIn(PASSWORD)).isInstanceOf(KeycloakLoginException.class)
                .hasMessageContaining("anderen Server").hasMessageContaining("nicht gesendet");
        assertThat(credentialReads).as("das Kennwort wurde nicht einmal gelesen").hasValue(0);
        assertThat(keycloak.passwordPosts()).isZero();
    }

    @Test
    void anIdentityServiceWithoutTheKeycloakFormEndsTheWay() {
        application.route(FakeSupersetOAuth.LOGIN, exchange -> redirect(exchange, keycloak.address() + "/anderes"));

        assertThatThrownBy(() -> signIn(PASSWORD)).isInstanceOf(KeycloakLoginException.class)
                .hasMessageContaining("zeigt kein Anmeldeformular von Keycloak (HTTP 404)")
                .hasMessageContaining("Weg: 127.0.0.1/login/keycloak → HTTP 302, localhost/anderes → HTTP 404");
        assertThat(credentialReads).hasValue(0);
    }

    @Test
    void anApplicationThatDoesNotRedirectAnswersItself() throws Exception {
        application.route(FakeSupersetOAuth.LOGIN, exchange -> page(exchange, "<p>Willkommen</p>"));

        KeycloakFormLogin.Outcome outcome = signIn(PASSWORD);

        assertThat(outcome.identityService()).isEmpty();
        assertThat(outcome.credentialsSent()).isFalse();
        assertThat(outcome.status()).isEqualTo(OK);
        assertThat(credentialReads).hasValue(0);
        assertThat(keycloak.requests()).isEmpty();
    }

    @Test
    void whileKeycloakStillKnowsTheUserNoPasswordIsNeeded() throws Exception {
        signIn(PASSWORD);

        KeycloakFormLogin.Outcome again = signIn(PASSWORD);

        assertThat(again.credentialsSent()).isFalse();
        assertThat(again.identityService()).isEqualTo("localhost");
        assertThat(credentialReads).hasValue(1);
        assertThat(keycloak.passwordPosts()).isEqualTo(1);
        assertThat(oauth.sessions()).isEqualTo(2);
    }

    @Test
    void everyServerOnlyGetsItsOwnCookies() throws Exception {
        signIn(PASSWORD);

        assertThat(keycloak.requests()).allSatisfy(request ->
                assertThat(request.cookies()).doesNotContainKey(FakeSupersetOAuth.COOKIE));
        assertThat(application.requests()).allSatisfy(request -> assertThat(request.headers()
                .getOrDefault("cookie", "")).doesNotContain(FakeKeycloak.SESSION_COOKIE, FakeKeycloak.SSO_COOKIE));
    }

    @Test
    void theTraceNamesNoValues() throws Exception {
        signIn(PASSWORD);

        String all = String.join("\n", trace);
        assertThat(all).contains("GET http://127.0.0.1:" + application.address().getPort() + FakeSupersetOAuth.LOGIN)
                .contains("POST http://localhost:" + keycloak.address().getPort() + FakeKeycloak.AUTHENTICATE
                        + " [Parameter: session_code, execution, client_id, tab_id]")
                .contains("[Parameter: state, session_state, code]");
        assertThat(all).doesNotContain(PASSWORD, USER, "einmalcode-", "zustand-", "code-", "reiter-", "sitzung-",
                "anmeldung-");
    }

    @Test
    void theOutcomeNamesTheCookiesTheApplicationSetOnTheReturnButNeverTheirValues() throws Exception {
        KeycloakFormLogin.Outcome outcome = signIn(PASSWORD);

        assertThat(outcome.cookiesSet()).containsExactly(FakeSupersetOAuth.COOKIE);
        assertThat(trace).anySatisfy(line -> assertThat(line).contains(FakeSupersetOAuth.CALLBACK)
                .endsWith("| setzt Cookies: " + FakeSupersetOAuth.COOKIE));
    }

    @Test
    void followingAPageOfTheApplicationEndsAtTheFirstAnswerThatDoesNotRedirect() throws Exception {
        KeycloakFormLogin.Outcome outcome = signIn(PASSWORD);

        KeycloakFormLogin.Landing landing = new KeycloakFormLogin(client, TIMEOUT, trace::add).follow(outcome.next());

        assertThat(landing.landed().getPath()).isEqualTo(FakeSupersetOAuth.WELCOME);
        assertThat(landing.status()).isEqualTo(OK);
        assertThat(landing.way()).containsExactly(FakeSupersetOAuth.WELCOME + " → HTTP 200");
        assertThat(landing.form()).isFalse();
    }

    @Test
    void followingAPageThatLeadsToTheFormOfKeycloakEndsThereAndSendsNothing() throws Exception {
        KeycloakFormLogin.Outcome outcome = signIn(PASSWORD);
        oauth.expireSessions();
        keycloak.endSingleSignOn();

        KeycloakFormLogin.Landing landing = new KeycloakFormLogin(client, TIMEOUT, trace::add).follow(outcome.next());

        assertThat(landing.form()).isTrue();
        assertThat(landing.way()).containsExactly(FakeSupersetOAuth.WELCOME + " → HTTP 302",
                FakeSupersetOAuth.LOGIN + " → HTTP 302", "localhost" + FakeKeycloak.AUTH + " → HTTP 200");
        assertThat(keycloak.passwordPosts()).as("das Kennwort ging nur bei der Anmeldung hinaus").isEqualTo(1);
        assertThat(credentialReads).hasValue(1);
    }

    @Test
    void anEndlessChainOfRedirectsEnds() {
        application.route(FakeSupersetOAuth.LOGIN,
                exchange -> redirect(exchange, application.address() + FakeSupersetOAuth.LOGIN));

        assertThatThrownBy(() -> signIn(PASSWORD)).isInstanceOf(KeycloakLoginException.class)
                .hasMessageContaining("endet nicht");
        assertThat(application.requests()).hasSize(KeycloakFormLogin.MAX_STEPS);
    }

    @Test
    void aRedirectToSomethingThatIsNoWebAddressEndsTheWay() {
        application.route(FakeSupersetOAuth.LOGIN, exchange -> redirect(exchange, "file:///etc/passwd"));

        assertThatThrownBy(() -> signIn(PASSWORD)).isInstanceOf(KeycloakLoginException.class)
                .hasMessageContaining("keine Webadresse");
    }

    @Test
    void aClientThatFollowsRedirectsItselfOrKeepsNoCookiesIsRefused() {
        try (HttpClient following = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .cookieHandler(new SessionCookies()).build();
             HttpClient forgetful = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()) {
            assertThatThrownBy(() -> new KeycloakFormLogin(following, TIMEOUT, trace::add))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new KeycloakFormLogin(forgetful, TIMEOUT, trace::add))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // ---- Hilfen ---------------------------------------------------------------------------------------------------

    private KeycloakFormLogin.Outcome signIn(String password) throws IOException {
        return new KeycloakFormLogin(client, TIMEOUT, trace::add).signIn(
                URI.create(application.address() + FakeSupersetOAuth.LOGIN), page -> {
                    credentialReads.incrementAndGet();
                    return new ServerCredentials(new ServerAccount("Frachtbuch", application.address().toString(),
                            USER), password.toCharArray());
                });
    }

    private static void redirect(HttpExchange exchange, String target) throws IOException {
        exchange.getResponseHeaders().add("Location", target);
        exchange.sendResponseHeaders(FOUND, -1);
        exchange.close();
    }

    private static void page(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = ("<html><body>" + body + "</body></html>").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(OK, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
