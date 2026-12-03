package com.aresstack.spaceharvester.superset.form;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MultipartEntityBuilderTest {

    private static final String BOUNDARY_MARK = "boundary=";

    @Test
    void writesTextAndFilePartsBetweenBoundaries(@TempDir Path folder) throws IOException {
        Path file = Files.writeString(folder.resolve("daten.csv"), "a;b\n1;2\n");

        HttpEntity entity = MultipartEntityBuilder.create()
                .addTextBody("type", "csv")
                .addBinaryBody("file", file.toFile())
                .build();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        entity.writeTo(out);

        String contentType = entity.getContentType().getValue();
        assertThat(contentType).startsWith("multipart/form-data; " + BOUNDARY_MARK);
        String boundary = contentType.substring(contentType.indexOf(BOUNDARY_MARK) + BOUNDARY_MARK.length());
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo(
                "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"type\"\r\n"
                        + "Content-Type: text/plain; charset=UTF-8\r\n\r\n"
                        + "csv\r\n"
                        + "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"file\"; filename=\"daten.csv\"\r\n"
                        + "Content-Type: application/octet-stream\r\n\r\n"
                        + "a;b\n1;2\n\r\n"
                        + "--" + boundary + "--\r\n");
    }

    @Test
    void everyBodyGetsItsOwnBoundary() {
        String first = MultipartEntityBuilder.create().build().getContentType().getValue();
        String second = MultipartEntityBuilder.create().build().getContentType().getValue();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void masksQuotesAndLineBreaksInNames() {
        assertThat(MultipartEntityBuilder.quoted("a\"b\r\nc")).isEqualTo("a%22b%0D%0Ac");
    }
}
