package com.aresstack.spaceharvester.deck.betaview.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.betaview.BetaViewProfile;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSession;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSessions;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.HitGoneException;
import com.aresstack.spaceharvester.deck.betaview.Hits;
import com.aresstack.spaceharvester.deck.betaview.NameAndDescription;
import com.aresstack.spaceharvester.deck.betaview.OpenedDocument;
import com.aresstack.spaceharvester.deck.betaview.ResultTable;
import com.aresstack.spaceharvester.deck.betaview.SavedSearch;
import com.aresstack.spaceharvester.deck.betaview.SearchFilter;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Der Schutz der Treffernummern in der Sitzung (ADR 0054, Schritt 1) gegen die Attrappe mit mehreren Listentypen über
 * mehrere Tage: Wer in derselben Anmeldung zwischendurch sucht, verschiebt die Nummern beim Server; geöffnet wird
 * trotzdem das Dokument des gewählten Treffers.
 */
class BetaViewSessionHitsTest {

    private static final long WAIT_SECONDS = 20;

    private FakeBetaViewServer fake;
    private ExecutorService background;
    private BetaViewSession session;

    @BeforeEach
    void connect() throws Exception {
        fake = new FakeBetaViewServer(FakeBetaViewServer.archive());
        background = Executors.newVirtualThreadPerTaskExecutor();
        BetaViewSessions sessions = new BetaViewSessions(
                new HttpBetaViewServer(HttpClientFactory.direct(), Duration.ofSeconds(WAIT_SECONDS)), background);
        session = sessions.open(new BetaViewProfile(fake.address(), FakeBetaViewServer.USER),
                FakeBetaViewServer.PASSWORD.toCharArray());
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (session.state() == ConnectionState.CONNECTING && System.nanoTime() < until) {
            Thread.onSpinWait();
        }
        assertThat(session.state()).isEqualTo(ConnectionState.CONNECTED);
    }

    @AfterEach
    void stop() {
        background.close();
        fake.close();
    }

    private static SearchFilter filter(String recipient, String day) {
        SearchFilter.Period period = day == null ? null
                : new SearchFilter.Period(SearchFilter.Period.Mode.DATE_RANGE, 0, null, day, day);
        return new SearchFilter(FakeBetaViewServer.FAVORITE, "de", period, null, null, null, null, null, null, null,
                false, recipient, null);
    }

    private static <T> T await(java.util.concurrent.CompletableFuture<T> future) throws Exception {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void theArchiveHasSeveralListTypesOverSeveralDaysWithRecipients() throws Exception {
        Hits all = await(session.search(filter(null, null)));
        assertThat(all.table().columns()).contains("Report", "Empfänger");
        assertThat(all.table().rows()).hasSize(FakeBetaViewServer.archive().size());
        Hits oneDay = await(session.search(filter(null, "02.12.2026")));
        assertThat(oneDay.table().rows()).hasSize(4).allSatisfy(row -> assertThat(row.cell(0)).startsWith("02.12.2026"));
        Hits control = await(session.search(filter("CONTROL*", null)));
        assertThat(control.table().rows()).hasSize(3).allSatisfy(row -> assertThat(row.cells()).contains("CONTROLLING"));
    }

    @Test
    void afterASecondSearchAHitOfTheFirstListOpensTheRightDocument() throws Exception {
        Hits first = await(session.search(filter(null, "03.12.2026")));
        ResultTable.Row wanted = first.table().rows().get(2);
        await(session.search(filter("CONTROL*", null)));

        OpenedDocument opened = await(session.open(first, wanted));
        assertThat(opened.document().title()).isEqualTo(wanted.cell(1));
        assertThat(opened.document().timestamp()).isEqualTo(wanted.cell(0));
    }

    @Test
    void theSecondOpenFromTheRestoredListDoesNotSearchAgain() throws Exception {
        Hits first = await(session.search(filter(null, "03.12.2026")));
        await(session.search(filter("CONTROL*", null)));
        await(session.open(first, first.table().rows().get(0)));
        long searches = searches();

        OpenedDocument second = await(session.open(first, first.table().rows().get(1)));
        assertThat(second.document().title()).isEqualTo(first.table().rows().get(1).cell(1));
        assertThat(searches()).isEqualTo(searches);
    }

    @Test
    void aHitOfTheCurrentListOpensWithoutSearchingAgain() throws Exception {
        Hits hits = await(session.search(filter(null, "01.12.2026")));
        long searches = searches();
        OpenedDocument opened = await(session.open(hits, hits.table().rows().get(1)));
        assertThat(opened.document().title()).isEqualTo(hits.table().rows().get(1).cell(1));
        assertThat(searches()).isEqualTo(searches);
    }

    @Test
    void aHitThatMovedIsFoundByItsCells() throws Exception {
        Hits first = await(session.search(filter(null, "01.12.2026")));
        ResultTable.Row last = first.table().rows().get(3);
        await(session.search(filter("CONTROL*", null)));
        // Der erste Treffer des Tages verschwindet: der gewählte rückt eine Nummer vor.
        fake.remove("D1001");

        OpenedDocument opened = await(session.open(first, last));
        assertThat(opened.document().title()).isEqualTo(last.cell(1));
        assertThat(opened.document().timestamp()).isEqualTo(last.cell(0));
    }

    @Test
    void aVanishedHitIsReported() throws Exception {
        Hits first = await(session.search(filter(null, "01.12.2026")));
        ResultTable.Row gone = first.table().rows().get(0);
        await(session.search(filter("CONTROL*", null)));
        fake.remove("D1001");

        assertThatThrownBy(() -> await(session.open(first, gone))).hasCauseInstanceOf(HitGoneException.class)
                .hasMessageContaining("Treffer nicht mehr vorhanden");
        assertThat(fake.openTitles()).isEmpty();
    }

    @Test
    void aHitOfASavedSearchIsReopenedAfterAnotherSearch() throws Exception {
        await(session.search(filter("FORDERUNGS*", null)));
        await(session.saveSearch(new NameAndDescription("Mahnungen", "erfunden")));
        SavedSearch saved = await(session.savedSearches()).get(0);
        Hits mahnungen = await(session.run(saved));
        ResultTable.Row wanted = mahnungen.table().rows().get(1);
        await(session.search(filter(null, "02.12.2026")));

        OpenedDocument opened = await(session.open(mahnungen, wanted));
        assertThat(opened.document().title()).isEqualTo(wanted.cell(1));
        assertThat(opened.document().timestamp()).isEqualTo(wanted.cell(0));
    }

    @Test
    void eachLoginHasItsOwnTabsOnTheServer() throws Exception {
        Hits hits = await(session.search(filter(null, "01.12.2026")));
        await(session.open(hits, hits.table().rows().get(0)));
        await(session.open(hits, hits.table().rows().get(1)));
        List<String> titles = await(session.openTabs()).stream().map(tab -> tab.title()).toList();
        assertThat(titles).hasSize(2);
        assertThat(fake.openTitles()).containsExactlyInAnyOrderElementsOf(titles);
    }

    private long searches() {
        return fake.requests().stream().filter(request -> request.endsWith("result.action")).count();
    }
}
