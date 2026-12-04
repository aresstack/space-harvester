package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.deck.keycloak.FakeKeycloak;
import com.fasterxml.jackson.jr.ob.JSON;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Macht aus dem {@link FakeSupersetServer} einen Server, der seine Benutzer über einen OAuth-Anbieter namens
 * {@code keycloak} anmeldet, wie Superset es mit Flask-AppBuilder tut: {@code /login/keycloak} merkt sich den Zustand
 * in einem Sitzungs-Cookie und leitet zum Anmeldedienst; {@code /oauth-authorized/keycloak} löst den Code ein und
 * meldet die Sitzung an. Die REST-API verlangt danach das Sitzungs-Cookie, Schreiben dazu CSRF-Token und
 * {@code Referer}. Ein Bearer-Token nimmt der Server nicht an.
 */
public final class FakeSupersetOAuth {

    public static final String LOGIN = "/login/keycloak";
    public static final String CALLBACK = "/oauth-authorized/keycloak";
    public static final String ME = "/api/v1/me/";
    public static final String CSRF = "/api/v1/security/csrf_token/";
    public static final String COOKIE = "session";
    /** Die Seite, zu der der Server nach der Anmeldung leitet. */
    public static final String WELCOME = "/superset/welcome/";

    private static final String EXECUTE = "/api/v1/sqllab/execute/";
    private static final int OK = 200;
    private static final int FOUND = 302;
    private static final int BAD_REQUEST = 400;
    private static final int UNAUTHORIZED = 401;
    private static final int NOT_FOUND = 404;
    private static final String API = "/api/";
    private static final String JSON_TYPE = "application/json";

    private final FakeSupersetServer superset;
    private final FakeKeycloak keycloak;
    private final Map<String, String> states = new ConcurrentHashMap<>();
    private final Map<String, String> signedIn = new ConcurrentHashMap<>();
    private final AtomicInteger numbers = new AtomicInteger();
    private final AtomicInteger executed = new AtomicInteger();
    private volatile String csrf = "csrf-1";
    private volatile boolean usersAllowed = true;
    private volatile boolean redirectsUnknown;
    private volatile boolean strayGoesToLogin;
    private volatile boolean pageFirst;
    private volatile int sessionsToLose;
    /** Sitzungen, die erst gelten, wenn ihre Seite geladen wurde ({@link #apiNeedsThePageFirst}). */
    private final Map<String, String> fresh = new ConcurrentHashMap<>();

    public FakeSupersetOAuth(FakeSupersetServer superset, FakeKeycloak keycloak) {
        this.superset = superset;
        this.keycloak = keycloak;
        superset.route(LOGIN, this::login);
        superset.route(CALLBACK, this::callback);
        superset.route(ME, exchange -> {
            String who = user(exchange);
            if (who == null) {
                unknown(exchange);
                return;
            }
            answer(exchange, OK, JSON.std.asString(Map.of("result", Map.of("first_name", "Ada",
                    "last_name", "Lovelace", "username", who, "id", 7, "is_active", true, "is_anonymous", false))));
        });
        superset.route(CSRF, exchange -> {
            if (user(exchange) == null) {
                unknown(exchange);
                return;
            }
            answer(exchange, OK, JSON.std.asString(Map.of("result", csrf)));
        });
        superset.route(WELCOME, this::welcome);
        superset.guard(this::guarded);
    }

    /**
     * Die REST-API erkennt eine neue Sitzung erst, nachdem die Seite geladen wurde, zu der der Server nach der
     * Anmeldung leitet (der Weg, den ein Browser immer geht).
     */
    public void apiNeedsThePageFirst(boolean needed) {
        pageFirst = needed;
    }

    /**
     * So viele der nächsten Anmeldungen verliert der Server gleich wieder: Er leitet nach der Rückkehr zur Seite,
     * kennt die Sitzung dort aber nicht und schickt erneut zur Anmeldung.
     */
    public void loseNextSessions(int count) {
        sessionsToLose = count;
    }

    /** Alle Sitzungen am Server sind abgelaufen. */
    public void expireSessions() {
        signedIn.clear();
    }

    /** Der Server lässt den angemeldeten Benutzer nicht zu: Die Rückkehr vom Anmeldedienst legt keine Sitzung an. */
    public void allowUsers(boolean allowed) {
        usersAllowed = allowed;
    }

    /** Unangemeldete Anfragen an die API beantwortet der Server mit einer Weiterleitung zur Anmeldung statt 401. */
    public void redirectUnknown(boolean redirects) {
        redirectsUnknown = redirects;
    }

    /**
     * Jede Adresse außerhalb der REST-API, die der Server nicht kennt, beantwortet er mit einer Weiterleitung zu
     * seiner Anmeldung, ob angemeldet oder nicht (statt mit HTTP 404).
     */
    public void sendStrayPathsToLogin(boolean redirects) {
        strayGoesToLogin = redirects;
    }

