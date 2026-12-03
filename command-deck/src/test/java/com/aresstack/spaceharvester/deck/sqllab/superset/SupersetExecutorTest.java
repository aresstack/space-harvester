package com.aresstack.spaceharvester.deck.sqllab.superset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.sqllab.SqlExecutor;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlProgress;
import com.aresstack.spaceharvester.deck.sqllab.SqlResult;
import com.aresstack.spaceharvester.deck.sqllab.SqlRun;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunState;
import com.fasterxml.jackson.jr.ob.JSON;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** SQL ausführen gegen den nachgestellten Server: sofort (HTTP 200) und im Hintergrund (HTTP 202). */
class SupersetExecutorTest {

    private static final int LIMIT = 100;
    private static final String EXECUTE = "/api/v1/sqllab/execute/";
    private static final String STOP = "/api/v1/query/stop";

    private final List<Duration> pauses = new ArrayList<>();
    private final List<SqlProgress> progress = new ArrayList<>();
    private FakeSupersetServer fake;
    private SqlLabConnection connection;
    private SqlExecutor executor;
    private Runnable duringPause = () -> { };

    @BeforeEach
    void connect() throws Exception {
        fake = new FakeSupersetServer();
        fake.answer("from artikel", List.of("nr", "bezeichnung", "preis", "angelegt", "merkmale", "aktiv"),
                List.of("INTEGER", "VARCHAR", "NUMERIC", "TIMESTAMP", "JSON", "BOOLEAN"),
                List.of(Arrays.asList(1, "Schraube M4", 0.12, "2026-01-05T08:30:00", Map.of("farbe", "blank"), true),
                        Arrays.asList(2, null, null, null, List.of("a", "b"), false),
                        Arrays.asList(3, "Mutter M4", 0.08, "2026-01-06T09:00:00", null, true)));
        connection = TestSuperset.connect(fake, time -> {
            pauses.add(time);
            duringPause.run();
        }, SupersetLogin.none());
        executor = connection.executor();
    }

    @AfterEach
    void close() {
        connection.close();
        fake.close();
    }

    @Test
    void executesAtOnceAndReadsColumnsTypesAndRows() throws Exception {
        SqlRun run = SqlRun.in(TestSuperset.WAREHOUSE, null, "lager", "SELECT * FROM artikel", LIMIT);

        SqlResult result = executor.execute(run, progress::add);

        assertThat(result.columns()).extracting(SqlResult.Column::name)
                .containsExactly("nr", "bezeichnung", "preis", "angelegt", "merkmale", "aktiv");
        assertThat(result.columns()).extracting(SqlResult.Column::type)
                .containsExactly("INTEGER", "VARCHAR", "NUMERIC", "TIMESTAMP", "JSON", "BOOLEAN");
        assertThat(result.columns()).extracting(SqlResult.Column::temporal)
                .containsExactly(false, false, false, true, false, false);
        assertThat(result.rows()).hasSize(3);
        assertThat(result.rows().get(0)).containsExactly(1, "Schraube M4", 0.12, "2026-01-05T08:30:00",
                Map.of("farbe", "blank"), true);
        assertThat(result.rows().get(1)).containsExactly(2, null, null, null, List.of("a", "b"), false);
        assertThat(result.limitReached()).isFalse();
        assertThat(result.rowLimit()).isEqualTo(LIMIT);
        assertThat(result.executedSql()).isEqualTo("SELECT * FROM artikel\nLIMIT " + LIMIT);
        assertThat(progress).containsExactly(new SqlProgress(SqlRunState.RUNNING, 0),
                new SqlProgress(SqlRunState.SUCCESS, 100));
        assertThat(pauses).isEmpty();
    }

    @Test
    void sendsWhatTheUserChose() throws Exception {
        SqlRun run = SqlRun.in(TestSuperset.WAREHOUSE, null, "lager", "SELECT * FROM artikel", LIMIT);

        executor.execute(run, progress::add);

        assertThat(fake.requests()).hasSize(1);
        FakeSupersetServer.Request request = fake.requests().getFirst();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo(EXECUTE);
        assertThat(request.headers().get("content-type")).startsWith("application/json");
        Map<String, Object> body = JSON.std.mapFrom(request.body());
        assertThat(body).containsEntry("database_id", FakeSupersetServer.WAREHOUSE).containsEntry("schema", "lager")
                .containsEntry("sql", "SELECT * FROM artikel").containsEntry("client_id", run.id())
                .containsEntry("queryLimit", LIMIT).containsEntry("runAsync", false).doesNotContainKey("catalog");
    }

