package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import com.fasterxml.jackson.jr.ob.JSON;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Nachbau der REST-API von OpenMetadata für Tests und Bildschirmfotos (ADR 0052): Version, Datenbankdienste,
 * Datenbanken, Schemata, Tabellen mit Spalten, Glossare, Suche, Herkunft und Versionen. Die Antworten haben die Form
 * eines echten Servers ({@code data} + {@code paging} mit Zeiger). Alle Daten sind erfunden. Der Server merkt sich
 * jede Anfrage; alles außer GET beantwortet er mit HTTP 405, damit Tests zeigen können, dass nichts davon ankam.
 */
public final class FakeOpenMetadataServer implements AutoCloseable {

    public static final String VERSION = "1.12.4";
    public static final String WAREHOUSE = "lager";
    public static final String WAREHOUSE_DB = "lager.lagerdb";
    public static final String STOCK_SCHEMA = "lager.lagerdb.bestand";
    public static final String ITEMS_TABLE = "lager.lagerdb.bestand.artikel";
    public static final String MOVES_TABLE = "lager.lagerdb.bestand.bewegung";
    public static final String ITEMS_ID = "6f1c2a52-6d43-4c1e-9a0f-1b7d3c5e9a01";
    public static final String FLEET = "flotte";
    /** Schema, für das der Server mit HTTP 403 antwortet. */
    public static final String LOCKED_SCHEMA = "lager.lagerdb.gesperrt";
    public static final String ITEMS_DESCRIPTION = "Alle Artikel des Lagers mit Bestand und Lagerort.";

    private static final int OK = 200;
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;
    private static final int NOT_FOUND = 404;
    private static final int NOT_ALLOWED = 405;
    private static final String API = "/api/v1";

    /** Eine Anfrage, wie sie ankam. */
    public record Request(String method, String path, Map<String, String> query, Map<String, String> headers) {
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private volatile String token;
    private volatile int pageSize = Integer.MAX_VALUE;
    private volatile boolean olderServer;

