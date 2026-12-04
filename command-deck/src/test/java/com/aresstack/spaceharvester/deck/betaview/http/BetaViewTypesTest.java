package com.aresstack.spaceharvester.deck.betaview.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.deck.betaview.BetaViewProfile;
import com.aresstack.spaceharvester.deck.betaview.BetaViewResearch;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSession;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSessions;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.SearchFilter;
import com.aresstack.spaceharvester.deck.betaview.SelectionMask;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Typen finden ohne Modell, so wie die Regeln es vorgeben (ADR 0054, Stufe 1), gegen den größeren erfundenen Bestand:
 * Eine breite Suche zeigt nur einen Teil der Typen und sagt außerhalb der Tabelle, dass es mehr Treffer gibt; Schneiden
 * nach Tagen findet alle zwölf. Dazu: die Auswahlmaske kommt vom Server, ein Typ ist Form + Extension + Report.
 */
class BetaViewTypesTest {

    private static final long WAIT_SECONDS = 20;
    private static final int PAGE = 40;
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 12, 3);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private FakeBetaViewServer fake;
    private ExecutorService background;
    private BetaViewSession session;

    @BeforeEach
    void connect() throws Exception {
        fake = new FakeBetaViewServer(FakeBetaViewServer.manyTypes(LAST_DAY)).pageLimit(PAGE)
                .now(LAST_DAY.atTime(23, 30));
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

    private static SearchFilter filter(SearchFilter.Period period, String extension) {
        return new SearchFilter(FakeBetaViewServer.FAVORITE, "de", period, null, extension, null, null, null, null,
                null, false, null, null);
    }

    private static SearchFilter.Period day(LocalDate day) {
        return new SearchFilter.Period(SearchFilter.Period.Mode.DATE_RANGE, 0, null, day.format(DAY),
                day.format(DAY));
    }

    @Test
    void theOverviewReadsTheMaskFromTheServer() throws Exception {
        BetaViewResearch.Overview overview = new BetaViewResearch(session).overview(FakeBetaViewServer.FAVORITE);

        assertThat(overview.maskError()).isEmpty();
        List<SelectionMask.Field> fields = overview.mask().fields();
        assertThat(fields).extracting(SelectionMask.Field::name).contains("lastsel", "timeunit", "FORM", "EXTENSION",
                "REPORT", "JOBNAME", "LGRSTAT").doesNotContain("token", "struts.token.name");
        SelectionMask.Field extension = fields.stream().filter(f -> f.name().equals("EXTENSION")).findFirst()
                .orElseThrow();
        assertThat(extension.label()).isEqualTo("Extension");
        assertThat(extension.value()).isEqualTo("*");
        SelectionMask.Field period = fields.stream().filter(f -> f.name().equals("lastsel")).findFirst().orElseThrow();
        assertThat(period.options()).extracting(SelectionMask.Option::value)
                .containsExactly("last7days", "today", "yesterday", "individual");
        assertThat(period.value()).isEqualTo("last7days");
        SelectionMask.Field unit = fields.stream().filter(f -> f.name().equals("timeunit")).findFirst().orElseThrow();
        assertThat(unit.options()).extracting(SelectionMask.Option::label).containsExactly("Tage", "Stunden",
                "Minuten");
    }

    @Test
    void aBroadSearchShowsOnlySomeTypesAndSaysThereIsMore() throws Exception {
        BetaViewResearch research = new BetaViewResearch(session);
        BetaViewResearch.Search broad = research.search(filter(SearchFilter.Period.lastSevenDays(), null));
        BetaViewResearch.Condensed condensed = research.condense(broad.id(), List.of());

        assertThat(condensed.rows()).isEqualTo(PAGE);
        assertThat(condensed.pageText()).anyMatch(text -> text.startsWith("Treffer 1 - " + PAGE + " von "));
        assertThat(condensed.basis()).isEqualTo(BetaViewResearch.Basis.TYPE);
        assertThat(condensed.by()).containsExactly("Form", "Extension", "Report");
        assertThat(condensed.timeColumn()).isEqualTo("Datum + Uhrzeit");
        assertThat(condensed.groups()).hasSizeLessThan(FakeBetaViewServer.MANY_TYPES_COUNT);
        BetaViewResearch.Group receipts = condensed.groups().stream()
                .filter(g -> g.key().equals(List.of("ZAHL", "BELEG", "BUB"))).findFirst().orElseThrow();
        assertThat(receipts.count()).isGreaterThan(1);
        assertThat(receipts.jobNames()).containsExactly("BUCHB01");
        // Die neueste Generation ist das Beispiel; die Liste steht neueste zuerst.
        int exampleRow = Integer.parseInt(receipts.exampleHit().substring(receipts.exampleHit().indexOf('-') + 1));
        assertThat(broad.table().rows().get(exampleRow - 1).cell(1)).isEqualTo("16:50");
        assertThat(receipts.latest()).isEqualTo(LAST_DAY.format(DAY) + " 16:50");
    }

    @Test
    void slicingByDayFindsAllTypes() throws Exception {
        BetaViewResearch research = new BetaViewResearch(session);
        Set<String> types = new TreeSet<>();
        for (int back = 0; back < FakeBetaViewServer.MANY_TYPES_DAYS; back++) {
            BetaViewResearch.Search slice = research.search(filter(day(LAST_DAY.minusDays(back)), null));
            BetaViewResearch.Condensed condensed = research.condense(slice.id(), List.of());
            assertThat(condensed.pageText()).as("ein Tag passt ganz auf die Ergebnisseite")
                    .containsExactly("Treffer 1 - " + condensed.rows() + " von " + condensed.rows());
            condensed.groups().forEach(group -> types.add(String.join(".", group.key())));
        }
        assertThat(types).hasSize(FakeBetaViewServer.MANY_TYPES_COUNT).contains("KRED.ZINSEN.", "FORD.MAHNUNG.MA2");
    }

    @Test
    void masksAndRelativePeriodsCutTheStock() throws Exception {
        BetaViewResearch research = new BetaViewResearch(session);
        BetaViewResearch.Search protocols = research.search(filter(SearchFilter.Period.lastSevenDays(), "PROT*"));
        assertThat(research.condense(protocols.id(), List.of()).groups()).extracting(g -> g.key().get(2))
                .containsExactlyInAnyOrder("FEP", "ARP");

        BetaViewResearch.Search single = research.search(filter(SearchFilter.Period.lastSevenDays(), "KONT%"));
        assertThat(single.table().rows()).as("%% steht für genau ein Zeichen").isNotEmpty();

        BetaViewResearch.Search evening = research.search(filter(new SearchFilter.Period(
                SearchFilter.Period.Mode.INDIVIDUAL, 2, SearchFilter.Period.Unit.HOURS, "", ""), null));
        assertThat(evening.table().rows()).extracting(row -> row.cell(1)).containsExactly("22:15");
    }
}
