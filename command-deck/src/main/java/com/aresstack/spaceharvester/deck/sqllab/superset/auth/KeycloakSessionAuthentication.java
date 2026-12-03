package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.http.SessionCookies;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetAuthentication;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Anmeldung an einem Superset-Server, der seine Benutzer über Keycloak anmeldet (OAuth-Anbieter in Superset), mit
 * Benutzer und Kennwort, nativ über HTTP und ohne Browser. Den Anmeldeweg geht der wiederverwendbare
 * {@link com.aresstack.spaceharvester.deck.keycloak.KeycloakFormLogin}; diese Klasse kennt nur, was Superset daran
 * eigen ist: die Anmeldeadresse {@code /login/<Anbieter>}, die Prüfung der Sitzung an einem geschützten Endpunkt der
 * REST-API ({@code GET /api/v1/me/}) und das CSRF-Token für schreibende Anfragen.
 *
 * <p>Das Ergebnis ist die Sitzung, die auch ein Browser hätte: das Sitzungs-Cookie von Superset, nur im
 * Arbeitsspeicher der Verbindung. Alle fachlichen Zugriffe gehen danach über die REST-API und den erzeugten Client.
 * Woher Benutzer und Kennwort kommen, sagt allein die {@link LoginCredentialsSource}.
 */
public final class KeycloakSessionAuthentication implements SupersetAuthentication {

    /** Wie der OAuth-Anbieter in der Konfiguration von Superset üblicherweise heißt, wenn er Keycloak ist. */
    public static final String DEFAULT_PROVIDER = "keycloak";
    /** Unter dieser Adresse leitet Superset zum Anmeldedienst eines OAuth-Anbieters weiter. */
    private static final String LOGIN_PATH = "/login/";

    private final LoginCredentialsSource source;
    private final String provider;
    private final Consumer<String> trace;

    /**
     * @param trace nimmt je Anfrage der Anmeldung eine Zeile ohne Werte (für das Protokoll)
     */
    public KeycloakSessionAuthentication(LoginCredentialsSource source, Consumer<String> trace) {
        this(source, DEFAULT_PROVIDER, trace);
    }

    /**
     * @param provider Name des OAuth-Anbieters in der Konfiguration von Superset ({@code OAUTH_PROVIDERS})
     */
    public KeycloakSessionAuthentication(LoginCredentialsSource source, String provider, Consumer<String> trace) {
        this.source = Objects.requireNonNull(source, "source");
        this.provider = Objects.requireNonNull(provider, "provider").strip();
        this.trace = trace == null ? line -> { } : trace;
        if (this.provider.isEmpty() || !this.provider.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("Name des OAuth-Anbieters fehlt oder ist kein einfacher Name");
        }
    }

    /** Jede Verbindung bekommt ihren eigenen Cookie-Speicher, für Superset und den Anmeldedienst. */
    @Override
    public void configure(HttpClient.Builder client) {
        client.cookieHandler(new SessionCookies());
    }

    @Override
    public Session open(HttpClient client, URI server) throws IOException {
        return open(client, server, step -> { });
    }

    @Override
    public Session open(HttpClient client, URI server, Consumer<String> step) throws IOException {
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(step, "step");
        SessionCookies cookies = client.cookieHandler()
                .filter(SessionCookies.class::isInstance).map(SessionCookies.class::cast)
                .orElseThrow(() -> new IllegalStateException(
                        "Der HTTP-Client der Verbindung wurde nicht über configure() eingestellt"));
        URI entry = URI.create(server.toString().replaceAll("/+$", "") + LOGIN_PATH + provider);
        KeycloakSession session = new KeycloakSession(client, server, entry, source.forConnection(server), cookies,
                trace);
        try {
            String user = session.signIn(step);
            step.accept(user.isEmpty() ? "Angemeldet" : "Angemeldet als " + user);
            return session;
        } catch (IOException | RuntimeException failed) {
            session.close();
            throw failed;
        }
    }
}
