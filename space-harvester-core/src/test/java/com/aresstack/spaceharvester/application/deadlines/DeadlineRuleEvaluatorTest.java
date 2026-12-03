package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.DeviationConfirmed;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.Proof;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ProvisionalReason;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.StandardConfirmed;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.StandardProvisional;
import com.aresstack.spaceharvester.application.deadlines.DeadlineRuleEvaluator.Request;
import com.aresstack.spaceharvester.application.deadlines.DeadlineRuleEvaluator.Result;
import com.aresstack.spaceharvester.application.deadlines.LegalKnowledgeRepository.State;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.ACCOUNT_CATEGORY;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOK;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOK_ADVANCE;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOK_CUSTODY;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.CATEGORY_PASS_THROUGH;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOKING_POINT;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BUDGET_ITEM;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.DEADLINE_EXTENSION;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.SECTION;
import static org.assertj.core.api.Assertions.assertThat;

/** Grundsatz und Ausnahme an erfundenen Sachverhalten (ADR 0035, Abschnitt 6). */
class DeadlineRuleEvaluatorTest {

    private static final DocumentRef DOC = new DocumentRef("eakte", "/akte/erlass-erfunden.docx", "etag-1");
    private static final Clock TODAY = Clock.fixed(Instant.parse("2026-11-23T12:00:00Z"), ZoneOffset.UTC);
    private static final DeadlineRuleEvaluator EVALUATOR = new DeadlineRuleEvaluator(new PublicDeadlineRules(), TODAY);

    private static ExtractedField field(String key, String value, FieldStatus status, boolean verified,
                                        Qualifier qualifier) {
        return new ExtractedField(key, key, value, value, status, ExtractionOrigin.REGEX, new Processor("test", "1"),
                verified, SourceReference.NONE, qualifier, "", "");
    }

    private static ExtractedField fact(String key, String value) {
        return field(key, value, FieldStatus.EXPLICIT, true, Qualifier.NONE);
    }

    private static AnalysisSection matter(ExtractedField... fields) {
        return new AnalysisSection("m1", "Konto 1", "Konto", List.of(fields));
    }

    private static Result evaluate(AnalysisSection matter, Integer originYear, State knowledge,
                                   ExceptionCheckClosure closure) {
        return EVALUATOR.evaluate(new Request(DOC, matter, Optional.ofNullable(originYear), knowledge, "g1",
                Optional.ofNullable(closure)));
    }

    private static Result evaluateIssued(AnalysisSection matter, String issuer) {
        return EVALUATOR.evaluate(new Request(DOC, matter, Optional.of(2030), State.READY, "g1", Optional.empty(),
                Optional.ofNullable(issuer)));
    }

    private static AnalysisSection granted(String book, String quote) {
        ExtractedField extension = new ExtractedField(DEADLINE_EXTENSION, DEADLINE_EXTENSION, "bis 30.06.2032",
                "bis 30.06.2032", FieldStatus.EXPLICIT, ExtractionOrigin.AI, new Processor("test", "1"), true,
                new SourceReference("", 0, 0, 0, quote.length(), quote), Qualifier.GRANTED, "", "");
        return matter(fact(BOOK, book), extension);
    }

    // --- Paket 4b2: Steckbriefe der Rechtsquellen (erfundene Daten) ---

    private static final LegalKnowledgeRepository.LegalHit HIT = new LegalKnowledgeRepository.LegalHit(
            "rechtsquellen", "genehmigung-erfunden-7", "v1", "genehmigung-erfunden-7.pdf", "", "",
            "Die Frist für 9099000042 wird verlängert.", LegalKnowledgeRepository.Kind.UNKNOWN, null, null, 1.0, "");

    private static LegalSourceProfile profile(LegalKnowledgeRepository.Kind kind, String issuer, LocalDate until,
                                              String identifier) {
        return new LegalSourceProfile.Facts(kind, issuer, Optional.of(LocalDate.of(2026, 2, 1)), "Az. 7",
                Optional.of(LocalDate.of(2026, 1, 1)), Optional.ofNullable(until), List.of(identifier))
                .confirm("rechtsquellen", "genehmigung-erfunden-7", "v1", "tester",
                        Instant.parse("2026-11-20T10:00:00Z"));
    }

