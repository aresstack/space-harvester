package com.aresstack.spaceharvester.deck.sqllab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Die Sitzung führt nur aus, wenn der Nutzer es gerade verlangt, und immer nur eine Abfrage. */
class SqlLabSessionTest {

    private static final Duration PATIENCE = Duration.ofSeconds(10);
    private static final SqlLabProfile PROFILE = SqlLabProfile.fromAddress("superset.example.org");
    private static final SqlDatabase DATABASE = new SqlDatabase(1, "Lager", "postgresql", false, false);
    private static final int LIMIT = 100;

    private final ExecutorService background = Executors.newCachedThreadPool();
    private final AtomicBoolean userActs = new AtomicBoolean(true);
    private final ScriptedServer server = new ScriptedServer();
    private final SqlLabSessions sessions = new SqlLabSessions(server, background, userActs::get);

    @AfterEach
    void stop() {
        background.shutdownNow();
    }

    @Test
    void connectsAndReadsTheDatabases() throws Exception {
        SqlLabSession session = connected();

        assertThat(session.databases()).containsExactly(DATABASE);
        assertThat(session.catalog()).isPresent();
        assertThat(session.failure()).isEmpty();
    }

    @Test
    void refusesToExecuteWithoutAUserAction() throws Exception {
        SqlLabSession session = connected();
        userActs.set(false);

        assertThatThrownBy(() -> session.run(run("SELECT 1"))).isInstanceOf(NotUserTriggeredException.class);

        assertThat(server.executed).isEmpty();
        assertThat(session.running()).isEmpty();
        assertThat(session.lastRun()).isEmpty();
    }

    @Test
    void executesOnAUserActionAndReportsTheResult() throws Exception {
        SqlLabSession session = connected();
        List<SqlRunState> seen = new CopyOnWriteArrayList<>();
        session.observe(changed -> changed.progress().ifPresent(progress -> seen.add(progress.state())));

        session.run(run("SELECT 1"));
        await(() -> session.lastRun().isPresent());

        SqlRunReport report = session.lastRun().orElseThrow();
        assertThat(report.state()).isEqualTo(SqlRunState.SUCCESS);
        assertThat(report.resultIfAny().orElseThrow().rows()).containsExactly(List.of(1));
        assertThat(report.run().sql()).isEqualTo("SELECT 1");
        assertThat(server.executed).containsExactly("SELECT 1");
        assertThat(seen).contains(SqlRunState.PENDING, SqlRunState.RUNNING);
        assertThat(session.running()).isEmpty();
    }

