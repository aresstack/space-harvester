package com.aresstack.spaceharvester.app.chat;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.aresstack.spaceharvester.deck.sqllab.SqlExecutor;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabServer;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSession;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSessions;
import com.aresstack.spaceharvester.deck.sqllab.SqlRun;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Die technische Sperre gegen eine Ausführung durch die KI (ADR 0051), am Code geprüft: Die Werkzeuge des Chats
 * kennen keinen Weg zur Ausführung, und in der ganzen App stößt nur der SQL-Editor eine Ausführung an.
 */
class SqlLabChatSeparationTest {

    private static final String APP = "com.aresstack.spaceharvester.app..";
    private static final String CHAT = "com.aresstack.spaceharvester.app.chat..";
    private static final String EDITOR = "com.aresstack.spaceharvester.app.ui.deck.SqlLabEditorPane";

    private static JavaClasses classes;

    @BeforeAll
    static void read() {
        classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.aresstack.spaceharvester.app", "com.aresstack.spaceharvester.deck.sqllab",
                        "com.aresstack.spaceharvester.superset");
    }

    /** Wer die Werkzeuge baut, kann ihnen nur Katalog, Entwürfe und das letzte Ergebnis geben. */
    @Test
    void theChatKnowsNoWayToExecute() {
        noClasses().that().resideInAPackage(CHAT)
                .should().dependOnClassesThat().haveFullyQualifiedName(SqlExecutor.class.getName())
                .orShould().dependOnClassesThat().haveFullyQualifiedName(SqlLabConnection.class.getName())
                .orShould().dependOnClassesThat().haveFullyQualifiedName(SqlLabSession.class.getName())
                .orShould().dependOnClassesThat().haveFullyQualifiedName(SqlLabSessions.class.getName())
                .orShould().dependOnClassesThat().haveFullyQualifiedName(SqlLabServer.class.getName())
                .because("der Chat bekommt nur SqlCatalog und SqlDrafts; über beide lässt sich nichts ausführen")
                .check(classes);
    }

    /** Kein Werkzeug für beliebige Aufrufe der Superset-API: Der Chat erreicht weder Adapter noch HTTP. */
    @Test
    void theSqlLabToolsReachNeitherTheSupersetAdapterNorHttp() {
        noClasses().that().haveNameMatching(".*\\.SqlLabChatTools(\\$.*)?")
                .should().dependOnClassesThat().resideInAnyPackage("com.aresstack.spaceharvester.deck.sqllab.superset..",
                        "com.aresstack.spaceharvester.superset..", "java.net.http..", "com.aresstack.spaceharvester.deck.http..")
                .because("Metadaten kommen über den Port SqlCatalog; einen freien Aufruf der REST-API gibt es nicht")
                .check(classes);
    }

    /** Die Ausführung hat in der App genau einen Aufrufer, und der hängt am Knopf und an Strg+Eingabe. */
    @Test
    void onlyTheSqlEditorStartsAnExecution() {
        noClasses().that().resideInAPackage(APP).and().doNotHaveFullyQualifiedName(EDITOR)
                .should().callMethod(SqlLabSession.class, "run", SqlRun.class)
                .because("ausgeführt wird nur über SqlLabEditorPane.run(), das der Knopf „Ausführen“ und "
                        + "Strg+Eingabe rufen")
                .check(classes);
        noClasses().that().resideInAPackage(APP)
                .should().dependOnClassesThat().haveFullyQualifiedName(SqlExecutor.class.getName())
                .because("den Port zum Ausführen ruft nur die Sitzung des Fachmodells, nach der Prüfung der Eingabe")
                .check(classes);
    }
}
