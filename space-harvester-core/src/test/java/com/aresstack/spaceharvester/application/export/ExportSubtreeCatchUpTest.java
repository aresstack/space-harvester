package com.aresstack.spaceharvester.application.export;

import static com.aresstack.spaceharvester.application.query.InMemoryPageCache.page;
import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.convert.ExportConverters;
import com.aresstack.spaceharvester.application.holdings.HoldingsCatalog;
import com.aresstack.spaceharvester.application.jobs.InMemoryJobStore;
import com.aresstack.spaceharvester.application.jobs.JobContext;
import com.aresstack.spaceharvester.application.jobs.JobLimits;
import com.aresstack.spaceharvester.application.jobs.JobState;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.jobs.Jobs;
import com.aresstack.spaceharvester.application.query.CacheGeneration;
import com.aresstack.spaceharvester.application.query.CacheState;
import com.aresstack.spaceharvester.application.query.InMemoryPageCache;
import com.aresstack.spaceharvester.application.snapshot.PageHeader;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * „Änderungen nachholen“ ab einer Seite (Angelo 02.12.2026): Der Export holt die Änderungen seit dem letzten Stand
 * nach und lädt nur die Seiten des Teilbaums gezielt, statt vorher alle Seiten des Space zu inventarisieren. Ohne
 * Änderungssuche liest er wie bisher ein.
 */
class ExportSubtreeCatchUpTest {

    private static final Instant SYNCED = Instant.parse("2026-12-01T20:00:00Z");

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-02T02:00:00Z"), ZoneOffset.UTC);
    private final Jobs jobs = new Jobs(new InMemoryJobStore(), Runnable::run, new JobLimits(1, 5, Duration.ofHours(1)),
            clock);
    private final RecordingExportArtifactWriter writer = new RecordingExportArtifactWriter();
    private final InMemoryPageCache cache = new InMemoryPageCache();
    /** Jeder Zugriff auf die Quelle, in Reihenfolge. */
    private final List<String> calls = new ArrayList<>();
    private boolean catchesUp = true;
    private SpaceProvisioning.Provisioned caughtUp = new SpaceProvisioning.Provisioned(true, false, List.of());
    private HoldingsCatalog.Stock stock;

    private final HoldingsCatalog holdings = new HoldingsCatalog() {
        @Override
        public Optional<Stock> stock(String sourceId, String spaceKey) {
            return Optional.ofNullable(stock);
        }

        @Override
        public List<String> spaceKeys(String sourceId) {
            return List.of("DEV");
        }

        @Override
        public Optional<String> spaceOf(String sourceId, String pageId) {
            return Optional.empty();
        }
    };

    private final SpaceProvisioning provisioning = new SpaceProvisioning() {
        @Override
        public boolean available() {
            return true;
        }

        @Override
        public Provisioned provision(JobContext context, String sourceId, String spaceKey) {
            return provision(context, sourceId, spaceKey, header -> true);
        }

        @Override
        public Provisioned provision(JobContext context, String sourceId, String spaceKey,
                                     Predicate<PageHeader> counted) {
            calls.add("inventur");
            return new Provisioned(true, false, List.of());
        }

        @Override
        public Provisioned provisionScoped(JobContext context, String sourceId, String spaceKey,
                                           Function<List<PageHeader>, Predicate<PageHeader>> counting) {
            calls.add("inventur");
            return new Provisioned(true, false, List.of());
        }

        @Override
        public boolean catchesUp(String sourceId) {
            return catchesUp;
        }

        @Override
        public Provisioned catchUp(JobContext context, String sourceId, String spaceKey) {
            calls.add("änderungssuche");
            return caughtUp;
        }

        @Override
        public Retried retry(JobContext context, String sourceId, String spaceKey, Set<String> pageIds,
                             Predicate<PageHeader> allowed) {
            calls.add("laden " + new java.util.TreeSet<>(pageIds));
            return new Retried(true, List.of(), Set.of());
        }
    };

    private JobStatus run(ExportRequest request) {
        Exports exports = new Exports(jobs, cache, writer, ExportConverters.none(), provisioning, holdings, clock);
        return jobs.status(exports.start(request).id());
    }

