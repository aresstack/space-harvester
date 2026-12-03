package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabLogin;
import java.util.Objects;

/**
 * Ein Anmeldeverfahren, wie es {@link SupersetSqlLabServer} angeboten bekommt: Kennung und Name für die Auswahl im
 * Verbindungsformular, dazu die Strategie, die anmeldet.
 *
 * @param id             Kennung, unter der die Auswahl gemerkt wird; ändert sich nie
 * @param label          Name in der Auswahl
 * @param authentication die Strategie
 */
public record SupersetLogin(String id, String label, SupersetAuthentication authentication) {

    /** Kennung von {@link #none()}. */
    public static final String NONE = "none";

    public SupersetLogin {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(authentication, "authentication");
    }

    /** Ohne Anmeldung ({@link SupersetAuthentication#none()}). */
    public static SupersetLogin none() {
        return new SupersetLogin(NONE, "Ohne Anmeldung", SupersetAuthentication.none());
    }

    SqlLabLogin name() {
        return new SqlLabLogin(id, label);
    }
}
