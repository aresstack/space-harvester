package com.aresstack.spaceharvester.application.enrichment;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.assets.DocumentKey;
import com.aresstack.spaceharvester.application.assets.PartId;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Vertrag jeder {@link EnrichmentStore}-Umsetzung; Umsetzungen erben und liefern eine leere Ablage. */
public abstract class EnrichmentStoreContract {

    private static final PageKey PAGE = new PageKey("wiki", "101");
    private static final PageKey OTHER = new PageKey("wiki", "102");

    protected abstract EnrichmentStore store();

    @Test
    void anUnknownPageHasNoResults() {
        assertThat(store().find(PAGE)).isEmpty();
    }

    @Test
    void resultsAreReturnedByProcessorIdAndReplacedPerProcessor() {
        EnrichmentStore store = store();
        store.save(ok(PAGE, "outline", "1", "{\"words\":1}"));
        store.save(ok(PAGE, "acronyms", "1", "{\"acronyms\":[]}"));
        Enrichment replaced = ok(PAGE, "outline", "2", "{\"words\":2}");
        store.save(replaced);

        assertThat(store.find(PAGE)).extracting(Enrichment::processorId).containsExactly("acronyms", "outline");
        assertThat(store.find(PAGE).get(1)).isEqualTo(replaced);
    }

    /** Ein Ergebnis allein: dasselbe wie in der Liste der Seite, nie das eines Dokuments oder einer anderen Seite. */
    @Test
    void oneResultOfAPageIsFoundByItsProcessor() {
        EnrichmentStore store = store();
        Enrichment outline = ok(PAGE, "outline", "1", "{\"words\":1}");
        Enrichment passages = ok(PAGE, "passages", "1", "{\"page\":true}");
        store.save(outline);
        store.save(passages);
        store.save(ok(OTHER, "acronyms", "1", "{}"));
        store.save(document(DocumentKey.attachment(PAGE, "a1"), 0, "navigation"));

        assertThat(store.find(PAGE, "passages")).contains(passages);
        assertThat(store.find(PAGE, "outline")).contains(outline);
        assertThat(store.find(PAGE, "acronyms")).as("nur auf der anderen Seite").isEmpty();
        assertThat(store.find(PAGE, "navigation")).as("nur am Anhang").isEmpty();
        assertThat(store.find(new PageKey("wiki", "999"), "outline")).isEmpty();
    }

    /** Der Stand ist das Ergebnis ohne seine Payload, für Seiten wie für Abschnitte von Dokumenten. */
    @Test
    void theStateOfAResultIsTheResultWithoutItsPayload() {
        EnrichmentStore store = store();
        Enrichment failed = new Enrichment(PAGE, "embedding", "m@1", "sha256:" + "a".repeat(64), null,
                Enrichment.Status.FAILED, "{}", List.of(), Enrichments.PROCESSOR_ERROR,
                Instant.parse("2026-10-16T21:00:00Z"));
        Enrichment outline = ok(PAGE, "outline", "3", "{\"words\":1}");
        DocumentKey part = DocumentKey.attachment(PAGE, "a1").child(new PartId.Content("ab".repeat(32), 1));
        Enrichment section = new Enrichment(PAGE, "embedding", "m@1", "sha256:" + "b".repeat(64), "7",
                Enrichment.Status.OK, embedding(new float[][] {{1, 0}}), List.of("w"), null,
                Instant.parse("2026-11-13T12:00:00Z"), part, 2, "tika|1");
        store.save(failed);
        store.save(outline);
        store.save(section);
        store.save(document(part, 3, "passages"));

        assertThat(store.findState(PAGE, "embedding")).contains(EnrichmentStore.State.of(failed));
        assertThat(store.findState(PAGE, "outline")).contains(EnrichmentStore.State.of(outline));
        assertThat(store.findState(PAGE, "passages")).as("nur am Dokument").isEmpty();
        assertThat(store.findState(OTHER, "outline")).isEmpty();
        assertThat(store.findState(part, 2, "embedding")).contains(EnrichmentStore.State.of(section));
        assertThat(store.findState(part, 3, "embedding")).as("anderer Abschnitt").isEmpty();
        assertThat(store.findState(part, 2, "passages")).as("anderer Prozessor").isEmpty();
        assertThat(store.findState(DocumentKey.attachment(PAGE, "a1"), 2, "embedding")).as("der Anhang selbst")
                .isEmpty();
        assertThat(store.findState(DocumentKey.page(PAGE), 0, "outline")).contains(EnrichmentStore.State.of(outline));
    }

