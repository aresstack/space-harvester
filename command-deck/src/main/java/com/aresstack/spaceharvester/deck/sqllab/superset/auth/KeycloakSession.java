package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.http.HttpTargets;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
 *
 * <p>Wo die Anwendung liegt, sagt der Server selbst: Keycloak leitet zu ihrer Rückkehradresse
 * ({@code <Anwendung>/oauth-authorized/<Anbieter>}), und davor liegt ihre REST-API. Eingetippt sein darf deshalb
 * auch die Adresse einer Seite der Oberfläche (etwa {@code …/sqllab/}, aus der Adresszeile des Browsers).
 */
final class KeycloakSession implements SupersetAuthentication.Session {

    private static final String DOING = "Anmeldung über Keycloak";
    private static final String CHECKING = "Anmeldung prüfen";
    private static final SessionFailures.Wording WORDING = new SessionFailures.Wording(
            "Der Server nimmt die Sitzung nicht an", "die Sitzung gilt dort nicht",
            "vermutlich eine Anmeldeseite; die Sitzung gilt dort nicht");

    /** Unter dieser Adresse leitet Superset zum Anmeldedienst eines OAuth-Anbieters weiter. */
    private static final String LOGIN_PATH = "/login/";
    /** Dorthin leitet der Anmeldedienst zurück; Superset nennt ihm diese Adresse selbst. */
    private static final String RETURN_PATH = "/oauth-authorized/";
    private static final String ME_PATH = "/api/v1/me/";
    private static final String LOGIN_MARK = "login";
    private static final String USER_AGENT = "User-Agent";

    /** Was an der Adresse der Anwendung hängt: die Aufrufe der Sitzung selbst und ihr CSRF-Token. */
    private record Bound(URI server, String referer, CurrentUserApi users, CsrfToken csrf) {
    }

    private final HttpClient client;
    /** Die eingetippte Adresse: Unter ihr kennt die Quelle der Zugangsdaten die Verbindung. */
    private final URI typed;
    private final String provider;
    private final LoginCredentialsSource source;
    private final SessionCookies cookies;
    private final Consumer<String> trace;
    private volatile Bound bound;
    /**
     * Die Anmeldeadressen, in dieser Reihenfolge versucht, bis eine zum Anmeldedienst führt: unter der
     * eingetippten Adresse und unter jedem Pfad darüber. Nach der ersten Anmeldung nur noch die der Anwendung.
     */
    private volatile List<URI> entries;
    /**
     * Angemeldet wird nacheinander: Lehnt der Server mehrere Anfragen zugleich ab, meldet die erste neu an, und die
     * folgenden finden die Sitzung schon vor. Reihenfolge der Sperren: erst die des {@link CsrfToken}, dann diese.
     */
    private final ReentrantLock loginLock = new ReentrantLock();
    private volatile boolean closed;
    /** Eine Erneuerung ist gescheitert: Die Sitzung sendet das Kennwort nicht noch einmal von selbst. */
    private volatile boolean exhausted;

    KeycloakSession(HttpClient client, URI server, String provider, LoginCredentialsSource source,
                    SessionCookies cookies, Consumer<String> trace) {
        this.client = client;
        this.typed = server;
        this.provider = provider;
        this.source = source;
        this.cookies = cookies;
        this.trace = trace;
        this.bound = bind(server);
        this.entries = entries(server, provider);
    }

    private Bound bind(URI server) {
        // Anmeldung und REST-API treten wie ein Browser mit derselben Kennung auf.
        ApiClient api = new ConnectionRequests(client, server, KeycloakFormLogin.USER_AGENT);
        return new Bound(server, server + "/", new CurrentUserApi(api),
                new CsrfToken(new SecurityApi(api), this::renewLogin, this::refused));
    }

    /** Die Anmeldeadresse unter {@code server} und unter jedem Pfad darüber, bis zur Wurzel des Rechners. */
    static List<URI> entries(URI server, String provider) {
        String text = server.toString().replaceAll("/+$", "");
        String path = server.getRawPath() == null ? "" : server.getRawPath().replaceAll("/+$", "");
        String origin = text.substring(0, text.length() - path.length());
        List<URI> entries = new ArrayList<>();
        for (String base = path; ; base = base.substring(0, base.lastIndexOf('/'))) {
            entries.add(URI.create(origin + base + LOGIN_PATH + provider));
            if (base.isEmpty()) {
                return entries;
            }
        }
    }

    /**
     * Die Adresse der Anwendung, wie der Server sie nennt: was vor der Rückkehradresse steht, zu der Keycloak
     * geleitet hat; sonst was vor der Anmeldeadresse steht, die zu Keycloak geführt hat.
     */
    private URI application(KeycloakFormLogin.Outcome outcome, URI entry) {
        String landed = outcome.landed().getRawPath() == null ? "" : outcome.landed().getRawPath();
        String back = RETURN_PATH + provider;
        if (landed.endsWith(back)) {
            String address = outcome.landed().toString();
            int query = address.indexOf('?');
            String page = query < 0 ? address : address.substring(0, query);
            return URI.create(page.substring(0, page.length() - back.length()));
        }
        String address = entry.toString();
        return URI.create(address.substring(0, address.length() - (LOGIN_PATH + provider).length()));
    }

