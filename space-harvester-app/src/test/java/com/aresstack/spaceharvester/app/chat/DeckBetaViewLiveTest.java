package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.ui.AppContext;
import com.aresstack.spaceharvester.deck.betaview.BetaViewProfile;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSession;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSessions;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.http.FakeBetaViewServer;
import com.aresstack.spaceharvester.deck.betaview.http.HttpBetaViewServer;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Echttest des Chats im Command Deck › BetaView (ADR 0054, Schritt 2) gegen einen Ollama-Server (Streaming) mit dem
 * erfundenen Archiv der Attrappe: Die Frage nach den Listentypen eines Tages und ihren Empfängern soll über die
 * Werkzeuge beantwortet werden (Überblick, Suche, Gruppieren). Läuft nur mit
 * {@code -PchatLiveOllama=http://localhost:11434} [{@code -PchatLiveModel=gemma4:12b}]; in der CI übersprungen.
 * Schlägt er fehl, werden die Werkzeugtexte verbessert, nicht der Test.
 */
@EnabledIfSystemProperty(named = "chat.live.ollama", matches = "https?://.+")
class DeckBetaViewLiveTest {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    private static final long WAIT_SECONDS = 30;

    @TempDir
    Path home;

    private AppContext context;
    private FakeBetaViewServer fake;
    private ExecutorService background;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
        if (background != null) {
            background.close();
        }
        if (fake != null) {
            fake.close();
        }
    }

    @Test
    void aRealModelFindsTheListTypesOfADayAndTheirRecipients() throws Exception {
        String model = System.getProperty("chat.live.model", "gemma4:12b");
        context = TerminalMaskFixture.runtime(home, """
                  ai:
                    provider: ollama
                    base-url: %s
                    chat-model: %s
                """.formatted(System.getProperty("chat.live.ollama"), model));
        Workspace workspace = TerminalMaskFixture.workspace(context);
        fake = new FakeBetaViewServer(FakeBetaViewServer.archive());
        background = Executors.newVirtualThreadPerTaskExecutor();
        BetaViewSession session = new BetaViewSessions(new HttpBetaViewServer(HttpClientFactory.direct(),
                Duration.ofSeconds(WAIT_SECONDS)), background)
                .open(new BetaViewProfile(fake.address(), FakeBetaViewServer.USER),
                        FakeBetaViewServer.PASSWORD.toCharArray());
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (session.state() == ConnectionState.CONNECTING && System.nanoTime() < until) {
            Thread.onSpinWait();
        }
        assertThat(session.state()).isEqualTo(ConnectionState.CONNECTED);

        BetaViewChatTools betaView = new BetaViewChatTools(session, () -> session, () -> true,
                FakeBetaViewServer.FAVORITE, "de", "Favorit " + FakeBetaViewServer.FAVORITE + ", Sprache de");
        DeckChatTools tools = new DeckChatTools(() -> null, () -> true, betaView);
        String area = "Command Deck › BetaView";
        String system = DeckChatTools.systemMessage(area, "Dort sucht er Belege und Listen auf einem "
                + "BetaView-Dokumentserver. BetaView archiviert die Listen des Mainframes, die an Empfänger in den "
                + "Fachbereichen gingen.", BetaViewChatTools.rules(), "Suchmaske, keine Trefferliste offen.");

        TerminalMaskFixture.Recording port = new TerminalMaskFixture.Recording(workspace.aiChat());
        TerminalMaskFixture.Events events = new TerminalMaskFixture.Events();
        new ChatTurn(workspace, port, model, null, List.of(), "Welche Listentypen sind am 02.12.2026 entstanden, "
                + "und wer hat sie jeweils bekommen?", null, area, events, Runnable::run).withToolset(tools, system)
                .start();
        boolean finished = events.done.await(10, TimeUnit.MINUTES);

        System.out.println("[live] Modell " + model + ", Anfragen " + port.requests.size() + ", Werkzeuge "
                + events.using);
        System.out.println("[live] Antwort: " + events.completed + (events.failed == null ? ""
                : " / Fehler: " + events.failed));
        assertThat(finished).isTrue();
        assertThat(events.failed).isNull();
        assertThat(String.join("\n", events.using)).contains("BetaView: sucht Listen");
        String answer = events.completed.toUpperCase(Locale.ROOT);
        assertThat(answer).contains("CONTROLLING", "FORDERUNGSMANAGEMENT", "FACHBEREICH ZAHLUNG",
                "RECHENZENTRUM BETRIEB");
        assertThat(answer).contains("MAHNLISTE", "BUCHUNGSJOURNAL");
        // Am Ende der Frage bleibt kein Reiter des Chats beim Server stehen (das Schließen läuft in der Warteschlange).
        assertThat(session.openTabs().get(WAIT_SECONDS, TimeUnit.SECONDS)).isEmpty();
    }
}
