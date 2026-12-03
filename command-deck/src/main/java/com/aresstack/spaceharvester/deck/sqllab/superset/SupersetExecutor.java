package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.deck.sqllab.SqlExecutor;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.deck.sqllab.SqlProgress;
import com.aresstack.spaceharvester.deck.sqllab.SqlResult;
import com.aresstack.spaceharvester.deck.sqllab.SqlRun;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunState;
import com.aresstack.spaceharvester.superset.client.ApiClient;
import com.aresstack.spaceharvester.superset.client.ApiException;
import com.aresstack.spaceharvester.superset.client.ApiResponse;
import com.aresstack.spaceharvester.superset.client.api.QueriesApi;
import com.aresstack.spaceharvester.superset.client.api.SqlLabApi;
import com.aresstack.spaceharvester.superset.client.model.ExecutePayloadSchema;
import com.aresstack.spaceharvester.superset.client.model.QueryExecutionResponseSchema;
import com.aresstack.spaceharvester.superset.client.model.QueryRestApiGet;
import com.aresstack.spaceharvester.superset.client.model.QueryResult;
import com.aresstack.spaceharvester.superset.client.model.SqlLabGetResultsSchema;
import com.aresstack.spaceharvester.superset.client.model.StopQuerySchema;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Führt SQL über {@code POST /api/v1/sqllab/execute/} aus. Antwortet der Server sofort mit dem Ergebnis (HTTP 200),
 * ist die Ausführung damit fertig. Nimmt er sie nur an (HTTP 202, die Datenbank führt im Hintergrund aus), fragt der
 * Executor den Zustand der Abfrage ab, bis sie endet, und holt das Ergebnis über
 * {@code GET /api/v1/sqllab/results/}. Superset meldet das Ende einer Abfrage nicht von sich aus; deshalb die
 * Nachfragen, in wachsenden Abständen und nur, solange eine vom Nutzer gestartete Abfrage läuft (ADR 0051).
 */
final class SupersetExecutor implements SqlExecutor {

    /** Wartet zwischen zwei Nachfragen; in Tests ohne echte Wartezeit. */
    @FunctionalInterface
    interface Pause {
        void pause(Duration time) throws InterruptedException;
    }

    /** Abstand vor der ersten Nachfrage nach dem Zustand einer angenommenen Abfrage. */
    static final Duration FIRST_WAIT = Duration.ofMillis(500);
    /** Größter Abstand zwischen zwei Nachfragen. */
    static final Duration LONGEST_WAIT = Duration.ofSeconds(5);
    /** Jeder Abstand ist um diesen Faktor länger als der vorige, bis {@link #LONGEST_WAIT}. */
    private static final double WAIT_GROWTH = 1.5;
    private static final int ACCEPTED = 202;
    private static final int DONE = 100;

    private final SqlLabApi sqlLab;
    private final QueriesApi queries;
    /** Abfragen, die der Server angenommen hat und die noch laufen; nur sie kann ein Abbruch beim Server erreichen. */
    private final Set<String> accepted = ConcurrentHashMap.newKeySet();
    /** Abbrüche, die verlangt wurden, bevor der Server die Abfrage kannte; sie gehen nach der Annahme hinaus. */
    private final Set<String> stopBeforeAccepted = ConcurrentHashMap.newKeySet();
    private final Pause pause;

    /** @param client Zugang, der nur ausführen, Zustand lesen, Ergebnis holen und abbrechen darf */
    SupersetExecutor(ApiClient client, Pause pause) {
        this.sqlLab = new SqlLabApi(client);
        this.queries = new QueriesApi(client);
        this.pause = pause;
    }

    @Override
    public SqlResult execute(SqlRun run, Consumer<SqlProgress> watch) throws IOException {
        ExecutePayloadSchema payload = new ExecutePayloadSchema()
                .databaseId(run.databaseId())
                .catalog(run.catalog())
                .schema(run.schema())
                .sql(run.sql())
                .clientId(run.id())
                .queryLimit(run.rowLimit())
                .runAsync(run.async());
        watch.accept(new SqlProgress(SqlRunState.RUNNING, 0));
        ApiResponse<QueryExecutionResponseSchema> answer;
        try {
            answer = sqlLab.apiV1SqllabExecutePostWithHttpInfo(payload);
        } catch (ApiException e) {
            throw SupersetErrors.translate("Abfrage", e);
        }
        QueryExecutionResponseSchema body = answer.getData();
        if (body == null) {
            throw new SqlLabException(Reason.UNREACHABLE, "Abfrage: Die Antwort des Servers war leer");
        }
        if (answer.getStatusCode() != ACCEPTED) {
            stopBeforeAccepted.remove(run.id());
            watch.accept(new SqlProgress(SqlRunState.SUCCESS, DONE));
            return result(body);
        }
        int queryId = queryId(body);
        String resultsKey;
        try {
            if (accept(run)) {
                try {
                    stopNow(run);
                } catch (IOException notArrived) {
                    // Der nachgeschickte Abbruch kam nicht an: Die Abfrage läuft beim Server weiter, also weiter
                    // verfolgen, bis sie endet, statt sie als abgebrochen auszugeben.
                }
            }
            resultsKey = awaitEnd(queryId, watch);
        } finally {
            accepted.remove(run.id());
            stopBeforeAccepted.remove(run.id());
        }
        watch.accept(new SqlProgress(SqlRunState.FETCHING, DONE));
        try {
            QueryExecutionResponseSchema fetched = sqlLab.apiV1SqllabResultsGet(
                    new SqlLabGetResultsSchema().key(resultsKey));
            watch.accept(new SqlProgress(SqlRunState.SUCCESS, DONE));
            return result(fetched);
        } catch (ApiException e) {
            throw SupersetErrors.translate("Ergebnis holen", e);
        }
    }

