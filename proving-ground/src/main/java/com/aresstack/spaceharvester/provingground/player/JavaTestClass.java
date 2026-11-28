package com.aresstack.spaceharvester.provingground.player;

import com.aresstack.spaceharvester.provingground.compile.InMemoryCompiler;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A JUnit 5 test class as Java source, compiled and run inside the app the way JUnit would call it (ADR 0050, step 1):
 * the exported test of a recorded test case as well as a class written by hand. Space Harvester hands in the values
 * from KeePass through the static fields {@code values}, {@code parts} and {@code started} when the class has them;
 * the class never reads KeePass itself.
 *
 * <p>Run are the methods annotated with {@code @Test}, by name, each on a new instance between the class's
 * {@code @BeforeEach} and {@code @AfterEach} methods, all of them between {@code @BeforeAll} and {@code @AfterAll};
 * {@code @Disabled} methods are left out.</p>
 */
public final class JavaTestClass {

    /** What the test code uses directly; their JARs make the compiler's class path. */
    static final List<Class<?>> ANCHORS = List.of(com.microsoft.playwright.Page.class,
            com.microsoft.playwright.assertions.PlaywrightAssertions.class,
            com.microsoft.playwright.options.AriaRole.class, org.junit.jupiter.api.Test.class,
            org.junit.jupiter.api.Assertions.class, com.warrenstrange.googleauth.GoogleAuthenticator.class);

    private static final String JUNIT = "org.junit.jupiter.api.";
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);
    private static final Pattern CLASS = Pattern.compile(
            "^\\s*public\\s+(?:(?:final|abstract|strictfp)\\s+)*class\\s+(\\w+)", Pattern.MULTILINE);

    /** The source does not compile; {@link #errors()} has line and message of each error. */
    public static final class CompileFailure extends IllegalStateException {

        private final List<InMemoryCompiler.Error> errors;

        CompileFailure(String failure, List<InMemoryCompiler.Error> errors) {
            super("JUnit-Test nicht übersetzbar: " + (failure != null ? failure : errors.stream()
                    .map(e -> "Zeile " + e.line() + ": " + e.message()).collect(Collectors.joining(" · "))));
            this.errors = List.copyOf(errors);
        }

        public List<InMemoryCompiler.Error> errors() {
            return errors;
        }
    }

    /** One test method's outcome: its name, how long it took and why it failed (null = passed). */
    public record Outcome(String method, long millis, Throwable failure) {

        public boolean passed() {
            return failure == null;
        }
    }

    private JavaTestClass() {
    }

    /** The fully qualified name of the source's public top-level class, or null if it has none. */
    public static String className(String source) {
        Matcher type = CLASS.matcher(source);
        if (!type.find()) {
            return null;
        }
        Matcher pack = PACKAGE.matcher(source);
        return pack.find() && pack.start() < type.start() ? pack.group(1) + "." + type.group(1) : type.group(1);
    }

    /** Compiles {@code source} and returns its errors (empty when it compiles); throws nothing for bad code. */
    public static List<InMemoryCompiler.Error> check(String source) {
        try {
            compile(source);
            return List.of();
        } catch (CompileFailure failure) {
            return failure.errors().isEmpty() ? List.of(new InMemoryCompiler.Error(0, failure.getMessage()))
                    : failure.errors();
        }
    }

    /**
     * Compiles and runs the test class with what {@code hooks} hands in.
     *
     * @throws CompileFailure when it does not compile
     * @throws Throwable      what a {@code @BeforeAll} or {@code @AfterAll} method threw
     */
    public static List<Outcome> run(String source, JUnitExport.Hooks hooks) throws Throwable {
        Class<?> type = compile(source);
        hand(type, "values", hooks.values());
        hand(type, "parts", hooks.parts());
        hand(type, "started", hooks.started());
        List<Method> tests = annotated(type, "Test");
        tests.removeIf(method -> has(method, "Disabled"));
        if (tests.isEmpty()) {
            throw new IllegalStateException("Die Klasse " + type.getSimpleName() + " hat keine Methode mit @Test");
        }
        for (Method method : annotated(type, "BeforeAll")) {
            call(method, null);
        }
        List<Outcome> outcomes = new ArrayList<>();
        try {
            for (Method test : tests) {
                long started = System.nanoTime();
                Throwable failure = null;
                Object instance = null;
                try {
                    var constructor = type.getDeclaredConstructor();
                    constructor.setAccessible(true);
                    instance = constructor.newInstance();
                    for (Method method : annotated(type, "BeforeEach")) {
                        call(method, instance);
                    }
                    call(test, instance);
                } catch (Throwable failed) {
                    failure = rethrowFatal(failed);
                } finally {
                    if (instance != null) {
                        for (Method method : annotated(type, "AfterEach")) {
                            try {
                                call(method, instance);
                            } catch (Throwable failed) {
                                Throwable after = rethrowFatal(failed);
                                if (failure == null) {
                                    failure = after;
                                } else {
                                    failure.addSuppressed(after);
                                }
                            }
                        }
                    }
                }
                outcomes.add(new Outcome(test.getName(), (System.nanoTime() - started) / 1_000_000L, failure));
            }
        } finally {
            for (Method method : annotated(type, "AfterAll")) {
                call(method, null);
            }
        }
        return outcomes;
    }

    private static Class<?> compile(String source) {
        String name = className(source);
        if (name == null) {
            throw new CompileFailure("keine öffentliche Klasse (public class …) gefunden", List.of());
        }
        InMemoryCompiler.Compiled compiled = InMemoryCompiler.compile(name, source,
                JavaTestClass.class.getClassLoader(), InMemoryCompiler.classpath(ANCHORS), ANCHORS);
        if (compiled.type() == null) {
            throw new CompileFailure(compiled.failure(), compiled.errors());
        }
        return compiled.type();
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

    private static List<Method> annotated(Class<?> type, String annotation) {
        List<Method> methods = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            if (has(method, annotation)) {
                methods.add(method);
            }
        }
        methods.sort(Comparator.comparing(Method::getName));
        return methods;
    }

    private static boolean has(Method method, String annotation) {
        for (Annotation each : method.getAnnotations()) {
            if (each.annotationType().getName().equals(JUNIT + annotation)) {
                return true;
            }
        }
        return false;
    }

    private static void call(Method method, Object instance) throws Throwable {
        method.setAccessible(true);
        try {
            method.invoke(Modifier.isStatic(method.getModifiers()) ? null : instance);
        } catch (InvocationTargetException failed) {
            throw failed.getCause();
        }
    }

    /** A test's failure (assertions included); errors of the JVM itself stop the run as before. */
    private static Throwable rethrowFatal(Throwable failed) {
        if (failed instanceof VirtualMachineError fatal) {
            throw fatal;
        }
        return failed;
    }
}
