package com.aresstack.spaceharvester.deck.sqllab.superset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.superset.client.model.TableExtraMetadataResponseSchema;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Die zwei Stellen, an denen ein Superset-Server anders antwortet, als seine Spezifikation sagt. */
class SupersetJsonTest {

    private final ObjectMapper mapper = SupersetJson.mapper();

    @Test
    void readsATimeWithoutZoneAsUtc() {
        assertThat(mapper.readValue("\"2026-05-01T10:00:00.123456\"", OffsetDateTime.class))
                .isEqualTo(OffsetDateTime.of(2026, 5, 1, 10, 0, 0, 123_456_000, ZoneOffset.UTC));
        assertThat(mapper.readValue("\"2026-05-01 10:00:00\"", OffsetDateTime.class))
                .isEqualTo(OffsetDateTime.of(2026, 5, 1, 10, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    void keepsTheOffsetOfATimeThatHasOne() {
        assertThat(mapper.readValue("\"2026-05-01T10:00:00+02:00\"", OffsetDateTime.class))
                .isEqualTo(OffsetDateTime.of(2026, 5, 1, 10, 0, 0, 0, ZoneOffset.ofHours(2)));
    }

    @Test
    void refusesWhatIsNoTime() {
        assertThatThrownBy(() -> mapper.readValue("\"vorgestern\"", OffsetDateTime.class))
                .isInstanceOf(JacksonException.class);
    }

    @Test
    void keepsTheStructureOfATableAsTheServerSendsIt() {
        TableExtraMetadataResponseSchema answer = mapper.readValue("""
                {"name": "artikel", "columns": [{"name": "nr", "type": "INTEGER",
                  "keys": [{"type": "pk", "name": "artikel_pkey", "column_names": ["nr"]}]}], "comment": null}
                """, TableExtraMetadataResponseSchema.class);

        assertThat(answer).isInstanceOfSatisfying(SupersetJson.TableAnswer.class, table -> {
            assertThat(table.tree().path("name").asString()).isEqualTo("artikel");
            assertThat(table.tree().path("columns").get(0).path("keys").get(0).path("type").asString())
                    .isEqualTo("pk");
        });
    }
}