    @Test
    void theResultsOfOneProcessorOfADocumentComeBySection() {
        EnrichmentStore store = store();
        DocumentKey attachment = DocumentKey.attachment(PAGE, "a1");
        Enrichment second = document(attachment, 1, "passages");
        Enrichment first = document(attachment, 0, "passages");
        store.save(second);
        store.save(first);
        store.save(document(attachment, 0, "embedding"));
        store.save(document(DocumentKey.attachment(PAGE, "a2"), 0, "passages"));
        store.save(ok(PAGE, "passages", "1", "{\"page\":true}"));

        assertThat(store.find(attachment, "passages")).containsExactly(first, second);
        assertThat(store.find(attachment, "navigation")).isEmpty();
        assertThat(store.find(DocumentKey.page(PAGE), "passages")).extracting(Enrichment::payloadJson)
                .containsExactly("{\"page\":true}");
    }

    /**
     * Das ähnlichste Stück ist dasselbe, das sich aus den Payloads ergibt ({@code EmbeddedChunks}), mit derselben
     * Ähnlichkeit: nur die Seite selbst, nur diese Prozessorversion, nur erfolgreiche Ergebnisse, das frühere Stück
     * bei Gleichstand.
     */
    @Test
    void theBestChunkOfAPageIsTheOneItsPayloadYields() {
        EnrichmentStore store = store();
        store.save(embedded(PAGE, DocumentKey.page(PAGE), 0, "m@1", null,
                new float[][] {{1, 2, 2}, {0, 3, 4}, {0, 6, 8}, {0, 0, 0}, {5, 0, 0}}));
        store.save(embedded(OTHER, DocumentKey.page(OTHER), 0, "m@1", null, new float[][] {{0, 0, 1}}));
        store.save(embedded(PAGE, DocumentKey.attachment(PAGE, "a1"), 0, "m@1", null, new float[][] {{0, 0, 1}}));
        float[] query = {0, 0.6f, 0.8f};

        EnrichmentStore.EmbeddedChunk best = store.bestChunk(PAGE, "m@1", query).orElseThrow();

        assertThat(best).isEqualTo(fromPayloads(store).ofPage(PAGE, "m@1", query).orElseThrow());
        assertThat(best.charStart()).as("das frühere von zwei gleich ähnlichen Stücken").isEqualTo(10);
        assertThat(best.similarity()).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(best.result()).isEqualTo(store.findState(PAGE, "embedding").orElseThrow());
        assertThat(store.bestChunk(PAGE, "m@2", query)).as("andere Prozessorversion").isEmpty();
        assertThat(store.bestChunk(PAGE, "m@1", new float[] {1, 0})).as("andere Dimension").isEmpty();
        assertThat(store.bestChunk(new PageKey("wiki", "999"), "m@1", query)).isEmpty();
    }

    @Test
    void aFailedOrReplacedEmbeddingYieldsNoChunkOfItsOldVectors() {
        EnrichmentStore store = store();
        store.save(embedded(PAGE, DocumentKey.page(PAGE), 0, "m@1", null, new float[][] {{0, 0, 1}}));
        store.save(new Enrichment(PAGE, "embedding", "m@1", "sha256:" + "e".repeat(64), "2",
                Enrichment.Status.FAILED, "{}", List.of(), Enrichments.PROCESSOR_ERROR,
                Instant.parse("2026-11-13T12:00:00Z")));

        assertThat(store.bestChunk(PAGE, "m@1", new float[] {0, 0, 1})).isEmpty();
    }

