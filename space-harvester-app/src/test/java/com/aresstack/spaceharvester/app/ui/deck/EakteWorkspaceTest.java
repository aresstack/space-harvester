package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import com.aresstack.spaceharvester.deck.eakte.EakteEntry;
import com.aresstack.spaceharvester.deck.eakte.EakteSession;
import com.aresstack.spaceharvester.deck.eakte.EakteSessions;
import com.aresstack.spaceharvester.deck.eakte.EakteState;
import com.aresstack.spaceharvester.deck.eakte.http.FakeEakteServer;
import com.aresstack.spaceharvester.deck.eakte.http.HttpEakteServer;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Der Bereich „E-Akte“ gegen den Nachbau {@link FakeEakteServer}; alle Daten erfunden. */
class EakteWorkspaceTest {

    private static final String ENTRY = "E-Akte Flotte";
    private static final List<String> KEYS = List.of(EakteConnectForm.ENTRY_KEY,
            EakteConnectForm.START_KEY, EakteConnectForm.USE_PROXY_KEY, EakteConnectForm.WEBDAV_PATH_KEY,
            EakteFavorites.KEY);

    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();
    private FakeEakteServer fake;
    private EakteWorkspace workspace;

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
        DeckLogin.guard().succeeded(ENTRY);
    }

    @AfterEach
    void stop() {
        background.shutdownNow();
    }

    private String keePassUrl = "";

    private ServerAccounts accounts(String password) {
        ServerAccount account = new ServerAccount(ENTRY, keePassUrl, FakeEakteServer.USER);
        return new ServerAccounts() {
            @Override
            public List<ServerAccount> accounts() {
                return List.of(account, new ServerAccount("Mainframe", "host", "KKR"));
            }

            @Override
            public ServerCredentials credentials(String entry) {
                return new ServerCredentials(account, password.toCharArray());
            }
        };
    }

    private void build(String password) throws Exception {
        fake = new FakeEakteServer();
        EakteSessions sessions = new EakteSessions(
                new HttpEakteServer(HttpClientFactory.direct(), Duration.ofSeconds(10), null), background);
        SwingUtilities.invokeAndWait(() -> workspace = new EakteWorkspace(sessions, accounts(password)));
    }

    private void fillForm() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EakteConnectForm form = workspace.form();
            form.entries(List.of(ENTRY));
            form.entry.setSelectedItem(ENTRY);
            form.start.setText(fake.webdav().resolve("/").toString());
        });
    }

    @Test
    void withoutOwnEntryShowsTheFormAndAsksNothing() throws Exception {
        build(FakeEakteServer.PASSWORD);
        AppState.shared().put("deck.terminal.entry", "Mainframe");
        try {
            SwingUtilities.invokeAndWait(() -> workspace.connect());
            assertThat(onEdt(() -> workspace.selected())).as("nie der Eintrag des Mainframes").isNull();
            assertThat(fake.requests()).isEmpty();
        } finally {
            AppState.shared().put("deck.terminal.entry", (String) null);
        }
    }

    @Test
    void connectsListsOpensFoldersAndDownloads() throws Exception {
        build(FakeEakteServer.PASSWORD);
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet");
        EakteSession session = onEdt(() -> workspace.selected());
        EakteBrowser browser = onEdt(() -> workspace.browser(session));
        await(() -> onEdt(() -> browser.entries().size() == 5), "Wurzel gelesen");
        assertThat(onEdt(() -> browser.entries()).stream().map(EakteEntry::name))
                .containsExactly("Ablage", "Arbeitsvorrat", "Gesperrt", "Pinnwand", "Übersicht Akten.txt");
        assertThat(onEdt(() -> browser.status().text())).contains("nur lesen");
        assertThat(EakteConnectForm.savedEntry()).isEqualTo(ENTRY);
        assertThat(fake.passwordPosts()).isEqualTo(1);

        // „Titel filtern …“ im Kopf der Seitenleiste: nur passende Dokumente, Mappen bleiben.
        SwingUtilities.invokeAndWait(() -> browser.filter.setText("akten"));
        assertThat(onEdt(() -> browser.visibleNames())).contains("Ablage", "Übersicht Akten.txt");
        SwingUtilities.invokeAndWait(() -> browser.filter.setText("gibt es nicht"));
        assertThat(onEdt(() -> browser.visibleNames())).doesNotContain("Übersicht Akten.txt").contains("Ablage");
        SwingUtilities.invokeAndWait(() -> browser.filter.setText(""));
        assertThat(onEdt(() -> browser.visibleNames())).contains("Übersicht Akten.txt");

        // Leer ist leer, ein Fehler ist ein Fehler (nie ein „leerer“ Ordner).
        String root = onEdt(browser::folder);
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(3).href()));
        await(() -> onEdt(() -> browser.status().text().contains("leer")), "Pinnwand leer");
        SwingUtilities.invokeAndWait(browser::up);
        await(() -> onEdt(() -> root.equals(browser.folder()) && browser.entries().size() == 5), "zurück");
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(2).href()));
        await(() -> onEdt(() -> browser.status().tone() == StatusNote.Tone.ERROR), "Gesperrt: Fehler");
        assertThat(onEdt(() -> browser.status().text())).contains("keine Berechtigung").doesNotContain("leer");
        SwingUtilities.invokeAndWait(browser::up);
        await(() -> onEdt(() -> root.equals(browser.folder()) && browser.entries().size() == 5), "wieder zurück");

        // Arbeitsvorrat → Vorgang 4711 → .msg: Speichern unter byte-identisch, Vorschau mit Kopie im Temp-Ordner.
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(1).href()));
        await(() -> onEdt(() -> browser.entries().size() == 3), "Arbeitsvorrat");
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(0).href()));
        await(() -> onEdt(() -> browser.entries().size() == 1), "Vorgang 4711");
        assertThat(onEdt(() -> EakteBrowser.type(browser.entries().get(0)))).isEqualTo("Outlook-Nachricht");
        SwingUtilities.invokeAndWait(() -> browser.selectEntry(browser.entries().get(0).href()));
        assertThat(onEdt(() -> browser.entries())).as("Dokument gewählt: Inhalt seiner Mappe bleibt").hasSize(1);
        Path saved = downloads.resolve("Anfrage Frachtraum #7 (Kopie).msg");
        SwingUtilities.invokeAndWait(() -> {
            browser.saveTarget = name -> java.util.Optional.of(downloads.resolve(name));
            browser.saveSelected();
        });
        await(() -> Files.exists(saved), "gespeichert");
        assertThat(Files.readAllBytes(saved)).isEqualTo(FakeEakteServer.MESSAGE);
        try (var files = Files.list(downloads)) {
            assertThat(files).as("keine Teildatei übrig").containsExactly(saved);
        }

        SwingUtilities.invokeAndWait(browser::previewSelected);
        await(() -> onEdt(() -> browser.shownPreview() != null), "Vorschau");
        // Keine zweite Liste neben dem Baum, keine Gliederung, keine eigene Suchzeile: rechts nur das Dokument.
        assertThat(onEdt(() -> components(browser, javax.swing.JTable.class).stream()
                .filter(table -> SwingUtilities.getAncestorOfClass(
                        com.aresstack.spaceharvester.app.ui.extraction.ExtractionView.class, table) == null
                        // die Sicht „Exporte“ steht an Stelle des Dokuments, nicht neben dem Baum (Angelo 03.12.2026)
                        && SwingUtilities.getAncestorOfClass(EakteExportsView.class, table) == null)
                .toList())).as("keine Tabelle neben dem Baum").isEmpty();
        assertThat(onEdt(() -> components(browser, com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor.class)
                .get(0).getComponentCount())).as("keine Suchzeile im Editor").isEqualTo(2);
        assertThat(onEdt(() -> components(browser, com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor.class)
                .get(0).ownsFind())).as("in der Leseansicht hebt die Lupe nur hervor").isFalse();
        // Outlook-Nachricht: der gemeinsame Viewer zeigt sie formatiert (Kopf, Text, Anlagen), die Vorschau bleibt
        // vorn; die Anlagen stehen als Unterknoten unter der E-Mail im Baum (Angelo 24.11.2026).
        assertThat(onEdt(() -> ((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) browser.viewToggle())
                .selected())).isEqualTo(EakteBrowser.PREVIEW);
        String mailHref = onEdt(() -> browser.entries().get(0).href());
        await(() -> onEdt(() -> browser.partsOf(mailHref).equals(java.util.List.of(
                com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT, "Messwerte.bin"))),
                "Anlagen unter der E-Mail");
        // Der Viewer liest die E-Mail im Hintergrund: auf den Text warten, nicht sofort prüfen.
        await(() -> onEdt(() -> browser.viewer() != null && browser.viewer().textContent()
                .contains(com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.SUBJECT)), "Text der E-Mail");
        assertThat(onEdt(() -> components(browser,
                com.aresstack.spaceharvester.app.ui.content.viewer.AttachmentViewerPanel.class))).hasSize(1);
        // Links die Reiter „Ordner“ und „Gliederung“ (Angelo 28.11.2026: als Symbole der Knopfleiste auf dem Trenner,
        // die Gliederung lässt sich als Kugel herausziehen; die Ordner sind die Leiste selbst und bleiben): Eine
        // Outlook-Nachricht hat keine Überschriften, das steht dort.
        SwingUtilities.invokeAndWait(() -> {
            var cards = browser.leftCards();
            assertThat(cards.kind()).isEqualTo(EakteBrowser.SIDE_KIND);
            assertThat(cards.views()).extracting(com.aresstack.spaceharvester.app.ui.controls.SideViews.View::name)
                    .containsExactly(EakteBrowser.FOLDERS, EakteBrowser.OUTLINE, EakteBrowser.FAVORITES);
            assertThat(cards.views()).extracting(com.aresstack.spaceharvester.app.ui.controls.SideViews.View::fixed)
                    .containsExactly(true, false, false);
            cards.show(EakteBrowser.OUTLINE);
            assertThat(cards.shown()).isEqualTo(EakteBrowser.OUTLINE);
        });
        assertThat(onEdt(browser::outline)).isEmpty();
        SwingUtilities.invokeAndWait(() -> {
            var cards = browser.leftCards();
            cards.standalone(EakteBrowser.OUTLINE, true);
            assertThat(cards.shown()).isEqualTo(EakteBrowser.FOLDERS);
            assertThat(cards.area(EakteBrowser.OUTLINE).getComponentCount()).as("Kopf und Liste").isEqualTo(2);
            cards.standalone(EakteBrowser.OUTLINE, false);
            assertThat(cards.area(EakteBrowser.OUTLINE).getComponentCount()).isZero();
            assertThat(cards.shown()).isEqualTo(EakteBrowser.FOLDERS);
        });
        // „Vorschau | Text | Extraktion“ in der Leiste mit der Lupe, „Analyse starten“ daneben, nichts in der
        // Titelleiste; Extraktion ohne Analysedienst: nicht analysiert
        assertThat(onEdt(() -> browser.viewToggle().isVisible())).isTrue();
        assertThat(onEdt(() -> browser.viewToggle().getParent() == browser.footTools())).isTrue();
        assertThat(onEdt(() -> browser.extraction().actions().getParent() == browser.footTools()
                && browser.extraction().actions().isVisible())).isTrue();
        String href = onEdt(() -> browser.entries().get(0).href());
        assertThat(onEdt(() -> browser.extraction().shown()))
                .isEqualTo(new com.aresstack.spaceharvester.application.extraction.DocumentRef("eakte", href,
                        "\"4711-1\""));
        SwingUtilities.invokeAndWait(() -> ((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle)
                browser.viewToggle()).select(EakteBrowser.EXTRACTION));
        await(() -> onEdt(() -> browser.status().text().equals("Extraktion: Noch nicht analysiert")),
                "Extraktion nicht analysiert");
        assertThat(onEdt(() -> browser.extraction().actions().isVisible())).isTrue();

        // Ein Klick auf die PDF-Anlage in der E-Mail wählt ihren Knoten: rechts das PDF, Extraktion und Speichern
        // beziehen sich auf die Anlage (Kennung der E-Mail plus Nummer der Anlage, ETag der E-Mail).
        SwingUtilities.invokeAndWait(() -> ((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle)
                browser.viewToggle()).select(EakteBrowser.PREVIEW));
        SwingUtilities.invokeAndWait(() -> browser.viewer().openMailAttachment(0));
        await(() -> onEdt(() -> browser.viewer() != null && browser.viewer().attachment().fileName()
                .equals(com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT)), "PDF-Anlage");
        assertThat(onEdt(() -> browser.shownEntry().name()))
                .isEqualTo(com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT);
        assertThat(onEdt(() -> browser.viewer().attachment().kind()))
                .isEqualTo(com.aresstack.spaceharvester.app.ui.content.viewer.ReaderAttachmentKind.PDF);
        assertThat(onEdt(() -> browser.extraction().shown()))
                .isEqualTo(new com.aresstack.spaceharvester.application.extraction.DocumentRef("eakte",
                        mailHref + EakteBrowser.PART + "0", "\"4711-1\""));
        Path pdf = downloads.resolve(com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT);
        SwingUtilities.invokeAndWait(browser::saveSelected);
        await(() -> Files.exists(pdf), "Anlage gespeichert");
        assertThat(Files.readAllBytes(pdf)).isEqualTo(com.aresstack.spaceharvester.deck.eakte.http
                .FakeOutlookMessage.PDF);
        Path temp = onEdt(browser::tempFolder);
        assertThat(temp).isNotNull();

        SwingUtilities.invokeAndWait(() -> workspace.close(session));
        assertThat(Files.exists(temp)).as("Temp-Ordner beim Schließen gelöscht").isFalse();
        assertThat(onEdt(() -> workspace.sessionCount())).isZero();
    }

    /**
     * Angelo 03.12.2026: Stern an Dokument und Mappe, Favoriten-Perle links, Link „eakte:“ plus WebDAV-Adresse;
     * „Link kopieren“ legt den echten Link ohne Präfix ab, „Im Browser öffnen“ öffnet ihn.
     */
    @Test
    void starredDocumentsAndFoldersOpenFromTheFavorites() throws Exception {
        build(FakeEakteServer.PASSWORD);
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet");
        EakteSession session = onEdt(() -> workspace.selected());
        EakteBrowser browser = onEdt(() -> workspace.browser(session));
        await(() -> onEdt(() -> browser.entries().size() == 5), "Wurzel gelesen");
        assertThat(onEdt(() -> browser.favoritesList().labels())).isEmpty();

        // Arbeitsvorrat → Vorgang 4711 → Nachricht: Stern am Dokument und an der Mappe „Ablage“
        String ablage = onEdt(() -> browser.entries().get(0).href());
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(1).href()));
        await(() -> onEdt(() -> browser.entries().size() == 3), "Arbeitsvorrat");
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(0).href()));
        await(() -> onEdt(() -> browser.entries().size() == 1), "Vorgang 4711");
        EakteEntry mail = onEdt(() -> browser.entries().get(0));
        SwingUtilities.invokeAndWait(() -> {
            browser.toggleFavorite(mail.href());
            browser.toggleFavorite(ablage);
        });
        assertThat(onEdt(() -> browser.favoritesList().labels())).containsExactly(mail.name(), "Ablage");
        assertThat(AppState.shared().get(EakteFavorites.KEY))
                .contains("eakte:" + fake.webdav().resolve(mail.href()));

        // Rechtsklick: „Link kopieren“ (ohne Präfix) und „Im Browser öffnen“
        AtomicReference<String> copied = new AtomicReference<>();
        AtomicReference<java.net.URI> opened = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            browser.clipboard = copied::set;
            browser.browser = opened::set;
            browser.selectEntry(mail.href());
            javax.swing.JPopupMenu menu = browser.contextMenu();
            List<String> items = new java.util.ArrayList<>();
            for (java.awt.Component item : menu.getComponents()) {
                if (item instanceof javax.swing.JMenuItem menuItem) {
                    items.add(menuItem.getText());
                }
            }
            assertThat(items).contains(EakteBrowser.COPY_LINK, EakteBrowser.OPEN_IN_BROWSER);
            browser.copyLink();
            browser.openInBrowser();
        });
        assertThat(copied.get()).isEqualTo(fake.webdav().resolve(mail.href()).toString()).doesNotStartWith("eakte:");
        assertThat(opened.get()).isEqualTo(fake.webdav().resolve(mail.href()));

        // Ein frischer Browser derselben Sitzung (nichts gelesen außer der Wurzel): der Favorit liest nur die Mappen
        // auf dem Weg und wählt das Dokument, das dann rechts erscheint.
        EakteBrowser fresh = onEdt(() -> new EakteBrowser(session, new com.aresstack.spaceharvester.deck.editor
                .EditorSessions(java.util.concurrent.ForkJoinPool.commonPool()),
                new com.aresstack.spaceharvester.app.deck.DocumentPreviewStore(), workspace.favorites()));
        try {
            SwingUtilities.invokeAndWait(fresh::connected);
            await(() -> onEdt(() -> fresh.entries().size() == 5), "frische Wurzel gelesen");
            assertThat(onEdt(() -> fresh.favoritesList().labels())).containsExactly(mail.name(), "Ablage");
            SwingUtilities.invokeAndWait(() -> fresh.favoritesList().open(0));
            await(() -> onEdt(() -> fresh.shownPreview() != null && fresh.shownEntry() != null
                    && fresh.shownEntry().href().equals(mail.href())), "Favorit geöffnet");
            SwingUtilities.invokeAndWait(() -> fresh.favoritesList().open(1));
            await(() -> onEdt(() -> ablage.equals(fresh.folder()) && fresh.entries().size() == 2), "Mappe geöffnet");

            // Stern wieder lösen: in allen Browsern weg
            SwingUtilities.invokeAndWait(() -> fresh.toggleFavorite(ablage));
            assertThat(onEdt(() -> browser.favoritesList().labels())).containsExactly(mail.name());
        } finally {
            SwingUtilities.invokeAndWait(fresh::dispose);
        }
    }

    /**
     * Angelo 03.12.2026: annotierter Export aus der E-Akte. Der Knopf steht rechtsbündig in der Leiste und geht immer,
     * der Rechtsklick auf eine Mappe startet denselben Auftrag über alle ihre PDFs samt den PDF-Anlagen der E-Mails,
     * und das Ergebnis steht unter „Exporte“, dort, wo es bestellt wurde, zum Öffnen und Speichern.
     */
    @Test
    void pickingALegalSourceUsesTheSameTreeLoadsMailAttachmentsAndOpensTheProfile() throws Exception {
        build(FakeEakteServer.PASSWORD);
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet");
        EakteBrowser browser = onEdt(() -> workspace.browser(workspace.selected()));
        await(() -> onEdt(() -> browser.entries().size() == 5), "Wurzel gelesen");
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(1).href()));
        await(() -> onEdt(() -> browser.entries().size() == 3), "Arbeitsvorrat");
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(0).href()));
        await(() -> onEdt(() -> browser.entries().size() == 1), "Vorgang 4711");
        String mailHref = onEdt(() -> browser.entries().get(0).href());
        assertThat(onEdt(() -> browser.partsOf(mailHref))).as("die E-Mail wurde nie gezeigt").isEmpty();

        List<String> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        var picker = onEdt(() -> browser.pickerTree(said::add));
        SwingUtilities.invokeAndWait(() -> {
            assertThat(picker.isVisible(browser.pathOf(mailHref).getParentPath()))
                    .as("offen beim Vorgang, aus dem man kommt, nicht nur die Wurzel").isTrue();
            assertThat(picker.getModel()).as("dasselbe Modell wie die Seitenleiste, kein zweiter Baum")
                    .isSameAs(browser.tree().getModel());
            javax.swing.tree.TreePath mail = browser.pathOf(mailHref);
            assertThat(EakteBrowser.choosable(mail.getLastPathComponent())).as("keine E-Mail selbst").isFalse();
            picker.setSelectionPath(mail);
        });
        String attachment = com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT;
        await(() -> onEdt(() -> browser.partsOf(mailHref).contains(attachment)), "Anlagen geladen");
        assertThat(said).first().asString().startsWith("Lade „");
        javax.swing.tree.TreePath part = onEdt(() -> browser.pathOf(mailHref + EakteBrowser.PART + 0));
        SwingUtilities.invokeAndWait(() -> {
            assertThat(EakteBrowser.choosable(part.getLastPathComponent())).as("die Anlage einer E-Mail").isTrue();
            browser.fileAsLegalSource(part);
        });
        await(() -> onEdt(() -> browser.shownEntry() != null && browser.shownEntry().name().equals(attachment)),
                "die gewählte Anlage wird gezeigt");
        assertThat(onEdt(() -> ((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) browser.viewToggle())
                .selected())).as("weiter wie über das Kontextmenü: zur Extraktion").isEqualTo(EakteBrowser.EXTRACTION);
    }

    @Test
    void annotatedExportRunsAsAJobForAFolderAndAnAttachmentAndShowsUnderExports() throws Exception {
        build(FakeEakteServer.PASSWORD);
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet");
        EakteBrowser browser = onEdt(() -> workspace.browser(workspace.selected()));
        await(() -> onEdt(() -> browser.entries().size() == 5), "Wurzel gelesen");
        var exports = annotatedExports();
        Path root = downloads.resolve("exporte");
        SwingUtilities.invokeAndWait(() -> {
            browser.exportRoot = () -> root;
            workspace.exports(exports);
        });
        var toggle = (com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) browser.viewToggle();

        // Ohne gezeigtes Dokument: der Reiter „Exporte“ ist da, der Knopf steht am rechten Rand, der Rest mittig.
        SwingUtilities.invokeAndWait(() -> {
            assertThat(toggle.isVisible()).isTrue();
            assertThat(toggle.names()).containsExactly(EakteBrowser.PREVIEW, EakteBrowser.TEXT,
                    EakteBrowser.EXTRACTION, EakteBrowser.EXPORTS);
            javax.swing.JComponent tools = browser.footTools();
            assertThat(tools.getClientProperty(com.aresstack.spaceharvester.app.ui.View.TOOLS_FILL))
                    .isEqualTo(Boolean.TRUE);
            tools.setSize(900, 30);
            tools.doLayout();
            javax.swing.JComponent button = browser.annotateButton();
            assertThat(button.getParent()).isSameAs(tools);
            assertThat(button.getX() + button.getWidth()).as("rechtsbündig").isEqualTo(900);
            assertThat(toggle.getX() + toggle.getWidth()).as("die Umschalter bleiben mittig, links vom Knopf")
                    .isLessThan(button.getX());
            assertThat(toggle.getX()).isGreaterThan(200);
            assertThat(button.getToolTipText()).isEqualTo(EakteBrowser.ANNOTATE);
        });

        // Rechtsklick auf die Mappe „Arbeitsvorrat“: ein Auftrag über alle Dokumente; hier steckt ein PDF in einer
        // E-Mail.
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().stream()
                .filter(entry -> entry.name().equals("Arbeitsvorrat")).findFirst().orElseThrow().href()));
        await(() -> onEdt(() -> browser.entries().size() == 3), "Arbeitsvorrat");
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JPopupMenu menu = browser.contextMenu();
            assertThat(menu.getComponentCount())
                    .as("Export, Trenner, Link kopieren, Im Browser öffnen, Trenner, In neuem Reiter öffnen")
                    .isEqualTo(6);
            javax.swing.JMenuItem item = (javax.swing.JMenuItem) menu.getComponent(0);
            assertThat(item.getText()).isEqualTo(EakteBrowser.ANNOTATE_FOLDER);
            assertThat(item.getToolTipText()).as("welche Arten der Export annotiert")
                    .isEqualTo(EakteBrowser.ANNOTATE_KINDS);
            item.doClick();
        });
        await(() -> exports.runs().size() == 1 && exports.runs().get(0).state()
                == com.aresstack.spaceharvester.application.deadlines.AnnotatedExports.State.DONE, "Mappe exportiert");
        var folderRun = exports.runs().get(0);
        assertThat(folderRun.title()).isEqualTo("Arbeitsvorrat");
        assertThat(folderRun.single()).isFalse();
        assertThat(folderRun.entries()).as("nur das PDF in der E-Mail, keine Textdateien, keine E-Mail selbst")
                .extracting(com.aresstack.spaceharvester.application.deadlines.AnnotatedExports.Entry::path)
                .containsExactly("Vorgang 4711/Anfrage Frachtraum #7 (Kopie).msg/"
                        + com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT);
        assertThat(folderRun.folder().getParent()).isEqualTo(root);
        assertThat(folderRun.overview()).as("Zusammenfassung der Mappe").isPresent();
        await(() -> onEdt(() -> EakteBrowser.EXPORTS.equals(toggle.selected())
                && browser.exportsView().runs().size() == 1), "Sicht Exporte zeigt den Lauf");
        await(() -> onEdt(() -> browser.status().text().startsWith("Annotierter Export „Arbeitsvorrat“: fertig")),
                "Ende in der Statuszeile");

        // Der Knopf auf der PDF-Anlage einer E-Mail: genau dieses PDF, analysiert im selben Auftrag, immer mit Kopie.
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().stream()
                .filter(EakteEntry::folder).findFirst().orElseThrow().href()));
        await(() -> onEdt(() -> browser.entries().size() == 1), "Vorgang 4711");
        String mailHref = onEdt(() -> browser.entries().get(0).href());
        SwingUtilities.invokeAndWait(() -> browser.selectEntry(mailHref));
        await(() -> onEdt(() -> EakteBrowser.PREVIEW.equals(toggle.selected())),
                "ein gewähltes Dokument holt die Vorschau nach vorn");
        SwingUtilities.invokeAndWait(() -> assertThat(((javax.swing.JMenuItem) browser.contextMenu().getComponent(0))
                .getText()).isEqualTo(EakteBrowser.ANNOTATE_MAIL));
        SwingUtilities.invokeAndWait(browser::previewSelected);
        await(() -> onEdt(() -> browser.partsOf(mailHref).contains(
                com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT)), "Anlagen im Baum");
        SwingUtilities.invokeAndWait(() -> browser.viewer().openMailAttachment(0));
        await(() -> onEdt(() -> browser.shownEntry() != null && browser.shownEntry().name().equals(
                com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT)), "PDF-Anlage gewählt");
        SwingUtilities.invokeAndWait(() -> {
            assertThat(((javax.swing.JMenuItem) browser.contextMenu().getComponent(0)).getText())
                    .isEqualTo(EakteBrowser.ANNOTATE_DOCUMENT);
            ((javax.swing.AbstractButton) browser.annotateButton()).doClick();
        });
        await(() -> exports.runs().size() == 2 && exports.runs().stream().allMatch(run -> run.state()
                == com.aresstack.spaceharvester.application.deadlines.AnnotatedExports.State.DONE), "Anlage exportiert");
        var single = exports.runs().stream().filter(
                com.aresstack.spaceharvester.application.deadlines.AnnotatedExports.Run::single).findFirst()
                .orElseThrow();
        assertThat(single.overview()).isEmpty();
        assertThat(single.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.outcome()).isEqualTo(
                    com.aresstack.spaceharvester.application.deadlines.AnnotatedExports.Outcome.NOTHING_FOUND);
            assertThat(entry.file().getFileName().toString()).isEqualTo("Erlass Frachtraum 7 (annotiert).pdf");
        });
        Path copy = single.files().get(0);
        try (var document = org.apache.pdfbox.Loader.loadPDF(copy.toFile())) {
            assertThat(document.getNumberOfPages()).as("das Original und die Analyseseite").isEqualTo(2);
        }

        // „Exporte“: der neue Lauf ist gewählt; Öffnen nimmt die Kopie, Speichern unter legt sie an den gewählten Ort.
        AtomicReference<Path> opened = new AtomicReference<>();
        Path saved = downloads.resolve("fuer-den-chef.pdf");
        await(() -> onEdt(() -> browser.exportsView().runs().size() == 2
                && EakteBrowser.EXPORTS.equals(toggle.selected())), "beide Läufe unter Exporte");
        SwingUtilities.invokeAndWait(() -> {
            EakteExportsView view = browser.exportsView();
            view.select(single.id());
            view.opener = opened::set;
            view.saveTarget = name -> java.util.Optional.of(saved);
            view.openChosen();
            view.saveChosen();
        });
        assertThat(opened.get()).isEqualTo(copy);
        await(() -> Files.exists(saved) && Files.size(saved) == Files.size(copy), "Kopie gespeichert");
        assertThat(onEdt(() -> EakteExportsView.state(browser.exportsView().runs().get(0))))
                .isEqualTo("fertig · ohne Fund");

        // Jede Meldung eines laufenden Exports lädt die Läufe neu: Das gewählte PDF bleibt dabei gewählt.
        SwingUtilities.invokeAndWait(() -> {
            EakteExportsView view = browser.exportsView();
            view.entries().getSelectionModel().setSelectionInterval(0, 0);
            view.select(single.id());
            assertThat(view.entries().getSelectedRow()).as("das gewählte PDF bleibt gewählt").isEqualTo(0);
        });

        // Bild für die Abnahme (nur mit SCREENSHOTS_DIR): die Sicht „Exporte“ und die Leiste mit dem Knopf rechts.
        String shots = System.getenv("SCREENSHOTS_DIR");
        if (shots != null && !shots.isBlank()) {
            SwingUtilities.invokeAndWait(() -> {
                snapshot(workspace, SHOT_WIDTH, SHOT_HEIGHT, Path.of(shots, "eakte-exporte.png"));
                snapshot(browser.footTools(), SHOT_WIDTH, DeckBars.FOOT_HEIGHT, Path.of(shots, "eakte-leiste.png"));
            });
        }
    }

    private static final int SHOT_WIDTH = 1300;
    private static final int SHOT_HEIGHT = 720;
    private static final int SHOT_SCALE = 2;

    /** Malt den Baustein in eine PNG-Datei, ohne Fenster. */
    private static void snapshot(javax.swing.JComponent component, int width, int height, Path file) {
        try {
            Files.createDirectories(file.getParent());
            component.addNotify(); // Tabellen setzen ihre Kopfzeile erst dann in den Rollbereich
            component.setSize(width, height);
            layoutTree(component); // ohne Fenster ordnet validate() nichts an
            var image = new java.awt.image.BufferedImage(width * SHOT_SCALE, height * SHOT_SCALE,
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = image.createGraphics();
            g.scale(SHOT_SCALE, SHOT_SCALE);
            g.setColor(com.aresstack.spaceharvester.app.ui.Comic.SURFACE);
            g.fillRect(0, 0, width, height);
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                    java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            component.paint(g);
            g.dispose();
            javax.imageio.ImageIO.write(image, "png", file.toFile());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void layoutTree(java.awt.Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                layoutTree(child);
            }
        }
    }

    /** Der annotierte Export mit der echten Mustersuche, ohne KI; den Text liest PDFBox. */
    private com.aresstack.spaceharvester.application.deadlines.AnnotatedExports annotatedExports() {
        var jobs = new com.aresstack.spaceharvester.application.jobs.Jobs(
                new com.aresstack.spaceharvester.application.jobs.InMemoryJobStore(), background,
                new com.aresstack.spaceharvester.application.jobs.JobLimits(2, 5, Duration.ofHours(1)),
                java.time.Clock.systemUTC());
        var sentences = com.aresstack.spaceharvester.application.passages.OpenNlpSentenceSegmenter.german(
                com.aresstack.spaceharvester.application.passages.SentenceSegmenter.splitter(
                        com.aresstack.spaceharvester.source.KnowledgeTextSegmentation.defaults()));
        var model = new com.aresstack.spaceharvester.application.stepmodel.StepModel() {
            @Override
            public String version() {
                return "none";
            }

            @Override
            public boolean available() {
                return false;
            }

            @Override
            public String complete(String instructions, String input) {
                throw new IllegalStateException("Die KI darf hier nicht gerufen werden");
            }
        };
        var texts = new com.aresstack.spaceharvester.application.assets.DocumentText() {
            @Override
            public String id() {
                return "pdf";
            }

            @Override
            public String version() {
                return "1";
            }

            @Override
            public java.util.Optional<String> detect(byte[] content) {
                return java.util.Optional.of("application/pdf");
            }

            @Override
            public Extracted extract(String title, String mediaType, byte[] content) {
                try (var document = org.apache.pdfbox.Loader.loadPDF(content)) {
                    return new Extracted(new org.apache.pdfbox.text.PDFTextStripper().getText(document), false);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
        };
        var analyses = new com.aresstack.spaceharvester.application.deadlines.DeadlineAnalysisService(jobs, "tester",
                texts, new com.aresstack.spaceharvester.application.deadlines.IdentifierExtractor(sentences),
                new com.aresstack.spaceharvester.application.deadlines.AiFactExtractor(model,
                        com.aresstack.spaceharvester.ai.ModelRetry.Listener.LOG_ONLY, 1000,
                        com.aresstack.spaceharvester.application.deadlines.IdentifierExtractor::parts, () -> 1),
                new com.aresstack.spaceharvester.application.deadlines.ExtractionValidator(
                        com.aresstack.spaceharvester.application.deadlines.IdentifierExtractor::parts),
                (origin, id) -> false);
        return new com.aresstack.spaceharvester.application.deadlines.AnnotatedExports(jobs, "tester", analyses,
                java.time.Clock.systemUTC());
    }

    /**
     * ADR 0056 §4 (Angelo 04.12.2026, Reiterregeln vom 02.12.2026): Dokumentreiter über dem Dokument. Ein Klick im Baum
     * nutzt den wiederverwendbaren Reiter, ein angepinnter wird nie überschrieben, ein offener Knoten kommt nach vorn,
     * die Sicht gilt je Reiter, „Zurück“ schließt einen gerade in neuem Reiter geöffneten, und nur vorn gibt es einen
     * Viewer.
     */
    @Test
    void documentTabsFollowTheTabRules() throws Exception {
        build(FakeEakteServer.PASSWORD);
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet");
        EakteBrowser browser = onEdt(() -> workspace.browser(workspace.selected()));
        await(() -> onEdt(() -> browser.entries().size() == 5), "Wurzel gelesen");
        String document = onEdt(() -> browser.entries().get(4).href());
        String folder = onEdt(() -> browser.entries().get(3).href());
        String other = onEdt(() -> browser.entries().get(2).href());
        DeckContentTabs tabs = onEdt(browser::docTabs);
        com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle views =
                (com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) onEdt(browser::viewToggle);

        SwingUtilities.invokeAndWait(() -> browser.selectEntry(document));
        await(() -> onEdt(() -> browser.shownPreview() != null), "Vorschau des Dokuments");
        SwingUtilities.invokeAndWait(() -> {
            assertThat(tabs.front().key).isEqualTo(document);
            assertThat(tabs.front()).as("ein Klick öffnet im wiederverwendbaren Reiter").isSameAs(tabs.reusable());
            views.select(EakteBrowser.TEXT);
            tabs.front().pill.pin().doClick();
            assertThat(tabs.reusable()).as("angepinnt: der nächste Klick öffnet einen neuen").isNull();
        });
        DeckContentTabs.Tab pinned = onEdt(tabs::front);

        SwingUtilities.invokeAndWait(() -> browser.show(folder));
        SwingUtilities.invokeAndWait(() -> {
            assertThat(tabs.tabs()).hasSize(2);
            assertThat(pinned.key).as("der angepinnte wird nie überschrieben").isEqualTo(document);
            assertThat(tabs.front().key).isEqualTo(folder);
            assertThat(tabs.front()).isSameAs(tabs.reusable());
            assertThat(browser.shownPreview()).as("die Mappe hat die leere Seite, im Hintergrund kein Viewer")
                    .isNull();
            assertThat(browser.viewer()).isNull();
            views.select(EakteBrowser.PREVIEW);
            // Ein Knoten, der schon in einem Reiter steht, holt diesen nach vorn.
            tabs.bringToFront(pinned);
            assertThat(views.selected()).as("die Sicht gilt je Reiter").isEqualTo(EakteBrowser.TEXT);
        });
        await(() -> onEdt(() -> browser.shownPreview() != null), "Vorschau wieder da");
        SwingUtilities.invokeAndWait(() -> {
            browser.show(folder);
            assertThat(tabs.tabs()).as("die Mappe stand schon in einem Reiter").hasSize(2);
            assertThat(tabs.front().key).isEqualTo(folder);
            assertThat(views.selected()).isEqualTo(EakteBrowser.PREVIEW);
            tabs.bringToFront(pinned);
        });
        await(() -> onEdt(() -> browser.shownPreview() != null), "Vorschau des Dokuments");

        // „In neuem Reiter öffnen“: angepinnt vorn; „Zurück“ schließt ihn direkt danach und holt den vorigen zurück.
        SwingUtilities.invokeAndWait(() -> {
            tabs.openPinned(other, "Andere Mappe");
            assertThat(tabs.tabs()).hasSize(3);
            assertThat(tabs.front().pinned()).isTrue();
            assertThat(browser.folder()).isEqualTo(other);
            browser.navigateBack();
            assertThat(tabs.tabs()).hasSize(2);
            assertThat(tabs.front()).isSameAs(pinned);
        });
        await(() -> onEdt(() -> browser.shownPreview() != null), "zurück beim Dokument");
        // Nach einem Wechsel schließt „Zurück“ den Reiter nicht mehr.
        SwingUtilities.invokeAndWait(() -> {
            tabs.openPinned(other, "Andere Mappe");
            DeckContentTabs.Tab opened = tabs.front();
            tabs.bringToFront(pinned);
            tabs.bringToFront(opened);
            browser.navigateBack();
            assertThat(tabs.tabs()).as("kein Schließen mehr nach dem Wechsel").hasSize(3);
            // Schließen des vorderen Reiters holt den Nachbarn nach vorn; ohne Reiter die leere Seite.
            for (DeckContentTabs.Tab each : tabs.tabs()) {
                tabs.close(each);
            }
            assertThat(tabs.tabs()).isEmpty();
            assertThat(browser.shownPreview()).isNull();
        });
    }

    /**
     * Dokumentreiter, Feinheiten: „Exporte“ bleibt die Sicht eines Reiters, und eine angepinnte Anlage zeigt nach dem
     * Neulesen ihrer Mappe wieder die Anlage, nicht ihre E-Mail.
     */
    @Test
    void anAttachmentTabSurvivesRereadingItsFolderAndExportsStaysTheTabsView() throws Exception {
        build(FakeEakteServer.PASSWORD);
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet");
        EakteBrowser browser = onEdt(() -> workspace.browser(workspace.selected()));
        await(() -> onEdt(() -> browser.entries().size() == 5), "Wurzel gelesen");
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(1).href()));
        await(() -> onEdt(() -> browser.entries().size() == 3), "Arbeitsvorrat");
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(0).href()));
        await(() -> onEdt(() -> browser.entries().size() == 1), "Vorgang 4711");
        String mailHref = onEdt(() -> browser.entries().get(0).href());
        String partHref = mailHref + EakteBrowser.PART + 0;
        String attachment = com.aresstack.spaceharvester.deck.eakte.http.FakeOutlookMessage.ATTACHMENT;
        DeckContentTabs tabs = onEdt(browser::docTabs);
        com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle views =
                (com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) onEdt(browser::viewToggle);

        SwingUtilities.invokeAndWait(() -> browser.selectEntry(mailHref));
        await(() -> onEdt(() -> browser.partsOf(mailHref).contains(attachment)), "Anlagen geladen");
        SwingUtilities.invokeAndWait(() -> browser.tree().setSelectionPath(browser.pathOf(partHref)));
        await(() -> onEdt(() -> browser.shownEntry() != null && browser.shownEntry().name().equals(attachment)),
                "die Anlage wird gezeigt");
        SwingUtilities.invokeAndWait(() -> {
            assertThat(tabs.front().key).isEqualTo(partHref);
            tabs.front().pill.pin().doClick();
        });
        DeckContentTabs.Tab pinned = onEdt(tabs::front);

        // Die E-Mail in den wiederverwendbaren Reiter, dort „Exporte“; zurück und wieder hin: „Exporte“ bleibt.
        SwingUtilities.invokeAndWait(() -> {
            browser.tree().setSelectionPath(browser.pathOf(mailHref));
            DeckContentTabs.Tab mail = tabs.front();
            assertThat(mail.key).isEqualTo(mailHref);
            views.select(EakteBrowser.EXPORTS);
            tabs.bringToFront(pinned);
            assertThat(views.selected()).isEqualTo(EakteBrowser.PREVIEW);
            tabs.bringToFront(mail);
            assertThat(views.selected()).as("die Sicht des Reiters, auch „Exporte“").isEqualTo(EakteBrowser.EXPORTS);
            views.select(EakteBrowser.PREVIEW);
            // Die Mappe neu lesen: die E-Mail steht neu im Baum, ihre Anlagen noch nicht.
            browser.tree().setSelectionPath(browser.pathOf(mailHref).getParentPath());
        });
        SwingUtilities.invokeAndWait(browser::reload);
        await(() -> onEdt(() -> browser.entries().size() == 1 && browser.partsOf(mailHref).isEmpty()),
                "Mappe neu gelesen");
        SwingUtilities.invokeAndWait(() -> tabs.bringToFront(pinned));
        await(() -> onEdt(() -> browser.shownEntry() != null && browser.shownEntry().name().equals(attachment)),
                "der Reiter der Anlage zeigt wieder die Anlage");
        // Eine Anlage, die es nicht mehr gibt, und eine Adresse ohne Eintrag: Danach zählt ein eigener Klick wieder.
        // Ein anderer Reiter vorn, bevor die gesuchte Anlage gefunden ist: Die Suche gilt nicht mehr.
        SwingUtilities.invokeAndWait(() -> {
            tabs.openPinned(mailHref + EakteBrowser.PART + 7, "Noch eine Anlage");
            assertThat(browser.pendingTab()).isNotNull();
            tabs.bringToFront(pinned);
            assertThat(browser.pendingTab()).as("der Wechsel beendet die Suche").isNull();
            tabs.close(tabs.tabs().stream().filter(tab -> tab.key.endsWith(EakteBrowser.PART + 7)).findFirst()
                    .orElseThrow());
        });
        await(() -> onEdt(() -> browser.shownEntry() != null && browser.shownEntry().name().equals(attachment)),
                "die Anlage bleibt vorn");
        SwingUtilities.invokeAndWait(() -> tabs.openPinned(mailHref + EakteBrowser.PART + 9, "Verschwundene Anlage"));
        await(() -> onEdt(() -> browser.pendingTab() == null), "die fehlende Anlage gibt den Weg frei");
        SwingUtilities.invokeAndWait(() -> tabs.openPinned(mailHref + "-gibt-es-nicht", "Verschwunden"));
        await(() -> onEdt(() -> browser.pendingTab() == null), "der erfolglose Weg gibt ihn frei");
        SwingUtilities.invokeAndWait(() -> {
            browser.tree().setSelectionPath(browser.pathOf(mailHref).getParentPath());
            browser.tree().setSelectionPath(browser.pathOf(mailHref));
            assertThat(tabs.front().key).as("ein eigener Klick auf die E-Mail bekommt ihren Reiter").isEqualTo(mailHref);
        });
        SwingUtilities.invokeAndWait(() -> tabs.bringToFront(pinned));
        await(() -> onEdt(() -> browser.shownEntry() != null && browser.shownEntry().name().equals(attachment)),
                "wieder die Anlage");
        SwingUtilities.invokeAndWait(() -> {
            assertThat(tabs.front()).isSameAs(pinned);
            assertThat(tabs.tabs()).extracting(tab -> tab.key).doesNotHaveDuplicates();
            assertThat(tabs.tabs().stream().filter(tab -> mailHref.equals(tab.key)).count())
                    .as("die E-Mail auf dem Weg bekommt keinen weiteren Reiter").isLessThanOrEqualTo(1);
        });
    }

    /** Angelo 04.12.2026: Jeder Knoten hat seine eigene Seite; eine Mappe zeigt die leere, nie die alte Vorschau. */
    @Test
    void choosingAFolderShowsItsOwnEmptyPageInsteadOfThePreviousPreview() throws Exception {
        build(FakeEakteServer.PASSWORD);
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet");
        EakteBrowser browser = onEdt(() -> workspace.browser(workspace.selected()));
        await(() -> onEdt(() -> browser.entries().size() == 5), "Wurzel gelesen");
        String document = onEdt(() -> browser.entries().get(4).href());
        String folder = onEdt(() -> browser.entries().get(3).href());
        SwingUtilities.invokeAndWait(() -> browser.selectEntry(document));
        await(() -> onEdt(() -> browser.shownPreview() != null), "Vorschau des Dokuments");

        SwingUtilities.invokeAndWait(() -> browser.show(folder));
        assertThat(onEdt(browser::shownPreview)).as("Mappe gewählt: keine Vorschau mehr").isNull();
        assertThat(onEdt(browser::viewer)).isNull();
        assertThat(onEdt(browser::shownEditor)).isNull();

        // Zurück zum Dokument: seine Vorschau kommt wieder.
        SwingUtilities.invokeAndWait(browser::up);
        await(() -> onEdt(() -> browser.entries().size() == 5), "wieder an der Wurzel");
        SwingUtilities.invokeAndWait(() -> browser.selectEntry(document));
        await(() -> onEdt(() -> browser.shownPreview() != null), "Vorschau wieder da");
    }

    /**
     * Angelo 04.12.2026: Die KI sah weder Aktennummer noch Titel der Knoten. Auswahl und gezogener Anhang nennen Art,
     * Namen wie im Baum, die Mappen darüber und die Angaben des Servers.
     */
    @Test
    void theChatGetsKindNamesParentFoldersAndServerFactsOfTheChosenNode() throws Exception {
        build(FakeEakteServer.PASSWORD);
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet");
        EakteBrowser browser = onEdt(() -> workspace.browser(workspace.selected()));
        await(() -> onEdt(() -> browser.entries().size() == 5), "Wurzel gelesen");
        assertThat(onEdt(() -> browser.chatSelection(true))).isEqualTo(EakteBrowser.CHAT_ROOT);

        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(1).href()));
        await(() -> onEdt(() -> browser.entries().size() == 3), "Arbeitsvorrat");
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(0).href()));
        await(() -> onEdt(() -> browser.entries().size() == 1), "Vorgang 4711");
        String folder = onEdt(() -> browser.chatSelection(true));
        assertThat(folder).contains("Gewählt in der E-Akte: Mappe \u201EVorgang 4711\u201C",
                "Pfad: Arbeitsvorrat \u203A Vorgang 4711", "1. Mappe \u201EArbeitsvorrat\u201C",
                "Inhalt (1 Einträge, wie im Baum):",
                "- Dokument \u201EAnfrage Frachtraum #7 (Kopie).msg\u201C (Typ: Outlook-Nachricht");
        assertThat(onEdt(() -> browser.chatSelection(false))).doesNotContain("Inhalt");

        SwingUtilities.invokeAndWait(() -> browser.selectEntry(browser.entries().get(0).href()));
        String document = onEdt(() -> browser.chatSelection(true));
        assertThat(document).contains("Gewählt in der E-Akte: Dokument \u201EAnfrage Frachtraum #7 (Kopie).msg\u201C",
                EakteBrowser.CHAT_VERBATIM,
                "Pfad: Arbeitsvorrat \u203A Vorgang 4711 \u203A Anfrage Frachtraum #7 (Kopie).msg",
                "1. Mappe \u201EArbeitsvorrat\u201C", "2. Mappe \u201EVorgang 4711\u201C",
                "- Typ: Outlook-Nachricht", "- Objektadresse: " + FakeEakteServer.MESSAGE_ADDRESS, "- Geändert: ")
                .doesNotContain("ETag", "E-Akte (");

        // Derselbe Kopf steht vor dem Text eines in den Chat gezogenen Dokuments.
        var item = onEdt(() -> browser.chatItem(browser.tree().getSelectionPath()));
        assertThat(item.about()).isEqualTo(onEdt(() -> browser.chatSelection(false)));

        // Der Chat-Werkzeugsatz des Bereichs liest dieselbe Auswahl, auch außerhalb des EDT.
        var tools = new com.aresstack.spaceharvester.app.chat.EakteChatTools(
                contents -> browser.chatSelection(contents), null);
        assertThat(tools.run(new com.aresstack.spaceharvester.ai.AiChat.ToolCall("1",
                com.aresstack.spaceharvester.app.chat.EakteChatTools.SELECTION, "{}")))
                .contains("Pfad: Arbeitsvorrat \u203A Vorgang 4711 \u203A Anfrage Frachtraum #7 (Kopie).msg");
        assertThat(tools.viewContext()).contains("2. Mappe \u201EVorgang 4711\u201C");
    }

    @Test
    void failedDownloadLeavesNoPartialFile() throws Exception {
        build(FakeEakteServer.PASSWORD);
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet");
        EakteBrowser browser = onEdt(() -> workspace.browser(workspace.selected()));
        await(() -> onEdt(() -> browser.entries().size() == 5), "Wurzel gelesen");
        SwingUtilities.invokeAndWait(() -> browser.show(browser.entries().get(0).href()));
        await(() -> onEdt(() -> browser.entries().size() == 2), "Ablage");
        SwingUtilities.invokeAndWait(() -> {
            browser.entries().stream().filter(entry -> entry.name().equals("Defekt.txt")).findFirst()
                    .ifPresent(entry -> browser.selectEntry(entry.href()));
            browser.saveTarget = name -> java.util.Optional.of(downloads.resolve(name));
            browser.saveSelected();
        });
        await(() -> onEdt(() -> browser.status().tone() == StatusNote.Tone.ERROR), "Serverfehler gemeldet");
        assertThat(onEdt(() -> browser.status().text())).contains("Serverfehler");
        try (var files = Files.list(downloads)) {
            assertThat(files).as("weder Datei noch Teildatei").isEmpty();
        }
    }

    /** Angelo: genau ein Feld „E-Akte-Adresse“; WebDAV und Anmeldedienste bestimmt der Adapter fest. */
    @Test
    void onlyTheStartUrlIsNeededTheRestIsFilledIn() throws Exception {
        build(FakeEakteServer.PASSWORD);
        SwingUtilities.invokeAndWait(() -> {
            EakteConnectForm form = workspace.form();
            assertThat(form.start.getText()).as("keine vorbelegte Adresse").isEmpty();
            form.entries(List.of(ENTRY));
            form.entry.setSelectedItem(ENTRY);
            form.start.setText(fake.webdav().resolve("/").toString());
            form.submit();
        });
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet nur mit Start-URL");
        assertThat(fake.passwordPosts()).isEqualTo(1);
    }

    /** Angelo: die E-Akte-Adresse kommt aus dem URL-Feld des KeePass-Eintrags, wenn sie dort steht. */
    @Test
    void takesTheAddressFromTheKeePassEntry() throws Exception {
        fake = new FakeEakteServer();
        keePassUrl = fake.webdav().resolve("/").toString(); // nur die Basisadresse, wie in KeePass
        EakteSessions sessions = new EakteSessions(
                new HttpEakteServer(HttpClientFactory.direct(), Duration.ofSeconds(10), null), background);
        SwingUtilities.invokeAndWait(() -> {
            workspace = new EakteWorkspace(sessions, accounts(FakeEakteServer.PASSWORD));
            EakteConnectForm form = workspace.form();
            form.entries(List.of(ENTRY));
            form.entry.setSelectedItem(ENTRY);
            assertThat(form.start.getText()).isEmpty();
            assertThat(form.start.getToolTipText()).contains("Domain", "Subdomains", "/fsc/webdav", "optional");
            form.submit();
        });
        await(() -> onEdt(() -> workspace.selected() != null
                && workspace.selected().state() == EakteState.CONNECTED), "angemeldet mit der URL aus KeePass");
        assertThat(fake.passwordPosts()).isEqualTo(1);
        String remembered = AppState.shared().get(EakteConnectForm.START_KEY);
        assertThat(remembered == null || remembered.isEmpty()).as("nichts Eingetipptes gemerkt").isTrue();
    }

    @Test
    void refusedLoginLocksTheEntryAndNoAutomaticAttemptFollows() throws Exception {
        build("falsch");
        fillForm();
        SwingUtilities.invokeAndWait(() -> workspace.form().submit());
        await(() -> !DeckLogin.guard().mayTry(ENTRY), "Eintrag gesperrt");
        assertThat(fake.passwordPosts()).isEqualTo(1);
        SwingUtilities.invokeAndWait(() -> workspace.connect());
        assertThat(onEdt(() -> workspace.form().problemText())).contains("fehlgeschlagen");
        Thread.sleep(300);
        assertThat(fake.passwordPosts()).as("kein zweiter Versuch").isEqualTo(1);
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

    private static <T> List<T> components(java.awt.Container root, Class<T> type) {
        List<T> found = new java.util.ArrayList<>();
        for (java.awt.Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                found.add(type.cast(child));
            }
            if (child instanceof java.awt.Container container) {
                found.addAll(components(container, type));
            }
        }
        return found;
    }
}
