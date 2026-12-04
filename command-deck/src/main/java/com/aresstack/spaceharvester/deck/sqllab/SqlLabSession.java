package com.aresstack.spaceharvester.deck.sqllab;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Eine SQL-Lab-Sitzung des Command Deck: Zustand der Verbindung, der Katalog zum Erkunden und die eine Ausführung,
 * die gerade läuft. {@link #run} ist der einzige Weg zum {@link SqlExecutor}; er verlangt eine ausdrückliche
 * Nutzeraktion ({@link UserActionCheck}) und startet sonst nichts.
 */
public final class SqlLabSession {

    private final String id;
    private final SqlLabProfile profile;
    private final SqlLabServer server;
    private final Executor background;
    private final UserActionCheck userAction;
    private final List<Consumer<SqlLabSession>> observers = new CopyOnWriteArrayList<>();
    private final Object runLock = new Object();
    private final Object connectLock = new Object();
    private final SqlCatalog watchedCatalog = new WatchedCatalog();
    private volatile SqlLabState state = SqlLabState.CONNECTING;
    private volatile String failure;
    private volatile String step;
    private volatile SqlLabConnection connection;
    /** Der laufende Verbindungsversuch; ein überholter Versuch (getrennt, neu verbunden) verwirft sein Ergebnis. */
    private Object attempt;
    private Thread connecting;
    private volatile List<SqlDatabase> databases = List.of();
    private volatile SqlRun running;
    private volatile SqlProgress progress;
    private volatile boolean stopRequested;
    private volatile String stopProblem;
    private volatile SqlRunReport lastRun;

    SqlLabSession(String id, SqlLabProfile profile, SqlLabServer server, Executor background,
                  UserActionCheck userAction) {
        this.id = id;
        this.profile = profile;
        this.server = server;
        this.background = background;
        this.userAction = userAction;
    }

    public String id() {
        return id;
    }

    public SqlLabProfile profile() {
        return profile;
    }

    public SqlLabState state() {
        return state;
    }

    /** Grund, solange die Sitzung im Zustand FAILED oder LOGIN_REQUIRED ist. */
    public Optional<String> failure() {
        SqlLabState now = state;
        return now == SqlLabState.FAILED || now == SqlLabState.LOGIN_REQUIRED ? Optional.ofNullable(failure)
                : Optional.empty();
    }

    /** Was beim Verbinden gerade geschieht (ein Schritt der Anmeldung), solange verbunden wird. */
    public Optional<String> step() {
        return state == SqlLabState.CONNECTING ? Optional.ofNullable(step) : Optional.empty();
    }

    /** Der Katalog zum Erkunden, sobald verbunden. Er kann nichts ausführen. */
    public Optional<SqlCatalog> catalog() {
        return connection == null ? Optional.empty() : Optional.of(watchedCatalog);
    }

    /** Die Datenbankverbindungen, wie sie beim Verbinden gelesen wurden (oder zuletzt mit {@link #databases(List)}). */
    public List<SqlDatabase> databases() {
        return databases;
    }

    /** Übernimmt eine neu gelesene Liste der Datenbankverbindungen (Aktualisieren im Objektbrowser). */
    public void databases(List<SqlDatabase> fresh) {
        databases = List.copyOf(fresh);
        changed();
    }

    /** Meldet jede Änderung (Zustand, Zwischenstand und Ende einer Ausführung), im Thread der Änderung. */
    public void observe(Consumer<SqlLabSession> observer) {
        observers.add(Objects.requireNonNull(observer, "observer"));
    }

    /** Die Ausführung, die gerade läuft. */
    public Optional<SqlRun> running() {
        return Optional.ofNullable(running);
    }

    /** Zwischenstand der laufenden Ausführung. */
    public Optional<SqlProgress> progress() {
        return running == null ? Optional.empty() : Optional.ofNullable(progress);
    }

    /** Was aus der letzten Ausführung des Nutzers geworden ist. */
    public Optional<SqlRunReport> lastRun() {
        return Optional.ofNullable(lastRun);
    }

    /**
     * Führt eine Abfrage im Hintergrund aus; Zwischenstände und das Ende meldet die Sitzung ihren Beobachtern. Nur
     * aus einer ausdrücklichen Nutzeraktion heraus aufrufen (Klick auf „Ausführen“, Tastenkürzel).
     *
     * @throws NotUserTriggeredException wenn gerade keine Nutzeraktion verarbeitet wird; es wird nichts ausgeführt
     * @throws IllegalStateException     wenn die Sitzung nicht verbunden ist oder schon eine Ausführung läuft
     */
    public void run(SqlRun run) {
        Objects.requireNonNull(run, "run");
        if (!userAction.userIsActing()) {
            throw new NotUserTriggeredException();
        }
        SqlLabConnection open = connection;
        if (open == null || state != SqlLabState.CONNECTED) {
            throw new IllegalStateException("Nicht verbunden");
        }
        synchronized (runLock) {
            if (running != null) {
                throw new IllegalStateException("Es läuft schon eine Abfrage");
            }
            running = run;
            stopRequested = false;
            stopProblem = null;
            progress = new SqlProgress(SqlRunState.PENDING, 0);
        }
        changed();
        SqlExecutor executor = open.executor();
        background.execute(() -> execute(executor, run));
    }

    /** Bricht die laufende Ausführung ab; ohne laufende Ausführung geschieht nichts. */
    public void stop() {
        SqlRun current = running;
        SqlLabConnection open = connection;
        if (current == null || open == null) {
            return;
        }
        stopRequested = true;
        SqlExecutor executor = open.executor();
        background.execute(() -> {
            try {
                executor.stop(current);
            } catch (IOException | RuntimeException e) {
                // Der Abbruch selbst ist gescheitert: Die Ausführung läuft weiter und meldet ihr Ende selbst.
                stopRequested = false;
                stopProblem = SqlLabSessions.describe(e);
                changed();
            }
        });
    }

    /** Warum der letzte Abbruch nicht beim Server ankam; leer, wenn er ankam oder keiner verlangt war. */
    public Optional<String> stopProblem() {
        return Optional.ofNullable(stopProblem);
    }

    /** Ob für die laufende Ausführung ein Abbruch verlangt ist. */
    public boolean stopping() {
        return running != null && stopRequested;
    }

    /**
     * Verbindet neu, mit neuer Anmeldung: nach einem Fehler, nach abgelaufener Anmeldung oder nach dem Trennen. Die
     * Sitzung bleibt dieselbe, also auch alles, was die Oberfläche an ihr hält (Entwürfe im Editor). Während
     * verbunden wird, geschieht nichts.
     *
     * @throws IllegalStateException wenn noch eine Abfrage läuft
     */
    public void reconnect() {
        if (running != null) {
            throw new IllegalStateException("Es läuft noch eine Abfrage");
        }
        synchronized (connectLock) {
            if (attempt != null) {
                return;
            }
        }
        release();
        connect();
    }

    /**
     * Trennt; danach liefert die Sitzung keinen Katalog mehr und führt nichts aus. Ein laufendes Verbinden (auch
     * eine Anmeldung, die auf den Nutzer wartet) bricht ab; eine Verbindung, die danach noch zustande kommt, wird
     * geschlossen und nie gezeigt.
     */
    public void disconnect() {
        synchronized (connectLock) {
            attempt = null;
            if (connecting != null) {
                connecting.interrupt();
            }
        }
        release();
        if (state != SqlLabState.FAILED) {
            change(SqlLabState.DISCONNECTED, null);
        }
    }

    /** Verbindet im Hintergrund und liest dabei die Datenbankverbindungen. */
    void connect() {
        Object mine = new Object();
        synchronized (connectLock) {
            attempt = mine;
        }
        step = null;
        change(SqlLabState.CONNECTING, null);
        background.execute(() -> connect(mine));
    }

    private void connect(Object mine) {
        synchronized (connectLock) {
            if (attempt != mine) {
                return;
            }
            connecting = Thread.currentThread();
        }
        SqlLabConnection open = null;
        List<SqlDatabase> found = List.of();
        Exception problem = null;
        try {
            open = server.connect(profile, hint -> {
                step = hint;
                changed();
            });
            found = open.catalog().databases();
        } catch (IOException | RuntimeException e) {
            problem = e;
        }
        boolean current;
        synchronized (connectLock) {
            current = attempt == mine;
            if (current) {
                attempt = null;
                // Das Ergebnis gilt unter derselben Sperre, unter der das Trennen den Versuch verwirft: Entweder ist
                // der Versuch schon verworfen (dann wird die Verbindung unten geschlossen), oder das Trennen findet
                // die Verbindung vor und schließt sie. Dazwischen gibt es nichts.
                if (problem == null) {
                    connection = open;
                    databases = List.copyOf(found);
                    state = SqlLabState.CONNECTED;
                    failure = null;
                } else {
                    // Erst den Grund, dann den Zustand: Wer FAILED liest, findet den Grund schon vor.
                    failure = SqlLabSessions.describe(problem);
                    state = SqlLabState.FAILED;
                }
            }
            connecting = null;
            // Ein Abbruch, der diesen Thread unterbrochen hat, soll die nächste Aufgabe des Threads nicht treffen.
            Thread.interrupted();
        }
        if (open != null && (!current || problem != null)) {
            open.close();
        }
        if (current) {
            changed();
        }
    }

    private void release() {
        SqlLabConnection open = connection;
        connection = null;
        if (open != null) {
            open.close();
        }
    }

    private void change(SqlLabState next, String reason) {
        failure = reason;
        state = next;
        changed();
    }

    /** Fehlt die Anmeldung, sagt es die Sitzung allen: Die Oberfläche bietet dann das erneute Anmelden an. */
    private void noticed(SqlLabException problem) {
        if (problem.reason() == SqlLabException.Reason.LOGIN_REQUIRED && state == SqlLabState.CONNECTED) {
            change(SqlLabState.LOGIN_REQUIRED, problem.getMessage());
        }
    }

    private void execute(SqlExecutor executor, SqlRun run) {
        Instant started = Instant.now();
        long begin = System.nanoTime();
        SqlRunReport report;
        SqlLabException known = null;
        try {
            SqlResult result = executor.execute(run, now -> {
                progress = now;
                changed();
            });
            report = report(run, SqlRunState.SUCCESS, result, null, started, begin);
        } catch (SqlLabException e) {
            known = e;
            report = report(run, endState(e.reason()), null, e.getMessage(), started, begin);
        } catch (IOException | RuntimeException e) {
            report = report(run, stopRequested ? SqlRunState.STOPPED : SqlRunState.FAILED, null,
                    SqlLabSessions.describe(e), started, begin);
        }
        synchronized (runLock) {
            lastRun = report;
            running = null;
            progress = null;
            stopRequested = false;
        }
        if (known != null) {
            noticed(known);
        }
        changed();
    }

    /** Ein verlangter Abbruch ist ein Abbruch, auch wenn der Server ihn als Fehler der Abfrage meldet. */
    private SqlRunState endState(SqlLabException.Reason reason) {
        if (stopRequested || reason == SqlLabException.Reason.STOPPED) {
            return SqlRunState.STOPPED;
        }
        return reason == SqlLabException.Reason.TIMED_OUT ? SqlRunState.TIMED_OUT : SqlRunState.FAILED;
    }

    private static SqlRunReport report(SqlRun run, SqlRunState state, SqlResult result, String error, Instant started,
                                       long begin) {
        return new SqlRunReport(run, state, result, error, started, Duration.ofNanos(System.nanoTime() - begin));
    }

    private void changed() {
        observers.forEach(observer -> observer.accept(this));
    }

    /** Ein Aufruf des Katalogs. */
    @FunctionalInterface
    private interface Reading<T> {
        T from(SqlCatalog catalog) throws IOException;
    }

    /**
     * Der Katalog der offenen Verbindung, wie ihn Oberfläche und Chat bekommen: liest nur, und meldet der Sitzung,
     * wenn die Anmeldung fehlt.
     */
    private final class WatchedCatalog implements SqlCatalog {

        private <T> T read(Reading<T> reading) throws IOException {
            SqlLabConnection open = connection;
            if (open == null) {
                throw new SqlLabException(SqlLabException.Reason.UNREACHABLE, "Nicht verbunden");
            }
            try {
                return reading.from(open.catalog());
            } catch (SqlLabException e) {
                noticed(e);
                throw e;
            }
        }

        @Override
        public List<SqlDatabase> databases() throws IOException {
            return read(SqlCatalog::databases);
        }

        @Override
        public List<String> catalogs(int databaseId, boolean refresh) throws IOException {
            return read(catalog -> catalog.catalogs(databaseId, refresh));
        }

        @Override
        public List<String> schemas(int databaseId, String catalogName, boolean refresh) throws IOException {
            return read(catalog -> catalog.schemas(databaseId, catalogName, refresh));
        }

        @Override
        public List<SqlTable> tables(SqlSchemaRef schema, boolean refresh) throws IOException {
            return read(catalog -> catalog.tables(schema, refresh));
        }

        @Override
        public SqlTableStructure table(SqlSchemaRef schema, String table) throws IOException {
            return read(catalog -> catalog.table(schema, table));
        }

        @Override
        public SqlDatasetPage datasets(String nameContains, int page) throws IOException {
            return read(catalog -> catalog.datasets(nameContains, page));
        }

        @Override
        public SqlDatasetDetails dataset(int datasetId) throws IOException {
            return read(catalog -> catalog.dataset(datasetId));
        }
    }
}