    @Test
    void theBestChunkOfTheDocumentsOfAPageIsTheOneTheirPayloadsYield() {
        EnrichmentStore store = store();
        DocumentKey first = DocumentKey.attachment(PAGE, "a1");
        DocumentKey part = DocumentKey.attachment(PAGE, "a2").child(new PartId.Content("ab".repeat(32), 1));
        DocumentKey local = DocumentKey.localOriginal(PAGE);
        store.save(embedded(PAGE, DocumentKey.page(PAGE), 0, "m@1", null, new float[][] {{0, 0, 1}}));
        store.save(embedded(PAGE, first, 0, "m@1", "tika|1", new float[][] {{1, 0, 0}, {0, 1, 1}}));
        store.save(embedded(PAGE, first, 1, "m@1", "tika|1", new float[][] {{0, 1, 2}}));
        store.save(embedded(PAGE, part, 4, "m@1", "tika|1", new float[][] {{1, 1, 1}, {0, 1, 3}}));
        store.save(embedded(PAGE, part, 5, "m@2", "tika|1", new float[][] {{0, 0, 1}}));
        store.save(embedded(PAGE, local, 0, "m@1", "alt|1", new float[][] {{0, 0.01f, 1}}));
        store.save(embedded(OTHER, DocumentKey.attachment(OTHER, "b1"), 0, "m@1", "tika|1",
                new float[][] {{0, 0, 1}}));
        float[] query = {0, 0, 1};
        java.util.function.Predicate<EnrichmentStore.State> all = state -> true;
        java.util.function.Predicate<EnrichmentStore.State> withoutLocal = state -> !state.document()
                .localOriginal();
        java.util.function.Predicate<EnrichmentStore.State> onlyFirst = state -> state.document().equals(first);

        assertThat(store.bestDocumentChunk(PAGE, "m@1", query, all))
                .isEqualTo(fromPayloads(store).ofDocuments(PAGE, "m@1", query, all));
        assertThat(store.bestDocumentChunk(PAGE, "m@1", query, all).orElseThrow().result().document())
                .as("die Seite selbst zählt nicht, das lokale Original ist am ähnlichsten").isEqualTo(local);
        EnrichmentStore.EmbeddedChunk attached = store.bestDocumentChunk(PAGE, "m@1", query, withoutLocal)
                .orElseThrow();
        assertThat(attached).isEqualTo(fromPayloads(store).ofDocuments(PAGE, "m@1", query, withoutLocal)
                .orElseThrow());
        assertThat(attached.result()).isEqualTo(store.findState(part, 4, "embedding").orElseThrow());
        assertThat(attached.charStart()).as("zweites Stück des Abschnitts").isEqualTo(10);
        assertThat(store.bestDocumentChunk(PAGE, "m@1", query, onlyFirst))
                .isEqualTo(fromPayloads(store).ofDocuments(PAGE, "m@1", query, onlyFirst));
        assertThat(store.bestDocumentChunk(PAGE, "m@1", query, onlyFirst).orElseThrow().result().section())
                .isEqualTo(1);
        assertThat(store.bestDocumentChunk(PAGE, "m@1", query, state -> false)).isEmpty();
        assertThat(store.bestDocumentChunk(PAGE, "m@3", query, all)).isEmpty();
        assertThat(store.bestDocumentChunk(OTHER, "m@2", query, all)).isEmpty();
    }

    /** Der Weg über die Payloads, an dem sich jede Ablage misst. */
    private interface FromPayloads {
        java.util.Optional<EnrichmentStore.EmbeddedChunk> ofPage(PageKey key, String version, float[] query);

        java.util.Optional<EnrichmentStore.EmbeddedChunk> ofDocuments(PageKey key, String version, float[] query,
                java.util.function.Predicate<EnrichmentStore.State> accepted);
    }

