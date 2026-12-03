package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Anzeigewerte der Faktentabelle, mit erfundenen Werten. */
class ExtractionRowsTest {

    private static ExtractedField field(String value) {
        return new ExtractedField("dokument.datum", "Datum", value, value, FieldStatus.EXPLICIT,
                ExtractionOrigin.REGEX, null, true, SourceReference.NONE, null, "", "");
    }

    @Test
    void aDateShowsAsDayMonthYearLikeEverywhereElse() {
        assertThat(ExtractionRows.value(field("2026-03-15"))).isEqualTo("15.03.2026");
        assertThat(ExtractionRows.value(field("2026-13-45"))).as("kein Datum: wie gelesen").isEqualTo("2026-13-45");
        assertThat(ExtractionRows.value(field("9099 0000 42"))).isEqualTo("9099 0000 42");
        assertThat(ExtractionRows.value(field(""))).isEqualTo(ExtractionRows.NOT_FOUND_VALUE);
    }
}
