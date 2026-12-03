package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import com.aresstack.spaceharvester.deck.metadata.MetadataEntityType;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.openmetadata.sdk.network.HttpClient;
import org.openmetadata.sdk.services.EntityServiceBase;

/**
 * Die Dienste des SDK je Art eines Metadatenobjekts, alle über dieselbe HTTP-Schicht ({@link OpenMetadataHttp}).
 * Der Adapter ruft an ihnen nur lesende Methoden auf; was sie sonst könnten (anlegen, ändern, löschen), lässt die
 * HTTP-Schicht nicht hinaus.
 */
final class SdkServices {

    private static final Map<MetadataEntityType, Function<HttpClient, EntityServiceBase<?>>> FACTORIES =
            new EnumMap<>(MetadataEntityType.class);

    static {
        FACTORIES.put(MetadataEntityType.DATABASE_SERVICE,
                org.openmetadata.sdk.services.services.DatabaseServiceService::new);
        FACTORIES.put(MetadataEntityType.DATABASE, org.openmetadata.sdk.services.databases.DatabaseService::new);
        FACTORIES.put(MetadataEntityType.DATABASE_SCHEMA,
                org.openmetadata.sdk.services.databases.DatabaseSchemaService::new);
        FACTORIES.put(MetadataEntityType.TABLE, org.openmetadata.sdk.services.dataassets.TableService::new);
        FACTORIES.put(MetadataEntityType.STORED_PROCEDURE,
                org.openmetadata.sdk.services.databases.StoredProcedureService::new);
        FACTORIES.put(MetadataEntityType.GLOSSARY, org.openmetadata.sdk.services.glossary.GlossaryService::new);
        FACTORIES.put(MetadataEntityType.GLOSSARY_TERM,
                org.openmetadata.sdk.services.glossary.GlossaryTermService::new);
        FACTORIES.put(MetadataEntityType.CLASSIFICATION,
                org.openmetadata.sdk.services.classification.ClassificationService::new);
        FACTORIES.put(MetadataEntityType.TAG, org.openmetadata.sdk.services.classification.TagService::new);
        FACTORIES.put(MetadataEntityType.DOMAIN, org.openmetadata.sdk.services.domains.DomainService::new);
        FACTORIES.put(MetadataEntityType.DATA_PRODUCT, org.openmetadata.sdk.services.domains.DataProductService::new);
        FACTORIES.put(MetadataEntityType.PIPELINE_SERVICE,
                org.openmetadata.sdk.services.services.PipelineServiceService::new);
        FACTORIES.put(MetadataEntityType.PIPELINE, org.openmetadata.sdk.services.dataassets.PipelineService::new);
        FACTORIES.put(MetadataEntityType.DASHBOARD_SERVICE,
                org.openmetadata.sdk.services.services.DashboardServiceService::new);
        FACTORIES.put(MetadataEntityType.DASHBOARD, org.openmetadata.sdk.services.dataassets.DashboardService::new);
        FACTORIES.put(MetadataEntityType.CHART, org.openmetadata.sdk.services.dataassets.ChartService::new);
        FACTORIES.put(MetadataEntityType.DASHBOARD_DATA_MODEL,
                org.openmetadata.sdk.services.dataassets.DashboardDataModelService::new);
        FACTORIES.put(MetadataEntityType.MESSAGING_SERVICE,
                org.openmetadata.sdk.services.services.MessagingServiceService::new);
        FACTORIES.put(MetadataEntityType.TOPIC, org.openmetadata.sdk.services.dataassets.TopicService::new);
        FACTORIES.put(MetadataEntityType.ML_MODEL, org.openmetadata.sdk.services.dataassets.MlModelService::new);
        FACTORIES.put(MetadataEntityType.CONTAINER, org.openmetadata.sdk.services.storages.ContainerService::new);
        FACTORIES.put(MetadataEntityType.SEARCH_INDEX,
                org.openmetadata.sdk.services.dataassets.SearchIndexService::new);
        FACTORIES.put(MetadataEntityType.METRIC, org.openmetadata.sdk.services.dataassets.MetricService::new);
        FACTORIES.put(MetadataEntityType.QUERY, org.openmetadata.sdk.services.dataassets.QueryService::new);
        FACTORIES.put(MetadataEntityType.API_COLLECTION,
                org.openmetadata.sdk.services.apiservice.APICollectionService::new);
        FACTORIES.put(MetadataEntityType.API_ENDPOINT,
                org.openmetadata.sdk.services.apiservice.APIEndpointService::new);
        FACTORIES.put(MetadataEntityType.USER, org.openmetadata.sdk.services.teams.UserService::new);
        FACTORIES.put(MetadataEntityType.TEAM, org.openmetadata.sdk.services.teams.TeamService::new);
        FACTORIES.put(MetadataEntityType.ROLE, org.openmetadata.sdk.services.teams.RoleService::new);
        FACTORIES.put(MetadataEntityType.POLICY, org.openmetadata.sdk.services.policies.PolicyService::new);
        FACTORIES.put(MetadataEntityType.TEST_SUITE, org.openmetadata.sdk.services.tests.TestSuiteService::new);
        FACTORIES.put(MetadataEntityType.TEST_CASE, org.openmetadata.sdk.services.tests.TestCaseService::new);
        FACTORIES.put(MetadataEntityType.TEST_DEFINITION,
                org.openmetadata.sdk.services.tests.TestDefinitionService::new);
        FACTORIES.put(MetadataEntityType.DATA_CONTRACT,
                org.openmetadata.sdk.services.datacontracts.DataContractService::new);
    }

    private final Map<MetadataEntityType, EntityServiceBase<?>> services = new EnumMap<>(MetadataEntityType.class);

    SdkServices(HttpClient http) {
        Objects.requireNonNull(http, "http");
        FACTORIES.forEach((type, factory) -> services.put(type, factory.apply(http)));
    }

    /** Der Dienst des SDK für eine Art; jede Art des Fachmodells hat einen. */
    EntityServiceBase<?> of(MetadataEntityType type) {
        EntityServiceBase<?> service = services.get(type);
        if (service == null) {
            throw new IllegalArgumentException("Keine Art des SDK für " + type);
        }
        return service;
    }

    /** Ob jede Art des Fachmodells einen Dienst hat (für Tests). */
    static boolean coversAll() {
        return FACTORIES.keySet().containsAll(java.util.EnumSet.allOf(MetadataEntityType.class));
    }
}
