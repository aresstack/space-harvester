package com.aresstack.spaceharvester.application.enrichment.embedding;

import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentStore;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentStore.EmbeddedChunk;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentStore.State;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Das ähnlichste Stück aus gespeicherten Embedding-Ergebnissen, aus ihren Payloads gerechnet: die Vorgabe hinter
 * {@link EnrichmentStore#bestChunk} und {@link EnrichmentStore#bestDocumentChunk} für Ablagen ohne Vektorindex, und
 * das Maß, an dem sich eine Ablage mit Vektorindex messen lässt.
 */
public final class EmbeddedChunks {

    /** Kennung des Embedding-Prozessors ({@link EmbeddingProcessor#id()}). */
    public static final String PROCESSOR_ID = "embedding";

    private EmbeddedChunks() {
    }

    public static Optional<EmbeddedChunk> ofPage(EnrichmentStore store, PageKey key, String processorVersion,
                                                 float[] query) {
        return store.find(key, PROCESSOR_ID).filter(result -> embedded(result, processorVersion))
                .map(result -> best(result, query));
    }

    public static Optional<EmbeddedChunk> ofDocuments(EnrichmentStore store, PageKey key, String processorVersion,
                                                      float[] query, Predicate<State> accepted) {
        EmbeddedChunk best = null;
        for (Enrichment found : store.findDocuments(key)) {
            if (!PROCESSOR_ID.equals(found.processorId()) || !embedded(found, processorVersion)
                    || !accepted.test(State.of(found))) {
                continue;
            }
            EmbeddedChunk chunk = best(found, query);
            if (chunk != null && (best == null || chunk.similarity() > best.similarity())) {
                best = chunk;
            }
        }
        return Optional.ofNullable(best);
    }

    private static boolean embedded(Enrichment result, String processorVersion) {
        return result.status() == Enrichment.Status.OK && result.processorVersion().equals(processorVersion);
    }

    /** Das ähnlichste Stück eines Embedding-Ergebnisses oder {@code null}. */
    private static EmbeddedChunk best(Enrichment result, float[] query) {
        EmbeddingPayload payload;
        try {
            payload = EmbeddingPayload.parse(result.payloadJson());
        } catch (IllegalArgumentException e) {
            return null;
        }
        EmbeddedChunk best = null;
        State state = null;
        for (EmbeddingPayload.Chunk chunk : payload.chunks()) {
            float[] normalized = EmbeddingIndex.normalized(chunk.vector());
            if (normalized.length != query.length) {
                continue;
            }
            double similarity = similarity(normalized, query);
            if (Double.isNaN(similarity)) {
                continue;
            }
            if (best == null || similarity > best.similarity()) {
                state = state == null ? State.of(result) : state;
                best = new EmbeddedChunk(state, similarity, chunk.charStart(), chunk.charEnd());
            }
        }
        return best;
    }

    /**
     * Kosinusähnlichkeit eines normierten gespeicherten Vektors zum Anfragevektor, zwischen -1 und 1; keine Zahl für
     * den Nullvektor. Eine Ablage mit Vektorindex rechnet mit derselben Methode, damit beide Wege dasselbe Stück
     * wählen.
     */
    public static double similarity(float[] normalized, float[] query) {
        double dot = 0;
        double norm = 0;
        for (int d = 0; d < query.length; d++) {
            dot += (double) normalized[d] * query[d];
            norm += (double) normalized[d] * normalized[d];
        }
        return norm == 0 ? Double.NaN : Math.max(-1, Math.min(1, dot));
    }
}
