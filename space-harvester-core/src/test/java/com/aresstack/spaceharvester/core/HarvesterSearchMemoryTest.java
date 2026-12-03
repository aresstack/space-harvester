package com.aresstack.spaceharvester.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.enterpriseai.proasteion.emporion.holkas.confluence.FakeConfluence;
import com.aresstack.enterpriseai.proasteion.emporion.holkas.confluence.FakeConfluenceServer;
import com.aresstack.spaceharvester.application.query.KeywordSearch;
import com.aresstack.spaceharvester.source.SourceSettingsConfig;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Arbeitsspeicher der Schlagwortsuche bei großen Seiten: Eine Suche, deren Funde schon im Cache liegen, liest die
 * gespeicherten Originale nicht noch einmal und fordert für den Auszug je Fund kein Vielfaches seines Textes an.
 * Vorher lud sie je Fund das ganze Original, nur um dessen Version mit der des Fundes zu vergleichen, und für den
 * Auszug alle Analysen der Seite, eine Kopie des Textes und zwei Kopien je Wort; mit kleinen Seiten fiel das nicht auf.
 */
class HarvesterSearchMemoryTest {

    private static final int PAGES = 8;
    private static final int REPEATS = 5;
    /** Text je Seite, groß gegen alles, was eine Suche sonst je Fund braucht (Kopfdaten, Auszug). */
    private static final String BODY = "<p>" + "Der Dienst startet um zwei. ".repeat(40_000) + "Nachtlauf.</p>";
    /**
     * So oft darf eine Suche den Text ihrer Funde anfordern. Gemessen ist das Sechsfache: Sie liest den Text zweimal
     * (Fenster des Volltextindex, Absatz für den Auszug), jedes Mal als Bytes und als Zeichenkette, und der Server
     * dieses Tests durchsucht seine Seiten im selben Prozess. Vor dem 03.12.2026 war es mehr als das Zwanzigfache:
     * alle Analysen der Seite, eine Kopie des Textes für die Prüfsumme und Zeichenketten für jedes Wort des Textes,
     * im Auszug wie beim Suchen der Fundstelle.
     */
    private static final int TEXT_COPIES = 8;
    private static final FakeConfluence CONFLUENCE = new FakeConfluence();
    private static final FakeConfluenceServer SERVER;

    static {
        CONFLUENCE.space("DEV", "Entwicklung");
        String[] ids = IntStream.range(0, PAGES).mapToObj(i -> Integer.toString(100 + i)).toArray(String[]::new);
        for (String id : ids) {
            CONFLUENCE.page(id, "Seite " + id, "DEV", BODY).storage(BODY);
        }
        CONFLUENCE.searchResults(ids);
        try {
            SERVER = new FakeConfluenceServer(CONFLUENCE);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** Obergrenze für das Laden der Funde; nur gegen Hänger, das Ergebnis hängt nicht an ihr. */
    private static final Duration LOADED = Duration.ofSeconds(120);

    @TempDir
    Path data;

    @AfterAll
    static void stopServer() {
        SERVER.close();
    }

    @Test
    void aRepeatedSearchAsksForLittleMoreThanTheTextOfItsHits() {
        try (Harvester harvester = Harvester.builder().searchWait(LOADED)
                .source(new SourceSettingsConfig("wiki", "confluence", "Wiki", SERVER.baseUrl(),
                        SourceSettingsConfig.Auth.anonymous(), Map.of("connectTimeoutMillis", "2000")))
                .dataDirectory(data).build()) {
            KeywordSearch.Query query = KeywordSearch.Query.of("Nachtlauf");
            // Die erste Suche lädt die Funde in den Cache und indexiert sie.
            assertThat(harvester.keywordSearch().search(harvester.caller(), query, null, PAGES).hits())
                    .hasSize(PAGES);

            // Die kleinste von mehreren Messungen: Was nach dem Laden noch im Hintergrund läuft, zählt nicht zur Suche.
            long used = Long.MAX_VALUE;
            for (int i = 0; i < REPEATS; i++) {
                long before = allocatedByAllThreads();
                KeywordSearch.Results results = harvester.keywordSearch().search(harvester.caller(), query, null,
                        PAGES);
                used = Math.min(used, allocatedByAllThreads() - before);
                assertThat(results.hits()).hasSize(PAGES);
            }

            long originals = (long) PAGES * BODY.length();
            assertThat(used).as("%d Byte für die Suche, %d Byte in den Originalen ihrer Funde", used, originals)
                    .isLessThan(originals * TEXT_COPIES);
        }
    }

    /** Über alle Threads, denn die Suche prüft ihre Funde auch im Hintergrund. */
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
