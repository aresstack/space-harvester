package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Das SDK bleibt im Adapter, und dort nur hinter der eigenen HTTP-Schicht (ADR 0052). */
class OpenMetadataLayeringTest {

    private final JavaClasses adapter = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.aresstack.spaceharvester.deck.metadata");

    @Test
    void onlyTheAdapterPackageUsesTheSdk() {
        noClasses().that().resideOutsideOfPackage("com.aresstack.spaceharvester.deck.metadata.openmetadata..")
                .should().dependOnClassesThat().resideInAPackage("org.openmetadata..")
                .check(adapter);
    }

    @Test
    void theAdapterNeverBuildsTheSdkClientWithItsOwnHttp() {
        // OpenMetadataClient baut OpenMetadataHttpClient (OkHttp, ohne Proxy und TLS der App, alle Methoden).
        noClasses().should().dependOnClassesThat().haveFullyQualifiedName("org.openmetadata.sdk.client.OpenMetadataClient")
                .orShould().dependOnClassesThat()
                .haveFullyQualifiedName("org.openmetadata.sdk.network.OpenMetadataHttpClient")
                .orShould().dependOnClassesThat().resideInAPackage("okhttp3..")
                .check(adapter);
    }
}