    /** Ab jetzt gilt ein neues CSRF-Token; das bisherige lehnt der Server ab. */
    public void rotateCsrf() {
        csrf = "csrf-" + numbers.incrementAndGet();
    }

    /** Wie oft SQL wirklich ausgeführt wurde (angemeldet, mit gültigem CSRF-Token). */
    public int executed() {
        return executed.get();
    }

    public int sessions() {
        return signedIn.size();
    }

    private void login(HttpExchange exchange) throws IOException {
        String id = "vorher-" + numbers.incrementAndGet();
        String state = "zustand-" + numbers.incrementAndGet();
        states.put(id, state);
        exchange.getResponseHeaders().add("Set-Cookie", COOKIE + "=" + id + "; Path=/; HttpOnly");
        redirect(exchange, keycloak.authorize(URI.create(superset.address() + CALLBACK), state).toString());
    }

    private void callback(HttpExchange exchange) throws IOException {
        Map<String, String> query = pairs(exchange.getRequestURI().getRawQuery(), "&");
        String id = cookies(exchange).getOrDefault(COOKIE, "");
        String expected = states.remove(id);
        String who = expected != null && expected.equals(query.get("state"))
                ? keycloak.redeem(query.get("code")).orElse(null) : null;
        if (who == null || !usersAllowed) {
            redirect(exchange, superset.address().getRawPath() + "/login/");
            return;
        }
        String session = "sitzung-" + numbers.incrementAndGet();
        if (sessionsToLose > 0) {
            sessionsToLose--;
        } else {
            (pageFirst ? fresh : signedIn).put(session, who);
        }
        exchange.getResponseHeaders().add("Set-Cookie", COOKIE + "=" + session + "; Path=/; HttpOnly");
        redirect(exchange, superset.address().getRawPath() + WELCOME);
    }

    /** Die Seite nach der Anmeldung: angemeldet die Seite selbst, sonst weiter zur Anmeldung. */
    private void welcome(HttpExchange exchange) throws IOException {
        String id = cookies(exchange).getOrDefault(COOKIE, "");
        String arrived = fresh.remove(id);
        if (arrived != null) {
            signedIn.put(id, arrived);
        }
        if (!signedIn.containsKey(id)) {
            redirect(exchange, superset.address().getRawPath() + LOGIN);
            return;
        }
        byte[] bytes = "<html><body>Willkommen</body></html>".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(OK, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private boolean guarded(HttpExchange exchange, FakeSupersetServer.Request request) throws IOException {
        if (!request.path().startsWith(API)) {
            if (strayGoesToLogin) {
                redirect(exchange, superset.address().getRawPath() + LOGIN);
            } else {
                answer(exchange, NOT_FOUND, "{\"message\":\"Not found\"}");
            }
            return true;
        }
        if (request.headers().containsKey("authorization") || user(exchange) == null) {
            unknown(exchange);
            return true;
        }
        if (request.method().equals("GET")) {
            return false;
        }
        boolean trusted = csrf.equals(request.headers().get("x-csrftoken"))
                && (superset.address() + "/").equals(request.headers().get("referer"));
        if (!trusted) {
            answer(exchange, BAD_REQUEST, JSON.std.asString(Map.of("errors", List.of(
                    Map.of("message", "400 Bad Request: The CSRF token is invalid.")))));
            return true;
        }
        if (request.path().equals(EXECUTE)) {
            executed.incrementAndGet();
        }
        return false;
    }

    private void unknown(HttpExchange exchange) throws IOException {
        if (redirectsUnknown) {
            redirect(exchange, superset.address().getRawPath() + LOGIN);
        } else {
            answer(exchange, UNAUTHORIZED, "{\"msg\":\"Missing Authorization Header\"}");
        }
    }

    private String user(HttpExchange exchange) {
        return signedIn.get(cookies(exchange).getOrDefault(COOKIE, ""));
    }

    private static Map<String, String> cookies(HttpExchange exchange) {
        return pairs(exchange.getRequestHeaders().getFirst("Cookie"), "; ");
    }

    private static Map<String, String> pairs(String text, String separator) {
        Map<String, String> pairs = new LinkedHashMap<>();
        if (text == null || text.isEmpty()) {
            return pairs;
        }
        for (String part : text.split(separator)) {
            int eq = part.indexOf('=');
            pairs.put(eq < 0 ? part : part.substring(0, eq), eq < 0 ? "" : part.substring(eq + 1));
        }
        return pairs;
    }

    private static void redirect(HttpExchange exchange, String target) throws IOException {
        exchange.getResponseHeaders().add("Location", target);
        exchange.sendResponseHeaders(FOUND, -1);
        exchange.close();
    }

    private static void answer(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", JSON_TYPE);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
