package com.aresstack.spaceharvester.deck.sqllab.superset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.sqllab.SqlCatalog;
import com.aresstack.spaceharvester.deck.sqllab.SqlColumn;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlDataset;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetDetails;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetPage;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlSchemaRef;
import com.aresstack.spaceharvester.deck.sqllab.SqlTable;
import com.aresstack.spaceharvester.deck.sqllab.SqlTableStructure;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Metadaten über die REST-API, gegen den nachgestellten Server: jede Ebene des Objektbrowsers einzeln. */
class SupersetCatalogTest {

    private static final SqlSchemaRef LAGER = new SqlSchemaRef(FakeSupersetServer.WAREHOUSE, null, "lager");

    private FakeSupersetServer fake;
    private SqlLabConnection connection;
    private SqlCatalog catalog;

    @BeforeEach
    void connect() throws Exception {
        fake = new FakeSupersetServer();
        connection = TestSuperset.connect(fake);
        catalog = connection.catalog();
    }

    @AfterEach
    void close() {
        connection.close();
        fake.close();
    }

    @Test
    void listsTheDatabasesExposedInSqlLabByName() throws Exception {
        List<SqlDatabase> databases = catalog.databases();

        assertThat(databases).containsExactly(TestSuperset.FLEET, TestSuperset.WAREHOUSE);
        assertThat(databases).extracting(SqlDatabase::name).doesNotContain(FakeSupersetServer.HIDDEN_NAME);
    }