    private static FromPayloads fromPayloads(EnrichmentStore store) {
        return new FromPayloads() {
            @Override
            public java.util.Optional<EnrichmentStore.EmbeddedChunk> ofPage(PageKey key, String version,
                                                                            float[] query) {
                return com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddedChunks.ofPage(store,
                        key, version, query);
            }

            @Override
            public java.util.Optional<EnrichmentStore.EmbeddedChunk> ofDocuments(PageKey key, String version,
                    float[] query, java.util.function.Predicate<EnrichmentStore.State> accepted) {
                return com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddedChunks.ofDocuments(
                        store, key, version, query, accepted);
            }
        };
    }

    /** Ein Embedding-Ergebnis mit einem Stück je Vektor; das Stück {@code i} beginnt bei Zeichen {@code 10 * i}. */
    private static Enrichment embedded(PageKey key, DocumentKey document, int section, String version,
                                       String extraction, float[][] vectors) {
        return new Enrichment(key, "embedding", version, "sha256:" + "c".repeat(64), "7", Enrichment.Status.OK,
                embedding(vectors), List.of(), null, Instant.parse("2026-11-13T12:00:00Z"), document, section,
                extraction);
    }

    private static String embedding(float[][] vectors) {
        StringBuilder json = new StringBuilder("{\"model\":\"m\",\"dimensions\":").append(vectors[0].length)
                .append(",\"chunks\":[");
        for (int i = 0; i < vectors.length; i++) {
            json.append(i == 0 ? "" : ",").append("{\"charStart\":").append(10 * i).append(",\"charEnd\":")
                    .append(10 * i + 10).append(",\"section\":null,\"vector\":[");
            for (int d = 0; d < vectors[i].length; d++) {
                json.append(d == 0 ? "" : ",").append(vectors[i][d]);
            }
            json.append("]}");
        }
        return json.append("]}").toString();
    }

    @Test
    void everyFieldSurvivesARoundTrip() {
        EnrichmentStore store = store();
        Enrichment failed = new Enrichment(PAGE, "acronyms", "1", "sha256:" + "a".repeat(64), null,
                Enrichment.Status.FAILED, "{}", List.of(), Enrichments.PROCESSOR_ERROR,
                Instant.parse("2026-10-16T21:00:00Z"));
        Enrichment ok = new Enrichment(PAGE, "outline", "3", "sha256:" + "b".repeat(64), "7",
                Enrichment.Status.OK, "{\"text\":\"Ä \\\" \\n\"}", List.of("eins", "zwei"), null,
                Instant.parse("2026-10-16T21:00:00.123456Z"));
        store.save(failed);
        store.save(ok);

        assertThat(store.find(PAGE)).containsExactly(failed, ok);
    }

    @Test
    void removingAPageLeavesOtherPagesAlone() {
        EnrichmentStore store = store();
        store.save(ok(PAGE, "outline", "1", "{}"));
        store.save(ok(OTHER, "outline", "1", "{}"));
        store.save(ok(new PageKey("other", "101"), "outline", "1", "{}"));

        store.removeAll(PAGE);

        assertThat(store.find(PAGE)).isEmpty();
        assertThat(store.find(OTHER)).hasSize(1);
        assertThat(store.find(new PageKey("other", "101"))).hasSize(1);
    }

