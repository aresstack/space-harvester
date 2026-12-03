package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import com.aresstack.spaceharvester.deck.metadata.MetadataAsset;
import com.aresstack.spaceharvester.deck.metadata.MetadataCatalog;
import com.aresstack.spaceharvester.deck.metadata.MetadataColumn;
import com.aresstack.spaceharvester.deck.metadata.MetadataEntityType;
import com.aresstack.spaceharvester.deck.metadata.MetadataException;
import com.aresstack.spaceharvester.deck.metadata.MetadataPage;
import com.aresstack.spaceharvester.deck.metadata.MetadataTableDetails;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.openmetadata.schema.EntityInterface;
import org.openmetadata.schema.entity.data.Table;
import org.openmetadata.schema.type.Column;
import org.openmetadata.schema.type.EntityReference;
import org.openmetadata.schema.type.TagLabel;
import org.openmetadata.sdk.exceptions.InvalidRequestException;
import org.openmetadata.sdk.models.ListParams;
import org.openmetadata.sdk.models.ListResponse;
import org.openmetadata.sdk.services.EntityServiceBase;
import org.openmetadata.sdk.services.lineage.LineageAPI;
import org.openmetadata.sdk.services.search.SearchAPI;

/**
 * Der Port {@link MetadataCatalog} über die Dienste des SDK. Liest nur; die HTTP-Schicht darunter lässt ohnehin nur
 * GET hinaus. Fehler des SDK kommen als {@link MetadataException} mit Grund heraus.
 */
final class OpenMetadataCatalog implements MetadataCatalog {

    /** Einträge je Seite einer Liste; der Server erlaubt mehr, der Objektbrowser lädt weitere Seiten auf Klick. */
    static final int PAGE_SIZE = 100;
    /** Suchindex der Tabellen, wie OpenMetadata ihn nennt. */
    static final String TABLE_INDEX = "table_search_index";
    /** Felder einer Tabelle für den Objektbrowser. */
    static final String TABLE_FIELDS = "columns,tags,owners,domains";
    /**
     * Ältere Server (vor „owners“/„domains“ in der Mehrzahl) lehnen {@link #TABLE_FIELDS} mit HTTP 400 ab; dann
     * liest der Adapter die Tabelle ohne Verantwortliche und Domänen.
     */
    static final String TABLE_FIELDS_BASIC = "columns,tags";
    private static final int NO_TOTAL = -1;

    private final OpenMetadataHttp http;
    private final SdkServices services;

    OpenMetadataCatalog(OpenMetadataHttp http) {
        this.http = Objects.requireNonNull(http, "http");
        this.services = new SdkServices(http);
    }

    @Override
    public MetadataPage<MetadataAsset> list(MetadataEntityType type, Map<String, String> filters, String after)
            throws IOException {
        ListParams params = new ListParams().setLimit(PAGE_SIZE);
        if (after != null && !after.isBlank()) {
            params.setAfter(after);
        }
        if (filters != null) {
            filters.forEach(params::addFilter);
        }
        try {
            ListResponse<?> response = services.of(type).list(params);
            List<MetadataAsset> assets = new ArrayList<>();
            if (response.getData() != null) {
                response.getData().forEach(entity -> assets.add(asset(type, entity)));
            }
            var paging = response.getPaging();
            Integer total = paging == null ? null : paging.getTotal();
            return new MetadataPage<>(assets, paging == null ? null : paging.getAfter(),
                    total == null ? NO_TOTAL : total);
        } catch (RuntimeException e) {
            throw OpenMetadataErrors.of(e);
        }
    }

    @Override
    public MetadataAsset asset(MetadataEntityType type, String fqn) throws IOException {
        try {
            return asset(type, services.of(type).getByName(fqn));
        } catch (RuntimeException e) {
            throw OpenMetadataErrors.of(e);
        }
    }

    @Override
    public MetadataTableDetails table(String fqn) throws IOException {
        EntityServiceBase<?> tables = services.of(MetadataEntityType.TABLE);
        Object read;
        try {
            try {
                read = tables.getByName(fqn, TABLE_FIELDS);
            } catch (InvalidRequestException olderServer) {
                read = tables.getByName(fqn, TABLE_FIELDS_BASIC);
            }
        } catch (RuntimeException e) {
            throw OpenMetadataErrors.of(e);
        }
        if (!(read instanceof Table table)) {
            throw new MetadataException(MetadataException.Reason.UNREACHABLE, "Keine Tabelle in der Antwort: " + fqn);
        }
        return new MetadataTableDetails(asset(MetadataEntityType.TABLE, table),
                table.getTableType() == null ? "" : table.getTableType().value(), columns(table.getColumns()),
                tags(table.getTags()), names(table.getOwners()), names(table.getDomains()));
    }