    @Test
    void runsOnlyOneQueryAtATime() throws Exception {
        SqlLabSession session = connected();
        server.hold = new CountDownLatch(1);

        session.run(run("SELECT 1"));

        assertThatThrownBy(() -> session.run(run("SELECT 2"))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("läuft schon");
        server.hold.countDown();
        await(() -> session.lastRun().isPresent());
        assertThat(server.executed).containsExactly("SELECT 1");
    }

    @Test
    void stopsTheRunningQuery() throws Exception {
        SqlLabSession session = connected();
        server.hold = new CountDownLatch(1);
        session.run(run("SELECT pg_sleep(60)"));
        await(() -> !server.executed.isEmpty());

        session.stop();
        await(() -> session.lastRun().isPresent());

        assertThat(server.stopped).hasSize(1);
        assertThat(session.lastRun().orElseThrow().state()).isEqualTo(SqlRunState.STOPPED);
        assertThat(session.stopping()).isFalse();
    }

    @Test
    void reportsAFailedQueryWithTheReasonOfTheServer() throws Exception {
        SqlLabSession session = connected();
        server.failure = new SqlLabException(SqlLabException.Reason.REJECTED, "Abfrage: relation fehlt");

        session.run(run("SELECT * FROM fehlt"));
        await(() -> session.lastRun().isPresent());

        SqlRunReport report = session.lastRun().orElseThrow();
        assertThat(report.state()).isEqualTo(SqlRunState.FAILED);
        assertThat(report.error()).isEqualTo("Abfrage: relation fehlt");
        assertThat(report.resultIfAny()).isEmpty();
        assertThat(session.state()).isEqualTo(SqlLabState.CONNECTED);
    }

    @Test
    void asksForANewLoginWhenTheServerNoLongerKnowsTheUser() throws Exception {
        SqlLabSession session = connected();
        server.catalogFailure = new SqlLabException(SqlLabException.Reason.LOGIN_REQUIRED, "Anmeldung abgelaufen");

        assertThatThrownBy(() -> session.catalog().orElseThrow().databases()).isInstanceOf(SqlLabException.class);

        assertThat(session.state()).isEqualTo(SqlLabState.LOGIN_REQUIRED);
        assertThat(session.failure()).contains("Anmeldung abgelaufen");
        assertThatThrownBy(() -> session.run(run("SELECT 1"))).isInstanceOf(IllegalStateException.class);
        assertThat(server.executed).isEmpty();

        server.catalogFailure = null;
        session.reconnect();
        await(() -> session.state() == SqlLabState.CONNECTED);
        assertThat(server.connects.get()).isEqualTo(2);
        assertThat(server.closed.get()).isEqualTo(1);
    }

    @Test
    void doesNotRepeatAQueryThatFailedForAMissingLogin() throws Exception {
        SqlLabSession session = connected();
        server.failure = new SqlLabException(SqlLabException.Reason.LOGIN_REQUIRED, "Anmeldung abgelaufen");

        session.run(run("SELECT 1"));
        await(() -> session.lastRun().isPresent());
        server.failure = null;
        session.reconnect();
        await(() -> session.state() == SqlLabState.CONNECTED);

        assertThat(server.executed).containsExactly("SELECT 1");
        assertThat(session.lastRun().orElseThrow().state()).isEqualTo(SqlRunState.FAILED);
    }

    @Test
    void showsTheStepsOfTheLoginWhileConnecting() throws Exception {
        server.loginHold = new CountDownLatch(1);
        SqlLabSession session = sessions.open(PROFILE);

        await(() -> session.step().isPresent());
        assertThat(session.state()).isEqualTo(SqlLabState.CONNECTING);
        assertThat(session.step()).contains("Anmeldung läuft");

        server.loginHold.countDown();
        await(() -> session.state() == SqlLabState.CONNECTED);
        assertThat(session.step()).isEmpty();
    }

    @Test
    void cancelsALoginThatStillWaits() throws Exception {
        server.loginHold = new CountDownLatch(1);
        SqlLabSession session = sessions.open(PROFILE);
        await(() -> session.step().isPresent());

        sessions.close(session);

        await(() -> server.interrupted.get());
        assertThat(session.state()).isEqualTo(SqlLabState.DISCONNECTED);
        assertThat(session.catalog()).isEmpty();
        assertThat(sessions.all()).isEmpty();
    }

    @Test
    void closesAConnectionThatArrivesAfterTheUserDisconnected() throws Exception {
        server.databasesHold = new CountDownLatch(1);
        SqlLabSession session = sessions.open(PROFILE);
        await(() -> server.readingDatabases.get());

        sessions.close(session);
        server.databasesHold.countDown();

        await(() -> server.closed.get() == 1);
        assertThat(session.state()).isEqualTo(SqlLabState.DISCONNECTED);
        assertThat(session.catalog()).as("die verspätete Verbindung wird nie gezeigt").isEmpty();
        assertThat(session.databases()).isEmpty();
    }

    @Test
    void reportsWhyConnectingFailed() throws Exception {
        server.connectFailure = new SqlLabException(SqlLabException.Reason.UNREACHABLE, "Server nicht erreichbar");
        SqlLabSession session = sessions.open(PROFILE);

        await(() -> session.state() == SqlLabState.FAILED);

        assertThat(session.failure()).contains("Server nicht erreichbar");
        assertThat(session.catalog()).isEmpty();
    }

    @Test
    void offersTheLoginsOfTheServer() {
        assertThat(sessions.logins()).containsExactly(new SqlLabLogin("none", "Ohne Anmeldung"));
    }

    private SqlLabSession connected() throws Exception {
        SqlLabSession session = sessions.open(PROFILE);
        await(() -> session.state() == SqlLabState.CONNECTED);
        return session;
    }

    private static SqlRun run(String sql) {
        return SqlRun.in(DATABASE, null, "lager", sql, LIMIT);
    }

    private interface Condition {
        boolean holds() throws Exception;
    }

    private static void await(Condition condition) throws Exception {
        long end = System.nanoTime() + PATIENCE.toNanos();
        while (!condition.holds()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("Bedingung nicht eingetreten");
            }
            TimeUnit.MILLISECONDS.sleep(2);
        }
    }

    /** Ein Server im Speicher, der tut, was der Test ihm sagt. */
    private static final class ScriptedServer implements SqlLabServer {

