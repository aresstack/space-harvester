package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.Processor;
import com.aresstack.spaceharvester.application.extraction.Qualifier;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import com.aresstack.spaceharvester.application.text.TextSpan;
import org.junit.jupiter.api.Test;

import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Die Validierung liest eine Verneinung wie die Regex-Stufe (Ticket #1303 Punkt 2); alle Sätze sind erfunden. */
class ExtractionValidatorTest {

    private static final Processor AI = new Processor("deadline-ai", "test/1");

    @Test
    void aNegatedQuoteDoesNotConfirmAnExtension() {
        ExtractedField granted = check("Die Frist wird nicht verlängert.", DEADLINE_EXTENSION, "Verlängerung",
                Qualifier.GRANTED);
        assertThat(granted.verified()).as("„wird … verlängert“ allein wäre eine Genehmigung").isFalse();
        assertThat(granted.note()).as("ein Grund, nicht zwei").isEqualTo(ExtractionValidator.NOTE_NEGATED);

        ExtractedField plain = check("Die Frist wird nicht verlängert.", DEADLINE_EXTENSION, "Verlängerung",
                Qualifier.NONE);
        assertThat(plain.verified()).isFalse();
        assertThat(plain.note()).isEqualTo(ExtractionValidator.NOTE_NEGATED);

        ExtractedField requested = check("Eine Verlängerung wurde nicht beantragt.", DEADLINE_EXTENSION,
                "Verlängerung", Qualifier.REQUESTED);
        assertThat(requested.verified()).isFalse();

        ExtractedField real = check("Die Verlängerung bis zum 30.06.2028 wird genehmigt.", DEADLINE_EXTENSION,
                "bis 30.06.2028", Qualifier.GRANTED);
        assertThat(real.verified()).isTrue();
        assertThat(real.note()).isEmpty();
    }

    @Test
    void aQuoteInTheFirstPersonConfirmsAGrant() {
        ExtractedField granted = check("Der Verlängerung der Frist bis zum 30.06.2028 stimme ich zu.",
                DEADLINE_EXTENSION, "bis 30.06.2028", Qualifier.GRANTED);
        assertThat(granted.verified()).as("die übliche Form einer Genehmigung im Erlass").isTrue();
        assertThat(granted.note()).isEmpty();

        ExtractedField refused = check("Der Verlängerung der Frist stimme ich nicht zu.", DEADLINE_EXTENSION,
                "Verlängerung", Qualifier.GRANTED);
        assertThat(refused.verified()).isFalse();

        ExtractedField noObjection = check("Gegen die Verlängerung der Frist bis zum 30.06.2028 bestehen keine"
                + " Bedenken.", DEADLINE_EXTENSION, "bis 30.06.2028", Qualifier.GRANTED);
        assertThat(noObjection.verified()).as("„keine Bedenken“ stimmt zu und verneint nichts").isTrue();
        assertThat(noObjection.note()).isEmpty();

        ExtractedField onlyPossible = check("Der Verlängerung der Frist kann ich zustimmen.", DEADLINE_EXTENSION,
                "Verlängerung", Qualifier.GRANTED);
        assertThat(onlyPossible.verified()).as("die Grundform entscheidet nichts").isFalse();
        assertThat(onlyPossible.note()).isEqualTo("Zitat nennt keine Genehmigung");
    }

    @Test
    void aQuoteThatOnlyAssumesOrAsksForConsentConfirmsNoGrant() {
        assertThat(check("Eine Verlängerung der Frist würden wir genehmigen.", DEADLINE_EXTENSION, "Verlängerung",
                Qualifier.GRANTED).note()).as("Annahme").isEqualTo("Zitat nennt keine Genehmigung");
        assertThat(check("Die Verlängerung der Frist gilt nur, sofern auch ich zustimme.", DEADLINE_EXTENSION,
                "Verlängerung", Qualifier.GRANTED).note()).as("Bedingung").isEqualTo("Zitat nennt keine Genehmigung");
        assertThat(check("Bitte bestätigen Sie, dass gegen die Verlängerung der Frist keine Bedenken bestehen.",
                DEADLINE_EXTENSION, "Verlängerung", Qualifier.GRANTED).note()).as("erbetene Erklärung")
                .isEqualTo("Zitat nennt keine Genehmigung");
    }

    @Test
    void aNegationInAnotherClauseKeepsTheStatementButNotTheGrant() {
        String quote = "Die Verlängerung wird genehmigt, soweit das Konto nicht überzogen wird.";

        assertThat(check(quote, DEADLINE_EXTENSION, "Verlängerung", Qualifier.NONE).verified())
                .as("die Verlängerung selbst ist nicht verneint").isTrue();
        ExtractedField granted = check(quote, DEADLINE_EXTENSION, "Verlängerung", Qualifier.GRANTED);
        assertThat(granted.verified()).as("wie die Regex-Stufe: Genehmigung in einem Satz mit Verneinung").isFalse();
        assertThat(granted.note()).isEqualTo(ExtractionValidator.NOTE_GRANT_NEGATION);
    }

    @Test
    void aNegatedCategoryIsNotConfirmed() {
        assertThat(category("Es handelt sich nicht um durchlaufende Gelder.", CATEGORY_PASS_THROUGH).note())
                .isEqualTo(ExtractionValidator.NOTE_NEGATED);
        assertThat(category("Für das Konto fallen keine durchlaufenden Gelder an.", CATEGORY_PASS_THROUGH).verified())
                .isFalse();
        assertThat(category("Es handelt sich nicht um Vorschüsse, sondern um durchlaufende Gelder.",
                CATEGORY_PASS_THROUGH).verified()).as("verneint ist der andere Teilsatz").isTrue();
        assertThat(category("Da es sich um durchlaufende Gelder handelt, ist kein Ausgleich nötig.",
                CATEGORY_PASS_THROUGH).verified()).isTrue();
        assertThat(category("Es handelt sich nicht um Vorschüsse, durchlaufende Gelder oder Sicherheitsleistungen.",
                CATEGORY_PASS_THROUGH).note()).as("die Verneinung reicht über das Komma der Aufzählung")
                .isEqualTo(ExtractionValidator.NOTE_NEGATED);
    }

    @Test
    void aCategoryWithoutPatternIsUnconfirmedOnAnyNegation() {
        ExtractedField negated = category("Es handelt sich nicht um eine Sicherheitsleistung.",
                PublicDeadlineRules.CATEGORY_SECURITY);
        assertThat(negated.verified()).as("im Zweifel unbestätigt").isFalse();
        assertThat(negated.note()).isEqualTo(ExtractionValidator.NOTE_NEGATION);

        assertThat(category("Es handelt sich um eine Sicherheitsleistung.", PublicDeadlineRules.CATEGORY_SECURITY)
                .verified()).isTrue();
    }

    @Test
    void aNegatedExceptionIsNotConfirmed() {
        ExtractedField negated = check("Eine Ausnahme wird nicht zugelassen.", DEADLINE_EXCEPTION, "Ausnahme",
                Qualifier.NONE);
        assertThat(negated.verified()).isFalse();
        assertThat(negated.note()).isEqualTo(ExtractionValidator.NOTE_NEGATED);

        assertThat(check("Von dieser Frist ausgenommen sind Beträge, die nicht verzinst werden.", DEADLINE_EXCEPTION,
                "Beträge", Qualifier.NONE).verified()).as("verneint ist nur der Nebensatz").isTrue();
    }

    @Test
    void theDocumentSettingTheDeviatingDeadlineItselfCountsAsInThePatternStage() {
        ExtractedField own = check("Abweichend von Nr. 6 VO/VW-RiB sind die Beträge spätestens bis zum 31.03.2028"
                + " auszugleichen.", DEADLINE_EXCEPTION, "bis 31.03.2028", Qualifier.GRANTED);
        assertThat(own.verified()).isTrue();
        assertThat(own.note()).isEqualTo(IdentifierExtractor.NOTE_OWN_DEADLINE);

        ExtractedField contrast = check("Die Beträge sind abweichend von Nr. 6 VO/VW-RiB nicht innerhalb des"
                + " Haushaltsjahres ihrer Entstehung, sondern spätestens bis zum 31.03.2028 auszugleichen.",
                DEADLINE_EXCEPTION, "bis 31.03.2028", Qualifier.GRANTED);
        assertThat(contrast.verified()).as("„nicht …, sondern …“ setzt die Frist hinter „sondern“").isTrue();

        ExtractedField negated = check("Abweichend von Nr. 6 VO/VW-RiB sind die Beträge nicht bis zum 31.03.2028"
                + " auszugleichen.", DEADLINE_EXCEPTION, "bis 31.03.2028", Qualifier.GRANTED);
        assertThat(negated.verified()).isFalse();
        assertThat(negated.note()).contains(ExtractionValidator.NOTE_NEGATED);

        ExtractedField report = check("Abweichend von der Regel wurden die Beträge spätestens bis zum 31.03.2025"
                + " ausgeglichen.", DEADLINE_EXCEPTION, "bis 31.03.2025", Qualifier.GRANTED);
        assertThat(report.verified()).as("ein Bericht regelt nichts").isFalse();
        assertThat(report.note()).isEqualTo("Zitat nennt keine Genehmigung");

        ExtractedField possible = check("Abweichend von Nr. 6 VO/VW-RiB können die Beträge bis zum 31.03.2028"
                + " ausgeglichen werden.", DEADLINE_EXCEPTION, "bis 31.03.2028", Qualifier.GRANTED);
        assertThat(possible.verified()).as("ein Möglichkeitswort setzt nichts").isFalse();
        assertThat(possible.note()).isEqualTo("Zitat nennt keine Genehmigung");
    }

    @Test
    void aDeniedDeviationConfirmsNoDeadlineOfTheDocument() {
        ExtractedField denied = check("Nicht abweichend von Nr. 6 VO/VW-RiB, sondern nach der allgemeinen Regel sind"
                + " die Beträge bis zum 31.03.2028 auszugleichen.", DEADLINE_EXCEPTION, "bis 31.03.2028",
                Qualifier.GRANTED);
        assertThat(denied.verified()).as("der Satz wendet die allgemeine Regel an").isFalse();
        assertThat(denied.note()).contains(ExtractionValidator.NOTE_NEGATED)
                .doesNotContain(IdentifierExtractor.NOTE_OWN_DEADLINE);

        ExtractedField notApplied = check("Abweichend von Nr. 6 VO/VW-RiB wird nicht verfahren; die Beträge sind bis"
                + " zum 31.03.2028 auszugleichen.", DEADLINE_EXCEPTION, "bis 31.03.2028", Qualifier.GRANTED);
        assertThat(notApplied.verified()).isFalse();
        assertThat(notApplied.note()).contains(ExtractionValidator.NOTE_NEGATED);

        ExtractedField behindContrast = check("Die Beträge sind nicht innerhalb von sechs Monaten, sondern abweichend"
                + " von Nr. 6 VO/VW-RiB spätestens bis zum 31.03.2028 auszugleichen.", DEADLINE_EXCEPTION,
                "bis 31.03.2028", Qualifier.GRANTED);
        assertThat(behindContrast.verified()).as("die Abweichung steht hinter „sondern“ und gilt").isTrue();
    }

    @Test
    void aDeadlineStatementMayBeNegated() {
        ExtractedField statement = check("Die Verwahrung darf nicht über das Ende des zweiten folgenden"
                + " Haushaltsjahres hinaus bestehen.", DEADLINE_STATEMENT, "Ende des zweiten folgenden Haushaltsjahres",
                Qualifier.NONE);

        assertThat(statement.verified()).as("die Verneinung ist hier die Regel selbst").isTrue();
        assertThat(statement.note()).isEmpty();
    }

    @Test
    void aTermHyphenatedAtTheLineEndIsReadLikeInTheReadingText() {
        String text = "Die Frist wird nicht ver-\nlängert.";

        ExtractedField field = check(text, DEADLINE_EXTENSION, "Verlängerung", Qualifier.NONE);

        assertThat(field.note()).as("der Begriff wird trotz Trennung gefunden").isEqualTo(
                ExtractionValidator.NOTE_NEGATED);
        assertThat(text.substring(field.source().start(), field.source().end())).as("Fundstelle im Originaltext")
                .isEqualTo(text);
    }

    private static ExtractedField category(String text, String value) {
        return check(text, ACCOUNT_CATEGORY, value, Qualifier.NONE);
    }

    /** Eine KI-Angabe, deren Zitat der ganze Text ist. */
    private static ExtractedField check(String text, String key, String value, Qualifier qualifier) {
        ExtractedField field = new ExtractedField(key, key, value, value, FieldStatus.EXPLICIT, ExtractionOrigin.AI, AI,
                false, new SourceReference(SECTION_DEADLINES, 0, 0, text), qualifier, "", "");
        TextSpan whole = new TextSpan(0, text.length());
        ExtractedField checked = ExtractionValidator.check(text, field, whole, whole);
        if (checked == null) {
            throw new AssertionError("Zitat nicht im Text gefunden: " + text);
        }
        return checked;
    }
}
