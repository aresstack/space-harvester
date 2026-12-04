package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.BetaViewChatTools;
import com.aresstack.spaceharvester.app.ui.content.ChatPanel;
import com.aresstack.spaceharvester.app.ui.deck.betaview.BetaViewTestLogin;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.http.FakeBetaViewServer;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Der Chat im Bereich BetaView, so wie das Command Deck ihn anschließt (ADR 0054): wie bei FTP, JES und NDV bekommt er
 * mit angemeldeter Sitzung die lesenden Werkzeuge, ohne Häkchen.
 */
class BetaViewChatScopeTest {

    private static final List<String> TOOLS = List.of(BetaViewChatTools.OVERVIEW, BetaViewChatTools.SEARCH,
BetaViewChatTools.READ, BetaViewChatTools.FIND);

    private FakeBetaViewServer fake;
    private CommandDeck deck;
    private int calls;

    @BeforeEach
    void build() throws Exception {
        fake = new FakeBetaViewServer(FakeBetaViewServer.manyTypes(java.time.LocalDate.of(2026, 12, 3)));
        SwingUtilities.invokeAndWait(() -> {
            deck = new CommandDeck();
            deck.show(DeckArea.BETAVIEW);
            BetaViewTestLogin.login(deck.betaView(), fake.address(), FakeBetaViewServer.USER,
                    FakeBetaViewServer.PASSWORD);
        });
        await(() -> onEdt(() -> deck.betaView().selected() != null
                && deck.betaView().selected().state() == ConnectionState.CONNECTED), "angemeldet");
    }

    @AfterEach
    void shutdown() throws Exception {
        SwingUtilities.invokeAndWait(deck::shutdown);
        fake.close();
    }

    private List<String> toolNames(ChatPanel.ToolScope scope) {
        return scope.tools().definitions().stream().map(AiChat.Tool::name).toList();
    }

    private String run(ChatPanel.ToolScope scope, String tool, String arguments) {
        return scope.tools().run(new AiChat.ToolCall(String.valueOf(++calls), tool, arguments));
    }

    @Test
    void withAConnectedSessionTheChatSearchesAndReads() throws Exception {
        ChatPanel.ToolScope scope = onEdt(deck::chatScope);
        assertThat(toolNames(scope)).containsAll(TOOLS);
        assertThat(scope.area()).startsWith("Command Deck › BetaView (");
        assertThat(scope.system()).contains(BetaViewChatTools.OVERVIEW, "Form + Extension + Report")
                .as("das ausführliche Vorgehen steht im Überblick, nicht bei jeder Frage").doesNotContain("Listentypen finden (Stufe 1)");
        String found = run(scope, BetaViewChatTools.SEARCH, "{\"favorit\":\"" + FakeBetaViewServer.FAVORITE
                + "\",\"zeitraum\":\"datum\",\"von\":\"02.12.2026\",\"bis\":\"02.12.2026\"}");
        assertThat(found).contains("Suche S1", "Gelesen: 29 Zeilen", "Gruppen über Form, Extension, Report (der Listentyp", "7 Gruppen", "Beispiel: S1-");
        assertThat(run(scope, BetaViewChatTools.READ, "{\"treffer\":\"S1-1\"}")).contains("Seite 1 von 2");
        scope.tools().questionEnded();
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
