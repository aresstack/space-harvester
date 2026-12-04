package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.DeckChatTools;
import com.aresstack.spaceharvester.app.chat.SqlLabChatTools;
import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.content.ChatPanel;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabState;
import com.aresstack.spaceharvester.deck.sqllab.superset.FakeSupersetServer;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetLogin;
import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetSqlLabServer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.swing.AbstractButton;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Der Chat im Bereich SQL Lab, so wie das Command Deck ihn anschließt: Er erkundet die gewählte Verbindung und
 * schreibt in ihren Editor, und nichts davon führt etwas aus. Gegen den nachgestellten Superset-Server.
 */
class SqlLabChatScopeTest {

    private static final List<String> KEYS = List.of(SqlLabConnectForm.SERVER_KEY, SqlLabConnectForm.LOGIN_KEY,
            SqlLabConnectForm.USE_PROXY_KEY, SqlLabEditorPane.DATABASE_KEY, SqlLabEditorPane.ROW_LIMIT_KEY);

    private FakeSupersetServer fake;
    private CommandDeck deck;
    private int calls;

    @BeforeEach
    void build() throws Exception {
        KEYS.forEach(key -> AppState.shared().put(key, (String) null));
        fake = new FakeSupersetServer();
        SwingUtilities.invokeAndWait(() -> {
            deck = new CommandDeck();
            deck.sqlLab(new SupersetSqlLabServer(HttpClientFactory.direct(), () -> Duration.ofSeconds(10),
                    List.of(SupersetLogin.none())));
            deck.show(DeckArea.SQLLAB);
        });
    }

    @AfterEach
    void shutdown() throws Exception {
        SwingUtilities.invokeAndWait(deck::shutdown);
        fake.close();
        KEYS.forEach(key -> AppState.shared().put(key, (String) null));
    }

