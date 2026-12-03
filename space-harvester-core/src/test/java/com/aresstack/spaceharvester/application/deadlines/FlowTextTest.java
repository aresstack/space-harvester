package com.aresstack.spaceharvester.application.deadlines;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Der Lesetext ohne Silbentrennung und die Rückrechnung seiner Stellen auf den Originaltext. */
class FlowTextTest {

    @Test
    void joinsAWordHyphenatedAtTheLineEnd() {
        String original = "im Abschnitt 3 Unter-\nabschnitt 5 geführt";

        FlowText flow = FlowText.of(original);

        assertThat(flow.text()).isEqualTo("im Abschnitt 3 Unterabschnitt 5 geführt");
        int start = flow.text().indexOf("Unterabschnitt 5");
        int end = start + "Unterabschnitt 5".length();
        assertThat(original.substring(flow.origin(start), flow.originEnd(end))).as("Fundstelle im Original")
                .isEqualTo("Unter-\nabschnitt 5");
    }

    @Test
    void skipsTheIndentOfTheNextLineAndAWindowsLineEnd() {
        FlowText flow = FlowText.of("Kassen-\r\n   anordnung");

        assertThat(flow.text()).isEqualTo("Kassenanordnung");
    }

    @Test
    void keepsAnEllipsisHyphenAndAHyphenBeforeACapital() {
        assertThat(FlowText.of("Vorschuss-\nund Verwahrungskonten").text()).as("Ergänzungsstrich")
                .isEqualTo("Vorschuss-\nund Verwahrungskonten");
        assertThat(FlowText.of("im HKR-\nVerfahren").text()).as("Bindestrich vor Großbuchstabe")
                .isEqualTo("im HKR-\nVerfahren");
        assertThat(FlowText.of("Nummer 12-\n34").text()).as("kein Wort").isEqualTo("Nummer 12-\n34");
    }

    @Test
    void anUnchangedTextMapsEveryPositionToItself() {
        String original = "Bewirtschafternummer 099 12\n345";

        FlowText flow = FlowText.of(original);

        assertThat(flow.text()).isEqualTo(original);
        assertThat(flow.origin(5)).isEqualTo(5);
        assertThat(flow.origin(original.length())).as("Ende des Texts").isEqualTo(original.length());
        assertThat(flow.originEnd(original.length())).isEqualTo(original.length());
        assertThat(flow.originEnd(0)).isZero();
    }

    @Test
    void flattensWhitespaceAndLineBreaks() {
        assertThat(FlowText.flat("  099 12\n   345 ")).isEqualTo("099 12 345");
    }
}
