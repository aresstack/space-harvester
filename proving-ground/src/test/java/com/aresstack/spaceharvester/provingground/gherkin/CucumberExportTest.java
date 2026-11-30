package com.aresstack.spaceharvester.provingground.gherkin;

import com.aresstack.spaceharvester.provingground.compile.InMemoryCompiler;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.player.JUnitExport;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import com.aresstack.spaceharvester.provingground.store.TestCaseFile;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CucumberExportTest {

    @TempDir
    Path project;
    @TempDir
    Path target;

    private static final String FEATURE = """
            # language: de
            Funktionalität: Bestellung

              Szenario: Apfel in den Korb
                Angenommen der Testfall "konto/anmelden" wurde abgespielt
                Wenn ich nach "Apfel" suche
            """;

    @Test
    void theGherkinTestCasesBecomeACucumberPackageThatCompilesWithoutProvingGround() throws Exception {
        TestCaseFile.write(new TestCase("Start", List.of(step("navigate", "page.navigate(\"{{start}}\");"))),
                project.resolve("konto/start.jsonl"));
        TestCaseFile.write(new TestCase("Anmelden", List.of(
                step("fill", "page.getByLabel(\"Kennung\").fill(\"{{user.login}}\");"),
                step("click", "page.getByText(\"Anmelden\").click();"))), project.resolve("konto/anmelden.jsonl"));
        TestCaseFile.write(new TestCase("Abmelden", List.of(step("click", "page.getByText(\"Abmelden\").click();"))),
                project.resolve("konto/abmelden.jsonl"));
        TestCaseEntry other = TestCaseEntry.of("korb", "Korb", "bestellung/korb.jsonl")
                .withFeatureFile("bestellung/korb.feature").withUser("kasse");
        TestCaseEntry gherkin = TestCaseEntry.of("apfel", "Apfel", "bestellung/apfel.jsonl")
                .withFeatureFile("bestellung/apfel.feature").withUser("sb");
        TestProject testProject = new TestProject("Fachverfahren", null, List.of(), List.of(), null, List.of(
                TestSuite.of("konto", "Konto", List.of(TestCaseEntry.of("start", "Start", "konto/start.jsonl"),
                        TestCaseEntry.of("anmelden", "Anmelden", "konto/anmelden.jsonl")
                                .withPreconditions(List.of("konto/start")),
                        TestCaseEntry.of("abmelden", "Abmelden", "konto/abmelden.jsonl"))),
                TestSuite.of("bestellung", "Bestellung", List.of(gherkin, other))), null);
        ProjectFile.writeFeature(project, gherkin, FEATURE);
        ProjectFile.writeFeature(project, other, "# language: de\nFunktionalität: Korb\n");
        // ein Java-Schritt spielt einen aufgenommenen Testfall selbst ab: auch der kommt ins Paket
        String steps = StepWriter.add(StepWriter.emptyClass("Schritte"), "Wenn", "ich nach \"Apfel\" suche",
                "page.getByLabel(\"Suche\").fill(v(\"Apfel\"));\nBrowser.testCase(\"konto/abmelden\");").source();
        ProjectFile.writeStep(project, "Schritte", steps);

        CucumberExport.Package exported = CucumberExport.export(testProject, project,
                new JUnitExport.Launch(true, "moz-firefox", "C:\\Programme\\Mozilla Firefox\\firefox.exe"));
        exported.write(target);

        assertEquals(FEATURE, Files.readString(target.resolve("src/test/resources/features/bestellung/apfel.feature")));
        assertEquals(steps, Files.readString(target.resolve("src/test/java/schritte/Schritte.java")));
        String build = Files.readString(target.resolve("build.gradle"));
        Map<String, String> versions = CucumberExport.versions();
        assertTrue(build.contains("io.cucumber:cucumber-bom:" + versions.get("cucumber")), build);
        assertTrue(build.contains("com.aresstack:playwright4j:" + versions.get("playwright4j")), build);
        assertTrue(build.contains("module: 'driver-bundle'"), "kein Node-Treiber");
        assertFalse(build.contains("@"), build);
        assertFalse(versions.containsValue("${junit}"), versions.toString());
        String browser = Files.readString(target.resolve(
                "src/test/java/com/aresstack/spaceharvester/provingground/gherkin/Browser.java"));
        assertTrue(browser.contains("\"C:\\\\Programme\\\\Mozilla Firefox\\\\firefox.exe\""), browser);
        assertTrue(browser.contains("pairs(\"bestellung/apfel.feature\", \"sb\", \"bestellung/korb.feature\", "
                + "\"kasse\")"), "jedes Szenario mit dem Benutzer seines Testfalls: " + browser);
        String played = Files.readString(target.resolve(
                "src/test/java/com/aresstack/spaceharvester/provingground/gherkin/schritte/Testfaelle.java"));
        assertTrue(played.contains("case \"konto/anmelden\" -> {\n        testfall1();\n        testfall2();"), played);
        assertTrue(played.contains("page.getByLabel(\"Kennung\").fill(v(\"{{user.login}}\"));"), played);
        assertTrue(played.contains("case \"konto/abmelden\" -> {\n        testfall3();"), played);
        assertTrue(played.contains("page.getByText(\"Abmelden\").click();"), played);
        assertTrue(exported.notExported().isEmpty(), exported.notExported().toString());

        // Alles außer der Startklasse (JUnit Platform Suite) übersetzt gegen Cucumber, Playwright und googleauth,
        // ohne die Klassen von Proving Ground: das Paket bringt seinen eigenen Browser mit.
        Map<String, String> sources = new LinkedHashMap<>();
        List<Path> javaFiles = new ArrayList<>();
        try (var files = Files.walk(target.resolve("src/test/java"))) {
            files.filter(file -> file.toString().endsWith(".java")).forEach(javaFiles::add);
        }
        for (Path file : javaFiles) {
            String relative = target.resolve("src/test/java").relativize(file).toString().replace('\\', '/');
            if (!relative.equals("CucumberTest.java")) {
                sources.put(relative.substring(0, relative.length() - ".java".length()).replace('/', '.'),
                        Files.readString(file));
            }
        }
        List<Class<?>> anchors = List.of(com.microsoft.playwright.Page.class,
                com.microsoft.playwright.assertions.PlaywrightAssertions.class, io.cucumber.java.de.Angenommen.class,
                io.cucumber.java.Before.class, com.warrenstrange.googleauth.GoogleAuthenticator.class);
        InMemoryCompiler.Batch compiled = InMemoryCompiler.compileAll(sources, ClassLoader.getPlatformClassLoader(),
                InMemoryCompiler.classpath(anchors), anchors);
        assertTrue(compiled.compiled(), () -> compiled.errors() + " " + compiled.failure());
        assertTrue(compiled.classes().containsKey("com.aresstack.spaceharvester.provingground.gherkin.Browser"));
    }

    private static TestStep step(String name, String code) {
        JsonObject action = new JsonObject();
        action.addProperty("name", name);
        return TestStep.action("p", action).withCode(code);
    }
}
