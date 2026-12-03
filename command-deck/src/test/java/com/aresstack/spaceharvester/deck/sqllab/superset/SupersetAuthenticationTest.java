package com.aresstack.spaceharvester.deck.sqllab.superset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlResult;
import com.aresstack.spaceharvester.deck.sqllab.SqlRun;
import com.fasterxml.jackson.jr.ob.JSON;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Der Erweiterungspunkt für die Anmeldung trägt die Verfahren, die Superset kennt. Die Verfahren hier gibt es nur im
 * Test: ein Bearer-Token mit Erneuerung und eine Cookie-Sitzung mit CSRF-Token, deren Ablauf an einer Weiterleitung
 * zur Anmeldeseite erkannt wird. Fachmodell, Katalog und Executor bleiben dabei unverändert.
 */
class SupersetAuthenticationTest {

    private static final int LIMIT = 100;
    private static final int OK = 200;
    private static final int FOUND = 302;
    private static final int BAD_REQUEST = 400;
    private static final String LOGIN = "/login/";
    private static final String CSRF = "/api/v1/security/csrf_token/";
    private static final String EXECUTE = "/api/v1/sqllab/execute/";

    private FakeSupersetServer fake;

    @BeforeEach
    void start() {
        fake = new FakeSupersetServer();
    }

    @AfterEach
    void stop() {
        fake.close();
    }

    // ---- Bearer-Token -----------------------------------------------------------------------------------------

    @Test
    void aBearerTokenGoesWithEveryRequest() throws Exception {
        fake.requireBearer("token-1");
        try (SqlLabConnection connection = TestSuperset.connect(fake, time -> { },
                new SupersetLogin("bearer", "Token", new BearerLogin(fake, "token-1")))) {
            assertThat(connection.catalog().databases()).hasSize(2);
            SqlResult result = connection.executor().execute(run("SELECT 1"), progress -> { });

            assertThat(result.rows()).hasSize(1);
            assertThat(fake.requests()).allSatisfy(request -> assertThat(request.headers())
                    .containsEntry("authorization", "Bearer token-1"));
        }
    }

