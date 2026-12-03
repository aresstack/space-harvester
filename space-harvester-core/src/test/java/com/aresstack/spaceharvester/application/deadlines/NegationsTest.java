package com.aresstack.spaceharvester.application.deadlines;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Die Reichweite einer Verneinung: Sie trifft nur den Teilsatz, in dem sie steht. */
class NegationsTest {

    private static final String TERM = "durchlaufende Gelder";

    @Test
    void aNegationInTheSameClauseHitsTheTerm() {
        assertThat(reach("Es handelt sich nicht um durchlaufende Gelder.")).isEqualTo(Negations.Reach.SAME_CLAUSE);
        assertThat(reach("Es handelt sich nicht um\ndurchlaufende Gelder.")).as("über den Zeilenumbruch")
                .isEqualTo(Negations.Reach.SAME_CLAUSE);
        assertThat(reach("Es sind keine durchlaufenden Gelder.", "durchlaufenden Gelder"))
                .isEqualTo(Negations.Reach.SAME_CLAUSE);
    }

    @Test
    void aNegationInAnotherClauseDoesNotHitTheTerm() {
        assertThat(reach("Da es sich um durchlaufende Gelder handelt, ist kein Ausgleich nötig."))
                .isEqualTo(Negations.Reach.ELSEWHERE);
        assertThat(reach("Es handelt sich um durchlaufende Gelder und nicht um Vorschüsse."))
                .as("„und nicht“ beginnt einen neuen Teilsatz").isEqualTo(Negations.Reach.ELSEWHERE);
        assertThat(reach("Der Antrag ist nicht vollständig. Es handelt sich um durchlaufende Gelder."))
                .as("Satzende im selben Text").isEqualTo(Negations.Reach.ELSEWHERE);
    }

    @Test
    void aNegationBeforeAnInsertionStillHitsTheTerm() {
        assertThat(reach("Es handelt sich nicht, wie beantragt, um durchlaufende Gelder."))
                .isEqualTo(Negations.Reach.SAME_CLAUSE);
    }

    @Test
    void aNegationReachesOverTheCommasOfAnEnumeration() {
        assertThat(reach("Es handelt sich nicht um Vorschüsse, durchlaufende Gelder oder Sicherheitsleistungen."))
                .isEqualTo(Negations.Reach.SAME_CLAUSE);
        assertThat(reach("Es handelt sich nicht um die Vorschüsse, die durchlaufenden Gelder oder die Sicherheiten.",
                "durchlaufenden Gelder")).as("Artikel, kein Relativpronomen").isEqualTo(Negations.Reach.SAME_CLAUSE);
        assertThat(reach("Vorschüsse, durchlaufende Gelder und Sicherheiten liegen nicht vor."))
                .as("Verneinung hinter der Aufzählung").isEqualTo(Negations.Reach.SAME_CLAUSE);
    }

    @Test
    void aCommaSeparatesOnlyWhereASubordinateClauseOrANegationBegins() {
        assertThat(reach("Es handelt sich um durchlaufende Gelder, die nicht verzinst werden."))
                .as("Relativsatz").isEqualTo(Negations.Reach.ELSEWHERE);
        assertThat(reach("Die Beträge werden nicht verzinst, weil es sich um durchlaufende Gelder handelt."))
                .as("Nebensatz mit Konjunktion").isEqualTo(Negations.Reach.ELSEWHERE);
        assertThat(reach("Es handelt sich um durchlaufende Gelder, nicht um Vorschüsse."))
                .as("die Verneinung beginnt hinter dem Komma").isEqualTo(Negations.Reach.ELSEWHERE);
        assertThat(reach("Es handelt sich um Vorschüsse, nicht um durchlaufende Gelder."))
                .isEqualTo(Negations.Reach.SAME_CLAUSE);
    }

    @Test
    void withoutNegationNothingIsNegated() {
        assertThat(reach("Es handelt sich um durchlaufende Gelder.")).isEqualTo(Negations.Reach.NONE);
        assertThat(reach("Es handelt sich nicht nur um durchlaufende Gelder."))
                .as("„nicht nur“ verneint die Sache nicht").isEqualTo(Negations.Reach.NONE);
    }

    @Test
    void noObjectionIsConsentAndNegatesNothing() {
        assertThat(reach("Gegen die Einstufung als durchlaufende Gelder bestehen keine Bedenken."))
                .isEqualTo(Negations.Reach.NONE);
        assertThat(reach("Gegen die Einstufung als durchlaufende Gelder habe ich keine rechtlichen Einwände."))
                .isEqualTo(Negations.Reach.NONE);
        assertThat(Negations.any("Gegen die Verlängerung bestehen keine Bedenken.")).isFalse();
        assertThat(Negations.any("Gegen die Verlängerung bestehen keine Bedenken, sie gilt aber nicht rückwirkend."))
                .as("eine weitere Verneinung zählt").isTrue();
        assertThat(Negations.any("Die Frist wird nicht nur verlängert.")).isFalse();
        assertThat(Negations.any("Für das Konto fallen keine durchlaufenden Gelder an.")).isTrue();
    }

    @Test
    void aContrastStatesWhatHoldsInstead() {
        assertThat(Negations.contrast("Die Beträge sind nicht innerhalb des Haushaltsjahres, sondern bis zum"
                + " 31.03.2028 auszugleichen.")).isTrue();
        assertThat(Negations.contrast("Die Beträge sind nicht bis zum 31.03.2028 auszugleichen.")).isFalse();
        assertThat(Negations.contrast("Die Beträge sind bis zum 31.03.2028 auszugleichen.")).isFalse();
    }

    @Test
    void aNegationHitsFromTheFrontOnlyWhenItStandsBeforeThePlaceInItsClause() {
        String excluded = "Dies gilt nicht für das Vorschusskonto 0755 1235.";
        assertThat(Negations.before(excluded, excluded.indexOf("Vorschusskonto"))).isTrue();
        String prohibited = "Für das Vorschusskonto 0755 1235 dürfen die Beträge nicht über das Jahresende hinaus"
                + " bestehen.";
        assertThat(Negations.before(prohibited, prohibited.indexOf("Vorschusskonto")))
                .as("die Verneinung steht dahinter").isFalse();
        assertThat(Negations.at(prohibited, prohibited.indexOf("Vorschusskonto")))
                .as("im selben Teilsatz steht sie trotzdem").isEqualTo(Negations.Reach.SAME_CLAUSE);
        String elsewhere = "Für Beträge, die nicht verzinst werden, gilt das Vorschusskonto 0755 1235.";
        assertThat(Negations.before(elsewhere, elsewhere.indexOf("Vorschusskonto"))).as("anderer Teilsatz").isFalse();
        String inserted = "Es handelt sich nicht, wie beantragt, um das Vorschusskonto 0755 1235.";
        assertThat(Negations.before(inserted, inserted.indexOf("Vorschusskonto"))).as("über den Einschub").isTrue();
    }

    @Test
    void byNoMeansIsANegation() {
        assertThat(reach("Es handelt sich keineswegs um durchlaufende Gelder."))
                .isEqualTo(Negations.Reach.SAME_CLAUSE);
        assertThat(reach("Es handelt sich keinesfalls um durchlaufende Gelder."))
                .isEqualTo(Negations.Reach.SAME_CLAUSE);
    }

    private static Negations.Reach reach(String sentence) {
        return reach(sentence, TERM);
    }

    private static Negations.Reach reach(String sentence, String term) {
        return Negations.at(sentence, sentence.indexOf(term));
    }
}
