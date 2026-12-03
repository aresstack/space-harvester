package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import com.aresstack.spaceharvester.deck.metadata.MetadataLogin;
import java.util.Objects;

/**
 * Ein Anmeldeverfahren, wie die App es dem Adapter übergibt: Kennung und Name fürs Formular und das Verfahren selbst.
 *
 * @param id             Kennung im {@link com.aresstack.spaceharvester.deck.metadata.MetadataProfile}
 * @param label          Name für die Auswahl im Formular
 * @param authentication was beim Verbinden und bei jeder Anfrage geschieht
 */
public record OpenMetadataLogin(String id, String label, OpenMetadataAuthentication authentication) {

    /** Kennung von {@link #none()}. */
    public static final String NONE = "none";

    public OpenMetadataLogin {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(authentication, "authentication");
    }

    /** Ohne Anmeldung. */
    public static OpenMetadataLogin none() {
        return new OpenMetadataLogin(NONE, "Ohne Anmeldung", OpenMetadataAuthentication.NONE);
    }

    MetadataLogin port() {
        return new MetadataLogin(id, label);
    }
}
