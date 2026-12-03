package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.deck.sqllab.SqlCatalog;
import com.aresstack.spaceharvester.deck.sqllab.SqlColumn;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlDataset;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetDetails;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetPage;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlSchemaRef;
import com.aresstack.spaceharvester.deck.sqllab.SqlTable;
import com.aresstack.spaceharvester.deck.sqllab.SqlTableStructure;
import com.aresstack.spaceharvester.superset.client.ApiClient;
import com.aresstack.spaceharvester.superset.client.ApiException;
import com.aresstack.spaceharvester.superset.client.api.DatabaseApi;
import com.aresstack.spaceharvester.superset.client.api.DatasetsApi;
import com.aresstack.spaceharvester.superset.client.model.ApiV1DatabaseGet200Response;
import com.aresstack.spaceharvester.superset.client.model.ApiV1DatasetGet200Response;
import com.aresstack.spaceharvester.superset.client.model.ChartGetListSchemaFiltersInner;
import com.aresstack.spaceharvester.superset.client.model.ChartGetListSchemaFiltersInnerValue;
import com.aresstack.spaceharvester.superset.client.model.DatabaseCatalogsQuerySchema;
import com.aresstack.spaceharvester.superset.client.model.DatabaseRestApiGetList;
import com.aresstack.spaceharvester.superset.client.model.DatabaseSchemasQuerySchema;
import com.aresstack.spaceharvester.superset.client.model.DatabaseTablesQuerySchema;
import com.aresstack.spaceharvester.superset.client.model.DatabaseTablesResponse;
import com.aresstack.spaceharvester.superset.client.model.DatasetRestApiGet;
import com.aresstack.spaceharvester.superset.client.model.DatasetRestApiGetList;
import com.aresstack.spaceharvester.superset.client.model.GetItemSchema;
import com.aresstack.spaceharvester.superset.client.model.GetListSchema;
import com.aresstack.spaceharvester.superset.client.model.TableExtraMetadataResponseSchema;
import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/**
 * Der Katalog über die REST-API von Superset. Jede Methode ist genau ein lesender Aufruf eines Metadaten-Endpunkts
 * (die Liste der Datenbanken seitenweise); der HTTP-Zugang darunter lässt nichts anderes zu
 * ({@link SupersetAccess#METADATA}).
 */
final class SupersetCatalog implements SqlCatalog {

    /** Einträge je Seite einer Liste; mehr als 100 liefert Superset in der Vorgabe nicht. */
    static final int PAGE_SIZE = 100;
    private static final String EQUALS = "eq";
    private static final String CONTAINS = "ct";
    private static final String VIRTUAL = "virtual";
    private static final String VIEW = "view";
    private static final String MATERIALIZED_VIEW = "materialized_view";
    /** Nur diese Felder der Datenbankverbindungen holen; alles Übrige (auch Verbindungsangaben) bleibt beim Server. */
    private static final List<String> DATABASE_FIELDS = List.of("id", "database_name", "backend", "allow_run_async",
            "allow_multi_catalog", "expose_in_sqllab");
    private static final List<String> DATASET_FIELDS = List.of("id", "table_name", "kind", "catalog", "schema",
            "description", "database.id", "database.database_name");
    private static final List<String> DATASET_DETAIL_FIELDS = List.of("id", "table_name", "kind", "catalog", "schema",
            "description", "sql", "main_dttm_col", "database.id", "database.database_name", "columns.column_name",
            "columns.type", "columns.verbose_name", "columns.description", "columns.expression", "columns.is_dttm",
            "metrics.metric_name", "metrics.verbose_name", "metrics.expression", "metrics.description");
    private static final Comparator<String> BY_NAME = Collator.getInstance(Locale.GERMANY)::compare;

    private final DatabaseApi databases;
    private final DatasetsApi datasets;

    /** @param client Zugang, der nur Metadaten lesen darf */
    SupersetCatalog(ApiClient client) {
        this.databases = new DatabaseApi(client);
        this.datasets = new DatasetsApi(client);
    }

