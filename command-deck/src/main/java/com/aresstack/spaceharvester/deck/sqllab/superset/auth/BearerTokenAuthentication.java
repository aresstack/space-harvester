package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetAuthentication;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Anmeldung am Superset-Server mit einem Bearer-Token ({@code Authorization: Bearer <token>}), nativ über den
 * HTTP-Client der Verbindung und den erzeugten Superset-Client, ohne Browser. Das erste Verfahren dafür ist der
 * persönliche API-Schlüssel von Apache Superset (dort einzuschalten mit {@code FAB_API_KEY_ENABLED}; in der
 * OpenAPI-Spezifikation das Sicherheitsschema {@code api_key}): Der Server führt jede Anfrage mit den Rechten des
 * Benutzers aus, der den Schlüssel angelegt hat.
 *
 * <p>Woher das Token kommt, sagt allein die {@link BearerTokenSource}; diese Klasse hält es nur im Arbeitsspeicher,
 * solange die Verbindung besteht. {@link #open} prüft die Verbindung mit einem geschützten lesenden Aufruf
 * ({@code GET /api/v1/me/}), bevor es eine Sitzung herausgibt. Für schreibende Anfragen holt die Sitzung das
 * CSRF-Token des Servers und hält dessen Sitzungs-Cookie in einem eigenen Speicher, der nur den Server der Verbindung
 * kennt ({@link ServerCookies}).
 */
public final class BearerTokenAuthentication implements SupersetAuthentication {

    private final BearerTokenSource source;

    public BearerTokenAuthentication(BearerTokenSource source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    /** Jede Verbindung bekommt ihren eigenen Cookie-Speicher. */
    @Override
    public void configure(HttpClient.Builder client) {
        client.cookieHandler(new ServerCookies());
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
        ServerCookies cookies = client.cookieHandler()
                .filter(ServerCookies.class::isInstance).map(ServerCookies.class::cast)
                .orElseThrow(() -> new IllegalStateException(
                        "Der HTTP-Client der Verbindung wurde nicht über configure() eingestellt"));
        cookies.bind(server);
        step.accept("Lese das Token für " + server.getHost());
        BearerTokenSource bound = source.forConnection(server);
        BearerSecret token = BearerSession.read(bound, server);
        BearerSession session = new BearerSession(client, server, bound, token, cookies);
        try {
            step.accept("Prüfe die Anmeldung am Server");
            String user = session.verify();
            bound.accepted(server);
            step.accept(user.isEmpty() ? "Angemeldet" : "Angemeldet als " + user);
            return session;
        } catch (IOException | RuntimeException failed) {
            session.close();
            throw failed;
        }
    }
}
