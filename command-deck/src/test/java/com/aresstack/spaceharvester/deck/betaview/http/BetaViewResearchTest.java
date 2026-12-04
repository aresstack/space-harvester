package com.aresstack.spaceharvester.deck.betaview.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.betaview.BetaViewProfile;
import com.aresstack.spaceharvester.deck.betaview.BetaViewResearch;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSession;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSessions;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.DocumentTab;
import com.aresstack.spaceharvester.deck.betaview.Hits;
import com.aresstack.spaceharvester.deck.betaview.NameAndDescription;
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
 * Die lesenden Anwendungsfälle für den Chat (ADR 0054, Schritt 2) gegen die Attrappe: keine schreibende Aktion im
 * Anfrageprotokoll, eigene Reiter geschlossen, fremde bleiben, Gruppieren in Java, Hinweise auf weitere Treffer.
 */
class BetaViewResearchTest {

    private static final long WAIT_SECONDS = 20;
    /** Aktionen, die schreiben, herunterladen, drucken oder alles schließen; der Chat darf keine davon auslösen. */
    private static final List<String> FORBIDDEN = List.of("bookmarks.add.action", "docbrowser.bookmark.get.action",
            "savedSelection.add.action", "savedSelection.fetchAddDialog.action", "closeAllDocuments.action",
            "downloadDialog.action", "downloadWithOptions.action", "printDialog.action");

