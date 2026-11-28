package com.aresstack.spaceharvester.deck.files.windows;

import com.aresstack.spaceharvester.deck.files.local.DriveReconnect;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stellt ein dauerhaft verbundenes, aber getrenntes Windows-Netzlaufwerk wieder her, so wie der Explorer beim
 * Anklicken: Windows merkt sich die Zuordnung unter {@code HKCU\Network\<Buchstabe>} (Wert {@code RemotePath}), stellt
 * sie aber nur im Explorer von selbst wieder her, nicht bei normalen Dateizugriffen wie denen von Java. Die App liest
 * den hinterlegten UNC-Pfad mit {@code reg export} (schreibt UTF-16, also auch Umlaute unverfälscht, anders als die
 * Konsolenausgabe von {@code reg query}) und verbindet mit {@code net use X: <UNC>} neu (Windows schickt die Anmeldung
 * des Benutzers). Kein Hintergrundlauf: nur wenn ein Ordner gelesen werden soll und es ihn nicht gibt.
 */
public final class MappedDriveReconnect implements DriveReconnect {

    /** Vorgabe: so lange darf je ein Aufruf („reg export“, „net use“) dauern; die App stellt die Frist ein. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    private static final Pattern DRIVE = Pattern.compile("^([A-Za-z]):(?:[\\\\/].*)?$");
    /** {@code "RemotePath"="\\\\server\\freigabe"} – in .reg-Dateien sind {@code \} und {@code "} maskiert. */
    private static final Pattern REMOTE_PATH = Pattern.compile("^\\s*\"RemotePath\"\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"",
            Pattern.CASE_INSENSITIVE);

    /** Startet ein Windows-Programm; austauschbar für Tests. */
    @FunctionalInterface
    public interface Runner {
        WindowsCommand.Result run(List<String> command, Duration timeout);
    }

    private final boolean windows;
    private final Runner runner;
    private final Supplier<Duration> timeout;

    /** @param timeout Frist je Aufruf, bei jedem Gebrauch neu gelesen */
    public MappedDriveReconnect(Supplier<Duration> timeout) {
        this(WindowsCommand.isWindows(), (command, limit) -> WindowsCommand.run(command, null, limit), timeout);
    }

    MappedDriveReconnect(boolean windows, Runner runner, Supplier<Duration> timeout) {
        this.windows = windows;
        this.runner = Objects.requireNonNull(runner, "runner");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    @Override
    public Outcome reconnect(String location) {
        if (!windows) {
            return Outcome.notApplicable();
        }
        Optional<String> letter = driveLetter(location);
        if (letter.isEmpty()) {
            return Outcome.notApplicable();
        }
        String drive = letter.get();
        // Kein Eintrag: kein hinterlegtes Netzlaufwerk, dann bleibt es bei „nicht gefunden“.
        Optional<String> remote = storedRemotePath(drive);
        if (remote.isEmpty()) {
            return Outcome.notApplicable();
        }
        WindowsCommand.Result use = runner.run(List.of("net", "use", drive + ":", remote.get()), timeout.get());
        if (use.ok()) {
            return Outcome.restored();
        }
        return Outcome.failed(use.reason("Netzlaufwerk " + drive + ": (" + remote.get()
                + ") ließ sich nicht wiederherstellen"));
    }

    private Optional<String> storedRemotePath(String drive) {
        Path export = null;
        try {
            export = Files.createTempFile("space-harvester-netzlaufwerk-", ".reg");
            WindowsCommand.Result result = runner.run(List.of("reg", "export", "HKCU\\Network\\" + drive,
                    export.toString(), "/y"), timeout.get());
            return result.ok() ? remotePath(decode(Files.readAllBytes(export))) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        } finally {
            if (export != null) {
                try {
                    Files.deleteIfExists(export);
                } catch (IOException ignored) {
                    // Temporäre Datei bleibt liegen; das System räumt sie weg.
                }
            }
        }
    }

    /** {@code reg export} schreibt UTF-16 mit Byte-Order-Mark; ohne Marke UTF-8. */
    static String decode(byte[] bytes) {
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** {@code X:\Ordner} → {@code X}; nur Laufwerksbuchstaben, keine UNC-Pfade. */
    static Optional<String> driveLetter(String location) {
        if (location == null) {
            return Optional.empty();
        }
        Matcher matcher = DRIVE.matcher(location.strip());
        return matcher.matches() ? Optional.of(matcher.group(1).toUpperCase(Locale.ROOT)) : Optional.empty();
    }

    /** UNC-Pfad aus dem Inhalt der .reg-Datei, Maskierung aufgehoben. */
    static Optional<String> remotePath(String registry) {
        if (registry == null) {
            return Optional.empty();
        }
        return registry.lines().map(REMOTE_PATH::matcher).filter(Matcher::find)
                .map(m -> m.group(1).replaceAll("\\\\(.)", "$1")).filter(p -> !p.isBlank()).findFirst();
    }
}
