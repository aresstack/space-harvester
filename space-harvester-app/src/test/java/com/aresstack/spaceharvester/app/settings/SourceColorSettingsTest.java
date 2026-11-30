package com.aresstack.spaceharvester.app.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Die eigene Farbe einer Quelle in der Suche: optional in der Datei, alte Dateien bleiben lesbar (Angelo, 30.11.2026). */
class SourceColorSettingsTest {

    @TempDir
    Path home;

    private AppSettings load(String yaml) throws Exception {
        Path file = home.resolve("space-harvester-app.yml");
        Files.writeString(file, yaml);
        return new AppSettingsLoader(new Placeholders(name -> null), home).load(file);
    }

    @Test
    void anOldFileWithoutColorStaysReadableAndMeansAutomatic() throws Exception {
        AppSettings settings = load("""
                space-harvester:
                  sources:
                    - id: ordner
                      type: files
                      options:
                        directory: /srv
                """);

        assertThat(settings.problems()).isEmpty();
        assertThat(settings.sources()).singleElement().extracting(AppSettings.SourceEntry::color).isNull();
    }

    @Test
    void readsTheOwnColorOfASource() throws Exception {
        AppSettings settings = load("""
                space-harvester:
                  sources:
                    - id: ordner
                      type: files
                      color: "#A1B2C3"
                      options:
                        directory: /srv
                """);

        assertThat(settings.problems()).isEmpty();
        assertThat(settings.sources().get(0).color()).isEqualTo("#A1B2C3");
    }

    @Test
    void anInvalidColorIsAProblemAndFallsBackToAutomatic() throws Exception {
        AppSettings settings = load("""
                space-harvester:
                  sources:
                    - id: ordner
                      type: files
                      color: hellblau
                      options:
                        directory: /srv
                """);

        assertThat(settings.sources()).singleElement().extracting(AppSettings.SourceEntry::color).isNull();
        assertThat(settings.problems()).singleElement().asString().contains("ordner", "color");
    }

    @Test
    void theFormWritesTheColorOnlyWhenOneIsChosenAndReadsItBack() {
        SourceDraft plain = SourceDraft.from(Map.of("id", "ordner", "type", "files",
                "options", Map.of("directory", "/srv"))).draft();
        assertThat(plain.color()).isNull();
        assertThat(plain.yaml("  ")).doesNotContain("color:");

        SourceDraft colored = plain.withColor("#A1B2C3");
        assertThat(colored.yaml("  ")).contains("color: \"#A1B2C3\"");
        assertThat(colored.withTitle("Neu").color()).isEqualTo("#A1B2C3");
        assertThat(colored.withUsage(false, false).color()).isEqualTo("#A1B2C3");

        SourceDraft reread = SourceDraft.from(Map.of("id", "ordner", "type", "files", "color", "#A1B2C3",
                "options", Map.of("directory", "/srv"))).draft();
        assertThat(reread.color()).isEqualTo("#A1B2C3");
    }

    @Test
    void aChangedColorAppliesWithoutRestartLikeAChangedName() throws Exception {
        String before = """
                space-harvester:
                  sources:
                    - id: ordner
                      type: files
                      options:
                        directory: /srv
                """;
        String after = """
                space-harvester:
                  sources:
                    - id: ordner
                      type: files
                      color: "#A1B2C3"
                      options:
                        directory: /srv
                """;
        List<AppSettings.SourceEntry> current = load(before).sources();
        List<AppSettings.SourceEntry> next = load(after).sources();

        assertThat(AppSettings.retitled(current, next)).isEqualTo(next);
    }
}
