package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.fasterxml.jackson.jr.ob.JSON;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Nachbau der REST-API von Apache Superset für Tests und Bildschirmfotos (ADR 0051): Datenbankverbindungen,
 * Kataloge, Schemata, Tabellen, Tabellenstruktur, Datasets und SQL Lab (ausführen, Zustand, Ergebnis, abbrechen).
 * Die Antworten haben die Form, in der ein echter Server antwortet, auch dort, wo sie von der Spezifikation abweicht
 * (Zeitpunkte ohne Zeitzone, Schlüssel einer Spalte als Objekte). Alle Daten sind erfunden. Der Server führt kein
 * SQL aus: Er antwortet mit den hinterlegten Ergebnissen und merkt sich jede Anfrage, damit Tests zählen können, was
 * ankam.
 */
public final class FakeSupersetServer implements AutoCloseable {

    /** Führt sofort aus (HTTP 200 mit Ergebnis), ohne Kataloge. */
    public static final int WAREHOUSE = 1;
    public static final String WAREHOUSE_NAME = "Lagerverwaltung";
    /** Führt im Hintergrund aus (HTTP 202, Ergebnis über den Schlüssel), mit Katalogen. */
    public static final int FLEET = 2;
    public static final String FLEET_NAME = "Flottenlog";
    /** Nicht für SQL Lab freigegeben: darf in keiner Liste erscheinen. */
    public static final int HIDDEN = 3;
    public static final String HIDDEN_NAME = "Personalakten";
    public static final int STOCK_DATASET = 11;
    public static final int REVENUE_DATASET = 12;
    /** SQL mit diesem Wort lehnt der Server als fehlerhaft ab. */
    public static final String BROKEN_SQL = "FEHLER";
    public static final String BROKEN_SQL_MESSAGE = "relation \"fehler\" does not exist";
    /** Schema ohne Berechtigung (403). */
    public static final String FORBIDDEN_SCHEMA = "gesperrt";

    private static final int OK = 200;
    private static final int ACCEPTED = 202;
    private static final int BAD_REQUEST = 400;
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;
    private static final int NOT_FOUND = 404;
    private static final int FULL = 100;
    private static final int HALF = 50;
    private static final int GONE = 410;
    private static final int DEFAULT_LIMIT = 1000;
    private static final int FIRST_EXTRA_ID = 1000;
    private static final int FIRST_QUERY_ID = 40;
    /** Beginn und Ende einer Abfrage, wie Superset sie nennt: Millisekunden seit 1970 als Kommazahl. */
    private static final double STARTED_MILLIS = 1_777_629_599_000.0;
    private static final double ENDED_MILLIS = 1_777_629_600_123.456;
    private static final String NAIVE_TIME = "2026-05-01T10:00:00.123456";
    private static final String EXECUTE = "/api/v1/sqllab/execute/";
    private static final String RESULTS = "/api/v1/sqllab/results/";
    private static final String STOP = "/api/v1/query/stop";
    private static final Pattern DATABASE_PART = Pattern.compile("/api/v1/database/(\\d+)/(\\w+)/");
    private static final Pattern DATASET = Pattern.compile("/api/v1/dataset/(\\d+)");
    private static final Pattern QUERY = Pattern.compile("/api/v1/query/(\\d+)");

    /** Eine Anfrage, wie sie ankam. */
    public record Request(String method, String path, String query, Map<String, String> headers, String body) {

        /** Der Abfrageparameter {@code q} als Objekt; leer ohne. */
        public Map<String, Object> q() {
            return FakeSupersetServer.q(query);
        }
    }

    private record Canned(List<String> columns, List<String> types, List<List<Object>> rows) {
    }

    private record Ending(String status, String errorMessage) {
    }

    private static final class Running {
        private final int id;
        private final String clientId;
        private final String sql;
        private final int limit;
        private final AtomicInteger asked = new AtomicInteger();
        private volatile boolean stopped;

        Running(int id, String clientId, String sql, int limit) {
            this.id = id;
            this.clientId = clientId;
            this.sql = sql;
            this.limit = limit;
        }
    }

