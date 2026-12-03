package com.aresstack.spaceharvester.deck.keycloak;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Nachbau der Anmeldung von Keycloak für Tests (Authorization Code Flow mit Anmeldeformular), so wie ein Browser sie
 * sieht: Der Endpunkt {@code auth} liefert die Anmeldeseite und setzt die Cookies der Anmeldesitzung; das Formular
 * {@code kc-form-login} zielt auf {@code login-actions/authenticate} mit Werten, die es nur in dieser Seite gibt
 * ({@code session_code}, {@code execution}, {@code tab_id}); nach richtigem Kennwort leitet der Server mit einem
 * einmal gültigen Code zur Anwendung zurück, nach falschem zeigt er die Seite erneut. Die Felder der Seite sind wie
 * in einem Thema mit eigenen Web-Komponenten keine gewöhnlichen {@code input}-Elemente. Realm, Benutzer und Rechner
 * sind erfunden. Der Server lauscht auf {@code localhost}, damit er für Cookies ein anderer Rechner ist als ein
 * Nachbau auf {@code 127.0.0.1}.
 */
public final class FakeKeycloak implements AutoCloseable {

    public static final String REALM = "/auth/realms/werft";
    public static final String AUTH = REALM + "/protocol/openid-connect/auth";
    public static final String AUTHENTICATE = REALM + "/login-actions/authenticate";
    public static final String SESSION_COOKIE = "AUTH_SESSION_ID";
    public static final String SSO_COOKIE = "KEYCLOAK_IDENTITY";

    private static final int OK = 200;
    private static final int FOUND = 302;
    private static final int BAD_REQUEST = 400;
    private static final int NOT_FOUND = 404;

    /**
     * Eine Anfrage, wie sie ankam.
     *
     * @param parameters Parameter der Adresse
     * @param cookies    Namen und Werte der mitgeschickten Cookies
     * @param form       Felder eines abgeschickten Formulars
     */
    public record Request(String method, String path, Map<String, String> parameters, Map<String, String> cookies,
                          Map<String, String> form, Map<String, String> headers) {
    }

    private record Pending(String redirect, String state, String sessionCode, String execution, String tab) {
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final Map<String, String> sso = new ConcurrentHashMap<>();
    private final Map<String, String> codes = new ConcurrentHashMap<>();
    private final AtomicInteger numbers = new AtomicInteger();
    private final String user;
    private volatile String password;
    private volatile boolean otp;
    private volatile boolean relativeAction;
    private volatile URI foreignAction;

    public FakeKeycloak(String user, String password) {
        this.user = user;
        this.password = password;
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::handle);
        server.start();
    }

    public URI address() {
        return URI.create("http://localhost:" + server.getAddress().getPort());
    }

    /** Die Adresse, an die eine Anwendung zur Anmeldung weiterleitet. */
    public URI authorize(URI redirect, String state) {
        return URI.create(address() + AUTH + "?response_type=code&client_id=frachtbuch&redirect_uri="
                + encode(redirect.toString()) + "&scope=openid&state=" + encode(state));
    }

    /** Löst einen Code ein, wie es die Anwendung am Token-Endpunkt täte; jeder Code gilt einmal. */
    public Optional<String> redeem(String code) {
        return Optional.ofNullable(code == null ? null : codes.remove(code));
    }

    /** Ab jetzt gilt dieses Kennwort (das bisherige ist abgelaufen). */
    public void password(String changed) {
        password = changed;
    }

    /** Nach dem Kennwort verlangt der Server ein Einmalkennwort (eine weitere Seite). */
    public void requireOtp(boolean required) {
        otp = required;
    }

    /** Das Formular nennt seine Zieladresse ohne Rechner. */
    public void relativeAction(boolean relative) {
        relativeAction = relative;
    }

    /** Das Formular zielt auf einen anderen Server (das darf kein Client befolgen). */
    public void formPointsTo(URI other) {
        foreignAction = other;
    }

