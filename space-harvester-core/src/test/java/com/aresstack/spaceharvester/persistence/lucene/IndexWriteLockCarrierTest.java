package com.aresstack.spaceharvester.persistence.lucene;

import com.aresstack.spaceharvester.application.holdings.HoldingsChanges;
import com.aresstack.spaceharvester.application.query.PageTextIndex;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Angelo 30.11.2026: Auftrag und Chat-Suche schreiben Seiten zugleich in den Volltextindex, beide auf virtuellen
 * Threads. Wer auf die Schreibsperre wartet, darf seinen Träger-Thread nicht behalten: Sonst kommt, solange geschrieben
 * wird, keine andere Arbeit auf virtuellen Threads mehr dran, auch nicht das Öffnen einer Seite.
 */
class IndexWriteLockCarrierTest {

    @TempDir
    Path dir;

    private static int carriers() {
        return Integer.getInteger("jdk.virtualThreadScheduler.parallelism", Runtime.getRuntime().availableProcessors());
    }

    @Test
    void writersWaitingForTheIndexLeaveTheirCarriersFree() throws Exception {
        int carriers = carriers();
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        try (LucenePageTextIndex index = LucenePageTextIndex.open(dir.resolve("text"))) {
            // Der erste Schreiber hält die Sperre und wartet (wie eine lange Indexierung); die Meldung kommt unter ihr.
            index.holdingsChanges(new HoldingsChanges() {
                @Override
                public void pagesChanged(String sourceId, String spaceKey, Collection<String> pageIds) {
                    if (first.compareAndSet(true, false)) {
                        writing.countDown();
                        try {
                            release.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }

                @Override
                public void spaceChanged(String sourceId, String spaceKey) {
                }

                @Override
                public void sourceChanged(String sourceId) {
                }

                @Override
                public void loading(String sourceId, String spaceKey, Collection<String> pageIds) {
                }
            });
            List<Thread> writers = new ArrayList<>();
            writers.add(Thread.ofVirtual().start(() -> index.put(entry("0"))));
            assertThat(writing.await(10, TimeUnit.SECONDS)).isTrue();
            for (int i = 1; i <= carriers; i++) {
                String id = Integer.toString(i);
                writers.add(Thread.ofVirtual().start(() -> index.put(entry(id))));
            }
            try {
                CompletableFuture<String> other = new CompletableFuture<>();
                Thread.ofVirtual().start(() -> other.complete("lief"));

                assertThat(other.get(10, TimeUnit.SECONDS)).isEqualTo("lief");
            } finally {
                release.countDown();
                for (Thread writer : writers) {
                    writer.join(TimeUnit.SECONDS.toMillis(30));
                }
            }
            for (int i = 0; i <= carriers; i++) {
                assertThat(index.inputSha256(new PageKey("conf", "p" + i))).isPresent();
            }
        }
    }

    private static PageTextIndex.Entry entry(String id) {
        return new PageTextIndex.Entry(new PageKey("conf", "p" + id), "DOC", "Seite " + id, "Text " + id, "sha" + id);
    }
}
