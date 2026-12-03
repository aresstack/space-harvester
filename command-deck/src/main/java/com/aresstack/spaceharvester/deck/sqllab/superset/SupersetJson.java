package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.superset.client.ApiClient;
import com.aresstack.spaceharvester.superset.client.model.TableExtraMetadataResponseSchema;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.module.SimpleModule;

/**
 * JSON-Leser des Adapters: der des erzeugten Clients, ergänzt um zwei Stellen, an denen ein Superset-Server anders
 * antwortet, als seine Spezifikation sagt. Der erzeugte Code bleibt dafür unverändert.
 */
final class SupersetJson {

    private SupersetJson() {
    }

    static ObjectMapper mapper() {
        SimpleModule answers = new SimpleModule("SupersetAnswers");
        answers.addDeserializer(OffsetDateTime.class, new ZonelessDateTime());
        answers.addDeserializer(TableExtraMetadataResponseSchema.class, new TableAnswerReader());
        // Später ergänzte Module gehen vor: die eigenen Leser gelten vor denen des erzeugten Clients.
        return ApiClient.createDefaultObjectMapper().rebuild().addModule(answers).build();
    }

    /**
     * Zeitpunkte, wie Superset sie sendet: oft ohne Zeitzone ({@code 2026-05-01T10:00:00.123456}), gemeint ist dann
     * UTC. Die Spezifikation verspricht dagegen immer einen Versatz; der Leser des erzeugten Clients bricht ohne ab.
     */
    private static final class ZonelessDateTime extends StdDeserializer<OffsetDateTime> {

        ZonelessDateTime() {
            super(OffsetDateTime.class);
        }

        @Override
        public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
            String text = parser.getValueAsString();
            if (text == null || text.isBlank()) {
                return null;
            }
            String iso = text.strip().replace(' ', 'T');
            try {
                return OffsetDateTime.parse(iso);
            } catch (DateTimeParseException withoutOffset) {
                try {
                    return LocalDateTime.parse(iso).atOffset(ZoneOffset.UTC);
                } catch (DateTimeParseException unreadable) {
                    return (OffsetDateTime) context.handleWeirdStringValue(OffsetDateTime.class, text,
                            "kein Zeitpunkt nach ISO 8601");
                }
            }
        }
    }

    /**
     * Antwort auf {@code GET /api/v1/database/{pk}/table_metadata/}. Die Spezifikation nennt dafür das Schema der
     * Zusatzangaben, der Server liefert aber den Aufbau der Tabelle, und dessen Spalten tragen ihre Schlüssel als
     * Objekte statt als Text. Die Antwort bleibt deshalb als Baum erhalten; {@link SupersetCatalog} liest daraus.
     */
    static final class TableAnswer extends TableExtraMetadataResponseSchema {

        private final transient JsonNode tree;

        TableAnswer(JsonNode tree) {
            this.tree = tree;
        }

        JsonNode tree() {
            return tree;
        }
    }

    private static final class TableAnswerReader extends StdDeserializer<TableExtraMetadataResponseSchema> {

        TableAnswerReader() {
            super(TableExtraMetadataResponseSchema.class);
        }

        @Override
        public TableExtraMetadataResponseSchema deserialize(JsonParser parser, DeserializationContext context)
                throws JacksonException {
            return new TableAnswer(context.readTree(parser));
        }
    }
}
