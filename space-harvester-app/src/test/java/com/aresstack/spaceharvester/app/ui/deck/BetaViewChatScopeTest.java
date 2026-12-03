package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.chat.BetaViewChatTools;
import com.aresstack.spaceharvester.app.ui.content.ChatPanel;
import com.aresstack.spaceharvester.app.ui.deck.betaview.BetaViewChatPermission;
import com.aresstack.spaceharvester.app.ui.deck.betaview.BetaViewTestLogin;
import com.aresstack.spaceharvester.deck.betaview.BetaViewProfile;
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
 * Der Chat im Bereich BetaView, so wie das Command Deck ihn anschließt (ADR 0054, Entscheidung 5): Ohne Häkchen der
 * Verbindung bekommt er keine BetaView-Werkzeuge, mit Häkchen alle fünf, und das Häkchen gilt bei jedem Aufruf.
 */
class BetaViewChatScopeTest {

    private static final List<String> TOOLS = List.of(BetaViewChatTools.OVERVIEW, BetaViewChatTools.SEARCH,
            BetaViewChatTools.GROUP, BetaViewChatTools.READ, BetaViewChatTools.FIND);

    private FakeBetaViewServer fake;
    private CommandDeck deck;
    private BetaViewProfile profile;
    private int calls;

    @BeforeEach
    void build() throws Exception {
        fake = new FakeBetaViewServer(FakeBetaViewServer.archive());
        profile = new BetaViewProfile(fake.address(), FakeBetaViewServer.USER);
        BetaViewTestLogin.forget(profile);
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
        BetaViewTestLogin.forget(profile);
        fake.close();
    }

    private List<String> toolNames(ChatPanel.ToolScope scope) {
        return scope.tools().definitions().stream().map(AiChat.Tool::name).toList();
    }

    private String run(ChatPanel.ToolScope scope, String tool, String arguments) {
        return scope.tools().run(new AiChat.ToolCall(String.valueOf(++calls), tool, arguments));
    }

    @Test
    void withoutTheTickTheChatGetsNoBetaViewTools() throws Exception {
        assertThat(onEdt(() -> BetaViewTestLogin.chatAllowed(deck.betaView()).isSelected()))
                .as("Standard aus").isFalse();
        ChatPanel.ToolScope scope = onEdt(deck::chatScope);
        assertThat(toolNames(scope)).doesNotContainAnyElementsOf(TOOLS);
    }

    @Test
    void withTheTickTheChatSearchesAndTheTickIsCheckedOnEveryCall() throws Exception {
        SwingUtilities.invokeAndWait(() -> BetaViewTestLogin.chatAllowed(deck.betaView()).doClick());
        assertThat(BetaViewChatPermission.allowed(profile)).isTrue();
        assertThat(BetaViewChatPermission.allowed(new BetaViewProfile(fake.address(), "anderer")))
                .as("je Verbindung").isFalse();

        ChatPanel.ToolScope scope = onEdt(deck::chatScope);
        assertThat(toolNames(scope)).containsAll(TOOLS);
        assertThat(scope.system()).contains(BetaViewChatTools.OVERVIEW);
        String found = run(scope, BetaViewChatTools.SEARCH, "{\"favorit\":\"" + FakeBetaViewServer.FAVORITE
                + "\",\"zeitraum\":\"datum\",\"von\":\"02.12.2026\",\"bis\":\"02.12.2026\"}");
        assertThat(found).contains("Suche S1", "4 Treffer gelesen", "zu 4 Gruppen", "Beispiel: S1-4");

        SwingUtilities.invokeAndWait(() -> BetaViewTestLogin.chatAllowed(deck.betaView()).doClick());
        assertThat(run(scope, BetaViewChatTools.READ, "{\"treffer\":\"S1-1\"}"))
                .contains("nicht erlaubt");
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