    @Override
    public void stop(SqlRun run) throws IOException {
        synchronized (accepted) {
            // Synchron ausgeführte Abfragen nimmt der Server nie gesondert an; sie bricht er sofort ab.
            if (run.async() && !accepted.contains(run.id())) {
                // Der Server kennt die Abfrage noch nicht, ein Abbruch ginge ins Leere: Er geht nach der Annahme hinaus.
                stopBeforeAccepted.add(run.id());
                return;
            }
        }
        stopNow(run);
    }

    /** Merkt die Abfrage als angenommen; liefert, ob schon vorher ein Abbruch verlangt war. */
    private boolean accept(SqlRun run) {
        synchronized (accepted) {
            accepted.add(run.id());
            return stopBeforeAccepted.remove(run.id());
        }
    }

    private void stopNow(SqlRun run) throws IOException {
        try {
            queries.apiV1QueryStopPost(new StopQuerySchema().clientId(run.id()));
        } catch (ApiException e) {
            throw SupersetErrors.translate("Abfrage abbrechen", e);
        }
    }

    /** Wartet, bis die angenommene Abfrage endet, und liefert den Schlüssel ihres Ergebnisses. */
    private String awaitEnd(int queryId, Consumer<SqlProgress> watch) throws IOException {
        Duration wait = FIRST_WAIT;
        while (true) {
            try {
                pause.pause(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SqlLabException(Reason.STOPPED, "Abfrage: abgebrochen", e);
            }
            QueryRestApiGet query;
            try {
                query = queries.apiV1QueryPkGet(queryId, null).getResult();
            } catch (ApiException e) {
                throw SupersetErrors.translate("Zustand der Abfrage lesen", e);
            }
            SqlRunState state = state(query == null ? null : query.getStatus());
            int percent = query == null || query.getProgress() == null ? 0 : query.getProgress();
            switch (state) {
                case SUCCESS -> {
                    if (query.getResultsKey() == null || query.getResultsKey().isBlank()) {
                        throw new SqlLabException(Reason.SERVER, "Abfrage: Der Server hat kein Ergebnis abgelegt "
                                + "(Ergebnisspeicher für Hintergrundabfragen nicht eingerichtet?)");
                    }
                    return query.getResultsKey();
                }
                case FAILED -> throw new SqlLabException(Reason.REJECTED, "Abfrage: " + reason(query));
                case STOPPED -> throw new SqlLabException(Reason.STOPPED, "Abfrage: abgebrochen");
                case TIMED_OUT -> throw new SqlLabException(Reason.TIMED_OUT, "Abfrage: " + reason(query));
                default -> watch.accept(new SqlProgress(state, percent));
            }
            wait = longer(wait);
        }
    }

    static Duration longer(Duration wait) {
        Duration next = Duration.ofMillis(Math.round(wait.toMillis() * WAIT_GROWTH));
        return next.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : next;
    }

    private static String reason(QueryRestApiGet query) {
        String message = query == null ? null : query.getErrorMessage();
        return message == null || message.isBlank() ? "vom Server ohne Grund beendet" : message.strip();
    }

    private static int queryId(QueryExecutionResponseSchema accepted) throws SqlLabException {
        QueryResult query = accepted.getQuery();
        Integer id = query != null && query.getQueryId() != null ? query.getQueryId() : accepted.getQueryId();
        if (id == null) {
            throw new SqlLabException(Reason.UNREACHABLE,
                    "Abfrage: Der Server hat die Abfrage angenommen, aber keine Kennung genannt");
        }
        return id;
    }

    /** Zustände, wie Superset sie nennt. Unbekanntes gilt als laufend, damit eine neue Fassung nichts abbricht. */
    static SqlRunState state(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "pending", "scheduled" -> SqlRunState.PENDING;
            case "fetching" -> SqlRunState.FETCHING;
            case "success" -> SqlRunState.SUCCESS;
            case "failed" -> SqlRunState.FAILED;
            case "stopped" -> SqlRunState.STOPPED;
            case "timed_out" -> SqlRunState.TIMED_OUT;
            default -> SqlRunState.RUNNING;
        };
    }

    /** Spalten und Zeilen aus der Antwort; jede Zeile kommt als Objekt nach Spaltennamen. */
    private static SqlResult result(QueryExecutionResponseSchema answer) throws SqlLabException {
        if (answer == null) {
            throw new SqlLabException(Reason.UNREACHABLE, "Abfrage: Die Antwort des Servers war leer");
        }
        List<SqlResult.Column> columns = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Object entry : answer.getColumns() == null ? List.of() : answer.getColumns()) {
            if (entry instanceof Map<?, ?> column) {
                Object name = column.get("column_name") != null ? column.get("column_name") : column.get("name");
                names.add(name == null ? "" : name.toString());
                columns.add(new SqlResult.Column(names.getLast(), column.get("type") == null ? ""
                        : column.get("type").toString(), Boolean.TRUE.equals(column.get("is_dttm"))));
            }
        }
        List<List<Object>> rows = new ArrayList<>();
        for (Object entry : answer.getData() == null ? List.of() : answer.getData()) {
            if (entry instanceof Map<?, ?> values) {
                List<Object> row = new ArrayList<>(names.size());
                for (String name : names) {
                    row.add(values.get(name));
                }
                rows.add(row);
            }
        }
        QueryResult query = answer.getQuery();
        int limit = query == null || query.getLimit() == null ? 0 : query.getLimit();
        return new SqlResult(columns, rows, query == null ? "" : query.getExecutedSql(), limit,
                limit > 0 && rows.size() >= limit);
    }
}
