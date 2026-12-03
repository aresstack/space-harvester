package com.aresstack.spaceharvester.superset.form;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class UrlEncodedFormEntityTest {

    @Test
    void encodesFieldsAndNamesTheCharset() throws IOException {
        UrlEncodedFormEntity entity = new UrlEncodedFormEntity(List.of(
                new BasicNameValuePair("name", "Größe & Maß"),
                new BasicNameValuePair("leer", null)), StandardCharsets.UTF_8);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        entity.writeTo(body);

        assertThat(body.toString(StandardCharsets.UTF_8)).isEqualTo("name=Gr%C3%B6%C3%9Fe+%26+Ma%C3%9F&leer=");
        assertThat(entity.getContentType().getValue()).isEqualTo("application/x-www-form-urlencoded; charset=UTF-8");
    }
}
