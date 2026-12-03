package com.aresstack.spaceharvester.application.deadlines;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Angelos Entscheidungstabelle vom 23.11.2026 auf Wortlautebene; die Sätze sind erfunden. */
class ApprovalWordingTest {

    @Test
    void aBindingExtensionNeedsNoGrantWord() {
        assertThat(ApprovalWording.namesGrant("Die Frist wird bis zum 30.06.2028 verlängert.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Die Ausgleichsfrist für das Konto 4711 wird hiermit verlängert."))
                .isTrue();
        assertThat(ApprovalWording.namesGrant("Die Frist wird bis zum 30. Juni 2028 verlängert.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Hiermit verlängere ich die Frist bis Ende 2028.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Der Verlängerung wird zugestimmt.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Die Verlängerung wird genehmigt.")).isTrue();
    }

    @Test
    void aRequestOrAPossibilityIsNoGrant() {
        assertThat(ApprovalWording.namesGrant("Die Verlängerung wurde beim BMF beantragt.")).isFalse();
        assertThat(ApprovalWording.namesRequest("Die Verlängerung wurde beim BMF beantragt.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Eine Verlängerung ist möglich.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Die Frist kann auf Antrag verlängert werden.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Die Frist soll nicht weiter verlängert werden.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Auf Antrag wird die Frist verlängert.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Eine Ausnahme kann vom Bundesministerium genehmigt werden."))
                .as("nur die Möglichkeit einer Genehmigung").isFalse();
        assertThat(ApprovalWording.namesGrant("Ausnahmen dürfen nur bis zum 31.12.2028 bewilligt werden.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Die Ausnahme wird genehmigt, soweit das Konto ausgeglichen wird."))
                .as("Entscheidung ohne Möglichkeitswort davor").isTrue();
        assertThat(ApprovalWording.namesGrant(null)).isFalse();
    }

    @Test
    void aGrantInTheFirstPersonCountsLikeAGrantWord() {
        assertThat(ApprovalWording.namesGrant("Die Verlängerung bis zum 30.06.2028 genehmige ich.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Ich genehmige die Verlängerung der Frist bis zum 30. Juni 2028."))
                .isTrue();
        assertThat(ApprovalWording.namesGrant("Der Verlängerung der Frist bis zum 30.06.2028 stimme ich zu.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Ich stimme der Verlängerung, wie besprochen, zu.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Ich teile mit, dass ich der Verlängerung zustimme.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Hiermit erteile ich die Zustimmung zur Verlängerung.")).isTrue();
        assertThat(ApprovalWording.namesGrant("In die Verlängerung willige ich ein.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Eine Ausnahme von der Frist gewähre ich bis zum 31.03.2028.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Mit der Verlängerung bin ich einverstanden.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Ich erkläre mich mit der Verlängerung einverstanden.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Die Ausnahme bewilligen wir hiermit.")).as("Wir-Form").isTrue();
        assertThat(ApprovalWording.namesGrant("Wir stimmen der Verlängerung zu.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Der Verlängerung stimme ich nicht zu."))
                .as("die Verneinung prüft der Aufrufer").isTrue();
    }

