package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import com.aresstack.spaceharvester.deck.ftp.ConnectionState;
import com.aresstack.spaceharvester.deck.ftp.FakeMvsFtpHost;
import com.aresstack.spaceharvester.deck.ftp.FtpSession;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Der FTP-Baum auf MVS (Angelo 02.12.2026): der Server als Wurzel, darunter die gemerkten HLQs, gefunden über Eingabe
 * oder Muster wie {@code K*}; angeheftete HLQs stehen oben, „Nur angeheftete HLQs“ blendet die übrigen aus.
 */
class FtpHlqTreeTest {

    private CommandDeck deck;
    private String favoritesKey;

    @AfterEach
    void shutdown() {
        if (deck != null) {
            deck.shutdown();
        }
        AppState.shared().put(FtpConnectForm.CONFIGURED_KEY, (String) null);
        AppState.shared().put(FtpDatasetsView.ONLY_PINNED_KEY, false);
        if (favoritesKey != null) {
            AppState.shared().put(favoritesKey, (String) null);
        }
    }

    @Test
    void theServerIsTheRootAndPatternsFindFurtherHighLevelQualifiers() throws Exception {
        try (FakeMvsFtpHost host = FakeMvsFtpHost.sample()) {
            host.dataset("KAI.DATA.TEXT", "Hallo");
            host.member("KOMET.JCL", "FLUG", "//FLUG     JOB (ACCT),'FLUG',CLASS=A\n");
            host.dataset("ORBIT.LOG", "Eintrag");
            ServerAccounts accounts = FtpWorkspaceTest.keePass(host);
            List<ServerAccount> entries = accounts.accounts();
            SwingUtilities.invokeAndWait(() -> {
                deck = new CommandDeck(accounts);
                deck.show(DeckArea.FTP);
                deck.ftp().toggle().select(FtpSessionView.DATASETS);
                FtpConnectForm form = deck.ftp().form();
                form.show(entries);
                form.server.setSelectedIndex(1);
                form.port.setText(String.valueOf(host.port()));
                form.timeout.setText("10");
                form.submit();
            });
            FtpSession session = deck.ftpSessions().all().get(0);
            favoritesKey = FtpDatasetsView.FAVORITES_KEY + session.profile().host();
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            waitFor(() -> session.state() == ConnectionState.CONNECTED, until);
            FtpDatasetsView datasets = onEdt(() -> deck.ftp().view(session).datasets());
            waitFor(() -> onEdt(() -> datasets.current().equals("'KKR'")), until);

            // Wurzel = Server, darunter der HLQ des Benutzers.
            assertThat(onEdt(() -> datasets.navigation().serverNode().getUserObject().toString()))
                    .isEqualTo(host.host() + ":" + host.port());
            assertThat(onEdt(datasets::shownHlqs)).containsExactly("KKR");

            // Muster K* findet KAI und KOMET dazu, ORBIT nicht; gemerkt und alphabetisch.
            SwingUtilities.invokeAndWait(() -> datasets.searchHlqs("K*"));
            waitFor(() -> onEdt(() -> datasets.shownHlqs().size() == 3), until);
            assertThat(onEdt(datasets::shownHlqs)).containsExactly("KAI", "KKR", "KOMET");
            assertThat(onEdt(datasets::knownHlqs)).doesNotContain("ORBIT");

            // Angeheftete zuerst, dann die übrigen alphabetisch.
            SwingUtilities.invokeAndWait(() -> datasets.pinHlq("KOMET", true));
            assertThat(onEdt(datasets::shownHlqs)).containsExactly("KOMET", "KAI", "KKR");

            // Kontextmenü eines HLQ: Anheften bzw. Abheften.
            assertThat(onEdt(() -> pinItem(datasets, "KAI"))).isEqualTo("Anheften");
            assertThat(onEdt(() -> pinItem(datasets, "KOMET"))).isEqualTo("Abheften");

            // Nur angeheftete: KAI verschwindet, KKR bleibt als gezeigter HLQ stehen.
            SwingUtilities.invokeAndWait(datasets::toggleOnlyPinned);
            assertThat(onEdt(datasets::onlyPinned)).isTrue();
            assertThat(AppState.shared().getBoolean(FtpDatasetsView.ONLY_PINNED_KEY, false)).isTrue();
            assertThat(onEdt(datasets::shownHlqs)).containsExactly("KOMET", "KKR");

            // Ein Favorit heftet seinen HLQ an.
            SwingUtilities.invokeAndWait(() -> datasets.toggleFavorite("'KAI.DATA.TEXT'"));
            assertThat(onEdt(datasets::pinnedHlqs)).contains("KAI", "KOMET");
            assertThat(onEdt(datasets::shownHlqs)).containsExactly("KAI", "KOMET", "KKR");

            // Nichts gefunden steht in der Statuszeile, der Baum bleibt.
            SwingUtilities.invokeAndWait(() -> datasets.searchHlqs("Q*"));
            waitFor(() -> onEdt(() -> datasets.status().contains("Keine HLQs zu Q*")), until);
            assertThat(onEdt(datasets::shownHlqs)).containsExactly("KAI", "KOMET", "KKR");
        }
    }

    private static String pinItem(FtpDatasetsView datasets, String hlq) {
        var node = datasets.navigation().pathFor("'" + hlq + "'");
        datasets.navigation().setSelectionPath(node);
        JPopupMenu menu = datasets.contextMenu();
        for (var component : menu.getComponents()) {
            if (component instanceof JMenuItem item
                    && (item.getText().equals("Anheften") || item.getText().equals("Abheften"))) {
                return item.getText();
            }
        }
        return null;
    }

    private static <T> T onEdt(Callable<T> work) throws Exception {
        Object[] result = new Object[1];
        Exception[] error = new Exception[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                result[0] = work.call();
            } catch (Exception e) {
                error[0] = e;
            }
        });
        if (error[0] != null) {
            throw error[0];
        }
        @SuppressWarnings("unchecked")
        T typed = (T) result[0];
        return typed;
    }

    @FunctionalInterface
    private interface Check {
        boolean ok() throws Exception;
    }

    private static void waitFor(Check condition, long until) throws Exception {
        while (!condition.ok()) {
            if (System.nanoTime() > until) {
                throw new AssertionError("Zeit abgelaufen");
            }
            Thread.sleep(30);
        }
    }
}
