package com.aresstack.spaceharvester.provingground.compile;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A Java class as source text, compiled at run time by the one compiler ({@link InMemoryCompiler}, ADR 0050 section
 * 5): test classes written in Java as well as own login adapters. Errors come with their line, for the editor.
 */
public final class JavaSource {

    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);
    private static final Pattern CLASS = Pattern.compile(
            "^\\s*public\\s+(?:(?:final|abstract|strictfp)\\s+)*class\\s+(\\w+)", Pattern.MULTILINE);

    /** The source does not compile; {@link #errors()} has line and message of each error. */
    public static final class CompileFailure extends IllegalStateException {

        private final List<InMemoryCompiler.Error> errors;

        public CompileFailure(String what, String failure, List<InMemoryCompiler.Error> errors) {
            super(what + " nicht übersetzbar: " + (failure != null ? failure : errors.stream()
                    .map(e -> "Zeile " + e.line() + ": " + e.message()).collect(Collectors.joining(" · "))));
            this.errors = List.copyOf(errors);
        }

        public List<InMemoryCompiler.Error> errors() {
            return errors;
        }
    }

    private JavaSource() {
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

    /**
     * Compiles the public class of {@code source} against the JARs of {@code anchors}, loaded by {@code runtime}.
     *
     * @param what what the class is, for the message ("JUnit-Test", "Anmelde-Adapter")
     * @throws CompileFailure when it does not compile
     */
    public static Class<?> compile(String what, String source, ClassLoader runtime, List<Class<?>> anchors) {
        String name = className(source);
        if (name == null) {
            throw new CompileFailure(what, "keine öffentliche Klasse (public class …) gefunden", List.of());
        }
        InMemoryCompiler.Compiled compiled = InMemoryCompiler.compile(name, source, runtime,
                InMemoryCompiler.classpath(anchors), anchors);
        if (compiled.type() == null) {
            throw new CompileFailure(what, compiled.failure(), compiled.errors());
        }
        return compiled.type();
    }

    /** The errors of {@link #compile} (empty when it compiles); throws nothing for bad code. */
    public static List<InMemoryCompiler.Error> check(String what, String source, ClassLoader runtime,
                                                     List<Class<?>> anchors) {
        try {
            compile(what, source, runtime, anchors);
            return List.of();
        } catch (CompileFailure failure) {
            return failure.errors().isEmpty() ? List.of(new InMemoryCompiler.Error(0, failure.getMessage()))
                    : failure.errors();
        }
    }
}
