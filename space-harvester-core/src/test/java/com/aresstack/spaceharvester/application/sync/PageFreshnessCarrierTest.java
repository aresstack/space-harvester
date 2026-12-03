package com.aresstack.spaceharvester.application.sync;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Angelo 30.11.2026: Das Öffnen eines neuen Jira-Tickets prüft die Seite bei der Quelle. Lief die Prüfung auf einem
 * virtuellen Thread, wartete sie, bis Auftrag und Chat-Suche die Träger-Threads freigaben, und lief in die Frist.
 */
class PageFreshnessCarrierTest {

    private static int carriers() {
        return Integer.getInteger("jdk.virtualThreadScheduler.parallelism", Runtime.getRuntime().availableProcessors());
    }

    @Test
    void aCheckForAPlatformCallerStartsWhileEveryCarrierIsHeld() throws Exception {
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

            boolean virtual = PageFreshness.checksFor(Thread.currentThread())
                    .submit(() -> Thread.currentThread().isVirtual()).get(10, TimeUnit.SECONDS);

            assertThat(virtual).isFalse();
        } finally {
            release.countDown();
            for (Thread thread : pinned) {
                thread.join(TimeUnit.SECONDS.toMillis(10));
            }
        }
    }

    @Test
    void backgroundWorkKeepsCheckingOnVirtualThreads() throws Exception {
        boolean[] virtual = new boolean[1];
        Thread caller = Thread.ofVirtual().start(() -> {
            try {
                virtual[0] = PageFreshness.checksFor(Thread.currentThread())
                        .submit(() -> Thread.currentThread().isVirtual()).get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        caller.join(TimeUnit.SECONDS.toMillis(10));

        assertThat(virtual[0]).isTrue();
    }
}
