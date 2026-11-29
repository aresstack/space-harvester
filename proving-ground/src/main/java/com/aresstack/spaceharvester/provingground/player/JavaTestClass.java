package com.aresstack.spaceharvester.provingground.player;

import com.aresstack.spaceharvester.provingground.compile.InMemoryCompiler;
import com.aresstack.spaceharvester.provingground.compile.JavaSource;

import org.junit.jupiter.engine.JupiterTestEngine;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/**
 * A JUnit 5 test class as Java source, compiled and run inside the app by the real JUnit Platform (Nachtrag 1b, B):
 * the exported test of a recorded test case as well as a class written by hand, so a class runs here exactly as it
 * runs for the programmers. Space Harvester hands in the values from KeePass through the static fields
 * {@code values}, {@code parts}, {@code started} and {@code screenshots} when the class has them; the class never reads KeePass itself.
 *
 * <p>The launcher gets the Jupiter engine directly (no lookup over the class path, which in the app package is the
 * loader's nested JARs) and the loaded class as its only selector; a listener reports every test with name,
 * duration, result and failure, in JUnit's order. Skipped ({@code @Disabled}) and aborted (failed assumption) tests
 * are reported as such.</p>
 */
public final class JavaTestClass {

    /** What the test code uses directly; their JARs make the compiler's class path. */
    static final List<Class<?>> ANCHORS = List.of(com.microsoft.playwright.Page.class,
            com.microsoft.playwright.assertions.PlaywrightAssertions.class,
            com.microsoft.playwright.options.AriaRole.class, org.junit.jupiter.api.Test.class,
            org.junit.jupiter.api.Assertions.class, org.junit.jupiter.params.ParameterizedTest.class,
            com.warrenstrange.googleauth.GoogleAuthenticator.class);

    /** What a test class is called in compile messages. */
    public static final String WHAT = "JUnit-Test";
    /** Between the names of a nested class or a parameterized method and the test in it. */
    public static final String NAME_SEPARATOR = " › ";

    /** How a test ended, as JUnit reports it. */
    public enum Result { PASSED, FAILED, SKIPPED, ABORTED }

    /**
     * One test's outcome.
     *
     * @param method  the test's name: the method, for nested classes and parameterized tests with the names above it
     * @param millis  how long it took
     * @param result  how it ended
     * @param failure why it failed or was aborted (null otherwise)
     * @param reason  why it was skipped or aborted, as text (null otherwise)
     */
    public record Outcome(String method, long millis, Result result, Throwable failure, String reason) {

        /** A passed test, or one that failed with {@code failure} (null = passed). */
        public Outcome(String method, long millis, Throwable failure) {
            this(method, millis, failure == null ? Result.PASSED : Result.FAILED, failure, null);
        }

        public boolean passed() {
            return result == Result.PASSED;
        }
    }

    private JavaTestClass() {
    }

    /** The fully qualified name of the source's public top-level class, or null if it has none. */
    public static String className(String source) {
        return JavaSource.className(source);
    }

    /** Compiles {@code source} and returns its errors (empty when it compiles); throws nothing for bad code. */
    public static List<InMemoryCompiler.Error> check(String source) {
        return JavaSource.check(WHAT, source, JavaTestClass.class.getClassLoader(), ANCHORS);
    }