    @Override
    public List<SqlDatabase> databases() throws IOException {
        List<SqlDatabase> found = new ArrayList<>();
        int total;
        int page = 0;
        do {
            GetListSchema query = list(DATABASE_FIELDS, "database_name", page)
                    .addFiltersItem(filter("expose_in_sqllab", EQUALS, new ChartGetListSchemaFiltersInnerValue(true)));
            ApiV1DatabaseGet200Response answer;
            try {
                answer = databases.apiV1DatabaseGet(query);
            } catch (ApiException e) {
                throw SupersetErrors.translate("Datenbankverbindungen lesen", e);
            }
            List<DatabaseRestApiGetList> rows = answer == null || answer.getResult() == null
                    ? List.of() : answer.getResult();
            for (DatabaseRestApiGetList row : rows) {
                found.add(new SqlDatabase(number(row.getId()), text(row.getDatabaseName()), text(row.getBackend()),
                        Boolean.TRUE.equals(row.getAllowRunAsync()), truthy(row.getAllowMultiCatalog())));
            }
            total = answer == null || answer.getCount() == null ? found.size() : answer.getCount().intValue();
            page++;
            if (rows.isEmpty()) {
                break;
            }
        } while (found.size() < total);
        found.sort(Comparator.comparing(SqlDatabase::name, BY_NAME));
        return found;
    }

    @Override
    public List<String> catalogs(int databaseId, boolean refresh) throws IOException {
        try {
            List<String> names = databases.apiV1DatabasePkCatalogsGet(databaseId,
                    new DatabaseCatalogsQuerySchema().force(refresh ? Boolean.TRUE : null)).getResult();
            return sorted(names);
        } catch (ApiException e) {
            throw SupersetErrors.translate("Kataloge lesen", e);
        }
    }

    @Override
    public List<String> schemas(int databaseId, String catalog, boolean refresh) throws IOException {
        try {
            List<String> names = databases.apiV1DatabasePkSchemasGet(databaseId, new DatabaseSchemasQuerySchema()
                    .catalog(blankToNull(catalog)).force(refresh ? Boolean.TRUE : null)).getResult();
            return sorted(names);
        } catch (ApiException e) {
            throw SupersetErrors.translate("Schemata lesen", e);
        }
    }

    @Override
    public List<SqlTable> tables(SqlSchemaRef schema, boolean refresh) throws IOException {
        try {
            List<DatabaseTablesResponse> rows = databases.apiV1DatabasePkTablesGet(schema.databaseId(),
                    new DatabaseTablesQuerySchema().schemaName(schema.schema()).catalogName(schema.catalog())
                            .force(refresh ? Boolean.TRUE : null)).getResult();
            List<SqlTable> tables = new ArrayList<>();
            for (DatabaseTablesResponse row : rows == null ? List.<DatabaseTablesResponse>of() : rows) {
                tables.add(new SqlTable(text(row.getValue()), kind(row.getType())));
            }
            tables.sort(Comparator.comparing(SqlTable::name, BY_NAME));
            return tables;
        } catch (ApiException e) {
            throw SupersetErrors.translate("Tabellen lesen", e);
        }
    }

    @Override
    public SqlTableStructure table(SqlSchemaRef schema, String table) throws IOException {
        TableExtraMetadataResponseSchema answer;
        try {
            answer = databases.apiV1DatabasePkTableMetadataGet(schema.databaseId(), table, schema.schema(),
                    schema.catalog());
        } catch (ApiException e) {
            throw SupersetErrors.translate("Tabellenstruktur lesen", e);
        }
        if (!(answer instanceof SupersetJson.TableAnswer structure)) {
            throw new SqlLabException(SqlLabException.Reason.UNREACHABLE,
                    "Tabellenstruktur lesen: Die Antwort des Servers war leer");
        }
        JsonNode tree = structure.tree();
        List<SqlColumn> columns = new ArrayList<>();
        for (JsonNode column : tree.path("columns")) {
            List<String> keys = new ArrayList<>();
            for (JsonNode key : column.path("keys")) {
                // Der Server nennt Schlüssel als Objekt mit "type" (pk, fk, index); ältere Fassungen als Text.
                String kind = key.isObject() ? key.path("type").asString("") : key.asString("");
                if (!kind.isBlank() && !keys.contains(kind)) {
                    keys.add(kind);
                }
            }
            columns.add(new SqlColumn(column.path("name").asString(""), column.path("type").asString(""),
                    column.path("longType").asString(""), column.path("comment").asString(""), keys));
        }
        return new SqlTableStructure(schema, tree.path("name").asString(table), columns,
                tree.path("comment").asString(""));
    }

