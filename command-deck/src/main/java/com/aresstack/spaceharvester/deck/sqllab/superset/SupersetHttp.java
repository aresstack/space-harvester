package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;

/**
 * Der HTTP-Client, den der erzeugte Superset-Client benutzt: reicht an den echten weiter, aber nur an den Server der
 * Verbindung und nur, was der Zugang erlaubt ({@link SupersetAccess}); ergänzt jede Anfrage um die Anmeldung und
 * legt ihr jede Antwort vor ({@link SupersetAuthentication.Session}). Eine abgelehnte Anfrage wird nicht gesendet.
 * Wiederholt wird nach erneuerter Anmeldung nur eine lesende Anfrage, nie das Ausführen von SQL.
 */
final class SupersetHttp extends HttpClient {

    private static final int FIRST_NON_SUCCESS = 300;
    private static final String READING_METHOD = "GET";
    private static final int NO_PORT = -1;

    private final HttpClient delegate;
    private final URI server;
    private final String basePath;
    private final SupersetAccess access;
    private final SupersetAuthentication.Session session;

    /**
     * @param server Basisadresse des Servers; nur dorthin gehen Anfragen, ihre Pfade werden relativ zu seinem Pfad
     *               geprüft
     */
    SupersetHttp(HttpClient delegate, URI server, SupersetAccess access, SupersetAuthentication.Session session) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.server = Objects.requireNonNull(server, "server");
        this.basePath = server.getRawPath() == null ? "" : server.getRawPath();
        this.access = Objects.requireNonNull(access, "access");
        this.session = Objects.requireNonNull(session, "session");
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        check(request);
        Judged<T> first = judged(request, delegate.send(authorized(request), handler));
        if (first.verdict() == SupersetAuthentication.Verdict.ACCEPTED) {
            return first.response();
        }
        discard(first.response());
        boolean renewed = session.renew();
        String what = request.method() + " " + request.uri().getRawPath();
        if (!renewed) {
            throw new SqlLabException(SqlLabException.Reason.LOGIN_REQUIRED,
                    "Die Anmeldung am Server fehlt oder ist abgelaufen (" + what + ", HTTP "
                            + first.response().statusCode() + ")");
        }
        if (!READING_METHOD.equals(request.method())) {
            throw new SqlLabException(SqlLabException.Reason.NOT_REPEATED,
                    "Die Anmeldung war abgelaufen und ist erneuert. Die Anfrage (" + what
                            + ") wurde nicht wiederholt; bitte noch einmal auslösen.");
        }
        Judged<T> second = judged(request, delegate.send(authorized(request), handler));
        if (second.verdict() == SupersetAuthentication.Verdict.ACCEPTED) {
            return second.response();
        }
        discard(second.response());
        throw new SqlLabException(SqlLabException.Reason.LOGIN_REQUIRED,
                "Die Anmeldung am Server fehlt oder ist abgelaufen (" + what + ", HTTP "
                        + second.response().statusCode() + ")");
    }

    /** Der erzeugte Client sendet nur über {@link #send}; dieser Weg führt über dieselben Prüfungen dorthin. */
    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                                                            HttpResponse.BodyHandler<T> handler) {
        CompletableFuture<HttpResponse<T>> answer = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                answer.complete(send(request, handler));
            } catch (IOException | RuntimeException e) {
                answer.completeExceptionally(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                answer.completeExceptionally(e);
            }
        });
        return answer;
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                                                            HttpResponse.BodyHandler<T> handler,
                                                            HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
        return sendAsync(request, handler);
    }

    /** Lehnt ab, was nicht an den Server der Verbindung geht oder was der Zugang nicht senden darf. */
    private void check(HttpRequest request) throws SqlLabException {
        URI target = request.uri();
        if (!sameOrigin(target)) {
            throw new SqlLabException(SqlLabException.Reason.NOT_ALLOWED, "Nicht gesendet: " + request.method()
                    + " an " + target.getScheme() + "://" + target.getAuthority()
                    + " geht nicht an den Server der Verbindung");
        }
        String path = target.getRawPath() == null ? "" : target.getRawPath();
        String relative = path.startsWith(basePath) ? path.substring(basePath.length()) : null;
        if (!access.allows(request.method(), relative)) {
            throw new SqlLabException(SqlLabException.Reason.NOT_ALLOWED, "Nicht gesendet: " + request.method() + " "
                    + path + " gehört nicht zum Zugang „" + access.purpose() + "“");
        }
    }

    private boolean sameOrigin(URI target) {
        return lower(server.getScheme()).equals(lower(target.getScheme()))
                && lower(server.getHost()).equals(lower(target.getHost()))
                && port(server) == port(target);
    }

    private static String lower(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT);
    }

    private static int port(URI uri) {
        if (uri.getPort() != NO_PORT) {
            return uri.getPort();
        }
        try {
            return uri.toURL().getDefaultPort();
        } catch (java.net.MalformedURLException | IllegalArgumentException e) {
            return NO_PORT;
        }
    }

    private HttpRequest authorized(HttpRequest request) throws IOException {
        HttpRequest.Builder copy = HttpRequest.newBuilder(request, (name, value) -> true);
        session.apply(copy, request.method(), request.uri());
        return copy.build();
    }

    private record Judged<T>(HttpResponse<T> response, SupersetAuthentication.Verdict verdict) {
    }

    /** Legt die Antwort der Sitzung vor; eine Antwort, die kein Erfolg ist, mit ihrem Text. */
    private <T> Judged<T> judged(HttpRequest request, HttpResponse<T> response) throws IOException {
        HttpResponse<T> readable = response;
        String errorBody = "";
        if (response.statusCode() >= FIRST_NON_SUCCESS) {
            if (response.body() instanceof InputStream stream) {
                byte[] bytes;
                try (stream) {
                    bytes = stream.readAllBytes();
                }
                errorBody = new String(bytes, StandardCharsets.UTF_8);
                // Der Aufrufer liest den Text noch einmal: gleiche Bytes, neuer Strom. T ist hier InputStream, denn
                // der Rumpf war einer.
                @SuppressWarnings("unchecked")
                T again = (T) new ByteArrayInputStream(bytes);
                readable = new Reread<>(response, again);
            } else if (response.body() instanceof String text) {
                errorBody = text;
            } else if (response.body() instanceof byte[] bytes) {
                errorBody = new String(bytes, StandardCharsets.UTF_8);
            }
        }
        SupersetAuthentication.Verdict verdict = session.judge(new SupersetAuthentication.Reply(request.method(),
                request.uri(), response.statusCode(), response.headers(), errorBody));
        return new Judged<>(readable, Objects.requireNonNull(verdict, "verdict"));
    }

    private static void discard(HttpResponse<?> response) throws IOException {
        if (response.body() instanceof Closeable body) {
            body.close();
        }
    }

    /** Eine Antwort mit ausgetauschtem Rumpf. */
    private record Reread<T>(HttpResponse<T> original, T body) implements HttpResponse<T> {

        @Override
        public int statusCode() {
            return original.statusCode();
        }

        @Override
        public HttpRequest request() {
            return original.request();
        }

        @Override
        public Optional<HttpResponse<T>> previousResponse() {
            return original.previousResponse();
        }

        @Override
        public HttpHeaders headers() {
            return original.headers();
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return original.sslSession();
        }

        @Override
        public URI uri() {
            return original.uri();
        }

        @Override
        public Version version() {
            return original.version();
        }
    }

    @Override
    public Optional<CookieHandler> cookieHandler() {
        return delegate.cookieHandler();
    }

    @Override
    public Optional<Duration> connectTimeout() {
        return delegate.connectTimeout();
    }

    @Override
    public Redirect followRedirects() {
        return delegate.followRedirects();
    }

    @Override
    public Optional<ProxySelector> proxy() {
        return delegate.proxy();
    }

    @Override
    public SSLContext sslContext() {
        return delegate.sslContext();
    }

    @Override
    public SSLParameters sslParameters() {
        return delegate.sslParameters();
    }

    @Override
    public Optional<Authenticator> authenticator() {
        return delegate.authenticator();
    }

    @Override
    public Version version() {
        return delegate.version();
    }

    @Override
    public Optional<Executor> executor() {
        return delegate.executor();
    }
}
