package com.aresstack.spaceharvester.superset.form;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.List;
import java.util.StringJoiner;

/** Formularfelder als {@code application/x-www-form-urlencoded}. */
public final class UrlEncodedFormEntity implements HttpEntity {

    private static final String MEDIA_TYPE = "application/x-www-form-urlencoded";

    private final byte[] body;
    private final ContentType contentType;

    public UrlEncodedFormEntity(List<? extends NameValuePair> fields, Charset charset) {
        StringJoiner joined = new StringJoiner("&");
        for (NameValuePair field : fields) {
            String value = field.getValue() == null ? "" : field.getValue();
            joined.add(URLEncoder.encode(field.getName(), charset) + '=' + URLEncoder.encode(value, charset));
        }
        this.body = joined.toString().getBytes(charset);
        this.contentType = new ContentType(MEDIA_TYPE + "; charset=" + charset.name());
    }

    @Override
    public ContentType getContentType() {
        return contentType;
    }

    @Override
    public void writeTo(OutputStream out) throws IOException {
        out.write(body);
    }
}
