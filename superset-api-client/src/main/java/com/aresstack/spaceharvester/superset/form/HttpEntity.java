package com.aresstack.spaceharvester.superset.form;

import java.io.IOException;
import java.io.OutputStream;

/** Rumpf einer Formularanfrage: Inhaltstyp und Bytes. */
public interface HttpEntity {

    ContentType getContentType();

    void writeTo(OutputStream out) throws IOException;

    /** Wert der Kopfzeile {@code Content-Type}. */
    record ContentType(String value) {

        public String getValue() {
            return value;
        }
    }
}
