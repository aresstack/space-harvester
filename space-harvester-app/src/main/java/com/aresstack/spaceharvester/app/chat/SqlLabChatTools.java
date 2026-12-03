package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.deck.sqllab.SqlCatalog;
import com.aresstack.spaceharvester.deck.sqllab.SqlColumn;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlDataset;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetDetails;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetPage;
import com.aresstack.spaceharvester.deck.sqllab.SqlDraft;
import com.aresstack.spaceharvester.deck.sqllab.SqlDrafts;
import com.aresstack.spaceharvester.deck.sqllab.SqlResult;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunReport;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunState;
import com.aresstack.spaceharvester.deck.sqllab.SqlSchemaRef;
import com.aresstack.spaceharvester.deck.sqllab.SqlTable;
import com.aresstack.spaceharvester.deck.sqllab.SqlTableStructure;
import com.aresstack.spaceharvester.deck.sqllab.SqlValues;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/**
 * Die Werkzeuge des Bereichs SQL Lab (Command Deck): Datenquellen erkunden (Datenbankverbindungen, Kataloge,
 * Schemata, Tabellen, Sichten, Spalten mit Datentypen, Datasets) und den SQL-Entwurf im Editor lesen, schreiben oder
 * neu anlegen. Dazu das Ergebnis der letzten Abfrage lesen, die der Benutzer selbst ausgeführt hat.
 *
 * <p>Ausführen kann diese Klasse nichts, und das liegt nicht an einer Regel in der Systemnachricht: Sie bekommt nur
 * den {@link SqlCatalog} (Metadaten lesen, der Adapter lässt darüber keine andere Anfrage zum Server) und die
 * {@link SqlDrafts} (Text im Editor). Den Port zum Ausführen, die Sitzung und die Verbindung kennt sie nicht
 * ({@code SqlLabChatSeparationTest}); ein Werkzeug für beliebige Aufrufe der Superset-API gibt es nicht.
 */
public final class SqlLabChatTools implements ChatToolset {

    public static final String DATABASES = "datenbanken_auflisten";
    public static final String SCHEMAS = "schemata_auflisten";
    public static final String TABLES = "tabellen_auflisten";
    public static final String TABLE = "tabelle_beschreiben";
    public static final String DATASETS = "datasets_suchen";
    public static final String DATASET = "dataset_beschreiben";
    public static final String DRAFT_READ = "sql_entwurf_lesen";
    public static final String DRAFT_WRITE = "sql_entwurf_schreiben";
    public static final String DRAFT_CREATE = "sql_entwurf_anlegen";
    public static final String RESULT = "ergebnis_lesen";

    /** Antworten ohne Werkzeuglauf; öffentlich, damit Tests anderer Pakete den Wortlaut nicht abschreiben. */
    public static final String NO_SESSION = "Im Bereich SQL Lab ist keine verbundene Verbindung gewählt. Bitte den "
            + "Benutzer, eine Verbindung zu öffnen.";
    public static final String NO_EDITOR = "Es ist kein SQL-Editor zu sehen (keine Verbindung gewählt). Bitte den "
            + "Benutzer, eine Verbindung zu öffnen.";
    public static final String SWITCHED = "Der Benutzer hat inzwischen eine andere SQL-Lab-Verbindung gewählt; er "
            + "soll die Frage dort neu stellen.";
    public static final String NOT_EXECUTED = "Ausgeführt wurde nichts: Ausführen kann nur der Benutzer (Knopf "
            + "„Ausführen“ oder Strg+Eingabe im Editor).";
    public static final String NO_RESULT = "Der Benutzer hat in dieser Verbindung noch keine Abfrage ausgeführt. "
            + NOT_EXECUTED;
    private static final String NULL = "NULL";
    private static final char COLUMN_SEPARATOR = '\t';
    private static final String FIELD_SEPARATOR = " · ";