    /**
     * Sieht jede Anfrage vor dem Server und kann sie selbst beantworten: für Tests einer Anmeldung (Weiterleitung
     * zur Anmeldeseite, 401, abgelehntes CSRF-Token).
     */
    @FunctionalInterface
    public interface Guard {

        /**
         * @return {@code true}, wenn die Anfrage hier beantwortet wurde; sonst antwortet der Server wie gewohnt
         */
        boolean answered(HttpExchange exchange, Request request) throws IOException;
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Map<String, HttpHandler> routes = new ConcurrentHashMap<>();
    private final List<Guard> guards = new CopyOnWriteArrayList<>();
    private final Map<String, Canned> answers = new ConcurrentHashMap<>();
    private final Map<String, Ending> endings = new ConcurrentHashMap<>();
    private final Map<Integer, Running> queries = new ConcurrentHashMap<>();
    private final AtomicInteger queryIds = new AtomicInteger(FIRST_QUERY_ID);
    private volatile String bearer;
    private volatile int statesBeforeSuccess = 2;
    private volatile int extraDatabases;
    private volatile int extraDatasets;
    private volatile String basePath = "";

    public FakeSupersetServer() {
        this("");
    }

    /** @param basePath Unterpfad, unter dem der Server liegt (etwa {@code /superset}), sonst leer */
    public FakeSupersetServer(String basePath) {
        this.basePath = basePath;
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::handle);
        server.start();
    }

    /** Basisadresse für {@code SqlLabProfile}. */
    public URI address() {
        return URI.create("http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort()
                + basePath);
    }

    /**
     * Ergänzt einen eigenen Endpunkt (etwa Anmeldeseite, Token- oder CSRF-Endpunkt einer nachgestellten Anmeldung).
     * Er liegt vor den Wächtern und vor den Endpunkten des Servers.
     *
     * @param path Pfad ohne den Unterpfad des Servers, etwa {@code /api/v1/security/csrf_token/}
     */
    public void route(String path, HttpHandler handler) {
        routes.put(path, handler);
    }

    /** Ergänzt einen Wächter; Wächter sehen jede Anfrage an die Endpunkte des Servers, in der Reihenfolge. */
    public void guard(Guard guard) {
        guards.add(guard);
    }

    /** Ab jetzt verlangt der Server {@code Authorization: Bearer <token>}; {@code null} hebt das auf. */
    public void requireBearer(String token) {
        bearer = token;
    }

    /** Wie oft eine Hintergrundabfrage „läuft noch“ meldet, bevor sie fertig ist. */
    public void statesBeforeSuccess(int count) {
        statesBeforeSuccess = count;
    }

    /** Ergänzt so viele weitere, für SQL Lab freigegebene Datenbankverbindungen (für Listen über mehrere Seiten). */
    public void addDatabases(int count) {
        extraDatabases = count;
    }

    /** Ergänzt so viele weitere Datasets (für Listen über mehrere Seiten). */
    public void addDatasets(int count) {
        extraDatasets = count;
    }

    /** Hinterlegt das Ergebnis für jedes SQL, das {@code sqlPart} enthält (ohne Groß/klein). */
    public void answer(String sqlPart, List<String> columns, List<String> types, List<List<Object>> rows) {
        answers.put(sqlPart.toLowerCase(Locale.ROOT), new Canned(columns, types, rows));
    }

    /**
     * Eine Hintergrundabfrage, deren SQL {@code sqlPart} enthält (ohne Groß/klein), endet nicht mit Erfolg, sondern
     * so: {@code status} wie Superset ihn nennt ({@code failed}, {@code timed_out}), dazu die Meldung.
     */
    public void endWith(String sqlPart, String status, String errorMessage) {
        endings.put(sqlPart.toLowerCase(Locale.ROOT), new Ending(status, errorMessage));
    }

    /** Alle Anfragen in der Reihenfolge ihres Eintreffens. */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** Wie oft {@code POST /api/v1/sqllab/execute/} ankam. */
    public long executions() {
        return count("POST", EXECUTE);
    }

