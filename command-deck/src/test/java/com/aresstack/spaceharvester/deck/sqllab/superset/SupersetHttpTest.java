package com.aresstack.spaceharvester.deck.sqllab.superset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlRun;
import com.aresstack.spaceharvester.superset.client.ApiException;
import com.aresstack.spaceharvester.superset.client.api.ChartsApi;
import com.aresstack.spaceharvester.superset.client.api.SqlLabApi;
import com.aresstack.spaceharvester.superset.client.model.ChartDataQueryContextSchema;
import com.aresstack.spaceharvester.superset.client.model.EstimateQueryCostSchema;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Die Sperre auf der Ebene von HTTP: Über den Zugang für Metadaten verlässt keine Ausführung das Programm, auch
 * nicht mit dem vollständigen erzeugten Client in der Hand.
 */
class SupersetHttpTest {

    private static final int LIMIT = 100;
    private static final int UNAUTHORIZED = 401;
    private static final SupersetAuthentication.Session OPEN = (request, method, uri) -> { };

    private FakeSupersetServer fake;
    private HttpClient client;

    @BeforeEach
    void start() {
        fake = new FakeSupersetServer();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stop() {
        client.close();
        fake.close();
    }

    @Test
    void theMetadataAccessCannotExecuteSql() {
        SupersetExecutor executor = new SupersetExecutor(api(SupersetAccess.METADATA, OPEN), time -> { });

        assertThatThrownBy(() -> executor.execute(SqlRun.in(TestSuperset.WAREHOUSE, null, "lager", "SELECT 1", LIMIT),
                progress -> { }))
                .isInstanceOfSatisfying(SqlLabException.class, e -> {
                    assertThat(e.reason()).isEqualTo(SqlLabException.Reason.NOT_ALLOWED);
                    assertThat(e).hasMessageContaining("POST /api/v1/sqllab/execute/")
                            .hasMessageContaining("Metadaten lesen");
                });
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void theMetadataAccessCannotStopFetchOrWatchQueries() {
        SupersetExecutor executor = new SupersetExecutor(api(SupersetAccess.METADATA, OPEN), time -> { });

        assertThatThrownBy(() -> executor.stop(SqlRun.in(TestSuperset.WAREHOUSE, null, "lager", "SELECT 1", LIMIT)))
                .isInstanceOfSatisfying(SqlLabException.class,
                        e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.NOT_ALLOWED));
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void neitherAccessReachesEndpointsThatRunSqlIndirectly() {
        for (SupersetAccess access : SupersetAccess.values()) {
            SupersetApiClient api = api(access, OPEN);

            assertThatThrownBy(() -> new SqlLabApi(api).apiV1SqllabEstimatePost(
                    new EstimateQueryCostSchema().databaseId(FakeSupersetServer.WAREHOUSE).sql("SELECT 1")))
                    .isInstanceOf(ApiException.class).hasCauseInstanceOf(SqlLabException.class);
            assertThatThrownBy(() -> new ChartsApi(api).apiV1ChartDataPost(new ChartDataQueryContextSchema(), null))
                    .isInstanceOf(ApiException.class).hasCauseInstanceOf(SqlLabException.class);
        }
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void theExecutionAccessCannotReadMetadata() {
        SupersetCatalog catalog = new SupersetCatalog(api(SupersetAccess.EXECUTION, OPEN));

        assertThatThrownBy(catalog::databases).isInstanceOfSatisfying(SqlLabException.class,
                e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.NOT_ALLOWED));
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void sendsOnlyToTheServerOfTheConnection() throws Exception {
        try (FakeSupersetServer other = new FakeSupersetServer()) {
            SupersetHttp http = http(SupersetAccess.METADATA, OPEN);
            HttpRequest elsewhere = HttpRequest.newBuilder(other.address().resolve("/api/v1/database/")).build();

            assertThatThrownBy(() -> http.send(elsewhere, HttpResponse.BodyHandlers.ofString()))
                    .isInstanceOfSatisfying(SqlLabException.class, e -> {
                        assertThat(e.reason()).isEqualTo(SqlLabException.Reason.NOT_ALLOWED);
                        assertThat(e).hasMessageContaining("Server der Verbindung");
                    });
            assertThat(other.requests()).isEmpty();
        }
    }

    @Test
    void checksAsynchronousSendingTheSameWay() {
        SupersetHttp http = http(SupersetAccess.METADATA, OPEN);
        HttpRequest execute = HttpRequest.newBuilder(fake.address().resolve("/api/v1/sqllab/execute/"))
                .POST(HttpRequest.BodyPublishers.ofString("{}")).build();

        assertThatThrownBy(() -> http.sendAsync(execute, HttpResponse.BodyHandlers.ofString()).get())
                .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(SqlLabException.class);
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void checksPathsBelowTheSubPathOfTheServer() throws Exception {
        try (FakeSupersetServer below = new FakeSupersetServer("/superset")) {
            SupersetHttp http = new SupersetHttp(client, below.address(), SupersetAccess.METADATA, OPEN);
            URI root = URI.create(below.address().toString().replace("/superset", ""));

            assertThat(http.send(HttpRequest.newBuilder(URI.create(below.address() + "/api/v1/database/")).build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            assertThatThrownBy(() -> http.send(HttpRequest.newBuilder(root.resolve("/api/v1/database/")).build(),
                    HttpResponse.BodyHandlers.ofString())).isInstanceOf(SqlLabException.class);
            assertThat(below.requests()).hasSize(1);
        }
    }

    @Test
    void letsTheSessionAddToEveryRequest() throws Exception {
        SupersetHttp http = http(SupersetAccess.METADATA, (request, method, uri) -> request
                .header("X-Probe", method + " " + uri.getPath()));

        http.send(HttpRequest.newBuilder(fake.address().resolve("/api/v1/database/")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(fake.requests().getFirst().headers()).containsEntry("x-probe", "GET /api/v1/database/");
    }

    @Test
    void showsTheSessionEveryAnswerWithTheTextOfAnError() throws Exception {
        List<SupersetAuthentication.Reply> seen = new ArrayList<>();
        SupersetHttp http = http(SupersetAccess.METADATA, new SupersetAuthentication.Session() {
            @Override
            public void apply(HttpRequest.Builder request, String method, URI uri) {
            }

            @Override
            public SupersetAuthentication.Verdict judge(SupersetAuthentication.Reply reply) {
                seen.add(reply);
                return SupersetAuthentication.Verdict.ACCEPTED;
            }
        });

        http.send(HttpRequest.newBuilder(fake.address().resolve("/api/v1/database/")).build(),
                HttpResponse.BodyHandlers.ofInputStream()).body().close();
        HttpResponse<java.io.InputStream> missing = http.send(HttpRequest.newBuilder(
                fake.address().resolve("/api/v1/dataset/999")).build(), HttpResponse.BodyHandlers.ofInputStream());

        assertThat(seen).hasSize(2);
        assertThat(seen.get(0).status()).isEqualTo(200);
        assertThat(seen.get(0).errorBody()).isEmpty();
        assertThat(seen.get(0).headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        assertThat(seen.get(1).status()).isEqualTo(404);
        assertThat(seen.get(1).method()).isEqualTo("GET");
        assertThat(seen.get(1).uri().getPath()).isEqualTo("/api/v1/dataset/999");
        assertThat(seen.get(1).errorBody()).contains("Not found");
        // Der Aufrufer liest den Text danach noch einmal vollständig.
        assertThat(new String(missing.body().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                .contains("Not found");
    }

    @Test
    void reportsAMissingLoginWithoutSendingAgain() {
        fake.requireBearer("gültig");
        SupersetHttp http = http(SupersetAccess.METADATA, OPEN);

        assertThatThrownBy(() -> http.send(HttpRequest.newBuilder(fake.address().resolve("/api/v1/database/"))
                .build(), HttpResponse.BodyHandlers.ofString()))
                .isInstanceOfSatisfying(SqlLabException.class,
                        e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.LOGIN_REQUIRED));
        assertThat(fake.requests()).hasSize(1);
    }

    @Test
    void repeatsAReadingRequestOnceAfterTheLoginWasRenewed() throws Exception {
        fake.requireBearer("neu");
        Renewing session = new Renewing("alt", "neu");
        SupersetHttp http = http(SupersetAccess.METADATA, session);

        HttpResponse<String> answer = http.send(HttpRequest.newBuilder(fake.address()
                .resolve("/api/v1/database/")).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(session.renewals.get()).isEqualTo(1);
        assertThat(fake.requests()).hasSize(2);
        assertThat(fake.requests().get(0).headers()).containsEntry("authorization", "Bearer alt");
        assertThat(fake.requests().get(1).headers()).containsEntry("authorization", "Bearer neu");
    }

    @Test
    void givesUpWhenTheRenewedLoginIsRefusedToo() {
        fake.requireBearer("gültig");
        Renewing session = new Renewing("alt", "auch falsch");
        SupersetHttp http = http(SupersetAccess.METADATA, session);

        assertThatThrownBy(() -> http.send(HttpRequest.newBuilder(fake.address().resolve("/api/v1/database/"))
                .build(), HttpResponse.BodyHandlers.ofString()))
                .isInstanceOfSatisfying(SqlLabException.class,
                        e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.LOGIN_REQUIRED));
        assertThat(session.renewals.get()).isEqualTo(1);
        assertThat(fake.requests()).hasSize(2);
    }

    @Test
    void neverRepeatsTheExecutionOfSqlOnItsOwn() {
        fake.requireBearer("neu");
        Renewing session = new Renewing("alt", "neu");
        SupersetExecutor executor = new SupersetExecutor(api(SupersetAccess.EXECUTION, session), time -> { });
        SqlRun run = SqlRun.in(TestSuperset.WAREHOUSE, null, "lager", "SELECT 1", LIMIT);

        assertThatThrownBy(() -> executor.execute(run, progress -> { }))
                .isInstanceOfSatisfying(SqlLabException.class, e -> {
                    assertThat(e.reason()).isEqualTo(SqlLabException.Reason.NOT_REPEATED);
                    assertThat(e).hasMessageContaining("nicht wiederholt");
                });

        // Genau die eine, abgelehnte Anfrage kam an; die Anmeldung ist erneuert, ausgeführt wurde nichts.
        assertThat(session.renewals.get()).isEqualTo(1);
        assertThat(fake.executions()).isEqualTo(1);
        assertThat(fake.requests()).hasSize(1);
        assertThat(fake.requests().getFirst().headers()).containsEntry("authorization", "Bearer alt");
    }

    private SupersetHttp http(SupersetAccess access, SupersetAuthentication.Session session) {
        return new SupersetHttp(client, fake.address(), access, session);
    }

    private SupersetApiClient api(SupersetAccess access, SupersetAuthentication.Session session) {
        return new SupersetApiClient(http(access, session), fake.address(), TestSuperset.TIMEOUT);
    }

    /** Eine Sitzung mit Bearer-Token, die es auf Verlangen einmal erneuert. */
    private static final class Renewing implements SupersetAuthentication.Session {

        private final AtomicInteger renewals = new AtomicInteger();
        private final String renewed;
        private volatile String token;

        Renewing(String token, String renewed) {
            this.token = token;
            this.renewed = renewed;
        }

        @Override
        public void apply(HttpRequest.Builder request, String method, URI uri) {
            request.setHeader("Authorization", "Bearer " + token);
        }

        @Override
        public boolean renew() throws IOException {
            renewals.incrementAndGet();
            token = renewed;
            return true;
        }
    }

    @Test
    void theDefaultVerdictIsOnlyAboutUnauthorized() {
        SupersetAuthentication.Reply unauthorized = new SupersetAuthentication.Reply("GET",
                URI.create("http://localhost/api/v1/database/"), UNAUTHORIZED,
                java.net.http.HttpHeaders.of(java.util.Map.of(), (name, value) -> true), "");
        SupersetAuthentication.Reply forbidden = new SupersetAuthentication.Reply("GET",
                URI.create("http://localhost/api/v1/database/"), 403,
                java.net.http.HttpHeaders.of(java.util.Map.of(), (name, value) -> true), "");

        assertThat(OPEN.judge(unauthorized)).isEqualTo(SupersetAuthentication.Verdict.LOGIN_REQUIRED);
        assertThat(OPEN.judge(forbidden)).isEqualTo(SupersetAuthentication.Verdict.ACCEPTED);
    }
}