    private final SqlCatalog catalog;
    private final SqlDrafts drafts;
    private final Supplier<Optional<SqlRunReport>> lastRun;
    private final BooleanSupplier stillShown;
    /** Die Datenbankverbindungen, einmal je Frage gelesen (Namen auflösen). */
    private volatile List<SqlDatabase> databases;
    /** Das zuletzt gelesene Ergebnis als Text, damit {@value #RESULT} beim Weiterlesen nicht neu aufbaut. */
    private volatile SqlRunReport resultOf;
    private volatile String resultText;

    /**
     * @param catalog    Metadaten der beim Senden gewählten Verbindung, {@code null} ohne verbundene Verbindung
     * @param drafts     die Entwürfe im Editor dieser Verbindung, {@code null} ohne Editor
     * @param lastRun    was aus der letzten Abfrage geworden ist, die der Benutzer dort ausgeführt hat
     * @param stillShown ob diese Verbindung noch gewählt ist
     */
    public SqlLabChatTools(SqlCatalog catalog, SqlDrafts drafts, Supplier<Optional<SqlRunReport>> lastRun,
                           BooleanSupplier stillShown) {
        this.catalog = catalog;
        this.drafts = drafts;
        this.lastRun = lastRun == null ? Optional::empty : lastRun;
        this.stillShown = stillShown == null ? () -> true : stillShown;
    }

    /** Die Regeln für die Systemnachricht. Sie erklären dem Modell die Trennung; durchgesetzt wird sie im Code. */
    public static List<String> rules() {
        return List.of(
                "Mit " + DATABASES + ", " + SCHEMAS + ", " + TABLES + " und " + TABLE + " erkundest du die "
                        + "Datenquellen (nur Metadaten: Datenbanken, Kataloge, Schemata, Tabellen, Sichten, Spalten "
                        + "mit Datentypen), mit " + DATASETS + " und " + DATASET + " die Superset-Datasets, auch "
                        + "virtuelle. Lies nur, was die Frage braucht: erst Schemata, dann die Tabellen eines "
                        + "Schemas, dann einzelne Tabellen.",
                "Mit " + DRAFT_READ + " liest du den SQL-Entwurf im Editor, mit " + DRAFT_WRITE + " ersetzt du "
                        + "seinen Text, mit " + DRAFT_CREATE + " legst du einen neuen Entwurf in einem eigenen "
                        + "Reiter an.",
                "Du kannst kein SQL ausführen; dafür gibt es kein Werkzeug. Schreibe die Abfrage in den Entwurf und "
                        + "bitte den Benutzer, sie mit dem Knopf „Ausführen“ zu starten. Was er ausgeführt hat, "
                        + "liest du danach mit " + RESULT + ".");
    }

