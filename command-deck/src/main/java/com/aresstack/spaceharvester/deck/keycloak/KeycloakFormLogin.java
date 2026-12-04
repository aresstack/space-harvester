package com.aresstack.spaceharvester.deck.keycloak;

import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.http.HttpTargets;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/**
 * Meldet an einer Anwendung an, die ihre Benutzer über Keycloak anmeldet, nativ über HTTP: kein Browser, keine
 * Browser-Engine, kein JavaScript. Der Weg ist der des Authorization Code Flow, wie ihn ein Browser geht:
 *
 * <ol>
 * <li>{@code GET} auf die Anmeldeadresse der Anwendung; sie leitet zu Keycloak weiter.</li>
 * <li>Keycloak antwortet mit seiner Anmeldeseite. Aus ihr wird genau ein Wert gelesen: die Zieladresse
 *     ({@code action}) des Formulars {@value #FORM}. Sie trägt Werte, die Keycloak je Anmeldeversuch neu vergibt
 *     und nur dort nennt.</li>
 * <li>{@code POST} von Benutzer und Kennwort an diese Adresse, genau einmal.</li>
 * <li>Keycloak leitet mit dem Code zur Anwendung zurück; deren Antwort beendet den Weg. Den Code tauscht die
 *     Anwendung selbst ein und legt ihre Sitzung an.</li>
 * </ol>
 *
 * <p>Weiterleitungen folgt die Klasse selbst, eine nach der anderen. Zugangsdaten gehen nur über HTTPS und nur an
 * den Server, der das Formular geliefert hat und zu dem die Anwendung weitergeleitet hat. Zeigt Keycloak das
 * Formular nach dem Absenden erneut, sind Benutzer oder Kennwort abgelehnt
 * ({@link KeycloakLoginRefusedException}); das Kennwort wird dann nicht noch einmal gesendet. Verlangt Keycloak
 * einen weiteren Schritt (etwa ein Einmalkennwort), endet die Anmeldung mit einer Meldung, die das sagt.
 *
 * <p>Cookies hält der {@code CookieHandler} des übergebenen HTTP-Clients (etwa
 * {@link com.aresstack.spaceharvester.deck.http.SessionCookies}); nach der Anmeldung liegt dort die Sitzung der
 * Anwendung. Protokolliert werden nur Methode, Rechner, Pfad, Namen der Parameter und der HTTP-Status, nie
 * Zugangsdaten, Codes oder Cookies.
 */
public final class KeycloakFormLogin {

    /** Das Anmeldeformular von Keycloak; die Kennung ist in jedem Thema dieselbe. */
    static final String FORM = "kc-form-login";
    /** Feldnamen des Formulars, fest in Keycloak. */
    static final String USER_FIELD = "username";
    static final String PASSWORD_FIELD = "password";
    static final String CREDENTIAL_FIELD = "credentialId";
    /**
     * So viele Anfragen darf eine Anmeldung brauchen. Ein Browser bricht eine Kette von Weiterleitungen ebenfalls ab;
     * der übliche Weg hat fünf.
     */
    static final int MAX_STEPS = 20;
    /** Die Kennung, mit der die Anmeldung auftritt; die Anwendung danach sollte dieselbe sehen. */
    public static final String USER_AGENT = "Mozilla/5.0 (compatible; SpaceHarvester-CommandDeck)";

    private static final String FORM_SELECTOR = "form#" + FORM;
    private static final String ACTION = "abs:action";
    private static final String ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.7";
    private static final String FORM_TYPE = "application/x-www-form-urlencoded";
    private static final String HTML = "html";
    private static final String SET_COOKIE = "Set-Cookie";
    private static final int OK = 200;
    private static final int[] REDIRECTS = {301, 302, 303, 307, 308};

    /** Liefert Benutzer und Kennwort, erst wenn Keycloak wirklich danach fragt. */
    @FunctionalInterface
    public interface Credentials {

        /**
         * @param identityService die Seite von Keycloak, die das Anmeldeformular zeigt
         * @return Benutzer und Kennwort; die Anmeldung schließt sie nach dem Senden
         */
        ServerCredentials read(URI identityService) throws IOException;
    }