    private static ExportRequest refreshFrom(String rootPageId) {
        return ExportRequest.of("confluence", "DEV", "client-a", List.of()).withRoot(rootPageId).withRefresh(true);
    }

    /** Seiten 1 (Wurzel), 2 und 3 unter 1, 4 unter 2, bestätigt im Cache und im Bestand. */
    private void confirmed(Set<String> stale) {
        List<PageSnapshot> pages = List.of(page("confluence", "DEV", "1", null), page("confluence", "DEV", "2", "1"),
                page("confluence", "DEV", "3", "1"), page("confluence", "DEV", "4", "2"));
        CacheGeneration generation = new CacheGeneration("g1", CacheState.CONFIRMED, SYNCED, null);
        cache.publish("confluence", "DEV", generation, pages);
        stock = new HoldingsCatalog.Stock(generation, List.of(local("1", null), local("2", "1"), local("3", "1"),
                local("4", "2")), stale, List.of());
    }

    private static HoldingsCatalog.CatalogPage local(String pageId, String parentPageId) {
        return new HoldingsCatalog.CatalogPage(pageId, parentPageId, true, "3", "3");
    }

    @Test
    void catchingUpFromAPageSearchesChangesInsteadOfInventoryingTheWholeSpace() {
        confirmed(Set.of());

        JobStatus status = run(refreshFrom("2"));

        assertThat(status.state()).isEqualTo(JobState.COMPLETED);
        assertThat(calls).containsExactly("änderungssuche");
        RecordingExportArtifactWriter.Published published = writer.published.get(status.id());
        assertThat(published.pageIds()).containsExactly("2", "4");
        assertThat(published.summary().complete()).isTrue();
    }

    @Test
    void pagesOfTheSubtreeThatAreNotCurrentAfterTheChangeSearchAreLoadedOneByOne() {
        confirmed(Set.of("4", "3"));

        JobStatus status = run(refreshFrom("2"));

        // Seite 3 liegt außerhalb des Teilbaums und bleibt, wie sie ist.
        assertThat(calls).containsExactly("änderungssuche", "laden [4]");
        assertThat(writer.published.get(status.id()).pageIds()).containsExactly("2", "4");
    }

    @Test
    void aPageThatFailedInTheChangeSearchButLoadsNowMakesTheExportComplete() {
        confirmed(Set.of("4"));
        PageSnapshot four = page("confluence", "DEV", "4", "2");
        caughtUp = new SpaceProvisioning.Provisioned(true, false, List.of(four.header()));

        JobStatus status = run(refreshFrom("2"));

        assertThat(calls).containsExactly("änderungssuche", "laden [4]");
        assertThat(writer.published.get(status.id()).summary().complete()).isTrue();
    }

    @Test
    void aMissingPageWithoutKnownParentFallsBackToTheInventory() {
        confirmed(Set.of());
        List<HoldingsCatalog.CatalogPage> pages = new ArrayList<>(stock.pages());
        pages.add(new HoldingsCatalog.CatalogPage("5", null, false, null, null));
        stock = new HoldingsCatalog.Stock(stock.generation(), pages, Set.of(), List.of());

        run(refreshFrom("2"));

        assertThat(calls).containsExactly("änderungssuche", "inventur");
    }

    @Test
    void withoutAChangeSearchTheExportInventoriesTheSpaceAsBefore() {
        confirmed(Set.of());
        catchesUp = false;

        run(refreshFrom("2"));

        assertThat(calls).containsExactly("inventur");
    }

    @Test
    void aFailedChangeSearchFallsBackToTheInventory() {
        confirmed(Set.of());
        caughtUp = SpaceProvisioning.Provisioned.NOT_CONFIRMED;

        run(refreshFrom("2"));

        assertThat(calls).containsExactly("änderungssuche", "inventur");
    }

    @Test
    void theWholeSpaceIsStillInventoried() {
        confirmed(Set.of());

        run(ExportRequest.of("confluence", "DEV", "client-a", List.of()).withRefresh(true));

        assertThat(calls).containsExactly("inventur");
    }
}
