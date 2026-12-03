package com.aresstack.spaceharvester.application.deadlines;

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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Steckbrief einer Rechtsquelle (Paket 4b2), mit erfundenen Daten. */
class LegalSourceProfileTest {

    private static final DocumentRef DOC = new DocumentRef("eakte", "/akte/genehmigung-erfunden.pdf", "etag-1");

    private static ExtractedField field(String key, String value, FieldStatus status, boolean verified) {
        return new ExtractedField(key, key, value, value, status, ExtractionOrigin.REGEX, new Processor("test", "1"),
                verified, SourceReference.NONE, Qualifier.NONE, "", "");
    }

    @Test
    void theDraftTakesOnlyProvenFactsOfTheDocument() {
        DocumentAnalysis analysis = new DocumentAnalysis(DOC, AnalysisState.COMPLETED, List.of(
                new AnalysisSection("", "", DeadlineFieldKeys.SECTION_DOCUMENT, List.of(
                        field(DeadlineFieldKeys.DOCUMENT_KIND, "Genehmigung", FieldStatus.EXPLICIT, true),
                        field(DeadlineFieldKeys.ISSUER, "Bundesministerium der Finanzen", FieldStatus.EXPLICIT,
                                true),
                        field(DeadlineFieldKeys.DOCUMENT_DATE, "2026-02-01", FieldStatus.EXPLICIT, true),
                        field(DeadlineFieldKeys.FILE_REFERENCE, "Az. 7", FieldStatus.EXPLICIT, false),
                        field(DeadlineFieldKeys.VALID_UNTIL, "2027-12-31", FieldStatus.DERIVED, true))),
                new AnalysisSection("m1", "Konto", DeadlineFieldKeys.SECTION_ACCOUNT, List.of(
                        field(DeadlineFieldKeys.BOOKING_POINT, "9099 0000 42", FieldStatus.EXPLICIT, true),
                        field(DeadlineFieldKeys.OBJECT_ACCOUNT, "12345678", FieldStatus.CONFLICT, true)))),
                null, false);

        LegalSourceProfile.Facts draft = LegalSourceProfile.draft(analysis);

        assertThat(draft.kind()).isEqualTo(LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL);
        assertThat(draft.issuer()).isEqualTo("Bundesministerium der Finanzen");
        assertThat(draft.date()).contains(LocalDate.of(2026, 2, 1));
        assertThat(draft.fileReference()).as("unbestätigt bleibt leer").isEmpty();
        assertThat(draft.validUntil()).contains(LocalDate.of(2027, 12, 31));
        assertThat(draft.identifiers()).as("nur belegte Kennzeichen, nur Ziffern").containsExactly("9099000042");
    }

    @Test
    void aProfileBelongsToOnePageAndNeedsAUser() {
        LegalSourceProfile profile = LegalSourceProfile.Facts.EMPTY.confirm("rechtsquellen", "seite-1", "v1",
                "tester", Instant.EPOCH);
        assertThat(profile.describes(new LegalKnowledgeRepository.LegalHit("rechtsquellen", "seite-1", "v1", "", "",
                "", "", null, null, null, 0, ""))).isTrue();
        assertThat(profile.describes(new LegalKnowledgeRepository.LegalHit("rechtsquellen", "seite-1", "v2", "", "",
                "", "", null, null, null, 0, ""))).as("geänderte Datei: neu bestätigen").isFalse();
        assertThat(profile.describes(new LegalKnowledgeRepository.LegalHit("rechtsquellen", "seite-2", "", "", "",
                "", "", null, null, null, 0, ""))).isFalse();
        assertThatThrownBy(() -> LegalSourceProfile.Facts.EMPTY.confirm("q", "p", "", " ", Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
