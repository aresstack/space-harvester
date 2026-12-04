package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlDraft;
import com.aresstack.spaceharvester.deck.sqllab.SqlDrafts;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabProfile;
import com.aresstack.spaceharvester.deck.sqllab.SqlResult;
import com.aresstack.spaceharvester.deck.sqllab.SqlRun;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunReport;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunState;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetServer;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetLogin;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetSqlLabServer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Die Werkzeuge des Chats im Bereich SQL Lab gegen den nachgestellten Superset-Server: Sie erkunden Metadaten und
 * ändern den Entwurf. Nach jedem Test steht fest, dass beim Server keine Ausführung und überhaupt keine Anfrage
 * außer Metadaten ankam ({@link #nothingWasExecuted}).
 */
class SqlLabChatToolsTest {

    private static final SqlDatabase WAREHOUSE = new SqlDatabase(FakeSupersetServer.WAREHOUSE,
            FakeSupersetServer.WAREHOUSE_NAME, "postgresql", false, false);

    private FakeSupersetServer fake;
    private SqlLabConnection connection;
    private final MemoryDrafts drafts = new MemoryDrafts();
    private final AtomicReference<SqlRunReport> lastRun = new AtomicReference<>();
    private final AtomicBoolean stillShown = new AtomicBoolean(true);
    private SqlLabChatTools tools;
    private int calls;

    @BeforeEach
    void connect() throws Exception {
        fake = new FakeSupersetServer();
        connection = new SupersetSqlLabServer(HttpClientFactory.direct(), () -> Duration.ofSeconds(10),
                List.of(SupersetLogin.none())).connect(SqlLabProfile.fromAddress(fake.address().toString()),
                step -> { });
        tools = new SqlLabChatTools(connection.catalog(), drafts, () -> Optional.ofNullable(lastRun.get()),
                stillShown::get);
    }

    @AfterEach
    void nothingWasExecuted() {
        try {
            assertThat(fake.executions()).as("der Chat führt nie aus").isZero();
            assertThat(fake.nonMetadataRequests()).as("der Chat liest nur Metadaten").isEmpty();
        } finally {
            connection.close();
            fake.close();
        }
    }

    private String run(String tool, String arguments) {
        return tools.run(new AiChat.ToolCall(String.valueOf(++calls), tool, arguments));
    }

    @Test
    void offersExactlyTheToolsForMetadataDraftAndTheUsersResult() {
        assertThat(tools.definitions()).extracting(AiChat.Tool::name).containsExactly(SqlLabChatTools.DATABASES,
                SqlLabChatTools.SCHEMAS, SqlLabChatTools.TABLES, SqlLabChatTools.TABLE, SqlLabChatTools.DATASETS,
                SqlLabChatTools.DATASET, SqlLabChatTools.DRAFT_READ, SqlLabChatTools.DRAFT_WRITE,
                SqlLabChatTools.DRAFT_CREATE, SqlLabChatTools.RESULT);
        assertThat(tools.definitions()).allSatisfy(tool -> {
            assertThat(tool.description()).isNotBlank();
            assertThat(tool.parametersSchemaJson()).startsWith("{\"type\":\"object\"");
        });
    }

    @Test
    void aToolThatDoesNotExistDoesNothing() {
        for (String name : List.of("sql_ausfuehren", "abfrage_ausfuehren", "execute", "superset_api", "rest_aufruf")) {
            assertThat(run(name, "{\"sql\":\"SELECT 1\",\"pfad\":\"/api/v1/sqllab/execute/\",\"methode\":\"POST\"}"))
                    .as(name).isEqualTo("Unbekanntes Werkzeug.");
        }
        assertThat(fake.requests()).isEmpty();
        assertThat(drafts.all).isEmpty();
    }

    @Test
    void listsDatabasesCatalogsAndSchemas() {
        String databases = run(SqlLabChatTools.DATABASES, "{}");
        String schemas = run(SqlLabChatTools.SCHEMAS, "{\"datenbank\":\"lagerverwaltung\"}");
        String withCatalogs = run(SqlLabChatTools.SCHEMAS,
                "{\"datenbank\":\"" + FakeSupersetServer.FLEET_NAME + "\",\"katalog\":\"iceberg\"}");
        String unknown = run(SqlLabChatTools.SCHEMAS, "{\"datenbank\":\"Personalakten\"}");

        assertThat(databases).contains(FakeSupersetServer.WAREHOUSE_NAME + " · postgresql · ohne Kataloge",
                FakeSupersetServer.FLEET_NAME + " · trino · mit Katalogen")
                .as("nicht für SQL Lab freigegeben").doesNotContain(FakeSupersetServer.HIDDEN_NAME);
        assertThat(databases).startsWith("2 Datenbankverbindungen");
        assertThat(schemas).startsWith("Schemata von Lagerverwaltung").contains("Schemata (3): archiv, gesperrt, lager");
        assertThat(withCatalogs).startsWith("Schemata von Flottenlog im Katalog iceberg")
                .contains("Kataloge (2): hive, iceberg", "Schemata (1): fahrten");
        assertThat(unknown).contains("Keine Datenbankverbindung „Personalakten“", "Es gibt: ");
        assertThat(run(SqlLabChatTools.SCHEMAS, "{}")).isEqualTo("SQL Lab meldet einen Fehler: Abgelehnt: datenbank "
                + "fehlt.");
    }

    @Test
    void listsTablesAndViewsAndDescribesATable() {
        String tables = run(SqlLabChatTools.TABLES, "{\"datenbank\":\"Lagerverwaltung\",\"schema\":\"lager\"}");
        String narrowed = run(SqlLabChatTools.TABLES,
                "{\"datenbank\":\"Lagerverwaltung\",\"schema\":\"lager\",\"enthaelt\":\"BEST\"}");
        String table = run(SqlLabChatTools.TABLE,
                "{\"datenbank\":\"Lagerverwaltung\",\"schema\":\"lager\",\"tabelle\":\"artikel\"}");
        String forbidden = run(SqlLabChatTools.TABLES, "{\"datenbank\":\"Lagerverwaltung\",\"schema\":\""
                + FakeSupersetServer.FORBIDDEN_SCHEMA + "\"}");

        assertThat(tables).startsWith("3 Tabellen und Sichten in Lagerverwaltung.lager")
                .contains("artikel · Tabelle", "bestand · Tabelle", "v_bestand_je_lager · Sicht");
        assertThat(narrowed).contains("bestand", "v_bestand_je_lager").doesNotContain("artikel");
        assertThat(table).startsWith("Lagerverwaltung.lager.artikel").contains("Stammdaten der Artikel",
                "Spalten (4):",
                "nr · INTEGER · Schlüssel", "bezeichnung · VARCHAR(120) · Name des Artikels",
                "preis · NUMERIC(10, 2)", "angelegt · TIMESTAMP WITHOUT TIME ZONE");
        assertThat(forbidden).as("ein Fehler bleibt ein Fehler, keine leere Liste")
                .startsWith("SQL Lab meldet einen Fehler: ");
    }

    @Test
    void searchesDatasetsAndDescribesAVirtualOneWithItsQuery() {
        String all = run(SqlLabChatTools.DATASETS, "{}");
        String found = run(SqlLabChatTools.DATASETS, "{\"enthaelt\":\"umsatz\"}");
        String none = run(SqlLabChatTools.DATASETS, "{\"enthaelt\":\"gibtsnicht\"}");
        String virtual = run(SqlLabChatTools.DATASET, "{\"nr\":" + FakeSupersetServer.REVENUE_DATASET + "}");
        String physical = run(SqlLabChatTools.DATASET, "{\"nr\":" + FakeSupersetServer.STOCK_DATASET + "}");

        assertThat(all).contains("Nr. " + FakeSupersetServer.STOCK_DATASET + " · bestand · physisch",
                "Nr. " + FakeSupersetServer.REVENUE_DATASET + " · umsatz_je_monat · virtuell");
        assertThat(found).contains("umsatz_je_monat").doesNotContain("bestand");
        assertThat(none).isEqualTo("Kein Dataset, dessen Name „gibtsnicht“ enthält.");
        assertThat(virtual).startsWith("Dataset umsatz_je_monat (Nr. " + FakeSupersetServer.REVENUE_DATASET + ")")
                .contains("virtuell (gespeicherte Abfrage)", "Zeitspalte: monat",
                "umsatz_tsd · NUMERIC · berechnet: umsatz / 1000", "summe_umsatz · SUM(umsatz)",
                "Abfrage des Datasets:", "FROM lager.lieferung");
        assertThat(physical).contains("physisch (Tabelle)", "menge · INTEGER").doesNotContain("Abfrage des Datasets");
        assertThat(run(SqlLabChatTools.DATASET, "{}")).startsWith("Abgelehnt: nr fehlt");
    }

    @Test
    void readsWritesAndCreatesTheDraftAndSaysThatNothingRan() {
        String empty = run(SqlLabChatTools.DRAFT_READ, "{}");
        String written = run(SqlLabChatTools.DRAFT_WRITE, "{\"sql\":\"SELECT nr FROM lager.artikel\"}");
        String read = run(SqlLabChatTools.DRAFT_READ, "{}");
        String created = run(SqlLabChatTools.DRAFT_CREATE,
                "{\"titel\":\"Umsatz\",\"sql\":\"SELECT SUM(betrag) FROM lager.lieferung\"}");

        assertThat(empty).contains("kein Entwurf offen");
        assertThat(written).contains("Entwurf „Entwurf 1“ geschrieben", SqlLabChatTools.NOT_EXECUTED);
        assertThat(read).contains("Datenbank Lagerverwaltung", "Schema lager", "SELECT nr FROM lager.artikel");
        assertThat(created).contains("Neuer Entwurf „Umsatz“", SqlLabChatTools.NOT_EXECUTED);
        assertThat(drafts.all).extracting(SqlDraft::title).containsExactly("Entwurf 1", "Umsatz");
        assertThat(drafts.all.get(1).sql()).isEqualTo("SELECT SUM(betrag) FROM lager.lieferung");
        assertThat(run(SqlLabChatTools.DRAFT_WRITE, "{}")).isEqualTo("Abgelehnt: sql fehlt.");
        assertThat(fake.requests()).as("der Entwurf lebt im Editor, nicht beim Server").isEmpty();
    }

    @Test
    void readsOnlyAResultTheUserProduced() {
        assertThat(run(SqlLabChatTools.RESULT, "{}")).isEqualTo(SqlLabChatTools.NO_RESULT);

        SqlRun run = SqlRun.in(WAREHOUSE, null, "lager", "SELECT nr, bezeichnung, preis FROM artikel", 100);
        lastRun.set(new SqlRunReport(run, SqlRunState.SUCCESS, new SqlResult(
                List.of(new SqlResult.Column("nr", "INTEGER", false), new SqlResult.Column("bezeichnung", "VARCHAR",
                        false), new SqlResult.Column("preis", "NUMERIC", false)),
                List.of(List.of(1, "Schraube\tM4", 0.25), Arrays.asList(2, null, 1200000.5)),
                run.sql(), 100, false), null, Instant.now(), Duration.ofMillis(120)));
        String result = run(SqlLabChatTools.RESULT, "{}");

        assertThat(result).contains("Ergebnis der letzten Abfrage des Benutzers", "SELECT nr, bezeichnung, preis",
                "2 Zeilen", "nr (INTEGER)\tbezeichnung (VARCHAR)\tpreis (NUMERIC)", "1\tSchraube M4\t0.25",
                "2\tNULL\t1200000.5");

        lastRun.set(new SqlRunReport(run, SqlRunState.FAILED, null, FakeSupersetServer.BROKEN_SQL_MESSAGE,
                Instant.now(), Duration.ofMillis(5)));
        assertThat(run(SqlLabChatTools.RESULT, "{}")).contains(SqlRunState.FAILED.label(),
                FakeSupersetServer.BROKEN_SQL_MESSAGE, "SELECT nr, bezeichnung, preis FROM artikel");
        assertThat(fake.requests()).as("das Ergebnis kommt aus dem Speicher der App").isEmpty();
    }

    @Test
    void refusesOnceAnotherConnectionIsShownAndSaysSoWithoutOne() {
        stillShown.set(false);
        assertThat(run(SqlLabChatTools.DATABASES, "{}")).isEqualTo(SqlLabChatTools.SWITCHED);
        assertThat(run(SqlLabChatTools.DRAFT_WRITE, "{\"sql\":\"SELECT 1\"}")).isEqualTo(SqlLabChatTools.SWITCHED);
        assertThat(drafts.all).isEmpty();

        SqlLabChatTools none = new SqlLabChatTools(null, null, null, null);
        assertThat(none.run(new AiChat.ToolCall("1", SqlLabChatTools.TABLES, "{}")))
                .isEqualTo(SqlLabChatTools.NO_SESSION);
        assertThat(none.run(new AiChat.ToolCall("2", SqlLabChatTools.DRAFT_WRITE, "{\"sql\":\"SELECT 1\"}")))
                .isEqualTo(SqlLabChatTools.NO_EDITOR);
        assertThat(none.run(new AiChat.ToolCall("3", SqlLabChatTools.RESULT, "{}")))
                .isEqualTo(SqlLabChatTools.NO_RESULT);
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void theRulesTellTheModelThatOnlyTheUserExecutes() {
        assertThat(String.join("\n", SqlLabChatTools.rules())).contains("Du kannst kein SQL ausführen",
                SqlLabChatTools.DRAFT_WRITE, SqlLabChatTools.RESULT);
        assertThat(tools.describe(new AiChat.ToolCall("1", SqlLabChatTools.TABLE, "{}")))
                .isEqualTo("Liest den Aufbau einer Tabelle");
    }

    @Test
    void reportsWhatItIsReading() {
        List<String> reports = new ArrayList<>();

        ToolProgress.within(reports::add, () -> run(SqlLabChatTools.TABLES,
                "{\"datenbank\":\"Lagerverwaltung\",\"schema\":\"lager\"}"));

        assertThat(reports).containsExactly("Liest die Datenbankverbindungen …",
                "Liest Tabellen und Sichten von lager …");
    }

    /** Die Entwürfe eines Editors im Speicher, mit der Wahl von Datenbank und Schema wie im Editor. */
    private static final class MemoryDrafts implements SqlDrafts {

        private final List<SqlDraft> all = new ArrayList<>();
        private int shown = -1;

        @Override
        public Optional<SqlDraft> current() {
            return shown < 0 ? Optional.empty() : Optional.of(all.get(shown));
        }

        @Override
        public SqlDraft write(String sql) {
            if (shown < 0) {
                return create("", sql);
            }
            SqlDraft before = all.get(shown);
            SqlDraft next = new SqlDraft(before.title(), sql, before.database(), before.catalog(), before.schema());
            all.set(shown, next);
            return next;
        }

        @Override
        public SqlDraft create(String title, String sql) {
            SqlDraft next = new SqlDraft(title.isBlank() ? "Entwurf " + (all.size() + 1) : title, sql,
                    FakeSupersetServer.WAREHOUSE_NAME, "", "lager");
            all.add(next);
            shown = all.size() - 1;
            return next;
        }
    }
}