    private static Result withProfile(LegalSourceProfile profile) {
        AnalysisSection matter = matter(fact(BOOK, BOOK_ADVANCE), fact(BOOKING_POINT, "9099 0000 42"));
        return EVALUATOR.evaluate(new Request(DOC, matter, Optional.of(2030), State.READY, "g1", Optional.empty(),
                Optional.empty(), List.of(HIT), profile == null ? List.of() : List.of(profile)));
    }

    @Test
    void aConfirmedApprovalOfTheBmfWithMatchingIdentifierCarriesTheDeviation() {
        Result result = withProfile(profile(LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL,
                "Bundesministerium der Finanzen", LocalDate.of(2027, 12, 31), "9099 0000 42"));
        assertThat(result.assessment()).get().isInstanceOfSatisfying(DeviationConfirmed.class, d -> {
            assertThat(d.rule().legalBasis()).isEqualTo("Einzelgenehmigung vom 01.02.2026 (Az. 7)");
            assertThat(d.displaced().id()).isEqualTo("rib-6-vorschuss");
            assertThat(d.evidence().evidence()).anyMatch(e -> e.startsWith("Steckbrief bestätigt von tester"));
        });
    }

    @Test
    void withoutProfileOrWithAnotherIssuerTheHitStaysAnOpenCandidate() {
        assertThat(withProfile(null).candidates()).singleElement().satisfies(c -> {
            assertThat(c.exception().id()).startsWith(DeadlineRuleEvaluator.LEGAL_HIT);
            assertThat(c.legalEffect()).isEqualTo(Proof.OPEN);
        });
        Result other = withProfile(profile(LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL, "Mustermittelbehörde",
                LocalDate.of(2027, 12, 31), "9099 0000 42"));
        assertThat(other.assessment()).get().isInstanceOf(StandardProvisional.class);
        assertThat(other.candidates()).singleElement().satisfies(c -> {
            assertThat(c.exception().id()).startsWith(DeadlineRuleEvaluator.PROFILE);
            assertThat(c.matterRelation()).isEqualTo(Proof.PROVEN);
            assertThat(c.legalEffect()).isEqualTo(Proof.OPEN);
            assertThat(c.evidence()).anyMatch(e -> e.startsWith(DeadlineRuleEvaluator.ISSUER_NOT_COMPETENT));
        });
    }

    @Test
    void theSameApprovalFiledTwiceIsOneExceptionNotAConflict() {
        LegalSourceProfile first = profile(LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL,
                "Bundesministerium der Finanzen", LocalDate.of(2027, 12, 31), "9099 0000 42");
        LegalKnowledgeRepository.LegalHit copy = new LegalKnowledgeRepository.LegalHit("rechtsquellen",
                "genehmigung-erfunden-7-kopie", "v1", "genehmigung-erfunden-7 (2).pdf", "", "", "", null, null, null,
                1.0, "");
        LegalSourceProfile second = first.facts().confirm("rechtsquellen", copy.documentId(), "v1", "tester",
                Instant.parse("2026-11-20T10:00:00Z"));
        AnalysisSection matter = matter(fact(BOOK, BOOK_ADVANCE), fact(BOOKING_POINT, "9099 0000 42"));
        Result result = EVALUATOR.evaluate(new Request(DOC, matter, Optional.of(2030), State.READY, "g1",
                Optional.empty(), Optional.empty(), List.of(HIT, copy), List.of(first, second)));
        assertThat(result.conflicts()).isEmpty();
        assertThat(result.assessment()).get().isInstanceOf(DeviationConfirmed.class);
    }

