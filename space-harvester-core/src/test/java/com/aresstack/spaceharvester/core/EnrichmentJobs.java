package com.aresstack.spaceharvester.core;

import com.aresstack.spaceharvester.application.jobs.JobType;

import java.time.Instant;

/**
 * Tests: Abgleich und Export melden fertig, bevor der Anreicherungsauftrag danach den Volltextindex füllt
 * ({@code EnrichmentsAfterSync}). Wer nach dem Abgleich sucht, wartet hiermit auf diesen Auftrag.
 */
final class EnrichmentJobs {

    private EnrichmentJobs() {
    }

    /** Wartet, bis es einen Anreicherungsauftrag gibt und alle beendet sind. */
    static void await(Harvester harvester) throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(30);
        while (Instant.now().isBefore(deadline)) {
            var enrichments = harvester.jobs().list(Harvester.OWNER, JobType.ENRICHMENT);
            if (!enrichments.isEmpty() && enrichments.stream().allMatch(job -> job.finishedAt() != null)) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Anreicherung läuft nach 30 s noch");
    }
}