    @Test
    void saysWhenTheResultEndsAtTheLimit() throws Exception {
        SqlResult result = executor.execute(SqlRun.in(TestSuperset.WAREHOUSE, null, "lager",
                "SELECT * FROM artikel", 2), progress::add);

        assertThat(result.rows()).hasSize(2);
        assertThat(result.rowLimit()).isEqualTo(2);
        assertThat(result.limitReached()).isTrue();
    }

    @Test
    void waitsForAQueryTheServerRunsInTheBackgroundAndFetchesItsResult() throws Exception {
        SqlRun run = SqlRun.in(TestSuperset.FLEET, "iceberg", "fahrten", "SELECT * FROM artikel", LIMIT);

        SqlResult result = executor.execute(run, progress::add);

        assertThat(result.rows()).hasSize(3);
        assertThat(result.columns()).hasSize(6);
        assertThat(progress).containsExactly(new SqlProgress(SqlRunState.RUNNING, 0),
                new SqlProgress(SqlRunState.RUNNING, 50), new SqlProgress(SqlRunState.RUNNING, 50),
                new SqlProgress(SqlRunState.FETCHING, 100), new SqlProgress(SqlRunState.SUCCESS, 100));
        assertThat(fake.requests()).extracting(FakeSupersetServer.Request::method)
                .containsExactly("POST", "GET", "GET", "GET", "GET");
        assertThat(fake.executions()).isEqualTo(1);
        FakeSupersetServer.Request execute = fake.requests().getFirst();
        assertThat(JSON.std.mapFrom(execute.body())).containsEntry("runAsync", true)
                .containsEntry("catalog", "iceberg");
        FakeSupersetServer.Request results = fake.requests().getLast();
        assertThat(results.path()).isEqualTo("/api/v1/sqllab/results/");
        assertThat(results.q().get("key")).asString().startsWith("ergebnis-");
    }

    @Test
    void asksForTheStateInGrowingIntervals() throws Exception {
        fake.statesBeforeSuccess(8);

        executor.execute(SqlRun.in(TestSuperset.FLEET, null, "fahrten", "SELECT 1", LIMIT), progress::add);

        assertThat(pauses).hasSize(9);
        assertThat(pauses.getFirst()).isEqualTo(SupersetExecutor.FIRST_WAIT);
        assertThat(pauses).isSorted();
        assertThat(pauses.get(1)).isGreaterThan(pauses.get(0));
        assertThat(pauses.getLast()).isEqualTo(SupersetExecutor.LONGEST_WAIT);
        assertThat(SupersetExecutor.longer(SupersetExecutor.LONGEST_WAIT)).isEqualTo(SupersetExecutor.LONGEST_WAIT);
    }

    @Test
    void reportsAnErrorInTheSqlWithTheWordsOfTheDatabase() {
        SqlRun run = SqlRun.in(TestSuperset.WAREHOUSE, null, "lager", "SELECT * FROM "
                + FakeSupersetServer.BROKEN_SQL, LIMIT);

        assertThatThrownBy(() -> executor.execute(run, progress::add))
                .isInstanceOfSatisfying(SqlLabException.class, e -> {
                    assertThat(e.reason()).isEqualTo(SqlLabException.Reason.REJECTED);
                    assertThat(e).hasMessage("Abfrage: " + FakeSupersetServer.BROKEN_SQL_MESSAGE);
                });
    }

    @Test
    void reportsABackgroundQueryThatFails() {
        fake.endWith("durch null", "failed", "division by zero");
        SqlRun run = SqlRun.in(TestSuperset.FLEET, null, "fahrten", "SELECT 1 / 0 -- durch null", LIMIT);

        assertThatThrownBy(() -> executor.execute(run, progress::add))
                .isInstanceOfSatisfying(SqlLabException.class, e -> {
                    assertThat(e.reason()).isEqualTo(SqlLabException.Reason.REJECTED);
                    assertThat(e).hasMessage("Abfrage: division by zero");
                });
        assertThat(fake.count("GET", "/api/v1/sqllab/results/")).isZero();
    }

