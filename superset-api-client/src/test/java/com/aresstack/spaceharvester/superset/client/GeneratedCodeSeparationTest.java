package com.aresstack.spaceharvester.superset.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.superset.client.GeneratedClientCoversSpecTest.GeneratedSources;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Erzeugter und handgeschriebener Code bleiben getrennt, und der erzeugte Code bringt keinen zweiten HTTP-Client mit. */
class GeneratedCodeSeparationTest {

    private static final String APACHE_HTTP = "org.apache.http";
    private static final Path HANDWRITTEN_SOURCES = Path.of("src/main/java");
    private static final String GENERATED_PACKAGE_PATH = "com/aresstack/spaceharvester/superset/client";

    @Test
    void generatedCodeLivesInTheBuildDirectoryOnly() {
        assertThat(GeneratedSources.root().toAbsolutePath().toString().replace('\\', '/')).contains("/build/generated/");
        assertThat(Files.exists(HANDWRITTEN_SOURCES.resolve(GENERATED_PACKAGE_PATH)))
                .as("Unter src/ steht kein Code im Paket des erzeugten Clients")
                .isFalse();
    }

    @Test
    void generatedCodeDoesNotUseApacheHttpClient() {
        List<Path> offenders = GeneratedSources.all().stream()
                .filter(source -> GeneratedSources.read(source).contains(APACHE_HTTP))
                .toList();

        assertThat(offenders).isEmpty();
    }
}
