package com.aresstack.spaceharvester.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.enterpriseai.proasteion.emporion.holkas.confluence.FakeConfluence;
import com.aresstack.enterpriseai.proasteion.emporion.holkas.confluence.FakeConfluenceServer;
import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingProvider;
import com.aresstack.spaceharvester.application.query.PageSearchQuery;
import com.aresstack.spaceharvester.application.query.SearchSort;
import com.aresstack.spaceharvester.application.ranking.RelevanceSearch;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.source.SourceSettingsConfig;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Arbeitsspeicher der Suche nach Bedeutung (Angelo 03.12.2026: bis 4 GB bei der Recherche): Eine Suche, deren Funde
 * geladen und eingebettet sind, liest die gespeicherten Vektoren ihrer Funde nicht als JSON. Vorher las sie je Fund
 * alle Ergebnisse der Seite samt den Vektoren, um den Stand des Embeddings zu erfahren, las sie für die Rangfolge
 * noch einmal und zerlegte jeden Vektor neu, und rechnete den Lesetext jeder Seite neu aus ihrer Payload: je Suche
 * ein Vielfaches aller Vektoren ihrer Funde. Mit wenigen kleinen Seiten fiel das nicht auf.
 */
class HarvesterSemanticSearchMemoryTest {

    private static final int PAGES = 4;
    private static final int REPEATS = 3;
    private static final int DIMENSIONS = 256;
    /** Viele Absätze je Seite, also viele Vektoren: Ihr JSON ist ein Vielfaches des Seitentexts. */
    private static final String BODY = "<p>Der Nachtlauf startet um zwei.</p>".repeat(8_000);
    private static final FakeConfluence CONFLUENCE = new FakeConfluence();
    private static final FakeConfluenceServer SERVER;
    private static final String[] IDS = IntStream.range(0, PAGES).mapToObj(i -> Integer.toString(100 + i))
            .toArray(String[]::new);

    static {
        CONFLUENCE.space("DEV", "Entwicklung");
        for (String id : IDS) {
            String body = "<p>Kennung " + id + ".</p>" + BODY;
            CONFLUENCE.page(id, "Seite " + id, "DEV", body).storage(body);
        }
        CONFLUENCE.searchResults(IDS);
        try {
            SERVER = new FakeConfluenceServer(CONFLUENCE);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** Je Text ein anderer Vektor, ohne Netz. */
    private static final EmbeddingProvider MODEL = new EmbeddingProvider() {
        @Override
        public String modelId() {
            return "wellen@1";
        }

        @Override
        public int dimensions() {
            return DIMENSIONS;
        }

        @Override
        public List<float[]> embed(List<String> texts) {
            return texts.stream().map(text -> {
                float[] vector = new float[DIMENSIONS];
                for (int i = 0; i < vector.length; i++) {
                    vector[i] = (float) Math.sin(i * 0.37 + text.hashCode() % 1000);
                }
                return vector;
            }).toList();
        }
    };

    /** Obergrenze für Laden und Einbetten der Funde; nur gegen Hänger, das Ergebnis hängt nicht an ihr. */
    private static final Duration PREPARED = Duration.ofSeconds(120);

    @TempDir
    Path data;

    @AfterAll
    static void stopServer() {
        SERVER.close();
    }

    @Test
    void aRepeatedSearchDoesNotReadTheStoredVectorsOfItsHits() throws InterruptedException {
        try (Harvester harvester = Harvester.builder().searchWait(PREPARED)
                .source(new SourceSettingsConfig("wiki", "confluence", "Wiki", SERVER.baseUrl(),
                        SourceSettingsConfig.Auth.anonymous(), Map.of("connectTimeoutMillis", "2000")))
                .dataDirectory(data).embeddings(MODEL).build()) {
            PageSearchQuery wiki = PageSearchQuery.of("wiki", List.of(), null, null, null, null, null, null,
                    SearchSort.TITLE);
            // Die ersten Suchen laden die Funde und betten sie ein.
            long deadline = System.nanoTime() + PREPARED.toNanos();
            while (embedded(harvester) < PAGES && System.nanoTime() < deadline) {
                harvester.relevance().search(harvester.caller(), wiki, "Nachtlauf", PAGES);
                Thread.sleep(200);
            }
            long vectors = 0;
            for (String id : IDS) {
                vectors += harvester.enrichments().store().find(new PageKey("wiki", id), "embedding")
                        .filter(result -> result.status() == Enrichment.Status.OK).orElseThrow().payloadJson()
                        .length();
            }

            // Die kleinste von mehreren Messungen: Was nach dem Einbetten noch im Hintergrund läuft, zählt nicht.
            long used = Long.MAX_VALUE;
            for (int i = 0; i < REPEATS; i++) {
                long before = allocatedByAllThreads();
                RelevanceSearch.RelevanceResults results = harvester.relevance().search(harvester.caller(), wiki,
                        "Nachtlauf", PAGES);
                used = Math.min(used, allocatedByAllThreads() - before);
                assertThat(results.hits()).isNotEmpty();
                assertThat(results.complete()).isTrue();
            }

            assertThat(used).as("%d Byte für die Suche, %d Byte in den gespeicherten Vektoren ihrer Funde", used,
                    vectors).isLessThan(vectors);
        }
    }

    private static long embedded(Harvester harvester) {
        return java.util.Arrays.stream(IDS).filter(id -> harvester.enrichments().store()
                .findState(new PageKey("wiki", id), "embedding")
                .filter(state -> state.status() == Enrichment.Status.OK).isPresent()).count();
    }

    /** Über alle Threads, denn die Suche bereitet ihre Funde auch in eigenen Threads vor. */
    private static long allocatedByAllThreads() {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long sum = 0;
        for (long bytes : threads.getThreadAllocatedBytes(threads.getAllThreadIds())) {
            sum += Math.max(bytes, 0);
        }
        return sum;
    }
}