    @Override
    public SqlDatasetPage datasets(String nameContains, int page) throws IOException {
        GetListSchema query = list(DATASET_FIELDS, "table_name", Math.max(0, page));
        if (nameContains != null && !nameContains.isBlank()) {
            query.addFiltersItem(filter("table_name", CONTAINS,
                    new ChartGetListSchemaFiltersInnerValue(nameContains.strip())));
        }
        ApiV1DatasetGet200Response answer;
        try {
            answer = datasets.apiV1DatasetGet(query);
        } catch (ApiException e) {
            throw SupersetErrors.translate("Datasets lesen", e);
        }
        List<SqlDataset> found = new ArrayList<>();
        for (DatasetRestApiGetList row : answer == null || answer.getResult() == null
                ? List.<DatasetRestApiGetList>of() : answer.getResult()) {
            found.add(new SqlDataset(number(row.getId()), row.getTableName(), VIRTUAL.equals(text(row.getKind())),
                    row.getDatabase() == null ? 0 : number(row.getDatabase().getId()),
                    row.getDatabase() == null ? "" : row.getDatabase().getDatabaseName(), row.getCatalog(),
                    row.getSchema(), row.getDescription()));
        }
        int total = answer == null || answer.getCount() == null ? found.size() : answer.getCount().intValue();
        return new SqlDatasetPage(found, total);
    }

    @Override
    public SqlDatasetDetails dataset(int datasetId) throws IOException {
        DatasetRestApiGet row;
        try {
            row = datasets.apiV1DatasetIdOrUuidGet(Integer.toString(datasetId), new GetItemSchema()
                    .columns(DATASET_DETAIL_FIELDS).addKeysItem(GetItemSchema.KeysEnum.NONE), null).getResult();
        } catch (ApiException e) {
            throw SupersetErrors.translate("Dataset lesen", e);
        }
        if (row == null) {
            throw new SqlLabException(SqlLabException.Reason.NOT_FOUND, "Dataset lesen: Nicht gefunden");
        }
        SqlDataset dataset = new SqlDataset(row.getId() == null ? datasetId : row.getId(), row.getTableName(),
                VIRTUAL.equals(text(row.getKind())), row.getDatabase() == null ? 0 : number(row.getDatabase().getId()),
                row.getDatabase() == null ? "" : row.getDatabase().getDatabaseName(), row.getCatalog(),
                row.getSchema(), row.getDescription());
        List<SqlDatasetDetails.Column> columns = row.getColumns() == null ? List.of() : row.getColumns().stream()
                .map(column -> new SqlDatasetDetails.Column(text(column.getColumnName()), column.getType(),
                        column.getVerboseName(), column.getDescription(), column.getExpression(),
                        Boolean.TRUE.equals(column.getIsDttm())))
                .toList();
        List<SqlDatasetDetails.Metric> metrics = row.getMetrics() == null ? List.of() : row.getMetrics().stream()
                .map(metric -> new SqlDatasetDetails.Metric(text(metric.getMetricName()), metric.getVerboseName(),
                        metric.getExpression(), metric.getDescription()))
                .toList();
        return new SqlDatasetDetails(dataset, row.getSql(), row.getMainDttmCol(), columns, metrics);
    }

    /** Listenabfrage: nur die genannten Felder, ohne die Beschreibungen der Liste, nach {@code order} aufsteigend. */
    private static GetListSchema list(List<String> fields, String order, int page) {
        return new GetListSchema().columns(fields).addKeysItem(GetListSchema.KeysEnum.NONE).orderColumn(order)
                .orderDirection(GetListSchema.OrderDirectionEnum.ASC).page(page).pageSize(PAGE_SIZE);
    }

    private static ChartGetListSchemaFiltersInner filter(String column, String operator,
                                                         ChartGetListSchemaFiltersInnerValue value) {
        return new ChartGetListSchemaFiltersInner().col(column).opr(operator).value(value);
    }

    private static SqlTable.Kind kind(String type) {
        String named = type == null ? "" : type.toLowerCase(Locale.ROOT);
        if (MATERIALIZED_VIEW.equals(named)) {
            return SqlTable.Kind.MATERIALIZED_VIEW;
        }
        return VIEW.equals(named) ? SqlTable.Kind.VIEW : SqlTable.Kind.TABLE;
    }

    private static List<String> sorted(List<String> names) {
        return names == null ? List.of() : names.stream().sorted(BY_NAME).toList();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    private static int number(Integer value) {
        return value == null ? 0 : value;
    }

    private static boolean truthy(Object value) {
        return Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(text(value));
    }
}
