package com.aresstack.spaceharvester.deck.metadata;

/**
 * Die Arten von Metadatenobjekten, die der Bereich lesen kann, mit dem Namen, unter dem OpenMetadata sie führt
 * ({@link #entityType()}, etwa für die Herkunft). Welche Art der Server tatsächlich kennt, hängt von seiner Version
 * ab; eine unbekannte Art meldet er als „nicht gefunden“.
 */
public enum MetadataEntityType {
    DATABASE_SERVICE("databaseService", "Datenbankdienst", "Datenbankdienste"),
    DATABASE("database", "Datenbank", "Datenbanken"),
    DATABASE_SCHEMA("databaseSchema", "Schema", "Schemata"),
    TABLE("table", "Tabelle", "Tabellen"),
    STORED_PROCEDURE("storedProcedure", "Prozedur", "Prozeduren"),
    GLOSSARY("glossary", "Glossar", "Glossare"),
    GLOSSARY_TERM("glossaryTerm", "Glossarbegriff", "Glossarbegriffe"),
    CLASSIFICATION("classification", "Klassifikation", "Klassifikationen"),
    TAG("tag", "Tag", "Tags"),
    DOMAIN("domain", "Domäne", "Domänen"),
    DATA_PRODUCT("dataProduct", "Datenprodukt", "Datenprodukte"),
    PIPELINE_SERVICE("pipelineService", "Pipeline-Dienst", "Pipeline-Dienste"),
    PIPELINE("pipeline", "Pipeline", "Pipelines"),
    DASHBOARD_SERVICE("dashboardService", "Dashboard-Dienst", "Dashboard-Dienste"),
    DASHBOARD("dashboard", "Dashboard", "Dashboards"),
    CHART("chart", "Diagramm", "Diagramme"),
    DASHBOARD_DATA_MODEL("dashboardDataModel", "Datenmodell", "Datenmodelle"),
    MESSAGING_SERVICE("messagingService", "Nachrichtendienst", "Nachrichtendienste"),
    TOPIC("topic", "Topic", "Topics"),
    ML_MODEL("mlmodel", "ML-Modell", "ML-Modelle"),
    CONTAINER("container", "Container", "Container"),
    SEARCH_INDEX("searchIndex", "Suchindex", "Suchindizes"),
    METRIC("metric", "Kennzahl", "Kennzahlen"),
    QUERY("query", "Abfrage", "Abfragen"),
    API_COLLECTION("apiCollection", "API-Sammlung", "API-Sammlungen"),
    API_ENDPOINT("apiEndpoint", "API-Endpunkt", "API-Endpunkte"),
    USER("user", "Benutzer", "Benutzer"),
    TEAM("team", "Team", "Teams"),
    ROLE("role", "Rolle", "Rollen"),
    POLICY("policy", "Richtlinie", "Richtlinien"),
    TEST_SUITE("testSuite", "Testsuite", "Testsuiten"),
    TEST_CASE("testCase", "Testfall", "Testfälle"),
    TEST_DEFINITION("testDefinition", "Testdefinition", "Testdefinitionen"),
    DATA_CONTRACT("dataContract", "Datenvertrag", "Datenverträge");

    private final String entityType;
    private final String one;
    private final String many;

    MetadataEntityType(String entityType, String one, String many) {
        this.entityType = entityType;
        this.one = one;
        this.many = many;
    }

    /** Der Name der Art bei OpenMetadata (etwa {@code table}). */
    public String entityType() {
        return entityType;
    }

    /** Bezeichnung im Singular, für Statuszeile und Tooltips. */
    public String label() {
        return one;
    }

    /** Bezeichnung im Plural. */
    public String plural() {
        return many;
    }
}