    /**
     * Wie die Anmeldung endete.
     *
     * @param landed          die letzte Adresse: die Antwort der Anwendung
     * @param status          deren HTTP-Status
     * @param next            wohin diese Antwort weiterleitet (nach einer gelungenen Anmeldung etwa zur
     *                        Startseite der Anwendung, nach einer gescheiterten zu ihrer Anmeldeseite);
     *                        {@code null}, wenn sie nicht weiterleitet
     * @param credentialsSent ob Benutzer und Kennwort gesendet wurden; {@code false}, wenn die Anwendung oder
     *                        Keycloak schon eine Sitzung hatten oder die Anwendung gar nicht weiterleitet
     * @param identityService der Rechner von Keycloak, leer wenn die Anwendung nicht dorthin weitergeleitet hat
     * @param cookiesSet      die Namen der Cookies, die diese Antwort gesetzt hat, nie ihre Werte
     */
    public record Outcome(URI landed, int status, URI next, boolean credentialsSent, String identityService,
                          List<String> cookiesSet) {
    }

    /**
     * Wohin eine Seite der Anwendung führt, wenn man ihren Weiterleitungen folgt wie ein Browser.
     *
     * @param landed die Adresse der ersten Antwort, die nicht weiterleitet
     * @param status deren HTTP-Status
     * @param way    jede Anfrage des Wegs: Pfad (auf einem anderen Server mit Rechner) und HTTP-Status, nie Parameter
     * @param form   ob der Weg an einem Anmeldeformular von Keycloak endet (dort wird nichts gesendet)
     */
    public record Landing(URI landed, int status, List<String> way, boolean form) {
    }

    private record Response(URI uri, int status, String location, String contentType, byte[] body,
                            List<String> cookies) {

        boolean redirect() {
            return location != null && Arrays.stream(REDIRECTS).anyMatch(code -> code == status);
        }

        URI next() throws IOException {
            try {
                return uri.resolve(location.trim().replace(" ", "%20"));
            } catch (IllegalArgumentException invalid) {
                throw new KeycloakLoginException("Der Server " + uri.getHost()
                        + " leitet an eine unlesbare Adresse weiter");
            }
        }

        boolean html() {
            return contentType.toLowerCase(Locale.ROOT).contains(HTML);
        }
    }

    private final HttpClient client;
    private final Duration timeout;
    private final Consumer<String> trace;

