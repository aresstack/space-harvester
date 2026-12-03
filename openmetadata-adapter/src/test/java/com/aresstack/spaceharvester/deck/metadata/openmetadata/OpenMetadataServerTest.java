package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.metadata.MetadataAsset;
import com.aresstack.spaceharvester.deck.metadata.MetadataCatalog;
import com.aresstack.spaceharvester.deck.metadata.MetadataConnection;
import com.aresstack.spaceharvester.deck.metadata.MetadataEntityType;
import com.aresstack.spaceharvester.deck.metadata.MetadataException;
import com.aresstack.spaceharvester.deck.metadata.MetadataPage;
import com.aresstack.spaceharvester.deck.metadata.MetadataProfile;
import com.aresstack.spaceharvester.deck.metadata.MetadataTableDetails;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Der Adapter gegen den nachgestellten Server: lesen, blättern, Fehler, Anmeldung, nur GET. */
class OpenMetadataServerTest {

    private final FakeOpenMetadataServer fake = new FakeOpenMetadataServer();

    @AfterEach
    void stop() {
        fake.close();
    }

    private MetadataConnection connect(OpenMetadataLogin... logins) throws Exception {
        List<OpenMetadataLogin> offered = logins.length == 0 ? List.of(OpenMetadataLogin.none()) : List.of(logins);
        OpenMetadataServer server = new OpenMetadataServer(HttpClientFactory.direct(), () -> Duration.ofSeconds(5),
                offered);
        MetadataProfile profile = MetadataProfile.fromAddress(fake.address().toString())
                .withLogin(offered.get(0).id());
        return server.connect(profile, step -> { });
    }

    @Test
    void connectsReadsTheVersionAndBrowsesDownToTables() throws Exception {
        try (MetadataConnection connection = connect()) {
            assertThat(connection.serverVersion()).isEqualTo(FakeOpenMetadataServer.VERSION);
            MetadataCatalog catalog = connection.catalog();
            assertThat(catalog.databaseServices(null).items()).extracting(MetadataAsset::fqn)
                    .containsExactly(FakeOpenMetadataServer.WAREHOUSE, FakeOpenMetadataServer.FLEET);
            assertThat(catalog.databases(FakeOpenMetadataServer.WAREHOUSE, null).items())
                    .extracting(MetadataAsset::fqn).containsExactly(FakeOpenMetadataServer.WAREHOUSE_DB);
            assertThat(catalog.schemas(FakeOpenMetadataServer.WAREHOUSE_DB, null).items())
                    .extracting(MetadataAsset::fqn)
                    .containsExactly(FakeOpenMetadataServer.STOCK_SCHEMA, FakeOpenMetadataServer.LOCKED_SCHEMA);
            MetadataPage<MetadataAsset> tables = catalog.tables(FakeOpenMetadataServer.STOCK_SCHEMA, null);
            assertThat(tables.items()).extracting(MetadataAsset::name)
                    .containsExactly("artikel", "bewegung", "lagerort");
            assertThat(tables.items().get(0).description()).isEqualTo(FakeOpenMetadataServer.ITEMS_DESCRIPTION);
            assertThat(tables.total()).isEqualTo(3);
            assertThat(tables.next()).isEmpty();
        }
        // Alles unter /api/v1, mit den Filtern der REST-API und einer Seitengröße
        assertThat(fake.requests()).extracting(FakeOpenMetadataServer.Request::path).containsExactly(
                "/api/v1/system/version", "/api/v1/services/databaseServices", "/api/v1/databases",
                "/api/v1/databaseSchemas", "/api/v1/tables");
        assertThat(fake.requests().get(2).query()).containsEntry("service", FakeOpenMetadataServer.WAREHOUSE)
                .containsEntry("limit", String.valueOf(OpenMetadataCatalog.PAGE_SIZE));
        assertThat(fake.requests().get(4).query())
                .containsEntry("databaseSchema", FakeOpenMetadataServer.STOCK_SCHEMA);
    }

