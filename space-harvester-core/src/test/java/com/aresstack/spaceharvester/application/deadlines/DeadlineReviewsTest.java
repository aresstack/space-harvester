package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.StandardConfirmed;
import com.aresstack.spaceharvester.application.deadlines.LegalKnowledgeRepository.State;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOK;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOK_ADVANCE;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOKING_POINT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Angaben, Abschluss und Meldungen der Fristprüfung (ADR 0035, Nachtrag Paket 4a). */
class DeadlineReviewsTest {

    private static final DocumentRef DOC = new DocumentRef("eakte", "/akte/erfunden-23.pdf", "etag-1");
    private static final DocumentRef NEXT = new DocumentRef("eakte", "/akte/erfunden-23.pdf", "etag-2");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC);
    /** Erfundene Buchungsstelle. */
    private static final String KEY = "kz:9099000011";

    private final Map<DocumentRef, DocumentAnalysis> analyses = new HashMap<>();
    private final AtomicReference<State> knowledge = new AtomicReference<>(State.READY);
    private final List<LegalKnowledgeRepository.LegalQuery> queries = new ArrayList<>();
    private List<LegalKnowledgeRepository.LegalHit> hits = List.of();
    private boolean searchComplete = true;
    private final DeadlineReviews reviews = new DeadlineReviews(
            new DeadlineReviewer(new DeadlineRuleEvaluator(new PublicDeadlineRules(), CLOCK)),
            new InMemoryDeadlineReviewStore(), document -> analyses.getOrDefault(document,
            DocumentAnalysis.notAnalyzed(document)), new LegalKnowledgeRepository() {
                @Override
                public State state() {
                    return knowledge.get();
                }

                @Override
                public List<LegalKnowledgeRepository.LegalHit> search(LegalKnowledgeRepository.LegalQuery query,
                                                                      int limit) {
                    queries.add(query);
                    return hits;
                }

                @Override
                public Found find(LegalKnowledgeRepository.LegalQuery query, int limit) {
                    return new Found(search(query, limit), searchComplete);
                }
            }, () -> "g1", CLOCK);

    private static DocumentAnalysis analysis(DocumentRef document) {
        return new DocumentAnalysis(document, AnalysisState.COMPLETED, List.of(new AnalysisSection("sachverhalt-1",
                "Konto 1", "Konto", List.of(verified(BOOKING_POINT, "9099 0000 11"), verified(BOOK, BOOK_ADVANCE)))),
                "", false, List.of(), List.of());
    }

    private static ExtractedField verified(String key, String value) {
        return new ExtractedField(key, key, value, value, FieldStatus.EXPLICIT, ExtractionOrigin.REGEX, null, true,
                null, null, "", "");
    }

    @Test
    void anInputIsCheckedAtOnceAndReported() {
        analyses.put(DOC, analysis(DOC));
        List<DocumentRef> changed = new ArrayList<>();
        reviews.observe(changed::add);
        assertThat(reviews.refresh(analyses.get(DOC)).matters().getFirst().missing().open())
                .extracting(WhatIsMissing.Entry::sentence).containsExactly(DeadlineReviewer.ORIGIN_YEAR_MISSING);
        DeadlineReview after = reviews.enter(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030", "Erika Muster");
        assertThat(after.matters().getFirst().missing().complete()).isTrue();
        assertThat(changed).containsExactly(DOC, DOC);
        reviews.review(DOC); // unverändert: keine weitere Meldung
        assertThat(changed).hasSize(2);
    }

    @Test
    void closingNeedsAnEmptyListAndHoldsOnlyForThisVersion() {
        analyses.put(DOC, analysis(DOC));
        assertThatThrownBy(() -> reviews.close(DOC, KEY, "Erika Muster")).isInstanceOf(IllegalStateException.class)
                .hasMessage(DeadlineReviews.NOT_COMPLETE.formatted(1));
        reviews.enter(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030", "Erika Muster");
        DeadlineReview closed = reviews.close(DOC, KEY, "Erika Muster");
        assertThat(closed.matters().getFirst().assessment()).get().isInstanceOf(StandardConfirmed.class);

        // Neue Fassung: Abschluss veraltet, Angabe zu bestätigen; die neue Analyse hat beides nicht verworfen.
        analyses.put(NEXT, analysis(NEXT));
        DeadlineReview.Matter later = reviews.review(NEXT).matters().getFirst();
        assertThat(later.closureStale()).isTrue();
        assertThat(later.missing().open()).singleElement()
                .satisfies(entry -> assertThat(entry.remedy()).isEqualTo(WhatIsMissing.Remedy.INPUT));
        reviews.enter(NEXT, KEY, UserInput.Field.ORIGIN_YEAR, "2030", "Erika Muster");
        assertThat(reviews.reopen(NEXT, KEY).matters().getFirst().closure()).isEmpty();
    }

    @Test
    void withoutLegalSourcesNothingCanBeClosed() {
        knowledge.set(State.NOT_CONFIGURED);
        analyses.put(DOC, analysis(DOC));
        reviews.enter(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030", "Erika Muster");
        assertThatThrownBy(() -> reviews.close(DOC, KEY, "Erika Muster")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void duringAReanalysisNoEarlierResultIsShown() {
        analyses.put(DOC, analysis(DOC));
        assertThat(reviews.review(DOC).matters()).isNotEmpty();

        analyses.put(DOC, DocumentAnalysis.inProgress(DOC));

        assertThat(reviews.review(DOC).matters()).isEmpty();
    }

    @Test
    void aHitInTheLegalSourcesIsAnOpenCandidateFoundByTheIdentifiers() {
        hits = List.of(new LegalKnowledgeRepository.LegalHit("rechtsquellen", "/erlass-erfunden-4.pdf", "v1",
                "Erfundenes Rundschreiben 4", "", "", "Konto 9099 0000 11 bleibt bis 2031 offen", null, null, null,
                1.0, ""));
        analyses.put(DOC, analysis(DOC));
        reviews.enter(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030", "Erika Muster");
        DeadlineReview.Matter matter = reviews.review(DOC).matters().getFirst();
        assertThat(queries).last().satisfies(query -> {
            assertThat(query.text()).isEqualTo("9099000011");
            assertThat(query.accountType()).isEqualTo(BOOK_ADVANCE);
        });
        assertThat(matter.candidates()).singleElement().satisfies(c -> {
            assertThat(c.proven()).isFalse();
            assertThat(c.exception().id()).isEqualTo("rechtsquelle:rechtsquellen//erlass-erfunden-4.pdf");
        });
        assertThat(matter.missing().open()).extracting(WhatIsMissing.Entry::sentence)
                .containsExactly(DeadlineReviewer.LEGAL_HIT.formatted("Erfundenes Rundschreiben 4"));
        assertThatThrownBy(() -> reviews.close(DOC, KEY, "Erika Muster")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anIncompleteSearchOfTheLegalSourcesBlocksTheClosure() {
        searchComplete = false;
        analyses.put(DOC, analysis(DOC));
        reviews.enter(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030", "Erika Muster");

        assertThat(reviews.review(DOC).matters().getFirst().missing().open()).extracting(WhatIsMissing.Entry::sentence)
                .containsExactly(DeadlineReviewer.LEGAL_SEARCH_INCOMPLETE);
        assertThatThrownBy(() -> reviews.close(DOC, KEY, "Erika Muster")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void invalidInputsAreRefused() {
        assertThatThrownBy(() -> UserInput.of(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "zwanzig", "Erika Muster",
                CLOCK.instant())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UserInput.of(DOC, KEY, UserInput.Field.BOOK, "titel", "Erika Muster",
                CLOCK.instant())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UserInput.of(DOC, "", UserInput.Field.ORIGIN_YEAR, "2030", "Erika Muster",
                CLOCK.instant())).isInstanceOf(IllegalArgumentException.class);
    }
}
