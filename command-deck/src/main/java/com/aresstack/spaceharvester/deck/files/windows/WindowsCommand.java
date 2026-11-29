package com.aresstack.spaceharvester.deck.files.windows;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Startet ein Windows-Hilfsprogramm ({@code net use}, {@code reg query}) und liefert Exit-Code und Ausgabe. Gemeinsam
 * für die SharePoint-Anmeldung ({@code NetUseLogin}) und das Wiederherstellen getrennter Netzlaufwerke
 * ({@code MappedDriveReconnect}).
 */
public final class WindowsCommand {

    private WindowsCommand() {
    }

    /** Ob die App unter Windows läuft. */
    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /** Ergebnis eines Aufrufs; Exit {@code -1} heißt: kein Prozess oder keine Antwort. */
    public record Result(int exit, String output) {

        public boolean ok() {
            return exit == 0;
        }

        /** {@code fallback} plus erste nicht leere Zeile der Ausgabe. */
        public String reason(String fallback) {
            String text = output == null ? "" : output.strip();
            if (text.isEmpty()) {
                return fallback + ".";
            }
            String first = text.lines().filter(l -> !l.isBlank()).findFirst().orElse(text);
            return fallback + ": " + first.strip();
        }
    }

    /**
     * Führt {@code command} aus; {@code input} (etwa ein Kennwort) geht über die Standardeingabe, nie über die
     * Befehlszeile.
     */
    public static Result run(List<String> command, char[] input, Duration timeout) {
        String name = command.isEmpty() ? "?" : String.join(" ", command.subList(0, Math.min(2, command.size())));
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            try (OutputStream in = process.getOutputStream()) {
                if (input != null) {
                    byte[] bytes = new String(input).getBytes(Charset.defaultCharset());
                    in.write(bytes);
                    in.write(System.lineSeparator().getBytes(Charset.defaultCharset()));
                    Arrays.fill(bytes, (byte) 0);
                }
            }
            // Ausgabe nebenher lesen: Hängt das Programm mit offener Ausgabe, greift trotzdem die Frist.
            CompletableFuture<byte[]> output = new CompletableFuture<>();
            Thread.ofVirtual().name("windows-command-output").start(() -> {
                try (InputStream out = process.getInputStream()) {
                    output.complete(out.readAllBytes());
                } catch (IOException e) {
                    output.complete(new byte[0]);
                }
            });
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return new Result(-1, "keine Antwort von „" + name + "“");
            }
            byte[] text;
            try {
                text = output.get(5, TimeUnit.SECONDS);
            } catch (ExecutionException | TimeoutException e) {
                text = new byte[0];
            }
            return new Result(process.exitValue(), new String(text, Charset.defaultCharset()));
        } catch (IOException e) {
            return new Result(-1, "„" + name + "“ ließ sich nicht starten (" + e.getClass().getSimpleName() + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(-1, "abgebrochen");
        }
    }
}
