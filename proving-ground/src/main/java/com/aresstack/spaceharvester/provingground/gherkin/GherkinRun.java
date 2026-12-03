package com.aresstack.spaceharvester.provingground.gherkin;

import com.aresstack.spaceharvester.provingground.compile.InMemoryCompiler;
import com.aresstack.spaceharvester.provingground.compile.JavaSource;
import com.aresstack.spaceharvester.provingground.gherkin.schritte.Testfaelle;
import io.cucumber.core.feature.FeatureWithLines;
import io.cucumber.core.options.RuntimeOptionsBuilder;
import io.cucumber.core.runtime.Runtime;
import io.cucumber.plugin.ConcurrentEventListener;
import io.cucumber.plugin.event.EventPublisher;
import io.cucumber.plugin.event.HookTestStep;
import io.cucumber.plugin.event.PickleStepTestStep;
import io.cucumber.plugin.event.TestCaseStarted;
import io.cucumber.plugin.event.TestStepFinished;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A Gherkin test case run by the real Cucumber-JVM (ADR 0050, step 5): the {@code .feature} file says what is
 * checked, the steps are ordinary step definitions of cucumber-java (Java source of the project, compiled at run time
 * by the one compiler, {@link InMemoryCompiler#compileAll}) next to the steps every project has ({@link Testfaelle}).
 *
 * <p>Cucumber starts through its own runtime ({@link Runtime}), handed the class loader of the compiled steps and the
 * step classes by name; nothing is scanned on the class path, which in the packaged app is the loader's nested JARs.
 * Its JUnit engine is no option here: it loads steps only with its own class loader (decided at the proof test, ADR
 * 0050 section 9). Every line's outcome comes from Cucumber's own events: passed, failed with its error, skipped after
 * a failure, or {@link Status#UNDEFINED} for a line without a step („noch nicht umgesetzt“).</p>
 */
public final class GherkinRun {

    /** What a compile message calls the steps. */
    public static final String WHAT = "Gherkin-Schritte";
    /** What step code uses directly; their JARs make the compiler's class path. */
    static final List<Class<?>> ANCHORS = List.of(com.microsoft.playwright.Page.class,
            com.microsoft.playwright.assertions.PlaywrightAssertions.class,
            com.microsoft.playwright.options.AriaRole.class, io.cucumber.java.de.Angenommen.class,
            io.cucumber.java.Before.class, org.junit.jupiter.api.Assertions.class, Browser.class);

    /** The keyword of a failed hook's line, before its kind (BEFORE, AFTER, …); its text is the hook's method. */
    public static final String HOOK = "Hook ";

    /** How a line ended, as Cucumber reports it. */
    public enum Status { PASSED, FAILED, SKIPPED, UNDEFINED, PENDING, AMBIGUOUS, UNUSED }

    /** One line of a scenario: its line in the file, keyword and text, and how it ended. */
    public record Line(int line, String keyword, String text, Status status, String error) {

        /** Whether no step is behind the line yet („noch nicht umgesetzt“). */
        public boolean undefined() {
            return status == Status.UNDEFINED;
        }
    }

    /** One scenario of the feature with its lines in order. */
    public record Scenario(String name, int line, List<Line> lines) {

        public boolean passed() {
            return !lines.isEmpty() && lines.stream().allMatch(each -> each.status() == Status.PASSED);
        }
    }

    /**
     * The outcome of a run: its scenarios, or the compile errors of the steps, or why the feature did not run at all
     * (e.g. the file is no valid Gherkin).
     */
    public record Outcome(List<Scenario> scenarios, List<InMemoryCompiler.UnitError> errors, String failure) {

        public boolean passed() {
            return failure == null && errors.isEmpty() && !scenarios.isEmpty()
                    && scenarios.stream().allMatch(Scenario::passed);
        }
    }

    private GherkinRun() {
    }

    /** The steps of {@code sources} (Java source of each step class) compiled together; the errors with their unit. */
    public static List<InMemoryCompiler.UnitError> check(List<String> sources) {
        return compile(sources).errors();
    }

    /**
     * Runs {@code feature} with the step classes of {@code sources} (Java source, each a public class in a package)
     * and the built-in steps; {@code session} gives the steps their pages and values ({@link Browser}).
     */
    public static Outcome run(Path feature, List<String> sources, Browser.Session session) {
        return run(feature, List.of(), sources, session);
    }

    /**
     * Runs only the scenarios at {@code lines} (from 1) of {@code feature}, as Cucumber's {@code file:line} does; all
     * of them when {@code lines} is empty. A suite's feature holds the scenarios of all its Gherkin test cases, a test
     * case runs its own (Angelo 01.12.2026).
     */
    public static Outcome run(Path feature, List<Integer> lines, List<String> sources, Browser.Session session) {
        InMemoryCompiler.Batch compiled = compile(sources);
        if (!compiled.compiled()) {
            return new Outcome(List.of(), compiled.errors(), compiled.failure());
        }
        RuntimeOptionsBuilder options = new RuntimeOptionsBuilder()
                .addFeature(FeatureWithLines.create(feature.toUri(), lines))
                .addGlueClass(Testfaelle.class.getName())
                .setMonochrome()
                .setNoSummary()
                .setPublishQuiet(true);
        for (String source : sources) {
            options.addGlueClass(JavaSource.className(source));
        }
        ClassLoader loader = new StepLoader(compiled.classes(), GherkinRun.class.getClassLoader());
        Events events = new Events();
        Thread thread = Thread.currentThread();
        ClassLoader before = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try (AutoCloseable handed = Browser.use(session)) {
            Runtime.builder().withRuntimeOptions(options.build()).withClassLoader(() -> loader)
                    .withAdditionalPlugins(events).build().run();
        } catch (Exception | LinkageError broken) {
            return new Outcome(events.scenarios(), List.of(),
                    broken.getMessage() == null ? broken.toString() : broken.getMessage());
        } finally {
            thread.setContextClassLoader(before);
        }
        List<Scenario> scenarios = events.scenarios();
        return new Outcome(scenarios, List.of(), scenarios.isEmpty()
                ? "Keine Szenarien in " + feature.getFileName() : null);
    }

    private static InMemoryCompiler.Batch compile(List<String> sources) {
        Map<String, String> units = new LinkedHashMap<>();
        for (String source : sources) {
            String name = JavaSource.className(source);
            if (name == null) {
                return new InMemoryCompiler.Batch(Map.of(), List.of(), "Eine Schritt-Datei hat keine öffentliche "
                        + "Klasse (public class …)");
            }
            units.put(name, source);
        }
        return InMemoryCompiler.compileAll(units, GherkinRun.class.getClassLoader(),
                InMemoryCompiler.classpath(ANCHORS), ANCHORS);
    }

    /** Loads the compiled steps from memory, parent first, so {@link Browser} and Cucumber are the app's own. */
    private static final class StepLoader extends ClassLoader {
        private final Map<String, byte[]> classes;

        StepLoader(Map<String, byte[]> classes, ClassLoader parent) {
            super(parent);
            this.classes = classes;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] data = classes.get(name);
            if (data == null) {
                throw new ClassNotFoundException(name);
            }
            return defineClass(name, data, 0, data.length);
        }
    }

    /** Cucumber's plugin for one run: collects every scenario and the outcome of each of its lines. */
    private static final class Events implements ConcurrentEventListener {
        private final Events target = this;
        private final List<Scenario> scenarios = Collections.synchronizedList(new ArrayList<>());
        private final Map<Object, List<Line>> open = new ConcurrentHashMap<>();

        @Override
        public void setEventPublisher(EventPublisher publisher) {
            publisher.registerHandlerFor(TestCaseStarted.class, event -> {
                List<Line> lines = Collections.synchronizedList(new ArrayList<>());
                target.open.put(event.getTestCase().getId(), lines);
                target.scenarios.add(new Scenario(event.getTestCase().getName(),
                        event.getTestCase().getLocation().getLine(), lines));
            });
            publisher.registerHandlerFor(TestStepFinished.class, event -> {
                List<Line> lines = target.open.get(event.getTestCase().getId());
                if (lines == null) {
                    return;
                }
                Throwable error = event.getResult().getError();
                if (event.getTestStep() instanceof HookTestStep hook) {
                    // a hook (@Before, @After) is no line of the file, but when it fails the scenario fails
                    Status status = Status.valueOf(event.getResult().getStatus().name());
                    if (status != Status.PASSED && status != Status.SKIPPED) {
                        lines.add(new Line(event.getTestCase().getLocation().getLine(), HOOK + hook.getHookType(),
                                hook.getCodeLocation(), status, message(error)));
                    }
                    return;
                }
                if (!(event.getTestStep() instanceof PickleStepTestStep step)) {
                    return;
                }
                Browser.Session session = Browser.session();
                if (session != null) {
                    session.afterLine();
                }
                lines.add(new Line(step.getStep().getLine(), step.getStep().getKeyword().strip(),
                        step.getStep().getText(), Status.valueOf(event.getResult().getStatus().name()),
                        message(error)));
            });
        }

        private static String message(Throwable error) {
            return error == null ? null : error.getMessage() == null ? error.toString() : error.getMessage();
        }

        List<Scenario> scenarios() {
            synchronized (scenarios) {
                List<Scenario> copy = new ArrayList<>();
                for (Scenario each : scenarios) {
                    synchronized (each.lines()) {
                        copy.add(new Scenario(each.name(), each.line(), List.copyOf(each.lines())));
                    }
                }
                return copy;
            }
        }
    }
}
