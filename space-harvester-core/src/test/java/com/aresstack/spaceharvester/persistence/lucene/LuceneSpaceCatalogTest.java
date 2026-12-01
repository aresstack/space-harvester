package com.aresstack.spaceharvester.persistence.lucene;

import static com.aresstack.spaceharvester.persistence.lucene.TestSnapshots.CONFIRMED;
import static com.aresstack.spaceharvester.persistence.lucene.TestSnapshots.baseline;
import static com.aresstack.spaceharvester.persistence.lucene.TestSnapshots.json;
import static com.aresstack.spaceharvester.persistence.lucene.TestSnapshots.page;
import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import com.aresstack.spaceharvester.application.sync.BaselineEntry;
import com.aresstack.spaceharvester.application.sync.SpaceCatalog;
import com.aresstack.spaceharvester.application.sync.SyncBaseline;
import com.aresstack.spaceharvester.application.sync.SyncBaselineStore;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Bestand eines Space aus dem Lucene-Cache (Angelo 01.12.2026): Die Abdeckung der Chat-Suche fragt ihn je Suchstapel
 * für jeden bestätigten Space. Er zählt dasselbe wie die Herleitung aus Generation und bekannten Seiten, ohne Seiten
 * samt Inhalt oder Generationseinträge zu lesen.
 */
class LuceneSpaceCatalogTest {

    @TempDir
    Path directory;

    @Test
    void countsWhatTheGenerationAndTheKnownPagesSay() {
        try (LucenePageCache cache = LucenePageCache.open(directory)) {
            PageSnapshot current = page("wiki", "101", "DEV", null, "1", json("{}"));
            PageSnapshot stale = page("wiki", "102", "DEV", null, "1", json("{}"));
            cache.save(current);
            cache.save(stale);
            // Nur Kopfdaten: katalogisiert, ohne Inhalt.
            cache.saveHeader(page("wiki", "103", "DEV", null, "1", json("{}")).header());
            // Anderer Space und andere Quelle zählen nicht mit.
            cache.save(page("wiki", "201", "OPS", null, "1", json("{}")));
            cache.save(page("andere", "101", "DEV", null, "1", json("{}")));
            TreeMap<String, BaselineEntry> entries = new TreeMap<>(baseline("wiki", "DEV", 1, current, stale).pages());
            // 102 veraltet, 104 gesperrt.
            SyncBaseline generation = new SyncBaseline("wiki", "DEV", 1, CONFIRMED, entries,
                    new TreeSet<>(java.util.List.of("102")), new TreeSet<>(),
                    new TreeMap<>(Map.of("104", CONFIRMED.minus(Duration.ofDays(1)))),
                    CONFIRMED.minus(Duration.ofHours(1)));
            try (LucenePageCache.Batch batch = cache.begin()) {
                batch.confirm(generation);
                batch.commit();
            }
            LuceneSyncBaselineStore store = new LuceneSyncBaselineStore(cache);

            SpaceCatalog dev = store.catalog("wiki", "DEV");

            assertThat(dev).isEqualTo(derived(store).catalog("wiki", "DEV"));
            assertThat(dev.state()).isEqualTo(SpaceCatalog.State.CATALOGED);
            assertThat(dev.knownPages()).isEqualTo(3);
            assertThat(dev.cachedPages()).isEqualTo(2);
            assertThat(dev.stalePages()).isEqualTo(1);
            assertThat(dev.withheldPages()).isEqualTo(1);
            assertThat(dev.changesSince()).isEqualTo(CONFIRMED.minus(Duration.ofHours(1)));
            assertThat(store.catalog("wiki", "OPS")).isEqualTo(derived(store).catalog("wiki", "OPS"))
                    .extracting(SpaceCatalog::state).isEqualTo(SpaceCatalog.State.PARTIAL);
            assertThat(store.catalog("wiki", "NONE")).isEqualTo(derived(store).catalog("wiki", "NONE"))
                    .extracting(SpaceCatalog::state).isEqualTo(SpaceCatalog.State.UNKNOWN);
        }
    }

    /**
     * Gemessen vorher bei 2.000 Seiten à 20 KB: 59 MB für die bekannten Seiten samt Inhalt und 12 MB für die
     * Generationseinträge, je Space und Abfrage.
     */
    @Test
    void neverUnpacksThePagesOrTheEntriesOfTheGeneration() {
        int pages = 2_000;
        int contentBytes = 20_000;
        try (LucenePageCache cache = LucenePageCache.open(directory)) {
            java.util.Random random = new java.util.Random(1);
            PageSnapshot[] all = new PageSnapshot[pages];
            for (int i = 0; i < pages; i++) {
                StringBuilder content = new StringBuilder("{\"body\":\"");
                while (content.length() < contentBytes) {
                    content.append("Wort").append(random.nextInt(1_000_000)).append(' ');
                }
                all[i] = page("wiki", "P" + i, "HAV", null, "1", json(content.append("\"}").toString()));
                cache.save(all[i]);
            }
            try (LucenePageCache.Batch batch = cache.begin()) {
                batch.confirm(baseline("wiki", "HAV", 1, all));
                batch.commit();
            }
            LuceneSyncBaselineStore store = new LuceneSyncBaselineStore(cache);
            assertThat(store.catalog("wiki", "HAV").cachedPages()).isEqualTo(pages);
            store.catalogedPages("wiki", "HAV");

            long before = allocated();
            store.catalogedPages("wiki", "HAV");
            long counting = allocated() - before;
            before = allocated();
            SpaceCatalog again = store.catalog("wiki", "HAV");
            long cost = allocated() - before;

            assertThat(again.knownPages()).isEqualTo(pages);
            assertThat(again.cachedPages()).isEqualTo(pages);
            // Zwei Zählungen und der Kopf der Generation; was Lucene fürs Zählen selbst braucht, hängt nicht am Inhalt.
            assertThat(cost).as("weder %d KB Inhalt noch %d Generationseinträge gelesen",
                    (long) pages * contentBytes / 1024, pages).isLessThan(3 * counting);
        }
    }

    /** Dieselbe Ablage ohne eigene Zählung: der Bestand, wie ihn der Vertrag herleitet. */
    private static SyncBaselineStore derived(LuceneSyncBaselineStore store) {
        return new SyncBaselineStore() {
            @Override
            public Optional<SyncBaseline> confirmed(String sourceId, String spaceKey) {
                return store.confirmed(sourceId, spaceKey);
            }

            @Override
            public Map<String, BaselineEntry> knownPages(String sourceId, String spaceKey) {
                return store.knownPages(sourceId, spaceKey);
            }

            @Override
            public int catalogedPages(String sourceId, String spaceKey) {
                return store.catalogedPages(sourceId, spaceKey);
            }

            @Override
            public com.aresstack.spaceharvester.application.sync.StagedGeneration begin(String sourceId,
                                                                                         String spaceKey) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean())
                .getCurrentThreadAllocatedBytes();
    }
}