    /**
     * Compiles and runs the test class with what {@code hooks} hands in.
     *
     * @throws JavaSource.CompileFailure when it does not compile
     * @throws IllegalStateException     when the class has no test
     * @throws Throwable                 what the class itself failed with outside of a test (e.g. {@code @BeforeAll})
     *                                   when no test ran
     */
    public static List<Outcome> run(String source, JUnitExport.Hooks hooks) throws Throwable {
        Class<?> type = compile(source);
        hand(type, "values", hooks.values());
        hand(type, "parts", hooks.parts());
        hand(type, "started", hooks.started());
        hand(type, "screenshots", hooks.screenshots());
        hand(type, "opened", hooks.opened());
        Launcher launcher = LauncherFactory.create(LauncherConfig.builder()
                .enableTestEngineAutoRegistration(false)
                .enableTestExecutionListenerAutoRegistration(false)
                .enableLauncherSessionListenerAutoRegistration(false)
                .enableLauncherDiscoveryListenerAutoRegistration(false)
                .enablePostDiscoveryFilterAutoRegistration(false)
                .addTestEngines(new JupiterTestEngine())
                .build());
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(type))
                .enableImplicitConfigurationParameters(false)
                .build();
        Thread thread = Thread.currentThread();
        ClassLoader before = thread.getContextClassLoader();
        thread.setContextClassLoader(type.getClassLoader());
        try {
            TestPlan plan = launcher.discover(request);
            if (!plan.containsTests()) {
                throw new IllegalStateException("Die Klasse " + type.getSimpleName() + " hat keine Methode mit @Test");
            }
            Listener listener = new Listener();
            launcher.execute(plan, listener);
            if (listener.outcomes.stream().noneMatch(outcome -> outcome.result() != Result.SKIPPED)
                    && listener.containerFailure != null) {
                throw listener.containerFailure;
            }
            if (listener.containerFailure != null) {
                listener.outcomes.add(new Outcome(type.getSimpleName(), 0, listener.containerFailure));
            }
            return listener.outcomes;
        } finally {
            thread.setContextClassLoader(before);
        }
    }

    /** Collects JUnit's report: one outcome per test, the first failure of a class outside its tests. */
    private static final class Listener implements TestExecutionListener {

        private final List<Outcome> outcomes = new ArrayList<>();
        private final Map<String, Long> started = new ConcurrentHashMap<>();
        private TestPlan plan;
        private Throwable containerFailure;

        @Override
        public void testPlanExecutionStarted(TestPlan testPlan) {
            plan = testPlan;
        }

        @Override
        public void executionStarted(TestIdentifier test) {
            started.put(test.getUniqueId(), System.nanoTime());
        }

        @Override
        public void executionSkipped(TestIdentifier test, String reason) {
            if (test.isTest()) {
                outcomes.add(new Outcome(name(test), 0, Result.SKIPPED, null, reason));
            } else {
                // A skipped container (e.g. a @Disabled nested class): its tests are skipped with it.
                for (TestIdentifier child : plan.getDescendants(test)) {
                    if (child.isTest()) {
                        outcomes.add(new Outcome(name(child), 0, Result.SKIPPED, null, reason));
                    }
                }
            }
        }

        @Override
        public void executionFinished(TestIdentifier test, TestExecutionResult result) {
            Long since = started.remove(test.getUniqueId());
            long millis = since == null ? 0 : (System.nanoTime() - since) / 1_000_000L;
            Throwable thrown = result.getThrowable().orElse(null);
            if (thrown instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            if (!test.isTest()) {
                if (result.getStatus() == TestExecutionResult.Status.FAILED && containerFailure == null) {
                    containerFailure = thrown;
                }
                return;
            }
            outcomes.add(switch (result.getStatus()) {
                case SUCCESSFUL -> new Outcome(name(test), millis, Result.PASSED, null, null);
                case ABORTED -> new Outcome(name(test), millis, Result.ABORTED, thrown,
                        thrown == null ? null : thrown.getMessage());
                case FAILED -> new Outcome(name(test), millis, Result.FAILED, thrown, null);
            });
        }

        /** The test's name below its class: method names, display names only where someone gave one. */
        private String name(TestIdentifier test) {
            List<String> parts = new ArrayList<>();
            for (TestIdentifier at = test; at != null && !isTopClass(at); at = parent(at)) {
                parts.add(0, own(at));
            }
            return String.join(NAME_SEPARATOR, parts);
        }

        private TestIdentifier parent(TestIdentifier test) {
            Optional<TestIdentifier> parent = plan.getParent(test);
            return parent.orElse(null);
        }

        /** The engine and the selected class itself are not part of a test's name. */
        private boolean isTopClass(TestIdentifier test) {
            TestIdentifier parent = parent(test);
            return parent == null || parent(parent) == null;
        }

        private static String own(TestIdentifier test) {
            if (test.getSource().orElse(null) instanceof MethodSource method) {
                String types = method.getMethodParameterTypes().replaceAll("[\\w$]+\\.", "");
                String plain = (method.getMethodName() + "(" + types + ")").replace(" ", "");
                if (test.getDisplayName().replace(" ", "").equals(plain)) {
                    return method.getMethodName();
                }
            }
            return test.getDisplayName();
        }
    }

    private static Class<?> compile(String source) {
        return JavaSource.compile(WHAT, source, JavaTestClass.class.getClassLoader(), ANCHORS);
    }

    /** Sets the static field {@code name} when the class has one that takes the value (a hand-written may not). */
    private static void hand(Class<?> type, String name, Object value) throws IllegalAccessException {
        Field field;
        try {
            field = type.getDeclaredField(name);
        } catch (NoSuchFieldException absent) {
            return;
        }
        if (Modifier.isStatic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers())
                && (value == null || field.getType().isInstance(value))) {
            field.setAccessible(true);
            field.set(null, value);
        }
    }
}
