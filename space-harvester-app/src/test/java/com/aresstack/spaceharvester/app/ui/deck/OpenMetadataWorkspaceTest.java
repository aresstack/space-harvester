package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTree;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.metadata.MetadataSessions;
import com.aresstack.spaceharvester.deck.metadata.MetadataState;
import com.aresstack.spaceharvester.deck.metadata.openmetadata.FakeOpenMetadataServer;
import com.aresstack.spaceharvester.deck.metadata.openmetadata.OpenMetadataLogin;
import com.aresstack.spaceharvester.deck.metadata.openmetadata.OpenMetadataServer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Der Bereich „OpenMetadata“ gegen den nachgestellten Server {@link FakeOpenMetadataServer}; alle Daten erfunden. */
class OpenMetadataWorkspaceTest {

    private static final List<String> KEYS = List.of(OpenMetadataConnectForm.SERVER_KEY,
            OpenMetadataConnectForm.LOGIN_KEY, OpenMetadataConnectForm.USE_PROXY_KEY);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();
    private FakeOpenMetadataServer fake;
    private OpenMetadataWorkspace workspace;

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

    private void build() throws Exception {
        fake = new FakeOpenMetadataServer();
        MetadataSessions sessions = new MetadataSessions(new OpenMetadataServer(HttpClientFactory.direct(),
                () -> TIMEOUT, List.of(OpenMetadataLogin.none())), background);
        SwingUtilities.invokeAndWait(() -> workspace = new OpenMetadataWorkspace(sessions));
    }

