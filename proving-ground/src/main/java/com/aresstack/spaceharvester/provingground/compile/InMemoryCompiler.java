package com.aresstack.spaceharvester.provingground.compile;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * One Java class compiled in memory with the JDK's compiler and loaded on top of a class loader, also inside the
 * packaged app (classes the code uses are read through {@link LoaderClassPath}). Proving Ground's only compiler for
 * Java at run time (ADR 0050, section 5): recorded steps, free JUnit classes and, later, login adapters.
 */
public final class InMemoryCompiler {

    public static final String NO_COMPILER = "Zum Abspielen wird ein JDK gebraucht (der Java-Compiler fehlt)";

    /** A compiler error: line in the source and message. */
    public record Error(long line, String message) {
    }

    /**
     * The outcome: the loaded class, or the errors, or why there was nothing to compile with.
     *
     * @param type    the loaded class, or null
     * @param errors  compiler errors (empty when compiled)
     * @param failure why it could not be compiled or loaded at all, or null
     */
    public record Compiled(Class<?> type, List<Error> errors, String failure) {
    }

    private InMemoryCompiler() {
    }

    /**
     * The outcome of compiling several units together: the bytes of every class by binary name, or the errors, or why
     * there was nothing to compile with.
     *
     * @param errors compiler errors with the unit they are in (empty when compiled)
     */
    public record Batch(Map<String, byte[]> classes, List<UnitError> errors, String failure) {

        public boolean compiled() {
            return failure == null && errors.isEmpty();
        }
    }

    /** A compiler error in the unit {@code unit} (the fully qualified name of its top-level class). */
    public record UnitError(String unit, long line, String message) {
    }

    /**
     * Compiles {@code source} (one compilation unit whose top-level class is {@code className}, fully qualified) and
     * loads that class on top of {@code runtime}.
     *
     * @param fileClasspath the compiler's class path from the file system ({@link #classpath})
     * @param anchors       classes whose JARs the code uses, read through {@code runtime} inside the packaged app
     */
    public static Compiled compile(String className, CharSequence source, ClassLoader runtime, String fileClasspath,
                            List<Class<?>> anchors) {
        Batch batch = compileAll(Map.of(className, source), runtime, fileClasspath, anchors);
        if (!batch.compiled()) {
            List<Error> errors = batch.errors().stream().map(error -> new Error(error.line(), error.message()))
                    .toList();
            return new Compiled(null, errors, batch.failure());
        }
        try {
            ClassLoader loader = new ClassLoader(runtime) {
                @Override
                protected Class<?> findClass(String name) throws ClassNotFoundException {
                    byte[] data = batch.classes().get(name);
                    if (data == null) {
                        throw new ClassNotFoundException(name);
                    }
                    return defineClass(name, data, 0, data.length);
                }
            };
            return new Compiled(loader.loadClass(className), List.of(), null);
        } catch (ReflectiveOperationException | LinkageError broken) {
            return new Compiled(null, List.of(), "nicht ladbar: " + broken);
        }
    }

    /**
     * Compiles the units of {@code sources} (fully qualified name of each unit's top-level class → its source)
     * together, so they may use each other; loads nothing. Gherkin steps of a project are compiled this way (ADR 0050,
     * step 5).
     */
    public static Batch compileAll(Map<String, ? extends CharSequence> sources, ClassLoader runtime,
                                   String fileClasspath, List<Class<?>> anchors) {
        if (sources.isEmpty()) {
            return new Batch(Map.of(), List.of(), null); // nothing to compile is no error (a project without steps)
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            return new Batch(Map.of(), List.of(), NO_COMPILER);
        }
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        Map<String, ByteArrayOutputStream> classes = new HashMap<>();
        Map<URI, String> unitNames = new HashMap<>();
        try (StandardJavaFileManager standard = compiler.getStandardFileManager(diagnostics, Locale.GERMAN,
                StandardCharsets.UTF_8)) {
            // Packaged app: Playwright lies in nested JARs the compiler cannot open; the loader that loaded it reads them.
            JavaFileManager loaded = new LoaderClassPath(standard, runtime, anchors);
            JavaFileManager memory = new ForwardingJavaFileManager<>(loaded) {
                @Override
                public JavaFileObject getJavaFileForOutput(Location location, String name, JavaFileObject.Kind kind,
                                                           FileObject sibling) {
                    return new SimpleJavaFileObject(URI.create("mem:///" + name.replace('.', '/') + kind.extension),
                            kind) {
                        @Override
                        public OutputStream openOutputStream() {
                            return classes.computeIfAbsent(name, key -> new ByteArrayOutputStream());
                        }
                    };
                }
            };
            List<JavaFileObject> units = new ArrayList<>();
            sources.forEach((className, source) -> {
                URI uri = URI.create("string:///" + className.replace('.', '/') + ".java");
                unitNames.put(uri, className);
                units.add(new SimpleJavaFileObject(uri, JavaFileObject.Kind.SOURCE) {
                    @Override
                    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                        return source;
                    }
                });
            });
            boolean compiled = compiler.getTask(null, memory, diagnostics,
                    List.of("-classpath", fileClasspath, "-proc:none", "-nowarn", "-g"), null, units).call();
            if (!compiled) {
                List<UnitError> errors = new ArrayList<>();
                for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
                    if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                        String unit = diagnostic.getSource() == null ? null
                                : unitNames.get(diagnostic.getSource().toUri());
                        errors.add(new UnitError(unit, diagnostic.getLineNumber(),
                                diagnostic.getMessage(Locale.GERMAN).lines().findFirst().orElse("")));
                    }
                }
                return new Batch(Map.of(), errors, errors.isEmpty() ? "nicht übersetzbar" : null);
            }
        } catch (java.io.IOException broken) {
            return new Batch(Map.of(), List.of(), "Java-Compiler: " + broken.getMessage());
        }
        Map<String, byte[]> bytes = new HashMap<>();
        classes.forEach((name, out) -> bytes.put(name, out.toByteArray()));
        return new Batch(Map.copyOf(bytes), List.of(), null);
    }

    /** Where the anchors' JARs are (and the openable rest of the JVM's class path), for the compiler. */
    public static String classpath(List<Class<?>> anchors) {
        java.util.Set<String> entries = new java.util.LinkedHashSet<>();
        for (Class<?> type : anchors) {
            try {
                entries.add(java.nio.file.Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI())
                        .toString());
            } catch (Exception | LinkageError unknown) {
                // nested JAR of the packaged app: LoaderClassPath reads it through the class loader
            }
        }
        String own = System.getProperty("java.class.path");
        if (own != null) {
            for (String entry : own.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
                if (LoaderClassPath.openable(entry)) {
                    entries.add(entry);
                }
            }
        }
        return String.join(java.io.File.pathSeparator, entries);
    }
}