    @Test
    void anExpiredOrForeignApprovalProvesNothing() {
        Result expired = withProfile(profile(LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL, "BMF",
                LocalDate.of(2026, 6, 30), "9099 0000 42"));
        assertThat(expired.candidates()).singleElement()
                .satisfies(c -> assertThat(c.effectiveness()).isEqualTo(Proof.NOT_PROVEN));
        Result foreign = withProfile(profile(LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL, "BMF",
                LocalDate.of(2027, 12, 31), "9099 0000 77"));
        assertThat(foreign.candidates()).singleElement()
                .satisfies(c -> assertThat(c.matterRelation()).isEqualTo(Proof.OPEN));
    }

    @Test
    void anOrdinaryAdvanceGetsOnlyAProvisionalStandardWithoutClosureOrKnowledge() {
        Result result = evaluate(matter(fact(BOOK, BOOK_ADVANCE)), 2030, State.EMPTY, null);
        assertThat(result.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class, p -> {
            assertThat(p.rule().id()).isEqualTo("rib-6-vorschuss");
            assertThat(p.reasons()).containsExactlyInAnyOrder(ProvisionalReason.KNOWLEDGE_EMPTY,
                    ProvisionalReason.UNCHECKED_EXCEPTIONS);
            assertThat(p.deadline().concrete()).contains(LocalDate.of(2031, 3, 31));
        });
    }

    @Test
    void passThroughMoneyBookedAsAdvanceDisplacesTheStandard() {
        Result result = evaluate(matter(fact(BOOK, BOOK_ADVANCE), fact(ACCOUNT_CATEGORY, CATEGORY_PASS_THROUGH)),
                2030, State.EMPTY, null);
        assertThat(result.assessment()).get().isInstanceOfSatisfying(DeviationConfirmed.class, d -> {
            assertThat(d.rule().id()).isEqualTo("rib-6-durchlaufend");
            assertThat(d.displaced().id()).isEqualTo("rib-6-vorschuss");
            assertThat(d.deadline().concrete()).contains(LocalDate.of(2032, 12, 31));
        });
    }

    @Test
    void withoutOriginYearThereIsNoDateAndTheExceptionStaysOpen() {
        Result result = evaluate(matter(fact(BOOK, BOOK_ADVANCE), fact(ACCOUNT_CATEGORY, CATEGORY_PASS_THROUGH)),
                null, State.READY, null);
        assertThat(result.missing()).contains("entstehungsjahr");
        assertThat(result.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class, p -> {
            assertThat(p.reasons()).contains(ProvisionalReason.NO_ORIGIN_DATE);
            assertThat(p.deadline().concrete()).isEmpty();
            assertThat(p.deadline().rule()).contains("drei Monate");
            assertThat(p.candidates()).singleElement().satisfies(c -> {
                assertThat(c.exception().id()).isEqualTo("rib-6-durchlaufend");
                assertThat(c.effectiveness()).isEqualTo(Proof.OPEN);
            });
        });
    }

    @Test
    void aProvenExceptionKeepsTheOpenCandidatesBesideIt() {
        // D3 (Urteil Paket 4a): Nichts fällt weg, wenn eine Ausnahme belegt ist.
        Result result = evaluate(matter(fact(BOOK, BOOK_ADVANCE), fact(ACCOUNT_CATEGORY, CATEGORY_PASS_THROUGH),
                field(DEADLINE_EXTENSION, "bis 30.06.2032", FieldStatus.EXPLICIT, true, Qualifier.REQUESTED)),
                2030, State.READY, null);
        assertThat(result.assessment()).get().isInstanceOf(DeviationConfirmed.class);
        assertThat(result.candidates()).extracting(c -> c.exception().id())
                .containsExactlyInAnyOrder("rib-6-durchlaufend", "bho-60-1-einwilligung");
        assertThat(result.candidates()).filteredOn(c -> !c.proven()).singleElement()
                .satisfies(c -> assertThat(c.legalEffect()).isEqualTo(Proof.NOT_PROVEN));
    }

