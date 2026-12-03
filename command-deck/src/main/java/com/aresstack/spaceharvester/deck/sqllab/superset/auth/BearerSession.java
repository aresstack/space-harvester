package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetAuthentication;
import com.aresstack.spaceharvester.superset.client.ApiClient;
import com.aresstack.spaceharvester.superset.client.ApiException;
import com.aresstack.spaceharvester.superset.client.api.CurrentUserApi;
import com.aresstack.spaceharvester.superset.client.api.SecurityApi;
import com.aresstack.spaceharvester.superset.client.model.ApiV1MeGet200Response;
import com.aresstack.spaceharvester.superset.client.model.ApiV1QueryStopPost200Response;
import com.aresstack.spaceharvester.superset.client.model.UserResponseSchema;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.security.cert.CertificateException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import javax.net.ssl.SSLException;
import tools.jackson.core.JacksonException;

/**
 * Die Anmeldung einer Verbindung mit einem Bearer-Token. Jede Anfrage bekommt {@code Authorization}; eine
 * schreibende dazu das CSRF-Token des Servers ({@code X-CSRFToken}) und einen {@code Referer} desselben Servers, wie
 * Superset es für Sitzungen verlangt. Token und CSRF-Token stehen nur im Arbeitsspeicher und in keiner Meldung.
 *
 * <p>Was die Sitzung an Antworten erkennt:
 * <ul>
 * <li>HTTP 401, eine Weiterleitung zur Anmeldeseite oder eine HTML-Seite statt JSON: Das Token gilt nicht (mehr).
 *     {@link #renew()} liest es dann neu aus der Quelle und prüft es am Server ({@code GET /api/v1/me/}); die
 *     abgelehnte Anfrage selbst wird mit einem unveränderten, weiter abgelehnten Token nicht wiederholt.</li>
 * <li>Ein abgelehntes CSRF-Token (HTTP 400 oder 403, deren Text CSRF nennt): {@link #renew()} holt ein neues.</li>
 * <li>HTTP 403 ohne CSRF ist eine fehlende Berechtigung und bleibt ein Fehler des Vorgangs.</li>
 * </ul>
 * Nach {@link #renew()} wiederholt der Adapter nur eine lesende Anfrage; das Ausführen von SQL löst immer der Nutzer
 * neu aus.
 */
final class BearerSession implements SupersetAuthentication.Session {

    private static final String AUTHORIZATION = "Authorization";
    private static final String CSRF_HEADER = "X-CSRFToken";
    private static final String REFERER = "Referer";
    private static final String CONTENT_TYPE = "content-type";
    private static final String LOCATION = "location";
    private static final String HTML = "text/html";
    private static final String API_PATH = "/api/";
    /** Wie die Anmeldeseite von Superset in einer Weiterleitung heißt. */
    private static final String LOGIN_MARK = "login";
    private static final String CSRF_MARK = "csrf";
    /** Der Schalter in der Konfiguration von Superset, der persönliche API-Schlüssel einschaltet. */
    private static final String SERVER_SWITCH = "FAB_API_KEY_ENABLED";
    /** Methoden, die nichts ändern: Für sie verlangt Superset kein CSRF-Token (RFC 9110, sichere Methoden). */
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final int OK = 200;
    private static final int FIRST_REDIRECT = 300;
    private static final int FIRST_CLIENT_ERROR = 400;
    private static final int BAD_REQUEST = 400;
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;
    private static final int NOT_FOUND = 404;
    private static final int FIRST_SERVER_ERROR = 500;

    private final URI server;
    private final String referer;
    private final BearerTokenSource source;
    private final ServerCookies cookies;
    private final CurrentUserApi users;
    private final SecurityApi security;
    /** Schützt {@link #token} und {@link #closed}: Ein Token wird nie gelesen, während es überschrieben wird. */
    private final Object tokenLock = new Object();
    private final ReentrantLock csrfLock = new ReentrantLock();
    /**
     * Erneuert wird nacheinander: Lehnt der Server mehrere Anfragen zugleich ab, liest die erste das neue Token, und
     * die folgenden finden es schon vor. Reihenfolge der Sperren: erst {@link #csrfLock}, dann diese.
     */
    private final ReentrantLock renewLock = new ReentrantLock();
    private final AtomicBoolean csrfRefused = new AtomicBoolean();
    private BearerSecret token;
    private boolean closed;
    /** Die Ablehnung des aktuellen Tokens ist der Quelle schon gemeldet; jedes Token wird höchstens einmal gemeldet. */
    private boolean rejectionReported;
    private volatile String csrf;
    /** Der Server kennt den CSRF-Endpunkt nicht (HTTP 404): schreibende Anfragen gehen dann ohne. */
    private volatile boolean csrfUnknown;