    /** Die Adresse der Anwendung: die eingetippte, bis die Anmeldung sie vom Server erfahren hat. */
    @Override
    public URI server(URI typedAddress) {
        return bound.server();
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
            step.accept("Rufe die Anmeldung von " + typed.getHost() + " auf");
            KeycloakFormLogin.Outcome outcome = null;
            URI entry = null;
            for (URI candidate : entries) {
                entry = candidate;
                outcome = walk(candidate, step, unattended);
                if (!outcome.identityService().isEmpty()) {
                    break;
                }
            }
            if (!outcome.identityService().isEmpty()) {
                URI application = application(outcome, entry);
                if (!application.equals(bound.server())) {
                    trace.accept("Adresse der Anwendung laut Server: " + HttpTargets.safe(application));
                    bound = bind(application);
                }
                entries = List.of(URI.create(application + LOGIN_PATH + provider));
            }
            step.accept("Prüfe die Anmeldung am Server");
            String user = verify(outcome, entry);
            if (outcome.credentialsSent()) {
                source.accepted(typed);
            }
            return user;
        } finally {
            loginLock.unlock();
        }
    }

    /** Geht den Anmeldeweg ab einer Anmeldeadresse; Fehler des Wegs werden zu Meldungen der Verbindung. */
    private KeycloakFormLogin.Outcome walk(URI entry, Consumer<String> step, boolean unattended)
            throws IOException {
        try {
            return new KeycloakFormLogin(client, client.connectTimeout().orElse(null), trace)
                    .signIn(entry, page -> {
                        if (unattended && !source.mayRenew(typed)) {
                            throw new KeycloakLoginException("Die letzte Anmeldung mit diesem Zugang wurde "
                                    + "abgelehnt; das Kennwort wird nicht von selbst erneut gesendet");
                        }
                        step.accept("Sende Benutzer und Kennwort an " + page.getHost());
                        return credentials();
                    });
        } catch (KeycloakLoginRefusedException refused) {
            source.rejected(typed, refused.getMessage());
            throw new SqlLabException(Reason.LOGIN_REQUIRED, DOING + ": " + refused.getMessage(), refused);
        } catch (KeycloakLoginException strange) {
            throw new SqlLabException(Reason.LOGIN_REQUIRED, DOING + ": " + strange.getMessage(), strange);
        } catch (KeycloakTransportException silent) {
            throw SessionFailures.network(DOING + ", Rechner " + silent.host(), silent.getCause());
        } catch (IOException failed) {
            throw SessionFailures.network(DOING, failed);
        }
    }

    /** Liest die Zugangsdaten; die Quelle nennt ihren Grund selbst (kein Eintrag, anderer Server), nie das Kennwort. */
    private ServerCredentials credentials() throws KeycloakLoginException {
        try {
            return source.credentials(typed);
        } catch (IOException unavailable) {
            KeycloakLoginException reason = new KeycloakLoginException(unavailable.getMessage());
            reason.initCause(unavailable);
            throw reason;
        }
    }

    /** Der Verbindungstest: ein geschützter lesender Aufruf der REST-API mit der Sitzung. */
    private String verify(KeycloakFormLogin.Outcome outcome, URI entry) throws IOException {
        ApiV1MeGet200Response answer;
        try {
            answer = bound.users().apiV1MeGet();
        } catch (ApiException failed) {
            if (!adopted(outcome) || !SessionFailures.loginRequired(failed)) {
                throw SessionFailures.refused(CHECKING, failed, WORDING,
                        reason -> notSignedIn(reason, outcome, entry, ""));
            }
            answer = verifyAfterLanding(outcome, entry);
        }
        return SignedInUser.name(answer, reason -> notSignedIn(reason, outcome, entry, ""),
                CHECKING + ": Der Server behandelt die Anfrage als anonym");
    }

    /**
     * Die Anwendung hat die Anmeldung übernommen, ihre REST-API verlangt trotzdem eine: den Weg gehen, den ein
     * Browser an dieser Stelle geht (die Seite laden, zu der die Anwendung nach der Rückkehr leitet), und die
     * REST-API danach noch einmal fragen. Bleibt es dabei, nennt die Meldung, was der Server geantwortet hat und
     * welche Cookies die Anfrage trug (nur Namen).
     */
    private ApiV1MeGet200Response verifyAfterLanding(KeycloakFormLogin.Outcome outcome, URI entry)
            throws IOException {
        URI check = URI.create(bound.server() + ME_PATH);
        String sent = String.join(", ", cookies.namesFor(check));
        trace.accept("Die REST-API verlangt nach der Rückkehr eine Anmeldung; mitgeschickte Cookies: "
                + (sent.isEmpty() ? "keine" : sent) + ". Lade die Seite der Anwendung wie ein Browser");
        String way;
        try {
            KeycloakFormLogin.Landing landing = new KeycloakFormLogin(client, client.connectTimeout().orElse(null),
                    trace).follow(outcome.next());
            way = String.join(", ", landing.way()) + (landing.form() ? " (Anmeldeformular, nichts gesendet)" : "");
        } catch (KeycloakLoginException | KeycloakTransportException strange) {
            way = "nicht geladen: " + strange.getMessage();
        }
        String details = " auch nicht nach dem Laden der Seite (Weg: " + way + "). Mitgeschickte Cookies: "
                + (sent.isEmpty() ? "keine" : sent) + ".";
        try {
            ApiV1MeGet200Response answer = bound.users().apiV1MeGet();
            trace.accept("Die REST-API erkennt die Sitzung nach dem Laden der Seite (Weg: " + way + ")");
            return answer;
        } catch (ApiException again) {
            // Was die zweite Antwort sagt, zählt: Sie kann auch eine fehlende Berechtigung oder einen Serverfehler sein.
            throw SessionFailures.refused(CHECKING, again, WORDING,
                    reason -> notSignedIn(reason, outcome, entry, details));
        }
    }

    /** Superset leitet nach einer gelungenen Anmeldung zu seiner Startseite, sonst zurück zur Anmeldeseite. */
    private static boolean adopted(KeycloakFormLogin.Outcome outcome) {
        return !outcome.identityService().isEmpty() && outcome.next() != null
                && !path(outcome.next()).toLowerCase(Locale.ROOT).contains(LOGIN_MARK);
    }

    /** Der Server kennt nach dem Anmeldeweg keinen angemeldeten Benutzer: sagen, wie weit der Weg kam. */
    private SqlLabException notSignedIn(String reason, KeycloakFormLogin.Outcome outcome, URI entry,
                                        String afterLanding) {
        String how;
        if (outcome.identityService().isEmpty()) {
            how = "Der Server hat unter " + entry.getRawPath() + " nicht zu einem Anmeldedienst weitergeleitet (HTTP "
                    + outcome.status() + "). Meldet dieser Server seine Benutzer über Keycloak an, und heißt der "
                    + "Anbieter dort so?";
        } else {
            String next = outcome.next() == null || outcome.next().getRawPath() == null ? ""
                    : outcome.next().getRawPath();
            String answer = "Antwort auf die Rückkehr: HTTP " + outcome.status()
                    + (outcome.next() == null ? "" : ", weiter zu " + (next.isEmpty() ? "/" : next))
                    + ", gesetzte Cookies: "
                    + (outcome.cookiesSet().isEmpty() ? "keine" : String.join(", ", outcome.cookiesSet()));
            String service = "Der Anmeldedienst " + outcome.identityService() + " hat "
                    + (outcome.credentialsSent() ? "Benutzer und Kennwort angenommen" : "ohne Kennwort zurückgeleitet");
            how = adopted(outcome)
                    ? service + ", und der Server hat die Anmeldung übernommen (" + answer + "). Seine REST-API unter "
                    + path(bound.server()) + ME_PATH + " erkennt die Sitzung aber nicht"
                    + (afterLanding.isEmpty() ? "." : "," + afterLanding)
                    : service + ", aber der Server hat danach keine Sitzung angelegt (" + answer
                    + "). Darf dieser Benutzer Superset benutzen?";
        }
        return new SqlLabException(Reason.LOGIN_REQUIRED, reason + ". " + how);
    }

    private static String path(URI server) {
        return server.getRawPath() == null ? "" : server.getRawPath();
    }

    @Override
    public void apply(HttpRequest.Builder request, String method, URI uri) throws IOException {
        if (closed) {
            throw new IllegalStateException("Die Verbindung ist getrennt");
        }
        Bound now = bound;
        request.setHeader(USER_AGENT, KeycloakFormLogin.USER_AGENT);
        now.csrf().apply(request, method, now.referer());
    }

    @Override
    public SupersetAuthentication.Verdict judge(SupersetAuthentication.Reply reply) {
        if (SessionReplies.loginRequired(reply)) {
            return SupersetAuthentication.Verdict.LOGIN_REQUIRED;
        }
        if (SessionReplies.csrfRefused(reply)) {
            bound.csrf().markRefused();
            return SupersetAuthentication.Verdict.LOGIN_REQUIRED;
        }
        return SupersetAuthentication.Verdict.ACCEPTED;
    }

    @Override
    public boolean renew() {
        Bound now = bound;
        if (now.csrf().takeRefused()) {
            return now.csrf().renew();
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
            bound.csrf().forget();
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
            ApiV1MeGet200Response answer = bound.users().apiV1MeGet();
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
        bound.csrf().forget();
        cookies.clear();
    }

    /** Ob die Sitzung noch ein CSRF-Token hält (Tests). */
    boolean holdsCsrf() {
        return bound.csrf().held();
    }

    private IOException refused(String doing, ApiException failed) {
        return SessionFailures.refused(doing, failed, WORDING,
                reason -> new SqlLabException(Reason.LOGIN_REQUIRED, reason));
    }
}
