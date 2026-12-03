package com.aresstack.spaceharvester.persistence.lucene;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.enrichment.PageTextProjector;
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

    /**
     * Ob der Index genau einen Lesetext führt, sagt sein Eintrag ohne die Payload: nur für den Text, aus dem er
     * entstand, und nur unter den Kopfdaten, mit denen er entstand.
     */
    @Test
    void theIndexSaysWhichTextItHoldsWithoutThePayload() {
        try (LucenePageTextIndex index = LucenePageTextIndex.open(dir)) {
            ConfluenceStorageTextProjector projector = new ConfluenceStorageTextProjector();
            PageTextIndexing texts = new PageTextIndexing(List.of(projector), index);
            PageSnapshot snapshot = TestSnapshots.page("wiki", "8", "DEV", null, "4", TestSnapshots.json(
                    "{\"body\":{\"storage\":{\"value\":\"<p>Nachtlauf</p>\"}}}"));
            PageSnapshot changed = TestSnapshots.page("wiki", "8", "DEV", null, "5", TestSnapshots.json(
                    "{\"body\":{\"storage\":{\"value\":\"<p>Tagschicht</p>\"}}}"));
            PageHeader header = PageHeader.of("wiki", snapshot.metadata(), Instant.EPOCH);
            String text = projector.project(snapshot).orElseThrow().inputSha256();
            String other = projector.project(changed).orElseThrow().inputSha256();
            Function<PageKey, Optional<PageHeader>> headers = key -> Optional.of(header);

            assertThat(texts.holds(snapshot.key(), text, headers)).as("noch nicht indiziert").isFalse();
            texts.index(snapshot, header.metadata());
            texts.flush();

            assertThat(texts.holds(snapshot.key(), text, headers)).isTrue();
            assertThat(texts.holds(snapshot.key(), other, headers)).as("anderer Text").isFalse();
            assertThat(texts.holds(snapshot.key(), null, headers)).isFalse();
            assertThat(texts.holds(snapshot.key(), text, key -> Optional.empty())).as("ohne Kopfdaten").isFalse();
            assertThat(texts.holds(new PageKey("wiki", "9"), text, headers)).as("andere Seite").isFalse();
            PageHeader renamed = PageHeader.of("wiki", TestSnapshots.page("wiki", "8", "OPS", null, "4",
                    TestSnapshots.json("{}")).metadata(), Instant.EPOCH);
            assertThat(texts.holds(snapshot.key(), text, key -> Optional.of(renamed)))
                    .as("verschoben, aber noch nicht neu indiziert").isFalse();

            texts.index(changed, header.metadata());
            texts.flush();
            assertThat(texts.holds(snapshot.key(), text, headers)).as("Index führt den neuen Text").isFalse();
            assertThat(texts.holds(snapshot.key(), other, headers)).isTrue();
        }
    }

    /**
     * Eine Seite, die der Index nicht führt, wird bei jeder Frage wieder gelesen: Ihr Lesetext kann ohne neue Payload
     * entstehen (etwa das Transkript einer Videoseite), und die nächste Frage nimmt sie dann auf.
     */
    @Test
    void aPageWithoutTextIsIndexedOnceItsTextAppearsWithoutANewPayload() {
        try (LucenePageTextIndex index = LucenePageTextIndex.open(dir)) {
            AtomicReference<Optional<PageText>> transcript = new AtomicReference<>(Optional.empty());
            PageTextProjector projector = snapshot -> transcript.get();
            PageTextIndexing texts = new PageTextIndexing(List.of(projector), index);
            PageSnapshot video = TestSnapshots.page("wiki", "9", "DEV", null, "2", new byte[] {1, 2, 3});
            PageHeader header = PageHeader.of("wiki", video.metadata(), Instant.EPOCH);
            Function<PageKey, Optional<SnapshotRepository.StoredState>> state = key -> Optional.of(stored(video));

            assertThat(texts.cachedVersion(video.key(), key -> Optional.of(header), state,
                    key -> Optional.of(video))).contains("2");
            assertThat(index.search("nachtlauf", Set.of("wiki"), SearchSpaces.all(), 10)).isEmpty();

            transcript.set(Optional.of(new PageText("transkript/v1", "Nachtlauf im Video", List.of())));
            assertThat(texts.cachedVersion(video.key(), key -> Optional.of(header), state,
                    key -> Optional.of(video))).contains("2");
            assertThat(index.search("nachtlauf", Set.of("wiki"), SearchSpaces.all(), 10))
                    .extracting(PageTextIndex.Match::pageId).containsExactly("9");
        }
    }

    private static SnapshotRepository.StoredState stored(PageSnapshot snapshot) {
        return new SnapshotRepository.StoredState(snapshot.revision(), snapshot.payload().nativeFormat());
    }
}