    private SqlLabView connect() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            deck.sqlLab().form().address.setText(fake.address().toString());
            deck.sqlLab().form().submit();
        });
        await(() -> onEdt(() -> deck.sqlLab().selected() != null
                && deck.sqlLab().selected().state() == SqlLabState.CONNECTED), "verbunden");
        SqlLabView view = onEdt(() -> deck.sqlLab().view(deck.sqlLab().selected()));
        await(() -> onEdt(() -> view.editor().database.getItemCount() == 2), "Datenbanken im Editor");
        return view;
    }

    private String run(ChatPanel.ToolScope scope, String tool, String arguments) {
        return scope.tools().run(new AiChat.ToolCall(String.valueOf(++calls), tool, arguments));
    }

    @Test
    void sqlLabIsAnAreaOfTheDeckWithItsOwnTileAndHint() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertThat(java.util.Arrays.stream(deck.navigation().getComponents())
                    .map(c -> ((AbstractButton) c).getAccessibleContext().getAccessibleName()).toList())
                    .endsWith("E-Akte", "SQL Lab", "OpenMetadata");
            assertThat(deck.area()).isEqualTo(DeckArea.SQLLAB);
            assertThat(deck.sqlLab().homeLines()).containsExactly("nicht verbunden");
            assertThat(CommandDeck.chatHints(DeckArea.SQLLAB).hint()).contains("ausführen kannst nur du");
            assertThat(deck.keepOnLeave(DeckArea.SQLLAB)).isTrue();
        });
        assertThat(fake.requests()).as("Zeigen allein verbindet nicht ohne gemerkte Adresse").isEmpty();
    }

    @Test
    void theChatExploresTheShownConnectionAndWritesItsDraftButExecutesNothing() throws Exception {
        SqlLabView view = connect();
        ChatPanel.ToolScope scope = onEdt(() -> deck.chatScope());

        assertThat(scope.area()).startsWith("Command Deck › SQL Lab (Verbindung ");
        assertThat(scope.system()).contains("Du kannst kein SQL ausführen", SqlLabChatTools.DRAFT_WRITE);
        assertThat(scope.tools().definitions()).extracting(AiChat.Tool::name).containsExactly(DeckChatTools.VIEW,
                DeckChatTools.TEXT, SqlLabChatTools.DATABASES, SqlLabChatTools.SCHEMAS, SqlLabChatTools.TABLES,
                SqlLabChatTools.TABLE, SqlLabChatTools.DATASETS, SqlLabChatTools.DATASET, SqlLabChatTools.DRAFT_READ,
                SqlLabChatTools.DRAFT_WRITE, SqlLabChatTools.DRAFT_CREATE, SqlLabChatTools.RESULT);

        // Wie im Chat: Die Werkzeuge laufen auf einem eigenen Thread, nie auf dem EDT.
        String databases = run(scope, SqlLabChatTools.DATABASES, "{}");
        String table = run(scope, SqlLabChatTools.TABLE,
                "{\"datenbank\":\"Lagerverwaltung\",\"schema\":\"lager\",\"tabelle\":\"artikel\"}");
        String written = run(scope, SqlLabChatTools.DRAFT_WRITE,
                "{\"sql\":\"SELECT nr, bezeichnung FROM lager.artikel\"}");
        String created = run(scope, SqlLabChatTools.DRAFT_CREATE, "{\"titel\":\"Preise\",\"sql\":\"SELECT 1\"}");
        String result = run(scope, SqlLabChatTools.RESULT, "{}");

        assertThat(databases).contains(FakeSupersetServer.WAREHOUSE_NAME, FakeSupersetServer.FLEET_NAME);
        assertThat(table).contains("bezeichnung · VARCHAR(120)");
        assertThat(written).contains("geschrieben", SqlLabChatTools.NOT_EXECUTED);
        assertThat(created).contains("„Preise“", SqlLabChatTools.NOT_EXECUTED);
        assertThat(result).isEqualTo(SqlLabChatTools.NO_RESULT);
        assertThat(onEdt(() -> view.editor().titles())).containsExactly("Entwurf 1", "Preise");
        assertThat(onEdt(() -> view.editor().current().orElseThrow().sql())).isEqualTo("SELECT 1");
        assertThat(fake.executions()).as("der Chat führt nie aus").isZero();
        assertThat(fake.nonMetadataRequests()).isEmpty();
        assertThat(onEdt(() -> deck.sqlLab().selected().lastRun())).isEmpty();
    }

    @Test
    void afterTheUserRanTheDraftTheChatReadsThatResult() throws Exception {
        SqlLabView view = connect();
        ChatPanel.ToolScope scope = onEdt(() -> deck.chatScope());
        SwingUtilities.invokeAndWait(() -> {
            for (int i = 0; i < view.editor().database.getItemCount(); i++) {
                if (view.editor().database.getItemAt(i).name().equals(FakeSupersetServer.WAREHOUSE_NAME)) {
                    view.editor().database.setSelectedIndex(i);
                }
            }
        });
        run(scope, SqlLabChatTools.DRAFT_WRITE, "{\"sql\":\"SELECT 42 AS antwort\"}");
        assertThat(fake.executions()).isZero();

        TestInput.click(view.runButton());
        await(() -> onEdt(() -> SqlLabResultView.isTable(view.result().shownCard())), "Ergebnis des Nutzers");

        assertThat(fake.executions()).isEqualTo(1);
        assertThat(run(scope, SqlLabChatTools.RESULT, "{}")).contains("SELECT 42 AS antwort", "1 Zeile", "antwort",
                "42");
        assertThat(fake.executions()).as("Lesen des Ergebnisses führt nicht neu aus").isEqualTo(1);
    }

    @Test
    void theToolsOfAScopeStopWhenAnotherAreaOrConnectionIsShown() throws Exception {
        connect();
        ChatPanel.ToolScope scope = onEdt(() -> deck.chatScope());

        SwingUtilities.invokeAndWait(() -> deck.sqlLab().select(null));
        assertThat(run(scope, SqlLabChatTools.DRAFT_WRITE, "{\"sql\":\"SELECT 1\"}"))
                .isEqualTo(SqlLabChatTools.SWITCHED);

        SwingUtilities.invokeAndWait(() -> deck.show(DeckArea.HOME));
        assertThat(run(scope, SqlLabChatTools.DATABASES, "{}")).contains("anderen Bereich gewählt");
        assertThat(fake.executions()).isZero();
    }

    @Test
    void withoutAConnectionTheToolsSaySo() throws Exception {
        ChatPanel.ToolScope scope = onEdt(() -> deck.chatScope());

        assertThat(scope.area()).isEqualTo("Command Deck › SQL Lab");
        assertThat(run(scope, SqlLabChatTools.DATABASES, "{}")).isEqualTo(SqlLabChatTools.NO_SESSION);
        assertThat(run(scope, SqlLabChatTools.DRAFT_WRITE, "{\"sql\":\"SELECT 1\"}"))
                .isEqualTo(SqlLabChatTools.NO_EDITOR);
        assertThat(fake.requests()).isEmpty();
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
