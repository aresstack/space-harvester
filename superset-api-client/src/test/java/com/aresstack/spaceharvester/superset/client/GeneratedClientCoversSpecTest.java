package com.aresstack.spaceharvester.superset.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Der Client ist vollständig: Jede Operation der Spezifikation (Pfad und HTTP-Methode) steht im erzeugten Code, und
 * der erzeugte Code kennt keine Operation, die die Spezifikation nicht nennt. Gilt für jede Spezifikation, die unter
 * spec/ liegt oder per -PsupersetSpec gewählt ist.
 */
class GeneratedClientCoversSpecTest {

    private static final List<String> HTTP_METHODS =
            List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");
    /** So legt die Vorlage den Pfad einer Operation an. */
    private static final Pattern OPERATION_PATH = Pattern.compile("String localVarPath = \"([^\"]+)\"");
    /** Danach setzt sie genau einmal die HTTP-Methode. */
    private static final Pattern OPERATION_METHOD = Pattern.compile("\\.method\\(\"([A-Z]+)\"");

    @Test
    void everyOperationOfTheSpecIsGenerated() {
        Set<String> specified = specifiedOperations();

        assertThat(specified).isNotEmpty();
        assertThat(generatedOperations()).isEqualTo(specified);
    }

    @Test
    void sqlLabAndMetadataOperationsExist() {
        assertThat(generatedOperations()).contains(
                "POST /api/v1/sqllab/execute/",
                "GET /api/v1/sqllab/results/",
                "GET /api/v1/database/",
                "GET /api/v1/database/{pk}/catalogs/",
                "GET /api/v1/database/{pk}/schemas/",
                "GET /api/v1/database/{pk}/tables/",
                "GET /api/v1/database/{pk}/table_metadata/",
                "GET /api/v1/dataset/",
                "POST /api/v1/query/stop");
    }

    private static Set<String> specifiedOperations() {
        JsonNode paths = new ObjectMapper().readTree(Path.of(System.getProperty("superset.spec")).toFile()).get("paths");
        Set<String> operations = new TreeSet<>();
        for (String path : paths.propertyNames()) {
            for (String method : HTTP_METHODS) {
                if (paths.get(path).has(method)) {
                    operations.add(method.toUpperCase(Locale.ROOT) + " " + path);
                }
            }
        }
        return operations;
    }

    private static Set<String> generatedOperations() {
        Set<String> operations = new TreeSet<>();
        for (Path source : GeneratedSources.apiClasses()) {
            String code = GeneratedSources.read(source);
            Matcher path = OPERATION_PATH.matcher(code);
            Matcher method = OPERATION_METHOD.matcher(code);
            while (path.find()) {
                assertThat(method.find(path.end())).as("HTTP-Methode zu %s in %s", path.group(1), source).isTrue();
                operations.add(method.group(1) + " " + path.group(1));
            }
        }
        return operations;
    }

    /** Die erzeugten Quellen, wie der Build sie den Tests nennt. */
    static final class GeneratedSources {

        private GeneratedSources() {
        }

        static Path root() {
            return Path.of(System.getProperty("superset.generated.sources"));
        }

        static List<Path> apiClasses() {
            return javaFiles(root().resolve("com/aresstack/spaceharvester/superset/client/api"));
        }

        static List<Path> all() {
            return javaFiles(root());
        }

        static String read(Path file) {
            try {
                return Files.readString(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private static List<Path> javaFiles(Path folder) {
            try (Stream<Path> files = Files.walk(folder)) {
                return files.filter(file -> file.toString().endsWith(".java")).sorted().toList();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
