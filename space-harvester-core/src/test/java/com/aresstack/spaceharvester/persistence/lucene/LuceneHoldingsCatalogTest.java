package com.aresstack.spaceharvester.persistence.lucene;

import static com.aresstack.spaceharvester.persistence.lucene.TestSnapshots.CONFIRMED;
import static com.aresstack.spaceharvester.persistence.lucene.TestSnapshots.baseline;
import static com.aresstack.spaceharvester.persistence.lucene.TestSnapshots.json;
import static com.aresstack.spaceharvester.persistence.lucene.TestSnapshots.page;
import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.holdings.HoldingsCatalog;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import com.aresstack.spaceharvester.application.sync.SyncBaseline;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Rohstand des Bestands aus dem Lucene-Cache (ADR 0027): Katalog, Versionen, veraltete und gesperrte Seiten. */
class LuceneHoldingsCatalogTest {

    @TempDir
    Path directory;

    @Test
    void theStockNamesContentVersionsStaleAndLockedPagesWithTheirParents() {
        try (LucenePageCache cache = LucenePageCache.open(directory)) {
            PageSnapshot root = page("wiki", "1", "DEV", null, "3", json("{}"));
            PageSnapshot child = page("wiki", "3", "DEV", "1", "3", json("{}"));
            PageSnapshot stale = page("wiki", "4", "DEV", "3", "2", json("{}"));
            cache.save(root);
            cache.save(child);
            cache.save(stale);
            cache.save(page("wiki", "6", "DEV", "3", "1", json("{}")));
            // Nur Kopfdaten, und für 3 eine neuere Version laut Katalog.
            cache.saveHeader(page("wiki", "2", "DEV", "1", "1", json("{}")).header());
            cache.saveHeader(page("wiki", "3", "DEV", "1", "4", json("{}")).header());
            try (LucenePageCache.Batch batch = cache.begin()) {
                batch.withhold(new PageKey("wiki", "6"));
                batch.confirm(new SyncBaseline("wiki", "DEV", 1, CONFIRMED,
                        baseline("wiki", "DEV", 1, root, child, stale).pages(), new TreeSet<>(java.util.Set.of("4")),
                        // 7 ist gelistet, aber nie in den Cache gekommen; 2 hat Kopfdaten und bleibt, wie sie ist.
                        new TreeSet<>(java.util.Set.of("2", "7")), new TreeMap<>(Map.of("6", CONFIRMED))));
                batch.commit();
            }
            cache.saveHeader(page("wiki", "9", "OPS", null, "1", json("{}")).header());
            try (LucenePageCache.Batch batch = cache.begin()) {
                batch.confirm(baseline("wiki", "EMPTY", 1));
                batch.commit();
            }

            LuceneHoldingsCatalog catalog = new LuceneHoldingsCatalog(cache);
            HoldingsCatalog.Stock dev = catalog.stock("wiki", "DEV").orElseThrow();
            HoldingsCatalog.Stock ops = catalog.stock("wiki", "OPS").orElseThrow();

            assertThat(dev.pages()).extracting(page -> page.pageId() + ":" + page.parentPageId() + ":" + page.loaded()
                            + ":" + page.version() + ":" + page.loadedVersion())
                    .containsExactlyInAnyOrder("1:null:true:3:3", "2:1:false:1:null", "3:1:true:4:3",
                            "4:3:true:2:2", "7:null:false:null:null");
            assertThat(dev.stale()).containsExactly("4");
            assertThat(dev.locked()).containsExactly(new HoldingsCatalog.LockedPage("6", "3"));
            assertThat(dev.generation().id()).isEqualTo("g1");
            assertThat(dev.generation().syncedAt()).isEqualTo(CONFIRMED);
            assertThat(ops.generation().id()).as("ohne Inventur").isEqualTo("g0");
            assertThat(ops.generation().syncedAt()).isNull();
            assertThat(ops.pages()).extracting(HoldingsCatalog.CatalogPage::pageId).containsExactly("9");
            assertThat(catalog.stock("wiki", "NONE")).isEmpty();
            assertThat(catalog.spaceKeys("wiki")).containsExactly("DEV", "EMPTY", "OPS");
            assertThat(catalog.spaceKeys("andere")).isEmpty();
        }
    }

    /**
     * Angelo 30.11.2026 (App hakt, 4 GB, {@link OutOfMemoryError} beim Zählen des Suchbereichs): Lucene entpackt beim
     * Lesen der Kopfdaten das ganze Dokument samt Inhalt. Der Katalog liest jedes Seitendokument darum nur einmal; eine
     * weitere Abfrage kostet nicht mehr den Inhalt aller Seiten, und eine geänderte Seite kommt trotzdem neu an.
     */
    @Test
    void aRepeatedStockNeverUnpacksThePageContentsAgain() {
        int pages = 2_000;
        int contentBytes = 20_000;
        try (LucenePageCache cache = LucenePageCache.open(directory)) {
            java.util.Random random = new java.util.Random(1);
            for (int i = 0; i < pages; i++) {
                StringBuilder content = new StringBuilder("{\"body\":\"");
                while (content.length() < contentBytes) {
                    content.append("Wort").append(random.nextInt(1_000_000)).append(' ');
                }
                cache.save(page("jira", "P" + i, "HAV", null, "1", json(content.append("\"}").toString())));
            }
            LuceneHoldingsCatalog catalog = new LuceneHoldingsCatalog(cache);
            assertThat(catalog.stock("jira", "HAV").orElseThrow().pages()).hasSize(pages);

            long before = allocated();
            HoldingsCatalog.Stock again = catalog.stock("jira", "HAV").orElseThrow();
            long cost = allocated() - before;

            assertThat(again.pages()).hasSize(pages);
            assertThat(cost).as("die zweite Abfrage entpackt die %d KB Inhalt der Seiten nicht noch einmal",
                    (long) pages * contentBytes / 1024).isLessThan((long) pages * contentBytes / 10);

            cache.save(page("jira", "P7", "HAV", null, "2", json("{}")));
            assertThat(catalog.stock("jira", "HAV").orElseThrow().pages())
                    .filteredOn(page -> page.pageId().equals("P7"))
                    .extracting(HoldingsCatalog.CatalogPage::version).containsExactly("2");
        }
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean())
                .getCurrentThreadAllocatedBytes();
    }
}
