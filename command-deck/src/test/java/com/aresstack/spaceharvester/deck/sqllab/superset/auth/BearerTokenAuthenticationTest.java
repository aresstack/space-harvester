package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabProfile;
import com.aresstack.spaceharvester.deck.sqllab.SqlRun;
import com.aresstack.spaceharvester.deck.sqllab.SqlSchemaRef;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetServer;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetLogin;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetSqlLabServer;
import com.fasterxml.jackson.jr.ob.JSON;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Die Anmeldung mit einem Bearer-Token gegen den nachgestellten Superset-Server, der sich hier wie ein Server mit
 * eingeschalteten API-Schlüsseln verhält: Er prüft den Schlüssel an jedem Endpunkt, gibt das CSRF-Token samt
 * Sitzungs-Cookie heraus und lehnt Schreiben ohne beides ab. Schlüssel, Namen und Rechner sind erfunden.
 */
class BearerTokenAuthenticationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int LIMIT = 100;
    private static final int OK = 200;
    private static final int FOUND = 302;
    private static final int BAD_REQUEST = 400;
    private static final int UNAUTHORIZED = 401;
    private static final int NOT_FOUND = 404;
    private static final String ME = "/api/v1/me/";
    private static final String CSRF = "/api/v1/security/csrf_token/";
    private static final String DATABASES = "/api/v1/database/";
    private static final String EXECUTE = "/api/v1/sqllab/execute/";
    private static final String KEY = "erfundener-schluessel-eins";
    private static final String OTHER_KEY = "erfundener-schluessel-zwei";
    private static final SqlDatabase WAREHOUSE = new SqlDatabase(FakeSupersetServer.WAREHOUSE,
            FakeSupersetServer.WAREHOUSE_NAME, "postgresql", false, false);

    private FakeSupersetServer fake;
    private Gate gate;
    private Keys keys;

    @BeforeEach
    void start() {
        fake = new FakeSupersetServer();
        gate = new Gate(fake, KEY);
        keys = new Keys(KEY);
    }

    @AfterEach
    void stop() {
        fake.close();
    }

    // ---- Verbinden ------------------------------------------------------------------------------------------------

    @Test
    void connectingTestsTheKeyAndNamesTheUser() throws Exception {
        List<String> steps = new ArrayList<>();

        try (SqlLabConnection connection = server(keys).connect(profile(), steps::add)) {
            assertThat(connection.catalog().databases()).hasSize(2);
        }

        assertThat(steps).containsExactly("Lese das Token für " + fake.address().getHost(),
                "Prüfe die Anmeldung am Server", "Angemeldet als Ada Lovelace");
        assertThat(fake.count("GET", ME)).isEqualTo(1);
        assertThat(keys.accepted).hasValue(1);
        assertThat(keys.rejected).isEmpty();
        assertThat(fake.requests()).isNotEmpty().allSatisfy(request -> assertThat(request.headers())
                .containsEntry("authorization", "Bearer " + KEY));
    }

    @Test
    void connectingAlsoWorksBelowASubPath() throws Exception {
        fake.close();
        fake = new FakeSupersetServer("/superset");
        gate = new Gate(fake, KEY);

        try (SqlLabConnection connection = connect()) {
            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
        }

        assertThat(lastOf(EXECUTE).headers()).containsEntry("referer", fake.address() + "/");
    }

    @Test
    void readingNeedsNoCsrfToken() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.catalog().databases();
        }

        assertThat(fake.count("GET", CSRF)).isZero();
        assertThat(lastOf(DATABASES).headers()).doesNotContainKeys("x-csrftoken", "referer");
    }

    @Test
    void aWrongKeyEndsTheConnectingWithoutNamingIt() {
        gate.key = OTHER_KEY;

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("lehnt das Token ab (HTTP 401)")
                    .hasMessageContaining("FAB_API_KEY_ENABLED");
            assertThat(everyMessageOf(refused)).doesNotContain(KEY);
        });
        assertThat(keys.accepted).hasValue(0);
        assertThat(keys.rejected).hasSize(1).allSatisfy(reason -> assertThat(reason).doesNotContain(KEY));
        assertThat(fake.count("GET", DATABASES)).isZero();
    }

    @Test
    void anUnusableKeyIsNeverSent() {
        keys.value = "geheim\r\nX-Fremd: 1";

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(everyMessageOf(refused)).doesNotContain("geheim");
        });
        assertThat(fake.requests()).isEmpty();
        assertThat(keys.rejected).as("ein Tippfehler ist kein abgelehnter Anmeldeversuch").isEmpty();
    }

    @Test
    void aSourceWithoutAKeyEndsTheConnectingWithItsReason() {
        keys.failure = "Kein KeePass-Eintrag gewählt";

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("Kein KeePass-Eintrag gewählt");
        });
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void aServerThatTreatsTheRequestAsAnonymousRefusesTheKey() {
        gate.anonymous = true;

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class,
                refused -> assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED));
        assertThat(keys.rejected).hasSize(1);
    }

    @Test
    void aRedirectToTheLoginPageMeansTheServerDoesNotTakeBearerTokens() {
        fake.route(ME, exchange -> {
            exchange.getResponseHeaders().add("Location", "/login/?next=" + ME);
            answer(exchange, FOUND, "text/html", "<html>Redirecting…</html>");
        });

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("Anmeldeseite");
        });
        assertThat(keys.rejected).hasSize(1);
    }

    @Test
    void anotherRedirectIsAWrongAddressAndNoVerdictOnTheKey() {
        fake.route(ME, exchange -> {
            exchange.getResponseHeaders().add("Location", "https://anderswo.example.test" + ME);
            answer(exchange, FOUND, "text/html", "<html>Moved</html>");
        });

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.UNREACHABLE);
            assertThat(refused).hasMessageContaining("Stimmt die Adresse");
        });
        assertThat(keys.rejected).isEmpty();
    }

    @Test
    void aLoginPageInsteadOfJsonEndsTheConnecting() {
        fake.route(ME, exchange -> answer(exchange, OK, "text/html", "<html><form>Anmelden</form></html>"));

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
            assertThat(refused).hasMessageContaining("kein JSON");
        });
    }

    @Test
    void anAddressThatIsNoSupersetServerIsNamedAsSuch() {
        fake.route(ME, exchange -> answer(exchange, NOT_FOUND, "application/json", "{\"message\":\"Not found\"}"));

        assertThatThrownBy(this::connect).isInstanceOfSatisfying(SqlLabException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(Reason.NOT_FOUND);
            assertThat(refused).hasMessageContaining("Stimmt die Adresse");
        });
        assertThat(keys.rejected).isEmpty();
    }

    @Test
    void aFailedEncryptedConnectionIsNamedAndTheKeyNotJudged() {
        // Der nachgestellte Server spricht kein TLS: Die Verbindung scheitert, bevor ein Schlüssel gesendet wird.
        URI encrypted = URI.create("https://" + fake.address().getHost() + ":" + fake.address().getPort());

        assertThatThrownBy(() -> server(keys).connect(new SqlLabProfile("test", encrypted, ""), step -> { }))
                .isInstanceOfSatisfying(SqlLabException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(Reason.UNREACHABLE);
                    assertThat(everyMessageOf(refused)).doesNotContain(KEY);
                });
        assertThat(fake.requests()).isEmpty();
        assertThat(keys.rejected).isEmpty();
    }

    @Test
    void stoppingWhileConnectingEndsItAsStopped() throws Exception {
        CountDownLatch arrived = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        fake.route(ME, exchange -> {
            arrived.countDown();
            try {
                release.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread connecting = new Thread(() -> {
            try {
                connect().close();
            } catch (Exception e) {
                ended.set(e);
            }
        });

        connecting.start();
        assertThat(arrived.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        connecting.interrupt();
        connecting.join(TIMEOUT.toMillis());
        release.countDown();

        assertThat(ended.get()).isInstanceOfSatisfying(SqlLabException.class,
                stopped -> assertThat(stopped.reason()).isEqualTo(Reason.STOPPED));
        assertThat(keys.rejected).isEmpty();
    }

    // ---- Schreiben ------------------------------------------------------------------------------------------------

    @Test
    void executingCarriesKeyCsrfTokenSessionCookieAndReferer() throws Exception {
        try (SqlLabConnection connection = connect()) {
            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
            assertThat(connection.executor().execute(run("SELECT 2"), progress -> { }).rows()).hasSize(1);
        }

        assertThat(fake.executions()).isEqualTo(2);
        assertThat(fake.count("GET", CSRF)).as("das CSRF-Token wird einmal geholt").isEqualTo(1);
        FakeSupersetServer.Request execute = lastOf(EXECUTE);
        assertThat(execute.headers()).containsEntry("authorization", "Bearer " + KEY)
                .containsEntry("x-csrftoken", gate.csrf)
                .containsEntry("referer", fake.address() + "/")
                .containsEntry("cookie", "session=" + gate.session);
    }

    @Test
    void aServerWithoutCsrfEndpointGetsTheRequestWithoutToken() throws Exception {
        gate.csrfRequired = false;
        fake.route(CSRF, exchange -> answer(exchange, NOT_FOUND, "application/json", "{\"message\":\"Not found\"}"));

        try (SqlLabConnection connection = connect()) {
            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);
            connection.executor().execute(run("SELECT 2"), progress -> { });
        }

        assertThat(fake.count("GET", CSRF)).as("nur einmal gefragt").isEqualTo(1);
        assertThat(lastOf(EXECUTE).headers()).doesNotContainKey("x-csrftoken");
    }

    @Test
    void anExpiredCsrfTokenIsFetchedAgainButSqlIsNotRepeated() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.executor().execute(run("SELECT 1"), progress -> { });
            // Die Sitzung am Server läuft ab; er gibt ein neues CSRF-Token zu einer neuen Sitzung heraus.
            gate.csrf = "csrf-2";
            gate.session = "sitzung-2";

            assertThatThrownBy(() -> connection.executor().execute(run("SELECT 2"), progress -> { }))
                    .isInstanceOfSatisfying(SqlLabException.class,
                            notRepeated -> assertThat(notRepeated.reason()).isEqualTo(Reason.NOT_REPEATED));
            assertThat(gate.executed).as("das abgelehnte SQL lief nicht und wurde nicht wiederholt").hasValue(1);
            assertThat(keys.reads).as("ein abgelehntes CSRF-Token ist kein Anlass, den Schlüssel neu zu lesen")
                    .hasValue(1);

            // Erst der nächste Klick des Nutzers führt aus, mit dem neuen CSRF-Token.
            assertThat(connection.executor().execute(run("SELECT 2"), progress -> { }).rows()).hasSize(1);
            assertThat(gate.executed).hasValue(2);
            assertThat(lastOf(EXECUTE).headers()).containsEntry("x-csrftoken", "csrf-2")
                    .containsEntry("cookie", "session=sitzung-2");
        }
        assertThat(keys.rejected).isEmpty();
    }

    @Test
    void aKeyReplacedBeforeTheFirstExecutionIsReadWhenTheCsrfTokenIsFetched() throws Exception {
        try (SqlLabConnection connection = connect()) {
            // Nach dem Verbinden, vor dem ersten SQL: neuer Schlüssel am Server und in KeePass.
            gate.key = OTHER_KEY;
            keys.value = OTHER_KEY;

            assertThat(connection.executor().execute(run("SELECT 1"), progress -> { }).rows()).hasSize(1);

            assertThat(fake.executions()).as("das SQL ging genau einmal hinaus, mit dem neuen Schlüssel").isEqualTo(1);
            assertThat(gate.executed).hasValue(1);
            assertThat(lastOf(EXECUTE).headers()).containsEntry("authorization", "Bearer " + OTHER_KEY)
                    .containsEntry("x-csrftoken", gate.csrf);
        }
        assertThat(keys.rejected).isEmpty();
    }

    @Test
    void aRevokedKeyAtTheCsrfFetchSendsNoSqlAndIsReportedOnce() throws Exception {
        try (SqlLabConnection connection = connect()) {
            gate.key = OTHER_KEY;

            assertThatThrownBy(() -> connection.executor().execute(run("SELECT 1"), progress -> { }))
                    .isInstanceOfSatisfying(SqlLabException.class, expired -> {
                        assertThat(expired.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
                        assertThat(everyMessageOf(expired)).doesNotContain(KEY);
                    });

            assertThat(fake.executions()).isZero();
            assertThat(keys.rejected).hasSize(1);
        }
    }

    // ---- Schlüssel gilt nicht mehr --------------------------------------------------------------------------------

    @Test
    void requestsRejectedAtTheSameTimeShareOneRenewal() throws Exception {
        int parallel = 6;
        try (SqlLabConnection connection = connect()) {
            gate.key = OTHER_KEY;
            keys.value = OTHER_KEY;
            CountDownLatch together = new CountDownLatch(1);
            List<Throwable> failures = new CopyOnWriteArrayList<>();
            List<Thread> readers = new ArrayList<>();
            for (int index = 0; index < parallel; index++) {
                readers.add(Thread.ofPlatform().start(() -> {
                    try {
                        together.await();
                        assertThat(connection.catalog().databases()).hasSize(2);
                    } catch (Throwable failed) {
                        failures.add(failed);
                    }
                }));
            }

            together.countDown();
            for (Thread reader : readers) {
                reader.join(TIMEOUT.toMillis());
            }

            assertThat(failures).as("jede Anfrage läuft mit dem erneuerten Schlüssel weiter").isEmpty();
        }
        assertThat(keys.rejected).as("ein eben erneuerter Schlüssel gilt nicht als abgelehnt").isEmpty();
    }

    @Test
    void aRevokedKeyEndsTheRequestAndIsReportedToTheSource() throws Exception {
        try (SqlLabConnection connection = connect()) {
            gate.key = OTHER_KEY;

            assertThatThrownBy(() -> connection.catalog().databases())
                    .isInstanceOfSatisfying(SqlLabException.class, expired -> {
                        assertThat(expired.reason()).isEqualTo(Reason.LOGIN_REQUIRED);
                        assertThat(everyMessageOf(expired)).doesNotContain(KEY);
                    });
            assertThat(fake.count("GET", DATABASES)).as("mit demselben Schlüssel kein zweiter Versuch").isEqualTo(1);
            assertThat(keys.rejected).hasSize(1);
        }
    }

    @Test
    void aReplacedKeyIsReadAgainForReadingButSqlIsNotRepeated() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.executor().execute(run("SELECT 1"), progress -> { });
            // Der Nutzer hat den Schlüssel am Server gelöscht, einen neuen angelegt und in KeePass eingetragen.
            gate.key = OTHER_KEY;
            gate.csrf = "csrf-2";
            gate.session = "sitzung-2";
            keys.value = OTHER_KEY;

            assertThat(connection.catalog().databases()).hasSize(2);
            assertThat(fake.count("GET", DATABASES)).isEqualTo(2);
            assertThat(lastOf(DATABASES).headers()).containsEntry("authorization", "Bearer " + OTHER_KEY);
            assertThat(keys.accepted).hasValue(2);

            assertThat(connection.executor().execute(run("SELECT 2"), progress -> { }).rows()).hasSize(1);
            assertThat(lastOf(EXECUTE).headers()).containsEntry("x-csrftoken", "csrf-2")
                    .containsEntry("cookie", "session=sitzung-2");
        }
        assertThat(keys.rejected).isEmpty();
    }

    @Test
    void sqlIsNeverRepeatedAfterTheKeyWasReplaced() throws Exception {
        try (SqlLabConnection connection = connect()) {
            connection.executor().execute(run("SELECT 1"), progress -> { });
            gate.key = OTHER_KEY;
            keys.value = OTHER_KEY;

            assertThatThrownBy(() -> connection.executor().execute(run("SELECT 2"), progress -> { }))
                    .isInstanceOfSatisfying(SqlLabException.class,
                            notRepeated -> assertThat(notRepeated.reason()).isEqualTo(Reason.NOT_REPEATED));
            assertThat(gate.executed).hasValue(1);

            assertThat(connection.executor().execute(run("SELECT 2"), progress -> { }).rows()).hasSize(1);
            assertThat(gate.executed).hasValue(2);
        }
    }

    @Test
    void aMissingPermissionStaysAnErrorOfTheRequestAndTheKeyIsKept() throws Exception {
        try (SqlLabConnection connection = connect()) {
            assertThatThrownBy(() -> connection.catalog().tables(
                    new SqlSchemaRef(FakeSupersetServer.WAREHOUSE, null, FakeSupersetServer.FORBIDDEN_SCHEMA), false))
                    .isInstanceOfSatisfying(SqlLabException.class,
                            denied -> assertThat(denied.reason()).isEqualTo(Reason.DENIED));

            assertThat(keys.reads).hasValue(1);
            assertThat(connection.catalog().databases()).hasSize(2);
        }
        assertThat(keys.rejected).isEmpty();
    }

    // ---- Trennung der Verbindungen --------------------------------------------------------------------------------

    @Test
    void twoConnectionsKeepTheirOwnKeyCookieAndCsrfToken() throws Exception {
        try (FakeSupersetServer otherFake = new FakeSupersetServer()) {
            Gate otherGate = new Gate(otherFake, OTHER_KEY);
            otherGate.csrf = "csrf-anderer-server";
            otherGate.session = "sitzung-anderer-server";
            SupersetSqlLabServer both = server(server -> BearerSecret.of(
                    (server.getPort() == fake.address().getPort() ? KEY : OTHER_KEY).toCharArray()));

            try (SqlLabConnection one = both.connect(profile(), step -> { });
                 SqlLabConnection two = both.connect(new SqlLabProfile("zwei", otherFake.address(), ""),
                         step -> { })) {
                one.executor().execute(run("SELECT 1"), progress -> { });
                two.executor().execute(run("SELECT 1"), progress -> { });
            }

            assertThat(fake.requests()).allSatisfy(request -> {
                assertThat(request.headers()).containsEntry("authorization", "Bearer " + KEY);
                assertThat(request.headers().getOrDefault("cookie", "")).doesNotContain(otherGate.session);
            });
            assertThat(otherFake.requests()).allSatisfy(request -> {
                assertThat(request.headers()).containsEntry("authorization", "Bearer " + OTHER_KEY);
                assertThat(request.headers().getOrDefault("cookie", "")).doesNotContain(gate.session);
            });
            assertThat(lastOf(EXECUTE).headers()).containsEntry("x-csrftoken", gate.csrf);
        }
    }

    @Test
    void closingForgetsKeyCsrfTokenAndCookies() throws Exception {
        BearerTokenAuthentication authentication = new BearerTokenAuthentication(keys);
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(TIMEOUT);
        authentication.configure(builder);
        try (HttpClient client = builder.build()) {
            BearerSession session = (BearerSession) authentication.open(client, fake.address());
            HttpRequest.Builder writing = HttpRequest.newBuilder(
                    URI.create(fake.address() + EXECUTE));
            session.apply(writing, "POST", URI.create(fake.address() + EXECUTE));
            ServerCookies cookies = (ServerCookies) client.cookieHandler().orElseThrow();
            assertThat(session.holdsCsrf()).isTrue();
            assertThat(cookies.holdsAnyFor(URI.create(fake.address() + EXECUTE))).isTrue();

            session.close();

            assertThat(session.holdsCsrf()).isFalse();
            assertThat(cookies.holdsAnyFor(URI.create(fake.address() + EXECUTE))).isFalse();
            assertThatThrownBy(() -> session.apply(HttpRequest.newBuilder(
                    URI.create(fake.address() + DATABASES)), "GET", URI.create(fake.address() + DATABASES)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(session.renew()).as("eine getrennte Verbindung meldet sich nicht neu an").isFalse();
        }
    }

    @Test
    void aClientThatWasNotConfiguredIsRefusedBeforeAnythingIsRead() {
        BearerTokenAuthentication authentication = new BearerTokenAuthentication(keys);
        try (HttpClient unconfigured = HttpClient.newHttpClient()) {
            assertThatThrownBy(() -> authentication.open(unconfigured, fake.address()))
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThat(keys.reads).hasValue(0);
        assertThat(fake.requests()).isEmpty();
    }

    // ---- Hilfen ---------------------------------------------------------------------------------------------------

    private SqlLabConnection connect() throws IOException {
        return server(keys).connect(profile(), step -> { });
    }

    private static SupersetSqlLabServer server(BearerTokenSource source) {
        return new SupersetSqlLabServer(HttpClientFactory.direct(), () -> TIMEOUT,
                List.of(new SupersetLogin("api-key", "API-Schlüssel", new BearerTokenAuthentication(source))));
    }

    private SqlLabProfile profile() {
        return new SqlLabProfile("test", fake.address(), "");
    }

    private static SqlRun run(String sql) {
        return SqlRun.in(WAREHOUSE, null, "lager", sql, LIMIT);
    }

    private FakeSupersetServer.Request lastOf(String path) {
        return fake.requests().stream().filter(request -> request.path().equals(path))
                .reduce((first, second) -> second).orElseThrow();
    }

    /** Alle Meldungen eines Fehlers samt seiner Ursachen: Nirgends darf ein Schlüssel stehen. */
    private static String everyMessageOf(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable each = failure; each != null; each = each.getCause()) {
            all.append(each).append('\n');
        }
        return all.toString();
    }

    private static void answer(HttpExchange exchange, int status, String type, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", type + "; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    /** Die Quelle des Tests: gibt den hinterlegten Schlüssel heraus und merkt sich, was ihr gemeldet wird. */
    private static final class Keys implements BearerTokenSource {

        private final AtomicInteger reads = new AtomicInteger();
        private final AtomicInteger accepted = new AtomicInteger();
        private final List<String> rejected = new CopyOnWriteArrayList<>();
        private volatile String value;
        private volatile String failure;

        Keys(String value) {
            this.value = value;
        }

        @Override
        public BearerSecret token(URI server) throws IOException {
            reads.incrementAndGet();
            if (failure != null) {
                throw new IOException(failure);
            }
            return BearerSecret.of(value.toCharArray());
        }

        @Override
        public void accepted(URI server) {
            accepted.incrementAndGet();
        }

        @Override
        public void rejected(URI server, String reason) {
            rejected.add(reason);
        }
    }

    /**
     * Ein Superset-Server mit eingeschalteten API-Schlüsseln: {@code /api/v1/me/} und der CSRF-Endpunkt verlangen den
     * Schlüssel; der CSRF-Endpunkt setzt das Sitzungs-Cookie; Schreiben verlangt CSRF-Token, Cookie und einen
     * {@code Referer} desselben Servers.
     */
    private static final class Gate {

        private final FakeSupersetServer fake;
        private final AtomicInteger executed = new AtomicInteger();
        private volatile String key;
        private volatile String csrf = "csrf-1";
        private volatile String session = "sitzung-1";
        private volatile boolean anonymous;
        private volatile boolean csrfRequired = true;

        Gate(FakeSupersetServer fake, String key) {
            this.fake = fake;
            this.key = key;
            fake.route(ME, exchange -> {
                if (unauthorized(exchange)) {
                    return;
                }
                answer(exchange, OK, "application/json", JSON.std.asString(Map.of("result", Map.of(
                        "first_name", "Ada", "last_name", "Lovelace", "username", "ada", "id", 7,
                        "is_active", true, "is_anonymous", anonymous))));
            });
            fake.route(CSRF, exchange -> {
                if (unauthorized(exchange)) {
                    return;
                }
                exchange.getResponseHeaders().add("Set-Cookie", "session=" + session + "; Path=/; HttpOnly");
                answer(exchange, OK, "application/json", JSON.std.asString(Map.of("result", csrf)));
            });
            fake.guard(this::guarded);
        }

        private boolean unauthorized(HttpExchange exchange) throws IOException {
            if (("Bearer " + key).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                return false;
            }
            answer(exchange, UNAUTHORIZED, "application/json", "{\"msg\":\"Missing Authorization Header\"}");
            return true;
        }

        private boolean guarded(HttpExchange exchange, FakeSupersetServer.Request request) throws IOException {
            if (!("Bearer " + key).equals(request.headers().get("authorization"))) {
                answer(exchange, UNAUTHORIZED, "application/json", "{\"msg\":\"Missing Authorization Header\"}");
                return true;
            }
            if (request.method().equals("GET")) {
                return false;
            }
            boolean trusted = csrf.equals(request.headers().get("x-csrftoken"))
                    && request.headers().getOrDefault("cookie", "").contains("session=" + session)
                    && (fake.address() + "/").equals(request.headers().get("referer"));
            if (csrfRequired && !trusted) {
                answer(exchange, BAD_REQUEST, "application/json", JSON.std.asString(Map.of("errors", List.of(
                        Map.of("message", "400 Bad Request: The CSRF token is invalid.")))));
                return true;
            }
            if (request.path().equals(EXECUTE)) {
                executed.incrementAndGet();
            }
            return false;
        }
    }
}
