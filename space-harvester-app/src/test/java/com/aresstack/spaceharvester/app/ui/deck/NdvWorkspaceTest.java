package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.editor.EditorSession;
import com.aresstack.spaceharvester.deck.editor.EditorSessions;
import com.aresstack.spaceharvester.deck.ndv.FakeNdvServer;
import com.aresstack.spaceharvester.deck.ndv.NdvSession;
import com.aresstack.spaceharvester.deck.ndv.NdvSessions;
import com.aresstack.spaceharvester.deck.ndv.NdvState;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/**
 * NDV-Reiter: Server aus KeePass, Port 8011 als Vorgabe (wie MainframeMate), Bibliotheken und Objekte wie in MainframeMate, Quelltext im
 * gemeinsamen Editor; geschrieben wird nur mit „Speichern“. Server ist ein erfundener Schein-Server im Speicher.
 */
class NdvWorkspaceTest {

    private static final ServerAccount HOST = new ServerAccount("Testhost NDV", "tn3270://10.0.0.7:2023", "PILOT");
    private static final ServerAccount NO_USER = new ServerAccount("Ohne Benutzer", "10.0.0.8", "");

    private final FakeNdvServer server = FakeNdvServer.sample().pageSize(2);
    private final List<String> read = new CopyOnWriteArrayList<>();
    private final ServerAccounts accounts = new ServerAccounts() {
        @Override
        public List<ServerAccount> accounts() {
            return List.of(HOST, NO_USER);
        }

        @Override
        public ServerCredentials credentials(String entry) {
            read.add(entry);
            return new ServerCredentials(HOST, "geheim".toCharArray());
        }
    };
    /** Alles sofort auf dem aufrufenden Thread; die Ergebnisse kommen über invokeLater. */
    private final NdvSessions sessions = new NdvSessions(server, Runnable::run);
    private final EditorSessions editors = new EditorSessions(Runnable::run);

    /** Der Navigator merkt sich Ansicht, Filter und Lesezeichen; jeder Test beginnt mit der Vorgabe. */
    @org.junit.jupiter.api.BeforeEach
    void resetNavigator() {
        NdvNavigatorState state = new NdvNavigatorState();
        state.groupByType(false);
        state.showDetails(false);
        state.linkWithEditor(false);
        state.hiddenTypes(java.util.Set.of());
        state.expandedTypes(null);
        state.bookmarks("10.0.0.7", List.of());
        for (String scope : List.of("LAGER", "KASSE", "SYSTEM", NdvNavigatorState.SCOPE_LIBRARIES)) {
            state.saveFilter(new com.aresstack.spaceharvester.deck.ndv.NdvNameFilter(), "10.0.0.7", "PILOT", scope);
        }
        AppState.shared().put(NdvBrowser.LIBRARY_KEY, "");
        AppState.shared().put(NdvConnectForm.LIBRARY_KEY, "");
        AppState.shared().put(NdvConnectForm.WORKING_KEY, "");
        AppState.shared().put(NdvConnectForm.ENTRY_KEY, "");
        AppState.shared().put(ConnectForm.ENTRY_KEY, "");
        DeckLogin.guard().succeeded("Testhost NDV");
        NdvAnalysisSettings.searchLink(NdvSearchLink.NONE);
        // Der NDV-Zwischenspeicher der Tests liegt nie im echten App-Ordner.
        if (System.getProperty(NdvAnalysisSettings.CACHE_PROPERTY) == null) {
            try {
                System.setProperty(NdvAnalysisSettings.CACHE_PROPERTY,
                        java.nio.file.Files.createTempDirectory("ndv-cache").toString());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        NdvAnalysisSettings.forgetAnalyses();
    }

    private static void collectTips(java.awt.Component component, java.util.List<String> tips) {
        if (component instanceof javax.swing.AbstractButton button && button.getToolTipText() != null) {
            tips.add(button.getToolTipText());
        }
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                collectTips(child, tips);
            }
        }
    }

