package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabLogin;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabProfile;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabServer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Adapter von SQL Lab zu Apache Superset über dessen REST-API, mit dem erzeugten Client aus
 * {@code :superset-api-client}. Proxy und TLS-Vertrauen kommen aus {@link HttpClientFactory}, also aus der App; die
 * Anmeldung aus den angebotenen Verfahren ({@link SupersetLogin}); welches gilt, nennt das Profil.
 */
public final class SupersetSqlLabServer implements SqlLabServer {

    /** Vorgabe, wie lange SQL Lab auf Verbindung und Antwort des Servers wartet. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(120);

    private final HttpClientFactory clients;
    private final Supplier<Duration> timeout;
    private final List<SupersetLogin> logins;
    private final SupersetExecutor.Pause pause;

    /**
     * @param timeout so lange wartet der Adapter auf Verbindung und Antwort; eine Abfrage, die der Server sofort
     *                ausführt, darf so lange laufen. Bei jeder Verbindung neu gelesen
     * @param logins  die angebotenen Anmeldeverfahren, das erste ist die Vorgabe; mindestens eines, etwa
     *                {@link SupersetLogin#none()}
     */
    public SupersetSqlLabServer(HttpClientFactory clients, Supplier<Duration> timeout, List<SupersetLogin> logins) {
        this(clients, timeout, logins, time -> Thread.sleep(time.toMillis()));
    }

    SupersetSqlLabServer(HttpClientFactory clients, Supplier<Duration> timeout, List<SupersetLogin> logins,
                         SupersetExecutor.Pause pause) {
        this.clients = Objects.requireNonNull(clients, "clients");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.logins = List.copyOf(logins);
        this.pause = Objects.requireNonNull(pause, "pause");
        if (this.logins.isEmpty()) {
            throw new IllegalArgumentException("Mindestens ein Anmeldeverfahren angeben");
        }
        if (this.logins.stream().map(SupersetLogin::id).distinct().count() != this.logins.size()) {
            throw new IllegalArgumentException("Jede Kennung eines Anmeldeverfahrens darf nur einmal vorkommen");
        }
    }

    @Override
    public List<SqlLabLogin> logins() {
        return logins.stream().map(SupersetLogin::name).toList();
    }

    /** Das Verfahren, das das Profil nennt; ohne Angabe das erste. */
    private SupersetAuthentication authentication(SqlLabProfile profile) throws SqlLabException {
        if (profile.login().isEmpty()) {
            return logins.get(0).authentication();
        }
        return logins.stream().filter(login -> login.id().equals(profile.login())).findFirst()
                .orElseThrow(() -> new SqlLabException(SqlLabException.Reason.LOGIN_REQUIRED,
                        "Das Anmeldeverfahren „" + profile.login() + "“ gibt es nicht (mehr)"))
                .authentication();
    }

    @Override
    public SqlLabConnection connect(SqlLabProfile profile, Consumer<String> step) throws IOException {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(step, "step");
        SupersetAuthentication authentication = authentication(profile);
        Duration wait = timeout.get();
        HttpClient.Builder builder = clients.builder()
                // Eine Weiterleitung führt bei Superset zur Anmeldeseite; ihr zu folgen, hülfe nicht.
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(wait);
        authentication.configure(builder);
        HttpClient client = builder.build();
        SupersetAuthentication.Session session;
        try {
            session = authentication.open(client, profile.server(), step);
        } catch (IOException | RuntimeException e) {
            client.shutdownNow();
            throw e instanceof SqlLabException known ? known : new SqlLabException(
                    SqlLabException.Reason.LOGIN_REQUIRED, "Anmeldung gescheitert: " + e.getMessage(), e);
        }
        // Die Anmeldung kann die Adresse der Anwendung vom Server erfahren haben (eingetippt war eine Seite).
        URI server = session.server(profile.server());
        SupersetCatalog catalog = new SupersetCatalog(new SupersetApiClient(
                new SupersetHttp(client, server, SupersetAccess.METADATA, session), server, wait));
        SupersetExecutor executor = new SupersetExecutor(new SupersetApiClient(
                new SupersetHttp(client, server, SupersetAccess.EXECUTION, session), server, wait),
                pause);
        return new SupersetConnection(profile.label(), client, session, catalog, executor);
    }
}
