package com.aresstack.spaceharvester.deck.sqllab.superset;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.jr.ob.JSON;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * Die Erlaubnislisten der beiden Zugänge, geprüft gegen jede Operation der Superset-Spezifikation: Was nicht
 * ausdrücklich erlaubt ist, wird nicht gesendet (ADR 0051).
 */
class SupersetAccessTest {

    private static final Set<String> HTTP_METHODS = Set.of("get", "post", "put", "patch", "delete", "head",
            "options");
    private static final Set<String> METADATA = Set.of(
            "GET /api/v1/database/",
            "GET /api/v1/database/{pk}/catalogs/",
            "GET /api/v1/database/{pk}/schemas/",
            "GET /api/v1/database/{pk}/tables/",
            "GET /api/v1/database/{pk}/table_metadata/",
            "GET /api/v1/dataset/",
            "GET /api/v1/dataset/{id_or_uuid}");
    private static final Set<String> EXECUTION = Set.of(
            "POST /api/v1/sqllab/execute/",
            "GET /api/v1/sqllab/results/",
            "GET /api/v1/query/{pk}",
            "POST /api/v1/query/stop");

    @Test
    void theMetadataAccessAllowsExactlyTheSevenReadingEndpoints() throws Exception {
        assertThat(allowed(SupersetAccess.METADATA)).isEqualTo(new TreeSet<>(METADATA));
    }

    @Test
    void theExecutionAccessAllowsExactlyExecuteStateResultAndStop() throws Exception {
        assertThat(allowed(SupersetAccess.EXECUTION)).isEqualTo(new TreeSet<>(EXECUTION));
    }

    @Test
    void theMetadataAccessOnlyReads() throws Exception {
        assertThat(allowed(SupersetAccess.METADATA)).allSatisfy(operation -> assertThat(operation).startsWith("GET "));
    }

    @Test
    void noEndpointThatRunsSqlIndirectlyIsOnAnyList() {
        List<String[]> indirect = List.of(
                new String[] {"POST", "/api/v1/chart/data"},
                new String[] {"GET", "/api/v1/chart/1/data/"},
                new String[] {"POST", "/api/v1/sqllab/estimate/"},
                new String[] {"POST", "/api/v1/sqllab/format_sql/"},
                new String[] {"GET", "/api/v1/sqllab/export/abc/"},
                new String[] {"POST", "/api/v1/sqllab/export_streaming/"},
                new String[] {"POST", "/api/v1/database/1/validate_sql/"},
                new String[] {"GET", "/api/v1/database/1/select_star/artikel/"},
                new String[] {"GET", "/api/v1/database/1/select_star/artikel/lager/"},
                new String[] {"POST", "/api/v1/dataset/get_or_create/"},
                new String[] {"POST", "/api/v1/dataset/"},
                new String[] {"PUT", "/api/v1/dataset/11"},
                new String[] {"GET", "/api/v1/datasource/table/11/column/menge/values/"},
                new String[] {"POST", "/api/v1/explore/form_data"},
                new String[] {"POST", "/api/v1/saved_query/"},
                new String[] {"GET", "/api/v1/query/"},
                new String[] {"POST", "/api/v1/database/"},
                new String[] {"POST", "/api/v1/database/test_connection/"});
        for (SupersetAccess access : SupersetAccess.values()) {
            assertThat(indirect).allSatisfy(operation -> assertThat(access.allows(operation[0], operation[1]))
                    .as("%s über %s: %s %s", "gesperrt", access, operation[0], operation[1]).isFalse());
        }
    }

    @Test
    void theListsDoNotOverlap() {
        assertThat(METADATA).noneMatch(EXECUTION::contains);
        assertThat(SupersetAccess.METADATA.allows("POST", "/api/v1/sqllab/execute/")).isFalse();
        assertThat(SupersetAccess.METADATA.allows("GET", "/api/v1/sqllab/results/")).isFalse();
        assertThat(SupersetAccess.METADATA.allows("POST", "/api/v1/query/stop")).isFalse();
        assertThat(SupersetAccess.EXECUTION.allows("GET", "/api/v1/database/")).isFalse();
    }

    @Test
    void pathsMatchLiterally() {
        SupersetAccess metadata = SupersetAccess.METADATA;
        assertThat(metadata.allows("GET", "/api/v1/database/1/tables/")).isTrue();
        assertThat(metadata.allows("get", "/api/v1/database/1/tables/")).isTrue();
        assertThat(metadata.allows("GET", "/api/v1/database/1/tables")).isFalse();
        assertThat(metadata.allows("GET", "/api/v1/database/1/../../sqllab/execute/")).isFalse();
        assertThat(metadata.allows("GET", "/api/v1/database/1%2F..%2Fsqllab/tables/")).isFalse();
        assertThat(metadata.allows("GET", "/api/v1/database/abc/tables/")).isFalse();
        assertThat(metadata.allows("GET", "/x/api/v1/database/")).isFalse();
        assertThat(metadata.allows("GET", null)).isFalse();
        assertThat(metadata.allows(null, "/api/v1/database/")).isFalse();
        assertThat(SupersetAccess.EXECUTION.allows("GET", "/api/v1/query/41")).isTrue();
        assertThat(SupersetAccess.EXECUTION.allows("GET", "/api/v1/query/41/")).isFalse();
        assertThat(SupersetAccess.EXECUTION.allows("DELETE", "/api/v1/query/41")).isFalse();
    }

    /** Jede Operation der Spezifikation, die der Zugang senden dürfte; Platzhalter im Pfad stehen für eine Zahl. */
    private static Set<String> allowed(SupersetAccess access) throws Exception {
        Map<String, Object> spec = JSON.std.mapFrom(Files.readString(Path.of(System.getProperty("superset.spec"))));
        Set<String> allowed = new TreeSet<>();
        int operations = 0;
        for (Map.Entry<?, ?> path : ((Map<?, ?>) spec.get("paths")).entrySet()) {
            String template = path.getKey().toString();
            for (Object method : ((Map<?, ?>) path.getValue()).keySet()) {
                if (!HTTP_METHODS.contains(method.toString())) {
                    continue;
                }
                operations++;
                String concrete = template.replaceAll("\\{[^}]+}", "7");
                if (access.allows(method.toString(), concrete)) {
                    allowed.add(method.toString().toUpperCase(Locale.ROOT) + " " + template);
                }
            }
        }
        assertThat(operations).as("Operationen der Spezifikation").isGreaterThan(METADATA.size() + EXECUTION.size());
        return allowed;
    }
}
