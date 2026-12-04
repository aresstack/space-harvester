package com.aresstack.spaceharvester.deck.sqllab;

import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Ports und Adapter wie in Corenth, und die technische Sperre aus ADR 0051: Der erzeugte Superset-Client ist
 * Infrastruktur des Adapters, und SQL führt nur die Sitzung aus.
 */
class SqlLabLayeringTest {

    private static final String DECK = "com.aresstack.spaceharvester.deck";
    private static final String MODEL = DECK + ".sqllab";
    private static final String ADAPTER = MODEL + ".superset..";
    private static final String GENERATED_CLIENT = "com.aresstack.spaceharvester.superset..";

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(DECK, "com.aresstack.spaceharvester.superset");

    @Test
    void theModelKnowsNoUiNoHttpNoJsonAndNoSuperset() {
        noClasses().that().resideInAPackage(MODEL)
                .should().dependOnClassesThat().resideInAnyPackage("javax.swing..", "java.awt..", "java.net.http..",
                        "tools.jackson..", "com.fasterxml.jackson..", GENERATED_CLIENT, ADAPTER)
                .check(classes);
    }

    @Test
    void onlyTheAdapterUsesTheGeneratedClient() {
        noClasses().that().resideInAPackage(DECK + "..").and().resideOutsideOfPackage(ADAPTER)
                .should().dependOnClassesThat().resideInAPackage(GENERATED_CLIENT)
                .check(classes);
    }

    @Test
    void theGeneratedClientKnowsNothingOfTheDeck() {
        noClasses().that().resideInAPackage(GENERATED_CLIENT)
                .should().dependOnClassesThat().resideInAPackage(DECK + "..")
                .check(classes);
    }

    @Test
    void onlyTheSessionExecutesSql() {
        DescribedPredicate<JavaClass> executor = JavaClass.Predicates.assignableTo(SqlExecutor.class);
        noClasses().that().doNotHaveFullyQualifiedName(SqlLabSession.class.getName())
                .should().callMethodWhere(target(name("execute")).and(target(owner(executor))))
                .check(classes);
    }

    @Test
    void onlyTheSessionAsksAConnectionForItsExecutor() {
        DescribedPredicate<JavaClass> connection = JavaClass.Predicates.assignableTo(SqlLabConnection.class);
        noClasses().that().doNotHaveFullyQualifiedName(SqlLabSession.class.getName())
                .should().callMethodWhere(target(name("executor")).and(target(owner(connection))))
                .check(classes);
    }
}
