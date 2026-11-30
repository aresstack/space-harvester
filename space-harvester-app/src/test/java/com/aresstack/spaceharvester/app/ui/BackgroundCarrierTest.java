package com.aresstack.spaceharvester.app.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Angelo 30.11.2026: Während Chat-Suche und Auftrag liefen, öffnete ein neues Jira-Ticket nicht. Unter Java 21 behält
 * ein virtueller Thread seinen Träger, solange er in einem {@code synchronized} wartet; belegt die Hintergrundarbeit so
 * alle Träger, darf das keine Aktion der Oberfläche aufhalten.
 */
class BackgroundCarrierTest {

    /** So viele Träger-Threads hat der Planer der virtuellen Threads. */
    static int carriers() {
        return Integer.getInteger("jdk.virtualThreadScheduler.parallelism", Runtime.getRuntime().availableProcessors());
    }

    @Test
    void aUserActionRunsWhileBackgroundWorkHoldsEveryCarrier() throws Exception {
        int carriers = carriers();
        CountDownLatch holding = new CountDownLatch(carriers);
        CountDownLatch release = new CountDownLatch(1);
        List<Thread> pinned = new ArrayList<>();
        for (int i = 0; i < carriers; i++) {
            Object monitor = new Object();
            pinned.add(Thread.ofVirtual().start(() -> {
                synchronized (monitor) {
                    holding.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }));
        }
        try {
            assertThat(holding.await(10, TimeUnit.SECONDS)).as("alle Träger belegt").isTrue();
            CompletableFuture<Boolean> ran = new CompletableFuture<>();
            Background.run(() -> Thread.currentThread().isVirtual(), ran::complete, ran::completeExceptionally);

            // Die Rückmeldung kommt auf dem EDT; die Arbeit selbst lief auf einem eigenen Plattform-Thread.
            assertThat(ran.get(10, TimeUnit.SECONDS)).isFalse();
        } finally {
            release.countDown();
            for (Thread thread : pinned) {
                thread.join(TimeUnit.SECONDS.toMillis(10));
            }
        }
    }
}
