package com.aresstack.spaceharvester.superset.form;

import java.util.Objects;

/** Ein Formularfeld mit festem Namen und Wert. */
public final class BasicNameValuePair implements NameValuePair {

    private final String name;
    private final String value;

    public BasicNameValuePair(String name, String value) {
        this.name = Objects.requireNonNull(name, "name");
        this.value = value;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getValue() {
        return value;
    }
}
