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
    void withoutNegationNothingIsNegated() {
        assertThat(reach("Es handelt sich um durchlaufende Gelder.")).isEqualTo(Negations.Reach.NONE);
        assertThat(reach("Es handelt sich nicht nur um durchlaufende Gelder."))
                .as("„nicht nur“ verneint die Sache nicht").isEqualTo(Negations.Reach.NONE);
    }

    @Test
    void aContrastStatesWhatHoldsInstead() {
        assertThat(Negations.contrast("Die Beträge sind nicht innerhalb des Haushaltsjahres, sondern bis zum"
                + " 31.03.2028 auszugleichen.")).isTrue();
        assertThat(Negations.contrast("Die Beträge sind nicht bis zum 31.03.2028 auszugleichen.")).isFalse();
        assertThat(Negations.contrast("Die Beträge sind bis zum 31.03.2028 auszugleichen.")).isFalse();
    }

    private static Negations.Reach reach(String sentence) {
        return reach(sentence, TERM);
    }

    private static Negations.Reach reach(String sentence, String term) {
        return Negations.at(sentence, sentence.indexOf(term));
    }
}