    BearerSession(HttpClient client, URI server, BearerTokenSource source, BearerSecret token,
                  ServerCookies cookies) {
        this.server = server;
        this.referer = server + "/";
        this.source = source;
        this.token = token;
        this.cookies = cookies;
        ApiClient api = new OwnRequests(client, server);
        api.setRequestInterceptor(request -> request.setHeader(AUTHORIZATION, authorization()));
        this.users = new CurrentUserApi(api);
        this.security = new SecurityApi(api);
    }

    /** Liest das Token aus der Quelle; ein unbrauchbarer Wert wird zu einer Meldung ohne den Wert. */
    static BearerSecret read(BearerTokenSource source, URI server) throws IOException {
        try {
            return source.token(server);
        } catch (IllegalArgumentException unusable) {
            throw new SqlLabException(Reason.LOGIN_REQUIRED, unusable.getMessage(), unusable);
        }
    }

    /**
     * Der Verbindungstest: ein geschützter lesender Aufruf mit dem Token.
     *
     * @return der Name des angemeldeten Benutzers, leer wenn der Server keinen nennt
     */
    String verify() throws IOException {
        ApiV1MeGet200Response answer;
        try {
            answer = users.apiV1MeGet();
        } catch (ApiException failed) {
            throw refused("Anmeldung prüfen", failed);
        }
        UserResponseSchema user = answer == null ? null : answer.getResult();
        if (user == null) {
            throw new SqlLabException(Reason.UNREACHABLE, "Anmeldung prüfen: Der Server hat keinen Benutzer genannt. "
                    + "Ist die Adresse die eines Superset-Servers?");
        }
        if (Boolean.TRUE.equals(user.getIsAnonymous())) {
            throw rejected("Der Server behandelt die Anfrage als anonym; er nimmt das Token nicht an");
        }
        return displayName(user);
    }

    private static String displayName(UserResponseSchema user) {
        String name = (text(user.getFirstName()) + " " + text(user.getLastName())).strip();
        return name.isEmpty() ? text(user.getUsername()) : name;
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }

    @Override
    public void apply(HttpRequest.Builder request, String method, URI uri) throws IOException {
        if (!SAFE_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            String known = csrf();
            if (known != null) {
                request.setHeader(CSRF_HEADER, known);
                request.setHeader(REFERER, referer);
            }
        }
        // Zuletzt: Das Holen des CSRF-Tokens kann das Token erneuert haben.
        request.setHeader(AUTHORIZATION, authorization());
    }

    private String authorization() {
        synchronized (tokenLock) {
            if (closed) {
                throw new IllegalStateException("Die Verbindung ist getrennt");
            }
            return token.authorization();
        }
    }

    /** Das CSRF-Token dieser Sitzung; beim ersten Gebrauch geholt. {@code null}, wenn der Server keines kennt. */
    private String csrf() throws IOException {
        String known = csrf;
        if (known != null || csrfUnknown) {
            return known;
        }
        csrfLock.lock();
        try {
            if (csrf == null && !csrfUnknown) {
                fetchCsrf(true);
            }
            return csrf;
        } finally {
            csrfLock.unlock();
        }
    }

    /**
     * @param mayRenew ob ein abgelehntes Token (HTTP 401) einmal neu aus der Quelle gelesen werden darf. Das ist
     *                 keine Wiederholung von SQL: Die schreibende Anfrage, für die das CSRF-Token geholt wird, ist
     *                 noch nicht gesendet.
     */
    private void fetchCsrf(boolean mayRenew) throws IOException {
        try {
            ApiV1QueryStopPost200Response answer = security.apiV1SecurityCsrfTokenGet();
            String value = answer == null ? null : answer.getResult();
            if (value == null || value.isBlank()) {
                throw new SqlLabException(Reason.UNREACHABLE,
                        "CSRF-Token holen: Der Server hat kein Token geliefert; die Anfrage wurde nicht gesendet");
            }
            csrf = value.strip();
        } catch (ApiException failed) {
            if (failed.getCode() == NOT_FOUND) {
                csrfUnknown = true;
                return;
            }
            if (mayRenew && failed.getCode() == UNAUTHORIZED && renewToken()) {
                fetchCsrf(false);
                return;
            }
            throw refused("CSRF-Token holen", failed);
        }
    }