    @Test
    void aFirstPersonFormThatDecidesNothingIsNoGrant() {
        assertThat(ApprovalWording.namesGrant("Der Verlängerung kann ich nicht zustimmen.")).as("Grundform").isFalse();
        assertThat(ApprovalWording.namesGrant("Eine Verlängerung würde ich genehmigen.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Die Verlängerung können wir genehmigen."))
                .as("Wir-Form hinter einem Möglichkeitswort ist die Grundform").isFalse();
        assertThat(ApprovalWording.namesGrant("Wir können die Verlängerung genehmigen.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Eine Verlängerung der Frist würden wir genehmigen."))
                .as("Annahme").isFalse();
        assertThat(ApprovalWording.namesGrant("Eine Verlängerung der Frist werden wir genehmigen."))
                .as("Zukunft").isFalse();
        assertThat(ApprovalWording.namesGrant("Eine Verlängerung der Frist möchten wir bewilligen."))
                .as("Absicht").isFalse();
        assertThat(ApprovalWording.namesGrant("Es ist offen, dass wir genehmigen können."))
                .as("das Hilfsverb steht im Nebensatz dahinter").isFalse();
        assertThat(ApprovalWording.namesGrant("Die Verlängerung der Frist genehmigen wir."))
                .as("ohne Hilfsverb entscheidet die Wir-Form").isTrue();
        assertThat(ApprovalWording.namesGrant("Ich prüfe, ob ich der Verlängerung zustimme.")).as("Frage").isFalse();
        assertThat(ApprovalWording.namesGrant("Die Frist endet, sofern ich keine Ausnahme bewillige."))
                .as("Bedingung").isFalse();
        assertThat(ApprovalWording.namesGrant("Die Verlängerung gilt nur, sofern auch ich zustimme."))
                .as("Bedingung mit einem Wort vor dem Subjekt").isFalse();
        assertThat(ApprovalWording.namesGrant("Die Verlängerung gilt nur, wenn zuvor ich einwillige.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Wenn die Unterlagen vorliegen, genehmige ich die Verlängerung."))
                .as("die Bedingung steht in einem anderen Teilsatz").isTrue();
        assertThat(ApprovalWording.namesGrant("Ich stimme mit Ihnen überein und bitte, die Verlängerung zu prüfen."))
                .as("„zu“ gehört zur Grundform, nicht zu „stimme“").isFalse();
        assertThat(ApprovalWording.namesGrant("Bitte teilen Sie mit, ob Sie mit der Verlängerung einverstanden sind."))
                .as("nicht die Ich-Form").isFalse();
        assertThat(ApprovalWording.namesGrant("Ich stimme zu. Eine Verlängerung ist das nicht."))
                .as("gilt für den eigenen Satz").isTrue();
        assertThat(ApprovalWording.namesGrant("Ich stimme dem Bericht in allem. Dazu kommt die Verlängerung zu."))
                .as("nicht über das Satzende hinweg").isFalse();
    }

    @Test
    void noObjectionIsAGrant() {
        assertThat(ApprovalWording.namesGrant("Gegen die Verlängerung der Frist bis zum 30.06.2028 habe ich keine"
                + " Bedenken.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Gegen die Ausnahme bestehen keine rechtlichen Bedenken.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Gegen die Verlängerung erhebe ich keine Einwände.")).isTrue();
        assertThat(ApprovalWording.namesGrant("Gegen die Verlängerung bestehen keine Bedenken, sofern die Beträge"
                + " ausgeglichen werden.")).as("eine Bedingung dahinter ändert die Zustimmung nicht").isTrue();
        assertThat(ApprovalWording.namesGrant("Gegen die Verlängerung habe ich Bedenken.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Die Verlängerung wird geprüft, sofern keine Bedenken bestehen."))
                .as("Bedingung").isFalse();
        assertThat(ApprovalWording.namesGrant("Bitte teilen Sie mit, ob gegen die Verlängerung keine Bedenken"
                + " bestehen.")).as("Frage").isFalse();
    }

    @Test
    void aRequestedDeclarationOfNoObjectionIsNoGrant() {
        assertThat(ApprovalWording.namesGrant("Bitte bestätigen Sie, dass gegen die Verlängerung der Frist keine"
                + " Bedenken bestehen.")).as("die Erklärung wird erst erbeten").isFalse();
        assertThat(ApprovalWording.namesGrant("Ich bitte um Bestätigung, dass keine Bedenken bestehen.")).isFalse();
        assertThat(ApprovalWording.namesGrant("Um Bestätigung, dass gegen die Verlängerung keine Einwände bestehen,"
                + " wird gebeten.")).as("die Bitte steht dahinter").isFalse();
        assertThat(ApprovalWording.namesGrant("Ich teile mit, dass gegen die Verlängerung der Frist keine Bedenken"
                + " bestehen.")).as("der Aussteller erklärt es selbst").isTrue();
        assertThat(ApprovalWording.namesGrant("Gegen die Verlängerung habe ich keine Bedenken und bitte, die Frist"
                + " einzuhalten.")).as("die Bitte gilt etwas anderem").isTrue();
    }

    @Test
    void aPossibilityWordIsNamedOnItsOwn() {
        assertThat(ApprovalWording.namesPossibility("Die Beträge können bis zum 31.03.2028 ausgeglichen werden."))
                .isTrue();
        assertThat(ApprovalWording.namesPossibility("Die Beträge sind bis zum 31.03.2028 auszugleichen.")).isFalse();
        assertThat(ApprovalWording.namesPossibility(null)).isFalse();
    }

    @Test
    void theBindingWordsMustStayInOneSentence() {
        assertThat(ApprovalWording.namesGrant("Die Frist wird geprüft. Sie wurde bisher nie verlängert.")).isFalse();
    }
}
