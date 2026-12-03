package com.aresstack.spaceharvester.app.runtime;

import com.aresstack.spaceharvester.app.settings.AppSettings;
import com.aresstack.spaceharvester.source.LocalFilesSourceAdapter;
import com.aresstack.spaceharvester.source.SourceSettingsConfig;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Optional;

/**
 * Die Rechtsquellen-Ablage (ADR 0035, Paket 4b2): eine Ordner-Quelle, die der Benutzer als Rechtsquelle markiert hat.
 * Der Zielordner kommt aus ihrer Konfiguration ({@code options.directory}), nie aus dem Code. Abgelegt wird eine Kopie;
 * eine vorhandene Datei wird nie überschrieben, die Kopie bekommt dann eine Nummer.
 */
public final class LegalSourceFiling {

    /** Schlüssel des Verzeichnisses unter {@code options} einer Ordner-Quelle. */
    static final String DIRECTORY = "directory";
    /** Höchstens so viele Nummern probiert die Ablage für einen freien Dateinamen. */
    static final int MAX_NUMBERS = 1000;
    /** Ersatz für Zeichen, die in Dateinamen nicht erlaubt sind. */
    private static final String UNSAFE = "[\\\\/:*?\"<>|\\p{Cntrl}]";

    private LegalSourceFiling() {
    }

    /**
     * Ziel einer Ablage.
     *
     * @param sourceId  die Ordner-Quelle
     * @param title     ihr Anzeigename
     * @param directory ihr Verzeichnis
     */
    public record Target(String sourceId, String title, Path directory) {

        public Target {
            Objects.requireNonNull(sourceId, "sourceId");
            Objects.requireNonNull(directory, "directory");
            title = title == null || title.isBlank() ? sourceId : title;
        }
    }

    /**
     * Eine abgelegte Datei.
     *
     * @param target die Ablage
     * @param file   die Datei im Verzeichnis
     * @param pageId ihre Seite in der Quelle, wie die Suche sie meldet
     */
    public record Filed(Target target, Path file, String pageId) {
    }

    /** Die erste markierte, eingeschaltete Ordner-Quelle mit Verzeichnis, sonst leer. */
    public static Optional<Target> target(AppSettings settings) {
        if (settings == null) {
            return Optional.empty();
        }
        for (AppSettings.SourceEntry entry : settings.sources()) {
            SourceSettingsConfig config = entry.config();
            String directory = config.options().get(DIRECTORY);
            // Eine abgeschaltete Quelle liest die Laufzeit nicht: dorthin abgelegt, käme die Datei nie in die Suche.
            if (config.legalSource() && !settings.disabled(config.id())
                    && LocalFilesSourceAdapter.TYPE.equals(config.type()) && directory != null
                    && !directory.isBlank()) {
                return Optional.of(new Target(config.id(), config.title(), Path.of(directory.strip())));
            }
        }
        return Optional.empty();
    }

    /**
     * Legt eine Kopie in das Verzeichnis der Ablage, ohne eine vorhandene Datei zu überschreiben.
     *
     * @param name Dateiname des Originals; Pfadteile und unerlaubte Zeichen fallen weg
     * @throws IOException wenn das Verzeichnis fehlt oder nicht beschreibbar ist
     */
    public static Filed file(Target target, String name, byte[] content) throws IOException {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(content, "content");
        if (!Files.isDirectory(target.directory())) {
            throw new IOException("Das Verzeichnis der Ablage fehlt: " + target.directory());
        }
        String safe = safeName(name);
        int dot = safe.lastIndexOf('.');
        String stem = dot > 0 ? safe.substring(0, dot) : safe;
        String extension = dot > 0 ? safe.substring(dot) : "";
        for (int number = 1; number <= MAX_NUMBERS; number++) {
            String candidate = number == 1 ? safe : stem + " (" + number + ")" + extension;
            Path file = target.directory().resolve(candidate);
            try {
                Files.write(file, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                return new Filed(target, file, LocalFilesSourceAdapter.folderPageId(Path.of(candidate)));
            } catch (FileAlreadyExistsException taken) {
                // nächste Nummer
            }
        }
        throw new IOException("Kein freier Dateiname für „" + safe + "“ in der Ablage");
    }

    static String safeName(String name) {
        String base = name == null ? "" : name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1).replaceAll(UNSAFE, "_").strip();
        return base.isEmpty() || base.equals(".") || base.equals("..") ? "Rechtsquelle" : base;
    }
}
