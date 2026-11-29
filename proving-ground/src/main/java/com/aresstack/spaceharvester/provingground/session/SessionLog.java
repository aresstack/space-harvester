package com.aresstack.spaceharvester.provingground.session;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

/**
 * The session log on disk: one JSON line per entry, appended and flushed one by one, so a long session never fills the
 * memory and what was written stays readable when the app stops in the middle ({@link #read} skips a last line that
 * was cut off). No limit on duration or size; {@code large} hears once when the file grows past a size the caller
 * sets.
 */
public final class SessionLog implements AutoCloseable {

    /** File extension of a session log. */
    public static final String EXTENSION = ".session.jsonl";
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final Path file;
    private final Writer writer;
    private final long warnAt;
    private final LongConsumer large;
    private long size;
    private boolean warned;

    private SessionLog(Path file, long warnAt, LongConsumer large) throws IOException {
        this.file = file;
        Files.createDirectories(file.toAbsolutePath().getParent());
        this.writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
        this.size = Files.size(file);
        this.warnAt = warnAt;
        this.large = large == null ? bytes -> { } : large;
    }

    /**
     * Opens {@code file} to append to (created when missing).
     *
     * @param warnAt bytes from which {@code large} hears once; 0 or less = never
     */
    public static SessionLog open(Path file, long warnAt, LongConsumer large) throws IOException {
        return new SessionLog(file, warnAt, large);
    }

    public Path file() {
        return file;
    }

    /** Bytes written so far. */
    public synchronized long size() {
        return size;
    }

    /** Appends one entry and hands it to the file system at once. */
    public synchronized void append(SessionEntry entry) throws IOException {
        String line = GSON.toJson(entry.toJson()) + "\n";
        writer.write(line);
        writer.flush();
        size += line.getBytes(StandardCharsets.UTF_8).length;
        if (!warned && warnAt > 0 && size >= warnAt) {
            warned = true;
            large.accept(size);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        writer.close();
    }

    /** All entries of {@code file}, in order; a last line cut off by a crash is left out, any other bad line fails. */
    public static List<SessionEntry> read(Path file) throws IOException {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.isBlank()) {
                    lines.add(line);
                }
            }
        }
        List<SessionEntry> entries = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            try {
                JsonObject json = JsonParser.parseString(lines.get(i)).getAsJsonObject();
                entries.add(SessionEntry.of(json));
            } catch (JsonParseException | IllegalStateException | IllegalArgumentException broken) {
                if (i == lines.size() - 1) {
                    break; // written while the app stopped
                }
                throw new IOException(file + ", Zeile " + (i + 1) + ": " + broken.getMessage(), broken);
            }
        }
        return entries;
    }
}
