package com.aresstack.spaceharvester.source.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.enterpriseai.astu.embedding.EmbeddingModelIdentity;
import com.aresstack.enterpriseai.astu.embedding.EmbeddingVector;
import com.aresstack.enterpriseai.embedding.api.EmbeddingBatch;
import com.aresstack.enterpriseai.embedding.api.EmbeddingException;
import com.aresstack.enterpriseai.embedding.api.EmbeddingFailureKind;
import com.aresstack.enterpriseai.embedding.openai.EmbeddingInputMode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class EmbeddingPoolTest {

    private static final EmbeddingModelIdentity MODEL = EmbeddingModelIdentity.of("m", 2);

    private final List<String> requests = new CopyOnWriteArrayList<>();

    @Test
    void anEndpointThatTakesListsGetsSeveralTextsPerRequestFromThenOn() {
        EmbeddingPool pool = new EmbeddingPool(2, (form, slot) -> texts -> answer(form, texts, true));

        assertThat(pool.embed(List.of("a", "b")).size()).isEqualTo(2);
        pool.embed(List.of("c", "d", "e"));

        assertThat(pool.mode()).isEqualTo(EmbeddingPool.Mode.ARRAY);
        assertThat(requests).containsExactly("ARRAY_UNVERIFIED:2", "ARRAY_UNVERIFIED:3");
    }

    @Test
    void anEndpointThatRejectsListsStaysWithOneTextPerRequestAndTheCallStillAnswers() {
        EmbeddingPool pool = new EmbeddingPool(2, (form, slot) -> texts -> answer(form, texts, false));

        assertThat(pool.embed(List.of("a", "b")).size()).isEqualTo(2);
        pool.embed(List.of("c", "d"));

        assertThat(pool.mode()).isEqualTo(EmbeddingPool.Mode.SINGLE);
        assertThat(requests).containsExactly("ARRAY_UNVERIFIED:2", "SINGLE_STRING:2", "SINGLE_STRING:2");
    }

    @Test
    void anOutageDecidesNothingTheNextCallTriesTheListAgain() {
        AtomicInteger outages = new AtomicInteger(1);
        EmbeddingPool pool = new EmbeddingPool(1, (form, slot) -> texts -> {
            if (outages.getAndDecrement() > 0) {
                throw new EmbeddingException(EmbeddingFailureKind.UNAVAILABLE, "down");
            }
            return answer(form, texts, true);
        });

        assertThatThrownBy(() -> pool.embed(List.of("a", "b"))).isInstanceOf(EmbeddingException.class);
        assertThat(pool.mode()).isEqualTo(EmbeddingPool.Mode.UNKNOWN);
        pool.embed(List.of("a", "b"));
        assertThat(pool.mode()).isEqualTo(EmbeddingPool.Mode.ARRAY);
    }

    @Test
    void theSameVectorForDifferentTextsMeansTheEndpointDidNotEmbedEachText() {
        EmbeddingPool pool = new EmbeddingPool(1, (form, slot) -> texts -> {
            requests.add(form + ":" + texts.size());
            List<EmbeddingVector> vectors = new ArrayList<>();
            for (int i = 0; i < texts.size(); i++) {
                vectors.add(EmbeddingVector.of(MODEL, form == EmbeddingInputMode.SINGLE_STRING
                        ? new float[] {i, 1f} : new float[] {1f, 1f}));
            }
            return EmbeddingBatch.of(MODEL, texts.size(), vectors);
        });

        pool.embed(List.of("a", "b"));

        assertThat(pool.mode()).isEqualTo(EmbeddingPool.Mode.SINGLE);
    }

    @Test
    void atMostParallelRequestsAreUnderwayAtOnce() throws Exception {
        int parallel = 3;
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        CountDownLatch together = new CountDownLatch(parallel);
        EmbeddingPool pool = new EmbeddingPool(parallel, (form, slot) -> texts -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            together.countDown();
            try {
                together.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            running.decrementAndGet();
            return answer(form, texts, true);
        });
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < parallel * 2; i++) {
            threads.add(Thread.ofVirtual().start(() -> pool.embed(List.of("x"))));
        }
        for (Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(20));
        }

        assertThat(most.get()).isEqualTo(parallel);
    }

    @Test
    void aCallThatWaitedWhileTheReleaseWasRevokedSendsNothing() throws Exception {
        // ADR 0015: Wer vor dem Entzug der Freigabe eingereiht war, schickt danach nichts mehr an den Dienst. Der
        // zweite Aufruf wartet hinter der Prüfung der Form, die am Tor hängt; währenddessen wird entzogen.
        java.util.concurrent.atomic.AtomicBoolean released = new java.util.concurrent.atomic.AtomicBoolean(true);
        CountDownLatch probing = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        EmbeddingPool pool = new EmbeddingPool(2, (form, slot) -> texts -> {
            probing.countDown();
            try {
                gate.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return answer(form, texts, true);
        }, () -> {
            if (!released.get()) {
                throw new IllegalStateException("entzogen");
            }
        });
        Thread first = Thread.ofVirtual().start(() -> pool.embed(List.of("a", "b")));
        assertThat(probing.await(5, TimeUnit.SECONDS)).isTrue();
        AtomicInteger refused = new AtomicInteger();
        Thread second = Thread.ofVirtual().start(() -> {
            try {
                pool.embed(List.of("c", "d"));
            } catch (IllegalStateException e) {
                refused.incrementAndGet();
            }
        });
        Thread.sleep(100);
        released.set(false);
        gate.countDown();
        first.join(TimeUnit.SECONDS.toMillis(10));
        second.join(TimeUnit.SECONDS.toMillis(10));

        assertThat(refused).hasValue(1);
        assertThat(requests).containsExactly("ARRAY_UNVERIFIED:2");
    }

    private EmbeddingBatch answer(EmbeddingInputMode form, List<String> texts, boolean listsAccepted) {
        requests.add(form + ":" + texts.size());
        if (form == EmbeddingInputMode.ARRAY_UNVERIFIED && !listsAccepted) {
            throw new EmbeddingException(EmbeddingFailureKind.REJECTED, "HTTP 422");
        }
        List<EmbeddingVector> vectors = new ArrayList<>();
        for (String text : texts) {
            vectors.add(EmbeddingVector.of(MODEL, new float[] {text.hashCode(), 1f}));
        }
        return EmbeddingBatch.of(MODEL, texts.size(), vectors);
    }
}