    @Test
    void asksForListsWithAJsonQueryAndOnlyTheFieldsItNeeds() throws Exception {
        catalog.databases();

        FakeSupersetServer.Request request = fake.requests().getFirst();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/api/v1/database/");
        Map<String, Object> q = request.q();
        assertThat(q).containsEntry("page", 0).containsEntry("page_size", SupersetCatalog.PAGE_SIZE)
                .containsEntry("order_column", "database_name").containsEntry("order_direction", "asc");
        assertThat(q.get("filters")).isEqualTo(List.of(Map.of("col", "expose_in_sqllab", "opr", "eq", "value",
                true)));
        assertThat(q.get("columns")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .contains("id", "database_name", "backend").doesNotContain("sqlalchemy_uri", "password");
    }

    @Test
    void readsAllPagesOfALongDatabaseList() throws Exception {
        int more = SupersetCatalog.PAGE_SIZE + 1;
        fake.addDatabases(more);

        List<SqlDatabase> databases = catalog.databases();

        assertThat(databases).hasSize(more + 2);
        assertThat(fake.count("GET", "/api/v1/database/")).isEqualTo(2);
        assertThat(fake.requests().get(1).q()).containsEntry("page", 1);
    }

    @Test
    void listsCatalogsAndSchemas() throws Exception {
        assertThat(catalog.catalogs(FakeSupersetServer.FLEET, false)).containsExactly("hive", "iceberg");
        assertThat(catalog.catalogs(FakeSupersetServer.WAREHOUSE, false)).isEmpty();
        assertThat(catalog.schemas(FakeSupersetServer.WAREHOUSE, null, false))
                .containsExactly("archiv", FakeSupersetServer.FORBIDDEN_SCHEMA, "lager");
        assertThat(catalog.schemas(FakeSupersetServer.FLEET, "iceberg", false)).containsExactly("fahrten");
        assertThat(catalog.schemas(FakeSupersetServer.FLEET, "hive", false)).containsExactly("rohdaten");
    }

    @Test
    void asksTheServerToReadAgainOnlyOnRefresh() throws Exception {
        catalog.schemas(FakeSupersetServer.WAREHOUSE, null, false);
        catalog.schemas(FakeSupersetServer.WAREHOUSE, null, true);

        assertThat(fake.requests().get(0).q()).doesNotContainKey("force");
        assertThat(fake.requests().get(1).q()).containsEntry("force", true);
    }

    @Test
    void listsTablesAndViewsOfASchema() throws Exception {
        List<SqlTable> tables = catalog.tables(LAGER, false);

        assertThat(tables).containsExactly(new SqlTable("artikel", SqlTable.Kind.TABLE),
                new SqlTable("bestand", SqlTable.Kind.TABLE),
                new SqlTable("v_bestand_je_lager", SqlTable.Kind.VIEW));
        assertThat(fake.requests().getFirst().q()).containsEntry("schema_name", "lager")
                .doesNotContainKey("catalog_name");
    }

    @Test
    void namesTheCatalogWhenTheDatabaseHasCatalogs() throws Exception {
        List<SqlTable> tables = catalog.tables(new SqlSchemaRef(FakeSupersetServer.FLEET, "iceberg", "fahrten"),
                false);

        assertThat(tables).extracting(SqlTable::name).containsExactly("fahrt");
        assertThat(fake.requests().getFirst().q()).containsEntry("catalog_name", "iceberg");
    }

    @Test
    void readsColumnsTypesAndKeysOfATable() throws Exception {
        SqlTableStructure table = catalog.table(LAGER, "artikel");

        assertThat(table.name()).isEqualTo("artikel");
        assertThat(table.comment()).isEqualTo("Stammdaten der Artikel");
        assertThat(table.columns()).extracting(SqlColumn::name)
                .containsExactly("nr", "bezeichnung", "preis", "angelegt");
        SqlColumn number = table.columns().get(0);
        assertThat(number.type()).isEqualTo("INTEGER");
        assertThat(number.keys()).containsExactly("pk");
        SqlColumn name = table.columns().get(1);
        assertThat(name.fullType()).isEqualTo("VARCHAR(120)");
        assertThat(name.comment()).isEqualTo("Name des Artikels");
        assertThat(name.keys()).isEmpty();
        assertThat(fake.requests().getFirst().query()).contains("name=artikel").contains("schema=lager");
    }

    @Test
    void listsDatasetsWithTheirKind() throws Exception {
        SqlDatasetPage page = catalog.datasets(null, 0);

        assertThat(page.total()).isEqualTo(2);
        assertThat(page.datasets()).extracting(SqlDataset::name).containsExactly("bestand", "umsatz_je_monat");
        assertThat(page.datasets()).extracting(SqlDataset::virtual).containsExactly(false, true);
        SqlDataset revenue = page.datasets().get(1);
        assertThat(revenue.id()).isEqualTo(FakeSupersetServer.REVENUE_DATASET);
        assertThat(revenue.databaseId()).isEqualTo(FakeSupersetServer.WAREHOUSE);
        assertThat(revenue.databaseName()).isEqualTo(FakeSupersetServer.WAREHOUSE_NAME);
        assertThat(revenue.schema()).isEqualTo("lager");
        assertThat(revenue.description()).isEqualTo("Umsatz je Monat aus den Lieferungen");
    }

    @Test
    void searchesDatasetsByNameAndReadsThemPageByPage() throws Exception {
        assertThat(catalog.datasets("umsatz", 0).datasets()).extracting(SqlDataset::name)
                .containsExactly("umsatz_je_monat");
        assertThat(fake.requests().getFirst().q().get("filters")).isEqualTo(List.of(Map.of("col", "table_name",
                "opr", "ct", "value", "umsatz")));

        fake.addDatasets(SupersetCatalog.PAGE_SIZE);
        SqlDatasetPage first = catalog.datasets("", 0);
        SqlDatasetPage second = catalog.datasets("", 1);

        assertThat(first.total()).isEqualTo(SupersetCatalog.PAGE_SIZE + 2);
        assertThat(first.datasets()).hasSize(SupersetCatalog.PAGE_SIZE);
        assertThat(second.datasets()).hasSize(2);
    }

    @Test
    void readsAVirtualDatasetWithItsSqlColumnsAndMetrics() throws Exception {
        SqlDatasetDetails details = catalog.dataset(FakeSupersetServer.REVENUE_DATASET);

        assertThat(details.dataset().virtual()).isTrue();
        assertThat(details.dataset().name()).isEqualTo("umsatz_je_monat");
        assertThat(details.sql()).startsWith("SELECT date_trunc('month', geliefert)");
        assertThat(details.timeColumn()).isEqualTo("monat");
        assertThat(details.columns()).extracting(SqlDatasetDetails.Column::name)
                .containsExactly("monat", "umsatz", "umsatz_tsd");
        assertThat(details.columns().get(0).temporal()).isTrue();
        assertThat(details.columns().get(2).expression()).isEqualTo("umsatz / 1000");
        assertThat(details.columns().get(2).label()).isEqualTo("Umsatz in Tausend");
        assertThat(details.metrics()).containsExactly(new SqlDatasetDetails.Metric("summe_umsatz", "Summe Umsatz",
                "SUM(umsatz)", "Umsatz über alle Monate"));
    }

    @Test
    void readsAPhysicalDatasetWithoutSql() throws Exception {
        SqlDatasetDetails details = catalog.dataset(FakeSupersetServer.STOCK_DATASET);

        assertThat(details.dataset().virtual()).isFalse();
        assertThat(details.sql()).isEmpty();
        assertThat(details.columns()).extracting(SqlDatasetDetails.Column::type).containsExactly("INTEGER", "INTEGER");
    }

    @Test
    void saysWhatIsMissingOrForbidden() {
        assertThatThrownBy(() -> catalog.tables(new SqlSchemaRef(FakeSupersetServer.WAREHOUSE, null,
                FakeSupersetServer.FORBIDDEN_SCHEMA), false))
                .isInstanceOfSatisfying(SqlLabException.class, e -> {
                    assertThat(e.reason()).isEqualTo(SqlLabException.Reason.DENIED);
                    assertThat(e).hasMessageStartingWith("Tabellen lesen: Keine Berechtigung");
                });
        assertThatThrownBy(() -> catalog.table(LAGER, "gibt_es_nicht"))
                .isInstanceOfSatisfying(SqlLabException.class, e -> {
                    assertThat(e.reason()).isEqualTo(SqlLabException.Reason.NOT_FOUND);
                    assertThat(e).hasMessageContaining("Table gibt_es_nicht not found");
                });
        assertThatThrownBy(() -> catalog.dataset(FakeSupersetServer.HIDDEN))
                .isInstanceOfSatisfying(SqlLabException.class,
                        e -> assertThat(e.reason()).isEqualTo(SqlLabException.Reason.NOT_FOUND));
    }

    @Test
    void walksTheWholeHierarchyWithoutAnythingButReadingMetadata() throws Exception {
        for (SqlDatabase database : catalog.databases()) {
            List<String> catalogs = database.hasCatalogs() ? catalog.catalogs(database.id(), false)
                    : java.util.Collections.singletonList(null);
            for (String name : catalogs) {
                for (String schema : catalog.schemas(database.id(), name, false)) {
                    if (schema.equals(FakeSupersetServer.FORBIDDEN_SCHEMA)) {
                        continue;
                    }
                    for (SqlTable table : catalog.tables(new SqlSchemaRef(database.id(), name, schema), false)) {
                        if (table.name().equals("artikel")) {
                            catalog.table(new SqlSchemaRef(database.id(), name, schema), table.name());
                        }
                    }
                }
            }
        }
        for (SqlDataset dataset : catalog.datasets(null, 0).datasets()) {
            catalog.dataset(dataset.id());
        }

        assertThat(fake.nonMetadataRequests()).isEmpty();
        assertThat(fake.executions()).isZero();
        assertThat(fake.requests()).allSatisfy(request -> assertThat(request.method()).isEqualTo("GET"));
    }

    @Test
    void worksBelowASubPathOfTheServer() throws Exception {
        try (FakeSupersetServer below = new FakeSupersetServer("/superset");
             SqlLabConnection other = TestSuperset.connect(below)) {
            assertThat(other.catalog().databases()).hasSize(2);
            assertThat(other.catalog().tables(LAGER, false)).hasSize(3);
        }
    }
}
