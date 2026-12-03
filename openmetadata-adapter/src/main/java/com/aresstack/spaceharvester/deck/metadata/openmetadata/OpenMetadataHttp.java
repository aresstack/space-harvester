package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.openmetadata.sdk.exceptions.ApiException;
import org.openmetadata.sdk.exceptions.AuthenticationException;
import org.openmetadata.sdk.exceptions.ConflictException;
import org.openmetadata.sdk.exceptions.ForbiddenException;
import org.openmetadata.sdk.exceptions.InvalidRequestException;
import org.openmetadata.sdk.exceptions.OpenMetadataException;
import org.openmetadata.sdk.exceptions.RateLimitException;
import org.openmetadata.sdk.network.HttpClient;
import org.openmetadata.sdk.network.HttpMethod;
import org.openmetadata.sdk.network.RequestOptions;

/**
 * Die HTTP-Schicht, über die das SDK spricht: {@code java.net.http} mit dem Netzweg der App (Proxy, TLS-Vertrauen)
 * statt des OkHttp-Clients, den das SDK sonst selbst baut. Die Fehler meldet sie mit denselben Ausnahmen wie der
 * Client des SDK, damit sich dessen Dienste unverändert verhalten.
 *
 * <p>Drei Sperren, unabhängig davon, was ein Aufrufer verlangt:
 * <ul>
 *   <li>Nur {@code GET} verlässt das Programm. Jede andere Methode endet mit {@link ReadOnlyRefusal}, ohne Anfrage.</li>
 *   <li>Nur der eigene Server: Pfade sind relativ zu {@code <server>/api}, Weiterleitungen folgt sie nicht.</li>
 *   <li>HTTP 401: einmal {@link OpenMetadataAuthentication.Credentials#renew()}, dann dieselbe Anfrage noch einmal
 *       (gefahrlos, sie liest nur).</li>
 * </ul>
 */
final class OpenMetadataHttp implements HttpClient {

    /** Pfad der REST-API unter der Adresse, die der Nutzer eingibt. */
    static final String API = "/api";
    private static final int OK_FIRST = 200;
    private static final int OK_LAST = 299;
    private static final int REDIRECT_FIRST = 300;
    private static final int REDIRECT_LAST = 399;
    private static final int BAD_REQUEST = 400;
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;
    private static final int CONFLICT = 409;
    private static final int TOO_MANY = 429;
    private static final long NO_RETRY_AFTER = -1;
    private static final String JSON = "application/json";

    private final java.net.http.HttpClient http;
    private final URI api;
    private final Supplier<Duration> timeout;
    private final OpenMetadataAuthentication.Credentials credentials;
    private final ObjectMapper json =
            new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /**
     * @param server Adresse des Servers ohne {@code /api}, wie der Nutzer sie eingibt
     */
    OpenMetadataHttp(java.net.http.HttpClient http, URI server, Supplier<Duration> timeout,
                     OpenMetadataAuthentication.Credentials credentials) {
        this.http = Objects.requireNonNull(http, "http");
        this.api = URI.create(strip(server.toString()) + API);
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.credentials = Objects.requireNonNull(credentials, "credentials");
    }

    ObjectMapper json() {
        return json;
    }

    @Override
    public <T> T execute(HttpMethod method, String path, Object requestBody, Class<T> responseClass) {
        return execute(method, path, requestBody, responseClass, null);
    }

    @Override
    public <T> T execute(HttpMethod method, String path, Object requestBody, Class<T> responseClass,
                         RequestOptions options) {
        String body = executeForString(method, path, requestBody, options);
        if (responseClass == Void.class || responseClass == void.class || body == null || body.isEmpty()) {
            return null;
        }
        try {
            return json.readValue(body, responseClass);
        } catch (IOException e) {
            throw new OpenMetadataException("Antwort nicht lesbar: " + e.getMessage(), e);
        }
    }

    @Override
    public <T> CompletableFuture<T> executeAsync(HttpMethod method, String path, Object requestBody,
                                                 Class<T> responseClass) {
        return executeAsync(method, path, requestBody, responseClass, null);
    }