    /**
     * @param client  HTTP-Client mit {@code CookieHandler}, der Weiterleitungen nicht selbst folgt
     * @param timeout so lange darf jede einzelne Antwort dauern; {@code null} für keine Frist
     * @param trace   nimmt je Anfrage eine Zeile ohne Werte (für das Protokoll)
     */
    public KeycloakFormLogin(HttpClient client, Duration timeout, Consumer<String> trace) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = timeout;
        this.trace = trace == null ? line -> { } : trace;
        if (client.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("Der HTTP-Client darf Weiterleitungen nicht selbst folgen");
        }
        if (client.cookieHandler().isEmpty()) {
            throw new IllegalArgumentException("Der HTTP-Client braucht einen CookieHandler");
        }
    }

    /**
     * Geht den Anmeldeweg.
     *
     * @param entry       die Anmeldeadresse der Anwendung, die zu Keycloak weiterleitet
     * @param credentials Benutzer und Kennwort; nur gefragt, wenn Keycloak das Formular zeigt
     * @throws KeycloakLoginRefusedException wenn Keycloak Benutzer oder Kennwort ablehnt
     * @throws KeycloakLoginException        wenn der Weg anders endet als bei einer Anmeldung über Keycloak
     * @throws KeycloakTransportException    wenn ein Server nicht erreichbar ist oder nicht rechtzeitig antwortet
     */
    public Outcome signIn(URI entry, Credentials credentials) throws IOException {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(credentials, "credentials");
        if (!web(entry)) {
            throw new IllegalArgumentException("Die Anmeldeadresse ist keine Webadresse");
        }
        String home = origin(entry);
        List<String> way = new ArrayList<>();
        URI target = entry;
        byte[] form = null;
        boolean sent = false;
        // Ob der Weg die Anwendung verlassen hat: Dann beendet ihn ihre nächste Antwort.
        boolean left = false;
        String identityService = "";
        for (int step = 0; step < MAX_STEPS; step++) {
            Response response;
            try {
                response = send(target, form);
            } finally {
                if (form != null) {
                    Arrays.fill(form, (byte) 0);
                    form = null;
                }
            }
            way.add(host(target) + path(target) + " → HTTP " + response.status());
            boolean atHome = origin(target).equals(home);
            left |= !atHome;
            if (atHome && left) {
                // Die Antwort der Anwendung auf die Rückkehr von Keycloak: Sie hat den Code und legt ihre Sitzung an.
                return new Outcome(target, response.status(), response.redirect() ? response.next() : null, sent,
                        identityService, response.cookies());
            }
            if (response.redirect()) {
                URI next = response.next();
                if (!web(next)) {
                    throw new KeycloakLoginException("Der Server " + host(target) + " leitet an eine Adresse weiter, die keine "
                            + "Webadresse ist" + way(way));
                }
                if (!origin(next).equals(home) && identityService.isEmpty()) {
                    identityService = host(next);
                }
                target = next;
                continue;
            }
            Element login = response.status() == OK && response.html()
                    ? Jsoup.parse(new String(response.body(), StandardCharsets.UTF_8), target.toString())
                    .selectFirst(FORM_SELECTOR) : null;
            if (login == null) {
                if (atHome) {
                    // Die Anwendung antwortet selbst: Sie leitet nicht (mehr) zu Keycloak weiter.
                    return new Outcome(target, response.status(), null, sent, identityService, response.cookies());
                }
                throw new KeycloakLoginException(sent
                        ? "Der Anmeldedienst " + host(target) + " verlangt nach Benutzer und Kennwort einen weiteren "
                        + "Schritt (etwa ein Einmalkennwort oder eine Bestätigung), den die App nicht kennt" + way(way)
                        : "Der Anmeldedienst " + host(target) + " zeigt kein Anmeldeformular von Keycloak (HTTP "
                        + response.status() + ")" + way(way));
            }
            if (sent) {
                throw new KeycloakLoginRefusedException("Der Anmeldedienst " + host(target)
                        + " zeigt das Anmeldeformular erneut: Benutzer oder Kennwort abgelehnt");
            }
            URI action = action(login, target, way);
            trace.accept("Anmeldeformular von " + host(target) + ", Ziel " + HttpTargets.safe(action));
            form = encode(credentials, target);
            sent = true;
            if (identityService.isEmpty()) {
                identityService = host(target);
            }
            target = action;
        }
        throw new KeycloakLoginException("Die Anmeldung endet nicht: nach " + MAX_STEPS + " Anfragen noch immer eine "
                + "Weiterleitung" + way(way));
    }

    /**
     * Folgt den Weiterleitungen einer Seite der Anwendung, wie ein Browser es nach der Rückkehr von Keycloak tut,
     * bis eine Antwort nicht mehr weiterleitet. Gesendet werden nur {@code GET}-Anfragen, nie Zugangsdaten: Führt
     * der Weg zu einem Anmeldeformular von Keycloak, endet er dort. Gilt die Anmeldung bei Keycloak noch, leitet es
     * ohne Formular zur Anwendung zurück, und der Weg geht dort weiter.
     *
     * @param page eine Seite der Anwendung, etwa die, zu der sie nach der Rückkehr weiterleitet
     */
    public Landing follow(URI page) throws IOException {
        Objects.requireNonNull(page, "page");
        if (!web(page)) {
            throw new IllegalArgumentException("Die Adresse ist keine Webadresse");
        }
        String home = origin(page);
        List<String> way = new ArrayList<>();
        URI target = page;
        for (int step = 0; step < MAX_STEPS; step++) {
            Response response = send(target, null);
            way.add((origin(target).equals(home) ? "" : host(target)) + (path(target).isEmpty() ? "/" : path(target))
                    + " → HTTP " + response.status());
            if (!response.redirect() || !web(response.next())) {
                boolean form = response.status() == OK && response.html()
                        && Jsoup.parse(new String(response.body(), StandardCharsets.UTF_8), target.toString())
                        .selectFirst(FORM_SELECTOR) != null;
                return new Landing(target, response.status(), List.copyOf(way), form);
            }
            target = response.next();
        }
        throw new KeycloakLoginException("Die Seite der Anwendung endet nicht: nach " + MAX_STEPS
                + " Anfragen noch immer eine Weiterleitung" + way(way));
    }

    /** Die Zieladresse des Formulars: nur derselbe Server wie die Seite, und nur über eine sichere Verbindung. */
    private static URI action(Element login, URI page, List<String> way) throws IOException {
        String text = login.attr(ACTION).trim();
        URI action;
        try {
            action = text.isEmpty() ? page : URI.create(text.replace(" ", "%20"));
        } catch (IllegalArgumentException invalid) {
            throw new KeycloakLoginException("Das Anmeldeformular von " + host(page) + " nennt eine unlesbare Zieladresse"
                    + way(way));
        }
        if (!origin(action).equals(origin(page))) {
            throw new KeycloakLoginException("Das Anmeldeformular von " + host(page) + " zielt auf einen anderen Server ("
                    + host(action) + "); Benutzer und Kennwort wurden nicht gesendet");
        }
        if (!HttpTargets.secure(action)) {
            throw new KeycloakLoginException("Das Anmeldeformular von " + host(page) + " zielt auf eine unverschlüsselte "
                    + "Adresse; Benutzer und Kennwort wurden nicht gesendet");
        }
        return action;
    }

    private static byte[] encode(Credentials credentials, URI page) throws IOException {
        try (ServerCredentials read = Objects.requireNonNull(credentials.read(page), "credentials")) {
            if (read.user().isEmpty()) {
                throw new KeycloakLoginException("Der Zugang „" + read.account().entry() + "“ nennt keinen Benutzer");
            }
            char[] password = read.copyPassword();
            try {
                return (USER_FIELD + '=' + URLEncoder.encode(read.user(), StandardCharsets.UTF_8)
                        + '&' + PASSWORD_FIELD + '=' + URLEncoder.encode(new String(password), StandardCharsets.UTF_8)
                        + '&' + CREDENTIAL_FIELD + '=').getBytes(StandardCharsets.UTF_8);
            } finally {
                Arrays.fill(password, '\0');
            }
        }
    }

    /** Sendet genau eine Anfrage: {@code POST} mit dem Formular, sonst {@code GET}. */
    private Response send(URI target, byte[] form) throws IOException {
        HttpRequest.Builder request = HttpRequest.newBuilder(target)
                .header("User-Agent", USER_AGENT).header("Accept", ACCEPT);
        if (timeout != null) {
            request.timeout(timeout);
        }
        if (form == null) {
            request.GET();
        } else {
            request.header("Content-Type", FORM_TYPE).POST(HttpRequest.BodyPublishers.ofByteArray(form));
        }
        HttpResponse<byte[]> response;
        try {
            response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            InterruptedIOException interrupted = new InterruptedIOException("Anmeldung abgebrochen");
            interrupted.initCause(stopped);
            throw interrupted;
        } catch (UncheckedIOException noRoute) {
            // Die Proxy-Regel der App meldet „kein Netzweg“ so (nie still direkt verbinden).
            throw new KeycloakTransportException(host(target), noRoute.getCause());
        } catch (IOException failed) {
            throw new KeycloakTransportException(host(target), failed);
        }
        Response result = new Response(target, response.statusCode(),
                response.headers().firstValue("Location").orElse(null),
                response.headers().firstValue("Content-Type").orElse(""),
                response.body() == null ? new byte[0] : response.body(),
                cookieNames(response.headers().allValues(SET_COOKIE)));
        trace.accept((form == null ? "GET " : "POST ") + HttpTargets.safe(target) + " → HTTP " + result.status()
                + (result.redirect() ? " | weiter zu " + HttpTargets.safe(result.next()) : "")
                + (result.cookies().isEmpty() ? "" : " | setzt Cookies: " + String.join(", ", result.cookies())));
        return result;
    }

    /** Die Namen der gesetzten Cookies, nie ihre Werte oder Attribute. */
    private static List<String> cookieNames(List<String> setCookieHeaders) {
        List<String> names = new ArrayList<>();
        for (String header : setCookieHeaders) {
            int eq = header.indexOf('=');
            String name = eq < 0 ? "" : header.substring(0, eq).trim();
            if (!name.isEmpty() && !names.contains(name)) {
                names.add(name);
            }
        }
        return List.copyOf(names);
    }

    private static boolean web(URI uri) {
        return uri.getHost() != null
                && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
    }

    /** Schema, Rechner und Port: Was darin gleich ist, ist derselbe Server. */
    private static String origin(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort() > 0 ? uri.getPort() : "http".equals(scheme) ? 80 : 443;
        return scheme + "://" + host(uri).toLowerCase(Locale.ROOT) + ":" + port;
    }

    private static String host(URI uri) {
        return uri == null || uri.getHost() == null ? "?" : uri.getHost();
    }

    private static String path(URI uri) {
        return uri.getRawPath() == null ? "" : uri.getRawPath();
    }

    /** Der bisherige Weg für eine Fehlermeldung: Rechner, Pfad und Status, nie Parameter. */
    private static String way(List<String> way) {
        return ". Weg: " + String.join(", ", way);
    }
}
