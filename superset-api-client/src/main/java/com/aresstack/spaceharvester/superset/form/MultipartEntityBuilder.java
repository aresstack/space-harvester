package com.aresstack.spaceharvester.superset.form;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Baut einen Rumpf {@code multipart/form-data} (RFC 7578) aus Textfeldern und Dateien. */
public final class MultipartEntityBuilder {

    private static final String LINE_END = "\r\n";
    private static final String DASHES = "--";
    private static final String BOUNDARY_PREFIX = "----space-harvester-";

    private final List<Part> parts = new ArrayList<>();

    private MultipartEntityBuilder() {
    }

    public static MultipartEntityBuilder create() {
        return new MultipartEntityBuilder();
    }

    public MultipartEntityBuilder addTextBody(String name, String text) {
        parts.add(new TextPart(name, text));
        return this;
    }

    public MultipartEntityBuilder addBinaryBody(String name, File file) {
        parts.add(new FilePart(name, file));
        return this;
    }

    public HttpEntity build() {
        return new MultipartEntity(BOUNDARY_PREFIX + UUID.randomUUID(), List.copyOf(parts));
    }

    /** Anführungszeichen und Zeilenenden in Feld- und Dateinamen maskieren (wie Browser, HTML-Standard). */
    static String quoted(String value) {
        return value.replace("\"", "%22").replace("\r", "%0D").replace("\n", "%0A");
    }

    private sealed interface Part permits TextPart, FilePart {

        void writeTo(OutputStream out) throws IOException;
    }

    private record TextPart(String name, String text) implements Part {

        @Override
        public void writeTo(OutputStream out) throws IOException {
            write(out, "Content-Disposition: form-data; name=\"" + quoted(name) + "\"" + LINE_END);
            write(out, "Content-Type: text/plain; charset=UTF-8" + LINE_END + LINE_END);
            write(out, text);
        }
    }

    private record FilePart(String name, File file) implements Part {

        @Override
        public void writeTo(OutputStream out) throws IOException {
            write(out, "Content-Disposition: form-data; name=\"" + quoted(name) + "\"; filename=\""
                    + quoted(file.getName()) + "\"" + LINE_END);
            write(out, "Content-Type: application/octet-stream" + LINE_END + LINE_END);
            Files.copy(file.toPath(), out);
        }
    }

    private record MultipartEntity(String boundary, List<Part> parts) implements HttpEntity {

        @Override
        public ContentType getContentType() {
            return new ContentType("multipart/form-data; boundary=" + boundary);
        }

        @Override
        public void writeTo(OutputStream out) throws IOException {
            for (Part part : parts) {
                write(out, DASHES + boundary + LINE_END);
                part.writeTo(out);
                write(out, LINE_END);
            }
            write(out, DASHES + boundary + DASHES + LINE_END);
        }
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }
}
