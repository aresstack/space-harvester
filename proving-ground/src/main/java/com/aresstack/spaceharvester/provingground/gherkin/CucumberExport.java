package com.aresstack.spaceharvester.provingground.gherkin;

import com.aresstack.spaceharvester.provingground.compile.JavaSource;
import com.aresstack.spaceharvester.provingground.gherkin.schritte.Testfaelle;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.player.JUnitExport;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The project's Gherkin test cases as a Cucumber package that runs without Proving Ground (ADR 0050, step 6): a Gradle
 * build with Cucumber-JVM from Maven Central and Playwright over Playwright4j, the {@code .feature} files, the Java
 * steps as they are, a start class for JUnit 5 and a portable {@link Browser} with the same calls. Recorded test cases a
 * feature plays („der Testfall … wurde abgespielt“) come as Java in the step class {@link Testfaelle}, with their
 * preconditions before them, and so do the ones a Java step plays itself ({@code Browser.testCase("...")}). Each feature
 * runs as the user of its test case. The JUnit export stays as it is.
 *
 * <p>Values never go into the package: like the JUnit export, they come from environment variables
 * ({@link JUnitExport#VALUES}). The login through the website's adapter is not part of it.</p>
 */
public final class CucumberExport {

    /** Where the features go in the package (the start class selects this class path folder). */
    static final String FEATURES = "src/test/resources/features/";
    static final String JAVA = "src/test/java/";
    private static final String GHERKIN = JAVA + "com/aresstack/spaceharvester/provingground/gherkin/";
    private static final String TEMPLATES = "export/";
    private static final Pattern PLAYED = Pattern.compile("der Testfall \"((?:[^\"\\\\]|\\\\.)*)\" (?:wurde|wird) "
            + "abgespielt");
    /** A recorded test case a Java step plays itself ({@code Browser.testCase("...")}). */
    private static final Pattern CALLED = Pattern.compile("\\btestCase\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*\\)");

    /** The package's files by path, and what could not be taken over (needs Proving Ground). */
    public record Package(Map<String, String> files, List<String> notExported) {

        /** Writes every file below {@code target} (folders created when missing). */
        public void write(Path target) throws IOException {
            for (Map.Entry<String, String> file : files.entrySet()) {
                Path path = target.resolve(file.getKey()).normalize();
                if (!path.startsWith(target.normalize())) {
                    throw new IOException("Datei außerhalb des Ziels: " + file.getKey());
                }
                Files.createDirectories(path.getParent());
                Files.writeString(path, file.getValue(), StandardCharsets.UTF_8);
            }
        }
    }

    private CucumberExport() {
    }

    /**
     * The package of the Gherkin test cases of {@code project} (in {@code directory}); {@code launch} names the browser
     * set under Einstellungen › Browser.
     */
    public static Package export(TestProject project, Path directory, JUnitExport.Launch launch) throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        List<String> notExported = new ArrayList<>();
        Set<String> played = new LinkedHashSet<>();
        List<String> users = new ArrayList<>();
        Set<String> userFiles = new LinkedHashSet<>();
        for (TestSuite suite : project.suites()) {
            for (TestCaseEntry entry : suite.cases()) {
                if (!entry.gherkin()) {
                    continue;
                }
                String text = ProjectFile.readFeature(directory, entry);
                files.put(FEATURES + entry.featureFile(), text);
                Matcher reference = PLAYED.matcher(text);
                while (reference.find()) {
                    played.add(StepIndex.unescape(reference.group(1)));
                }
                // each feature keeps the user of its test case (the package picks it by the scenario's file)
                String own = entry.user() != null && !entry.user().isBlank() ? entry.user() : project.defaultUser();
                // a suite's feature holds several test cases (Angelo 01.12.2026): the file keeps the first one's user
                if (own != null && !own.isBlank() && userFiles.add(entry.featureFile())) {
                    users.add(TestStep.javaString(entry.featureFile()));
                    users.add(TestStep.javaString(own));
                }
            }
        }
        if (files.isEmpty()) {
            throw new IOException("Das Projekt hat keine Gherkin-Testfälle");
        }
        for (String source : ProjectFile.readSteps(directory)) {
            String name = JavaSource.className(source);
            if (name != null) {
                files.put(JAVA + name.replace('.', '/') + ".java", source);
                Matcher called = CALLED.matcher(source);
                while (called.find()) {
                    played.add(StepIndex.unescape(called.group(1)));
                }
            }
        }
        files.put(GHERKIN + "schritte/Testfaelle.java", testCases(project, directory, played, notExported));
        Map<String, String> tokens = new LinkedHashMap<>(versions());
        tokens.put("name", project.name() == null ? "" : project.name());
        tokens.put("browser", launch.firefox() ? "firefox" : "chromium");
        tokens.put("channel", launch.channel() == null ? "" : launch.channel());
        tokens.put("executable", launch.executable() == null ? "" : launch.executable());
        tokens.put("users", String.join(", ", users));
        tokens.put("values", JUnitExport.VALUES);
        files.put("build.gradle", template("build.gradle.txt", tokens));
        files.put("settings.gradle", "rootProject.name = '" + packageName(project) + "'\n");
        files.put(JAVA + "CucumberTest.java", template("CucumberTest.java.txt", tokens));
        files.put(GHERKIN + "Browser.java", javaTemplate("Browser.java.txt", tokens));
        files.put(GHERKIN + "Ablauf.java", template("Ablauf.java.txt", tokens));
        return new Package(files, notExported);
    }

    /**
     * The step class every project has, with the recorded test cases the features play as Java: each one a method
     * with its preconditions first, then its recorded code on the page of the test case's user.
     */
    static String testCases(TestProject project, Path directory, Set<String> played, List<String> notExported)
            throws IOException {
        Map<String, String> methods = new LinkedHashMap<>();
        Map<String, List<String>> plays = new LinkedHashMap<>();
        StringBuilder bodies = new StringBuilder();
        for (String reference : played) {
            List<String> order = new ArrayList<>();
            try {
                order.addAll(project.testCase(reference) == null ? List.of() : project.preconditionsOf(reference));
            } catch (IllegalStateException cycle) {
                notExported.add(reference + ": " + cycle.getMessage());
            }
            order.add(reference);
            List<String> calls = new ArrayList<>();
            for (String each : order) {
                if (!methods.containsKey(each)) {
                    String method = "testfall" + (methods.size() + 1);
                    methods.put(each, method);
                    bodies.append(method(project, directory, each, method, notExported));
                }
                calls.add(methods.get(each));
            }
            plays.put(reference, calls);
        }
        StringBuilder cases = new StringBuilder();
        plays.forEach((reference, calls) -> {
            cases.append("      case ").append(TestStep.javaString(reference)).append(" -> {\n");
            calls.forEach(call -> cases.append("        ").append(call).append("();\n"));
            cases.append("      }\n");
        });
        return """
                package com.aresstack.spaceharvester.provingground.gherkin.schritte;

                import com.aresstack.spaceharvester.provingground.gherkin.Browser;
                import com.microsoft.playwright.*;
                import com.microsoft.playwright.options.*;
                import io.cucumber.java.de.Angenommen;

                import static com.aresstack.spaceharvester.provingground.gherkin.Browser.v;
                import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

                /**
                 * Aus Proving Ground exportiert: die aufgenommenen Testfälle, die die Gherkin-Testfälle abspielen, als
                 * Java; jeder spielt zuerst seine Vorbedingungen ab.
                 */
                public class Testfaelle {

                  @Angenommen(%s)
                  public void testCase(String reference) {
                    switch (reference) {
                %s      default -> throw new IllegalStateException("Testfall nicht im Paket: " + reference);
                    }
                  }
                %s}
                """.formatted(TestStep.javaString(Testfaelle.TEST_CASE), cases, bodies);
    }

    /** The method playing the recorded steps of {@code reference} (without its preconditions). */
    private static String method(TestProject project, Path directory, String reference, String method,
                                 List<String> notExported) throws IOException {
        StringBuilder body = new StringBuilder("\n  /** ").append(reference.replace("*/", "* /"))
                .append(" */\n  private void ").append(method).append("() {\n");
        TestCaseEntry entry = project.testCase(reference);
        if (entry == null || entry.java() || entry.gherkin()) {
            String why = reference + ": " + (entry == null ? "kein Testfall des Projekts" : "kein aufgenommener Testfall");
            notExported.add(why);
            body.append("    throw new IllegalStateException(").append(TestStep.javaString(why)).append(");\n");
        } else {
            TestCase recorded = ProjectFile.readCase(directory, entry);
            String code = JUnitExport.snippet(recorded.steps(), StepWriter.PREAMBLE);
            code.lines().map(String::strip).filter(line -> line.startsWith(JUnitExport.NOT_EXPORTED))
                    .forEach(line -> notExported.add(reference + ": "
                            + line.substring(JUnitExport.NOT_EXPORTED.length())));
            (StepWriter.PREAMBLE + code).lines()
                    .forEach(line -> body.append(line.isEmpty() ? "" : "    " + line).append('\n'));
        }
        return body.append("  }\n").toString();
    }

    /** The versions Proving Ground itself runs with (written at build time). */
    static Map<String, String> versions() {
        Properties properties = new Properties();
        try (InputStream in = CucumberExport.class.getResourceAsStream(TEMPLATES + "cucumber-export.properties")) {
            if (in == null) {
                throw new IllegalStateException("cucumber-export.properties fehlt");
            }
            properties.load(in);
        } catch (IOException broken) {
            throw new UncheckedIOException(broken);
        }
        Map<String, String> versions = new LinkedHashMap<>();
        properties.stringPropertyNames().forEach(key -> versions.put(key, properties.getProperty(key)));
        return versions;
    }

    private static String template(String name, Map<String, String> tokens) {
        String text = read(name);
        for (Map.Entry<String, String> token : tokens.entrySet()) {
            text = text.replace("@" + token.getKey() + "@", token.getValue());
        }
        return text;
    }

    /** Tokens that are Java code already (not text inside a string literal). */
    private static final Set<String> CODE_TOKENS = Set.of("values", "users");

    /** A template of Java source: the tokens inside string literals are written as Java strings. */
    private static String javaTemplate(String name, Map<String, String> tokens) {
        Map<String, String> quoted = new LinkedHashMap<>();
        tokens.forEach((key, value) -> quoted.put(key, CODE_TOKENS.contains(key) ? value
                : TestStep.javaString(value).substring(1, TestStep.javaString(value).length() - 1)));
        return template(name, quoted);
    }

    private static String read(String name) {
        try (InputStream in = CucumberExport.class.getResourceAsStream(TEMPLATES + name)) {
            if (in == null) {
                throw new IllegalStateException("Vorlage fehlt: " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException broken) {
            throw new UncheckedIOException(broken);
        }
    }

    /** A Gradle project name from the project's name. */
    static String packageName(TestProject project) {
        String plain = StepWriter.name(project.name() == null ? "" : project.name(), Set.of());
        return plain + "-cucumber";
    }
}