    @Override
    public String entityJson(MetadataEntityType type, String fqn) throws IOException {
        try {
            return pretty(services.of(type).getByName(fqn));
        } catch (RuntimeException e) {
            throw OpenMetadataErrors.of(e);
        }
    }

    @Override
    public String lineageJson(MetadataEntityType type, String fqn, int upstream, int downstream) throws IOException {
        try {
            return new LineageAPI(http).getLineageByName(type.entityType(), fqn, String.valueOf(upstream),
                    String.valueOf(downstream));
        } catch (RuntimeException e) {
            throw OpenMetadataErrors.of(e);
        }
    }

    @Override
    public String versionsJson(MetadataEntityType type, String id) throws IOException {
        try {
            return pretty(services.of(type).getVersionList(id));
        } catch (RuntimeException e) {
            throw OpenMetadataErrors.of(e);
        }
    }

    @Override
    public List<MetadataAsset> searchTables(String text, int limit) throws IOException {
        String answer;
        try {
            answer = new SearchAPI(http).query(text).index(TABLE_INDEX).size(limit).execute();
        } catch (RuntimeException e) {
            throw OpenMetadataErrors.of(e);
        }
        List<MetadataAsset> found = new ArrayList<>();
        try {
            JsonNode hits = http.json().readTree(answer == null ? "{}" : answer).path("hits").path("hits");
            for (JsonNode hit : hits) {
                JsonNode source = hit.path("_source");
                found.add(new MetadataAsset(MetadataEntityType.TABLE, text(source, "id"), text(source, "name"),
                        text(source, "fullyQualifiedName"), text(source, "displayName"),
                        text(source, "description")));
            }
        } catch (JsonProcessingException e) {
            throw new MetadataException(MetadataException.Reason.UNREACHABLE,
                    "Antwort der Suche nicht lesbar: " + e.getOriginalMessage(), e);
        }
        return found;
    }

    private String pretty(Object entity) throws MetadataException {
        try {
            return http.json().writerWithDefaultPrettyPrinter().writeValueAsString(entity);
        } catch (JsonProcessingException e) {
            throw new MetadataException(MetadataException.Reason.UNREACHABLE,
                    "Antwort nicht darstellbar: " + e.getOriginalMessage(), e);
        }
    }

    static MetadataAsset asset(MetadataEntityType type, Object entity) {
        if (entity instanceof EntityInterface known) {
            return new MetadataAsset(type, known.getId() == null ? "" : known.getId().toString(), known.getName(),
                    known.getFullyQualifiedName(), known.getDisplayName(), known.getDescription());
        }
        return new MetadataAsset(type, "", String.valueOf(entity), "", "", "");
    }

    private static List<MetadataColumn> columns(List<Column> columns) {
        if (columns == null) {
            return List.of();
        }
        return columns.stream().map(column -> new MetadataColumn(column.getName() == null ? "" : column.getName(),
                column.getDataTypeDisplay() != null && !column.getDataTypeDisplay().isBlank()
                        ? column.getDataTypeDisplay()
                        : column.getDataType() == null ? "" : column.getDataType().value(),
                column.getDescription(), tags(column.getTags()),
                column.getConstraint() == null ? "" : column.getConstraint().value(),
                columns(column.getChildren()))).toList();
    }

    private static List<String> tags(List<TagLabel> tags) {
        return tags == null ? List.of() : tags.stream().map(TagLabel::getTagFQN).filter(Objects::nonNull).toList();
    }

    private static List<String> names(List<EntityReference> references) {
        if (references == null) {
            return List.of();
        }
        return references.stream().map(reference -> reference.getDisplayName() != null
                && !reference.getDisplayName().isBlank() ? reference.getDisplayName()
                : reference.getName() != null ? reference.getName() : reference.getFullyQualifiedName())
                .filter(Objects::nonNull).toList();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "" : value.asText();
    }
}
