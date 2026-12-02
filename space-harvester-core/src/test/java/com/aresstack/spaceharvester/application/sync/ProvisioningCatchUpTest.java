package com.aresstack.spaceharvester.application.sync;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.export.SpaceProvisioning;
import com.aresstack.spaceharvester.application.jobs.InMemoryJobStore;
import com.aresstack.spaceharvester.application.jobs.JobContext;
import com.aresstack.spaceharvester.application.jobs.JobLimits;
import com.aresstack.spaceharvester.application.jobs.Jobs;
import com.aresstack.spaceharvester.application.jobs.PauseReason;
import com.aresstack.spaceharvester.application.snapshot.NativePayload;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import com.aresstack.spaceharvester.application.sources.PageMetadata;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import org.junit.jupiter.api.Test;

/**
 * Änderungssuche im Export (Angelo 02.12.2026): „Änderungen nachholen“ ab einer Seite fragt die Quelle nach den
 * Änderungen seit der bestätigten Generation, ohne die Seitenliste des ganzen Space mit Kopfdaten zu lesen.
 */
class ProvisioningCatchUpTest {

    private final FakeSource source = new FakeSource()
            .put("1", "DOC", null, "3", null)
            .put("2", "DOC", "1", "1", null)
            .put("3", "DOC", "1", "7", null);
    private final InMemorySyncStore store = new InMemorySyncStore();
    private final Queue<Runnable> queued = new ArrayDeque<>();
    private final Jobs jobs = new Jobs(new InMemoryJobStore(), queued::add,
            new JobLimits(2, 10, Duration.ofHours(1)), FakeSource.CLOCK);
    private final List<String> fetched = new ArrayList<>();
    private final PageContentFetcher fetcher = (sourceId, pageId) -> {
        fetched.add(pageId);
        PageMetadata page = source.pageMetadata(pageId);
        return PageSnapshot.of(sourceId, page, new NativePayload(("{\"id\":\"" + pageId + "\"}")
                .getBytes(StandardCharsets.UTF_8), "application/json", "confluence-content/v1"),
                FakeSource.CLOCK.instant());
    };
    private final SpaceSyncJobs syncs = new SpaceSyncJobs(jobs, source.queries(), store, fetcher, FakeSource.CLOCK);
    private final List<PauseReason> paused = new ArrayList<>();

    private void synced() {
        syncs.start("wiki", "DOC", "client:a", SyncMode.FULL);
        while (!queued.isEmpty()) {
            queued.poll().run();
        }
        fetched.clear();
    }

    @Test
    void aChangedPageIsLoadedWithoutListingTheWholeSpace() {
        synced();
        source.listingChanges().listingPageIds().change("2", "2", 0);
        long before = store.confirmed("wiki", "DOC").orElseThrow().generation();
        int listings = source.metadataListings;

        assertThat(syncs.catchesUp("wiki")).isTrue();
        SpaceProvisioning.Provisioned caught = syncs.catchUp(context(), "wiki", "DOC");

        assertThat(caught.confirmed()).isTrue();
        assertThat(source.metadataListings).isEqualTo(listings);
        assertThat(fetched).containsExactly("2");
        assertThat(store.confirmed("wiki", "DOC").orElseThrow().generation()).isGreaterThan(before);
        assertThat(store.repository.find(new PageKey("wiki", "2")).orElseThrow().metadata().version())
                .isEqualTo("2");
    }

    @Test
    void withoutChangeListingThereIsNoCatchUp() {
        synced();

        assertThat(syncs.catchesUp("wiki")).isFalse();
        assertThat(syncs.catchUp(context(), "wiki", "DOC").confirmed()).isFalse();
        assertThat(fetched).isEmpty();
    }

    @Test
    void withoutAConfirmedGenerationThereIsNoCatchUp() {
        source.listingChanges();

        assertThat(syncs.catchUp(context(), "wiki", "DOC").confirmed()).isFalse();
        assertThat(fetched).isEmpty();
    }

    private JobContext context() {
        return new JobContext() {
            @Override
            public String jobId() {
                return "export-1";
            }

            @Override
            public void checkpoint() {
            }

            @Override
            public boolean cancelRequested() {
                return false;
            }

            @Override
            public void discovered(long pages) {
            }

            @Override
            public void processed(long pages) {
            }

            @Override
            public void written(long pages) {
            }

            @Override
            public void failed(long pages) {
            }

            @Override
            public void pause(PauseReason reason) {
                paused.add(reason);
            }
        };
    }
}