    /** Alle Anmeldungen am Anmeldedienst sind abgelaufen: Die nächste verlangt wieder das Kennwort. */
    public void endSingleSignOn() {
        sso.clear();
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** Wie oft Benutzer und Kennwort ankamen. */
    public long passwordPosts() {
        return requests.stream().filter(request -> request.method().equals("POST")).count();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                pairs(exchange.getRequestURI().getRawQuery(), "&"),
                pairs(exchange.getRequestHeaders().getFirst("Cookie"), "; "),
                pairs(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), "&"),
                headers(exchange));
        requests.add(request);
        if (request.method().equals("GET") && request.path().equals(AUTH)) {
            authorize(exchange, request);
        } else if (request.method().equals("POST") && request.path().equals(AUTHENTICATE)) {
            authenticate(exchange, request);
        } else {
            page(exchange, NOT_FOUND, "<p>Seite nicht gefunden</p>");
        }
    }

    private void authorize(HttpExchange exchange, Request request) throws IOException {
        String redirect = request.parameters().get("redirect_uri");
        String state = request.parameters().get("state");
        if (redirect == null || state == null) {
            page(exchange, BAD_REQUEST, "<p>Ungültige Anfrage</p>");
            return;
        }
        String known = sso.get(request.cookies().getOrDefault(SSO_COOKIE, ""));
        if (known != null) {
            back(exchange, redirect, state, known);
            return;
        }
        String id = "anmeldung-" + numbers.incrementAndGet();
        exchange.getResponseHeaders().add("Set-Cookie", SESSION_COOKIE + "=" + id + "; Path=" + REALM
                + "/; HttpOnly");
        exchange.getResponseHeaders().add("Set-Cookie", "KC_RESTART=neustart-" + id + "; Path=" + REALM
                + "/; HttpOnly");
        page(exchange, OK, form(open(id, redirect, state), ""));
    }

    private Pending open(String id, String redirect, String state) {
        int number = numbers.incrementAndGet();
        Pending opened = new Pending(redirect, state, "code-" + number, "schritt-" + number, "reiter-" + number);
        pending.put(id, opened);
        return opened;
    }

    private void authenticate(HttpExchange exchange, Request request) throws IOException {
        String id = request.cookies().getOrDefault(SESSION_COOKIE, "");
        Pending opened = pending.get(id);
        if (opened == null || !opened.sessionCode().equals(request.parameters().get("session_code"))
                || !opened.execution().equals(request.parameters().get("execution"))
                || !opened.tab().equals(request.parameters().get("tab_id"))) {
            page(exchange, BAD_REQUEST, "<p>Die Seite ist abgelaufen.</p>");
            return;
        }
        if (!request.form().containsKey("credentialId") || !user.equals(request.form().get("username"))
                || !password.equals(request.form().get("password"))) {
            page(exchange, OK, form(open(id, opened.redirect(), opened.state()),
                    "<x-hinweis _type=\"error\">Ungültiger Benutzername oder Passwort.</x-hinweis>"));
            return;
        }
        pending.remove(id);
        if (otp) {
            page(exchange, OK, "<form id=\"kc-otp-login-form\" action=\"" + address() + AUTHENTICATE
                    + "\" method=\"post\"><x-eingabe _name=\"otp\"></x-eingabe></form>");
            return;
        }
        String identity = "identitaet-" + numbers.incrementAndGet();
        sso.put(identity, user);
        exchange.getResponseHeaders().add("Set-Cookie", SSO_COOKIE + "=" + identity + "; Path=" + REALM
                + "/; HttpOnly");
        back(exchange, opened.redirect(), opened.state(), user);
    }

    private void back(HttpExchange exchange, String redirect, String state, String who) throws IOException {
        String code = "einmalcode-" + numbers.incrementAndGet();
        codes.put(code, who);
        exchange.getResponseHeaders().add("Location", redirect + "?state=" + encode(state) + "&session_state=s-"
                + numbers.incrementAndGet() + "&code=" + code);
        exchange.sendResponseHeaders(FOUND, -1);
        exchange.close();
    }

    /** Die Anmeldeseite: ein gewöhnliches Formular, dessen Felder Web-Komponenten sind. */
    private String form(Pending opened, String notice) {
        String query = "?session_code=" + opened.sessionCode() + "&amp;execution=" + opened.execution()
                + "&amp;client_id=frachtbuch&amp;tab_id=" + opened.tab();
        String action = foreignAction != null ? foreignAction + AUTHENTICATE + query
                : (relativeAction ? "" : address()) + AUTHENTICATE + query;
        return "<form id=\"suche\" action=\"/suche\" method=\"get\"><input name=\"q\"></form>"
                + "<form id=\"kc-form-login\" action=\"" + action + "\" method=\"post\">" + notice
                + "<x-eingabe _name=\"username\" _label=\"Benutzername oder E-Mail\"></x-eingabe>"
                + "<x-kennwort _name=\"password\" _label=\"Passwort\"></x-kennwort>"
                + "<input type=\"hidden\" id=\"id-hidden-input\" name=\"credentialId\" />"
                + "<x-knopf _name=\"login\" _label=\"Anmelden\" _type=\"submit\"></x-knopf></form>";
    }

    private static void page(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = ("<!DOCTYPE html><html><head><title>Anmeldung</title></head><body>" + body + "</body></html>")
                .getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static Map<String, String> headers(HttpExchange exchange) {
        Map<String, String> headers = new LinkedHashMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(java.util.Locale.ROOT),
                String.join(", ", values)));
        return headers;
    }

    private static Map<String, String> pairs(String text, String separator) {
        Map<String, String> pairs = new LinkedHashMap<>();
        if (text == null || text.isEmpty()) {
            return pairs;
        }
        for (String part : new ArrayList<>(List.of(text.split(separator)))) {
            int eq = part.indexOf('=');
            String name = eq < 0 ? part : part.substring(0, eq);
            String value = eq < 0 ? "" : part.substring(eq + 1);
            pairs.put(URLDecoder.decode(name.strip(), StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return pairs;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }
}
