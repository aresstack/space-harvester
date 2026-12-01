package com.aresstack.spaceharvester.application.terms;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.access.AccessDecision;
import com.aresstack.spaceharvester.application.access.AccessGuard;
import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.enrichment.language.TermProcessor;
import com.aresstack.spaceharvester.application.snapshot.PageHeader;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.sources.HarvestSource;
import com.aresstack.spaceharvester.application.sources.PageMetadata;
import com.aresstack.spaceharvester.application.sources.SourceCatalog;
import com.aresstack.spaceharvester.persistence.lucene.LuceneEnrichmentStore;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

/**
 * Sammeln der Synonymerkennung über den Lucene-Index (Angelo 01.12.2026: Hintergrundarbeit lastet die CPU nicht aus):
 * Es liest das Schlüsselverzeichnis und gespeicherte Einträge nur für Seiten ohne bekannten Stand und für die gewählten
 * Begriffe. Das Ergebnis bleibt das des Lesens aller Einträge in Schlüsselreihenfolge, auch wenn die Ablage die Seiten
 * in anderer Reihenfolge hält und Einträge ohne Fundstellen hat.
 */
class SynonymGatherTest {

    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");
    private static final int PAGES = 12;
    private static final String VERSION = new TermProcessor().version();

    @TempDir
    Path directory;

    private LuceneEnrichmentStore store;
    private final Map<PageKey, PageHeader> headers = new HashMap<>();
    private final Map<PageKey, String> texts = new HashMap<>();
    private final int[] read = {0};
    private SynonymCandidates candidates;
    /** Läuft einmal nach dem ersten Schlüssel eines Durchgangs, etwa ein paralleler Lauf. */
    private Runnable midway;