    @Test
    void aRequestedExtensionIsNoApproval() {
        Result result = evaluate(matter(fact(BOOK, BOOK_ADVANCE), field(DEADLINE_EXTENSION, "bis 30.06.2032",
                FieldStatus.EXPLICIT, true, Qualifier.REQUESTED)), 2030, State.READY, null);
        assertThat(result.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class,
                p -> assertThat(p.candidates()).singleElement().satisfies(c -> {
                    assertThat(c.exception().id()).isEqualTo("bho-60-1-einwilligung");
                    assertThat(c.legalEffect()).isEqualTo(Proof.NOT_PROVEN);
                }));
    }

    @Test
    void aGrantedExtensionDisplacesTheStandardWithItsOwnWording() {
        Result result = evaluateIssued(matter(fact(BOOK, BOOK_CUSTODY), field(DEADLINE_EXTENSION, "bis 30.06.2032",
                FieldStatus.EXPLICIT, true, Qualifier.GRANTED)), "Bundesministerium der Finanzen");
        assertThat(result.assessment()).get().isInstanceOfSatisfying(DeviationConfirmed.class, d -> {
            assertThat(d.rule().id()).isEqualTo("rib-8-bmf");
            assertThat(d.deadline().rule()).contains("bis 30.06.2032");
            assertThat(d.deadline().concrete()).isEmpty();
        });
    }

    @Test
    void theAbolishedDeadlineOfSection7EndedWith2024() {
        Result result = evaluate(matter(fact(BOOK, BOOK_CUSTODY), fact(SECTION, "7")), 2026, State.READY, null);
        assertThat(result.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class, p -> {
            assertThat(p.reasons()).contains(ProvisionalReason.UNCHECKED_EXCEPTIONS);
            assertThat(p.candidates()).singleElement().satisfies(c -> {
                assertThat(c.exception().id()).isEqualTo("rib-anl2-abschnitt-7");
                assertThat(c.effectiveness()).isEqualTo(Proof.NOT_PROVEN);
                assertThat(c.evidence()).anyMatch(e -> e.startsWith("Nur gültig bis 31.12.2024")
                        && e.contains("Nr. 10"));
            });
        });
    }

    @Test
    void beforeItsEndTheAbolishedDeadlineDisplacedTheStandard() {
        DeadlineRuleEvaluator in2024 = new DeadlineRuleEvaluator(new PublicDeadlineRules(),
                Clock.fixed(Instant.parse("2024-06-01T00:00:00Z"), ZoneOffset.UTC));
        Result result = in2024.evaluate(new Request(DOC, matter(fact(BOOK, BOOK_CUSTODY),
                fact(BOOKING_POINT, "9070000097")), Optional.of(2023), State.READY, "g1", Optional.empty()));
        assertThat(result.assessment()).get().isInstanceOfSatisfying(DeviationConfirmed.class, d -> {
            assertThat(d.rule().id()).isEqualTo("rib-anl2-abschnitt-7");
            assertThat(d.deadline().rule()).isEqualTo("von den Fristen ausgenommen");
        });
    }

    @Test
    void aBookingAccountNamedHaushaltsstelleIsABookingPoint() {
        AnalysisSection matter = matter(fact(BOOK, BOOK_CUSTODY), fact(BUDGET_ITEM, "9071 0000 96"));
        assertThat(DeadlineRuleEvaluator.bookingPoints(matter)).containsExactly("9071000096");
        assertThat(DeadlineRuleEvaluator.bookingPoints(matter(fact(BUDGET_ITEM, "0813 119 99")))).isEmpty();
        assertThat(evaluate(matter, 2026, State.READY, null).assessment()).get()
                .isInstanceOfSatisfying(StandardProvisional.class, p -> assertThat(p.candidates())
                        .extracting(c -> c.exception().id()).containsExactly("rib-anl2-abschnitt-8"));
    }

    @Test
    void anUnclearedPaymentAtTheCashOfficeRunsUntilTheSecondYearAfterBooking() {
        Result result = evaluate(matter(fact(BOOK, BOOK_CUSTODY),
                fact(ACCOUNT_CATEGORY, PublicDeadlineRules.CATEGORY_UNCLEARED)), 2025, State.READY, null);
        assertThat(result.assessment()).get().isInstanceOfSatisfying(DeviationConfirmed.class, d -> {
            assertThat(d.rule().id()).isEqualTo("rib-9223-ungeklaert");
            assertThat(d.deadline().rule()).contains("zweiten auf die Buchung folgenden Haushaltsjahres");
            assertThat(d.deadline().concrete()).as("Buchungsjahr ist nicht belegt").isEmpty();
        });
    }