    /** Wie oft eine Anfrage mit dieser Methode an diesen Pfad (ohne Unterpfad des Servers) ankam. */
    public long count(String method, String path) {
        return requests.stream().filter(r -> r.method().equals(method) && r.path().equals(path)).count();
    }

    /** Anfragen, die keine Metadaten lesen: alles außer GET auf Datenbanken und Datasets. */
    public List<Request> nonMetadataRequests() {
        return requests.stream().filter(r -> !(r.method().equals("GET")
                && (r.path().startsWith("/api/v1/database/") || r.path().startsWith("/api/v1/dataset/")))).toList();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    // ---- Anfragen -------------------------------------------------------------------------------------------------

    private void handle(HttpExchange exchange) throws IOException {
        String raw = exchange.getRequestURI().getPath();
        String path = raw.startsWith(basePath) ? raw.substring(basePath.length()) : raw;
        Map<String, String> headers = new LinkedHashMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT),
                String.join(", ", values)));
        Request request = new Request(exchange.getRequestMethod(), path, exchange.getRequestURI().getRawQuery(),
                headers, new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        requests.add(request);
        HttpHandler own = routes.get(path);
        if (own != null) {
            own.handle(exchange);
            return;
        }
        try {
            for (Guard guard : guards) {
                if (guard.answered(exchange, request)) {
                    return;
                }
            }
            if (bearer != null && !("Bearer " + bearer).equals(headers.get("authorization"))) {
                send(exchange, UNAUTHORIZED, Map.of("msg", "Missing Authorization Header"));
                return;
            }
            route(exchange, request);
        } catch (RuntimeException e) {
            send(exchange, BAD_REQUEST, Map.of("message", String.valueOf(e.getMessage())));
        }
    }

    private void route(HttpExchange exchange, Request request) throws IOException {
        String path = request.path();
        boolean get = request.method().equals("GET");
        Matcher part = DATABASE_PART.matcher(path);
        Matcher dataset = DATASET.matcher(path);
        Matcher query = QUERY.matcher(path);
        if (get && path.equals("/api/v1/database/")) {
            send(exchange, OK, list(databases(), request.q()));
        } else if (get && part.matches()) {
            databasePart(exchange, Integer.parseInt(part.group(1)), part.group(2), request);
        } else if (get && path.equals("/api/v1/dataset/")) {
            send(exchange, OK, list(datasets(request.q()), request.q()));
        } else if (get && dataset.matches()) {
            datasetDetails(exchange, Integer.parseInt(dataset.group(1)));
        } else if (request.method().equals("POST") && path.equals(EXECUTE)) {
            execute(exchange, body(request));
        } else if (get && query.matches()) {
            queryState(exchange, Integer.parseInt(query.group(1)));
        } else if (get && path.equals(RESULTS)) {
            results(exchange, String.valueOf(request.q().get("key")));
        } else if (request.method().equals("POST") && path.equals(STOP)) {
            String clientId = String.valueOf(body(request).get("client_id"));
            queries.values().stream().filter(running -> running.clientId.equals(clientId))
                    .forEach(running -> running.stopped = true);
            send(exchange, OK, Map.of("result", "OK"));
        } else {
            send(exchange, NOT_FOUND, Map.of("message", "Not found"));
        }
    }

    // ---- Metadaten ------------------------------------------------------------------------------------------------

    private List<Map<String, Object>> databases() {
        List<Map<String, Object>> rows = new ArrayList<>(List.of(
                database(FLEET, FLEET_NAME, "trino", true, true, true),
                database(HIDDEN, HIDDEN_NAME, "postgresql", false, false, false),
                database(WAREHOUSE, WAREHOUSE_NAME, "postgresql", false, false, true)));
        for (int i = 1; i <= extraDatabases; i++) {
            rows.add(database(FIRST_EXTRA_ID + i, String.format(Locale.ROOT, "Zusatz %03d", i), "postgresql", false,
                    false, true));
        }
        return rows;
    }

    private static Map<String, Object> database(int id, String name, String backend, boolean async, boolean catalogs,
                                                boolean exposed) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("database_name", name);
        row.put("backend", backend);
        row.put("allow_run_async", async);
        row.put("allow_multi_catalog", catalogs);
        row.put("expose_in_sqllab", exposed);
        row.put("changed_on", NAIVE_TIME);
        row.put("changed_by", Map.of("first_name", "Ada", "last_name", "Lovelace"));
        return row;
    }

    private void databasePart(HttpExchange exchange, int id, String what, Request request) throws IOException {
        if (id != WAREHOUSE && id != FLEET) {
            send(exchange, NOT_FOUND, Map.of("message", "Not found"));
            return;
        }
        Map<String, Object> q = request.q();
        switch (what) {
            case "catalogs" -> send(exchange, OK, Map.of("result", id == FLEET ? List.of("iceberg", "hive")
                    : List.of()));
            case "schemas" -> send(exchange, OK, Map.of("result", id == FLEET
                    ? "iceberg".equals(q.get("catalog")) ? List.of("fahrten") : List.of("rohdaten")
                    : List.of("lager", "archiv", FORBIDDEN_SCHEMA)));
            case "tables" -> tables(exchange, id, String.valueOf(q.get("schema_name")));
            case "table_metadata" -> tableMetadata(exchange, params(request.query()));
            default -> send(exchange, NOT_FOUND, Map.of("message", "Not found"));
        }
    }

    private void tables(HttpExchange exchange, int id, String schema) throws IOException {
        if (FORBIDDEN_SCHEMA.equals(schema)) {
            send(exchange, FORBIDDEN, Map.of("message", "Forbidden"));
            return;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        if (id == WAREHOUSE && "lager".equals(schema)) {
            rows.add(table("v_bestand_je_lager", "view"));
            rows.add(table("bestand", "table"));
            rows.add(table("artikel", "table"));
        } else if (id == FLEET && "fahrten".equals(schema)) {
            rows.add(table("fahrt", "table"));
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("count", rows.size());
        answer.put("result", rows);
        send(exchange, OK, answer);
    }

    private static Map<String, Object> table(String name, String type) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("value", name);
        row.put("type", type);
        row.put("extra", null);
        return row;
    }

    private void tableMetadata(HttpExchange exchange, Map<String, String> params) throws IOException {
        String name = params.getOrDefault("name", "");
        if (!name.equals("artikel")) {
            send(exchange, NOT_FOUND, Map.of("message", "Table " + name + " not found"));
            return;
        }
        Map<String, Object> primary = new LinkedHashMap<>();
        primary.put("type", "pk");
        primary.put("name", "artikel_pkey");
        primary.put("column_names", List.of("nr"));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("name", name);
        answer.put("columns", List.of(
                column("nr", "INTEGER", "INTEGER", null, List.of(primary)),
                column("bezeichnung", "VARCHAR", "VARCHAR(120)", "Name des Artikels", List.of()),
                column("preis", "NUMERIC", "NUMERIC(10, 2)", null, List.of()),
                column("angelegt", "TIMESTAMP", "TIMESTAMP WITHOUT TIME ZONE", null, List.of())));
        answer.put("selectStar", "SELECT *\nFROM lager.artikel\nLIMIT 100");
        answer.put("primaryKey", primary);
        answer.put("foreignKeys", List.of());
        answer.put("indexes", List.of(primary));
        answer.put("comment", "Stammdaten der Artikel");
        send(exchange, OK, answer);
    }

    private static Map<String, Object> column(String name, String type, String longType, String comment,
                                              List<Map<String, Object>> keys) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("name", name);
        column.put("type", type);
        column.put("longType", longType);
        column.put("comment", comment);
        column.put("keys", keys);
        return column;
    }

    private List<Map<String, Object>> datasets(Map<String, Object> q) {
        String needle = "";
        if (q.get("filters") instanceof List<?> filters) {
            for (Object entry : filters) {
                if (entry instanceof Map<?, ?> filter && "table_name".equals(filter.get("col"))) {
                    needle = String.valueOf(filter.get("value")).toLowerCase(Locale.ROOT);
                }
            }
        }
        List<Map<String, Object>> all = new ArrayList<>(List.of(
                dataset(STOCK_DATASET, "bestand", "physical", WAREHOUSE, WAREHOUSE_NAME, "lager",
                        "Bestand je Artikel und Lager"),
                dataset(REVENUE_DATASET, "umsatz_je_monat", "virtual", WAREHOUSE, WAREHOUSE_NAME, "lager",
                        "Umsatz je Monat aus den Lieferungen")));
        for (int i = 1; i <= extraDatasets; i++) {
            all.add(dataset(FIRST_EXTRA_ID + i, String.format(Locale.ROOT, "zusatz_%03d", i), "physical", WAREHOUSE,
                    WAREHOUSE_NAME, "archiv", null));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : all) {
            if (String.valueOf(row.get("table_name")).contains(needle)) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static Map<String, Object> dataset(int id, String name, String kind, int databaseId, String database,
                                               String schema, String description) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("table_name", name);
        row.put("kind", kind);
        row.put("catalog", null);
        row.put("schema", schema);
        row.put("description", description);
        row.put("database", Map.of("id", databaseId, "database_name", database));
        row.put("changed_on_utc", NAIVE_TIME);
        return row;
    }

    private void datasetDetails(HttpExchange exchange, int id) throws IOException {
        if (id != REVENUE_DATASET && id != STOCK_DATASET) {
            send(exchange, NOT_FOUND, Map.of("message", "Not found"));
            return;
        }
        boolean revenue = id == REVENUE_DATASET;
        Map<String, Object> result = new LinkedHashMap<>(revenue
                ? dataset(id, "umsatz_je_monat", "virtual", WAREHOUSE, WAREHOUSE_NAME, "lager",
                        "Umsatz je Monat aus den Lieferungen")
                : dataset(id, "bestand", "physical", WAREHOUSE, WAREHOUSE_NAME, "lager",
                        "Bestand je Artikel und Lager"));
        result.put("sql", revenue ? "SELECT date_trunc('month', geliefert) AS monat, SUM(betrag) AS umsatz\n"
                + "FROM lager.lieferung\nGROUP BY 1" : null);
        result.put("main_dttm_col", revenue ? "monat" : null);
        result.put("changed_on", NAIVE_TIME);
        result.put("columns", revenue
                ? List.of(datasetColumn("monat", "TIMESTAMP", "Monat", true, null),
                        datasetColumn("umsatz", "NUMERIC", "Umsatz", false, null),
                        datasetColumn("umsatz_tsd", "NUMERIC", "Umsatz in Tausend", false, "umsatz / 1000"))
                : List.of(datasetColumn("artikel_nr", "INTEGER", null, false, null),
                        datasetColumn("menge", "INTEGER", "Menge", false, null)));
        result.put("metrics", List.of(Map.of("metric_name", revenue ? "summe_umsatz" : "count",
                "verbose_name", revenue ? "Summe Umsatz" : "Anzahl",
                "expression", revenue ? "SUM(umsatz)" : "COUNT(*)",
                "description", revenue ? "Umsatz über alle Monate" : "")));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("id", id);
        answer.put("result", result);
        send(exchange, OK, answer);
    }

    private static Map<String, Object> datasetColumn(String name, String type, String label, boolean time,
                                                     String expression) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("column_name", name);
        column.put("type", type);
        column.put("verbose_name", label);
        column.put("description", null);
        column.put("expression", expression);
        column.put("is_dttm", time);
        column.put("changed_on", NAIVE_TIME);
        return column;
    }

    /** Liste wie Flask-AppBuilder: Filter auf {@code expose_in_sqllab}, Seite und Seitengröße aus {@code q}. */
    private static Map<String, Object> list(List<Map<String, Object>> rows, Map<String, Object> q) {
        List<Map<String, Object>> kept = new ArrayList<>(rows);
        if (q.get("filters") instanceof List<?> filters) {
            for (Object entry : filters) {
                if (entry instanceof Map<?, ?> filter && "expose_in_sqllab".equals(filter.get("col"))) {
                    kept.removeIf(row -> !filter.get("value").equals(row.get("expose_in_sqllab")));
                }
            }
        }
        int size = q.get("page_size") instanceof Number number ? number.intValue() : kept.size();
        int page = q.get("page") instanceof Number number ? number.intValue() : 0;
        int from = Math.min(kept.size(), page * Math.max(1, size));
        List<Map<String, Object>> shown = kept.subList(from, Math.min(kept.size(), from + Math.max(1, size)));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("count", kept.size());
        answer.put("ids", shown.stream().map(row -> row.get("id")).toList());
        answer.put("result", shown);
        return answer;
    }

    // ---- SQL Lab --------------------------------------------------------------------------------------------------

    private void execute(HttpExchange exchange, Map<String, Object> payload) throws IOException {
        String sql = String.valueOf(payload.get("sql"));
        int databaseId = ((Number) payload.get("database_id")).intValue();
        int limit = payload.get("queryLimit") instanceof Number number ? number.intValue() : DEFAULT_LIMIT;
        if (sql.toUpperCase(Locale.ROOT).contains(BROKEN_SQL)) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("message", BROKEN_SQL_MESSAGE);
            error.put("error_type", "GENERIC_DB_ENGINE_ERROR");
            error.put("level", "error");
            error.put("extra", Map.of("engine_name", "PostgreSQL"));
            send(exchange, BAD_REQUEST, Map.of("errors", List.of(error)));
            return;
        }
        Running running = new Running(queryIds.incrementAndGet(), String.valueOf(payload.get("client_id")), sql,
                limit);
        queries.put(running.id, running);
        boolean async = Boolean.TRUE.equals(payload.get("runAsync")) && databaseId == FLEET;
        if (async) {
            send(exchange, ACCEPTED, Map.of("query", query(running, "pending", 0, null, 0)));
        } else {
            send(exchange, OK, payload(running));
        }
    }

    /** {@code GET /api/v1/query/{id}}: erst „läuft“, dann fertig mit Schlüssel; nach einem Abbruch „stopped“. */
    private void queryState(HttpExchange exchange, int id) throws IOException {
        Running running = queries.get(id);
        if (running == null) {
            send(exchange, NOT_FOUND, Map.of("message", "Not found"));
            return;
        }
        int asked = running.asked.incrementAndGet();
        boolean done = asked > statesBeforeSuccess;
        String sql = running.sql.toLowerCase(Locale.ROOT);
        Ending ending = endings.entrySet().stream().filter(entry -> sql.contains(entry.getKey()))
                .map(Map.Entry::getValue).findFirst().orElse(new Ending("success", null));
        boolean success = done && !running.stopped && "success".equals(ending.status());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("client_id", running.clientId);
        result.put("status", running.stopped ? "stopped" : done ? ending.status() : "running");
        result.put("progress", success ? FULL : HALF);
        result.put("results_key", success ? key(running) : null);
        result.put("error_message", done && !running.stopped ? ending.errorMessage() : null);
        result.put("changed_on", NAIVE_TIME);
        result.put("database", Map.of("id", FLEET));
        result.put("rows", done ? rows(running).size() : null);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("id", id);
        answer.put("result", result);
        send(exchange, OK, answer);
    }

    private void results(HttpExchange exchange, String key) throws IOException {
        Running running = queries.values().stream().filter(candidate -> key(candidate).equals(key)).findFirst()
                .orElse(null);
        if (running == null) {
            send(exchange, GONE, Map.of("errors", List.of(Map.of("message",
                    "Data could not be retrieved from the results backend", "error_type", "RESULTS_BACKEND_ERROR"))));
            return;
        }
        send(exchange, OK, payload(running));
    }

    private static String key(Running running) {
        return "ergebnis-" + running.id;
    }

    private Canned canned(Running running) {
        String sql = running.sql.toLowerCase(Locale.ROOT);
        return answers.entrySet().stream().filter(entry -> sql.contains(entry.getKey())).map(Map.Entry::getValue)
                .findFirst().orElse(new Canned(List.of("antwort"), List.of("INT"), List.of(List.of(42))));
    }

    private List<List<Object>> rows(Running running) {
        List<List<Object>> rows = canned(running).rows();
        return rows.subList(0, Math.min(rows.size(), running.limit));
    }

    /** Antwort mit Ergebnis, wie {@code execute} (sofort) und {@code results} (nachgeliefert) sie senden. */
    private Map<String, Object> payload(Running running) {
        Canned canned = canned(running);
        List<Map<String, Object>> columns = new ArrayList<>();
        for (int i = 0; i < canned.columns().size(); i++) {
            Map<String, Object> column = new LinkedHashMap<>();
            column.put("column_name", canned.columns().get(i));
            column.put("name", canned.columns().get(i));
            column.put("type", canned.types().get(i));
            column.put("type_generic", 0);
            column.put("is_dttm", canned.types().get(i).startsWith("TIMESTAMP"));
            columns.add(column);
        }
        List<Map<String, Object>> data = new ArrayList<>();
        for (List<Object> row : rows(running)) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (int i = 0; i < canned.columns().size(); i++) {
                values.put(canned.columns().get(i), row.get(i));
            }
            data.add(values);
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("query_id", running.id);
        answer.put("status", "success");
        answer.put("data", data);
        answer.put("columns", columns);
        answer.put("selected_columns", columns);
        answer.put("expanded_columns", List.of());
        answer.put("query", query(running, "success", FULL, key(running), data.size()));
        return answer;
    }

    /** Die Abfrage, wie Superset sie beschreibt ({@code Query.to_dict()}): {@code changed_on} ohne Zeitzone. */
    private static Map<String, Object> query(Running running, String state, int progress, String resultsKey,
                                             int rows) {
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("changed_on", NAIVE_TIME);
        query.put("dbId", 1);
        query.put("db", "examples");
        query.put("endDttm", ENDED_MILLIS);
        query.put("errorMessage", null);
        query.put("executedSql", running.sql + "\nLIMIT " + running.limit);
        query.put("id", running.clientId);
        query.put("queryId", running.id);
        query.put("limit", running.limit);
        query.put("limitingFactor", "DROPDOWN");
        query.put("progress", progress);
        query.put("rows", rows);
        query.put("catalog", null);
        query.put("schema", "lager");
        query.put("ctas", false);
        query.put("serverId", running.id);
        query.put("sql", running.sql);
        query.put("sqlEditorId", null);
        query.put("startDttm", STARTED_MILLIS);
        query.put("state", state);
        query.put("tab", null);
        query.put("tempSchema", null);
        query.put("tempTable", null);
        query.put("userId", 1);
        query.put("user", "Ada Lovelace");
        query.put("resultsKey", resultsKey);
        query.put("trackingUrl", null);
        query.put("extra", Map.of("progress", null == resultsKey ? "" : "done"));
        return query;
    }

    // ---- Hilfen ---------------------------------------------------------------------------------------------------

    private static Map<String, Object> body(Request request) {
        try {
            return JSON.std.mapFrom(request.body());
        } catch (IOException e) {
            throw new IllegalArgumentException("Request is not JSON", e);
        }
    }

    private static Map<String, String> params(String query) {
        Map<String, String> params = new LinkedHashMap<>();
        if (query != null) {
            Arrays.stream(query.split("&")).map(pair -> pair.split("=", 2)).filter(pair -> pair.length == 2)
                    .forEach(pair -> params.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                            URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
        }
        return params;
    }

    private static Map<String, Object> q(String query) {
        String q = params(query).get("q");
        if (q == null) {
            return Map.of();
        }
        try {
            return JSON.std.mapFrom(q);
        } catch (IOException e) {
            // Wie der echte Server: q muss JSON (oder Rison) sein, sonst lehnt er die Anfrage ab.
            throw new IllegalArgumentException("q is not JSON: " + q, e);
        }
    }

    private static void send(HttpExchange exchange, int status, Map<String, Object> answer) throws IOException {
        byte[] body = JSON.std.with(JSON.Feature.WRITE_NULL_PROPERTIES).asBytes(answer);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
