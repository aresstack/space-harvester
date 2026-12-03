package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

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
    /** Der Schalter in der Konfiguration von Superset, der persönliche API-Schlüssel einschaltet. */
    private static final String SERVER_SWITCH = "FAB_API_KEY_ENABLED";
    private static final SessionFailures.Wording WORDING = new SessionFailures.Wording(
            "Der Server lehnt das Token ab", "er nimmt das Token nicht an",
            "vermutlich eine Anmeldeseite; er nimmt das Token nicht an");

    private final URI server;
    private final String referer;
    private final BearerTokenSource source;
    private final ServerCookies cookies;
    private final CurrentUserApi users;
    private final CsrfToken csrf;
    /** Schützt {@link #token} und {@link #closed}: Ein Token wird nie gelesen, während es überschrieben wird. */
    private final Object tokenLock = new Object();
    /**
     * Erneuert wird nacheinander: Lehnt der Server mehrere Anfragen zugleich ab, liest die erste das neue Token, und
     * die folgenden finden es schon vor. Reihenfolge der Sperren: erst die des {@link CsrfToken}, dann diese.
     */
    private final ReentrantLock renewLock = new ReentrantLock();
    private BearerSecret token;
    private boolean closed;
    /** Die Ablehnung des aktuellen Tokens ist der Quelle schon gemeldet; jedes Token wird höchstens einmal gemeldet. */
    private boolean rejectionReported;

    BearerSession(HttpClient client, URI server, BearerTokenSource source, BearerSecret token,
                  ServerCookies cookies) {
        this.server = server;
        this.referer = server + "/";
        this.source = source;
        this.token = token;
        this.cookies = cookies;
        ApiClient api = new ConnectionRequests(client, server);
        api.setRequestInterceptor(request -> request.setHeader(AUTHORIZATION, authorization()));
        this.users = new CurrentUserApi(api);
        this.csrf = new CsrfToken(new SecurityApi(api), this::renewToken, this::refused);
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
        return SignedInUser.name(answer, this::rejected,
                "Der Server behandelt die Anfrage als anonym; er nimmt das Token nicht an");
    }

    @Override
    public void apply(HttpRequest.Builder request, String method, URI uri) throws IOException {
        csrf.apply(request, method, referer);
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
        return renewToken();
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
                csrf.forget();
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
        csrf.forget();
        cookies.clear();
    }

    /** Ob die Sitzung noch ein CSRF-Token hält (Tests). */
    boolean holdsCsrf() {
        return csrf.held();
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
        return SessionFailures.refused(doing, failed, WORDING, this::rejected);
    }
}
