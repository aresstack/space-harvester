package com.aresstack.spaceharvester.application.recognition;

import com.aresstack.spaceharvester.document.PdfTextLayer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class DocTagsTest {

    @Test
    void elementsWithLocationsBecomeBlocks() {
        String answer = "<doctag><section_header_level_1><loc_50><loc_25><loc_250><loc_40>Bescheid"
                + "</section_header_level_1><text><loc_50><loc_100><loc_450><loc_140>Sehr geehrte Damen &amp; Herren,"
                + "</text><picture><loc_10><loc_10><loc_40><loc_40></picture></doctag>";

        List<PdfTextLayer.Block> blocks = DocTags.parse(answer);

        assertThat(DocTags.positioned(answer)).isTrue();
        assertThat(blocks).extracting(PdfTextLayer.Block::text)
                .containsExactly("Bescheid", "Sehr geehrte Damen & Herren,");
        PdfTextLayer.Block first = blocks.get(0);
        assertThat(first.left()).isCloseTo(0.1f, within(0.001f));
        assertThat(first.top()).isCloseTo(0.05f, within(0.001f));
        assertThat(first.right()).isCloseTo(0.5f, within(0.001f));
        assertThat(first.bottom()).isCloseTo(0.08f, within(0.001f));
    }

    @Test
    void tableRowsBecomeLines() {
        String answer = "<otsl><loc_20><loc_200><loc_480><loc_260><fcel>Aktenzeichen<fcel>4711<nl>"
                + "<fcel>Frist<fcel>31.12.2026<nl></otsl>";

        assertThat(DocTags.parse(answer)).singleElement()
                .extracting(PdfTextLayer.Block::text).isEqualTo("Aktenzeichen 4711\nFrist 31.12.2026");
    }

    @Test
    void plainTextIsSpreadOverThePage() {
        List<PdfTextLayer.Block> blocks = DocTags.parse("```text\nErste Zeile\n\nZweite Zeile\n```");

        assertThat(DocTags.positioned("Erste Zeile")).isFalse();
        assertThat(blocks).extracting(PdfTextLayer.Block::text).containsExactly("Erste Zeile", "Zweite Zeile");
        assertThat(blocks.get(0).top()).isCloseTo(DocTags.PLAIN_MARGIN, within(0.001f));
        assertThat(blocks.get(0).bottom()).isLessThanOrEqualTo(blocks.get(1).top());
        assertThat(blocks.get(1).bottom()).isCloseTo(1f - DocTags.PLAIN_MARGIN, within(0.001f));
    }

    @Test
    void anEmptyAnswerHasNoBlocks() {
        assertThat(DocTags.parse("")).isEmpty();
        assertThat(DocTags.parse(null)).isEmpty();
    }
}