    private static void flush() throws Exception {
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> { });
    }

    @Test
    void theFormNeedsAServerWithUserAndTakesPort8011() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            NdvWorkspace workspace = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            NdvConnectForm form = workspace.form();
            form.show(List.of(HOST, NO_USER));
            assertThat(form.serverStateText()).contains("2 Einträge");

            form.server.setSelectedItem(null);
            form.submit();
            assertThat(form.problemText()).contains("Server wählen");

            form.server.setSelectedItem(NO_USER);
            form.submit();
            assertThat(form.problemText()).contains("keinen Benutzer");

            form.server.setSelectedItem(HOST);
            form.host.setText("");
            form.port.setText("");
            assertThat(form.profile().host()).isEqualTo("10.0.0.7");
            assertThat(form.profile().port()).as("Port des Eintrags gilt nur fürs Terminal").isEqualTo(8011);
            form.port.setText("x");
            form.submit();
            assertThat(form.problemText()).contains("Port muss eine Zahl sein");

            // Ein abweichender Host gilt nur für den gewählten Server; ein Wechsel nimmt ihn zurück.
            form.host.setText("10.9.9.9");
            form.port.setText("2701");
            form.server.setSelectedItem(NO_USER);
            assertThat(form.host.getText()).isEmpty();
            assertThat(form.port.getText()).isEmpty();
            form.server.setSelectedItem(HOST);
            assertThat(form.profile().host()).isEqualTo("10.0.0.7");
            assertThat(sessions.all()).isEmpty();
            assertThat(read).as("ohne Verbinden kein Passwort gelesen").isEmpty();
        });
    }

    @Test
    void connectListsLibrariesAndObjectsAndOpensSourceWithoutWriting() throws Exception {
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            AppState.shared().put(NdvBrowser.LIBRARY_KEY, "");
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            NdvConnectForm form = workspace[0].form();
            form.show(List.of(HOST));
            form.server.setSelectedItem(HOST);
            form.host.setText("");
            form.port.setText("");
            form.submit();
        });
        flush();
        NdvSession session = sessions.all().getFirst();
        assertThat(session.state()).isEqualTo(NdvState.CONNECTED);
        assertThat(session.label()).isEqualTo("Testhost NDV");
        assertThat(read).containsExactly("Testhost NDV");
        NdvBrowser browser = workspace[0].browser(session);
        assertThat(workspace[0].selected()).isSameAs(session);
        assertThat(browser.visibleLibraries()).containsExactly("LAGER", "KASSE", "SYSTEM");
        assertThat(browser.statusText()).contains("10.0.0.7:8011").contains("PILOT").contains("3 Bibliotheken");

        // Angelo 30.11.2026: ein Filter über dem Baum; ein Bibliotheksname lässt nur diese Bibliothek stehen.
        SwingUtilities.invokeAndWait(() -> browser.objectFilter().setText("ka"));
        assertThat(browser.visibleLibraries()).containsExactly("KASSE");
        SwingUtilities.invokeAndWait(() -> {
            browser.objectFilter().setText("");
            browser.openLibrary("LAGER");
        });
        flush();
        assertThat(browser.visibleObjects()).hasSize(7).contains("LAGER001", "ARTIKEL");
        assertThat(browser.statusText()).contains("7 Objekte in LAGER");
        assertThat(browser.objectsLoading()).isFalse();
        assertThat(AppState.shared().get(NdvBrowser.LIBRARY_KEY)).isEqualTo("LAGER");

        // Angelo 30.11.2026: Die Navigation ist ein Baum wie die Wissensquellen. Die Objekte hängen direkt unter
        // ihrer Bibliothek, es gibt keine zweite Liste. Filter, Arten und Namens-Ausdruck stehen über dem Baum, die
        // Werkzeuge im Fuß der Leiste; die Mitte zeigt Adresszeile und Quelltext.
        SwingUtilities.invokeAndWait(() -> {
            java.awt.Container side = SwingUtilities.getAncestorOfClass(
                    EditorSideBar.class, browser.navigation());
            assertThat(side).isNotNull();
            assertThat(SwingUtilities.isDescendingFrom(browser.tree(), browser.navigation())).isTrue();
            assertThat(browser.tree()).isInstanceOf(com.aresstack.spaceharvester.app.ui.controls.NavigationTree.class);
            assertThat(browser.tree().libraries()).containsExactly("LAGER", "KASSE", "SYSTEM");
            assertThat(browser.tree().libraryExpanded("LAGER")).isTrue();
            assertThat(browser.tree().children()).hasSize(7).contains("LAGER001", "ARTIKEL");
            assertThat(SwingUtilities.isDescendingFrom(browser.tools(), side)).isTrue();
            assertThat(SwingUtilities.isDescendingFrom(browser.objectFilter(), side)).isTrue();
            assertThat(SwingUtilities.isDescendingFrom(browser.pathField(), side)).isFalse();
            java.awt.Container bar = browser.pathField().getParent().getParent();
            assertThat(SwingUtilities.isDescendingFrom(browser.objectFilter(), bar)).isFalse();
            java.util.List<String> head = new java.util.ArrayList<>();
            collectTips(SwingUtilities.getAncestorOfClass(
                    com.aresstack.spaceharvester.app.ui.controls.SideHead.class, browser.objectFilter()), head);
            assertThat(head).anyMatch(tip -> tip.contains("Arten")).anyMatch(tip -> tip.contains("Ausdruck"));
            int width = browser.tools().getPreferredSize().width;
            browser.groupToggle().doClick();
            assertThat(browser.tools().getPreferredSize().width).isEqualTo(width);
            browser.groupToggle().doClick();
        });
        // Eine andere Bibliothek aufklappen öffnet sie; die vorige klappt zu.
        SwingUtilities.invokeAndWait(() -> browser.tree().expandPath(browser.tree().libraryPath("KASSE")));
        flush();
        assertThat(browser.library()).isEqualTo("KASSE");
        assertThat(browser.tree().libraryExpanded("LAGER")).isFalse();
        SwingUtilities.invokeAndWait(() -> browser.openLibrary("LAGER"));
        flush();
        // Ein Objektname im Filter: die Bibliothek bleibt mit dem passenden Objekt, die übrigen verschwinden.
        SwingUtilities.invokeAndWait(() -> browser.objectFilter().setText("artikel"));
        assertThat(browser.visibleLibraries()).containsExactly("LAGER");
        assertThat(browser.tree().children()).containsExactly("ARTIKEL");
        SwingUtilities.invokeAndWait(() -> browser.objectFilter().setText("lager"));
        assertThat(browser.tree().children()).as("Bibliotheksname: ganzer Inhalt").hasSize(7);
        SwingUtilities.invokeAndWait(() -> browser.objectFilter().setText(""));
        SwingUtilities.invokeAndWait(() -> browser.objectFilter().setText("*N0"));
        assertThat(browser.visibleObjects()).containsExactly("LAGERN01");
        SwingUtilities.invokeAndWait(() -> {
            browser.objectFilter().setText("");
            for (int typeId : com.aresstack.spaceharvester.deck.ndv.NdvTypeGroups.ORDER) {
                browser.hideType(typeId, typeId != FakeNdvServer.PROGRAM.id());
            }
        });
        assertThat(browser.visibleObjects()).containsExactly("LAGER001", "LAGER002");
        assertThat(browser.typeFilterButton().marked()).as("aktiver Artenfilter ist markiert").isTrue();
        SwingUtilities.invokeAndWait(() -> ((javax.swing.JMenuItem) browser.typeMenu().getComponent(0)).doClick());
        assertThat(browser.visibleObjects()).hasSize(7);
        assertThat(browser.typeFilterButton().marked()).isFalse();

        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("LAGER001");
            browser.openSelected();
        });
        flush();
        assertThat(browser.sourceText()).contains("READ ARTIKEL BY NUMMER");
        assertThat(browser.shown().path()).isEqualTo("LAGER/LAGER001.NSP");
        assertThat(browser.statusText()).contains("Geöffnet: LAGER/LAGER001.NSP");
        assertThat(browser.saveEnabled()).as("unverändert gibt es nichts zu speichern").isFalse();
        assertThat(server.writes()).as("Auflisten und Öffnen schreiben nichts").isEmpty();
    }

    @Test
    void editingAndSavingWritesOnlyOnSaveAndStopsOnAConflict() throws Exception {
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> workspace[0] = new NdvWorkspace(sessions, accounts, editors,
                Runnable::run));
        NdvSession session = sessions.open(new com.aresstack.spaceharvester.deck.ndv.NdvProfile("10.0.0.7", 2700),
                "Testhost NDV", () -> accounts.credentials("Testhost NDV"));
        flush();
        NdvBrowser browser = workspace[0].browser(session);
        SwingUtilities.invokeAndWait(() -> browser.openLibrary("KASSE"));
        flush();
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("KASSE001");
            browser.openSelected();
        });
        flush();
        EditorSession document = browser.document();
        assertThat(document.store()).isSameAs(browser.store());
        assertThat(editors.all()).containsExactly(document);
        assertThat(browser.sourceText()).isEqualTo("* Tagesabschluss\nEND");

        SwingUtilities.invokeAndWait(() -> browser.editor().type("* geprüft\n"));
        flush();
        assertThat(document.dirty()).isTrue();
        assertThat(browser.saveEnabled()).isTrue();
        assertThat(server.writes()).as("Tippen schreibt nichts").isEmpty();

        SwingUtilities.invokeAndWait(browser::save);
        flush();
        assertThat(server.source("KASSE", "KASSE001")).isEqualTo("* geprüft\n* Tagesabschluss\nEND");
        assertThat(document.dirty()).isFalse();
        assertThat(browser.statusText()).contains("Gespeichert: KASSE/KASSE001.NSP");

        // Jemand anderes ändert den Quelltext auf dem Server: Speichern schreibt nicht darüber.
        session.write(browser.shown(), "* fremde Änderung\nEND");
        SwingUtilities.invokeAndWait(() -> browser.editor().type("* noch mal\n"));
        SwingUtilities.invokeAndWait(browser::save);
        flush();
        assertThat(document.state()).isEqualTo(EditorSession.State.CONFLICT);
        assertThat(server.source("KASSE", "KASSE001")).isEqualTo("* fremde Änderung\nEND");
        assertThat(browser.statusText()).contains("Nicht gespeichert: KASSE/KASSE001.NSP");
        assertThat(browser.editor().plateSentence()).contains("seit dem Laden geändert");

        // Schließen der Sitzung nimmt ihre Dokumente aus dem gemeinsamen Editor (unverändert, ohne Rückfrage).
        SwingUtilities.invokeAndWait(document::load);
        flush();
        session.disconnect();
        flush();
        SwingUtilities.invokeAndWait(() -> workspace[0].closeSession(session));
        assertThat(editors.all()).isEmpty();
    }

    @Test
    void aLostConnectionHealsAndAFailedOneShowsItsReason() throws Exception {
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run));
        NdvSession session = sessions.open(new com.aresstack.spaceharvester.deck.ndv.NdvProfile("10.0.0.7", 2700),
                "Testhost NDV", () -> accounts.credentials("Testhost NDV"));
        flush();
        NdvBrowser browser = workspace[0].browser(session);

        server.dropConnections();
        SwingUtilities.invokeAndWait(() -> browser.openLibrary("KASSE"));
        flush();
        assertThat(browser.visibleObjects()).containsExactly("KASSE001", "KASSEN01");
        assertThat(server.connects()).isEqualTo(2);

        server.dropConnections();
        server.refuse("Verbindung abgelehnt: 10.0.0.7:2700");
        SwingUtilities.invokeAndWait(browser::refresh);
        flush();
        assertThat(session.state()).isEqualTo(NdvState.FAILED);
        assertThat(browser.statusText()).contains("Fehler").contains("abgelehnt");
        // Angelo 23.11.: Der Stand steht in der Statuszeile der App, rot; der Fuß trägt nur Aktionen.
        assertThat(workspace[0].statusLine()).contains("Fehler").contains("abgelehnt");
        assertThat(browser.statusNote().tone())
                .isEqualTo(com.aresstack.spaceharvester.app.ui.controls.StatusNote.Tone.ERROR);
        assertThat(texts(browser.foot())).doesNotContain(browser.statusText());
        SwingUtilities.invokeAndWait(() -> workspace[0].select(null));
        assertThat(workspace[0].statusLine()).isEqualTo(NdvWorkspace.NO_SESSION);
    }

    @Test
    void afterTheFirstSuccessNewConnectionConnectsAtOnceAndTheCrossDisconnectsAndCloses() throws Exception {
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            // Ohne gemerkte Verbindung zeigt „Neue Verbindung“ das Formular.
            workspace[0].newConnection();
            assertThat(workspace[0].selected()).isNull();
            NdvConnectForm form = workspace[0].form();
            form.show(List.of(HOST));
            form.server.setSelectedItem(HOST);
            form.library.setText("LAGER");
            form.submit();
        });
        flush();
        NdvSession first = sessions.all().getFirst();
        assertThat(first.state()).isEqualTo(NdvState.CONNECTED);
        assertThat(NdvConnectForm.working()).hasValueSatisfying(working -> {
            assertThat(working.account()).isEqualTo("Testhost NDV");
            assertThat(working.profile().host()).isEqualTo("10.0.0.7");
            assertThat(working.profile().port()).isEqualTo(8011);
            assertThat(working.profile().defaultLibrary()).isEqualTo("LAGER");
        });
        // Die gemerkte Verbindung ist offen: dann gibt es das Formular für eine andere.
        SwingUtilities.invokeAndWait(() -> workspace[0].newConnection());
        assertThat(workspace[0].selected()).isNull();
        assertThat(sessions.all()).hasSize(1);
        // Unten keine Knöpfe „Trennen“ und „Schließen“: das ✕ am Reiter trennt und schließt ohne Rückfrage.
        assertThat(texts((java.awt.Container) workspace[0].browser(first).foot()))
                .doesNotContain("Trennen", "Schließen");
        SwingUtilities.invokeAndWait(() -> workspace[0].closeSession(first));
        flush();
        assertThat(first.state()).isEqualTo(NdvState.DISCONNECTED);
        assertThat(workspace[0].browser(first)).isNull();

        int reads = read.size();
        SwingUtilities.invokeAndWait(() -> workspace[0].newConnection());
        flush();
        NdvSession second = workspace[0].selected();
        assertThat(second).as("sofort verbunden, ohne Formular").isNotNull();
        assertThat(second.state()).isEqualTo(NdvState.CONNECTED);
        assertThat(second.profile().defaultLibrary()).isEqualTo("LAGER");
        assertThat(read).hasSize(reads + 1);
    }

    @Test
    void openingTheAreaConnectsAtOnceWithTheRememberedEntryWithoutTheForm() throws Exception {
        AppState.shared().put(ConnectForm.ENTRY_KEY, "Testhost NDV");
        AppState.shared().put(NdvConnectForm.LIBRARY_KEY, "LAGER");
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            workspace[0].shown();
        });
        flush();
        NdvSession session = workspace[0].selected();
        assertThat(session).as("verbunden, ohne Formular").isNotNull();
        assertThat(session.state()).isEqualTo(NdvState.CONNECTED);
        assertThat(session.profile().port()).isEqualTo(8011);
        assertThat(session.profile().defaultLibrary()).isEqualTo("LAGER");
        assertThat(NdvConnectForm.working()).isPresent();
        SwingUtilities.invokeAndWait(() -> workspace[0].shown());
        flush();
        assertThat(sessions.all()).as("kein zweites Verbinden").hasSize(1);
    }

    @Test
    void aLockedKeePassEntryIsNeverTriedAutomaticallyOnlyByHandAndASuccessUnlocksIt() throws Exception {
        AppState.shared().put(ConnectForm.ENTRY_KEY, "Testhost NDV");
        // Woanders im Deck (z. B. Terminal) ist die Anmeldung mit demselben Eintrag fehlgeschlagen.
        DeckLogin.guard().failed("Testhost NDV", "Passwort abgelaufen");
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            workspace[0].shown();
        });
        flush();
        SwingUtilities.invokeAndWait(() -> workspace[0].newConnection());
        flush();
        assertThat(sessions.all()).as("kein automatischer Versuch").isEmpty();
        assertThat(read).as("kein Passwort gelesen").isEmpty();
        assertThat(server.connects()).isZero();
        assertThat(workspace[0].selected()).isNull();
        assertThat(workspace[0].form().problemText()).contains("Testhost NDV").contains("Passwort abgelaufen")
                .contains("Zugangsdaten prüfen");

        // Der Mensch drückt selbst „Verbinden“: das darf, und der Erfolg löst die Sperre.
        SwingUtilities.invokeAndWait(() -> {
            NdvConnectForm form = workspace[0].form();
            form.show(List.of(HOST));
            form.server.setSelectedItem(HOST);
            form.submit();
        });
        flush();
        assertThat(workspace[0].selected().state()).isEqualTo(NdvState.CONNECTED);
        assertThat(DeckLogin.guard().mayTry("Testhost NDV")).isTrue();
    }

    @Test
    void selfHealingAfterALostConnectionDoesNotTryALockedEntry() throws Exception {
        AppState.shared().put(ConnectForm.ENTRY_KEY, "Testhost NDV");
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            workspace[0].shown();
        });
        flush();
        NdvSession session = workspace[0].selected();
        assertThat(session.state()).isEqualTo(NdvState.CONNECTED);
        int connects = server.connects();
        int reads = read.size();
        // Woanders ist die Anmeldung mit demselben Eintrag fehlgeschlagen; dann reißt die Verbindung ab.
        DeckLogin.guard().failed("Testhost NDV", "Passwort abgelaufen");
        server.dropConnections();
        SwingUtilities.invokeAndWait(() -> workspace[0].browser(session).refresh());
        flush();
        assertThat(server.connects()).as("Selbstheilen versucht den gesperrten Eintrag nicht").isEqualTo(connects);
        assertThat(read).hasSize(reads);
        assertThat(DeckLogin.notice("Testhost NDV")).as("der Grund bleibt der ursprüngliche")
                .contains("Passwort abgelaufen");
    }

    @Test
    void aLateSuccessDoesNotClearANewerRejectionOfTheSameEntry() throws Exception {
        NdvConnectForm.rememberWorking(new com.aresstack.spaceharvester.deck.ndv.NdvProfile("10.0.0.7", 8011),
                "Testhost NDV");
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        // Die Anmeldung klappt, die Meldung „verbunden“ wartet aber noch auf dem EDT ...
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            workspace[0].shown();
            assertThat(sessions.all()).hasSize(1);
            assertThat(sessions.all().getFirst().state()).isEqualTo(NdvState.CONNECTED);
            // ... während FTP mit demselben Eintrag danach abgelehnt wird, auch in derselben Millisekunde.
            DeckLogin.guard().failed("Testhost NDV", "Passwort abgelaufen");
        });
        flush();
        assertThat(workspace[0].selected().state()).isEqualTo(NdvState.CONNECTED);
        assertThat(DeckLogin.guard().mayTry("Testhost NDV")).as("die neuere Ablehnung bleibt").isFalse();
        assertThat(DeckLogin.notice("Testhost NDV")).contains("Passwort abgelaufen");
    }

    @Test
    void withoutRememberedEntryOpeningTheAreaShowsTheForm() throws Exception {
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            workspace[0].shown();
        });
        flush();
        assertThat(workspace[0].selected()).isNull();
        assertThat(sessions.all()).isEmpty();
        assertThat(read).isEmpty();
    }

    @Test
    void aFailingRememberedConnectionReturnsToTheFormWithItsReason() throws Exception {
        NdvConnectForm.rememberWorking(new com.aresstack.spaceharvester.deck.ndv.NdvProfile("10.0.0.7", 8011),
                "Testhost NDV");
        server.refuse("Verbindung abgelehnt: 10.0.0.7:8011");
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            workspace[0].newConnection();
        });
        flush();
        assertThat(workspace[0].selected()).isNull();
        assertThat(workspace[0].form().problemText()).contains("abgelehnt");
        int connects = server.connects();
        SwingUtilities.invokeAndWait(() -> workspace[0].shown());
        flush();
        assertThat(server.connects()).as("nach einem Fehlschlag kein neuer Versuch beim Öffnen").isEqualTo(connects);
        assertThat(DeckLogin.guard().mayTry("Testhost NDV")).as("Eintrag im ganzen Deck gesperrt").isFalse();
        assertThat(workspace[0].form().problemText()).contains("Bitte Zugangsdaten prüfen");
        assertThat(workspace[0].browser(sessions.all().isEmpty() ? null : sessions.all().getFirst())).isNull();
    }

    @Test
    void theFormIsAsWideAsTheTerminalFormSoTheServerListShowsItsText() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            NdvConnectForm form = new NdvWorkspace(sessions, accounts, editors, Runnable::run).form();
            ConnectForm terminal = new ConnectForm(accounts, (profile, login) -> { });
            assertThat(form.getPreferredSize().width).isEqualTo(terminal.getPreferredSize().width);
            form.setSize(form.getPreferredSize());
            layout(form);
            terminal.setSize(terminal.getPreferredSize());
            layout(terminal);
            assertThat(form.server.getWidth()).as("Server-Liste so breit wie im Terminal")
                    .isEqualTo(terminal.server.getWidth()).isGreaterThan(200);
            assertThat(form.port.getWidth()).isEqualTo(terminal.port.getWidth());
        });
    }

    private static void layout(java.awt.Container root) {
        root.doLayout();
        for (java.awt.Component child : root.getComponents()) {
            if (child instanceof java.awt.Container container) {
                layout(container);
            }
        }
    }

    @Test
    void theHeadIsAsHighAsElsewhereAndTheActionsSitNextToTheSharedSearchBar() throws Exception {
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run));
        java.awt.BorderLayout layout = (java.awt.BorderLayout) workspace[0].getLayout();
        java.awt.Component head = layout.getLayoutComponent(java.awt.BorderLayout.NORTH);
        assertThat(head.getPreferredSize().height).isEqualTo(DeckBars.HEAD_HEIGHT);
        assertThat(layout.getLayoutComponent(java.awt.BorderLayout.SOUTH)).as("kein eigener Fuß").isNull();
        assertThat(workspace[0]).isInstanceOf(DeckBars.FootTools.class);
        javax.swing.JComponent tools = workspace[0].footTools();

        NdvSession session = sessions.open(new com.aresstack.spaceharvester.deck.ndv.NdvProfile("10.0.0.7", 8011),
                "Testhost NDV", () -> accounts.credentials("Testhost NDV"));
        flush();
        assertThat(workspace[0].selected()).isSameAs(session);
        assertThat(workspace[0].footTools()).as("derselbe Baustein über die Laufzeit").isSameAs(tools);
        assertThat(head.getPreferredSize().height).isEqualTo(DeckBars.HEAD_HEIGHT);
        assertThat(texts(tools)).as("nur Icon-Aktionen, der Stand steht in der Statuszeile")
                .doesNotContain(workspace[0].browser(session).statusText(), "Öffnen", "Speichern");
    }

    private static java.util.List<String> texts(java.awt.Container root) {
        java.util.List<String> found = new java.util.ArrayList<>();
        for (java.awt.Component child : root.getComponents()) {
            if (child instanceof javax.swing.JLabel label && label.getText() != null) {
                found.add(label.getText());
            }
            if (child instanceof java.awt.Container container) {
                found.addAll(texts(container));
            }
        }
        return found;
    }

    /** Angelo 23.11.: Die Meldung lief in der Statuszeile ohne Trenner zusammen („…:2700Mögliche Ursachen:•“). */
    @Test
    void aMultiLineFailureReadsAsOneLineInTheStatusBar() {
        String message = "Verbindung abgelehnt: 10.0.0.7:8011\n\nMögliche Ursachen:"
                + "\n• NDV-Server läuft nicht oder ist nicht erreichbar\n• Port 8011 ist falsch (Standard: 8011)";
        assertThat(NdvBrowser.oneLine(message)).isEqualTo("Verbindung abgelehnt: 10.0.0.7:8011 · Mögliche Ursachen: "
                + "NDV-Server läuft nicht oder ist nicht erreichbar · Port 8011 ist falsch (Standard: 8011)");
    }

    /** Ohne Portangabe gilt 8011 wie in MainframeMate (Angelo 23.11.: damit klappt die Verbindung). */
    @Test
    void withoutAPortTheFormUsesTheMainframeMateDefault() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            NdvConnectForm form = new NdvWorkspace(sessions, accounts, editors, Runnable::run).form();
            form.show(List.of(HOST));
            form.server.setSelectedItem(HOST);
            assertThat(form.profile().port()).isEqualTo(8011);
        });
    }

    @Test
    void theNavigatorWorksLikeMainframeMate() throws Exception {
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            NdvConnectForm form = workspace[0].form();
            form.show(List.of(HOST));
            form.server.setSelectedItem(HOST);
            form.library.setText("lager");
            form.submit();
        });
        flush();
        flush();
        NdvSession session = sessions.all().getFirst();
        NdvBrowser browser = workspace[0].browser(session);
        assertThat(session.profile().defaultLibrary()).isEqualTo("LAGER");
        assertThat(AppState.shared().get(NdvConnectForm.LIBRARY_KEY)).isEqualTo("LAGER");
        assertThat(browser.library()).as("Standard-Bibliothek wird nach dem Verbinden geöffnet").isEqualTo("LAGER");
        assertThat(browser.visibleObjects()).hasSize(7);
        assertThat(browser.pathField().getText()).isEqualTo("10.0.0.7:8011/LAGER");
        assertThat(browser.tooltip()).isEqualTo("NDV: PILOT@10.0.0.7:8011 – LAGER");

        // Nach Art gruppiert, in der Reihenfolge von MainframeMate; leere Gruppen fehlen.
        SwingUtilities.invokeAndWait(() -> browser.groupToggle().doClick());
        assertThat(browser.tree().groups()).containsExactly("Programs (2)", "Subprograms (1)", "Copycodes (1)",
                "Local Data Areas (1)", "Maps (1)", "DDMs (1)");
        assertThat(new NdvNavigatorState().groupByType()).isTrue();
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("LAGERN01");
            browser.openSelected();
        });
        flush();
        assertThat(browser.shown().displayName()).isEqualTo("LAGERN01");
        assertThat(browser.editor().syntaxStyle()).as("Natural-Hervorhebung wie MainframeMate")
                .isEqualTo(com.aresstack.spaceharvester.app.ui.deck.editor.SyntaxStyles.NATURAL);
        assertThat(browser.sourceDetailsText()).contains("Library: LAGER").contains("Subprogram (Structured)")
                .contains("User: PILOT").contains("CP: IBM01141").contains("GP-User: PILOT")
                .contains("Zugriff: 2026-11-21 08:00");
        // Die Adresse ist der Titel und nennt das Objekt; darunter nur eine leise Zeile (Angelo 30.11.2026).
        assertThat(browser.pathField().getText()).isEqualTo("10.0.0.7:8011/LAGER/LAGERN01.NSN");
        assertThat(browser.sourceInfoText()).contains("Zeile").contains("PILOT").doesNotContain("Library")
                .doesNotContain("CP:");
        // Die Knöpfe des Editors stehen unten neben der Lupe, nicht über dem Quelltext.
        assertThat(SwingUtilities.isDescendingFrom(browser.editor().detachTools(), browser.foot())).isTrue();
        SwingUtilities.invokeAndWait(() -> browser.groupToggle().doClick());

        // Details zeigen Modus, Benutzer, DBID und FNR hinter dem Namen im Baum.
        SwingUtilities.invokeAndWait(() -> browser.detailsToggle().doClick());
        assertThat(browser.detailsToggle().marked()).isTrue();
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("LAGERN01");
            java.awt.Component row = browser.tree().getCellRenderer().getTreeCellRendererComponent(browser.tree(),
                    browser.tree().getSelectionPath().getLastPathComponent(), false, false, true, 0, false);
            assertThat(((javax.swing.JLabel) row).getText()).startsWith("LAGERN01").contains("(PILOT)");
        });
        SwingUtilities.invokeAndWait(() -> browser.detailsToggle().doClick());

        // Jede Art hat ihr Symbol, auch ohne Gruppierung; die Art steht als Legende nur über dem Symbol.
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("LAGERN01");
            javax.swing.tree.TreePath path = browser.tree().getSelectionPath();
            java.awt.Component row = browser.tree().getCellRenderer().getTreeCellRendererComponent(browser.tree(),
                    path.getLastPathComponent(), false, false, true, 0, false);
            javax.swing.Icon icon = ((javax.swing.JLabel) row).getIcon();
            assertThat(icon).isSameAs(NdvTypeIcons.of(com.aresstack.spaceharvester.deck.ndv.NdvTypeGroups.SUBPROGRAM))
                    .isNotSameAs(NdvTypeIcons.of(com.aresstack.spaceharvester.deck.ndv.NdvTypeGroups.PROGRAM));
            java.awt.Rectangle bounds = browser.tree().getPathBounds(path);
            int middle = bounds.y + bounds.height / 2;
            assertThat(browser.tree().standardTip(path, new java.awt.Point(bounds.x + icon.getIconWidth() / 2, middle)))
                    .contains("Subprogram");
            assertThat(browser.tree().iconTip(path, new java.awt.Point(bounds.x + icon.getIconWidth() * 3, middle)))
                    .as("über dem Namen keine Legende").isNull();
        });

        // Namens-Ausdruck je Bibliothek, mit Präfixen; bleibt beim Wechsel der Bibliothek gemerkt.
        SwingUtilities.invokeAndWait(() -> browser.nameFilter("^lagern"));
        assertThat(browser.visibleObjects()).containsExactly("LAGERN01");
        SwingUtilities.invokeAndWait(() -> browser.openLibrary("KASSE"));
        flush();
        assertThat(browser.visibleObjects()).as("KASSE hat keinen Ausdruck").hasSize(2);
        SwingUtilities.invokeAndWait(() -> browser.namePrefix("KAS", true));
        assertThat(browser.visibleObjects()).hasSize(2);
        SwingUtilities.invokeAndWait(() -> browser.namePrefix("KAS", false));

        // Zurück und Vorwärts wie im Browser; die Pfadleiste führt zur Bibliotheksliste.
        assertThat(browser.canBack()).isTrue();
        SwingUtilities.invokeAndWait(browser::navigateBack);
        flush();
        assertThat(browser.library()).isEqualTo("LAGER");
        assertThat(browser.visibleObjects()).containsExactly("LAGERN01");
        assertThat(browser.canForward()).isTrue();
        SwingUtilities.invokeAndWait(browser::navigateForward);
        flush();
        assertThat(browser.library()).isEqualTo("KASSE");
        SwingUtilities.invokeAndWait(() -> {
            browser.pathField().setText("10.0.0.7:8011");
            browser.navigateToPath();
        });
        assertThat(browser.library()).isNull();
        assertThat(browser.visibleLibraries()).containsExactly("LAGER", "KASSE", "SYSTEM");
        SwingUtilities.invokeAndWait(() -> {
            browser.pathField().setText("system");
            browser.navigateToPath();
        });
        flush();
        assertThat(browser.visibleObjects()).containsExactly("MENU");

        // Lesezeichen gelten dem Objekt (Angelo 30.11.2026), nicht der Bibliothek: ohne geöffnetes Objekt kein Stern.
        assertThat(browser.bookmarkStar().isEnabled()).isFalse();
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("MENU");
            browser.openSelected();
        });
        flush();
        assertThat(browser.pathField().getText()).isEqualTo("10.0.0.7:8011/SYSTEM/MENU.NSP");
        SwingUtilities.invokeAndWait(() -> browser.bookmarkStar().doClick());
        assertThat(new NdvNavigatorState().bookmarks("10.0.0.7"))
                .containsExactly(new com.aresstack.spaceharvester.deck.ndv.NdvBookmark("SYSTEM", "MENU.NSP"));
        // Derselbe Stern steht im Baum am Objekt, wie in den Wissensquellen.
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("MENU");
            javax.swing.tree.TreePath path = browser.tree().getSelectionPath();
            assertThat(browser.tree().stars().starrable(path.getLastPathComponent())).isTrue();
            assertThat(browser.tree().stars().favorite(path.getLastPathComponent())).isTrue();
            assertThat(browser.tree().stars().starrable(browser.tree().libraryPath("SYSTEM")
                    .getLastPathComponent())).as("Bibliotheken tragen keinen Stern").isFalse();
        });
        // Angelo 28.11.2026: Die Lesezeichen stehen auch als Reiter „Favoriten“ in der Seitenleiste (als Kugel
        // herausziehbar); ein Klick öffnet Bibliothek und Objekt.
        SwingUtilities.invokeAndWait(() -> {
            assertThat(browser.favorites().labels()).containsExactly("SYSTEM/MENU.NSP");
            browser.selectSide(NdvBrowser.SIDE_FAVORITES);
            assertThat(browser.sideTab()).isEqualTo(NdvBrowser.SIDE_FAVORITES);
            browser.openLibrary("LAGER");
        });
        flush();
        SwingUtilities.invokeAndWait(() -> browser.favorites().open(0));
        flush();
        flush();
        assertThat(browser.visibleObjects()).containsExactly("MENU");
        assertThat(browser.shown().path()).isEqualTo("SYSTEM/MENU.NSP");
        // Händisch eingegebene Adresse BIBLIOTHEK/OBJEKT springt zum Objekt, die Endung darf fehlen.
        SwingUtilities.invokeAndWait(() -> {
            browser.pathField().setText("10.0.0.7:8011/LAGER/LAGERN01");
            browser.navigateToPath();
        });
        flush();
        flush();
        assertThat(browser.shown().path()).isEqualTo("LAGER/LAGERN01.NSN");
        SwingUtilities.invokeAndWait(() -> browser.openLibrary("SYSTEM"));
        flush();
        SwingUtilities.invokeAndWait(() -> browser.selectSide(NdvBrowser.SIDE_LIBRARIES));
        SwingUtilities.invokeAndWait(() -> browser.openBookmark(
                new com.aresstack.spaceharvester.deck.ndv.NdvBookmark("KASSE", "KASSE001.NSP")));
        flush();
        flush();
        assertThat(browser.shown().path()).isEqualTo("KASSE/KASSE001.NSP");

        // Mehrfachauswahl mit Kontextmenü.
        SwingUtilities.invokeAndWait(browser::selectAll);
        assertThat(browser.selectedObjects()).hasSize(2);
        SwingUtilities.invokeAndWait(browser::selectNone);
        assertThat(browser.selectedObjects()).isEmpty();
        // Öffnen, Alles/Nichts auswählen, Zwischenspeichern, Indexieren (Regel anlegen), Sperren, Freigeben, Filter
        // entfernen (mit Trennern)
        assertThat(browser.contextMenu().getComponentCount()).isEqualTo(11);
        assertThat(server.writes()).isEmpty();
    }

    /** Codex-Befunde aus #1180: Filter des angemeldeten Benutzers, Verlauf ab der Bibliotheksliste, Lesezeichen. */
    @Test
    void slowConnectionsKeepFilterHistoryAndBookmarksRight() throws Exception {
        // Gemerkter Bibliotheksfilter des Benutzers PILOT: nur „KA…“.
        com.aresstack.spaceharvester.deck.ndv.NdvNameFilter saved = new com.aresstack.spaceharvester.deck.ndv.NdvNameFilter();
        saved.toggle("KA", true);
        new NdvNavigatorState().saveFilter(saved, "10.0.0.7", "PILOT", NdvNavigatorState.SCOPE_LIBRARIES);
        List<Runnable> connecting = new java.util.ArrayList<>();
        List<Runnable> listing = new java.util.ArrayList<>();
        NdvSessions slow = new NdvSessions(server, connecting::add);
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(slow, accounts, editors, listing::add);
            NdvConnectForm form = workspace[0].form();
            form.show(List.of(HOST));
            form.server.setSelectedItem(HOST);
            form.library.setText("");
            form.submit();
        });
        flush();
        NdvBrowser browser = workspace[0].browser(slow.all().getFirst());
        assertThat(slow.all().getFirst().user()).as("noch nicht angemeldet").isEmpty();
        drain(connecting, listing);
        assertThat(browser.visibleLibraries()).as("Filter des angemeldeten Benutzers").containsExactly("KASSE");
        new NdvNavigatorState().saveFilter(new com.aresstack.spaceharvester.deck.ndv.NdvNameFilter(), "10.0.0.7",
                "PILOT", NdvNavigatorState.SCOPE_LIBRARIES);

        // Lesezeichen in KASSE, aber vor dem Laden schon LAGER gewählt: in LAGER öffnet sich nichts, auch wenn es
        // dort ein gleichnamiges Objekt gibt.
        server.add("LAGER", "KASSE001", FakeNdvServer.PROGRAM, "* gleichnamig, erfunden\nEND");
        SwingUtilities.invokeAndWait(() -> {
            browser.openBookmark(new com.aresstack.spaceharvester.deck.ndv.NdvBookmark("KASSE", "KASSE001.NSP"));
            browser.openLibrary("LAGER");
        });
        drain(connecting, listing);
        assertThat(browser.library()).isEqualTo("LAGER");
        assertThat(browser.shown()).as("das Lesezeichen gehörte zu KASSE").isNull();
    }

    @Test
    void theDefaultLibraryLeavesTheLibraryListInTheHistory() throws Exception {
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            NdvConnectForm form = workspace[0].form();
            form.show(List.of(HOST));
            form.server.setSelectedItem(HOST);
            form.library.setText("LAGER");
            form.submit();
        });
        flush();
        flush();
        NdvBrowser browser = workspace[0].browser(sessions.all().getFirst());
        assertThat(browser.library()).isEqualTo("LAGER");
        SwingUtilities.invokeAndWait(browser::navigateBack);
        flush();
        assertThat(browser.library()).as("zurück zur Bibliotheksliste").isNull();
        SwingUtilities.invokeAndWait(browser::navigateForward);
        flush();
        assertThat(browser.library()).as("vor wieder zur Bibliothek").isEqualTo("LAGER");
    }

    /** Führt wartende Hintergrundarbeit und die Antworten auf dem EDT aus, bis nichts mehr ansteht. */
    private static void drain(List<Runnable> first, List<Runnable> second) throws Exception {
        for (int round = 0; round < 50; round++) {
            flush();
            List<Runnable> work = new java.util.ArrayList<>(first);
            first.clear();
            work.addAll(second);
            second.clear();
            if (work.isEmpty()) {
                flush();
                return;
            }
            work.forEach(Runnable::run);
        }
        throw new AssertionError("Hintergrundarbeit endet nicht");
    }

    @Test
    void openingTheDeckConnectsNothing() throws Exception {
        CommandDeck[] deck = new CommandDeck[1];
        SwingUtilities.invokeAndWait(() -> {
            deck[0] = new CommandDeck();
            deck[0].show(DeckArea.NDV);
            assertThat(deck[0].area()).isEqualTo(DeckArea.NDV);
            assertThat(deck[0].ndvSessions().all()).isEmpty();
            assertThat(deck[0].ndv().selected()).isNull();
            deck[0].show(DeckArea.TERMINAL);
            deck[0].shutdown();
        });
    }

    @Test
    void sourceTabsFollowTheTabRules() throws Exception {
        NdvWorkspace[] workspace = new NdvWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new NdvWorkspace(sessions, accounts, editors, Runnable::run);
            NdvConnectForm form = workspace[0].form();
            form.show(List.of(HOST));
            form.server.setSelectedItem(HOST);
            form.host.setText("");
            form.port.setText("");
            form.submit();
        });
        flush();
        NdvBrowser browser = workspace[0].browser(sessions.all().getFirst());
        SwingUtilities.invokeAndWait(() -> browser.openLibrary("LAGER"));
        flush();
        DeckContentTabs tabs = browser.sourceTabs();

        // Ein Objekt nach dem anderen: derselbe wiederverwendbare Reiter.
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("LAGER001");
            browser.openSelected();
        });
        flush();
        assertThat(tabs.tabs()).hasSize(1);
        assertThat(tabs.front().title).isEqualTo("LAGER001");
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("LAGER002");
            browser.openSelected();
        });
        flush();
        assertThat(tabs.tabs()).hasSize(1);
        assertThat(tabs.front().title).isEqualTo("LAGER002");
        assertThat(browser.shown().path()).isEqualTo("LAGER/LAGER002.NSP");

        // „In neuem Reiter öffnen“ steht zuletzt im Kontextmenü und macht einen angepinnten Reiter.
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("LAGER001");
            javax.swing.JPopupMenu menu = browser.contextMenu();
            javax.swing.JMenuItem last = (javax.swing.JMenuItem) menu.getComponent(menu.getComponentCount() - 1);
            assertThat(last.getText()).isEqualTo(DeckContentTabs.OPEN_IN_NEW_TAB);
            last.doClick();
        });
        flush();
        assertThat(tabs.tabs()).hasSize(2);
        assertThat(tabs.front().title).isEqualTo("LAGER001");
        assertThat(tabs.front().pinned()).isTrue();
        assertThat(browser.shown().path()).isEqualTo("LAGER/LAGER001.NSP");

        // Zurück direkt nach dem Öffnen schließt ihn wieder; der Reiter davor zeigt sein Objekt.
        SwingUtilities.invokeAndWait(browser::navigateBack);
        flush();
        assertThat(tabs.tabs()).hasSize(1);
        assertThat(tabs.front().title).isEqualTo("LAGER002");
        assertThat(browser.shown().path()).isEqualTo("LAGER/LAGER002.NSP");

        // Angepinnt wird er nie überschrieben: das nächste Objekt kommt in einen neuen Reiter.
        DeckContentTabs.Tab pinned = tabs.front();
        SwingUtilities.invokeAndWait(() -> {
            pinned.pill.pin().doClick();
            browser.selectObject("LAGERN01");
            browser.openSelected();
        });
        flush();
        assertThat(tabs.tabs()).hasSize(2);
        assertThat(pinned.title).isEqualTo("LAGER002");
        assertThat(tabs.front().title).isEqualTo("LAGERN01");

        // Ein Klick auf den angepinnten holt sein Objekt zurück, die Bibliothek hat ihre leere Seite im Reiter.
        SwingUtilities.invokeAndWait(() -> pinned.pill.doClick());
        flush();
        assertThat(browser.shown().path()).isEqualTo("LAGER/LAGER002.NSP");

        // Eine Gruppe zeigt die leere Seite ihrer Bibliothek, also kommt auch deren Reiter nach vorn.
        SwingUtilities.invokeAndWait(() -> {
            browser.groupToggle().doClick();
            NdvLibraryTree tree = browser.tree();
            javax.swing.tree.TreePath library = tree.libraryPath("LAGER");
            javax.swing.tree.TreePath group = library.pathByAddingChild(
                    ((javax.swing.tree.TreeNode) library.getLastPathComponent()).getChildAt(0));
            assertThat(NdvLibraryTree.item(group)).isInstanceOf(NdvLibraryTree.Group.class);
            tree.setSelectionPath(group);
            tree.getActionMap().get("navigation-tree-activate").actionPerformed(null);
        });
        flush();
        assertThat(tabs.front().title).isEqualTo("LAGER");
        assertThat(pinned.title).isEqualTo("LAGER002");
        SwingUtilities.invokeAndWait(() -> browser.groupToggle().doClick());

        // Zurück zum angepinnten Objekt aus einer anderen Bibliothek: dessen Bibliothek und Adresse kommen mit.
        SwingUtilities.invokeAndWait(() -> browser.openLibrary("KASSE"));
        flush();
        SwingUtilities.invokeAndWait(() -> {
            browser.selectObject("KASSE001");
            browser.openSelected();
        });
        flush();
        assertThat(browser.library()).isEqualTo("KASSE");
        SwingUtilities.invokeAndWait(() -> pinned.pill.doClick());
        flush();
        assertThat(browser.shown().path()).isEqualTo("LAGER/LAGER002.NSP");
        assertThat(browser.library()).isEqualTo("LAGER");
        assertThat(browser.pathField().getText()).endsWith("/LAGER/LAGER002.NSP");
        assertThat(server.writes()).as("Reiter schreiben nichts").isEmpty();
        flush();
    }
}
