package com.aresstack.spaceharvester.application.passages;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.enrichment.Enrichments;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentOutput;
import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingProcessor;
import com.aresstack.spaceharvester.application.query.DocumentKind;
import com.aresstack.spaceharvester.application.query.PageTextIndex;
import com.aresstack.spaceharvester.application.snapshot.PageSet;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.sources.SearchSpaces;
import com.aresstack.spaceharvester.source.KnowledgeTextSegmentation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Suchschnipsel aus semantischen Absätzen (#181, ADR 0020). */
class PassageSnippetsTest {

    private static final PageKey KEY = PassageProcessorTest.KEY;
    private static final String WINDOW = "Die Katze schläft im Korb. Die Katze frisst am Abend.";

    private final FakeIndex index = new FakeIndex(PassageProcessorTest.TEXT.text());
    private final List<Enrichment> stored = new ArrayList<>();
    private final PassageSnippets snippets = new PassageSnippets(index, key -> stored);

    /**
     * Die Wahl des Absatzes prüft jedes Wort des Textes, ohne es zu kopieren, und trifft dieselbe Wahl wie der
     * Vergleich über die klein geschriebene Kopie: auch bei Zeichen, deren Kleinschreibung nicht Zeichen für Zeichen
     * geht (ẞ, İ, Σ am Wortende, Kelvin-Zeichen, Zeichen außerhalb der Grundebene).
     */
    @Test
    void theChoiceOfThePassageIsTheSameAsByLowercasingEveryWord() {
        List<String> sentences = List.of("Die STRAẞE ist gesperrt.", "In İSTANBUL regnet es.", "Die ΟΔΟΣ ist lang.",
                "Es sind 300 \u212Aelvin.", "Das Zeichen \uD801\uDC00 steht hier.", "Die Übung beginnt und die Übung endet.",
                "Nichts davon steht hier.");
        StringBuilder text = new StringBuilder();
        List<PassageSegmentation.Passage> passages = new ArrayList<>();
        for (String sentence : sentences) {
            int start = text.length();
            text.append(sentence).append(' ');
            passages.add(new PassageSegmentation.Passage(start, start + sentence.length(), passages.size(), 1, null,
                    PassageSegmentation.Kind.PARAGRAPH, PassageSegmentation.Boundary.STRUCTURE, null));
        }
        for (String query : List.of("straße", "STRAẞE", "İstanbul", "istanbul", "οδος", "οδοσ", "ΟΔΟΣ", "kelvin",
                "\u212Aelvin", "\uD801\uDC00", "\uD801\uDC28", "übung endet", "ÜBUNG", "fehlt")) {
            Set<String> terms = PassageSnippets.words(query);

            assertThat(PassageSnippets.choose(text.toString(), passages, terms)).as(query)
                    .isEqualTo(byLowercasing(text.toString(), passages, terms));
        }
    }

    /** Die Wahl wie bis zum 03.12.2026: jedes Wort als klein geschriebene Kopie. */
    private static Optional<PassageSnippets.Choice> byLowercasing(String text,
                                                                  List<PassageSegmentation.Passage> passages,
                                                                  Set<String> terms) {
        PassageSnippets.Choice best = null;
        int bestScore = 0;
        for (int position = 0; position < passages.size(); position++) {
            PassageSegmentation.Passage passage = passages.get(position);
            Set<String> found = new java.util.LinkedHashSet<>();
            int first = -1;
            java.util.regex.Matcher word = java.util.regex.Pattern.compile("[\\p{L}\\p{N}]+").matcher(text)
                    .region(passage.start(), passage.end());
            while (word.find()) {
                if (terms.contains(word.group().toLowerCase(java.util.Locale.ROOT))) {
                    found.add(word.group().toLowerCase(java.util.Locale.ROOT));
                    if (first < 0) {
                        first = word.start();
                    }
                }
            }
            if (found.size() > bestScore) {
                best = new PassageSnippets.Choice(passage, position, first);
                bestScore = found.size();
            }
        }
        return Optional.ofNullable(best);
    }

    /** Der Texthash kodiert blockweise und kommt auf denselben Wert wie über die ganze Kopie des Textes. */
    @Test
    void theTextHashIsTheSameAsOverTheWholeCopyOfTheText() throws Exception {
        for (String text : List.of("", "Nachtlauf", "Übung ẞ € \uD83D\uDE00 ".repeat(3_000), "einzeln \uD801 hoch",
                "einzeln \uDC00 tief", "x".repeat(8191) + "€", "x".repeat(8190) + "\uD83D\uDE00y", "am Ende \uD801")) {
            String whole = "sha256:" + java.util.HexFormat.of().formatHex(java.security.MessageDigest
                    .getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

            assertThat(PassagePayload.textSha256(text)).as("%d Zeichen", text.length()).isEqualTo(whole);
        }
    }

    @Test
    void snippetIsThePassageWithMostQueryWords() {
        stored.add(semantic(PassageProcessorTest.TEXT));

        List<PageTextIndex.Match> matches = snippets.search("server nachts", Set.of("wiki"), null, 10);

        assertThat(matches).singleElement().satisfies(match -> {
            assertThat(match.snippet()).isEqualTo(
                    "Der Server startet um acht. Der Server läuft stabil. Der Server stoppt nachts.");
            assertThat(match.title()).isEqualTo("Seite");
        });
    }

    /** Nur Überschriften: der Auszug des Index steht an der Überschrift und wird nicht durch einen Absatz ersetzt. */
    @Test
    void headingsOnlyKeepsTheExcerptOfTheIndex() {
        stored.add(semantic(PassageProcessorTest.TEXT));

        List<PageTextIndex.Match> matches = snippets.search("server nachts", Set.of("wiki"), null, null, Set.of(),
                PageTextIndex.Fields.HEADINGS, 10);

        assertThat(matches).singleElement().satisfies(match -> assertThat(match.snippet()).isEqualTo(WINDOW));
    }

    @Test
    void theSnippetNamesThePassageIdOfItsPassageLikeTheReadingView() {
        stored.add(semantic(PassageProcessorTest.TEXT));
        List<PagePassages.Passage> passages = PagePassages.read(KEY, List.of(new Enrichments.View(stored.getFirst(),
                Enrichment.Freshness.CURRENT)), PassageProcessorTest.TEXT).passages();

        assertThat(snippets.search("server nachts", Set.of("wiki"), null, 10)).singleElement()
                .satisfies(match -> assertThat(match.passageId()).isEqualTo(passages.get(1).id()));
        assertThat(snippets.search("titel", Set.of("wiki"), null, 10).getFirst().passageId())
                .as("das Fenster des Index stammt aus keinem Absatz").isNull();
    }

    @Test
    void aBrokenResultKeepsTheSnippetButNamesNoPassageId() {
        // Ein Absatz hinter dem Textende überlappt den nächsten: Ohne ID kann der Treffer nie auf einen Absatz
        // zeigen, den die Leseansicht anders zählt oder gar nicht zeigt.
        Enrichment intact = semantic(PassageProcessorTest.TEXT);
        stored.add(new Enrichment(KEY, PassageProcessor.ID, intact.processorVersion(), intact.inputSha256(), "1",
                Enrichment.Status.OK, intact.payloadJson().replaceFirst("\"end\":\\d+", "\"end\":999999"),
                List.of(), null, Instant.EPOCH));

        assertThat(snippets.search("server nachts", Set.of("wiki"), null, 10)).singleElement().satisfies(match -> {
            assertThat(match.snippet()).startsWith("Der Server startet um acht.");
            assertThat(match.passageId()).isNull();
        });
    }

    @Test
    void anAttachmentHitKeepsItsExcerptAndTheWrapperPassesAttachmentsOn() {
        stored.add(semantic(PassageProcessorTest.TEXT));
        index.attachmentId = "att-1";

        // Absätze gibt es nur für Seiten: der Auszug aus dem Anhang (#183) bleibt, der Treffer bleibt ein Anhangstreffer.
        assertThat(snippets.search("server", Set.of("wiki"), null, 10)).singleElement().satisfies(match -> {
            assertThat(match.inAttachment()).isTrue();
            assertThat(match.attachmentTitle()).isEqualTo("plan.pdf");
            assertThat(match.snippet()).isEqualTo(WINDOW);
        });

        PageTextIndex.AttachmentEntry entry = new PageTextIndex.AttachmentEntry(KEY, "S", "att-1", "plan.pdf", "Text",
                "sha256:a");
        snippets.putAttachment(entry);
        assertThat(index.attachments).containsExactly(entry);
        snippets.removeAttachment(KEY, "att-1");
        assertThat(index.attachments).isEmpty();
    }

    @Test
    void aPageHitWithPassagesStaysAPageHit() {
        stored.add(semantic(PassageProcessorTest.TEXT));

        assertThat(snippets.search("server nachts", Set.of("wiki"), null, 10)).singleElement()
                .satisfies(match -> assertThat(match.inAttachment()).isFalse());
    }

    @Test
    void keepsTheWindowWithoutPassagesForThisText() {
        assertThat(snippets.search("server", Set.of("wiki"), null, 10).getFirst().snippet()).isEqualTo(WINDOW);

        // Absätze zu einem älteren Text: Stellen passen nicht mehr.
        stored.add(semantic(new PageText(PassageSegmentationTest.CONFLUENCE, "Der Server ist alt. Sonst nichts.",
                List.of())));
        assertThat(snippets.search("server", Set.of("wiki"), null, 10).getFirst().snippet()).isEqualTo(WINDOW);
    }

    @Test
    void keepsTheWindowWhenNoPassageHasAQueryWordOrTheSnippetIsWithheld() {
        stored.add(semantic(PassageProcessorTest.TEXT));

        assertThat(snippets.search("titel", Set.of("wiki"), null, 10).getFirst().snippet()).isEqualTo(WINDOW);

        index.window = "";
        assertThat(snippets.search("server", Set.of("wiki"), null, 10).getFirst().snippet()).isEmpty();
    }

    @Test
    void storedPayloadWithoutTextHashKeepsTheWindow() {
        stored.add(new Enrichment(KEY, PassageProcessor.ID, "1", "sha256:x", "1", Enrichment.Status.OK,
                "{\"mode\":\"structure\",\"segmentation\":\"s\",\"sentences\":1,\"passages\":[{\"start\":0,\"end\":5,"
                        + "\"firstSentence\":0,\"sentences\":1,\"kind\":\"paragraph\",\"boundary\":\"structure\"}]}",
                List.of(), null, Instant.EPOCH));

        assertThat(snippets.search("katze", Set.of("wiki"), null, 10).getFirst().snippet()).isEqualTo(WINDOW);
    }

    @Test
    void longPassageIsCutAroundTheFirstQueryWordAtWordBoundaries() {
        String text = "Wort ".repeat(200) + "Treffer hier " + "Wort ".repeat(200);
        PassageSegmentation.Passage passage = new PassageSegmentation.Passage(0, text.length(), 0, 1, null,
                PassageSegmentation.Kind.PARAGRAPH, PassageSegmentation.Boundary.STRUCTURE, null);

        String excerpt = PassageSnippets.best(text, List.of(passage), Set.of("treffer")).orElseThrow();

        assertThat(excerpt).startsWith("… Wort").endsWith("Wort …").contains("Treffer hier");
        assertThat(excerpt.length()).isLessThanOrEqualTo(PassageSnippets.MAX_CHARS + 8);
    }

    private static Enrichment semantic(PageText text) {
        PassageProcessor processor = new PassageProcessor(
                SentenceSegmenter.splitter(KnowledgeTextSegmentation.defaults()),
                KnowledgeTextSegmentation.defaults(), new EmbeddingProcessor(PassageProcessorTest.TopicModel::new,
                1000, KnowledgeTextSegmentation.defaults(), sourceId -> true));
        EnrichmentOutput output = processor.process(KEY, text);
        return new Enrichment(KEY, PassageProcessor.ID, processor.version(), text.inputSha256(), "1",
                Enrichment.Status.OK, output.payloadJson(), output.warnings(), null, Instant.EPOCH);
    }

    /** Ein Index mit einer Seite und festem Fenster. */
    private static final class FakeIndex implements PageTextIndex {

        private final String text;
        String window = WINDOW;
        String attachmentId;
        final List<AttachmentEntry> attachments = new ArrayList<>();

        FakeIndex(String text) {
            this.text = text;
        }

        @Override
        public List<Match> search(String query, Set<String> sourceIds, SearchSpaces spaces, int limit) {
            return List.of(new Match(KEY.sourceId(), KEY.pageId(), "S", "Seite", window, attachmentId,
                    attachmentId == null ? null : "plan.pdf"));
        }

        @Override
        public List<Match> search(String query, Set<String> sourceIds, SearchSpaces spaces, PageSet pages,
                                  Set<DocumentKind> kinds, Fields fields, int limit) {
            return search(query, sourceIds, spaces, limit);
        }

        @Override
        public void putAttachment(AttachmentEntry entry) {
            attachments.add(entry);
        }

        @Override
        public void removeAttachment(PageKey page, String attachmentId) {
            attachments.removeIf(entry -> entry.page().equals(page) && entry.attachmentId().equals(attachmentId));
        }

        @Override
        public Optional<String> text(PageKey key) {
            return Optional.of(text);
        }

        @Override
        public void put(Entry entry) {
        }

        @Override
        public Optional<String> inputSha256(PageKey key) {
            return Optional.empty();
        }

        @Override
        public void remove(PageKey key) {
        }

        @Override
        public void removeSource(String sourceId) {
        }

        @Override
        public void flush() {
        }
    }
}