    @Test
    void followsThePagingCursor() throws Exception {
        fake.pageSize(2);
        try (MetadataConnection connection = connect()) {
            MetadataPage<MetadataAsset> first = connection.catalog().tables(FakeOpenMetadataServer.STOCK_SCHEMA, null);
            assertThat(first.items()).hasSize(2);
            assertThat(first.next()).contains("2");
            MetadataPage<MetadataAsset> second = connection.catalog()
                    .tables(FakeOpenMetadataServer.STOCK_SCHEMA, first.after());
            assertThat(second.items()).extracting(MetadataAsset::name).containsExactly("lagerort");
            assertThat(second.next()).isEmpty();
        }
    }

    @Test
    void readsATableWithColumnsDescriptionsTagsOwnersAndDomains() throws Exception {
        try (MetadataConnection connection = connect()) {
            MetadataTableDetails table = connection.catalog().table(FakeOpenMetadataServer.ITEMS_TABLE);
            assertThat(table.table().description()).isEqualTo(FakeOpenMetadataServer.ITEMS_DESCRIPTION);
            assertThat(table.tableType()).isEqualTo("Regular");
            assertThat(table.columns()).extracting(column -> column.name() + " " + column.dataType())
                    .containsExactly("artikelnr integer", "bezeichnung varchar(80)", "bestand integer");
            assertThat(table.columns().get(0).constraint()).isEqualTo("PRIMARY_KEY");
            assertThat(table.columns().get(1).description()).isEqualTo("Name des Artikels, wie im Katalog");
            assertThat(table.columns().get(1).tags()).containsExactly("Glossar.Lagerbegriffe.Artikel");
            assertThat(table.tags()).containsExactly("Stufe.Intern");
            assertThat(table.owners()).containsExactly("Team Lager");
            assertThat(table.domains()).containsExactly("Logistik");
        }
        assertThat(fake.requests().get(1).query()).containsEntry("fields", OpenMetadataCatalog.TABLE_FIELDS);
    }

    @Test
    void olderServersStillShowColumnsWithoutOwnersAndDomains() throws Exception {
        fake.olderServer();
        try (MetadataConnection connection = connect()) {
            MetadataTableDetails table = connection.catalog().table(FakeOpenMetadataServer.ITEMS_TABLE);
            assertThat(table.columns()).hasSize(3);
            assertThat(table.owners()).isEmpty();
        }
        assertThat(fake.requests().get(2).query()).containsEntry("fields", OpenMetadataCatalog.TABLE_FIELDS_BASIC);
    }

    @Test
    void reportsErrorsWithTheirReason() throws Exception {
        try (MetadataConnection connection = connect()) {
            assertThatThrownBy(() -> connection.catalog().tables(FakeOpenMetadataServer.LOCKED_SCHEMA, null))
                    .isInstanceOf(MetadataException.class).hasMessageContaining("ViewBasic denied")
                    .extracting(error -> ((MetadataException) error).reason())
                    .isEqualTo(MetadataException.Reason.DENIED);
            assertThatThrownBy(() -> connection.catalog().table("gibt.es.nicht.mehr"))
                    .isInstanceOf(MetadataException.class)
                    .extracting(error -> ((MetadataException) error).reason())
                    .isEqualTo(MetadataException.Reason.NOT_FOUND);
        }
    }

    @Test
    void unreachableServerFailsToConnect() {
        fake.close();
        OpenMetadataServer server = new OpenMetadataServer(HttpClientFactory.direct(), () -> Duration.ofSeconds(2),
                List.of(OpenMetadataLogin.none()));
        assertThatThrownBy(() -> server.connect(MetadataProfile.fromAddress(fake.address().toString()), step -> { }))
                .isInstanceOf(MetadataException.class)
                .extracting(error -> ((MetadataException) error).reason())
                .isEqualTo(MetadataException.Reason.UNREACHABLE);
    }