    private OpenMetadataView connect() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            workspace.form().offerLogins();
            workspace.form().address.setText(fake.address().toString());
            workspace.form().submit();
        });
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == MetadataState.CONNECTED), "verbunden");
        OpenMetadataView view = onEdt(() -> workspace.view(workspace.selected()));
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.rows(view.browser().tree()).size() == 2),
                "Datenbankdienste im Baum");
        return view;
    }

    @Test
    void withoutARememberedServerShowsTheFormAndAsksNothing() throws Exception {
        build();

        SwingUtilities.invokeAndWait(() -> workspace.connect());

        assertThat(onEdt(() -> workspace.selected())).isNull();
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void browsesFromServiceToColumnsAndShowsDescriptions() throws Exception {
        build();
        OpenMetadataView view = connect();
        NavigationTree tree = view.browser().tree();
        assertThat(onEdt(() -> OpenMetadataObjectBrowser.rows(tree)))
                .containsExactly(FakeOpenMetadataServer.WAREHOUSE, FakeOpenMetadataServer.FLEET);
        assertThat(onEdt(() -> view.status().text())).contains("OpenMetadata " + FakeOpenMetadataServer.VERSION);

        expand(tree, FakeOpenMetadataServer.WAREHOUSE);
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.rows(tree).contains("lagerdb")), "Datenbank");
        expand(tree, "lagerdb");
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.rows(tree).contains("bestand")), "Schema");
        expand(tree, "bestand");
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.rows(tree).contains("artikel")), "Tabellen");

        // Ein Klick auf die Tabelle liest Spalten, Tags, Verantwortliche und zeigt alles rechts.
        activate(view, tree, "artikel");
        await(() -> onEdt(() -> view.details().table().getRowCount() == 3), "Spalten rechts");
        assertThat(onEdt(() -> view.details().titleText())).isEqualTo("artikel");
        assertThat(onEdt(() -> view.details().descriptionText()))
                .isEqualTo(FakeOpenMetadataServer.ITEMS_DESCRIPTION);
        assertThat(onEdt(() -> view.details().factsText())).contains("Verantwortlich: Team Lager")
                .contains("Domänen: Logistik").contains("Tags: Stufe.Intern");
        assertThat(onEdt(() -> view.details().table().getValueAt(1, 3)))
                .isEqualTo("Name des Artikels, wie im Katalog");
        assertThat(onEdt(() -> OpenMetadataObjectBrowser.rows(tree))).contains("bezeichnung  varchar(80)");

        // Eine Spalte zeigt ihre eigene Beschreibung.
        activate(view, tree, "bestand  integer");
        assertThat(onEdt(() -> view.details().descriptionText())).isEqualTo(OpenMetadataDetails.NO_DESCRIPTION);

        assertThat(fake.requests()).allMatch(request -> "GET".equals(request.method()));
    }

    @Test
    void aForbiddenSchemaIsAnErrorAtTheNodeNotEmpty() throws Exception {
        build();
        OpenMetadataView view = connect();
        NavigationTree tree = view.browser().tree();
        expand(tree, FakeOpenMetadataServer.WAREHOUSE);
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.rows(tree).contains("lagerdb")), "Datenbank");
        expand(tree, "lagerdb");
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.rows(tree).contains("gesperrt")), "Schema");
        expand(tree, "gesperrt");
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.error(node(tree, "gesperrt")) != null), "Fehler am Knoten");
        assertThat(onEdt(() -> OpenMetadataObjectBrowser.error(node(tree, "gesperrt")))).contains("ViewBasic denied");
        assertThat(onEdt(() -> view.status().text())).contains("Keine Berechtigung");
    }

    @Test
    void searchFindsTablesByDescription() throws Exception {
        build();
        OpenMetadataView view = connect();
        SwingUtilities.invokeAndWait(() -> {
            view.browser().show(OpenMetadataObjectBrowser.SEARCH);
            view.browser().search.setText("Zu- und");
            view.browser().search();
        });
        await(() -> onEdt(() -> view.browser().hitsTree().getRowCount() == 1), "Treffer");
        assertThat(onEdt(() -> OpenMetadataObjectBrowser.rows(view.browser().hitsTree())))
                .containsExactly("bewegung  (" + FakeOpenMetadataServer.STOCK_SCHEMA + ")");
    }

    @Test
    void objectTabsFollowTheTabRules() throws Exception {
        build();
        OpenMetadataView view = connect();
        NavigationTree tree = view.browser().tree();
        expand(tree, FakeOpenMetadataServer.WAREHOUSE);
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.rows(tree).contains("lagerdb")), "Datenbank");
        expand(tree, "lagerdb");
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.rows(tree).contains("bestand")), "Schema");
        expand(tree, "bestand");
        await(() -> onEdt(() -> OpenMetadataObjectBrowser.rows(tree).contains("artikel")), "Tabellen");
        DeckContentTabs tabs = onEdt(view::objectTabs);

        // „+“, während eine Tabelle noch liest: Ihre späte Antwort holt keinen Reiter nach vorn.
        SwingUtilities.invokeAndWait(() -> {
            Object table = node(tree, "artikel");
            tree.setSelectionPath(new TreePath(((javax.swing.tree.DefaultMutableTreeNode) table).getPath()));
            view.browser().activate(tree, (DefaultTreeModel) tree.getModel(), table);
            tabs.plus();
        });
        await(() -> onEdt(() -> tree.isExpanded(new javax.swing.tree.TreePath(
                ((javax.swing.tree.DefaultMutableTreeNode) node(tree, "artikel")).getPath()))), "Tabelle gelesen");
        assertThat(onEdt(() -> tabs.front().key)).isNull();
        assertThat(onEdt(() -> tabs.tabs().stream().map(tab -> tab.title).toList())).doesNotContain("artikel");
        assertThat(onEdt(() -> view.details().titleText())).as("rechts steht nichts").isBlank();
        assertThat(onEdt(tree::getSelectionPath)).as("ein leerer Reiter hat keine Auswahl").isNull();

        // Ein Klick nach dem anderen: derselbe wiederverwendbare Reiter.
        activate(view, tree, "artikel");
        await(() -> onEdt(() -> view.details().table().getRowCount() == 3), "Spalten rechts");
        activate(view, tree, "bestand");
        assertThat(onEdt(tabs::tabs)).hasSize(1);
        assertThat(onEdt(() -> tabs.front().title)).isEqualTo("bestand");

        // „In neuem Reiter öffnen“ zuletzt im Kontextmenü: angepinnt vorn, rechts die Tabelle.
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JPopupMenu menu = view.browser().menuFor(tree, (DefaultTreeModel) tree.getModel(),
                    node(tree, "artikel"));
            javax.swing.JMenuItem last = (javax.swing.JMenuItem) menu.getComponent(menu.getComponentCount() - 1);
            assertThat(last.getText()).isEqualTo(DeckContentTabs.OPEN_IN_NEW_TAB);
            last.doClick();
        });
        assertThat(onEdt(tabs::tabs)).hasSize(2);
        assertThat(onEdt(() -> tabs.front().pinned())).isTrue();
        assertThat(onEdt(() -> view.details().titleText())).isEqualTo("artikel");

        // Zurück direkt danach schließt ihn; der Reiter davor zeigt sein Schema wieder.
        SwingUtilities.invokeAndWait(workspace::navigateBack);
        assertThat(onEdt(tabs::tabs)).hasSize(1);
        assertThat(onEdt(() -> view.details().titleText())).isEqualTo("bestand");

        assertThat(fake.requests()).allMatch(request -> "GET".equals(request.method()));
    }

    @Test
    void anUnreachableServerShowsTheFormWithTheReason() throws Exception {
        build();
        String address = fake.address().toString();
        fake.close();
        SwingUtilities.invokeAndWait(() -> {
            workspace.form().address.setText(address);
            workspace.form().submit();
        });
        await(() -> onEdt(() -> workspace.sessionCount() == 0 && !workspace.form().problemText().isBlank()),
                "Formular mit Grund");
        assertThat(onEdt(() -> workspace.form().problemText())).contains("nicht erreichbar");
    }

    // ---- Hilfen -----------------------------------------------------------------------------------------------------

    private static Object node(NavigationTree tree, String name) {
        for (int row = 0; row < tree.getRowCount(); row++) {
            TreePath path = tree.getPathForRow(row);
            if (path.getLastPathComponent() instanceof OpenMetadataObjectBrowser.Item item
                    && item.text().equals(name)) {
                return path.getLastPathComponent();
            }
        }
        throw new AssertionError("Kein Knoten " + name + " in " + OpenMetadataObjectBrowser.rows(tree));
    }

    private static void expand(NavigationTree tree, String name) throws Exception {
        SwingUtilities.invokeAndWait(() -> tree.expandPath(new TreePath(
                ((javax.swing.tree.DefaultMutableTreeNode) node(tree, name)).getPath())));
    }

    private static void activate(OpenMetadataView view, NavigationTree tree, String name) throws Exception {
        SwingUtilities.invokeAndWait(() -> view.browser().activate(tree, (DefaultTreeModel) tree.getModel(),
                node(tree, name)));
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
