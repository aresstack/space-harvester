package com.aresstack.spaceharvester.provingground.session;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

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
    /** Folder of the session logs in a test project. */
    public static final String FOLDER = "sitzungen";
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

    /** The session logs in {@code folder}, the newest first (named by their beginning); empty without any. */
    public static List<Path> logs(Path folder) throws IOException {
        if (folder == null || !Files.isDirectory(folder)) {
            return List.of();
        }
        try (java.util.stream.Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> file.getFileName().toString().endsWith(EXTENSION))
                    .sorted(java.util.Comparator.comparing((Path file) -> file.getFileName().toString()).reversed())
                    .toList();
        }
    }

    /** The name of a session: its file name without {@link #EXTENSION}, e.g. {@code 20261201-101500}. */
    public static String name(Path log) {
        String file = log.getFileName().toString();
        return file.endsWith(EXTENSION) ? file.substring(0, file.length() - EXTENSION.length()) : file;
    }

    /**
     * All entries of {@code file} in the order of their time (stable: entries of the same time keep their order in the
     * file); a last line cut off by a crash (also in the middle of a character) is left out, any other bad line fails.
     * A spoken remark is written once it is recognized, after actions that came while it was spoken; by its time it
     * stands where it was said.
     */
    public static List<SessionEntry> read(Path file) throws IOException {
        List<byte[]> lines = new ArrayList<>();
        try (java.io.InputStream in = new java.io.BufferedInputStream(Files.newInputStream(file))) {
            java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();
            for (int b = in.read(); b >= 0; b = in.read()) {
                if (b == '\n') {
                    lines.add(line.toByteArray());
                    line.reset();
                } else {
                    line.write(b);
                }
            }
            if (line.size() > 0) {
                lines.add(line.toByteArray());
            }
        }
        List<SessionEntry> entries = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            try {
                String text = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(lines.get(i))).toString();
                if (text.isBlank()) {
                    continue;
                }
                entries.add(SessionEntry.of(JsonParser.parseString(text).getAsJsonObject()));
            } catch (java.nio.charset.CharacterCodingException | JsonParseException | IllegalStateException
                     | IllegalArgumentException broken) {
                if (i == lines.size() - 1) {
                    break; // written while the app stopped
                }
                throw new IOException(file + ", Zeile " + (i + 1) + ": " + broken.getMessage(), broken);
            }
        }
        entries.sort(java.util.Comparator.comparingLong(SessionEntry::at));
        return entries;
    }
}
