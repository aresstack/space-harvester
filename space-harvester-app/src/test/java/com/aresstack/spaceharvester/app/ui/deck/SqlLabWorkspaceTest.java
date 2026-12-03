package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.controls.ClosableTab;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTree;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlDataset;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetDetails;
import com.aresstack.spaceharvester.deck.sqllab.SqlDraft;
import com.aresstack.spaceharvester.deck.sqllab.SqlDrafts;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSession;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSessions;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabState;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunState;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetServer;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetLogin;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetSqlLabServer;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.AbstractButton;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Der Bereich „SQL Lab“ gegen den nachgestellten Superset-Server {@link FakeSupersetServer}; alle Daten erfunden.
 * Ausgeführt wird in diesen Tests wie in der App: nur durch eine Eingabe (Mausklick, Tastendruck), die über die
 * Ereigniswarteschlange kommt ({@link TestInput}).
 */
class SqlLabWorkspaceTest {

    private static final List<String> KEYS = List.of(SqlLabConnectForm.SERVER_KEY, SqlLabConnectForm.LOGIN_KEY,
            SqlLabConnectForm.USE_PROXY_KEY, SqlLabEditorPane.DATABASE_KEY, SqlLabEditorPane.ROW_LIMIT_KEY);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    /** Breite und Höhe eines schmalen Editors, in dem die Auswahllisten nicht mehr in voller Breite passen. */
    private static final int NARROW = 520;
    private static final int ROOM_HEIGHT = 400;
    /** Kennung eines Datasets, das der nachgestellte Server nicht kennt. */
    private static final int UNLISTED_DATASET = 99;
    private static final KeyStroke CTRL_ENTER = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK);

    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();
    private FakeSupersetServer fake;
    private SqlLabWorkspace workspace;

    @TempDir
    Path downloads;

    @BeforeEach
    @AfterEach
    void clean() throws Exception {
        if (workspace != null) {
            SwingUtilities.invokeAndWait(workspace::shutdown);
            workspace = null;
        }
        if (fake != null) {
            fake.close();
            fake = null;
        }
        KEYS.forEach(key -> AppState.shared().put(key, (String) null));
    }

    @AfterEach
    void stop() {
        background.shutdownNow();
    }

    private void build(SupersetLogin... logins) throws Exception {
        build(List::of, logins);
    }

    private void build(Supplier<List<SqlLabLoginField>> fields, SupersetLogin... logins) throws Exception {
        fake = new FakeSupersetServer();
        SqlLabSessions sessions = new SqlLabSessions(new SupersetSqlLabServer(HttpClientFactory.direct(),
                () -> TIMEOUT, logins.length == 0 ? List.of(SupersetLogin.none()) : List.of(logins)), background,
                new UserGesture());
        SwingUtilities.invokeAndWait(() -> workspace = new SqlLabWorkspace(sessions, fields));
    }

    /** Verbindet über das Formular und wartet, bis die Datenbanken da sind. */
    private SqlLabView connect() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            workspace.form().offerLogins();
            workspace.form().address.setText(fake.address().toString());
            workspace.form().submit();
        });
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == SqlLabState.CONNECTED), "verbunden");
        SqlLabView view = onEdt(() -> workspace.view(workspace.selected()));
        await(() -> onEdt(() -> view.editor().database.getItemCount() == 2), "Datenbanken im Editor");
        return view;
    }

    // ---- Verbinden --------------------------------------------------------------------------------------------------

    @Test
    void withoutARememberedServerShowsTheFormAndAsksNothing() throws Exception {
        build();

        SwingUtilities.invokeAndWait(() -> workspace.connect());

        assertThat(onEdt(() -> workspace.selected())).isNull();
        assertThat(onEdt(() -> workspace.sessionCount())).isZero();
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void connectsWithTheRememberedServerWithoutTheForm() throws Exception {
        build();
        AppState.shared().put(SqlLabConnectForm.SERVER_KEY, fake.address().toString());

        SwingUtilities.invokeAndWait(() -> workspace.connect());

        await(() -> onEdt(() -> workspace.connectedCount() == 1), "verbunden");
        assertThat(onEdt(() -> workspace.homeLines())).containsExactly("1 Verbindung offen",
                "Server: " + fake.address());
        assertThat(fake.executions()).as("Verbinden führt nichts aus").isZero();
    }

    @Test
    void anAddressThatIsNoneStaysInTheFormWithTheReason() throws Exception {
        build();

        SwingUtilities.invokeAndWait(() -> {
            workspace.form().address.setText("kein server");
            workspace.form().submit();
        });

        assertThat(onEdt(() -> workspace.form().problemText())).isNotBlank();
        assertThat(onEdt(() -> workspace.sessionCount())).isZero();
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void aServerThatCannotBeReachedReturnsToTheFormWithTheReason() throws Exception {
        build();
        String gone = fake.address().toString();
        fake.close();
        fake = null;

        SwingUtilities.invokeAndWait(() -> {
            workspace.form().address.setText(gone);
            workspace.form().submit();
        });

        await(() -> onEdt(() -> !workspace.form().problemText().isBlank()), "Grund im Formular");
        assertThat(onEdt(() -> workspace.selected())).as("keine tote Sitzung").isNull();
        assertThat(onEdt(() -> workspace.sessionCount())).isZero();
    }

    @Test
    void theChoiceOfLoginAppearsOnlyWithMoreThanOneAndBringsItsOwnRows() throws Exception {
        List<String> accepted = new ArrayList<>();
        AtomicReference<String> refusal = new AtomicReference<>("Bitte einen KeePass-Eintrag wählen");
        JLabel entry = new JLabel("Eintrag");
        SqlLabLoginField field = new SqlLabLoginField() {
            @Override
            public String login() {
                return "schluessel";
            }

            @Override
            public String label() {
                return "KeePass-Eintrag";
            }

            @Override
            public JComponent field() {
                return entry;
            }

            @Override
            public Optional<String> accept() {
                accepted.add("gefragt");
                return Optional.ofNullable(refusal.get());
            }
        };
        build(() -> List.of(field), SupersetLogin.none(),
                new SupersetLogin("schluessel", "API-Schlüssel", SupersetLogin.none().authentication()));

        SwingUtilities.invokeAndWait(() -> workspace.form().offerLogins());
        assertThat(onEdt(() -> workspace.form().login.isVisible())).isTrue();
        assertThat(onEdt(() -> workspace.form().shownFields())).as("das erste Verfahren ist die Vorgabe").isEmpty();

        SwingUtilities.invokeAndWait(() -> {
            workspace.form().login.setSelectedIndex(1);
            workspace.form().address.setText(fake.address().toString());
            workspace.form().submit();
        });
        assertThat(onEdt(() -> workspace.form().shownFields())).containsExactly(field);
        assertThat(accepted).hasSize(1);
        assertThat(onEdt(() -> workspace.form().problemText())).isEqualTo("Bitte einen KeePass-Eintrag wählen");
        assertThat(onEdt(() -> workspace.sessionCount())).as("ohne Eintrag wird nicht verbunden").isZero();

        refusal.set(null);
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.connectedCount() == 1), "verbunden");
        assertThat(onEdt(() -> workspace.selected().profile().login())).isEqualTo("schluessel");
        assertThat(AppState.shared().get(SqlLabConnectForm.LOGIN_KEY)).isEqualTo("schluessel");
    }

    @Test
    void withOneLoginTheFormShowsNoChoice() throws Exception {
        build();

        SwingUtilities.invokeAndWait(() -> workspace.form().offerLogins());

        assertThat(onEdt(() -> workspace.form().login.isVisible())).isFalse();
    }

    // ---- Objektbrowser ----------------------------------------------------------------------------------------------

    @Test
    void theObjectBrowserReadsEachLevelOnlyWhenItIsOpened() throws Exception {
        build();
        SqlLabView view = connect();
        NavigationTree tree = view.browser().databaseTree();

        assertThat(rows(tree)).containsExactly(FakeSupersetServer.FLEET_NAME, FakeSupersetServer.WAREHOUSE_NAME);
        assertThat(fake.count("GET", "/api/v1/database/" + FakeSupersetServer.WAREHOUSE + "/tables/")).isZero();

        expand(tree, FakeSupersetServer.WAREHOUSE_NAME);
        await(() -> rows(tree).contains("lager"), "Schemata");
        expand(tree, "lager");
        await(() -> rows(tree).contains("artikel"), "Tabellen und Sichten");
        assertThat(rows(tree)).contains("bestand", "v_bestand_je_lager");
        expand(tree, "artikel");
        await(() -> rows(tree).contains("preis  ·  NUMERIC(10, 2)"), "Spalten mit Datentyp");
        assertThat(rows(tree)).contains("nr  ·  INTEGER", "bezeichnung  ·  VARCHAR(120)");

        // Datenbank mit Katalogen: erst die Kataloge, darunter ihre Schemata.
        expand(tree, FakeSupersetServer.FLEET_NAME);
        await(() -> rows(tree).contains("iceberg"), "Kataloge");
        expand(tree, "iceberg");
        await(() -> rows(tree).contains("fahrten"), "Schemata des Katalogs");

        assertThat(fake.executions()).as("Erkunden führt nichts aus").isZero();
        assertThat(fake.nonMetadataRequests()).isEmpty();
    }

    @Test
    void aSchemaThatMayNotBeReadShowsTheErrorAndNotAnEmptyList() throws Exception {
        build();
        SqlLabView view = connect();
        NavigationTree tree = view.browser().databaseTree();
        expand(tree, FakeSupersetServer.WAREHOUSE_NAME);
        await(() -> rows(tree).contains(FakeSupersetServer.FORBIDDEN_SCHEMA), "Schemata");

        expand(tree, FakeSupersetServer.FORBIDDEN_SCHEMA);

        await(() -> onEdt(() -> SqlLabObjectBrowser.error(node(tree, FakeSupersetServer.FORBIDDEN_SCHEMA)) != null),
                "Fehler am Knoten");
        assertThat(onEdt(() -> view.status().tone())).isEqualTo(StatusNote.Tone.ERROR);
    }

    @Test
    void theFilterNarrowsTheTablesThatWereRead() throws Exception {
        build();
        SqlLabView view = connect();
        NavigationTree tree = view.browser().databaseTree();
        expand(tree, FakeSupersetServer.WAREHOUSE_NAME);
        await(() -> rows(tree).contains("lager"), "Schemata");
        expand(tree, "lager");
        await(() -> rows(tree).contains("artikel"), "Tabellen");

        SwingUtilities.invokeAndWait(() -> view.browser().filter.setText("best"));

        assertThat(rows(tree)).contains("bestand", "v_bestand_je_lager").doesNotContain("artikel");
        SwingUtilities.invokeAndWait(() -> view.browser().filter.setText(""));
        assertThat(rows(tree)).contains("artikel");
    }

    @Test
    void theDatasetsAreReadWhenTheirViewIsShownAndAVirtualOneOpensAsADraft() throws Exception {
        build();
        SqlLabView view = connect();
        NavigationTree tree = view.browser().datasetTree();
        assertThat(fake.count("GET", "/api/v1/dataset/")).as("erst beim Zeigen").isZero();

        SwingUtilities.invokeAndWait(() -> view.browser().show(SqlLabObjectBrowser.DATASETS));
        await(() -> rows(tree).contains("umsatz_je_monat"), "Datasets");
        assertThat(rows(tree)).contains("bestand");
        expand(tree, "umsatz_je_monat");
        await(() -> rows(tree).contains("summe_umsatz"), "Spalten und Kennzahlen");
        assertThat(rows(tree)).contains("monat  ·  TIMESTAMP", "umsatz_tsd  ·  NUMERIC");

        assertThat(onEdt(() -> view.editor().current().orElseThrow().database())).as("der gezeigte Entwurf")
                .isEqualTo(FakeSupersetServer.FLEET_NAME);
        SwingUtilities.invokeAndWait(() -> menuItem(view, tree, "umsatz_je_monat", SqlLabObjectBrowser.OPEN_QUERY)
                .doClick());
        await(() -> onEdt(() -> view.editor().titles().contains("umsatz_je_monat")), "Entwurf aus dem Dataset");
        SqlDraft opened = onEdt(() -> view.editor().current().orElseThrow());
        assertThat(opened.sql()).contains("FROM lager.lieferung");
        assertThat(opened.database()).as("läuft, wo das Dataset liegt, nicht wo der gezeigte Entwurf lief")
                .isEqualTo(FakeSupersetServer.WAREHOUSE_NAME);
        assertThat(opened.schema()).isEqualTo("lager");
        assertThat(onEdt(() -> view.editor().database.getSelectedItem()))
                .isEqualTo(database(view, FakeSupersetServer.WAREHOUSE_NAME));
        assertThat(onEdt(() -> view.editor().schema.getSelectedItem())).as("schon während die Schemata gelesen werden")
                .isEqualTo("lager");
        await(() -> onEdt(() -> view.editor().schema.getItemCount() > 2), "Schemata gelesen");
        assertThat(onEdt(() -> view.editor().schema.getSelectedItem())).isEqualTo("lager");
        assertThat(onEdt(() -> view.editor().current().orElseThrow().schema())).isEqualTo("lager");
        assertThat(fake.executions()).as("Öffnen als Entwurf führt nichts aus").isZero();
    }

    @Test
    void aDatasetWhoseDatabaseIsNotOfferedOpensWithoutADatabaseAndSaysSo() throws Exception {
        build();
        SqlLabView view = connect();
        SqlDataset unlisted = new SqlDataset(UNLISTED_DATASET, "gehaltsliste", true, FakeSupersetServer.HIDDEN,
                FakeSupersetServer.HIDDEN_NAME, "", "akten", "");

        SwingUtilities.invokeAndWait(() -> view.openDatasetQuery(
                new SqlDatasetDetails(unlisted, "SELECT 1", "", List.of(), List.of())));

        SqlDraft opened = onEdt(() -> view.editor().current().orElseThrow());
        assertThat(opened.title()).isEqualTo("gehaltsliste");
        assertThat(opened.database()).as("nicht die Datenbank des vorher gezeigten Entwurfs").isEmpty();
        assertThat(opened.schema()).isEmpty();
        assertThat(onEdt(() -> view.editor().database.getSelectedItem())).isNull();
        assertThat(onEdt(() -> view.status().tone())).isEqualTo(StatusNote.Tone.WARNING);
        assertThat(onEdt(() -> view.status().text())).contains(FakeSupersetServer.HIDDEN_NAME);

        TestInput.click(view.runButton());

        await(() -> onEdt(() -> view.status().text().equals(SqlLabEditorPane.NO_DATABASE)), "Hinweis statt Lauf");
        assertThat(fake.executions()).isZero();
    }

    @Test
    void aNameFromTheBrowserIsInsertedIntoTheEditor() throws Exception {
        build();
        SqlLabView view = connect();
        NavigationTree tree = view.browser().databaseTree();
        expand(tree, FakeSupersetServer.WAREHOUSE_NAME);
        await(() -> rows(tree).contains("lager"), "Schemata");
        expand(tree, "lager");
        await(() -> rows(tree).contains("artikel"), "Tabellen");
        SwingUtilities.invokeAndWait(() -> view.editor().write("SELECT * FROM "));

        SwingUtilities.invokeAndWait(() -> {
            RSyntaxTextArea text = TestInput.find(view.editor().shownEditor(), RSyntaxTextArea.class);
            text.setCaretPosition(text.getDocument().getLength());
            menuItem(view, tree, "artikel", SqlLabObjectBrowser.INSERT).doClick();
        });

        assertThat(onEdt(() -> view.editor().current().orElseThrow().sql())).isEqualTo("SELECT * FROM lager.artikel");
        assertThat(fake.executions()).isZero();
    }

    // ---- Ausführen: nur durch eine Eingabe des Nutzers --------------------------------------------------------------

    @Test
    void aClickOnRunExecutesTheDraftAndShowsTheResult() throws Exception {
        build();
        SqlLabView view = connect();
        fake.answer("from lager.artikel", List.of("nr", "bezeichnung", "preis"),
                List.of("INTEGER", "VARCHAR", "NUMERIC"),
                List.of(List.of(1, "Schraube", 0.25), row(2, null, 1200000.5)));
        SwingUtilities.invokeAndWait(() -> {
            view.editor().database.setSelectedItem(database(view, FakeSupersetServer.WAREHOUSE_NAME));
            view.editor().write("SELECT nr, bezeichnung, preis FROM lager.artikel");
        });
        assertThat(fake.executions()).as("Schreiben und Wählen führt nichts aus").isZero();

        TestInput.click(view.runButton());

        await(() -> onEdt(() -> SqlLabResultView.isTable(view.result().shownCard())), "Ergebnistabelle");
        assertThat(fake.executions()).isEqualTo(1);
        assertThat(onEdt(() -> view.result().table().getColumnCount())).isEqualTo(3);
        assertThat(onEdt(() -> view.result().table().getColumnName(1))).isEqualTo("bezeichnung");
        assertThat(onEdt(() -> view.result().headTip(2))).isEqualTo("preis · NUMERIC");
        assertThat(onEdt(() -> view.result().table().getRowCount())).isEqualTo(2);
        assertThat(onEdt(() -> view.result().table().getValueAt(1, 1))).as("SQL-NULL bleibt NULL").isNull();
        assertThat(onEdt(() -> view.status().text())).contains("2 Zeilen");
        assertThat(onEdt(() -> view.exportButton().isEnabled())).isTrue();
        assertThat(onEdt(() -> workspace.selected().lastRun().orElseThrow().state())).isEqualTo(SqlRunState.SUCCESS);
    }

    @Test
    void ctrlEnterInTheEditorExecutesTheDraft() throws Exception {
        build();
        SqlLabView view = connect();
        SwingUtilities.invokeAndWait(() -> {
            view.editor().database.setSelectedItem(database(view, FakeSupersetServer.WAREHOUSE_NAME));
            view.editor().write("SELECT 42");
        });
        RSyntaxTextArea text = onEdt(() -> TestInput.find(view.editor().shownEditor(), RSyntaxTextArea.class));

        TestInput.press(text, CTRL_ENTER);

        await(() -> onEdt(() -> SqlLabResultView.isTable(view.result().shownCard())), "Ergebnistabelle");
        assertThat(fake.executions()).isEqualTo(1);
        assertThat(onEdt(() -> view.editor().current().orElseThrow().sql())).as("kein Zeilenumbruch im Entwurf")
                .isEqualTo("SELECT 42");
    }

    @Test
    void nothingButAnInputExecutes() throws Exception {
        build();
        SqlLabView view = connect();
        SqlLabSession session = onEdt(() -> workspace.selected());
        SwingUtilities.invokeAndWait(() -> view.editor().write("SELECT 42"));

        // Ein Aufruf des Knopfes aus dem Programm, auf dem EDT:
        SwingUtilities.invokeAndWait(() -> view.runButton().doClick());
        assertThat(onEdt(() -> view.status().tone())).isEqualTo(StatusNote.Tone.WARNING);
        assertThat(onEdt(() -> view.status().text())).contains("nur auf ausdrückliche Aktion des Nutzers");
        // Der Weg des Editors direkt, auf dem EDT und später eingereiht:
        SwingUtilities.invokeAndWait(() -> view.editor().run());
        SwingUtilities.invokeAndWait(() -> SwingUtilities.invokeLater(() -> view.editor().run()));
        SwingUtilities.invokeAndWait(() -> { });
        // Eine Änderung am Entwurf, gleich von wem:
        SwingUtilities.invokeAndWait(() -> {
            view.editor().write("SELECT 43");
            view.editor().create("Zweiter", "SELECT 44");
            view.editor().insert(" -- Kommentar");
        });

        assertThat(fake.executions()).isZero();
        assertThat(fake.nonMetadataRequests()).isEmpty();
        assertThat(session.running()).isEmpty();
        assertThat(session.lastRun()).isEmpty();
        assertThat(onEdt(() -> SqlLabResultView.isTable(view.result().shownCard()))).isFalse();
    }

    @Test
    void theDraftsHandedToTheChatChangeTheEditorAndNeverExecute() throws Exception {
        build();
        SqlLabView view = connect();
        SqlDrafts drafts = onEdt(() -> workspace.shownDrafts().orElseThrow());

        // Wie ein Werkzeug des Chats: von einem anderen Thread.
        SqlDraft written = drafts.write("SELECT nr FROM lager.artikel");
        SqlDraft created = drafts.create("Umsatz je Monat", "SELECT 1");
        Optional<SqlDraft> current = drafts.current();

        assertThat(written.sql()).isEqualTo("SELECT nr FROM lager.artikel");
        assertThat(written.database()).isEqualTo(FakeSupersetServer.FLEET_NAME);
        assertThat(created.title()).isEqualTo("Umsatz je Monat");
        assertThat(current).map(SqlDraft::sql).contains("SELECT 1");
        assertThat(onEdt(() -> view.editor().titles())).containsExactly("Entwurf 1", "Umsatz je Monat");
        assertThat(onEdt(() -> view.status().text())).startsWith(SqlLabView.DRAFT_CREATED);
        assertThat(fake.executions()).isZero();
        assertThat(fake.nonMetadataRequests()).isEmpty();
        assertThat(onEdt(() -> workspace.selected().lastRun())).isEmpty();
    }

    @Test
    void anErrorOfTheDatabaseIsShownVerbatim() throws Exception {
        build();
        SqlLabView view = connect();
        SwingUtilities.invokeAndWait(() -> view.editor().write("SELECT * FROM " + FakeSupersetServer.BROKEN_SQL));

        TestInput.click(view.runButton());

        await(() -> onEdt(() -> SqlLabResultView.isError(view.result().shownCard())), "Meldung");
        assertThat(onEdt(() -> view.result().errorText())).contains(FakeSupersetServer.BROKEN_SQL_MESSAGE);
        assertThat(onEdt(() -> view.status().tone())).isEqualTo(StatusNote.Tone.ERROR);
        assertThat(onEdt(() -> view.exportButton().isEnabled())).isFalse();
        assertThat(onEdt(() -> view.runButton().isEnabled())).as("danach lässt sich wieder ausführen").isTrue();
    }

    @Test
    void aQueryThatFailsForAMissingLoginKeepsTheWayToLogInAgain() throws Exception {
        build();
        SqlLabView view = connect();
        AtomicBoolean expired = new AtomicBoolean(true);
        // Der Server kennt den Nutzer nicht mehr, sobald er ausführen will (das Lesen der Metadaten geht noch).
        fake.guard((exchange, request) -> {
            if (!expired.get() || !request.method().equals("POST")) {
                return false;
            }
            byte[] body = "{\"msg\": \"Missing Authorization Header\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(HttpURLConnection.HTTP_UNAUTHORIZED, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
            return true;
        });
        SwingUtilities.invokeAndWait(() -> view.editor().write("SELECT 42"));

        TestInput.click(view.runButton());

        await(() -> onEdt(() -> SqlLabResultView.isError(view.result().shownCard())
                && workspace.selected().state() == SqlLabState.LOGIN_REQUIRED), "Abfrage gescheitert");
        // Alles abwarten, was die Sitzung noch gemeldet hat: Die letzte Meldung ist das Ende der Abfrage.
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> { });
        assertThat(onEdt(() -> view.status().link())).as("der Weg zurück bleibt in der Statuszeile")
                .isEqualTo(SqlLabView.LOGIN_AGAIN);
        assertThat(onEdt(() -> view.status().tone())).isEqualTo(StatusNote.Tone.ERROR);
        assertThat(onEdt(() -> view.runButton().isEnabled())).isFalse();

        // Auch eine spätere Meldung nimmt ihn nicht weg, etwa der Versuch, ohne Anmeldung auszuführen.
        RSyntaxTextArea text = onEdt(() -> TestInput.find(view.editor().shownEditor(), RSyntaxTextArea.class));
        TestInput.press(text, CTRL_ENTER);
        await(() -> onEdt(() -> view.status().tone() == StatusNote.Tone.WARNING), "Hinweis statt Lauf");
        assertThat(onEdt(() -> view.status().link())).isEqualTo(SqlLabView.LOGIN_AGAIN);

        long executed = fake.executions();
        expired.set(false);
        SwingUtilities.invokeAndWait(() -> view.status().action().run());

        await(() -> onEdt(() -> workspace.selected().state() == SqlLabState.CONNECTED
                && view.runButton().isEnabled()), "wieder verbunden");
        assertThat(onEdt(() -> view.editor().current().orElseThrow().sql())).as("der Entwurf bleibt")
                .isEqualTo("SELECT 42");
        assertThat(fake.executions()).as("die gescheiterte Abfrage wird nicht wiederholt").isEqualTo(executed);
        assertThat(onEdt(() -> view.status().link())).as("verbunden braucht keinen Weg zurück").isNull();
    }

    @Test
    void aQueryInTheBackgroundShowsItsStateAndCanBeStopped() throws Exception {
        build();
        SqlLabView view = connect();
        fake.statesBeforeSuccess(Integer.MAX_VALUE);
        SwingUtilities.invokeAndWait(() -> {
            view.editor().database.setSelectedItem(database(view, FakeSupersetServer.FLEET_NAME));
            view.editor().write("SELECT * FROM fahrten.fahrt");
        });

        TestInput.click(view.runButton());
        await(() -> onEdt(() -> SqlLabResultView.isRunning(view.result().shownCard())
                && view.stopButton().isEnabled()), "läuft");
        assertThat(onEdt(() -> view.runButton().isEnabled())).as("keine zweite Abfrage daneben").isFalse();

        TestInput.click(view.stopButton());

        await(() -> onEdt(() -> SqlLabResultView.isError(view.result().shownCard())), "abgebrochen");
        assertThat(onEdt(() -> view.result().errorTitle())).isEqualTo("Die Abfrage wurde abgebrochen");
        assertThat(onEdt(() -> workspace.selected().lastRun().orElseThrow().state())).isEqualTo(SqlRunState.STOPPED);
        assertThat(fake.count("POST", "/api/v1/query/stop")).isEqualTo(1);
        assertThat(fake.executions()).isEqualTo(1);
    }

    @Test
    void aQueryInTheBackgroundDeliversItsResult() throws Exception {
        build();
        SqlLabView view = connect();
        fake.statesBeforeSuccess(1);
        SwingUtilities.invokeAndWait(() -> {
            view.editor().database.setSelectedItem(database(view, FakeSupersetServer.FLEET_NAME));
            view.editor().write("SELECT * FROM fahrten.fahrt");
        });

        TestInput.click(view.runButton());

        await(() -> onEdt(() -> SqlLabResultView.isTable(view.result().shownCard())), "Ergebnistabelle");
        assertThat(fake.count("GET", "/api/v1/sqllab/results/")).isEqualTo(1);
        assertThat(onEdt(() -> view.result().table().getValueAt(0, 0))).isEqualTo(42);
    }

    @Test
    void theRowLimitIsSentAndAReachedLimitIsReported() throws Exception {
        build();
        SqlLabView view = connect();
        List<List<Object>> many = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            many.add(List.of(i));
        }
        fake.answer("from lager.bestand", List.of("menge"), List.of("INTEGER"), many);
        SwingUtilities.invokeAndWait(() -> {
            view.editor().database.setSelectedItem(database(view, FakeSupersetServer.WAREHOUSE_NAME));
            view.editor().rowLimit.setSelectedItem(10);
            view.editor().write("SELECT menge FROM lager.bestand");
        });

        TestInput.click(view.runButton());

        await(() -> onEdt(() -> SqlLabResultView.isTable(view.result().shownCard())), "Ergebnistabelle");
        assertThat(onEdt(() -> view.result().table().getRowCount())).isEqualTo(10);
        assertThat(onEdt(() -> view.status().tone())).isEqualTo(StatusNote.Tone.WARNING);
        assertThat(onEdt(() -> view.status().text())).contains("10 Zeilen", "Limit 10 erreicht");
    }

    // ---- Export -----------------------------------------------------------------------------------------------------

    @Test
    void theShownResultIsSavedAsCsvWithoutAskingTheServerAgain() throws Exception {
        build();
        SqlLabView view = connect();
        fake.answer("from lager.artikel", List.of("nr", "bezeichnung", "preis"),
                List.of("INTEGER", "VARCHAR", "NUMERIC"),
                List.of(List.of(1, "Schraube; verzinkt", 0.25), row(2, null, 1200000.5)));
        SwingUtilities.invokeAndWait(() -> {
            view.editor().database.setSelectedItem(database(view, FakeSupersetServer.WAREHOUSE_NAME));
            view.editor().write("SELECT nr, bezeichnung, preis FROM lager.artikel");
        });
        TestInput.click(view.runButton());
        await(() -> onEdt(() -> SqlLabResultView.isTable(view.result().shownCard())), "Ergebnistabelle");
        int requests = fake.requests().size();
        AtomicReference<Path> saved = new AtomicReference<>();
        view.saveTarget = name -> {
            saved.set(downloads.resolve(name));
            return Optional.of(saved.get());
        };

        SwingUtilities.invokeAndWait(view::exportResult);

        await(() -> saved.get() != null && Files.exists(saved.get())
                && onEdt(() -> view.status().text()).startsWith("Gespeichert"), "gespeichert");
        assertThat(saved.get().getFileName().toString()).isEqualTo("Entwurf 1.csv");
        assertThat(Files.readString(saved.get(), StandardCharsets.UTF_8)).isEqualTo(SqlLabResultExport.BYTE_ORDER_MARK
                + "nr;bezeichnung;preis\r\n1;\"Schraube; verzinkt\";0,25\r\n2;;1200000,5\r\n");
        assertThat(fake.requests()).as("kein neuer Abruf").hasSize(requests);
    }

    /**
     * Schmales Fenster: Die Reiter der Entwürfe behalten ihren Platz und das Plus bleibt zu sehen; nach geben die
     * Auswahllisten rechts daneben. Vorher verschwand das Plus hinter dem Rand der Reiterzeile.
     */
    @Test
    void inANarrowWindowTheDraftTabsKeepTheirRoomAndTheSelectorsGiveWay() throws Exception {
        build();
        SqlLabView view = connect();

        SwingUtilities.invokeAndWait(() -> {
            SqlLabEditorPane editor = view.editor();
            editor.setSize(NARROW, ROOM_HEIGHT);
            layout(editor);
            layout(editor);
            AbstractButton plus = editor.newDraftButton();
            ClosableTab tab = TestInput.find(editor, ClosableTab.class);
            int plusLeft = SwingUtilities.convertPoint(plus, 0, 0, editor).x;
            int tabRight = SwingUtilities.convertPoint(tab, tab.getWidth(), 0, editor).x;
            int databaseLeft = SwingUtilities.convertPoint(editor.database, 0, 0, editor).x;
            int limitRight = SwingUtilities.convertPoint(editor.rowLimit, editor.rowLimit.getWidth(), 0, editor).x;

            assertThat(tab.getWidth()).as("der Reiter ist ganz zu sehen").isEqualTo(tab.getPreferredSize().width);
            assertThat(tabRight).isLessThanOrEqualTo(plusLeft);
            assertThat(plusLeft + plus.getWidth()).as("das Plus steht vor den Auswahllisten")
                    .isLessThanOrEqualTo(SqlLabEditorPane.TABS_WIDTH).isLessThanOrEqualTo(databaseLeft);
            assertThat(editor.database.getWidth()).as("die Auswahllisten geben nach")
                    .isPositive().isLessThan(editor.database.getPreferredSize().width);
            assertThat(limitRight).as("nichts ragt über den Rand").isLessThanOrEqualTo(NARROW);

            plus.doClick();
            assertThat(editor.titles()).hasSize(2);
        });
    }

    // ---- Hilfen -----------------------------------------------------------------------------------------------------

    private static List<Object> row(Object... values) {
        return java.util.Arrays.asList(values);
    }

    private static SqlDatabase database(SqlLabView view, String name) {
        for (int i = 0; i < view.editor().database.getItemCount(); i++) {
            if (view.editor().database.getItemAt(i).name().equals(name)) {
                return view.editor().database.getItemAt(i);
            }
        }
        throw new AssertionError("Keine Datenbank " + name);
    }

    private static List<String> rows(NavigationTree tree) throws Exception {
        return onEdt(() -> SqlLabObjectBrowser.rows(tree));
    }

    /** Der sichtbare Knoten mit diesem Namen (Zeile oder ihr Anfang vor dem Datentyp). */
    private static Object node(NavigationTree tree, String name) {
        for (int row = 0; row < tree.getRowCount(); row++) {
            Object node = tree.getPathForRow(row).getLastPathComponent();
            if (node instanceof SqlLabObjectBrowser.Item item && item.name().equals(name)) {
                return node;
            }
        }
        throw new AssertionError("Kein Knoten " + name + " in " + SqlLabObjectBrowser.rows(tree));
    }

    private static void expand(NavigationTree tree, String name) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int row = 0; row < tree.getRowCount(); row++) {
                TreePath path = tree.getPathForRow(row);
                if (path.getLastPathComponent() instanceof SqlLabObjectBrowser.Item item
                        && item.name().equals(name)) {
                    tree.expandPath(path);
                    return;
                }
            }
            throw new AssertionError("Kein Knoten " + name + " in " + SqlLabObjectBrowser.rows(tree));
        });
    }

    private static JMenuItem menuItem(SqlLabView view, NavigationTree tree, String name, String entry) {
        JPopupMenu menu = view.browser().contextMenu(tree, (DefaultTreeModel) tree.getModel(),
                (SqlLabObjectBrowser.Item) node(tree, name));
        for (java.awt.Component each : menu.getComponents()) {
            if (each instanceof JMenuItem item && entry.equals(item.getText())) {
                return item;
            }
        }
        throw new AssertionError("Kein Menüeintrag " + entry);
    }

    private static void layout(java.awt.Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                layout(child);
            }
        }
    }

    private static <T> T onEdt(Supplier<T> read) throws Exception {
        AtomicReference<T> value = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> value.set(read.get()));
        return value.get();
    }

    private interface Check {
        boolean ok() throws Exception;
    }

    private static void await(Check check, String what) throws Exception {
        long until = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < until) {
            if (check.ok()) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Nicht erreicht: " + what);
    }
}
