package com.aresstack.spaceharvester.application.enrichment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class ServiceBackoffTest {

    private static final Duration STEP = Duration.ofSeconds(1);
    private static final Duration FIRST = Duration.ofSeconds(2);
    private static final Duration MAX = Duration.ofMinutes(5);

    private final AtomicLong now = new AtomicLong();
    private final ServiceBackoff backoff = new ServiceBackoff(now::get);

    @Test
    void whileTheServiceAnswersEveryComputationMayAsk() {
        assertThat(backoff.enter(STEP).allowed()).isTrue();
        assertThat(backoff.enter(STEP).allowed()).isTrue();
    }

    @Test
    void afterAFailureAllComputationsWaitTheSharedPauseInsteadOfAskingPerPage() {
        // Angelo 01.12.2026: gebündelt, nicht je Seite.
        ServiceBackoff.Entry first = backoff.enter(STEP);
        ServiceBackoff.Entry second = backoff.enter(STEP);

        ServiceBackoff.Failure failure = backoff.failed(first, FIRST, MAX);
        backoff.failed(second, FIRST, MAX);

        assertThat(failure.tries()).isEqualTo(1);
        assertThat(failure.delay()).isEqualTo(FIRST);
        assertThat(backoff.enter(STEP).pause()).as("die zweite, gleichzeitige Anfrage zählt nicht erneut")
                .isEqualTo(FIRST);
    }

    @Test
    void afterThePauseExactlyOneProbeAsksAndTheOthersWaitForIt() {
        backoff.failed(backoff.enter(STEP), FIRST, MAX);
        now.addAndGet(FIRST.toNanos());

        ServiceBackoff.Entry probe = backoff.enter(STEP);
        ServiceBackoff.Entry other = backoff.enter(STEP);

        assertThat(probe.allowed()).isTrue();
        assertThat(probe.probe()).isTrue();
        assertThat(other.allowed()).isFalse();
        assertThat(other.pause()).isEqualTo(STEP);
    }

    @Test
    void aFailedProbeDoublesThePauseUpToTheMaximumWithoutGivingUp() {
        // Angelo 30.11.2026: KI-Fehler unbegrenzt, exponentiell bis zu einem Höchstwert.
        ServiceBackoff.Failure failure = backoff.failed(backoff.enter(STEP), FIRST, MAX);
        for (int i = 0; i < 20; i++) {
            now.addAndGet(failure.delay().toNanos());
            failure = backoff.failed(backoff.enter(STEP), FIRST, MAX);
        }

        assertThat(failure.tries()).isEqualTo(21);
        assertThat(failure.delay()).isEqualTo(MAX);
    }

    @Test
    void anAnsweringProbeLetsEveryoneAskAgain() {
        backoff.failed(backoff.enter(STEP), FIRST, MAX);
        now.addAndGet(FIRST.toNanos());

        backoff.answered(backoff.enter(STEP));

        assertThat(backoff.enter(STEP).allowed()).isTrue();
        assertThat(backoff.enter(STEP).probe()).isFalse();
    }

    @Test
    void aLateAnswerFromBeforeTheFailureDoesNotOpenTheGate() {
        ServiceBackoff.Entry early = backoff.enter(STEP);
        backoff.failed(backoff.enter(STEP), FIRST, MAX);

        backoff.answered(early);

        assertThat(backoff.enter(STEP).allowed()).isFalse();
    }
}
