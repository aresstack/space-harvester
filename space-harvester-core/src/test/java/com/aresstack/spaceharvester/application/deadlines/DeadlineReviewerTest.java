package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.DeviationConfirmed;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.StandardConfirmed;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.StandardProvisional;
import com.aresstack.spaceharvester.application.deadlines.LegalKnowledgeRepository.State;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing.Entry;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing.Kind;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing.Remedy;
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
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.ACCOUNT_CATEGORY;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOK;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOK_ADVANCE;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOK_CUSTODY;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.CATEGORY_PASS_THROUGH;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.DEADLINE_EXTENSION;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.DOCUMENT_KIND;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.ISSUER;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.MANAGER_NUMBER;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.OBJECT_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;

/** Die Liste „Was fehlt“ an erfundenen Erlassen (ADR 0035, Nachtrag Paket 4a). */
class DeadlineReviewerTest {

    private static final DocumentRef DOC = new DocumentRef("eakte", "/akte/erfunden-17.pdf", "etag-1");
    private static final DocumentRef NEXT = new DocumentRef("eakte", "/akte/erfunden-17.pdf", "etag-2");
    private static final Clock TODAY = Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC);
    private static final Instant AT = Instant.parse("2026-12-03T12:30:00Z");
    private static final DeadlineReviewer REVIEWER = new DeadlineReviewer(
            new DeadlineRuleEvaluator(new PublicDeadlineRules(), TODAY));
    /** Erfundene Kennzeichen. */
    private static final String KEY = "kz:0999123/77001122";

    private static ExtractedField fact(String key, String value) {
        return new ExtractedField(key, key, value, value, FieldStatus.EXPLICIT, ExtractionOrigin.REGEX,
                new Processor("test", "1"), true, new SourceReference("", 1, 0, 10, 20, value), Qualifier.NONE, "",
                "");
    }

    private static ExtractedField with(String key, String value, FieldStatus status, ExtractionOrigin origin,
                                       boolean verified, Qualifier qualifier) {
        return new ExtractedField(key, key, value, value, status, origin, new Processor("test", "1"), verified,
                new SourceReference("", 1, 0, 30, 40, "„" + value + "“"), qualifier, "", "");
    }

    /** Ein Konto mit erfundener Bewirtschafternummer „0999 123“ und Objektkonto „7700 1122“. */
    private static AnalysisSection account(String matterId, ExtractedField... more) {
        List<ExtractedField> fields = new java.util.ArrayList<>(List.of(fact(MANAGER_NUMBER, "0999 123"),
                fact(OBJECT_ACCOUNT, "7700 1122")));
        fields.addAll(List.of(more));
        return new AnalysisSection(matterId, "Konto 1", "Konto", fields);
    }

    private static DocumentAnalysis analysis(DocumentRef document, List<AnalysisNote> notes,
                                             AnalysisSection... sections) {
        return new DocumentAnalysis(document, AnalysisState.COMPLETED, List.of(sections), "", false, notes,
                List.of());
    }

    private static DeadlineReview review(DocumentAnalysis analysis, List<UserInput> inputs, State knowledge,
                                         Map<String, ExceptionCheckClosure> closures) {
        return REVIEWER.review(analysis, inputs, key -> Optional.ofNullable(closures.get(key)), knowledge, "g1");
    }

    private static UserInput input(DocumentRef document, String matterKey, UserInput.Field field, String value) {
        return UserInput.of(document, matterKey, field, value, "Erika Muster", AT);
    }

    @Test
    void aNotReleasedDocumentWithoutLegalSourcesNamesBothForTheWholeDocument() {
        DeadlineReview review = review(analysis(DOC, List.of(new AnalysisNote(AnalysisNote.Code.AI_NOT_RELEASED,
                        "nur Mustersuche")), account("sachverhalt-1", fact(BOOK, BOOK_ADVANCE))), List.of(),
                State.NOT_CONFIGURED, Map.of());
        assertThat(review.missing().open()).extracting(Entry::kind, Entry::remedy)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(Kind.AI_NOT_RUN, Remedy.RELEASE),
                        org.assertj.core.groups.Tuple.tuple(Kind.LEGAL_SOURCES_EMPTY, Remedy.SETUP));
        assertThat(review.missing().open().getFirst().sentence()).isEqualTo(DeadlineReviewer.AI_NOT_RELEASED);
    }

    @Test
    void theReleaseSentenceNamesTheStoreWhenItsNameIsKnown() {
        DocumentAnalysis analysis = analysis(DOC, List.of(new AnalysisNote(AnalysisNote.Code.AI_NOT_RELEASED,
                "nur Mustersuche")), account("sachverhalt-1", fact(BOOK, BOOK_ADVANCE)));
        // Freigegeben wird die ganze Ablage, nicht das Dokument (ADR 0028); kennt die Prüfung ihren Namen, sagt sie ihn.
        DeadlineReview named = REVIEWER.review(analysis, List.of(), key -> Optional.empty(), State.NOT_CONFIGURED, "g1",
                query -> new LegalKnowledgeRepository.Found(List.of(), true), hit -> Optional.empty(), "E-Akte");
        assertThat(named.missing().open().getFirst().sentence())
                .isEqualTo("Die E-Akte ist für die KI nicht freigegeben. Gelaufen ist nur die Mustersuche.");
        assertThat(named.missing().open().getFirst().request()).isEmpty();
    }

    @Test
    void anUnreadPartOfTheDocumentStaysOpenButDiscardedClaimsDoNot() {
        DeadlineReview review = review(analysis(DOC, List.of(
                        new AnalysisNote(AnalysisNote.Code.AI_PARTIAL, "Konto 1: Zeitüberschreitung",
                                new Processor("deadline-ai", "1")),
                        new AnalysisNote(AnalysisNote.Code.AI_PARTIAL, "Eine KI-Angabe ohne Beleg im Text wurde verworfen.",
                                ExtractionValidator.PROCESSOR)),
                account("sachverhalt-1", fact(BOOK, BOOK_ADVANCE))), List.of(), State.READY, Map.of());
        assertThat(review.missing().open()).singleElement().satisfies(entry -> {
            assertThat(entry.remedy()).isEqualTo(Remedy.REANALYZE);
            assertThat(entry.sentence()).isEqualTo(DeadlineReviewer.AI_PARTIAL.formatted("Konto 1: Zeitüberschreitung"));
        });
    }

    @Test
    void aConflictInTheHeaderIsListedForTheDocument() {
        AnalysisSection header = new AnalysisSection("", "", "Kopf", List.of(
                with(ISSUER, "Amt A", FieldStatus.CONFLICT, ExtractionOrigin.REGEX, true, Qualifier.NONE),
                with(ISSUER, "Amt B", FieldStatus.CONFLICT, ExtractionOrigin.REGEX, true, Qualifier.NONE)));
        DeadlineReview review = review(analysis(DOC, List.of(), header,
                account("sachverhalt-1", fact(BOOK, BOOK_ADVANCE))), List.of(), State.READY, Map.of());
        assertThat(review.missing().open()).extracting(Entry::kind).containsExactly(Kind.CONFLICT);
    }

    @Test
    void anUnverifiedIdentifierDoesNotMakeTheMatterKey() {
        AnalysisSection section = new AnalysisSection("sachverhalt-1", "Konto 1", "Konto", List.of(
                with(DeadlineFieldKeys.BOOKING_POINT, "9099 0000 11", FieldStatus.EXPLICIT, ExtractionOrigin.AI,
                        false, Qualifier.NONE)));
        assertThat(MatterKeys.of("sachverhalt-1", section.fields())).isEqualTo("pos:sachverhalt-1");
    }

    @Test
    void aTextThePatternSearchCallsALegalSourceIsOneWithoutMatters() {
        AnalysisSection header = new AnalysisSection("", "", "Kopf", List.of(
                fact(DeadlineFieldKeys.DOCUMENT_CLASS, DeadlineFieldKeys.CLASS_REFERENCE)
                        .withStatus(FieldStatus.DERIVED).withNote("Nachschlagetext; keine Sachverhalte gebildet")));
        DeadlineReview review = review(analysis(DOC, List.of(), header), List.of(), State.READY, Map.of());
        assertThat(review.classification().value()).isEqualTo(UserInput.LEGAL_SOURCE);
        assertThat(review.classification().reason()).isEqualTo("Nachschlagetext; keine Sachverhalte gebildet");
        assertThat(review.matters()).isEmpty();
    }

    @Test
    void theMatterKeyComesFromTheIdentifiersNotFromThePosition() {
        DeadlineReview first = review(analysis(DOC, List.of(), account("sachverhalt-1", fact(BOOK, BOOK_ADVANCE))),
                List.of(), State.READY, Map.of());
        DeadlineReview shifted = review(analysis(DOC, List.of(), account("sachverhalt-2", fact(BOOK, BOOK_ADVANCE))),
                List.of(), State.READY, Map.of());
        assertThat(first.matters()).singleElement().extracting(DeadlineReview.Matter::matterKey).isEqualTo(KEY);
        assertThat(shifted.matters()).singleElement().extracting(DeadlineReview.Matter::matterKey).isEqualTo(KEY);
        assertThat(MatterKeys.stable(KEY)).isTrue();
    }

    @Test
    void missingBookAndOriginYearAreInputsAndTheYearIsNeverTakenFromTheDocument() {
        DeadlineReview review = review(analysis(DOC, List.of(), account("sachverhalt-1")), List.of(), State.READY,
                Map.of());
        DeadlineReview.Matter matter = review.matters().getFirst();
        assertThat(matter.assessment()).isEmpty();
        assertThat(matter.missing().open()).extracting(Entry::sentence).containsExactly(DeadlineReviewer.BOOK_MISSING);
        assertThat(matter.missing().open().getFirst().subject()).isEqualTo(UserInput.Field.BOOK.name());

        DeadlineReview withBook = review(analysis(DOC, List.of(), account("sachverhalt-1")),
                List.of(input(DOC, KEY, UserInput.Field.BOOK, BOOK_ADVANCE)), State.READY, Map.of());
        DeadlineReview.Matter booked = withBook.matters().getFirst();
        assertThat(booked.assessment()).get().isInstanceOf(StandardProvisional.class);
        assertThat(booked.missing().open()).extracting(Entry::sentence)
                .containsExactly(DeadlineReviewer.ORIGIN_YEAR_MISSING);
        assertThat(booked.missing().done()).singleElement().satisfies(done -> {
            assertThat(done.settledBy()).isEqualTo(DeadlineReviewer.SETTLED_BY_USER);
            assertThat(done.sentence()).isEqualTo("Buch: Vorschuss");
        });
    }

    @Test
    void aBookConflictIsSettledByTheUsersChoice() {
        AnalysisSection both = account("sachverhalt-1",
                with(BOOK, BOOK_ADVANCE, FieldStatus.CONFLICT, ExtractionOrigin.REGEX, true, Qualifier.NONE),
                with(BOOK, BOOK_CUSTODY, FieldStatus.CONFLICT, ExtractionOrigin.AI, true, Qualifier.NONE));
        DeadlineReview open = review(analysis(DOC, List.of(), both), List.of(), State.READY, Map.of());
        assertThat(open.matters().getFirst().missing().open()).singleElement().satisfies(entry -> {
            assertThat(entry.kind()).isEqualTo(Kind.CONFLICT);
            assertThat(entry.remedy()).isEqualTo(Remedy.INPUT);
            assertThat(entry.location().hasRange()).isTrue();
        });
        DeadlineReview chosen = review(analysis(DOC, List.of(), both),
                List.of(input(DOC, KEY, UserInput.Field.BOOK, BOOK_CUSTODY),
                        input(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030")), State.READY, Map.of());
        DeadlineReview.Matter matter = chosen.matters().getFirst();
        assertThat(matter.missing().open()).isEmpty();
        assertThat(matter.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class,
                p -> assertThat(p.rule().id()).isEqualTo("rib-8-verwahrung"));
    }

    @Test
    void inputsOfAnEarlierVersionMustBeConfirmedAndDoNotCount() {
        DeadlineReview review = review(analysis(NEXT, List.of(), account("sachverhalt-1", fact(BOOK, BOOK_ADVANCE))),
                List.of(input(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030")), State.READY, Map.of());
        DeadlineReview.Matter matter = review.matters().getFirst();
        assertThat(matter.missing().open()).singleElement().satisfies(entry -> {
            assertThat(entry.sentence()).isEqualTo(DeadlineReviewer.TO_CONFIRM.formatted("Entstehungsjahr", "2030"));
            assertThat(entry.remedy()).isEqualTo(Remedy.INPUT);
        });
        assertThat(matter.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class,
                p -> assertThat(p.deadline().concrete()).isEmpty());
    }

    @Test
    void aRequestedExtensionAsksForTheApprovalAndAProvenExceptionIsListedAsDone() {
        DeadlineReview review = review(analysis(DOC, List.of(), account("sachverhalt-1", fact(BOOK, BOOK_ADVANCE),
                        fact(ACCOUNT_CATEGORY, CATEGORY_PASS_THROUGH),
                        with(DEADLINE_EXTENSION, "bis 30.06.2032", FieldStatus.EXPLICIT, ExtractionOrigin.REGEX, true,
                                Qualifier.REQUESTED))),
                List.of(input(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030")), State.READY, Map.of());
        DeadlineReview.Matter matter = review.matters().getFirst();
        assertThat(matter.assessment()).get().isInstanceOf(DeviationConfirmed.class);
        assertThat(matter.candidates()).hasSize(2);
        assertThat(matter.missing().open()).singleElement().satisfies(entry -> {
            assertThat(entry.kind()).isEqualTo(Kind.DOCUMENT_MISSING);
            assertThat(entry.sentence()).contains(DeadlineReviewer.REQUESTED_ONLY);
            // Befund und Aufforderung sind zwei Teile: Der Export zeigt nur den Befund, die Ansicht beides.
            assertThat(entry.sentence()).as("der Befund spricht niemanden an").doesNotContain("Lege");
            assertThat(entry.request()).isEqualTo(DeadlineReviewer.REQUESTED_ONLY_REQUEST);
            assertThat(entry.full()).endsWith("Ein Antrag ist keine Genehmigung. Lege die Genehmigung ab.");
            assertThat(entry.location().hasRange()).isTrue();
        });
        assertThat(matter.missing().done()).extracting(Entry::settledBy)
                .anySatisfy(by -> assertThat(by).startsWith("liegt vor: "));
    }

    @Test
    void anExtensionNotIssuedByTheMinistryIsAnOpenCandidate() {
        AnalysisSection header = new AnalysisSection("", "", "Dokument", List.of(fact(ISSUER, "Referat Erfunden")));
        DeadlineReview review = review(analysis(DOC, List.of(), header, account("sachverhalt-1",
                        fact(BOOK, BOOK_ADVANCE), with(DEADLINE_EXTENSION, "bis 30.06.2032", FieldStatus.EXPLICIT,
                                ExtractionOrigin.REGEX, true, Qualifier.GRANTED))),
                List.of(input(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030")), State.READY, Map.of());
        assertThat(review.matters().getFirst().missing().open()).singleElement().satisfies(entry -> {
            assertThat(entry.kind()).isEqualTo(Kind.PROOF_MISSING);
            assertThat(entry.sentence()).isEqualTo(DeadlineReviewer.ISSUER_NOT_COMPETENT);
        });
    }

    @Test
    void conflictsUnverifiedAiValuesAndNotFoundFieldsAreChecks() {
        DeadlineReview review = review(analysis(DOC, List.of(), account("sachverhalt-1", fact(BOOK, BOOK_ADVANCE),
                        with("frist.ende", "31.12.2027", FieldStatus.CONFLICT, ExtractionOrigin.REGEX, true,
                                Qualifier.NONE),
                        with("frist.ende", "31.12.2028", FieldStatus.CONFLICT, ExtractionOrigin.AI, true,
                                Qualifier.NONE),
                        with("konto.zweck", "Erstattung", FieldStatus.EXPLICIT, ExtractionOrigin.AI, false,
                                Qualifier.NONE),
                        with("frist.bedingung", "", FieldStatus.NOT_FOUND, ExtractionOrigin.AI, false,
                                Qualifier.NONE))),
                List.of(input(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030")), State.READY, Map.of());
        assertThat(review.matters().getFirst().missing().open())
                .filteredOn(entry -> entry.remedy() == Remedy.CHECK)
                .extracting(Entry::sentence)
                .containsExactly(DeadlineReviewer.FIELD_UNVERIFIED.formatted("konto.zweck", "Erstattung"),
                        DeadlineReviewer.FIELD_CONFLICT.formatted("frist.ende", "31.12.2027, 31.12.2028"),
                        DeadlineReviewer.FIELD_NOT_FOUND.formatted("frist.bedingung"));
    }

    @Test
    void theClosureConfirmsTheStandardOnlyForTheSameStand() {
        AnalysisSection plain = account("sachverhalt-1", fact(BOOK, BOOK_ADVANCE));
        ExceptionCheckClosure closure = new ExceptionCheckClosure("Erika Muster", AT, PublicDeadlineRules.VERSION,
                "g1", DOC, KEY);
        List<UserInput> year = List.of(input(DOC, KEY, UserInput.Field.ORIGIN_YEAR, "2030"));
        DeadlineReview closed = review(analysis(DOC, List.of(), plain), year, State.READY, Map.of(KEY, closure));
        assertThat(closed.matters().getFirst().assessment()).get().isInstanceOf(StandardConfirmed.class);
        assertThat(closed.matters().getFirst().closed()).isTrue();

        DeadlineReview later = review(analysis(NEXT, List.of(), plain),
                List.of(input(NEXT, KEY, UserInput.Field.ORIGIN_YEAR, "2030")), State.READY, Map.of(KEY, closure));
        assertThat(later.matters().getFirst().closureStale()).isTrue();
        assertThat(later.matters().getFirst().assessment()).get().isInstanceOf(StandardProvisional.class);
    }

    @Test
    void aDecreeWithoutAccountIsALegalSourceUnlessTheUserSaysOtherwise() {
        AnalysisSection header = new AnalysisSection("", "", "Dokument", List.of(fact(DOCUMENT_KIND, "Erlass")));
        DeadlineReview guessed = review(analysis(DOC, List.of(), header), List.of(), State.READY, Map.of());
        assertThat(guessed.classification().legalSource()).isTrue();
        assertThat(guessed.classification().fromUser()).isFalse();
        assertThat(guessed.matters()).isEmpty();

        DeadlineReview chosen = review(analysis(DOC, List.of(), header),
                List.of(input(DOC, "", UserInput.Field.CLASSIFICATION, UserInput.SINGLE_CASE)), State.READY,
                Map.of());
        assertThat(chosen.classification().legalSource()).isFalse();
        assertThat(chosen.classification().fromUser()).isTrue();
        assertThat(chosen.matters()).singleElement()
                .extracting(DeadlineReview.Matter::matterKey).isEqualTo(MatterKeys.WHOLE_DOCUMENT);
    }

    @Test
    void anUnfinishedAnalysisHasNothingToReview() {
        DeadlineReview review = REVIEWER.review(DocumentAnalysis.inProgress(DOC), List.of(), key -> Optional.empty(),
                State.READY, "g1");
        assertThat(review.openCount()).isZero();
        assertThat(review.matters()).isEmpty();
    }
}