        private final List<String> executed = new CopyOnWriteArrayList<>();
        private final List<String> stopped = new CopyOnWriteArrayList<>();
        private final AtomicInteger connects = new AtomicInteger();
        private final AtomicInteger closed = new AtomicInteger();
        private final AtomicBoolean interrupted = new AtomicBoolean();
        private volatile CountDownLatch hold;
        private volatile CountDownLatch loginHold;
        /** Hält das Lesen der Datenbanken beim Verbinden an, auch über einen Abbruch hinweg. */
        private volatile CountDownLatch databasesHold;
        private final AtomicBoolean readingDatabases = new AtomicBoolean();
        private volatile SqlLabException failure;
        private volatile SqlLabException catalogFailure;
        private volatile SqlLabException connectFailure;
        private volatile boolean stopRequested;

        @Override
        public List<SqlLabLogin> logins() {
            return List.of(new SqlLabLogin("none", "Ohne Anmeldung"));
        }

        @Override
        public SqlLabConnection connect(SqlLabProfile profile, Consumer<String> step) throws IOException {
            connects.incrementAndGet();
            if (connectFailure != null) {
                throw connectFailure;
            }
            CountDownLatch login = loginHold;
            if (login != null) {
                step.accept("Anmeldung läuft");
                try {
                    login.await();
                } catch (InterruptedException e) {
                    interrupted.set(true);
                    Thread.currentThread().interrupt();
                    throw new IOException("Anmeldung abgebrochen", e);
                }
            }
            return new SqlLabConnection() {
                @Override
                public String label() {
                    return profile.label();
                }

                @Override
                public SqlCatalog catalog() {
                    return new ScriptedCatalog();
                }

                @Override
                public SqlExecutor executor() {
                    return new ScriptedExecutor();
                }

                @Override
                public void close() {
                    closed.incrementAndGet();
                }
            };
        }

        private final class ScriptedExecutor implements SqlExecutor {

            @Override
            public SqlResult execute(SqlRun run, Consumer<SqlProgress> watch) throws IOException {
                executed.add(run.sql());
                watch.accept(new SqlProgress(SqlRunState.RUNNING, 0));
                CountDownLatch waiting = hold;
                if (waiting != null) {
                    try {
                        waiting.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException(e);
                    }
                }
                if (stopRequested) {
                    throw new SqlLabException(SqlLabException.Reason.STOPPED, "Abfrage: abgebrochen");
                }
                if (failure != null) {
                    throw failure;
                }
                return new SqlResult(List.of(new SqlResult.Column("eins", "INT", false)),
                        List.of(new ArrayList<>(List.of(1))), run.sql(), run.rowLimit(), false);
            }

            @Override
            public void stop(SqlRun run) {
                stopped.add(run.id());
                stopRequested = true;
                CountDownLatch waiting = hold;
                if (waiting != null) {
                    waiting.countDown();
                }
            }
        }

        private final class ScriptedCatalog implements SqlCatalog {

            @Override
            public List<SqlDatabase> databases() throws IOException {
                if (catalogFailure != null) {
                    throw catalogFailure;
                }
                CountDownLatch waiting = databasesHold;
                if (waiting != null) {
                    readingDatabases.set(true);
                    awaitDespiteInterrupts(waiting);
                }
                return List.of(DATABASE);
            }

            /** Wie ein Server, dessen Antwort trotz Abbruch noch ankommt. */
            private void awaitDespiteInterrupts(CountDownLatch waiting) {
                boolean interrupted = false;
                while (true) {
                    try {
                        waiting.await();
                        break;
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public List<String> catalogs(int databaseId, boolean refresh) {
                return List.of();
            }

            @Override
            public List<String> schemas(int databaseId, String catalog, boolean refresh) {
                return List.of("lager");
            }

            @Override
            public List<SqlTable> tables(SqlSchemaRef schema, boolean refresh) {
                return List.of();
            }

            @Override
            public SqlTableStructure table(SqlSchemaRef schema, String table) {
                return new SqlTableStructure(schema, table, List.of(), "");
            }

            @Override
            public SqlDatasetPage datasets(String nameContains, int page) {
                return new SqlDatasetPage(List.of(), 0);
            }

            @Override
            public SqlDatasetDetails dataset(int datasetId) throws IOException {
                throw new SqlLabException(SqlLabException.Reason.NOT_FOUND, "Dataset lesen: Nicht gefunden");
            }
        }
    }
}
