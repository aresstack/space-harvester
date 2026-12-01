package com.aresstack.spaceharvester.source.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.enterpriseai.embedding.api.EmbeddingException;
import com.aresstack.enterpriseai.embedding.api.EmbeddingFailureKind;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ContextFitTest {

    /** Ein Dienst mit Kontextgrenze in Zeichen, wie der e5-Dienst sie in Tokens hat. */
    private static final class Service {
        final int limit;
        final List<List<String>> calls = new ArrayList<>();

        Service(int limit) {
            this.limit = limit;
        }

        List<float[]> embed(List<String> texts) {
            calls.add(texts);
            List<float[]> vectors = new ArrayList<>();
            for (String text : texts) {
                if (text.length() > limit) {
                    // Wie RemoteAi#vectors: Code in der Meldung des Adapters, eingepackt.
                    throw new IllegalStateException("Embedding-Dienst: REJECTED", new EmbeddingException(
                            EmbeddingFailureKind.REJECTED, "embedding endpoint /embeddings returned HTTP 400 "
                                    + "(context_length_exceeded)"));
                }
                vectors.add(new float[] {1f, 0f});
            }
            return vectors;
        }
    }

    private final ContextFit fit = new ContextFit();

    @Test
    void aTextTooLongForTheModelIsSplitAndEmbeddedInsteadOfFailing() {
        // Angelo 01.12.2026: „962 Tokens … Kontextlänge des Modells von 512 Tokens“.
        Service service = new Service(20);

        List<float[]> vectors = fit.embed(List.of("eins zwei drei vier fünf sechs sieben acht"), service::embed);

        assertThat(vectors).singleElement().satisfies(vector -> assertThat(vector).containsExactly(1f, 0f));
        assertThat(service.calls).allSatisfy(call -> assertThat(call).allSatisfy(text ->
                assertThat(text.length()).isLessThanOrEqualTo(43)));
    }

    @Test
    void afterOneRejectionLongerTextsAreSplitRightAwayWithoutAskingAgain() {
        Service service = new Service(20);
        fit.embed(List.of("eins zwei drei vier fünf sechs sieben acht"), service::embed);
        service.calls.clear();

        fit.embed(List.of("neun zehn elf zwölf dreizehn vierzehn fünfzehn"), service::embed);

        assertThat(service.calls).allSatisfy(call -> assertThat(call).allSatisfy(text ->
                assertThat(text.length()).isLessThan(43)));
    }

    @Test
    void inAListOnlyTheTooLongTextIsSplitAndTheOrderStays() {
        Service service = new Service(20);

        List<float[]> vectors = fit.embed(List.of("kurz", "eins zwei drei vier fünf sechs sieben acht", "auch kurz"),
                service::embed);

        assertThat(vectors).hasSize(3).allSatisfy(vector -> assertThat(vector).containsExactly(1f, 0f));
    }

    @Test
    void otherFailuresAreNotSplit() {
        assertThatThrownBy(() -> fit.embed(List.of("a b"), texts -> {
            throw new IllegalStateException("Embedding-Dienst: UNAVAILABLE");
        })).hasMessageContaining("UNAVAILABLE");
    }

    @Test
    void theMeanOfUnitVectorsIsAUnitVectorWeightedByLength() {
        float[] mean = ContextFit.mean(new float[] {1f, 0f}, 3, new float[] {0f, 1f}, 1);

        assertThat(Math.hypot(mean[0], mean[1])).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(mean[0]).isGreaterThan(mean[1]);
    }

    @Test
    void theCutLiesAtAWordBoundaryNearTheMiddle() {
        assertThat(ContextFit.cut("abcd efgh")).isEqualTo(4);
        assertThat(ContextFit.cut("abcdefgh")).isEqualTo(4);
    }
}
