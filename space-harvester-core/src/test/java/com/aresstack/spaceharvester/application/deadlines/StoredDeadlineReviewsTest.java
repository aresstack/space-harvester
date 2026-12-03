package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.Processor;
import com.aresstack.spaceharvester.application.extraction.Qualifier;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.persistence.lucene.LuceneEnrichmentStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Dauerhafte Ablage der Fristprüfung über einen Neustart (Paket 4c), mit erfundenen Daten. */
class StoredDeadlineReviewsTest {

    private static final DocumentRef DOC = new DocumentRef("eakte", "/akte/erfunden-31.pdf", "etag-1");
    private static final DocumentRef NEXT = new DocumentRef("eakte", "/akte/erfunden-31.pdf", "etag-2");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC);
    private static final String KEY = "kz:9099000011";

    @TempDir
    Path directory;

    private static DocumentAnalysis analysis() {
        ExtractedField field = new ExtractedField(DeadlineFieldKeys.BOOKING_POINT, "Buchungsstelle", "9099000011",
                "9099 0000 11", FieldStatus.EXPLICIT, ExtractionOrigin.REGEX, IdentifierExtractor.PROCESSOR, true,
                new SourceReference("Konto 1", 1, 2, 40, 52, "9099 0000 11"), Qualifier.NONE, "", "");
        return new DocumentAnalysis(DOC, AnalysisState.COMPLETED,
                List.of(new AnalysisSection("sachverhalt-1", "Konto 1", "Konto", List.of(field))), "", false,
                List.of(new AnalysisNote(AnalysisNote.Code.AI_NOT_RELEASED, "nur Mustersuche",
                        new Processor("deadline-ai", "m/1"))),
                List.of(IdentifierExtractor.PROCESSOR));
    }

    @Test
    void analysisInputsAndClosureSurviveARestart() throws Exception {
        ExceptionCheckClosure closure = new ExceptionCheckClosure("Erika Muster", CLOCK.instant(),
                PublicDeadlineRules.VERSION, "g1", DOC, KEY);
        try (LuceneEnrichmentStore store = LuceneEnrichmentStore.open(directory)) {
            StoredDeadlineReviews reviews = new StoredDeadlineReviews(store, CLOCK);
            reviews.save(analysis());
            reviews.save(UserInput.of(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030", "Erika Muster", CLOCK.instant()));
            reviews.save(UserInput.of(DOC, "", UserInput.Field.CLASSIFICATION, UserInput.SINGLE_CASE, "Erika Muster",
                    CLOCK.instant()));
            reviews.save(closure);
        }
        try (LuceneEnrichmentStore store = LuceneEnrichmentStore.open(directory)) {
            StoredDeadlineReviews reviews = new StoredDeadlineReviews(store, CLOCK);
            assertThat(reviews.load(DOC)).contains(analysis());
            assertThat(reviews.load(NEXT)).isEmpty();
            assertThat(reviews.inputs(DOC.origin(), DOC.id())).extracting(UserInput::field)
                    .containsExactlyInAnyOrder(UserInput.Field.ORIGIN_YEAR, UserInput.Field.CLASSIFICATION);
            assertThat(reviews.closure(DOC.origin(), DOC.id(), KEY)).contains(closure);

            reviews.remove(new UserInput.Key(DOC.origin(), DOC.id(), KEY, UserInput.Field.ORIGIN_YEAR));
            reviews.removeClosure(DOC.origin(), DOC.id(), KEY);
            assertThat(reviews.inputs(DOC.origin(), DOC.id())).extracting(UserInput::field)
                    .containsExactly(UserInput.Field.CLASSIFICATION);
            assertThat(reviews.closure(DOC.origin(), DOC.id(), KEY)).isEmpty();
        }
    }

    @Test
    void withdrawingTheReleaseDeletesTheStoredAnalysesButKeepsTheInputs() throws Exception {
        try (LuceneEnrichmentStore store = LuceneEnrichmentStore.open(directory)) {
            StoredDeadlineReviews reviews = new StoredDeadlineReviews(store, CLOCK);
            reviews.save(analysis());
            reviews.save(UserInput.of(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030", "Erika Muster", CLOCK.instant()));

            reviews.forgetOrigin(DOC.origin());

            assertThat(reviews.load(DOC)).isEmpty();
            assertThat(reviews.inputs(DOC.origin(), DOC.id())).hasSize(1);
        }
    }

    @Test
    void aConfirmedProfileSurvivesARestartWithItsVersion() throws Exception {
        LegalSourceProfile profile = new LegalSourceProfile.Facts(LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL,
                "Bundesministerium der Finanzen", Optional.of(java.time.LocalDate.of(2026, 8, 14)), "GZ-ERFUNDEN-7",
                Optional.empty(), Optional.of(java.time.LocalDate.of(2031, 12, 31)), List.of("0991 2341"))
                .confirm("rechtsquellen", "/genehmigung-erfunden-7.pdf", "v3", "Erika Muster", CLOCK.instant());
        try (LuceneEnrichmentStore store = LuceneEnrichmentStore.open(directory)) {
            new StoredDeadlineReviews(store, CLOCK).save(profile);
        }
        try (LuceneEnrichmentStore store = LuceneEnrichmentStore.open(directory)) {
            StoredDeadlineReviews reviews = new StoredDeadlineReviews(store, CLOCK);
            assertThat(reviews.profile("rechtsquellen", "/genehmigung-erfunden-7.pdf")).contains(profile);
            assertThat(reviews.profile("rechtsquellen", "/andere.pdf")).isEmpty();
        }
    }

    @Test
    void anUnknownKindOrDateInAStoredProfileIsUnknownNotFatal() throws Exception {
        try (LuceneEnrichmentStore store = LuceneEnrichmentStore.open(directory)) {
            PageKey key = new PageKey(StoredDeadlineReviews.PROFILE_PREFIX + "rechtsquellen", "/p-1.pdf");
            store.save(new Enrichment(key, StoredDeadlineReviews.PROFILE, "x", "0", "", Enrichment.Status.OK,
                    "{\"schema\":\"" + StoredDeadlineReviews.PROFILE_SCHEMA + "\",\"kind\":\"NEUE_ART\","
                            + "\"validUntil\":\"bald\",\"identifiers\":[\"0991 2342\"],\"by\":\"Erika Muster\","
                            + "\"at\":\"2026-12-03T12:00:00Z\",\"neu\":7}", List.of(), null, CLOCK.instant()));
            LegalSourceProfile read = new StoredDeadlineReviews(store, CLOCK).profile("rechtsquellen", "/p-1.pdf")
                    .orElseThrow();
            assertThat(read.facts().kind()).isEqualTo(LegalKnowledgeRepository.Kind.UNKNOWN);
            assertThat(read.facts().validUntil()).isEmpty();
            assertThat(read.facts().identifiers()).containsExactly("09912342");
            assertThat(read.version()).isEmpty();
        }
    }

    @Test
    void unreadableOrForeignEntriesCountAsMissing() throws Exception {
        try (LuceneEnrichmentStore store = LuceneEnrichmentStore.open(directory)) {
            PageKey key = new PageKey(StoredDeadlineReviews.KEY_PREFIX + DOC.origin(), DOC.id());
            store.save(new Enrichment(key, StoredDeadlineReviews.ANALYSIS, "x", "0", DOC.version(),
                    Enrichment.Status.OK, "{kaputt", List.of(), null, CLOCK.instant()));
            store.save(new Enrichment(key, StoredDeadlineReviews.INPUTS, "x", "0", "", Enrichment.Status.OK,
                    "{\"schema\":\"" + StoredDeadlineReviews.INPUTS_SCHEMA + "\",\"inputs\":[{\"matter\":\"" + KEY
                            + "\",\"field\":\"NEU_IN_SPAETERER_FASSUNG\",\"value\":\"x\"},{\"matter\":\"" + KEY
                            + "\",\"field\":\"BOOK\",\"value\":\"vorschuss\",\"version\":\"etag-1\","
                            + "\"by\":\"Erika Muster\",\"at\":\"2026-12-03T12:00:00Z\",\"neu\":7}]}",
                    List.of(), null, CLOCK.instant()));
            StoredDeadlineReviews reviews = new StoredDeadlineReviews(store, CLOCK);
            assertThat(reviews.load(DOC)).isEmpty();
            assertThat(reviews.inputs(DOC.origin(), DOC.id())).singleElement()
                    .satisfies(input -> assertThat(input.value()).isEqualTo(DeadlineFieldKeys.BOOK_ADVANCE));
        }
    }
}