    @Test
    void resultsOfDocumentsStayApartFromTheirPage() {
        // ADR 0026, Punkt 10: Ergebnisse hängen am Dokument; find(PageKey) bleibt bei der Seite selbst.
        EnrichmentStore store = store();
        DocumentKey attachment = DocumentKey.attachment(PAGE, "att/1 ~@#");
        DocumentKey part = attachment.child(new PartId.Content("ab".repeat(32), 1));
        Enrichment page = ok(PAGE, "passages", "1", "{\"page\":true}");
        Enrichment second = document(attachment, 1, "passages");
        Enrichment first = document(attachment, 0, "passages");
        Enrichment navigation = document(attachment, 0, "navigation");
        Enrichment inPart = document(part, 0, "passages");
        store.save(page);
        store.save(second);
        store.save(first);
        store.save(navigation);
        store.save(inPart);

        assertThat(store.find(PAGE)).containsExactly(page);
        assertThat(store.find(DocumentKey.page(PAGE))).containsExactly(page);
        assertThat(store.find(attachment)).containsExactly(navigation, first, second);
        assertThat(store.find(part)).singleElement().satisfies(result -> {
            assertThat(result).isEqualTo(inPart);
            assertThat(result.document().part()).isEqualTo(part.part());
            assertThat(result.document().attachmentId()).contains("att/1 ~@#");
        });
        // Ersetzt wird je Dokument, Abschnitt und Prozessor.
        Enrichment replaced = new Enrichment(PAGE, "passages", "2", "sha256:" + "e".repeat(64), null,
                Enrichment.Status.OK, "{\"neu\":true}", List.of(), null, Instant.parse("2026-11-13T13:00:00Z"),
                attachment, 1);
        store.save(replaced);
        assertThat(store.find(attachment)).containsExactly(navigation, first, replaced);
    }

    @Test
    void removingDocumentsRemovesExactlyWhatBelongsToThem() {
        EnrichmentStore store = store();
        DocumentKey attachment = DocumentKey.attachment(PAGE, "a1");
        DocumentKey part = attachment.child(new PartId.Content("ab".repeat(32), 1));
        DocumentKey other = DocumentKey.attachment(PAGE, "a2");
        Enrichment page = ok(PAGE, "passages", "1", "{}");
        store.save(page);
        store.save(document(attachment, 0, "passages"));
        store.save(document(part, 0, "passages"));
        store.save(document(other, 0, "passages"));
        store.save(document(other, 0, "embedding"));

        store.removeDocument(part);
        assertThat(store.find(part)).isEmpty();
        assertThat(store.find(attachment)).hasSize(1);

        store.save(document(part, 0, "passages"));
        store.removeDocument(attachment);
        assertThat(store.find(attachment)).as("der Anhang samt seinen Teilen").isEmpty();
        assertThat(store.find(part)).isEmpty();
        assertThat(store.find(other)).hasSize(2);
        assertThat(store.find(PAGE)).containsExactly(page);

        store.remove(PAGE, "embedding");
        assertThat(store.find(other)).extracting(Enrichment::processorId).containsExactly("passages");

        store.removeDocument(DocumentKey.page(PAGE));
        assertThat(store.find(PAGE)).isEmpty();
        assertThat(store.find(other)).as("nur die Seite selbst").hasSize(1);

        store.save(page);
        store.removeAll(PAGE);
        assertThat(store.find(PAGE)).isEmpty();
        assertThat(store.find(other)).as("die Seite samt ihren Dokumenten").isEmpty();
    }

    @Test
    void documentsOfAPageAreFoundTogetherAndSectionsRemovedOneByOne() {
        EnrichmentStore store = store();
        DocumentKey attachment = DocumentKey.attachment(PAGE, "a1");
        DocumentKey part = attachment.child(new PartId.Content("ab".repeat(32), 1));
        DocumentKey elsewhere = DocumentKey.attachment(OTHER, "a1");
        store.save(ok(PAGE, "outline", "1", "{}"));
        store.save(document(attachment, 0, "outline"));
        store.save(document(attachment, 1, "outline"));
        store.save(document(attachment, 1, "passages"));
        store.save(document(part, 0, "outline"));
        store.save(document(elsewhere, 0, "outline"));

        assertThat(store.findDocuments(PAGE)).as("ohne die Seite selbst und ohne andere Seiten")
                .extracting(Enrichment::document, Enrichment::section, Enrichment::processorId)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple(attachment, 0, "outline"),
                        org.assertj.core.groups.Tuple.tuple(attachment, 1, "outline"),
                        org.assertj.core.groups.Tuple.tuple(attachment, 1, "passages"),
                        org.assertj.core.groups.Tuple.tuple(part, 0, "outline"));

