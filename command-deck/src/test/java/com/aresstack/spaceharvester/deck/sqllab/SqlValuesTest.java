package com.aresstack.spaceharvester.deck.sqllab;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlValuesTest {

    @Test
    void nullHasNoText() {
        assertThat(SqlValues.text(null)).isNull();
        assertThat(SqlValues.numeric(null)).isFalse();
    }

    @Test
    void writesNumbersWithoutExponentAndGrouping() {
        assertThat(SqlValues.text(42)).isEqualTo("42");
        assertThat(SqlValues.text(1234567890123L)).isEqualTo("1234567890123");
        assertThat(SqlValues.text(12.5)).isEqualTo("12.5");
        assertThat(SqlValues.text(1.0E10)).isEqualTo("10000000000");
        assertThat(SqlValues.text(new BigDecimal("1E+3"))).isEqualTo("1000");
        assertThat(SqlValues.text(Double.NaN)).isEqualTo("NaN");
        assertThat(SqlValues.numeric(12.5)).isTrue();
        assertThat(SqlValues.numeric("12.5")).isFalse();
    }

    @Test
    void writesTextAndTruthValuesAsTheyAre() {
        assertThat(SqlValues.text("Schraube M8")).isEqualTo("Schraube M8");
        assertThat(SqlValues.text("")).isEmpty();
        assertThat(SqlValues.text(true)).isEqualTo("true");
    }

    @Test
    void writesListsAndStructuresAsJson() {
        Map<String, Object> structure = new LinkedHashMap<>();
        structure.put("lager", "Nord \"A\"");
        structure.put("plätze", Arrays.asList(1, 2.5, null));
        structure.put("offen", false);
        structure.put("zeile", "eins\nzwei");

        assertThat(SqlValues.text(structure))
                .isEqualTo("{\"lager\": \"Nord \\\"A\\\"\", \"plätze\": [1, 2.5, null], \"offen\": false, "
                        + "\"zeile\": \"eins\\nzwei\"}");
        assertThat(SqlValues.text(List.of())).isEqualTo("[]");
        assertThat(SqlValues.text(List.of(Map.of("a", 1)))).isEqualTo("[{\"a\": 1}]");
    }
}