    public FakeOpenMetadataServer() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::handle);
        server.start();
    }

    /** Adresse, wie ein Nutzer sie eingibt (ohne {@code /api}). */
    public URI address() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    /** Verlangt ab jetzt {@code Authorization: Bearer <token>}; {@code null} hebt es auf. */
    public FakeOpenMetadataServer requireToken(String expected) {
        token = expected;
        return this;
    }

    /** Höchstens so viele Einträge je Seite (der Adapter verlangt mehr), um das Blättern zu prüfen. */
    public FakeOpenMetadataServer pageSize(int size) {
        pageSize = size;
        return this;
    }

    /** Antwortet wie ein Server vor „owners“/„domains“: Diese Felder lehnt er mit HTTP 400 ab. */
    public FakeOpenMetadataServer olderServer() {
        olderServer = true;
        return this;
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    // ---- Antworten --------------------------------------------------------------------------------------------------

    private void handle(HttpExchange exchange) throws IOException {
        URI uri = exchange.getRequestURI();
        String path = URLDecoder.decode(uri.getRawPath(), StandardCharsets.UTF_8);
        Map<String, String> query = query(uri.getRawQuery());
        Map<String, String> headers = new LinkedHashMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT),
                String.join(",", values)));
        requests.add(new Request(exchange.getRequestMethod(), path, query, headers));
        try {
            if (!"GET".equals(exchange.getRequestMethod())) {
                send(exchange, NOT_ALLOWED, error(NOT_ALLOWED, "Method not allowed"));
                return;
            }
            String expected = token;
            if (expected != null && !("Bearer " + expected).equals(headers.get("authorization"))) {
                send(exchange, UNAUTHORIZED, error(UNAUTHORIZED, "Not authorized; User's Email is not present"));
                return;
            }
            Object answer = route(path, query);
            if (answer instanceof Status status) {
                send(exchange, status.code(), error(status.code(), status.message()));
            } else if (answer == null) {
                send(exchange, NOT_FOUND, error(NOT_FOUND, "Entity not found: " + path));
            } else {
                send(exchange, OK, answer);
            }
        } finally {
            exchange.close();
        }
    }

    private record Status(int code, String message) {
    }

    private Object route(String path, Map<String, String> query) {
        if (!path.startsWith(API)) {
            return null;
        }
        String rest = path.substring(API.length());
        return switch (rest) {
            case "/system/version" -> Map.of("version", VERSION, "revision", "erfunden", "timestamp", 0);
            case "/services/databaseServices" -> page(services(), query);
            case "/databases" -> page(databases(query.get("service")), query);
            case "/databaseSchemas" -> page(schemas(query.get("database")), query);
            case "/tables" -> LOCKED_SCHEMA.equals(query.get("databaseSchema"))
                    ? new Status(FORBIDDEN, "Principal: ada operation ViewBasic denied")
                    : page(tables(query.get("databaseSchema")), query);
            case "/glossaries" -> page(List.of(entity("a5d5c1f0-1111-4b3a-8c63-000000000010", "Lagerbegriffe",
                    "Lagerbegriffe", "Fachbegriffe der Lagerverwaltung")), query);
            case "/search/query" -> search(query.getOrDefault("q", ""));
            default -> named(rest, query);
        };
    }

    private Object named(String rest, Map<String, String> query) {
        if (rest.startsWith("/tables/name/")) {
            String fqn = rest.substring("/tables/name/".length());
            String fields = query.getOrDefault("fields", "");
            if (olderServer && (fields.contains("owners") || fields.contains("domains"))) {
                return new Status(400, "Invalid field name owners");
            }
            return ITEMS_TABLE.equals(fqn) ? itemsTable(fields) : null;
        }
        if (rest.startsWith("/lineage/table/name/")) {
            String fqn = rest.substring("/lineage/table/name/".length());
            return ITEMS_TABLE.equals(fqn) ? Map.of("entity", Map.of("id", ITEMS_ID, "type", "table",
                    "fullyQualifiedName", ITEMS_TABLE), "nodes", List.of(), "upstreamEdges", List.of(),
                    "downstreamEdges", List.of()) : null;
        }
        if (rest.equals("/tables/" + ITEMS_ID + "/versions")) {
            return Map.of("entityType", "table", "versions", List.of("{\"version\":0.2}", "{\"version\":0.1}"));
        }
        return null;
    }

    private static List<Map<String, Object>> services() {
        Map<String, Object> warehouse = entity("0b9f3f1e-2222-4f6b-9c1d-000000000001", WAREHOUSE, WAREHOUSE,
                "Datenhaus der Lagerverwaltung");
        warehouse.put("serviceType", "Postgres");
        Map<String, Object> fleet = entity("0b9f3f1e-2222-4f6b-9c1d-000000000002", FLEET, FLEET, "");
        fleet.put("serviceType", "Mysql");
        return List.of(warehouse, fleet);
    }

    private static List<Map<String, Object>> databases(String service) {
        return WAREHOUSE.equals(service)
                ? List.of(entity("1c8e2d3a-3333-4a5b-8d2e-000000000003", "lagerdb", WAREHOUSE_DB, "Hauptdatenbank"))
                : List.of();
    }

    private static List<Map<String, Object>> schemas(String database) {
        return WAREHOUSE_DB.equals(database) ? List.of(
                entity("2d7f1c4b-4444-4b6c-9e3f-000000000004", "bestand", STOCK_SCHEMA, "Lagerbestand"),
                entity("2d7f1c4b-4444-4b6c-9e3f-000000000005", "gesperrt", LOCKED_SCHEMA, "")) : List.of();
    }

    private static List<Map<String, Object>> tables(String schema) {
        return STOCK_SCHEMA.equals(schema) ? List.of(
                entity(ITEMS_ID, "artikel", ITEMS_TABLE, ITEMS_DESCRIPTION),
                entity("6f1c2a52-6d43-4c1e-9a0f-1b7d3c5e9a02", "bewegung", MOVES_TABLE, "Zu- und Abgänge"),
                entity("6f1c2a52-6d43-4c1e-9a0f-1b7d3c5e9a03", "lagerort", STOCK_SCHEMA + ".lagerort", ""))
                : List.of();
    }

    private Map<String, Object> itemsTable(String fields) {
        Map<String, Object> table = entity(ITEMS_ID, "artikel", ITEMS_TABLE, ITEMS_DESCRIPTION);
        table.put("tableType", "Regular");
        if (fields.contains("columns")) {
            table.put("columns", List.of(
                    column("artikelnr", "INT", "integer", "Eindeutige Nummer des Artikels", "PRIMARY_KEY", List.of()),
                    column("bezeichnung", "VARCHAR", "varchar(80)", "Name des Artikels, wie im Katalog", null,
                            List.of(tag("Glossar.Lagerbegriffe.Artikel"))),
                    column("bestand", "INT", "integer", "", null, List.of())));
        }
        if (fields.contains("tags")) {
            table.put("tags", List.of(tag("Stufe.Intern")));
        }
        if (fields.contains("owners")) {
            table.put("owners", List.of(Map.of("id", "7a1b2c3d-5555-4c7d-8e9f-000000000006", "type", "team",
                    "name", "lagerteam", "displayName", "Team Lager")));
        }
        if (fields.contains("domains")) {
            table.put("domains", List.of(Map.of("id", "8b2c3d4e-6666-4d8e-9f0a-000000000007", "type", "domain",
                    "name", "logistik", "displayName", "Logistik")));
        }
        return table;
    }

    private static Map<String, Object> search(String text) {
        List<Map<String, Object>> hits = new ArrayList<>();
        for (Map<String, Object> table : tables(STOCK_SCHEMA)) {
            String name = String.valueOf(table.get("name"));
            String description = String.valueOf(table.get("description"));
            if (text.isBlank() || name.contains(text) || description.toLowerCase(Locale.GERMANY)
                    .contains(text.toLowerCase(Locale.GERMANY))) {
                hits.add(Map.of("_index", "table_search_index", "_source", table));
            }
        }
        return Map.of("hits", Map.of("total", Map.of("value", hits.size()), "hits", hits));
    }

    /** Eine Seite mit Zeiger, wie OpenMetadata blättert: {@code after} ist hier die Stelle des nächsten Eintrags. */
    private Map<String, Object> page(List<Map<String, Object>> all, Map<String, String> query) {
        int limit = Math.min(Integer.parseInt(query.getOrDefault("limit", "10")), pageSize);
        int from = query.containsKey("after") ? Integer.parseInt(query.get("after")) : 0;
        int to = Math.min(all.size(), from + limit);
        Map<String, Object> paging = new LinkedHashMap<>();
        paging.put("total", all.size());
        if (to < all.size()) {
            paging.put("after", String.valueOf(to));
        }
        return Map.of("data", all.subList(from, to), "paging", paging);
    }

    private static Map<String, Object> entity(String id, String name, String fqn, String description) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("id", id);
        entity.put("name", name);
        entity.put("fullyQualifiedName", fqn);
        if (!description.isEmpty()) {
            entity.put("description", description);
        }
        entity.put("version", 0.2);
        entity.put("deleted", false);
        return entity;
    }

    private static Map<String, Object> column(String name, String type, String display, String description,
                                              String constraint, List<Map<String, Object>> tags) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("name", name);
        column.put("dataType", type);
        column.put("dataTypeDisplay", display);
        if (!description.isEmpty()) {
            column.put("description", description);
        }
        if (constraint != null) {
            column.put("constraint", constraint);
        }
        column.put("tags", tags);
        return column;
    }

    private static Map<String, Object> tag(String fqn) {
        return Map.of("tagFQN", fqn, "source", fqn.startsWith("Glossar") ? "Glossary" : "Classification",
                "labelType", "Manual", "state", "Confirmed");
    }

    private static Map<String, Object> error(int code, String message) {
        return Map.of("code", code, "message", message);
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> query = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return query;
        }
        for (String pair : raw.split("&")) {
            int equals = pair.indexOf('=');
            String name = URLDecoder.decode(equals < 0 ? pair : pair.substring(0, equals), StandardCharsets.UTF_8);
            String value = equals < 0 ? "" : URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
            query.put(name, value);
        }
        return query;
    }

    private static void send(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = JSON.std.asBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