    private FakeBetaViewServer fake;
    private ExecutorService background;
    private BetaViewSession session;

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
    }

    @AfterEach
    void stop() {
        background.close();
        fake.close();
    }

    static SearchFilter filter(String recipient, String day) {
        SearchFilter.Period period = day == null ? null
                : new SearchFilter.Period(SearchFilter.Period.Mode.DATE_RANGE, 0, null, day, day);
        return new SearchFilter(FakeBetaViewServer.FAVORITE, "de", period, null, null, null, null, null, null, null,
                false, recipient, null);
    }

    private static <T> T await(java.util.concurrent.CompletableFuture<T> future) throws Exception {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    private List<String> tabs() throws Exception {
        return await(session.openTabs()).stream().map(DocumentTab::title).toList();
    }

    @Test
    void noToolRunTriggersAWritingAction() throws Exception {
        // Der Benutzer hat eine Suche gespeichert; der Chat darf sie ausführen, aber nichts speichern.
        await(session.search(filter("CONTROL*", null)));
        await(session.saveSearch(new NameAndDescription("Controlling", "erfunden")));
        int start = fake.requests().size();

        BetaViewResearch research = new BetaViewResearch(session);
        assertThat(research.overview(FakeBetaViewServer.FAVORITE).savedSearches()).extracting(saved -> saved.name()).containsExactly("Controlling");
        BetaViewResearch.Search day = research.search(filter(null, "02.12.2026"));
        research.runSaved("controlling");
        research.condense(day.id(), List.of());
        research.read(day.hitId(1), 1);
        research.read(day.hitId(1), 2);
        research.find(day.hitId(2), "ENDE");
        research.questionEnded();
        tabs();

        List<String> during = fake.requests().subList(start, fake.requests().size());
        assertThat(during).isNotEmpty().noneMatch(request -> FORBIDDEN.stream().anyMatch(request::endsWith));
    }

    @Test
    void ownTabsAreClosedAndTheUsersTabsStay() throws Exception {
        // Der Benutzer liest schon den Buchungsjournal-Tag 01.12.
        Hits users = await(session.search(filter(null, "01.12.2026")));
        await(session.open(users, users.table().rows().get(0)));
        String usersTitle = users.table().rows().get(0).cell(1);
        assertThat(tabs()).containsExactly(usersTitle);

        BetaViewResearch research = new BetaViewResearch(session);
        BetaViewResearch.Search day = research.search(filter(null, "01.12.2026"));
        // Dasselbe Dokument wie der Benutzer: sein Reiter war vorher da und gehört nicht dem Chat.
        research.read(day.hitId(1), 1);
        assertThat(tabs()).containsExactly(usersTitle);

        research.read(day.hitId(2), 1);
        assertThat(tabs()).containsExactlyInAnyOrder(usersTitle, day.table().rows().get(1).cell(1));
        // Vor dem nächsten Dokument schließt der Chat seinen vorigen Reiter: höchstens einer gleichzeitig.
        research.read(day.hitId(3), 1);
        assertThat(tabs()).containsExactlyInAnyOrder(usersTitle, day.table().rows().get(2).cell(1));

        research.questionEnded();
        assertThat(tabs()).containsExactly(usersTitle);
    }

    @Test
    void aSearchOfTheUserInBetweenDoesNotMisleadTheChat() throws Exception {
        BetaViewResearch research = new BetaViewResearch(session);
        BetaViewResearch.Search day = research.search(filter(null, "03.12.2026"));
        await(session.search(filter("FORDERUNGS*", null)));

        BetaViewResearch.ListPage page = research.read(day.hitId(4), 1);
        assertThat(page.title()).isEqualTo(day.table().rows().get(3).cell(1));
        assertThat(page.text()).contains("SEITE 1");
        assertThat(page.properties()).extracting(line -> line.label()).contains("Titel", "Jobname");
        research.questionEnded();
    }

    @Test
    void condensingCountsValuesAndListTypesInJava() throws Exception {
        BetaViewResearch research = new BetaViewResearch(session);
        BetaViewResearch.Search all = research.search(filter(null, null));
        BetaViewResearch.Condensed byReport = research.condense(all.id(), List.of("Report"));

        assertThat(byReport.rows()).isEqualTo(FakeBetaViewServer.archive().size());
        assertThat(byReport.timeColumn()).isEqualTo("Erstellt");
        assertThat(byReport.basis()).isEqualTo(BetaViewResearch.Basis.CHOSEN);
        assertThat(byReport.groups()).hasSize(4).allSatisfy(group -> {
            assertThat(group.count()).isEqualTo(3);
            assertThat(group.earliest()).startsWith("01.12.2026");
            assertThat(group.latest()).startsWith("03.12.2026");
            assertThat(group.exampleHit()).startsWith(all.id() + "-");
        });
        BetaViewResearch.Column form = byReport.columns().stream().filter(c -> c.name().equals("Form")).findFirst()
                .orElseThrow();
        assertThat(form.distinct()).isEqualTo(2);
        assertThat(form.values()).first().isEqualTo(new BetaViewResearch.Value("PROD", 9));

        // Ohne Angabe und ohne Spalte Extension: alle Spalten, deren Wert sich nicht in jeder Zeile unterscheidet.
        BetaViewResearch.Condensed open = research.condense(all.id(), List.of());
        assertThat(open.basis()).isEqualTo(BetaViewResearch.Basis.NOT_UNIQUE);
        assertThat(open.by()).contains("Report", "Titel", "Empfänger").doesNotContain("Erstellt");
        assertThat(open.groups()).hasSize(4);
        assertThatThrownBy(() -> research.condense(all.id(), List.of("Farbe"))).hasMessageContaining("keine Spalte");
    }

    @Test
    void hintsOfFurtherHitsArePassedOn() throws Exception {
        fake.pageLimit(5);
        BetaViewResearch research = new BetaViewResearch(session);
        BetaViewResearch.Search all = research.search(filter(null, null));
        assertThat(all.table().rows()).hasSize(5);
        assertThat(all.table().hints()).contains("Treffer 1 - 5 von 12", "weiter");

        fake.pageLimit(Integer.MAX_VALUE);
        assertThat(research.search(filter(null, null)).table().hints()).isEmpty();
    }

    @Test
    void aStepAbandonedByStopStillHasItsTabClosed() throws Exception {
        BetaViewResearch research = new BetaViewResearch(session);
        BetaViewResearch.Search day = research.search(filter(null, "01.12.2026"));
        research.cancel();
        assertThatThrownBy(() -> research.read(day.hitId(1), 1)).hasMessageContaining("Abgebrochen");
        research.questionEnded();

        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!(fake.requests().stream().anyMatch(r -> r.endsWith("closeSingleDocument.action")) && tabs().isEmpty())
                && System.nanoTime() < until) {
            Thread.sleep(20);
        }
        assertThat(fake.requests()).as("der Schritt lief beim Server zu Ende").anyMatch(r -> r.endsWith("open.action"));
        assertThat(tabs()).as("sein Reiter wurde trotzdem geschlossen").isEmpty();
    }

    @Test
    void unknownIdsAreExplained() throws Exception {
        BetaViewResearch research = new BetaViewResearch(session);
        assertThatThrownBy(() -> research.read("S9-1", 1)).hasMessageContaining("zuerst suchen");
        BetaViewResearch.Search day = research.search(filter(null, "01.12.2026"));
        assertThatThrownBy(() -> research.read(day.id() + "-99", 1)).hasMessageContaining("4 Zeilen");
        assertThatThrownBy(() -> research.read(day.hitId(1), 7)).hasMessageContaining("2 Seiten");
        research.questionEnded();
    }
}
