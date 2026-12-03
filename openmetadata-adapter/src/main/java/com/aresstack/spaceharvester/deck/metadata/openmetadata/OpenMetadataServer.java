package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.metadata.MetadataConnection;
import com.aresstack.spaceharvester.deck.metadata.MetadataException;
import com.aresstack.spaceharvester.deck.metadata.MetadataLogin;
import com.aresstack.spaceharvester.deck.metadata.MetadataProfile;
import com.aresstack.spaceharvester.deck.metadata.MetadataServer;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.openmetadata.schema.api.OpenMetadataServerVersion;
import org.openmetadata.sdk.network.HttpMethod;

/**
 * Der Port {@link MetadataServer} für OpenMetadata: baut den HTTP-Client aus dem Netzweg der App, meldet mit dem
 * gewählten Verfahren an und prüft die Verbindung mit {@code GET /api/v1/system/version}.
 */
public final class OpenMetadataServer implements MetadataServer {

    /** Vorgabe für Verbindungsaufbau und Antwort, wenn die App nichts anderes einstellt. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    /** Versionsabfrage des Servers (dokumentiert in der REST-API von OpenMetadata). */
    static final String VERSION_PATH = "/v1/system/version";

    private final HttpClientFactory network;
    private final Supplier<Duration> timeout;
    private final List<OpenMetadataLogin> logins;

    /**
     * @param network Netzweg der App (Proxy, TLS-Vertrauen)
     * @param timeout Zeitlimit für Verbindungsaufbau und jede Antwort, bei jedem Verbinden neu gelesen
     * @param logins  die Anmeldeverfahren; das erste ist die Vorgabe
     */
    public OpenMetadataServer(HttpClientFactory network, Supplier<Duration> timeout, List<OpenMetadataLogin> logins) {
        this.network = Objects.requireNonNull(network, "network");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (logins == null || logins.isEmpty()) {
            throw new IllegalArgumentException("Mindestens ein Anmeldeverfahren");
        }
        this.logins = List.copyOf(logins);
    }

    @Override
    public List<MetadataLogin> logins() {
        return logins.stream().map(OpenMetadataLogin::port).toList();
    }

    @Override
    public MetadataConnection connect(MetadataProfile profile, Consumer<String> step) throws IOException {
        OpenMetadataLogin login = logins.stream().filter(candidate -> candidate.id().equals(profile.login()))
                .findFirst().orElse(logins.get(0));
        HttpClient.Builder builder = network.builder().connectTimeout(timeout.get())
                .followRedirects(HttpClient.Redirect.NEVER);
        login.authentication().configure(builder);
        HttpClient client = builder.build();
        try {
            step.accept("Anmelden: " + login.label());
            OpenMetadataAuthentication.Credentials credentials =
                    login.authentication().open(client, profile.server(), step);
            OpenMetadataHttp http = new OpenMetadataHttp(client, profile.server(), timeout, credentials);
            step.accept("Version des Servers lesen");
            OpenMetadataServerVersion version;
            try {
                version = http.execute(HttpMethod.GET, VERSION_PATH, null, OpenMetadataServerVersion.class);
            } catch (RuntimeException e) {
                throw OpenMetadataErrors.of(e);
            }
            return new OpenMetadataConnection(profile.label(), version == null ? "" : version.getVersion(),
                    new OpenMetadataCatalog(http), client);
        } catch (MetadataException | RuntimeException e) {
            client.shutdownNow();
            throw e;
        } catch (IOException e) {
            client.shutdownNow();
            throw new MetadataException(MetadataException.Reason.UNREACHABLE, e.getMessage(), e);
        }
    }
}