    @Override
    public SupersetAuthentication.Verdict judge(SupersetAuthentication.Reply reply) {
        int status = reply.status();
        if (status == UNAUTHORIZED || redirectsToLogin(reply) || loginPageInsteadOfJson(reply)) {
            return SupersetAuthentication.Verdict.LOGIN_REQUIRED;
        }
        if ((status == BAD_REQUEST || status == FORBIDDEN)
                && reply.errorBody().toLowerCase(Locale.ROOT).contains(CSRF_MARK)) {
            csrfRefused.set(true);
            return SupersetAuthentication.Verdict.LOGIN_REQUIRED;
        }
        return SupersetAuthentication.Verdict.ACCEPTED;
    }

    private static boolean redirectsToLogin(SupersetAuthentication.Reply reply) {
        return reply.status() >= FIRST_REDIRECT && reply.status() < FIRST_CLIENT_ERROR
                && reply.headers().firstValue(LOCATION)
                .map(target -> target.toLowerCase(Locale.ROOT).contains(LOGIN_MARK)).orElse(false);
    }

    /** HTTP 200 mit einer HTML-Seite auf einem API-Pfad ist keine Antwort der API, sondern die Anmeldeseite. */
    private static boolean loginPageInsteadOfJson(SupersetAuthentication.Reply reply) {
        String path = reply.uri().getRawPath() == null ? "" : reply.uri().getRawPath();
        return reply.status() == OK && path.contains(API_PATH)
                && reply.headers().firstValue(CONTENT_TYPE)
                .map(type -> type.toLowerCase(Locale.ROOT).startsWith(HTML)).orElse(false);
    }

    @Override
    public boolean renew() {
        if (csrfRefused.getAndSet(false)) {
            return renewCsrf();
        }
        return renewToken();
    }

    private boolean renewCsrf() {
        csrfLock.lock();
        try {
            csrf = null;
            fetchCsrf(true);
            return csrf != null;
        } catch (IOException | RuntimeException failed) {
            return false;
        } finally {
            csrfLock.unlock();
        }
    }

    /**
     * Liest das Token neu und prüft es am Server. Ein anderes Token als das bisherige wird übernommen. Ist es
     * dasselbe, entscheidet die Prüfung: Hat eine andere Anfrage es eben erst erneuert, nimmt der Server es an und
     * diese Anfrage darf damit weiter; lehnt er es ab, erfährt das die Quelle, und zwar einmal.
     */
    private boolean renewToken() {
        renewLock.lock();
        try {
            BearerSecret fresh;
            try {
                fresh = read(source, server);
            } catch (IOException | RuntimeException unavailable) {
                return false;
            }
            boolean replaced;
            synchronized (tokenLock) {
                if (closed) {
                    fresh.close();
                    return false;
                }
                replaced = !fresh.sameAs(token);
                if (replaced) {
                    token.close();
                    token = fresh;
                    rejectionReported = false;
                } else {
                    fresh.close();
                }
            }
            if (replaced) {
                // Zum neuen Token gehört eine neue Sitzung am Server: altes Cookie und CSRF-Token gelten nicht weiter.
                csrf = null;
                cookies.clear();
            }
            try {
                verify();
                source.accepted(server);
                return true;
            } catch (IOException | RuntimeException failed) {
                return false;
            }
        } finally {
            renewLock.unlock();
        }
    }

    /** Verwirft Token, CSRF-Token und Cookies. Der Schlüssel selbst bleibt am Server gültig, bis er dort gelöscht wird. */
    @Override
    public void close() {
        synchronized (tokenLock) {
            if (closed) {
                return;
            }
            closed = true;
            token.close();
        }
        csrf = null;
        cookies.clear();
    }

    /** Ob die Sitzung noch ein CSRF-Token hält (Tests). */
    boolean holdsCsrf() {
        return csrf != null;
    }

    // ---- Fehler ----------------------------------------------------------------------------------------------

    private SqlLabException rejected(String reason) {
        boolean report;
        synchronized (tokenLock) {
            report = !rejectionReported && !closed;
            rejectionReported = true;
        }
        if (report) {
            source.rejected(server, reason);
        }
        return new SqlLabException(Reason.LOGIN_REQUIRED, reason
                + ". Ist das Token noch gültig, und nimmt der Server Bearer-Token an (für API-Schlüssel muss dort "
                + SERVER_SWITCH + " eingeschaltet sein)?");
    }