    @Override
    public List<AiChat.Tool> definitions() {
        String database = "\"datenbank\":{\"type\":\"string\",\"description\":\"Name der Datenbankverbindung aus "
                + DATABASES + "\"}";
        String catalogName = "\"katalog\":{\"type\":\"string\",\"description\":\"Katalog, nur bei Datenbanken mit "
                + "Katalogen; ohne Angabe der Standard\"}";
        String from = "\"ab\":{\"type\":\"integer\"}";
        return List.of(
                new AiChat.Tool(DATABASES, "Listet die Datenbankverbindungen, die für SQL Lab freigegeben sind; "
                        + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{" + from + "}}"),
                new AiChat.Tool(SCHEMAS, "Listet die Schemata einer Datenbank, bei Datenbanken mit Katalogen auch "
                        + "ihre Kataloge; " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{" + database + "," + catalogName + "," + from + "},"
                                + "\"required\":[\"datenbank\"]}"),
                new AiChat.Tool(TABLES, "Listet Tabellen und Sichten eines Schemas, mit enthaelt nur die passenden; "
                        + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{" + database + "," + catalogName + ","
                                + "\"schema\":{\"type\":\"string\"},"
                                + "\"enthaelt\":{\"type\":\"string\",\"description\":\"nur Namen, die das "
                                + "enthalten\"}," + from + "},\"required\":[\"datenbank\",\"schema\"]}"),
                new AiChat.Tool(TABLE, "Liest den Aufbau einer Tabelle oder Sicht: Spalten, Datentypen, Schlüssel, "
                        + "Kommentare; " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{" + database + "," + catalogName + ","
                                + "\"schema\":{\"type\":\"string\"},\"tabelle\":{\"type\":\"string\"}," + from
                                + "},\"required\":[\"datenbank\",\"schema\",\"tabelle\"]}"),
                new AiChat.Tool(DATASETS, "Sucht Superset-Datasets nach ihrem Namen (physische und virtuelle), "
                        + "seitenweise.",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"enthaelt\":{\"type\":\"string\",\"description\":\"Teil des Namens; ohne Angabe "
                                + "alle\"},"
                                + "\"seite\":{\"type\":\"integer\",\"description\":\"Seite ab 0, Vorgabe 0\"}}}"),
                new AiChat.Tool(DATASET, "Liest ein Dataset: Spalten (auch berechnete), Kennzahlen und bei einem "
                        + "virtuellen Dataset seine Abfrage; " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{\"nr\":{\"type\":\"integer\",\"description\":"
                                + "\"Nummer des Datasets aus " + DATASETS + "\"}," + from + "},"
                                + "\"required\":[\"nr\"]}"),
                new AiChat.Tool(DRAFT_READ, "Liest den SQL-Entwurf, den der Editor gerade zeigt, mit gewählter "
                        + "Datenbank, Katalog und Schema; " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{\"ab\":{\"type\":\"integer\"}}}"),
                new AiChat.Tool(DRAFT_WRITE, "Ersetzt den Text des gezeigten SQL-Entwurfs im Editor (der Benutzer "
                        + "kann es rückgängig machen). Führt nichts aus.",
                        "{\"type\":\"object\",\"properties\":{\"sql\":{\"type\":\"string\"}},"
                                + "\"required\":[\"sql\"]}"),
                new AiChat.Tool(DRAFT_CREATE, "Legt einen neuen SQL-Entwurf in einem eigenen Reiter an und zeigt "
                        + "ihn; der bisherige bleibt. Führt nichts aus.",
                        "{\"type\":\"object\",\"properties\":{\"titel\":{\"type\":\"string\"},"
                                + "\"sql\":{\"type\":\"string\"}},\"required\":[\"sql\"]}"),
                new AiChat.Tool(RESULT, "Liest das Ergebnis der letzten Abfrage, die der Benutzer selbst ausgeführt "
                        + "hat (oder ihren Fehler); " + DeckChatTools.PIECE,
                        "{\"type\":\"object\",\"properties\":{\"ab\":{\"type\":\"integer\"}}}"));
    }

    @Override
    public String describe(AiChat.ToolCall call) {
        return switch (call.name()) {
            case DATABASES -> "Liest die Datenbankverbindungen";
            case SCHEMAS -> "Liest Kataloge und Schemata";
            case TABLES -> "Liest Tabellen und Sichten";
            case TABLE -> "Liest den Aufbau einer Tabelle";
            case DATASETS -> "Sucht Datasets";
            case DATASET -> "Liest ein Dataset";
            case DRAFT_READ -> "Liest den SQL-Entwurf";
            case DRAFT_WRITE -> "Schreibt den SQL-Entwurf";
            case DRAFT_CREATE -> "Legt einen SQL-Entwurf an";
            case RESULT -> "Liest das Ergebnis";
            default -> "Werkzeug";
        };
    }

    @Override
    public String run(AiChat.ToolCall call) {
        if (!stillShown.getAsBoolean()) {
            return SWITCHED;
        }
        JsonNode arguments = DeckChatTools.arguments(call);
        try {
            return switch (call.name()) {
                case DATABASES -> catalog == null ? NO_SESSION : listDatabases(arguments);
                case SCHEMAS -> catalog == null ? NO_SESSION : listSchemas(arguments);
                case TABLES -> catalog == null ? NO_SESSION : listTables(arguments);
                case TABLE -> catalog == null ? NO_SESSION : describeTable(arguments);
                case DATASETS -> catalog == null ? NO_SESSION : searchDatasets(arguments);
                case DATASET -> catalog == null ? NO_SESSION : describeDataset(arguments);
                case DRAFT_READ -> drafts == null ? NO_EDITOR : readDraft(arguments);
                case DRAFT_WRITE -> drafts == null ? NO_EDITOR : writeDraft(arguments);
                case DRAFT_CREATE -> drafts == null ? NO_EDITOR : createDraft(arguments);
                case RESULT -> readResult(arguments);
                default -> "Unbekanntes Werkzeug.";
            };
        } catch (IOException | RuntimeException e) {
            return "SQL Lab meldet einen Fehler: " + (e.getMessage() == null ? e.getClass().getSimpleName()
                    : e.getMessage());
        }
    }

    // ---- Metadaten --------------------------------------------------------------------------------------------------

    private List<SqlDatabase> databases() throws IOException {
        List<SqlDatabase> known = databases;
        if (known == null) {
            ToolProgress.report("Liest die Datenbankverbindungen …");
            known = catalog.databases();
            databases = known;
        }
        return known;
    }

    /** Wo ein langes Ergebnis weitergeht ({@code ab}); die Länge je Aufruf richtet sich nach dem Modell. */
    private static int from(JsonNode arguments) {
        return arguments.path("ab").asInt(0);
    }

    private String listDatabases(JsonNode arguments) throws IOException {
        List<SqlDatabase> found = databases();
        if (found.isEmpty()) {
            return "Für SQL Lab ist keine Datenbankverbindung freigegeben.";
        }
        StringBuilder b = new StringBuilder();
        for (SqlDatabase database : found) {
            b.append(database.name());
            if (!database.backend().isEmpty()) {
                b.append(FIELD_SEPARATOR).append(database.backend());
            }
            b.append(FIELD_SEPARATOR).append(database.hasCatalogs() ? "mit Katalogen" : "ohne Kataloge");
            b.append(FIELD_SEPARATOR).append(database.runsAsync() ? "Abfragen laufen im Hintergrund"
                    : "Abfragen antworten sofort").append('\n');
        }
        return DeckChatTools.page(count(found.size(), "Datenbankverbindung", "Datenbankverbindungen"), b.toString(),
                from(arguments));
    }

    /** Die Datenbank mit diesem Namen (ohne Groß/klein) oder dieser Nummer; sonst eine Ablehnung mit den Namen. */
    private SqlDatabase database(JsonNode arguments) throws IOException {
        String wanted = arguments.path("datenbank").asString("").strip();
        if (wanted.isEmpty()) {
            throw new Refusal("Abgelehnt: datenbank fehlt.");
        }
        List<SqlDatabase> known = databases();
        return known.stream()
                .filter(candidate -> candidate.name().equalsIgnoreCase(wanted)
                        || String.valueOf(candidate.id()).equals(wanted))
                .findFirst()
                .orElseThrow(() -> new Refusal("Keine Datenbankverbindung „" + wanted + "“. Es gibt: "
                        + String.join(", ", known.stream().map(SqlDatabase::name).toList()) + "."));
    }

    private String listSchemas(JsonNode arguments) throws IOException {
        SqlDatabase database = database(arguments);
        String inCatalog = arguments.path("katalog").asString("").strip();
        StringBuilder b = new StringBuilder();
        if (database.hasCatalogs()) {
            ToolProgress.report("Liest die Kataloge von " + database.name() + " …");
            List<String> catalogs = catalog.catalogs(database.id(), false);
            b.append("Kataloge (").append(catalogs.size()).append("): ").append(names(catalogs)).append('\n');
        }
        ToolProgress.report("Liest die Schemata von " + database.name() + " …");
        List<String> schemas = catalog.schemas(database.id(), inCatalog.isEmpty() ? null : inCatalog, false);
        b.append("Schemata (").append(schemas.size()).append("): ").append(names(schemas));
        return DeckChatTools.page("Schemata von " + database.name()
                + (inCatalog.isEmpty() ? database.hasCatalogs() ? " (Standard-Katalog)" : ""
                : " im Katalog " + inCatalog), b.toString(), from(arguments));
    }

    private SqlSchemaRef schema(SqlDatabase database, JsonNode arguments) {
        String name = arguments.path("schema").asString("").strip();
        if (name.isEmpty()) {
            throw new Refusal("Abgelehnt: schema fehlt.");
        }
        return new SqlSchemaRef(database.id(), arguments.path("katalog").asString("").strip(), name);
    }

    private String listTables(JsonNode arguments) throws IOException {
        SqlDatabase database = database(arguments);
        SqlSchemaRef schema = schema(database, arguments);
        String needle = arguments.path("enthaelt").asString("").strip().toLowerCase(Locale.GERMANY);
        ToolProgress.report("Liest Tabellen und Sichten von " + schema.schema() + " …");
        List<SqlTable> found = catalog.tables(schema, false).stream()
                .filter(table -> needle.isEmpty() || table.name().toLowerCase(Locale.GERMANY).contains(needle))
                .toList();
        if (found.isEmpty()) {
            return "Keine Tabelle oder Sicht in " + schema.schema()
                    + (needle.isEmpty() ? "." : ", deren Name „" + needle + "“ enthält.");
        }
        StringBuilder b = new StringBuilder();
        for (SqlTable table : found) {
            b.append(table.name()).append(FIELD_SEPARATOR).append(table.kind().label()).append('\n');
        }
        return DeckChatTools.page(count(found.size(), "Tabelle oder Sicht", "Tabellen und Sichten") + " in "
                + database.name() + "." + schema.schema(), b.toString(), from(arguments));
    }

    private String describeTable(JsonNode arguments) throws IOException {
        SqlDatabase database = database(arguments);
        SqlSchemaRef schema = schema(database, arguments);
        String table = arguments.path("tabelle").asString("").strip();
        if (table.isEmpty()) {
            return "Abgelehnt: tabelle fehlt.";
        }
        ToolProgress.report("Liest den Aufbau von " + schema.schema() + "." + table + " …");
        SqlTableStructure structure = catalog.table(schema, table);
        StringBuilder b = new StringBuilder();
        if (!structure.comment().isEmpty()) {
            b.append(structure.comment()).append('\n');
        }
        b.append("Spalten (").append(structure.columns().size()).append("):\n");
        for (SqlColumn column : structure.columns()) {
            b.append(column.name());
            if (!column.fullType().isEmpty()) {
                b.append(FIELD_SEPARATOR).append(column.fullType());
            }
            if (!column.keys().isEmpty()) {
                b.append(FIELD_SEPARATOR).append("Schlüssel ").append(String.join(", ", column.keys()));
            }
            if (!column.comment().isEmpty()) {
                b.append(FIELD_SEPARATOR).append(column.comment());
            }
            b.append('\n');
        }
        return DeckChatTools.page(database.name() + "." + schema.schema() + "." + structure.name(), b.toString(),
                from(arguments));
    }

    private String searchDatasets(JsonNode arguments) throws IOException {
        String needle = arguments.path("enthaelt").asString("").strip();
        int page = Math.max(0, arguments.path("seite").asInt(0));
        ToolProgress.report(needle.isEmpty() ? "Liest Datasets …" : "Sucht Datasets mit „" + needle + "“ …");
        SqlDatasetPage found = catalog.datasets(needle, page);
        if (found.datasets().isEmpty()) {
            return page > 0 ? "Keine weiteren Datasets (insgesamt " + found.total() + ")."
                    : needle.isEmpty() ? "Es gibt keine Datasets." : "Kein Dataset, dessen Name „" + needle
                    + "“ enthält.";
        }
        StringBuilder b = new StringBuilder("Datasets (Seite ").append(page).append(", ")
                .append(found.datasets().size()).append(" von ").append(found.total()).append("):\n");
        for (SqlDataset dataset : found.datasets()) {
            b.append("Nr. ").append(dataset.id()).append(FIELD_SEPARATOR).append(dataset.name())
                    .append(FIELD_SEPARATOR).append(dataset.virtual() ? "virtuell" : "physisch");
            if (!dataset.databaseName().isEmpty()) {
                b.append(FIELD_SEPARATOR).append("Datenbank ").append(dataset.databaseName());
            }
            if (!dataset.schema().isEmpty()) {
                b.append(FIELD_SEPARATOR).append("Schema ").append(dataset.schema());
            }
            b.append('\n');
        }
        return b.toString();
    }

    private String describeDataset(JsonNode arguments) throws IOException {
        if (!arguments.path("nr").isIntegralNumber()) {
            return "Abgelehnt: nr fehlt (Nummer des Datasets aus " + DATASETS + ").";
        }
        int id = arguments.path("nr").asInt();
        ToolProgress.report("Liest das Dataset Nr. " + id + " …");
        SqlDatasetDetails details = catalog.dataset(id);
        SqlDataset dataset = details.dataset();
        StringBuilder b = new StringBuilder(dataset.virtual() ? "virtuell (gespeicherte Abfrage)"
                : "physisch (Tabelle)");
        if (!dataset.databaseName().isEmpty()) {
            b.append(FIELD_SEPARATOR).append("Datenbank ").append(dataset.databaseName());
        }
        if (!dataset.catalog().isEmpty()) {
            b.append(FIELD_SEPARATOR).append("Katalog ").append(dataset.catalog());
        }
        if (!dataset.schema().isEmpty()) {
            b.append(FIELD_SEPARATOR).append("Schema ").append(dataset.schema());
        }
        b.append('\n');
        if (!dataset.description().isEmpty()) {
            b.append(dataset.description()).append('\n');
        }
        if (!details.timeColumn().isEmpty()) {
            b.append("Zeitspalte: ").append(details.timeColumn()).append('\n');
        }
        b.append("Spalten (").append(details.columns().size()).append("):\n");
        for (SqlDatasetDetails.Column column : details.columns()) {
            b.append(column.name());
            if (!column.type().isEmpty()) {
                b.append(FIELD_SEPARATOR).append(column.type());
            }
            if (!column.expression().isEmpty()) {
                b.append(FIELD_SEPARATOR).append("berechnet: ").append(column.expression());
            }
            if (!column.label().isEmpty()) {
                b.append(FIELD_SEPARATOR).append(column.label());
            }
            if (!column.description().isEmpty()) {
                b.append(FIELD_SEPARATOR).append(column.description());
            }
            b.append('\n');
        }
        if (!details.metrics().isEmpty()) {
            b.append("Kennzahlen (").append(details.metrics().size()).append("):\n");
            for (SqlDatasetDetails.Metric metric : details.metrics()) {
                b.append(metric.name()).append(FIELD_SEPARATOR).append(metric.expression());
                if (!metric.label().isEmpty()) {
                    b.append(FIELD_SEPARATOR).append(metric.label());
                }
                if (!metric.description().isEmpty()) {
                    b.append(FIELD_SEPARATOR).append(metric.description());
                }
                b.append('\n');
            }
        }
        if (!details.sql().isEmpty()) {
            b.append("Abfrage des Datasets:\n").append(details.sql()).append('\n');
        }
        return DeckChatTools.page("Dataset " + dataset.name() + " (Nr. " + dataset.id() + ")", b.toString(),
                from(arguments));
    }

    private static String names(List<String> all) {
        return all.isEmpty() ? "keine" : String.join(", ", all);
    }

    private static String count(int number, String one, String many) {
        return number + " " + (number == 1 ? one : many);
    }

    // ---- Entwurf ----------------------------------------------------------------------------------------------------

    private String readDraft(JsonNode arguments) {
        SqlDraft draft = drafts.current().orElse(null);
        if (draft == null) {
            return "Im Editor ist kein Entwurf offen. Mit " + DRAFT_CREATE + " legst du einen an.";
        }
        String head = context(draft);
        if (draft.sql().isBlank()) {
            return head + "\nDer Entwurf ist leer.";
        }
        return head + "\n" + DeckChatTools.page("SQL-Entwurf „" + draft.title() + "“", draft.sql(),
                from(arguments));
    }

    private String writeDraft(JsonNode arguments) {
        String sql = arguments.path("sql").asString("");
        if (sql.isBlank()) {
            return "Abgelehnt: sql fehlt.";
        }
        SqlDraft written = drafts.write(sql);
        return "Entwurf „" + written.title() + "“ geschrieben (" + written.sql().length() + " Zeichen). "
                + NOT_EXECUTED;
    }

    private String createDraft(JsonNode arguments) {
        String sql = arguments.path("sql").asString("");
        if (sql.isBlank()) {
            return "Abgelehnt: sql fehlt.";
        }
        SqlDraft created = drafts.create(arguments.path("titel").asString(""), sql);
        return "Neuer Entwurf „" + created.title() + "“ angelegt und im Editor gezeigt (" + created.sql().length()
                + " Zeichen). " + NOT_EXECUTED;
    }

    private static String context(SqlDraft draft) {
        return "Entwurf „" + draft.title() + "“" + FIELD_SEPARATOR + "Datenbank "
                + (draft.database().isEmpty() ? "nicht gewählt" : draft.database())
                + (draft.catalog().isEmpty() ? "" : FIELD_SEPARATOR + "Katalog " + draft.catalog())
                + FIELD_SEPARATOR + "Schema " + (draft.schema().isEmpty() ? "Standard" : draft.schema());
    }

    // ---- Ergebnis des Benutzers -------------------------------------------------------------------------------------

    private String readResult(JsonNode arguments) {
        SqlRunReport report = lastRun.get().orElse(null);
        if (report == null) {
            return NO_RESULT;
        }
        if (report.state() != SqlRunState.SUCCESS || report.result() == null) {
            return "Die letzte Abfrage des Benutzers endete mit „" + report.state().label() + "“"
                    + (report.error() == null || report.error().isBlank() ? "." : ":\n" + report.error())
                    + "\nAbfrage:\n" + report.run().sql();
        }
        String text = resultText;
        if (resultOf != report || text == null) {
            text = table(report);
            resultText = text;
            resultOf = report;
        }
        return DeckChatTools.page("Ergebnis der letzten Abfrage des Benutzers", text, from(arguments));
    }

    /** Das Ergebnis als Text: die Abfrage, eine Kopfzeile mit Spalten und Datentypen, dann je Zeile die Werte. */
    private static String table(SqlRunReport report) {
        SqlResult result = report.result();
        StringBuilder b = new StringBuilder("Abfrage:\n").append(report.run().sql()).append('\n');
        b.append(result.rows().size()).append(result.rows().size() == 1 ? " Zeile" : " Zeilen");
        if (result.limitReached()) {
            b.append(", das Zeilenlimit ist erreicht (es kann weitere Zeilen geben)");
        }
        b.append(". Spalten durch Tabulator getrennt:\n");
        List<String> head = new ArrayList<>();
        for (SqlResult.Column column : result.columns()) {
            head.add(column.type().isEmpty() ? column.name() : column.name() + " (" + column.type() + ")");
        }
        b.append(String.join(String.valueOf(COLUMN_SEPARATOR), head)).append('\n');
        for (List<Object> row : result.rows()) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) {
                    b.append(COLUMN_SEPARATOR);
                }
                String value = SqlValues.text(row.get(i));
                b.append(value == null ? NULL : value.replace(COLUMN_SEPARATOR, ' ').replace('\n', ' '));
            }
            b.append('\n');
        }
        return b.toString();
    }

    /** Eine Ablehnung mit Grund für das Modell. */
    private static final class Refusal extends RuntimeException {

        Refusal(String message) {
            super(message);
        }
    }
}