    @Override
    public <T> CompletableFuture<T> executeAsync(HttpMethod method, String path, Object requestBody,
                                                 Class<T> responseClass, RequestOptions options) {
        // Der Adapter ruft nur blockierend auf, und zwar schon im Hintergrund; ein zweiter Thread bringt nichts.
        try {
            return CompletableFuture.completedFuture(execute(method, path, requestBody, responseClass, options));
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    @Override
    public String executeForString(HttpMethod method, String path, Object requestBody) {
        return executeForString(method, path, requestBody, null);
    }

    @Override
    public String executeForString(HttpMethod method, String path, Object requestBody, RequestOptions options) {
        if (method != HttpMethod.GET) {
            throw new ReadOnlyRefusal(method.name() + " " + path);
        }
        HttpRequest request = request(path, options);
        try {
            HttpResponse<String> response = send(request);
            if (response.statusCode() == UNAUTHORIZED && credentials.renew()) {
                response = send(request(path, options));
            }
            return answer(response);
        } catch (InterruptedIOException e) {
            Thread.currentThread().interrupt();
            throw new OpenMetadataException("Abgebrochen", e);
        } catch (IOException e) {
            throw new OpenMetadataException("Server nicht erreichbar: " + describe(e), e);
        }
    }

    @Override
    public CompletableFuture<String> executeForStringAsync(HttpMethod method, String path, Object requestBody) {
        return executeForStringAsync(method, path, requestBody, null);
    }

    @Override
    public CompletableFuture<String> executeForStringAsync(HttpMethod method, String path, Object requestBody,
                                                           RequestOptions options) {
        try {
            return CompletableFuture.completedFuture(executeForString(method, path, requestBody, options));
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** Die Adresse einer Anfrage: {@code <server>/api} + Pfad + Abfrageparameter. */
    URI address(String path, RequestOptions options) {
        if (path == null || !path.startsWith("/") || path.startsWith("//") || path.contains("/../")) {
            // Nie eine fremde Adresse: Das SDK nennt nur Pfade unter /api.
            throw new ReadOnlyRefusal("Pfad " + path);
        }
        StringJoiner query = new StringJoiner("&");
        Map<String, String> params = options == null ? null : options.getQueryParams();
        if (params != null) {
            params.forEach((name, value) -> {
                if (value != null) {
                    query.add(encode(name) + "=" + encode(value));
                }
            });
        }
        return URI.create(api + path + (query.length() == 0 ? "" : "?" + query));
    }

    private HttpRequest request(String path, RequestOptions options) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(address(path, options)).GET()
                .timeout(timeout.get()).header("Accept", JSON);
        Map<String, String> headers = options == null ? null : options.getHeaders();
        if (headers != null) {
            headers.forEach(builder::setHeader);
        }
        credentials.apply(builder);
        return builder.build();
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Abgebrochen");
        }
    }

    /** Der Text einer erfolgreichen Antwort; sonst dieselbe Ausnahme, die der Client des SDK wirft. */
    private String answer(HttpResponse<String> response) {
        int status = response.statusCode();
        String body = response.body();
        if (status >= OK_FIRST && status <= OK_LAST) {
            return body;
        }
        if (status >= REDIRECT_FIRST && status <= REDIRECT_LAST) {
            // Nur den Rechner nennen: Eine Weiterleitungsadresse kann Sitzungskennungen enthalten.
            String target = response.headers().firstValue("Location").map(OpenMetadataHttp::host).orElse("");
            throw new ApiException("Der Server antwortet mit einer Weiterleitung (HTTP " + status
                    + (target.isEmpty() ? "" : " nach " + target) + ") statt mit Daten der REST-API", status);
        }
        String message = message(body).orElse("HTTP " + status);
        switch (status) {
            case BAD_REQUEST -> throw new InvalidRequestException(message, (String) null, body);
            case UNAUTHORIZED -> throw new AuthenticationException(message);
            case FORBIDDEN -> throw new ForbiddenException(message, body);
            case CONFLICT -> throw new ConflictException(message);
            case TOO_MANY -> throw new RateLimitException(message, retryAfter(response));
            default -> throw new ApiException(message, status, body);
        }
    }

    /** Die Meldung aus der Fehlerantwort von OpenMetadata ({@code {"code":…,"message":…}}). */
    private java.util.Optional<String> message(String body) {
        if (body == null || body.isBlank()) {
            return java.util.Optional.empty();
        }
        try {
            JsonNode node = json.readTree(body);
            JsonNode message = node == null ? null : node.get("message");
            return message != null && message.isTextual() && !message.asText().isBlank()
                    ? java.util.Optional.of(message.asText().strip()) : java.util.Optional.empty();
        } catch (IOException e) {
            // Keine JSON-Antwort (etwa eine HTML-Seite eines vorgeschalteten Servers): nur der Status zählt.
            return java.util.Optional.empty();
        }
    }

    private static long retryAfter(HttpResponse<String> response) {
        try {
            return response.headers().firstValue("Retry-After").map(Long::parseLong).orElse(NO_RETRY_AFTER);
        } catch (NumberFormatException e) {
            return NO_RETRY_AFTER;
        }
    }

    private static String host(String location) {
        try {
            String host = URI.create(location).getHost();
            return host == null ? "" : host;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static String describe(IOException e) {
        return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String strip(String server) {
        String trimmed = server;
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    /** Ein Aufruf, den die HTTP-Schicht nicht hinauslässt: keine lesende Anfrage an den eigenen Server. */
    static final class ReadOnlyRefusal extends OpenMetadataException {

        ReadOnlyRefusal(String what) {
            super("Nicht gesendet: Der Bereich OpenMetadata liest nur (" + what + ")");
        }
    }
}