    /** Übersetzt einen gescheiterten eigenen Aufruf (Verbindungstest, CSRF-Token); nie mit Token oder Rumpf. */
    private IOException refused(String doing, ApiException failed) {
        int status = failed.getCode();
        if (status <= 0) {
            return transport(doing, failed);
        }
        if (status == UNAUTHORIZED) {
            return rejected(doing + ": Der Server lehnt das Token ab (HTTP " + status + ")");
        }
        if (status >= FIRST_REDIRECT && status < FIRST_CLIENT_ERROR) {
            String target = failed.getResponseHeaders() == null ? ""
                    : failed.getResponseHeaders().firstValue(LOCATION).orElse("");
            if (target.toLowerCase(Locale.ROOT).contains(LOGIN_MARK)) {
                return rejected(doing + ": Der Server leitet zur Anmeldeseite weiter (HTTP " + status
                        + "); er nimmt das Token nicht an");
            }
            // Kein Urteil über das Token: Die Adresse stimmt nicht (etwa http statt https oder ein Unterpfad fehlt).
            return new SqlLabException(Reason.UNREACHABLE, doing + ": Der Server leitet weiter statt zu antworten "
                    + "(HTTP " + status + "). Stimmt die Adresse des Superset-Servers?", failed);
        }
        if (status == FORBIDDEN) {
            return new SqlLabException(Reason.DENIED, doing + ": Keine Berechtigung (HTTP " + status + ")", failed);
        }
        if (status == NOT_FOUND) {
            return new SqlLabException(Reason.NOT_FOUND, doing + ": Der Server kennt den Endpunkt nicht (HTTP "
                    + status + "). Stimmt die Adresse des Superset-Servers?", failed);
        }
        return new SqlLabException(status >= FIRST_SERVER_ERROR ? Reason.SERVER : Reason.REJECTED,
                doing + ": Der Server antwortet mit HTTP " + status, failed);
    }

    private static IOException transport(String doing, ApiException failed) {
        for (Throwable cause = failed.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedException) {
                return new SqlLabException(Reason.STOPPED, doing + ": abgebrochen", failed);
            }
            if (cause instanceof HttpTimeoutException) {
                return new SqlLabException(Reason.TIMED_OUT, doing + ": Der Server hat nicht rechtzeitig geantwortet",
                        failed);
            }
            if (cause instanceof SSLException tls) {
                return new SqlLabException(Reason.UNREACHABLE, doing + ": " + (untrusted(tls)
                        ? "Das Zertifikat des Servers wurde nicht als vertrauenswürdig erkannt. Fehlt die "
                        + "Zertifizierungsstelle im TLS-Vertrauen der App?"
                        : "Die verschlüsselte Verbindung kam nicht zustande.") + " (" + tls.getMessage() + ")",
                        failed);
            }
            if (cause instanceof JacksonException) {
                return new SqlLabException(Reason.LOGIN_REQUIRED, doing + ": Der Server hat kein JSON geliefert, "
                        + "vermutlich eine Anmeldeseite; er nimmt das Token nicht an", failed);
            }
        }
        Throwable cause = failed.getCause() == null ? failed : failed.getCause();
        String detail = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
        return new SqlLabException(Reason.UNREACHABLE, doing + ": Der Server ist nicht erreichbar (" + detail + ")",
                failed);
    }

    /** Ob die Verbindung an der Prüfung des Zertifikats scheiterte (und nicht etwa am Protokoll). */
    private static boolean untrusted(SSLException tls) {
        for (Throwable cause = tls; cause != null; cause = cause.getCause()) {
            if (cause instanceof CertificateException) {
                return true;
            }
        }
        return false;
    }

    /** Der erzeugte Client für die eigenen Aufrufe der Anmeldung, über den HTTP-Client der Verbindung. */
    private static final class OwnRequests extends ApiClient {

        private final HttpClient http;

        OwnRequests(HttpClient http, URI server) {
            super(HttpClient.newBuilder(), ApiClient.createDefaultObjectMapper(), server.toString());
            this.http = http;
            http.connectTimeout().ifPresent(this::setReadTimeout);
        }

        @Override
        public HttpClient getHttpClient() {
            return http;
        }
    }
}
