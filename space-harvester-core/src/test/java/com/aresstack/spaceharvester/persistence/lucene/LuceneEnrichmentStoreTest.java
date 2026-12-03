package com.aresstack.spaceharvester.persistence.lucene;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentStore;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentStoreContract;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.facts.FactStoreContract;
import com.aresstack.spaceharvester.application.facts.FactTestResults;
import com.aresstack.spaceharvester.application.facts.FactTypes;
import com.aresstack.spaceharvester.application.facts.MetadataFact;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingIndex;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingIndexContract;
import com.aresstack.spaceharvester.application.terms.TermIndex;
import com.aresstack.spaceharvester.application.terms.TermIndexContract;
import com.aresstack.spaceharvester.application.terms.TermPayload;
import com.aresstack.spaceharvester.application.terms.TermPosting;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.SegmentInfos;
import org.apache.lucene.store.FSDirectory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LuceneEnrichmentStoreTest extends EnrichmentStoreContract {

    @TempDir
    Path directory;

    private LuceneEnrichmentStore store;

    @BeforeEach
    void open() {
        store = LuceneEnrichmentStore.open(directory);
    }

    @AfterEach
    void close() {
        store.close();
    }

    @Override
    protected EnrichmentStore store() {
        return store;
    }

    @Test
    void localDocumentSectionsKeepTheirIdentityAcrossReopeningAndDoNotDeleteRealAttachments() {
        var page = new PageKey("files", "local");
        var local = com.aresstack.spaceharvester.application.assets.DocumentKey.localOriginal(page);
        var attachment = com.aresstack.spaceharvester.application.assets.DocumentKey.attachment(page, "a1");
        for (var document : List.of(local, attachment)) {
            store.save(new Enrichment(page, "test", "1", "hash", "revision", Enrichment.Status.OK,
                    "{}", List.of(), null, Instant.EPOCH, document, 2, "basis"));
        }
        store.close();
        store = LuceneEnrichmentStore.open(directory);
        assertThat(store.find(local)).singleElement().satisfies(result -> {
            assertThat(result.document()).isEqualTo(local);
            assertThat(result.section()).isEqualTo(2);
        });
        assertThat(store.find(page)).isEmpty();
        store.removeDocument(local);
        assertThat(store.find(local)).isEmpty();
        assertThat(store.find(attachment)).hasSize(1);
    }

    @Nested
    class AsEmbeddingIndex extends EmbeddingIndexContract {

        @Override
        protected EnrichmentStore store() {
            return store;
        }

        @Override
        protected EmbeddingIndex index() {
            return store;
        }

        @Test
        void vectorsSurviveReopening() {
            store.save(embedding(NIGHT, VERSION, "[1,0,0]"));
            store.close();

            store = LuceneEnrichmentStore.open(directory);

            assertThat(store.nearest("wiki", VERSION, new float[] {1, 0, 0}, 1))
                    .extracting(EmbeddingIndex.ChunkHit::page).containsExactly(NIGHT);
        }

        /** Angelo 26.11.2026 (docs/grenzen.md): Vektoren mit mehr als 1024 Dimensionen, etwa 3072, werden gefunden. */
        @Test
        void vectorsWithMoreThan1024DimensionsAreIndexedAndFoundAfterReopening() {
            int dimensions = 3072;
            float[] query = new float[dimensions];
            query[dimensions - 1] = 1;
            String payload = "{\"model\":\"test-model\",\"dimensions\":" + dimensions + ",\"chunks\":[{\"charStart\":0,"
                    + "\"charEnd\":10,\"section\":null,\"vector\":[" + "0,".repeat(dimensions - 1) + "1]}]}";
            Enrichment wide = embedding(NIGHT, VERSION, "[1,0,0]");
            store.save(new Enrichment(wide.key(), wide.processorId(), wide.processorVersion(), wide.inputSha256(),
                    "2", Enrichment.Status.OK, payload, java.util.List.of(), null, wide.computedAt()));
            store.close();

            store = LuceneEnrichmentStore.open(directory);

            assertThat(store.nearest("wiki", VERSION, query, 1)).extracting(EmbeddingIndex.ChunkHit::page)
                    .containsExactly(NIGHT);
        }
    }

    @Nested
    class AsTermIndex extends TermIndexContract {

        @Override
        protected EnrichmentStore store() {
            return store;
        }

        @Override
        protected TermIndex index() {
            return store;
        }

        @Test
        void termsSurviveReopeningAndLeaveWithTheirSource() {
            store.save(terms(A1, "1", payload(term("Beleg", "noun", null, 0, 5))));
            store.save(terms(B1, "1", payload(term("Beleg", "noun", null, 0, 5))));
            store.close();

            store = LuceneEnrichmentStore.open(directory);
            store.removeSource("wiki-a");

            assertThat(store.postings(new TermIndex.Filter(BOTH, null, null, null, "1"), null, false, 10))
                    .extracting(posting -> posting.page()).containsExactly(B1);
        }
    }

    @Nested
    class AsFactStore extends FactStoreContract {

        @Override
        protected EnrichmentStore store() {
            return store;
        }

        @Test
        void factsSurviveReopeningAndGoWithTheirSource() {
            store.save(FactTestResults.acronyms(NIGHT, FactTestResults.TEXT));
            store.save(FactTestResults.acronyms(FILE, FactTestResults.TEXT));
            store.close();

            store = LuceneEnrichmentStore.open(directory);
            assertThat(store.factsOf(NIGHT)).hasSize(2);

            store.removeSource("wiki");
            assertThat(store.factsOf(NIGHT)).isEmpty();
            assertThat(store.factsOf(FILE)).hasSize(2);
        }
    }

    @Test
    void aVersionTwoIndexGetsTheFactsOfItsResults() throws Exception {
        store.close();
        Path old = directory.resolve("v2");
        Enrichment acronyms = FactTestResults.acronyms(new PageKey("wiki", "101"), FactTestResults.TEXT);
        try (FSDirectory dir = FSDirectory.open(old);
                IndexWriter writer = new IndexWriter(dir, new IndexWriterConfig(new StandardAnalyzer()))) {
            Document doc = v1Document("acronyms", acronyms.payloadJson());
            doc.removeFields("processorVersion");
            doc.removeFields("inputSha256");
            doc.add(new StoredField("processorVersion", acronyms.processorVersion()));
            doc.add(new StoredField("inputSha256", acronyms.inputSha256()));
            writer.addDocument(doc);
            writer.setLiveCommitData(Map.of(PageCacheSchema.SCHEMA_KEY, LuceneEnrichmentStore.VERSION_2).entrySet());
            writer.commit();
        }

        store = LuceneEnrichmentStore.open(old);

        assertThat(store.factsOf(new PageKey("wiki", "101"))).extracting(MetadataFact::type)
                .containsExactly(FactTypes.ACRONYM_CANDIDATE, FactTypes.ACRONYM_DEFINITION);
        store.close();
        store = LuceneEnrichmentStore.open(old);
        assertThat(store.factsOf(new PageKey("wiki", "101"))).hasSize(2);
    }

    @Test
    void aVersionThreeIndexGetsTheFactsOfItsRelations() throws Exception {
        store.close();
        Path old = directory.resolve("v3");
        Enrichment relations = FactTestResults.relations(new PageKey("wiki", "101"), FactTestResults.RELATIONS);
        try (FSDirectory dir = FSDirectory.open(old);
                IndexWriter writer = new IndexWriter(dir, new IndexWriterConfig(new StandardAnalyzer()))) {
            Document doc = v1Document("relations", relations.payloadJson());
            doc.removeFields("processorVersion");
            doc.removeFields("inputSha256");
            doc.add(new StoredField("processorVersion", relations.processorVersion()));
            doc.add(new StoredField("inputSha256", relations.inputSha256()));
            writer.addDocument(doc);
            writer.setLiveCommitData(Map.of(PageCacheSchema.SCHEMA_KEY, LuceneEnrichmentStore.VERSION_3).entrySet());
            writer.commit();
        }

        store = LuceneEnrichmentStore.open(old);

        assertThat(store.factsOf(new PageKey("wiki", "101"))).isNotEmpty()
                .extracting(MetadataFact::type).containsOnly(FactTypes.RELATION);
    }

    @Test
    void aVersionOneIndexIsUpgradedAndDropsOnlyItsEmbeddings() throws Exception {
        store.close();
        Path old = directory.resolve("v1");
        try (FSDirectory dir = FSDirectory.open(old);
                IndexWriter writer = new IndexWriter(dir, new IndexWriterConfig(new StandardAnalyzer()))) {
            writer.addDocument(v1Document("outline", "{\"words\":3}"));
            writer.addDocument(v1Document("embedding",
                    "{\"model\":\"m\",\"dimensions\":1,\"chunks\":[{\"charStart\":0,\"charEnd\":1,\"vector\":[1]}]}"));
            writer.setLiveCommitData(Map.of(PageCacheSchema.SCHEMA_KEY, LuceneEnrichmentStore.VERSION_1).entrySet());
            writer.commit();
        }

        store = LuceneEnrichmentStore.open(old);

        assertThat(store.find(new PageKey("wiki", "101"))).extracting(Enrichment::processorId)
                .containsExactly("outline");
        try (FSDirectory dir = FSDirectory.open(old)) {
            assertThat(SegmentInfos.readLatestCommit(dir).getUserData().get(PageCacheSchema.SCHEMA_KEY))
                    .isEqualTo(LuceneEnrichmentStore.VERSION);
        }
    }

    private static Document v1Document(String processorId, String payload) {
        Document doc = new Document();
        doc.add(new StringField("id", "wiki\u0000101\u0000" + processorId, Field.Store.NO));
        doc.add(new StringField("page", "wiki\u0000101", Field.Store.NO));
        doc.add(new StoredField("sourceId", "wiki"));
        doc.add(new StoredField("pageId", "101"));
        doc.add(new StoredField("processorId", processorId));
        doc.add(new StoredField("processorVersion", "1"));
        doc.add(new StoredField("inputSha256", "sha256:" + "1".repeat(64)));
        doc.add(new StoredField("status", "OK"));
        doc.add(new StoredField("payloadJson", payload));
        doc.add(new StoredField("computedAt", "2026-10-16T22:00:00Z"));
        return doc;
    }

    /**
     * Angelo 01.12.2026 (die Chat-Suche belegt 4–5 GB und viel CPU): Die Analysen der Anhänge einer Seite zu lesen
     * kostet so viel wie ihre Treffer, nicht so viel wie der ganze Index. Gemessen lief jede Abfrage mit
     * {@code Integer.MAX_VALUE} Treffern; Lucene legte dafür einen Heap über alle Dokumente des Index an, bei 1,66 Mio.
     * Dokumenten 13 MB je Seite und Suche.
     */
    @Test
    void readingTheAttachmentResultsOfAPageCostsItsHitsNotTheWholeIndex() {
        int pages = 20;
        int termsPerPage = 10_000;
        int documents = pages * termsPerPage;
        // Ein Begriff je Dokument: so wächst der Index mit wenigen Speichervorgängen.
        for (int p = 0; p < pages; p++) {
            StringBuilder terms = new StringBuilder("{\"terms\":[");
            for (int i = 0; i < termsPerPage; i++) {
                terms.append(i == 0 ? "" : ",").append("{\"term\":\"Begriff").append(i)
                        .append("\",\"normalized\":\"begriff").append(i).append("\",\"kind\":\"noun\",\"count\":1,"
                                + "\"expansion\":null,\"section\":null,\"occurrences\":[0,5]}");
            }
            store.save(new Enrichment(new PageKey("wiki", "viele-" + p), TermPayload.PROCESSOR, "1", "sha256:1", "1",
                    Enrichment.Status.OK, terms.append("]}").toString(), List.of(), null, Instant.EPOCH));
        }
        PageKey page = new PageKey("wiki", "101");
        var attachment = com.aresstack.spaceharvester.application.assets.DocumentKey.attachment(page, "a1");
        store.save(new Enrichment(page, "outline", "1", "hash", "revision", Enrichment.Status.OK, "{}", List.of(),
                null, Instant.EPOCH, attachment, 0, "basis"));
        assertThat(store.findDocuments(page)).hasSize(1);
        assertThat(store.find(attachment)).hasSize(1);

        long before = allocated();
        int found = store.findDocuments(page).size() + store.find(attachment).size();
        long used = allocated() - before;

        assertThat(found).isEqualTo(2);
        // Vorher mindestens acht Byte je Dokument des Index und Abfrage, hier also über 3 MB.
        assertThat(used).isLessThan(documents);
    }

    /**
     * Nach jeder Ernte wird je Anhang gefragt, ob seine Analysen aktuell sind (Angelo 03.12.2026: nicht alles im
     * Speicher halten). Dafür genügen die Stände; sie kosten einen Bruchteil der Ergebnisse, deren Payload bei einem
     * Embedding ein Vielfaches des Textes ist. Vorher las jede dieser Fragen alle Ergebnisse aller Anhänge der Seite.
     */
    @Test
    void theStatesOfAnAttachmentCostFarLessThanTheResultsOfItsPage() {
        PageKey page = new PageKey("wiki", "101");
        var attachment = com.aresstack.spaceharvester.application.assets.DocumentKey.attachment(page, "a1");
        var other = com.aresstack.spaceharvester.application.assets.DocumentKey.attachment(page, "a2");
        int sections = 6;
        // So groß wie das Embedding eines langen Abschnitts, aber ohne abgeleitete Vektoren, Begriffe oder Fakten:
        // gemessen wird das Lesen der gespeicherten Ergebnisse.
        StringBuilder filler = new StringBuilder("{\"filler\":\"");
        java.util.Random random = new java.util.Random(7);
        for (int i = 0; i < 2_000_000; i++) {
            filler.append((char) ('a' + random.nextInt(26)));
        }
        String payload = filler.append("\"}").toString();
        for (int section = 0; section < sections; section++) {
            for (var document : List.of(attachment, other)) {
                store.save(new Enrichment(page, "outline", "1", "hash", "revision", Enrichment.Status.OK, payload,
                        List.of(), null, Instant.EPOCH, document, section, "basis"));
            }
        }
        store.flush();
        assertThat(store.findStatesWithin(attachment)).hasSize(sections);
        assertThat(store.findDocuments(page)).hasSize(2 * sections);

        long before = allocated();
        int results = store.findDocuments(page).size();
        long whole = allocated() - before;
        before = allocated();
        int states = store.findStatesWithin(attachment).size() + store.findDocumentStates(page).size()
                + store.findStates(other).size();
        long cost = allocated() - before;

        assertThat(results).isEqualTo(2 * sections);
        assertThat(states).isEqualTo(4 * sections);
        assertThat(cost).as("Stände %d Byte, ganze Ergebnisse %d Byte", cost, whole).isLessThan(whole / 5);
    }

    /**
     * Der Stand der Synonymerkennung liest alle Schlüssel einer Quelle (Angelo 01.12.2026): auf einem Stand, in einem
     * Durchgang über das Begriffsverzeichnis, über Segmente und ersetzte Einträge hinweg in Schlüsselreihenfolge.
     */
    @Test
    void eachKeyMergesTheSegmentsInKeyOrderWithoutReplacedEntries() {
        for (int p = 0; p < 3; p++) {
            store.save(new Enrichment(new PageKey("wiki", "p" + p), TermPayload.PROCESSOR, "1", "sha256:" + p, "1",
                    Enrichment.Status.OK, manyTerms("begriff", 5), List.of(), null, Instant.EPOCH));
        }
        store.save(new Enrichment(new PageKey("andere", "p0"), TermPayload.PROCESSOR, "1", "sha256:x", "1",
                Enrichment.Status.OK, manyTerms("begriff", 5), List.of(), null, Instant.EPOCH));
        store.close();
        store = LuceneEnrichmentStore.open(directory);
        // Neu berechnet: Die alten Einträge der Seite liegen gelöscht im alten Segment.
        store.save(new Enrichment(new PageKey("wiki", "p1"), TermPayload.PROCESSOR, "1", "sha256:neu", "2",
                Enrichment.Status.OK, manyTerms("wort", 4), List.of(), null, Instant.EPOCH));
        store.close();
        store = LuceneEnrichmentStore.open(directory);
        // Ein drittes Segment mit Schlüsseln zwischen denen der anderen.
        store.save(new Enrichment(new PageKey("wiki", "p3"), TermPayload.PROCESSOR, "1", "sha256:3", "1",
                Enrichment.Status.OK, manyTerms("begriff", 3), List.of(), null, Instant.EPOCH));
        TermIndex.Filter wiki = new TermIndex.Filter(Set.of("wiki"), null, null, null, "1");
        List<TermIndex.TermKey> expected = store.keys(wiki, null, TermIndex.MAX_KEY_BATCH);
        assertThat(expected).hasSize(17).extracting(key -> key.page().pageId())
                .containsOnly("p0", "p1", "p2", "p3");

        List<TermIndex.TermKey> each = new ArrayList<>();
        store.eachKey(wiki, each::add);

        assertThat(each).containsExactlyElementsOf(expected);
        assertThat(each).extracting(TermIndex.TermKey::sortKey).isSortedAccordingTo(TermIndex.ORDER);
        assertThat(each).filteredOn(key -> key.page().pageId().equals("p1"))
                .extracting(TermIndex.TermKey::inputSha256).containsOnly("sha256:neu");
    }

    /** Alle gewollten Einträge in einem Durchgang, gespeicherte Dokumente nur für die gewollten. */
    @Test
    void eachPostingReadsTheWantedEntriesOfTheSelection() {
        for (int p = 0; p < 3; p++) {
            store.save(new Enrichment(new PageKey("wiki", "p" + p), TermPayload.PROCESSOR, "1", "sha256:" + p, "1",
                    Enrichment.Status.OK, manyTerms("begriff", 5), List.of(), null, Instant.EPOCH));
        }
        store.close();
        store = LuceneEnrichmentStore.open(directory);
        store.save(new Enrichment(new PageKey("wiki", "p1"), TermPayload.PROCESSOR, "1", "sha256:neu", "2",
                Enrichment.Status.OK, manyTerms("wort", 4), List.of(), null, Instant.EPOCH));
        TermIndex.Filter wiki = new TermIndex.Filter(Set.of("wiki"), null, null, null, "1");
        List<TermPosting> all = new ArrayList<>();
        store.eachPosting(wiki, key -> true, all::add);
        List<TermPosting> sorted = new ArrayList<>();
        String from = null;
        while (true) {
            List<TermPosting> batch = store.postings(wiki, from, false, TermIndex.MAX_BATCH);
            sorted.addAll(batch);
            if (batch.size() < TermIndex.MAX_BATCH) {
                break;
            }
            from = batch.get(batch.size() - 1).sortKey();
        }
        assertThat(all).containsExactlyInAnyOrderElementsOf(sorted).hasSize(14);

        List<TermPosting> wanted = new ArrayList<>();
        store.eachPosting(wiki, key -> key.page().pageId().equals("p1"), wanted::add);
        assertThat(wanted).hasSize(4).allSatisfy(posting -> assertThat(posting.inputSha256())
                .isEqualTo("sha256:neu"));
    }

    /** Vorher je Eintrag das ganze gespeicherte Dokument und je Stapel eine Bereichsabfrage über das Sortierfeld. */
    @Test
    void theKeysOfASourceCostFarLessThanItsEntries() {
        int pages = 4;
        int termsPerPage = 5_000;
        for (int p = 0; p < pages; p++) {
            store.save(new Enrichment(new PageKey("wiki", "viele-" + p), TermPayload.PROCESSOR, "1", "sha256:" + p,
                    "1", Enrichment.Status.OK, manyTerms("begriff", termsPerPage), List.of(), null, Instant.EPOCH));
        }
        TermIndex.Filter wiki = new TermIndex.Filter(Set.of("wiki"), null, null, null, "1");
        int[] keys = {0};
        store.eachKey(wiki, key -> keys[0]++);

        long before = allocated();
        int entries = 0;
        String from = null;
        while (true) {
            List<TermPosting> batch = store.postings(wiki, from, false, TermIndex.MAX_BATCH);
            entries += batch.size();
            if (batch.size() < TermIndex.MAX_BATCH) {
                break;
            }
            from = batch.get(batch.size() - 1).sortKey();
        }
        long postings = allocated() - before;
        keys[0] = 0;
        before = allocated();
        store.eachKey(wiki, key -> keys[0]++);
        long cost = allocated() - before;

        assertThat(entries).isEqualTo(pages * termsPerPage);
        assertThat(keys[0]).isEqualTo(entries);
        assertThat(cost).as("Schlüssel %d Byte, ganze Einträge %d Byte", cost, postings).isLessThan(postings / 3);
    }

    private static String manyTerms(String prefix, int count) {
        StringBuilder terms = new StringBuilder("{\"terms\":[");
        for (int i = 0; i < count; i++) {
            terms.append(i == 0 ? "" : ",").append("{\"term\":\"").append(prefix).append(i)
                    .append("\",\"normalized\":\"").append(prefix).append(i).append("\",\"kind\":\"noun\","
                            + "\"count\":1,\"expansion\":null,\"section\":null,\"occurrences\":[0,5]}");
        }
        return terms.append("]}").toString();
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean())
                .getCurrentThreadAllocatedBytes();
    }

    @Test
    void resultsSurviveReopening() {
        Enrichment result = result(new PageKey("wiki", "101"));
        store.save(result);
        store.close();

        store = LuceneEnrichmentStore.open(directory);

        assertThat(store.find(new PageKey("wiki", "101"))).containsExactly(result);
    }

    @Test
    void aSecondProcessCannotOpenTheSameStore() {
        assertThatThrownBy(() -> LuceneEnrichmentStore.open(directory)).isInstanceOf(PageCacheException.class)
                .hasMessageContaining("anderen Prozess");
    }

    @Test
    void anIndexInAnotherSchemaIsRefused() {
        Path jobs = directory.resolve("jobs");
        LuceneJobStore.open(jobs).close();

        assertThatThrownBy(() -> LuceneEnrichmentStore.open(jobs)).isInstanceOf(PageCacheException.class)
                .hasMessageContaining("job-store/v1");
    }

    @Test
    void aClosedStoreRefusesAccess() {
        store.close();

        assertThatThrownBy(() -> store.find(new PageKey("wiki", "101"))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void closingAfterAnInterruptedWriteReleasesTheStoreWithoutThrowing() {
        // Roter develop-Build 22.11.2026: Ein Interrupt mitten in der Datei-Ein-/Ausgabe schließt den Writer; das
        // commit beim Schließen warf danach AlreadyClosedException.
        store.save(result(new PageKey("wiki", "101")));
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(store::flush).isInstanceOf(RuntimeException.class);
        } finally {
            Thread.interrupted();
        }

        assertThatCode(store::close).doesNotThrowAnyException();
        store = LuceneEnrichmentStore.open(directory);
        store.save(result(new PageKey("wiki", "102")));
        assertThat(store.find(new PageKey("wiki", "102"))).hasSize(1);
    }

    private static Enrichment result(PageKey key) {
        return new Enrichment(key, "outline", "1", "sha256:" + "1".repeat(64), "4", Enrichment.Status.OK,
                "{\"words\":3}", List.of("Hinweis"), null, Instant.parse("2026-10-16T22:00:00Z"));
    }
}