    @BeforeEach
    void setUp() {
        store = LuceneEnrichmentStore.open(directory);
        HarvestSource wiki = Mockito.mock(HarvestSource.class);
        Mockito.when(wiki.id()).thenReturn("wiki");
        SourceCatalog catalog = new SourceCatalog() {
            @Override
            public List<HarvestSource> all() {
                return List.of(wiki);
            }

            @Override
            public Optional<HarvestSource> find(String sourceId) {
                return all().stream().filter(source -> source.id().equals(sourceId)).findFirst();
            }
        };
        // Zählt die gelesenen gespeicherten Einträge; Schlüssel kosten nichts.
        TermIndex counting = new TermIndex() {
            @Override
            public List<TermPosting> postings(Filter filter, String from, boolean inclusive, int max) {
                List<TermPosting> postings = store.postings(filter, from, inclusive, max);
                read[0] += postings.size();
                return postings;
            }

            @Override
            public void eachKey(Filter filter, Consumer<TermKey> consumer) {
                store.eachKey(filter, key -> {
                    consumer.accept(key);
                    Runnable once = midway;
                    midway = null;
                    if (once != null) {
                        once.run();
                    }
                });
            }

            @Override
            public void eachPosting(Filter filter, Predicate<TermKey> wanted, Consumer<TermPosting> consumer) {
                store.eachPosting(filter, wanted, posting -> {
                    read[0]++;
                    consumer.accept(posting);
                });
            }

            @Override
            public void eachPosting(Filter filter, Set<String> sortKeys, Consumer<TermPosting> consumer) {
                store.eachPosting(filter, sortKeys, posting -> {
                    read[0]++;
                    consumer.accept(posting);
                });
            }
        };
        TermRelations relations = new TermRelations(catalog, new InMemoryTermRelationStore(),
                new AccessGuard((context, scope, kind) -> AccessDecision.ALLOW),
                key -> Optional.ofNullable(headers.get(key)), Clock.fixed(T0, ZoneOffset.UTC));
        candidates = new SynonymCandidates(catalog, counting, key -> Optional.ofNullable(headers.get(key)),
                key -> Optional.ofNullable(texts.get(key)).map(text -> new PageText("test/v1", text, List.of())),
                relations, Optional::empty, sourceId -> true, VERSION);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    /** Seiten {@code p01} bis {@code p12}: „E-Mail“ überall, auf p02 ohne Fundstellen; „Email“ auf p01 und p12. */
    private void page(int number, String prefix) {
        String pageId = String.format("p%02d", number);
        PageKey key = new PageKey("wiki", pageId);
        // Gleicher Suchwert, anderer Wortlaut: Der Wortlaut des Begriffs kommt vom ersten Eintrag.
        String mail = number == 1 ? "E-Mail" : "E-MAIL";
        String text = prefix + mail + " geht raus. Email";
        boolean email = number == 1 || number == PAGES;
        int start = prefix.length();
        StringBuilder json = new StringBuilder("{\"terms\":[{\"term\":\"").append(mail)
                .append("\",\"normalized\":\"e-mail\",\"kind\":\"noun\",\"count\":1,\"expansion\":null,"
                        + "\"section\":null,\"occurrences\":[")
                .append(number == 2 ? "" : start + "," + (start + mail.length())).append("]}");
        if (email) {
            json.append(",{\"term\":\"Email\",\"normalized\":\"email\",\"kind\":\"noun\",\"count\":1,"
                    + "\"expansion\":null,\"section\":null,\"occurrences\":[").append(text.length() - 5).append(',')
                    .append(text.length()).append("]}");
        }
        json.append("]}");
        texts.put(key, text);
        headers.put(key, PageHeader.of("wiki", new PageMetadata(pageId, "confluence:wiki/page/" + pageId,
                "Seite " + pageId, "DEV", null, "1", T0, null, PageMetadata.sorted(Map.of())), T0));
        store.save(new Enrichment(key, TermPayload.PROCESSOR, VERSION,
                new PageText("test/v1", text, List.of()).inputSha256(), "1", Enrichment.Status.OK, json.toString(),
                List.of(), null, T0));
    }

    private SynonymCandidate spelling() {
        SynonymCandidates.Collected collected = candidates.collect(SynonymScope.source("wiki"),
                SynonymBudget.DEFAULT, null);
        assertThat(collected.terms()).isEqualTo(2);
        return collected.candidates().stream()
                .filter(candidate -> candidate.reason() == SynonymCandidate.Reason.SPELLING).findFirst().orElseThrow();
    }

    private static List<String> pages(List<SynonymCandidate.Context> contexts) {
        return contexts.stream().map(context -> context.evidence().pageId()).toList();
    }

    @Test
    void theFirstEntriesByKeyCountAndSpeakEvenIfTheStoreHoldsThemInAnotherOrder() {
        // Rückwärts gespeichert, in zwei Segmenten: Dokumentreihenfolge ist nicht Schlüsselreihenfolge.
        for (int number = PAGES; number > PAGES / 2; number--) {
            page(number, "");
        }
        store.close();
        store = LuceneEnrichmentStore.open(directory);
        for (int number = PAGES / 2; number >= 1; number--) {
            page(number, "");
        }

        SynonymCandidate candidate = spelling();

        assertThat(candidate.fromTerm()).isEqualTo("E-Mail");
        assertThat(candidate.toTerm()).isEqualTo("Email");
        // p02 hat keine Fundstellen: nicht gezählt, nicht als Fundstelle.
        assertThat(pages(candidate.fromContext())).containsExactly("p01", "p03", "p04", "p05");
        assertThat(pages(candidate.toContext())).containsExactly("p01", "p12");
    }

    @Test
    void aSecondRunReadsOnlyTheEntriesOfTheChosenTermsAndAChangedPage() {
        for (int number = 1; number <= PAGES; number++) {
            page(number, "");
        }
        SynonymCandidate first = spelling();
        int all = read[0];
        assertThat(all).as("alle Einträge beim ersten Lauf").isEqualTo(PAGES + 2);

        read[0] = 0;
        SynonymCandidate second = spelling();

        assertThat(second).isEqualTo(first);
        assertThat(read[0]).as("nur die ersten Einträge der gewählten Begriffe").isEqualTo(4 + 2);

        // p03 neu berechnet: Sein Text hat sich geändert, nur er wird ganz gelesen.
        page(3, "Neu: ");
        read[0] = 0;
        SynonymCandidate third = spelling();

        assertThat(read[0]).isEqualTo(1 + 3 + 2);
        assertThat(pages(third.fromContext())).containsExactly("p01", "p03", "p04", "p05");
        assertThat(third.fromContext().get(1).text()).contains("Neu: [[E-MAIL]]");
        assertThat(third.fromContext().get(1).evidence().inputSha256())
                .isEqualTo(new PageText("test/v1", texts.get(new PageKey("wiki", "p03")), List.of()).inputSha256());
    }

    @Test
    void aNewEntryWithoutOccurrencesStopsCountingOnTheNextRun() {
        for (int number = 1; number <= PAGES; number++) {
            page(number, "");
        }
        assertThat(pages(spelling().fromContext())).containsExactly("p01", "p03", "p04", "p05");

        // p04 neu berechnet, jetzt ohne Fundstellen von „E-Mail“: Der gemerkte Stand gilt nicht mehr.
        PageKey key = new PageKey("wiki", "p04");
        String text = "E-MAIL lang";
        texts.put(key, text);
        store.save(new Enrichment(key, TermPayload.PROCESSOR, VERSION,
                new PageText("test/v1", text, List.of()).inputSha256(), "1", Enrichment.Status.OK,
                "{\"terms\":[{\"term\":\"E-MAIL\",\"normalized\":\"e-mail\",\"kind\":\"noun\",\"count\":1,"
                        + "\"expansion\":null,\"section\":null,\"occurrences\":[]}]}", List.of(), null, T0));

        assertThat(pages(spelling().fromContext())).containsExactly("p01", "p03", "p05", "p06");
        assertThat(pages(spelling().fromContext())).as("aus dem gemerkten Stand").containsExactly("p01", "p03",
                "p05", "p06");
    }

    /** Füllt ein paralleler Lauf den gemerkten Stand mitten im Durchgang, zählt keine Seite doppelt. */
    @Test
    void aParallelRunFillingTheKnownPagesMidwayCountsNoPageTwice() {
        for (int number = 1; number <= PAGES; number++) {
            page(number, "");
        }
        midway = () -> candidates.collect(SynonymScope.space("wiki", "DEV"), SynonymBudget.DEFAULT, null);

        SynonymCandidate overlapped = spelling();
        SynonymCandidate alone = spelling();

        assertThat(overlapped).isEqualTo(alone);
        assertThat(pages(overlapped.fromContext())).containsExactly("p01", "p03", "p04", "p05");
    }
}
