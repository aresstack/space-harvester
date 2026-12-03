package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.deck.betaview.BetaViewProfile;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSession;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSessions;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.DocumentTab;
import com.aresstack.spaceharvester.deck.betaview.http.FakeBetaViewServer;
import com.aresstack.spaceharvester.deck.betaview.http.HttpBetaViewServer;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Die BetaView-Werkzeuge des Chats gegen die Attrappe: Texte für das Modell, Häkchen, Aufräumen am Ende der Frage. */
class BetaViewChatToolsTest {

    private static final long WAIT_SECONDS = 20;
    private static final String DAY = "\"zeitraum\":\"datum\",\"von\":\"01.12.2026\",\"bis\":\"01.12.2026\"";

    private FakeBetaViewServer fake;
    private ExecutorService background;
    private BetaViewSession session;
    private final AtomicBoolean allowed = new AtomicBoolean(true);
    private BetaViewChatTools tools;
    private int calls;

    @BeforeEach
    void connect() throws Exception {
        fake = new FakeBetaViewServer(FakeBetaViewServer.archive());
        background = Executors.newVirtualThreadPerTaskExecutor();
        session = new BetaViewSessions(new HttpBetaViewServer(HttpClientFactory.direct(),
                Duration.ofSeconds(WAIT_SECONDS)), background)
                .open(new BetaViewProfile(fake.address(), FakeBetaViewServer.USER),
                        FakeBetaViewServer.PASSWORD.toCharArray());
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (session.state() == ConnectionState.CONNECTING && System.nanoTime() < until) {
            Thread.onSpinWait();
        }
        assertThat(session.state()).isEqualTo(ConnectionState.CONNECTED);
        tools = new BetaViewChatTools(session, () -> session, allowed::get, FakeBetaViewServer.FAVORITE, "de",
                "Favorit " + FakeBetaViewServer.FAVORITE);
    }

    @AfterEach
    void stop() {
        background.close();
        fake.close();
    }

    private String run(String tool, String arguments) {
        return tools.run(new AiChat.ToolCall(String.valueOf(++calls), tool, arguments));
    }

    private List<String> tabs() throws Exception {
        return session.openTabs().get(WAIT_SECONDS, TimeUnit.SECONDS).stream().map(DocumentTab::title).toList();
    }

    @Test
    void theOverviewNamesFieldsPeriodsAndLimits() {
        String overview = run(BetaViewChatTools.OVERVIEW, "{}");
        assertThat(overview).contains("Gespeicherte Suchen (0)", "form (FORM)", "jobname (JOBNAME)", "empfaenger",
                "Zeiträume", "Bekannte Grenzen", "Favorit " + FakeBetaViewServer.FAVORITE);
    }

    @Test
    void aSearchShowsTheFilterTheRowsReadAndTheHitIds() {
        String found = run(BetaViewChatTools.SEARCH, "{" + DAY + ",\"empfaenger\":\"CONTROL*\",\"zeilen\":true}");
        assertThat(found).contains("Suche S1", "Zeitraum 01.12.2026 bis 01.12.2026", "Empfänger CONTROL*",
                "Gelesen: 1 Zeile", "keinen Hinweis auf weitere Treffer", "S1-1 | 01.12.2026 22:15 | Statistik Tageslauf");
        assertThat(found).doesNotContain("open.action", "index=");
    }

    @Test
    void hintsOfFurtherHitsMakeTheOutputSayItMayBeIncomplete() {
        fake.pageLimit(5);
        String found = run(BetaViewChatTools.SEARCH, "{\"zeilen\":true}");
        assertThat(found).contains("Gelesen: 5 Zeilen", "Treffer 1 - 5 von 12", "kann unvollständig sein",
                "Blättern gibt es nicht");
    }

    @Test
    void aSearchIsCondensedPerListTypeByDefault() {
        String found = run(BetaViewChatTools.SEARCH, "{}");
        assertThat(found).contains("Suche S1", "12 Treffer gelesen", "zu 4 Gruppen", "Buchungsjournal",
                "3 Listen", "01.12.2026 05:10 bis 03.12.2026 05:10", "Empfänger: FACHBEREICH ZAHLUNG", "Beispiel: S1-");
        assertThat(found).doesNotContain("Gelesen:", "open.action");
    }

    @Test
    void groupingGivesOneExamplePerListType() {
        run(BetaViewChatTools.SEARCH, "{}");
        String groups = run(BetaViewChatTools.GROUP, "{\"suche\":\"S1\",\"spalten\":[\"Report\"]}");
        assertThat(groups).contains("verdichtet nach Report zu 4 Gruppen", "BUJ · 3 Listen",
                "Empfänger: FACHBEREICH ZAHLUNG", "Beispiel: S1-");
    }

    @Test
    void aListPageComesWholeWithItsPropertiesAndTheOwnTabIsClosedAtTheEnd() throws Exception {
        run(BetaViewChatTools.SEARCH, "{" + DAY + "}");
        String page = run(BetaViewChatTools.READ, "{\"treffer\":\"S1-2\"}");
        assertThat(page).contains("Liste S1-2 „Mahnliste Stufe 1“ · Seite 1 von 2", "Eigenschaften:",
                "Jobname: MAHN01", "OFFENE POSTEN");
        assertThat(run(BetaViewChatTools.READ, "{\"treffer\":\"S1-2\",\"seite\":2}"))
                .contains("EMPFAENGER FORDERUNGSMANAGEMENT").doesNotContain("Eigenschaften:");
        assertThat(run(BetaViewChatTools.FIND, "{\"treffer\":\"S1-2\",\"begriff\":\"Mahnungen\"}"))
                .contains("MAHNUNGEN ERZEUGT");
        assertThat(tabs()).containsExactly("Mahnliste Stufe 1");

        tools.questionEnded();
        assertThat(tabs()).isEmpty();
    }

    @Test
    void withoutTheTickEveryCallIsRefused() {
        allowed.set(false);
        assertThat(run(BetaViewChatTools.SEARCH, "{}")).isEqualTo(BetaViewChatTools.NOT_ALLOWED);
        assertThat(fake.requests()).noneMatch(request -> request.endsWith("result.action"));
    }

    @Test
    void describeNamesTheConcreteActivity() {
        run(BetaViewChatTools.SEARCH, "{" + DAY + "}");
        assertThat(tools.describe(new AiChat.ToolCall("x", BetaViewChatTools.READ, "{\"treffer\":\"S1-2\"}")))
                .isEqualTo("BetaView: liest S1-2 „Mahnliste Stufe 1“, Seite 1");
        assertThat(tools.describe(new AiChat.ToolCall("y", BetaViewChatTools.SEARCH, "{\"report\":\"MAH\"}")))
                .isEqualTo("BetaView: sucht Listen (MAH)");
    }
}
