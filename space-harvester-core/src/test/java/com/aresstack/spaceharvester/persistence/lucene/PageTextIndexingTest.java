package com.aresstack.spaceharvester.persistence.lucene;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.query.PageTextIndex;
import com.aresstack.spaceharvester.application.query.PageTextIndexing;
import com.aresstack.spaceharvester.application.snapshot.PageHeader;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import com.aresstack.spaceharvester.application.snapshot.SnapshotRepository;
import com.aresstack.spaceharvester.application.sources.PageMetadata;
import com.aresstack.spaceharvester.application.sources.SearchSpaces;
import com.aresstack.spaceharvester.source.confluence.ConfluenceStorageTextProjector;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PageTextIndexingTest {

    @TempDir
    Path dir;

    @Test
    void aRenameOrMoveWithoutNewVersionReachesTheIndexFromTheCurrentHeader() {
        try (LucenePageTextIndex index = LucenePageTextIndex.open(dir)) {
            PageTextIndexing texts = new PageTextIndexing(List.of(new ConfluenceStorageTextProjector()), index);
            PageSnapshot snapshot = TestSnapshots.page("wiki", "7", "DEV", null, "3", TestSnapshots.json(
                    "{\"body\":{\"storage\":{\"value\":\"<p>Nachtlauf</p>\"}}}"));
            PageMetadata old = snapshot.metadata();
            PageMetadata moved = new PageMetadata(old.pageId(), old.resourceId(), "Betriebshandbuch", "OPS",
                    old.parentPageId(), old.version(), old.modifiedAt(), old.url(), old.attributes());

            assertThat(texts.index(snapshot)).isTrue();
            assertThat(texts.index(snapshot)).isFalse();
            // Gleicher Text, aber neuer Titel und Space: neu indiziert.
            assertThat(texts.index(snapshot, moved)).isTrue();

            List<PageTextIndex.Match> hits = index.search("betriebshandbuch", Set.of("wiki"), SearchSpaces.all(), 10);
            assertThat(hits).extracting(PageTextIndex.Match::spaceKey).containsExactly("OPS");
        }
    }

    /** Einträge aus der Zeit vor dem Artenfilter tragen keinen Medientyp; das nächste Indizieren schreibt ihn nach. */
    @Test
    void anEntryWithoutMediaTypeIsRewrittenOnceWithTheMediaTypeOfThePayload() {
        try (LucenePageTextIndex index = LucenePageTextIndex.open(dir)) {
            PageTextIndexing texts = new PageTextIndexing(List.of(new ConfluenceStorageTextProjector()), index);
            PageSnapshot snapshot = TestSnapshots.page("wiki", "9", "DEV", null, "1", TestSnapshots.json(
                    "{\"body\":{\"storage\":{\"value\":\"<p>Nachtlauf</p>\"}}}"));
            assertThat(texts.index(snapshot)).isTrue();
            String state = index.inputSha256(snapshot.key()).orElseThrow();
            // Wie ein alter Eintrag: gleicher Stand, ohne Medientyp.
            index.put(new PageTextIndex.Entry(snapshot.key(), "DEV", snapshot.metadata().title(), "Nachtlauf", state));
            assertThat(index.mediaType(snapshot.key())).isEmpty();

            assertThat(texts.index(snapshot)).as("einmal nachgeschrieben").isTrue();
            assertThat(index.mediaType(snapshot.key())).contains(snapshot.payload().mediaType());
            assertThat(texts.index(snapshot)).as("danach unverändert").isFalse();
        }
    }

    /** Eine Confluence-Überschrift, die genau der Anfrage entspricht, stellt ihre Seite nach oben. */
    @Test
    void aConfluenceHeadingMatchingTheQueryPutsItsPageOnTop() {
        try (LucenePageTextIndex index = LucenePageTextIndex.open(dir)) {
            PageTextIndexing texts = new PageTextIndexing(List.of(new ConfluenceStorageTextProjector()), index);
            String filler = "<p>" + "Füllwort ".repeat(60) + "</p>";
            assertThat(texts.index(TestSnapshots.page("wiki", "1", "DEV", null, "1", TestSnapshots.json(
                    "{\"body\":{\"storage\":{\"value\":\"<p>Störungsmeldung hier, Störungsmeldung dort.</p>\"}}}"))))
                    .isTrue();
            assertThat(texts.index(TestSnapshots.page("wiki", "2", "DEV", null, "1", TestSnapshots.json(
                    "{\"body\":{\"storage\":{\"value\":\"" + filler + "<h2>Störungsmeldung</h2><p>Erst anrufen.</p>"
                            + filler + "\"}}}")))).isTrue();

            List<PageTextIndex.Match> hits = index.search("störungsmeldung", Set.of("wiki"), SearchSpaces.all(), 10);

            assertThat(hits).extracting(PageTextIndex.Match::pageId).containsExactly("2", "1");
            assertThat(hits.get(0).snippet()).contains("Störungsmeldung Erst anrufen.");
        }
    }

    @Test
    void aCachedPageMissingFromTheIndexIsIndexedBeforeItsVersionCounts() {
        try (LucenePageTextIndex index = LucenePageTextIndex.open(dir)) {
            PageTextIndexing texts = new PageTextIndexing(List.of(new ConfluenceStorageTextProjector()), index);
            PageSnapshot snapshot = TestSnapshots.page("wiki", "8", "DEV", null, "4", TestSnapshots.json(
                    "{\"body\":{\"storage\":{\"value\":\"<p>Nachtlauf</p>\"}}}"));
            PageHeader header = PageHeader.of("wiki", snapshot.metadata(), Instant.EPOCH);

            // Im Cache, aber nicht im Index (etwa nach einem neu aufgebauten Index): erst nachindizieren.
            assertThat(texts.cachedVersion(snapshot.key(), key -> Optional.of(header), key -> Optional.of(stored(snapshot)),
                    key -> Optional.of(snapshot)))
                    .contains("4");
            assertThat(index.search("nachtlauf", Set.of("wiki"), SearchSpaces.all(), 10))
                    .extracting(PageTextIndex.Match::pageId).containsExactly("8");
            assertThat(texts.cachedVersion(snapshot.key(), key -> Optional.empty(), key -> Optional.of(stored(snapshot)),
                    key -> Optional.of(snapshot)))
                    .isEmpty();
            // Neuere Kopfdaten aus einem Katalogabgleich: die Payload ist noch Version 4 und muss geladen werden.
            PageHeader newer = PageHeader.of("wiki", TestSnapshots.page("wiki", "8", "DEV", null, "5",
                    TestSnapshots.json("{}")).metadata(), Instant.EPOCH);
            assertThat(texts.cachedVersion(snapshot.key(), key -> Optional.of(newer), key -> Optional.of(stored(snapshot)),
                    key -> Optional.of(snapshot)))
                    .contains("4");
        }
    }

    /**
     * Angelo 03.12.2026: Die Suche hält nicht alles im Speicher. Sie fragt die Version je Treffer und Stapel; führt der
     * Index die Seite, darf dafür niemand die Payload lesen (bei einer abgelegten Datei das ganze Original).
     */
    @Test
    void theVersionOfAnIndexedPageIsAnsweredWithoutReadingItsPayload() {
        try (LucenePageTextIndex index = LucenePageTextIndex.open(dir)) {
            PageTextIndexing texts = new PageTextIndexing(List.of(new ConfluenceStorageTextProjector()), index);
            PageSnapshot snapshot = TestSnapshots.page("wiki", "8", "DEV", null, "4", TestSnapshots.json(
                    "{\"body\":{\"storage\":{\"value\":\"<p>Nachtlauf</p>\"}}}"));
            PageHeader header = PageHeader.of("wiki", snapshot.metadata(), Instant.EPOCH);
            AtomicInteger payloadReads = new AtomicInteger();
            Function<PageKey, Optional<PageSnapshot>> payload = key -> {
                payloadReads.incrementAndGet();
                return Optional.of(snapshot);
            };

            // Erste Frage: noch nicht im Index, also einmal lesen und nachindizieren.
            assertThat(texts.cachedVersion(snapshot.key(), key -> Optional.of(header),
                    key -> Optional.of(stored(snapshot)), payload)).contains("4");
            assertThat(payloadReads).hasValue(1);
            for (int asked = 0; asked < 50; asked++) {
                assertThat(texts.cachedVersion(snapshot.key(), key -> Optional.of(header),
                        key -> Optional.of(stored(snapshot)), payload)).contains("4");
            }
            assertThat(payloadReads).as("im Index: nur der Stand ohne Payload").hasValue(1);
        }
    }

    /** Eine Payload ohne Lesetext führt der Index nie; sie wird trotzdem nur einmal gelesen, bis sie sich ändert. */
    @Test
    void aPayloadWithoutTextIsReadOnceUntilItChanges() {
        try (LucenePageTextIndex index = LucenePageTextIndex.open(dir)) {
            PageTextIndexing texts = new PageTextIndexing(List.of(new ConfluenceStorageTextProjector()), index);
            PageSnapshot picture = TestSnapshots.page("wiki", "9", "DEV", null, "2",
                    new byte[] {1, 2, 3});
            PageHeader header = PageHeader.of("wiki", picture.metadata(), Instant.EPOCH);
            AtomicInteger payloadReads = new AtomicInteger();
            AtomicReference<PageSnapshot> cached = new AtomicReference<>(picture);
            Function<PageKey, Optional<PageSnapshot>> payload = key -> {
                payloadReads.incrementAndGet();
                return Optional.of(cached.get());
            };
            Function<PageKey, Optional<SnapshotRepository.StoredState>> state = key -> Optional.of(stored(cached.get()));

            for (int asked = 0; asked < 50; asked++) {
                assertThat(texts.cachedVersion(picture.key(), key -> Optional.of(header), state, payload))
                        .contains("2");
            }
            assertThat(payloadReads).as("ohne Lesetext: einmal gelesen, dann gemerkt").hasValue(1);

            // Eine neue Payload derselben Seite wird wieder gelesen: Sie könnte jetzt Text haben.
            cached.set(TestSnapshots.page("wiki", "9", "DEV", null, "3",
                    new byte[] {4, 5, 6}));
            assertThat(texts.cachedVersion(picture.key(), key -> Optional.of(header), state, payload)).contains("3");
            assertThat(payloadReads).hasValue(2);
        }
    }

    private static SnapshotRepository.StoredState stored(PageSnapshot snapshot) {
        return new SnapshotRepository.StoredState(snapshot.revision(), snapshot.payload().nativeFormat(),
                snapshot.payload().rawSha256());
    }
}