    @Test
    void procedureRulesDisplaceNothingAndBewiBundStartsIn2027() {
        PublicDeadlineRules catalog = new PublicDeadlineRules();
        DeadlineRule bewi = catalog.rule("bewi-5-5-verwahrung").orElseThrow();
        assertThat(bewi.type()).isEqualTo(DeadlineRule.RuleType.PROCEDURE);
        assertThat(bewi.validOn(LocalDate.of(2026, 11, 23))).isEqualTo(Proof.NOT_PROVEN);
        assertThat(bewi.validOn(LocalDate.of(2027, 1, 1))).isEqualTo(Proof.PROVEN);
        assertThat(bewi.wording()).endsWith("ist im gleichen Haushaltsjahr anzuordnen.");
        assertThat(catalog.rule("rib-9223-kleinbetrag").orElseThrow().type())
                .as("sechs Monate sind keine allgemeine Ausgleichsfrist").isEqualTo(DeadlineRule.RuleType.PROCEDURE);
        assertThat(catalog.rule("rib-6-vorschuss").orElseThrow().type()).isEqualTo(DeadlineRule.RuleType.BASE_DEADLINE);
        assertThat(catalog.rule("rib-6-durchlaufend").orElseThrow().type())
                .isEqualTo(DeadlineRule.RuleType.SPECIAL_DEADLINE);
        assertThat(catalog.rule("rib-8-bmf").orElseThrow().approvalRequired()).isTrue();
        assertThat(catalog.rule("rib-anl2-abschnitt-8").orElseThrow().validOn(LocalDate.of(2025, 1, 1)))
                .isEqualTo(Proof.NOT_PROVEN);
        Result custody = evaluate(matter(fact(BOOK, BOOK_CUSTODY)), 2027, State.READY, null);
        assertThat(custody.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class,
                p -> assertThat(p.rule().id()).isEqualTo("rib-8-verwahrung"));
    }

    @Test
    void theBmfItselfGrantsWithoutAGrantWord() {
        assertThat(evaluateIssued(granted(BOOK_ADVANCE, "Die Frist wird bis zum 30.06.2032 verlängert."), "BMF")
                .assessment()).get().isInstanceOfSatisfying(DeviationConfirmed.class,
                        d -> assertThat(d.rule().id()).isEqualTo("bho-60-1-einwilligung"));
    }

    @Test
    void anotherIssuerLeavesTheCompetenceOpen() {
        Result result = evaluateIssued(granted(BOOK_ADVANCE, "Die Frist wird bis zum 30.06.2032 verlängert."),
                "Bewirtschafter 0991");
        assertThat(result.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class,
                p -> assertThat(p.candidates()).singleElement().satisfies(c -> {
                    assertThat(c.legalEffect()).isEqualTo(Proof.OPEN);
                    assertThat(c.evidence()).anyMatch(e -> e.startsWith("Genehmigungsbefugnis ungeklärt")
                            && e.contains("Bewirtschafter 0991"));
                }));
    }

    @Test
    void aReportedBmfApprovalMustBeProven() {
        Result result = evaluateIssued(granted(BOOK_CUSTODY,
                "Mit Genehmigung des BMF wird die Frist bis zum 30.06.2032 verlängert."), "Bewirtschafter 0991");
        assertThat(result.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class,
                p -> assertThat(p.candidates()).singleElement().satisfies(c -> {
                    assertThat(c.legalEffect()).isEqualTo(Proof.OPEN);
                    assertThat(c.evidence()).contains(DeadlineRuleEvaluator.GRANT_CLAIMED);
                }));
    }

