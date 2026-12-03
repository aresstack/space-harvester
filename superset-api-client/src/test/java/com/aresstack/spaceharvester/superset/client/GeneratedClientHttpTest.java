package com.aresstack.spaceharvester.superset.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.superset.client.api.DatabaseApi;
import com.aresstack.spaceharvester.superset.client.api.SqlLabApi;
import com.aresstack.spaceharvester.superset.client.model.DatabaseSchemasQuerySchema;
import com.aresstack.spaceharvester.superset.client.model.ExecutePayloadSchema;
import com.aresstack.spaceharvester.superset.client.model.QueryExecutionResponseSchema;
import com.aresstack.spaceharvester.superset.client.model.SchemasResponseSchema;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Der erzeugte Client spricht über java.net.http mit einem nachgestellten Superset-Server im selben Prozess. */
class GeneratedClientHttpTest {

    private static final int HTTP_OK = 200;
    private static final int HTTP_BAD_REQUEST = 400;
    private static final String JSON = "application/json";
    private static final String TOKEN_HEADER = "Authorization";

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;
    private ApiClient client;
    private volatile int status = HTTP_OK;
    private volatile String answer = "{}";

    private record Received(String method, String path, String query, String contentType, String token, String body) {
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::answer);
        server.start();
        client = new ApiClient();
        client.updateBaseUri("http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort());
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void answer(HttpExchange exchange) throws IOException {
        received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getRawQuery(), exchange.getRequestHeaders().getFirst("Content-Type"),
                exchange.getRequestHeaders().getFirst(TOKEN_HEADER),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
        byte[] body = answer.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", JSON);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    @Test
    void sendsTheExecutePayloadAsJsonAndReadsTheAnswer() throws ApiException {
        answer = """
                {"query_id": 7, "status": "success",
                 "columns": [{"name": "anzahl", "type": "INT"}],
                 "data": [{"anzahl": 3}],
                 "query": {"id": "abc", "queryId": 7, "state": "success", "rows": 1, "limit": 1000}}
                """;

        QueryExecutionResponseSchema response = new SqlLabApi(client).apiV1SqllabExecutePost(new ExecutePayloadSchema()
                .databaseId(1).schema("main").sql("SELECT COUNT(*) AS anzahl FROM kunden").clientId("abc"));

        Received request = received.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/api/v1/sqllab/execute/");
        assertThat(request.contentType()).isEqualTo(JSON);
        JsonNode sent = json.readTree(request.body());
        assertThat(sent.get("database_id").asInt()).isEqualTo(1);
        assertThat(sent.get("sql").asString()).isEqualTo("SELECT COUNT(*) AS anzahl FROM kunden");
        assertThat(sent.has("catalog")).as("nicht gesetzte Felder fehlen in der Anfrage").isFalse();
        assertThat(response.getQueryId()).isEqualTo(7);
        assertThat(response.getQuery().getState()).isEqualTo("success");
        assertThat(response.getData()).containsExactly(Map.of("anzahl", 3));
    }

    @Test
    void sendsTheQueryObjectAsJson() throws ApiException {
        answer = "{\"result\": [\"main\", \"archiv\"]}";

        SchemasResponseSchema schemas = new DatabaseApi(client)
                .apiV1DatabasePkSchemasGet(4, new DatabaseSchemasQuerySchema().catalog("lager").force(true));

        Received request = received.get(0);
        assertThat(request.path()).isEqualTo("/api/v1/database/4/schemas/");
        String q = URLDecoder.decode(request.query().substring("q=".length()), StandardCharsets.UTF_8);
        assertThat(json.readTree(q)).isEqualTo(json.readTree("{\"catalog\": \"lager\", \"force\": true}"));
        assertThat(schemas.getResult()).containsExactly("main", "archiv");
    }

    @Test
    void sendsFilesAsMultipartWithoutApacheHttpClient(@TempDir Path folder) throws Exception {
        Path file = Files.writeString(folder.resolve("daten.csv"), "a;b\n1;2\n");
        answer = "{\"result\": {}}";

        new DatabaseApi(client).apiV1DatabaseUploadMetadataPost(file.toFile(), "csv", ";", null);

        Received request = received.get(0);
        assertThat(request.path()).isEqualTo("/api/v1/database/upload_metadata/");
        assertThat(request.contentType()).startsWith("multipart/form-data; boundary=");
        assertThat(request.body())
                .contains("Content-Disposition: form-data; name=\"file\"; filename=\"daten.csv\"")
                .contains("a;b\n1;2\n")
                .contains("Content-Disposition: form-data; name=\"type\"");
    }

    @Test
    void requestInterceptorIsTheExtensionPointForAuthentication() throws ApiException {
        client.setRequestInterceptor(request -> request.header(TOKEN_HEADER, "Bearer geheim"));
        answer = "{\"result\": []}";

        new DatabaseApi(client).apiV1DatabasePkSchemasGet(1, null);

        assertThat(received.get(0).token()).isEqualTo("Bearer geheim");
        assertThat(received.get(0).query()).isNull();
    }

    @Test
    void reportsServerErrorsWithStatusAndBody() {
        status = HTTP_BAD_REQUEST;
        answer = "{\"errors\": [{\"message\": \"Tabelle fehlt\", \"error_type\": \"GENERIC_DB_ENGINE_ERROR\"}]}";

        assertThatThrownBy(() -> new SqlLabApi(client)
                .apiV1SqllabExecutePost(new ExecutePayloadSchema().databaseId(1).sql("SELECT 1")))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(HTTP_BAD_REQUEST);
                    assertThat(error.getResponseBody()).contains("Tabelle fehlt");
                });
    }
}