        store.removeSection(attachment, 1);
        assertThat(store.find(attachment)).extracting(Enrichment::section).containsExactly(0);
        assertThat(store.find(part)).hasSize(1);
        assertThat(store.find(PAGE)).hasSize(1);
        assertThat(store.findDocuments(OTHER)).hasSize(1);
    }

    /**
     * Die Stände sind genau die Ergebnisse ohne ihre Payload, in derselben Folge: je Seite, je Dokument, über alle
     * Dokumente einer Seite und je Anhang samt seinen enthaltenen Dateien.
     */
    @Test
    void theStatesAreTheResultsWithoutTheirPayloads() {
        EnrichmentStore store = store();
        DocumentKey attachment = DocumentKey.attachment(PAGE, "a1");
        DocumentKey part = attachment.child(new PartId.Content("ab".repeat(32), 1));
        DocumentKey other = DocumentKey.attachment(PAGE, "a2");
        DocumentKey local = DocumentKey.localOriginal(PAGE);
        DocumentKey localPart = local.child(new PartId.Content("cd".repeat(32), 1));
        DocumentKey elsewhere = DocumentKey.attachment(OTHER, "a1");
        store.save(ok(PAGE, "passages", "1", "{\"page\":true}"));
        store.save(ok(PAGE, "outline", "1", "{}"));
        store.save(document(attachment, 1, "passages"));
        store.save(document(attachment, 0, "passages"));
        store.save(document(attachment, 0, "embedding"));
        store.save(document(part, 0, "passages"));
        store.save(document(other, 0, "passages"));
        store.save(document(local, 0, "passages"));
        store.save(document(localPart, 2, "navigation"));
        store.save(document(elsewhere, 0, "passages"));

        assertThat(store.findStates(PAGE)).isEqualTo(states(store.find(PAGE)));
        assertThat(store.findStates(PAGE)).extracting(EnrichmentStore.State::processorId)
                .containsExactly("outline", "passages");
        assertThat(store.findStates(OTHER)).isEmpty();
        assertThat(store.findStates(DocumentKey.page(PAGE))).isEqualTo(states(store.find(PAGE)));
        assertThat(store.findStates(attachment)).isEqualTo(states(store.find(attachment))).hasSize(3);
        assertThat(store.findStates(part)).isEqualTo(states(store.find(part))).hasSize(1);
        assertThat(store.findStates(DocumentKey.attachment(PAGE, "fehlt"))).isEmpty();
        assertThat(store.findDocumentStates(PAGE)).isEqualTo(states(store.findDocuments(PAGE))).hasSize(7);
        assertThat(store.findDocumentStates(new PageKey("wiki", "999"))).isEmpty();

        assertThat(store.findStatesWithin(attachment)).as("der Anhang samt seiner enthaltenen Datei")
                .containsExactlyInAnyOrderElementsOf(states(java.util.stream.Stream.concat(
                        store.find(attachment).stream(), store.find(part).stream()).toList()));
        assertThat(store.findStatesWithin(part)).as("eine enthaltene Datei steht für ihren Anhang")
                .containsExactlyInAnyOrderElementsOf(store.findStatesWithin(attachment));
        assertThat(store.findStatesWithin(other)).isEqualTo(states(store.find(other)));
        assertThat(store.findStatesWithin(local)).as("das lokale Original samt seinen Teilen")
                .containsExactlyInAnyOrderElementsOf(states(java.util.stream.Stream.concat(
                        store.find(local).stream(), store.find(localPart).stream()).toList()));
        assertThat(store.findStatesWithin(elsewhere)).isEqualTo(states(store.find(elsewhere)));
        assertThat(store.findStatesWithin(DocumentKey.attachment(PAGE, "fehlt"))).isEmpty();

        store.removeDocument(attachment);
        assertThat(store.findStatesWithin(attachment)).isEmpty();
        assertThat(store.findDocumentStates(PAGE)).isEqualTo(states(store.findDocuments(PAGE))).hasSize(3);
    }

    @Test
    void theResultsOfOneSectionOfADocumentComeWithoutTheOtherSections() {
        EnrichmentStore store = store();
        DocumentKey attachment = DocumentKey.attachment(PAGE, "a1");
        DocumentKey part = attachment.child(new PartId.Content("ab".repeat(32), 1));
        Enrichment passages = document(attachment, 1, "passages");
        Enrichment embedding = document(attachment, 1, "embedding");
        Enrichment page = ok(PAGE, "passages", "1", "{\"page\":true}");
        store.save(passages);
        store.save(embedding);
        store.save(document(attachment, 0, "passages"));
        store.save(document(part, 1, "passages"));
        store.save(page);

        assertThat(store.find(attachment, 1)).containsExactly(embedding, passages);
        assertThat(store.find(attachment, 2)).isEmpty();
        assertThat(store.find(DocumentKey.page(PAGE), 0)).containsExactly(page);
        assertThat(store.find(DocumentKey.page(PAGE), 1)).isEmpty();
        assertThat(store.find(attachment, 1, "passages")).contains(passages);
        assertThat(store.find(attachment, 1, "navigation")).as("anderer Prozessor").isEmpty();
        assertThat(store.find(attachment, 2, "passages")).as("anderer Abschnitt").isEmpty();
        assertThat(store.find(part, 1, "embedding")).as("anderes Dokument").isEmpty();
        assertThat(store.find(DocumentKey.page(PAGE), 0, "passages")).contains(page);
        assertThat(store.find(DocumentKey.page(PAGE), 1, "passages")).isEmpty();
    }

    private static List<EnrichmentStore.State> states(List<Enrichment> results) {
        return results.stream().map(EnrichmentStore.State::of).toList();
    }

    @Test
    void pagesWithListsOnlyPagesOfThatProcessorWithoutDocuments() {
        EnrichmentStore store = store();
        assertThat(store.pagesWith("check")).isEmpty();
        store.save(ok(PAGE, "check", "1", "{}"));
        store.save(ok(PAGE, "outline", "1", "{}"));
        store.save(ok(OTHER, "outline", "1", "{}"));
        store.save(document(DocumentKey.attachment(OTHER, "a1"), 0, "check"));
        var foreign = new PageKey("wiki-other", PAGE.pageId());
        store.save(ok(foreign, "check", "1", "{}"));
        store.flush();

        assertThat(store.pagesWith("wiki", "check")).containsExactly(PAGE);
        assertThat(store.pagesWith("wiki-other", "check")).containsExactly(foreign);
        assertThat(store.pagesWith("wiki-missing", "check")).isEmpty();
        assertThat(store.pagesWith("check")).containsExactlyInAnyOrder(PAGE, foreign);
        assertThat(store.pagesWith("outline")).containsExactlyInAnyOrder(PAGE, OTHER);

        store.remove(PAGE, "check");
        store.flush();
        assertThat(store.pagesWith("wiki", "check")).isEmpty();
        assertThat(store.pagesWith("check")).containsExactly(foreign);
    }

    private static Enrichment document(DocumentKey document, int section, String processor) {
        return new Enrichment(document.page(), processor, "1", "sha256:" + "d".repeat(64), null, Enrichment.Status.OK,
                "{\"section\":" + section + "}", List.of(), null, Instant.parse("2026-11-13T12:00:00Z"), document,
                section);
    }

    private static Enrichment ok(PageKey key, String processor, String version, String payload) {
        return new Enrichment(key, processor, version, "sha256:" + "0".repeat(64), "1", Enrichment.Status.OK,
                payload, List.of(), null, Instant.parse("2026-10-16T21:00:00Z"));
    }
}
