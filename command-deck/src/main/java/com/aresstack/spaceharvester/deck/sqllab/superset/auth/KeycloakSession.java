package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.http.SessionCookies;
import com.aresstack.spaceharvester.deck.keycloak.KeycloakFormLogin;
import com.aresstack.spaceharvester.deck.keycloak.KeycloakLoginException;
import com.aresstack.spaceharvester.deck.keycloak.KeycloakLoginRefusedException;
import com.aresstack.spaceharvester.deck.keycloak.KeycloakTransportException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetAuthentication;
import com.aresstack.spaceharvester.superset.client.ApiClient;
import com.aresstack.spaceharvester.superset.client.ApiException;
import com.aresstack.spaceharvester.superset.client.api.CurrentUserApi;
import com.aresstack.spaceharvester.superset.client.api.SecurityApi;
import com.aresstack.spaceharvester.superset.client.model.ApiV1MeGet200Response;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Die Sitzung einer Verbindung, die über Keycloak angemeldet wurde: das Sitzungs-Cookie von Superset im
 * {@link SessionCookies} der Verbindung, dazu für schreibende Anfragen das CSRF-Token ({@link CsrfToken}). Cookies
 * und CSRF-Token stehen nur im Arbeitsspeicher und in keiner Meldung.
 *
 * <p>Ob die Anmeldung gelungen ist, entscheidet nie ein vorhandenes Cookie, sondern ein geschützter lesender Aufruf
 * der REST-API ({@code GET /api/v1/me/}). Läuft die Sitzung ab (HTTP 401, Weiterleitung zur Anmeldeseite, HTML statt
 * JSON), geht {@link #renew()} den Anmeldeweg einmal neu: Gilt die Anmeldung bei Keycloak noch, gelingt das ohne
 * Kennwort, sonst werden Benutzer und Kennwort frisch gelesen und einmal gesendet. Scheitert das, meldet sich die
 * Sitzung nicht noch einmal von selbst an. Das Ausführen von SQL wiederholt der Adapter nie von selbst.
 */
final class KeycloakSession implements SupersetAuthentication.Session {

    private static final String DOING = "Anmeldung über Keycloak";
    private static final SessionFailures.Wording WORDING = new SessionFailures.Wording(
            "Der Server nimmt die Sitzung nicht an", "die Sitzung gilt dort nicht",
            "vermutlich eine Anmeldeseite; die Sitzung gilt dort nicht");

    private final HttpClient client;
    private final URI server;
    private final URI entry;
    private final String referer;
    private final LoginCredentialsSource source;
    private final SessionCookies cookies;
    private final Consumer<String> trace;
    private final CurrentUserApi users;
    private final CsrfToken csrf;
    /**
     * Angemeldet wird nacheinander: Lehnt der Server mehrere Anfragen zugleich ab, meldet die erste neu an, und die
     * folgenden finden die Sitzung schon vor. Reihenfolge der Sperren: erst die des {@link CsrfToken}, dann diese.
     */
    private final ReentrantLock loginLock = new ReentrantLock();
    private volatile boolean closed;
    /** Eine Erneuerung ist gescheitert: Die Sitzung sendet das Kennwort nicht noch einmal von selbst. */
    private volatile boolean exhausted;

    KeycloakSession(HttpClient client, URI server, URI entry, LoginCredentialsSource source, SessionCookies cookies,
                    Consumer<String> trace) {
        this.client = client;
        this.server = server;
        this.entry = entry;
        this.referer = server + "/";
        this.source = source;
        this.cookies = cookies;
        this.trace = trace;
        ApiClient api = new ConnectionRequests(client, server);
        this.users = new CurrentUserApi(api);
        this.csrf = new CsrfToken(new SecurityApi(api), this::renewLogin, this::refused);
    }

    /**
     * Geht den Anmeldeweg und prüft die Sitzung an der REST-API.
     *
     * @return der Name des angemeldeten Benutzers, leer wenn der Server keinen nennt
     */
    String signIn(Consumer<String> step) throws IOException {
        return signIn(step, false);
    }

    private String signIn(Consumer<String> step, boolean unattended) throws IOException {
        loginLock.lock();
        try {
            if (closed) {
                throw new IllegalStateException("Die Verbindung ist getrennt");
            }
            step.accept("Rufe die Anmeldung von " + server.getHost() + " auf");
            KeycloakFormLogin.Outcome outcome;
            try {
                outcome = new KeycloakFormLogin(client, client.connectTimeout().orElse(null), trace)
                        .signIn(entry, page -> {
                            if (unattended && !source.mayRenew(server)) {
                                throw new KeycloakLoginException("Die letzte Anmeldung mit diesem Zugang wurde "
                                        + "abgelehnt; das Kennwort wird nicht von selbst erneut gesendet");
                            }
                            step.accept("Sende Benutzer und Kennwort an " + page.getHost());
                            return credentials();
                        });
            } catch (KeycloakLoginRefusedException refused) {
                source.rejected(server, refused.getMessage());
                throw new SqlLabException(Reason.LOGIN_REQUIRED, DOING + ": " + refused.getMessage(), refused);
            } catch (KeycloakLoginException strange) {
                throw new SqlLabException(Reason.LOGIN_REQUIRED, DOING + ": " + strange.getMessage(), strange);
            } catch (KeycloakTransportException silent) {
                throw SessionFailures.network(DOING + ", Rechner " + silent.host(), silent.getCause());
            } catch (IOException failed) {
                throw SessionFailures.network(DOING, failed);
            }
            step.accept("Prüfe die Anmeldung am Server");
            String user = verify(outcome);
            if (outcome.credentialsSent()) {
                source.accepted(server);
            }
            return user;
        } finally {
            loginLock.unlock();
        }
    }

    /** Liest die Zugangsdaten; die Quelle nennt ihren Grund selbst (kein Eintrag, anderer Server), nie das Kennwort. */
    private ServerCredentials credentials() throws KeycloakLoginException {
        try {
            return source.credentials(server);
        } catch (IOException unavailable) {
            KeycloakLoginException reason = new KeycloakLoginException(unavailable.getMessage());
            reason.initCause(unavailable);
            throw reason;
        }
    }

    /** Der Verbindungstest: ein geschützter lesender Aufruf der REST-API mit der Sitzung. */
    private String verify(KeycloakFormLogin.Outcome outcome) throws IOException {
        ApiV1MeGet200Response answer;
        try {
            answer = users.apiV1MeGet();
        } catch (ApiException failed) {
            throw SessionFailures.refused("Anmeldung prüfen", failed, WORDING, reason -> notSignedIn(reason, outcome));
        }
        return SignedInUser.name(answer, reason -> notSignedIn(reason, outcome),
                "Anmeldung prüfen: Der Server behandelt die Anfrage als anonym");
    }

    /** Der Server kennt nach dem Anmeldeweg keinen angemeldeten Benutzer: sagen, wie weit der Weg kam. */
    private SqlLabException notSignedIn(String reason, KeycloakFormLogin.Outcome outcome) {
        String how;
        if (outcome.identityService().isEmpty()) {
            how = "Der Server hat unter " + entry.getRawPath() + " nicht zu einem Anmeldedienst weitergeleitet (HTTP "
                    + outcome.status() + "). Meldet dieser Server seine Benutzer über Keycloak an, und heißt der "
                    + "Anbieter dort so?";
        } else {
            how = "Der Anmeldedienst " + outcome.identityService() + " hat "
                    + (outcome.credentialsSent() ? "Benutzer und Kennwort angenommen" : "ohne Kennwort zurückgeleitet")
                    + ", aber der Server hat danach keine Sitzung angelegt (Antwort auf die Rückkehr: HTTP "
                    + outcome.status() + "). Darf dieser Benutzer Superset benutzen?";
        }
        return new SqlLabException(Reason.LOGIN_REQUIRED, reason + ". " + how);
    }

    @Override
    public void apply(HttpRequest.Builder request, String method, URI uri) throws IOException {
        if (closed) {
            throw new IllegalStateException("Die Verbindung ist getrennt");
        }
        csrf.apply(request, method, referer);
    }

    @Override
    public SupersetAuthentication.Verdict judge(SupersetAuthentication.Reply reply) {
        if (SessionReplies.loginRequired(reply)) {
            return SupersetAuthentication.Verdict.LOGIN_REQUIRED;
        }
        if (SessionReplies.csrfRefused(reply)) {
            csrf.markRefused();
            return SupersetAuthentication.Verdict.LOGIN_REQUIRED;
        }
        return SupersetAuthentication.Verdict.ACCEPTED;
    }

    @Override
    public boolean renew() {
        if (csrf.takeRefused()) {
            return csrf.renew();
        }
        return renewLogin();
    }

    /**
     * Die Sitzung gilt nicht mehr: einmal neu anmelden. Hat eine andere Anfrage das eben schon getan, gilt die
     * Sitzung wieder, und es wird nichts gesendet.
     */
    private boolean renewLogin() {
        loginLock.lock();
        try {
            if (closed || exhausted) {
                return false;
            }
            if (signedIn()) {
                return true;
            }
            // Zur neuen Sitzung gehört ein neues CSRF-Token.
            csrf.forget();
            try {
                signIn(step -> { }, true);
                return true;
            } catch (IOException | RuntimeException failed) {
                exhausted = true;
                return false;
            }
        } finally {
            loginLock.unlock();
        }
    }

    private boolean signedIn() {
        try {
            ApiV1MeGet200Response answer = users.apiV1MeGet();
            return answer != null && answer.getResult() != null
                    && !Boolean.TRUE.equals(answer.getResult().getIsAnonymous());
        } catch (ApiException | RuntimeException notNow) {
            return false;
        }
    }

    /** Verwirft Cookies und CSRF-Token der Verbindung. */
    @Override
    public void close() {
        closed = true;
        csrf.forget();
        cookies.clear();
    }

    /** Ob die Sitzung noch ein CSRF-Token hält (Tests). */
    boolean holdsCsrf() {
        return csrf.held();
    }

    private IOException refused(String doing, ApiException failed) {
        return SessionFailures.refused(doing, failed, WORDING,
                reason -> new SqlLabException(Reason.LOGIN_REQUIRED, reason));
    }
}