    @Test
    void withoutLoginAProtectedServerAsksForOne() {
        fake.requireToken("geheim");
        assertThatThrownBy(this::connect).isInstanceOf(MetadataException.class)
                .extracting(error -> ((MetadataException) error).reason())
                .isEqualTo(MetadataException.Reason.LOGIN_REQUIRED);
    }

    @Test
    void anAuthenticationStrategyAddsItsHeaderAndRenewsOnceAfter401() throws Exception {
        fake.requireToken("erste");
        AtomicInteger renewals = new AtomicInteger();
        String[] current = {"erste"};
        OpenMetadataAuthentication bearer = (http, server, step) -> new OpenMetadataAuthentication.Credentials() {
            @Override
            public void apply(HttpRequest.Builder request) {
                request.setHeader("Authorization", "Bearer " + current[0]);
            }

            @Override
            public boolean renew() {
                renewals.incrementAndGet();
                current[0] = "zweite";
                return true;
            }
        };
        try (MetadataConnection connection = connect(new OpenMetadataLogin("bearer", "Token", bearer))) {
            fake.requireToken("zweite");
            assertThat(connection.catalog().databaseServices(null).items()).hasSize(2);
        }
        assertThat(renewals).hasValue(1);
        assertThat(fake.requests()).extracting(request -> request.headers().get("authorization"))
                .containsExactly("Bearer erste", "Bearer erste", "Bearer zweite");
    }

    @Test
    void searchesTablesAndReadsLineageVersionsAndWholeEntities() throws Exception {
        try (MetadataConnection connection = connect()) {
            MetadataCatalog catalog = connection.catalog();
            assertThat(catalog.searchTables("Lager", 10)).extracting(MetadataAsset::fqn)
                    .containsExactly(FakeOpenMetadataServer.ITEMS_TABLE);
            assertThat(catalog.lineageJson(MetadataEntityType.TABLE, FakeOpenMetadataServer.ITEMS_TABLE, 2, 1))
                    .contains("upstreamEdges");
            assertThat(catalog.versionsJson(MetadataEntityType.TABLE, FakeOpenMetadataServer.ITEMS_ID))
                    .contains("versions");
            assertThat(catalog.entityJson(MetadataEntityType.TABLE, FakeOpenMetadataServer.ITEMS_TABLE))
                    .contains(FakeOpenMetadataServer.ITEMS_DESCRIPTION);
            assertThat(catalog.list(MetadataEntityType.GLOSSARY, Map.of(), null).items())
                    .extracting(MetadataAsset::label).containsExactly("Lagerbegriffe");
        }
        FakeOpenMetadataServer.Request search = fake.requests().get(1);
        assertThat(search.path()).isEqualTo("/api/v1/search/query");
        assertThat(search.query()).containsEntry("index", OpenMetadataCatalog.TABLE_INDEX).containsEntry("q", "Lager");
        assertThat(fake.requests().get(2).path())
                .isEqualTo("/api/v1/lineage/table/name/" + FakeOpenMetadataServer.ITEMS_TABLE);
        assertThat(fake.requests().get(2).query()).containsEntry("upstreamDepth", "2")
                .containsEntry("downstreamDepth", "1");
    }

    @Test
    void usesTheNetworkPathOfTheAppAndFollowsNoRedirects() throws Exception {
        List<HttpClient.Builder> handedOut = new ArrayList<>();
        HttpClientFactory counting = () -> {
            HttpClient.Builder builder = HttpClient.newBuilder();
            handedOut.add(builder);
            return builder;
        };
        OpenMetadataServer server = new OpenMetadataServer(counting, () -> Duration.ofSeconds(5),
                List.of(OpenMetadataLogin.none()));
        try (MetadataConnection ignored = server.connect(MetadataProfile.fromAddress(fake.address().toString()),
                step -> { })) {
            assertThat(handedOut).hasSize(1);
        }
    }

    @Test
    void everyEntityTypeOfThePortHasAnSdkService() {
        assertThat(SdkServices.coversAll()).isTrue();
    }
}