    @Test
    void withoutIssuerAGrantStaysOpen() {
        Result result = evaluate(granted(BOOK_ADVANCE, "Die Frist wird bis zum 30.06.2032 verlängert."), 2030,
                State.READY, null);
        assertThat(result.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class,
                p -> assertThat(p.candidates()).singleElement().satisfies(c -> {
                    assertThat(c.legalEffect()).isEqualTo(Proof.OPEN);
                    assertThat(c.evidence()).contains(DeadlineRuleEvaluator.ISSUER_UNPROVEN);
                }));
    }

    @Test
    void onlyAMatchingClosureConfirmsTheStandard() {
        ExceptionCheckClosure closure = new ExceptionCheckClosure("angelo", Instant.EPOCH,
                PublicDeadlineRules.VERSION, "g1", DOC, "m1");
        assertThat(evaluate(matter(fact(BOOK, BOOK_CUSTODY)), 2030, State.READY, closure).assessment()).get()
                .isInstanceOfSatisfying(StandardConfirmed.class, c -> {
                    assertThat(c.rule().id()).isEqualTo("rib-8-verwahrung");
                    assertThat(c.deadline().concrete()).contains(LocalDate.of(2031, 3, 31));
                });
        ExceptionCheckClosure oldCatalog = new ExceptionCheckClosure("angelo", Instant.EPOCH, "public-0", "g1",
                DOC, "m1");
        assertThat(evaluate(matter(fact(BOOK, BOOK_CUSTODY)), 2030, State.READY, oldCatalog).assessment()).get()
                .isInstanceOf(StandardProvisional.class);
        assertThat(evaluate(matter(fact(BOOK, BOOK_CUSTODY)), 2030, State.EMPTY, closure).assessment()).get()
                .isInstanceOf(StandardProvisional.class);
    }

    @Test
    void missingOrConflictingBookDecidesNothing() {
        Result missing = evaluate(matter(), 2030, State.READY, null);
        assertThat(missing.assessment()).isEmpty();
        assertThat(missing.missing()).containsExactly(BOOK);
        Result conflict = evaluate(matter(field(BOOK, BOOK_ADVANCE, FieldStatus.CONFLICT, true, Qualifier.NONE),
                field(BOOK, BOOK_CUSTODY, FieldStatus.CONFLICT, true, Qualifier.NONE)), 2030, State.READY, null);
        assertThat(conflict.assessment()).isEmpty();
        assertThat(conflict.conflicts()).containsExactly(BOOK);
    }

    @Test
    void unverifiedFactsCountForNothing() {
        Result result = evaluate(matter(fact(BOOK, BOOK_ADVANCE), field(ACCOUNT_CATEGORY, CATEGORY_PASS_THROUGH,
                FieldStatus.EXPLICIT, false, Qualifier.NONE)), 2030, State.READY, null);
        assertThat(result.assessment()).get().isInstanceOfSatisfying(StandardProvisional.class,
                p -> assertThat(p.candidates()).isEmpty());
    }

    @Test
    void everyPublicRuleCarriesWordingSourceAndAKnownDisplacedRule() {
        PublicDeadlineRules catalog = new PublicDeadlineRules();
        List<String> ids = new ArrayList<>(catalog.rules().stream().map(DeadlineRule::id).toList());
        assertThat(ids).doesNotHaveDuplicates();
        for (DeadlineRule rule : catalog.rules()) {
            assertThat(rule.sources()).isNotEmpty();
            assertThat(rule.locator()).as("Fundstelle " + rule.id()).isNotBlank();
            rule.displaces().ifPresent(id -> assertThat(catalog.rule(id)).isPresent());
        }
        assertThat(catalog.rule("rib-6-durchlaufend").orElseThrow().wording())
                .contains("Durchlaufende Gelder, die als Vorschuss gebucht werden, sind spätestens zum Ende des "
                        + "zweiten auf ihre Entstehung folgenden Haushaltsjahres auszugleichen.");
        assertThat(catalog.rule("bho-60-1-einwilligung").orElseThrow().validFrom()).isEmpty();
    }
}