    @Test
    void anExpiredBearerTokenIsRenewedForReadingButSqlIsNotRepeated() throws Exception {
        fake.requireBearer("token-1");
        BearerLogin login = new BearerLogin(fake, "token-1");
        try (SqlLabConnection connection = TestSuperset.connect(fake, time -> { },
                new SupersetLogin("bearer", "Token", login))) {
            // Das Token läuft ab; der Server kennt nur noch das neue.
            fake.requireBearer("token-2");
            login.next = "token-2";

            assertThat(connection.catalog().databases()).hasSize(2);
            assertThat(fake.count("GET", "/api/v1/database/")).isEqualTo(2);

            fake.requireBearer("token-3");
            login.next = "token-3";
            assertThatThrownBy(() -> connection.executor().execute(run("SELECT 1"), progress -> { }))
                    .isInstanceOfSatisfying(SqlLabException.class,
                            e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.NOT_REPEATED));
            assertThat(fake.executions()).isEqualTo(1);

            // Erst der nächste Klick des Nutzers führt aus, jetzt mit dem erneuerten Token.
            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
            assertThat(fake.executions()).isEqualTo(2);
        }
    }

    @Test
    void aLoginThatFailsEndsTheConnectingWithAReason() {
        SupersetAuthentication failing = (client, server) -> {
            throw new IOException("Benutzer unbekannt");
        };

        assertThatThrownBy(() -> TestSuperset.connect(fake, time -> { }, new SupersetLogin("x", "X", failing)))
                .isInstanceOfSatisfying(SqlLabException.class, e -> {
                    assertThat(e.reason()).isEqualTo(SqlLabException.Reason.LOGIN_REQUIRED);
                    assertThat(e).hasMessage("Anmeldung gescheitert: Benutzer unbekannt");
                });
        assertThat(fake.requests()).isEmpty();
    }

    // ---- Cookie-Sitzung mit CSRF-Token ---------------------------------------------------------------------------

    @Test
    void aCookieSessionWithCsrfTokenCarriesReadingAndExecuting() throws Exception {
        CookieGate gate = new CookieGate(fake);
        List<String> steps = new ArrayList<>();
        SupersetSqlLabServer server = TestSuperset.server(time -> { },
                new SupersetLogin("cookie", "Sitzung", new CookieLogin()));

        try (SqlLabConnection connection = server.connect(TestSuperset.profile(fake), steps::add)) {
            assertThat(connection.catalog().databases()).hasSize(2);
            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
        }

        assertThat(steps).containsExactly("Anmelden …", "CSRF-Token holen …");
        FakeSupersetServer.Request read = fake.requests().stream()
                .filter(request -> request.path().equals("/api/v1/database/")).findFirst().orElseThrow();
        assertThat(read.headers().get("cookie")).contains("session=" + gate.session);
        assertThat(read.headers()).doesNotContainKey("x-csrftoken");
        FakeSupersetServer.Request execute = fake.requests().stream()
                .filter(request -> request.path().equals(EXECUTE)).findFirst().orElseThrow();
        assertThat(execute.headers().get("cookie")).contains("session=" + gate.session);
        assertThat(execute.headers()).containsEntry("x-csrftoken", gate.csrf)
                .containsEntry("referer", fake.address() + "/");
    }

    @Test
    void anExpiredCookieSessionIsRecognisedByTheRedirectToTheLoginPage() throws Exception {
        CookieGate gate = new CookieGate(fake);
        try (SqlLabConnection connection = TestSuperset.connect(fake, time -> { },
                new SupersetLogin("cookie", "Sitzung", new CookieLogin()))) {
            assertThat(connection.catalog().databases()).hasSize(2);
            gate.session = "abgelaufen-und-neu-vergeben";

            assertThatThrownBy(() -> connection.catalog().databases())
                    .isInstanceOfSatisfying(SqlLabException.class,
                            e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.LOGIN_REQUIRED));
            assertThatThrownBy(() -> connection.executor().execute(run("SELECT 1"), progress -> { }))
                    .isInstanceOfSatisfying(SqlLabException.class,
                            e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.LOGIN_REQUIRED));
        }
    }

    @Test
    void aRefusedCsrfTokenIsRenewedButSqlIsNotRepeated() throws Exception {
        CookieGate gate = new CookieGate(fake);
        try (SqlLabConnection connection = TestSuperset.connect(fake, time -> { },
                new SupersetLogin("cookie", "Sitzung", new CookieLogin()))) {
            gate.csrf = "csrf-2";

            assertThatThrownBy(() -> connection.executor().execute(run("SELECT 1"), progress -> { }))
                    .isInstanceOfSatisfying(SqlLabException.class,
                            e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.NOT_REPEATED));
            assertThat(fake.executions()).isEqualTo(1);

            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
            assertThat(fake.requests().getLast().path()).isEqualTo(EXECUTE);
            assertThat(fake.requests().getLast().headers()).containsEntry("x-csrftoken", "csrf-2");
        }
    }

    private static SqlRun run(String sql) {
        return SqlRun.in(TestSuperset.WAREHOUSE, null, "lager", sql, LIMIT);
    }

    /** Anmeldung mit Token: holt es bei {@code open}, setzt es je Anfrage, erneuert es auf Verlangen. */
    private static final class BearerLogin implements SupersetAuthentication {

        private final FakeSupersetServer fake;
        private final String first;
        private volatile String next;

        BearerLogin(FakeSupersetServer fake, String first) {
            this.fake = fake;
            this.first = first;
        }

        @Override
        public Session open(HttpClient client, URI server) {
            assertThat(server).isEqualTo(fake.address());
            return new Session() {
                private volatile String token = first;

                @Override
                public void apply(HttpRequest.Builder request, String method, URI uri) {
                    request.setHeader("Authorization", "Bearer " + token);
                }

                @Override
                public boolean renew() {
                    if (next == null) {
                        return false;
                    }
                    token = next;
                    return true;
                }
            };
        }
    }

    /**
     * Der Server der Cookie-Sitzung: Anmeldeseite, die das Sitzungs-Cookie setzt, Endpunkt für das CSRF-Token, und
     * ein Wächter, der ohne gültiges Cookie zur Anmeldeseite leitet und Schreiben ohne gültiges CSRF-Token ablehnt.
     */
    private static final class CookieGate {

        private volatile String session = "sitzung-1";
        private volatile String csrf = "csrf-1";

        CookieGate(FakeSupersetServer fake) {
            fake.route(LOGIN, exchange -> {
                exchange.getResponseHeaders().add("Set-Cookie", "session=" + session + "; Path=/; HttpOnly");
                answer(exchange, OK, "text/html", "<html>Angemeldet</html>");
            });
            // Das CSRF-Token gibt es nur mit gültiger Sitzung; ohne sie leitet auch dieser Endpunkt zur Anmeldeseite.
            fake.route(CSRF, exchange -> {
                String cookie = String.join("; ", exchange.getRequestHeaders().getOrDefault("Cookie", List.of()));
                if (!cookie.contains("session=" + session)) {
                    exchange.getResponseHeaders().add("Location", LOGIN + "?next=" + CSRF);
                    answer(exchange, FOUND, "text/html", "<html>Redirecting…</html>");
                    return;
                }
                answer(exchange, OK, "application/json", JSON.std.asString(Map.of("result", csrf)));
            });
            fake.guard((exchange, request) -> {
                String cookie = request.headers().getOrDefault("cookie", "");
                if (!cookie.contains("session=" + session)) {
                    exchange.getResponseHeaders().add("Location", LOGIN + "?next=" + request.path());
                    answer(exchange, FOUND, "text/html", "<html>Redirecting…</html>");
                    return true;
                }
                if (!request.method().equals("GET") && !csrf.equals(request.headers().get("x-csrftoken"))) {
                    answer(exchange, BAD_REQUEST, "application/json", JSON.std.asString(Map.of("errors", List.of(
                            Map.of("message", "400 Bad Request: The CSRF token is invalid.")))));
                    return true;
                }
                return false;
            });
        }

        private static void answer(HttpExchange exchange, int status, String type, String text) throws IOException {
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", type + "; charset=utf-8");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        }
    }

    /** Anmeldung mit Cookie-Sitzung und CSRF-Token, wie Superset sie für Browser kennt. */
    private static final class CookieLogin implements SupersetAuthentication {

        @Override
        public void configure(HttpClient.Builder client) {
            client.cookieHandler(new CookieManager());
        }

        @Override
        public Session open(HttpClient client, URI server) throws IOException {
            return open(client, server, step -> { });
        }

        @Override
        public Session open(HttpClient client, URI server, Consumer<String> step) throws IOException {
            step.accept("Anmelden …");
            get(client, URI.create(server + LOGIN));
            step.accept("CSRF-Token holen …");
            return new Session() {
                private volatile String csrf = token(client, server);

                @Override
                public void apply(HttpRequest.Builder request, String method, URI uri) {
                    if (!method.equals("GET")) {
                        request.setHeader("X-CSRFToken", csrf);
                        request.setHeader("Referer", server + "/");
                    }
                }

                @Override
                public Verdict judge(Reply reply) {
                    boolean toLogin = reply.status() == FOUND && reply.headers().firstValue("Location").orElse("")
                            .startsWith(LOGIN);
                    boolean csrfRefused = reply.status() == BAD_REQUEST
                            && reply.errorBody().toLowerCase(Locale.ROOT).contains("csrf");
                    return toLogin || csrfRefused ? Verdict.LOGIN_REQUIRED : Verdict.ACCEPTED;
                }

                @Override
                public boolean renew() throws IOException {
                    try {
                        csrf = token(client, server);
                        return true;
                    } catch (IOException noSession) {
                        return false;
                    }
                }
            };
        }

        private static String token(HttpClient client, URI server) throws IOException {
            HttpResponse<String> answer = get(client, URI.create(server + CSRF));
            if (answer.statusCode() != OK) {
                throw new IOException("Kein CSRF-Token: HTTP " + answer.statusCode());
            }
            return String.valueOf(JSON.std.mapFrom(answer.body()).get("result"));
        }

        private static HttpResponse<String> get(HttpClient client, URI uri) throws IOException {
            try {
                return client.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Anmeldung abgebrochen", e);
            }
        }
    }
}