    @Test
    void reportsABackgroundQueryThatRanTooLong() {
        fake.endWith("langsam", "timed_out", "The query exceeded the 30 seconds timeout.");
        SqlRun run = SqlRun.in(TestSuperset.FLEET, null, "fahrten", "SELECT langsam()", LIMIT);

        assertThatThrownBy(() -> executor.execute(run, progress::add))
                .isInstanceOfSatisfying(SqlLabException.class,
                        e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.TIMED_OUT));
    }

    @Test
    void stopsARunningQueryByItsOwnId() throws Exception {
        SqlRun run = SqlRun.in(TestSuperset.FLEET, null, "fahrten", "SELECT * FROM artikel", LIMIT);
        duringPause = () -> {
            if (fake.count("POST", STOP) == 0) {
                try {
                    executor.stop(run);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
        };

        assertThatThrownBy(() -> executor.execute(run, progress::add))
                .isInstanceOfSatisfying(SqlLabException.class,
                        e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.STOPPED));

        assertThat(fake.count("POST", STOP)).isEqualTo(1);
        FakeSupersetServer.Request stop = fake.requests().stream().filter(r -> r.path().equals(STOP)).findFirst()
                .orElseThrow();
        assertThat(JSON.std.mapFrom(stop.body())).containsEntry("client_id", run.id());
        assertThat(fake.executions()).isEqualTo(1);
        assertThat(fake.count("GET", "/api/v1/sqllab/results/")).isZero();
    }

    @Test
    void aStopBeforeTheServerAcceptedTheQueryReachesItAfterTheAcceptance() throws Exception {
        SqlRun run = SqlRun.in(TestSuperset.FLEET, null, "fahrten", "SELECT * FROM artikel", LIMIT);
        // Der Nutzer bricht ab, sobald die Oberfläche „läuft“ zeigt: noch bevor die Abfrage beim Server ist.
        assertThatThrownBy(() -> executor.execute(run, now -> {
            progress.add(now);
            if (progress.size() == 1) {
                try {
                    executor.stop(run);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
                assertThat(fake.count("POST", STOP)).as("vor der Annahme geht nichts hinaus").isZero();
            }
        })).isInstanceOfSatisfying(SqlLabException.class,
                e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.STOPPED));

        assertThat(fake.count("POST", STOP)).isEqualTo(1);
        assertThat(fake.executions()).isEqualTo(1);
        assertThat(fake.count("GET", "/api/v1/sqllab/results/")).isZero();
    }

    @Test
    void endsWaitingWhenTheThreadIsInterrupted() throws Exception {
        SqlLabConnection interrupted = TestSuperset.connect(fake, time -> {
            throw new InterruptedException();
        }, SupersetLogin.none());
        try {
            assertThatThrownBy(() -> interrupted.executor().execute(
                    SqlRun.in(TestSuperset.FLEET, null, "fahrten", "SELECT 1", LIMIT), progress::add))
                    .isInstanceOfSatisfying(SqlLabException.class,
                            e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.STOPPED));
        } finally {
            // Der Abbruch setzt die Unterbrechung des Threads wieder; für die nächsten Tests zurücknehmen.
            Thread.interrupted();
            interrupted.close();
        }
    }

    @Test
    void readsTheStatesSupersetKnows() {
        assertThat(SupersetExecutor.state("pending")).isEqualTo(SqlRunState.PENDING);
        assertThat(SupersetExecutor.state("scheduled")).isEqualTo(SqlRunState.PENDING);
        assertThat(SupersetExecutor.state("running")).isEqualTo(SqlRunState.RUNNING);
        assertThat(SupersetExecutor.state("fetching")).isEqualTo(SqlRunState.FETCHING);
        assertThat(SupersetExecutor.state("SUCCESS")).isEqualTo(SqlRunState.SUCCESS);
        assertThat(SupersetExecutor.state("failed")).isEqualTo(SqlRunState.FAILED);
        assertThat(SupersetExecutor.state("stopped")).isEqualTo(SqlRunState.STOPPED);
        assertThat(SupersetExecutor.state("timed_out")).isEqualTo(SqlRunState.TIMED_OUT);
        assertThat(SupersetExecutor.state("etwas_neues")).isEqualTo(SqlRunState.RUNNING);
        assertThat(SupersetExecutor.state(null)).isEqualTo(SqlRunState.RUNNING);
    }
}
