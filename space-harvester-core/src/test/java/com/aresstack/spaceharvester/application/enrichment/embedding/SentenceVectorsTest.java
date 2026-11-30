package com.aresstack.spaceharvester.application.enrichment.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.source.KnowledgeTextSegmentation;
import java.util.List;
import org.junit.jupiter.api.Test;

class SentenceVectorsTest {

    @Test
    void aSentenceGoesToTheServiceOnlyOnceEvenWhenTwoStepsEmbedIt() {
        // Angelo 30.11.2026: embedding und passages betteten jeden Satz einer Seite getrennt ein.
        FakeEmbeddingProvider provider = new FakeEmbeddingProvider("model-a", 4);
        EmbeddingProcessor processor = new EmbeddingProcessor(provider, 0, KnowledgeTextSegmentation.defaults());

        List<float[]> first = processor.current().orElseThrow().embed(List.of("Eins.", "Zwei."));
        List<float[]> second = processor.current().orElseThrow().embed(List.of("Zwei.", "Drei.", "Eins."));

        assertThat(provider.calls).containsExactly(List.of("Eins.", "Zwei."), List.of("Drei."));
        assertThat(second.get(0)).containsExactly(first.get(1));
        assertThat(second.get(2)).containsExactly(first.get(0));
    }

    @Test
    void aDerivedProcessorSharesTheVectorsAndAnotherModelNeverSeesThem() {
        FakeEmbeddingProvider provider = new FakeEmbeddingProvider("model-a", 4);
        EmbeddingProcessor base = new EmbeddingProcessor(provider, 0, KnowledgeTextSegmentation.defaults());
        EmbeddingProcessor derived = base.withPageReleases(key -> true);
        base.current().orElseThrow().embed(List.of("Eins."));
        derived.current().orElseThrow().embed(List.of("Eins."));
        assertThat(provider.calls).hasSize(1);

        FakeEmbeddingProvider other = new FakeEmbeddingProvider("model-b", 4);
        new EmbeddingProcessor(other, 0, KnowledgeTextSegmentation.defaults()).current().orElseThrow()
                .embed(List.of("Eins."));
        assertThat(other.calls).hasSize(1);
    }

    @Test
    void theOldestSentencesLeaveFirstWhenTheBudgetIsFull() {
        SentenceVectors vectors = new SentenceVectors(8);
        vectors.put("m", "a", new float[4]);
        vectors.put("m", "b", new float[4]);
        vectors.get("m", "a");
        vectors.put("m", "c", new float[4]);

        assertThat(vectors.get("m", "a")).isNotNull();
        assertThat(vectors.get("m", "b")).isNull();
        assertThat(vectors.get("m", "c")).isNotNull();
        assertThat(vectors.size()).isEqualTo(2);
    }

    @Test
    void aStoredVectorCannotBeChangedFromOutside() {
        SentenceVectors vectors = new SentenceVectors(8);
        float[] vector = {1f, 2f};
        vectors.put("m", "a", vector);
        vector[0] = 9f;
        vectors.get("m", "a")[1] = 9f;

        assertThat(vectors.get("m", "a")).containsExactly(1f, 2f);
    }
}
