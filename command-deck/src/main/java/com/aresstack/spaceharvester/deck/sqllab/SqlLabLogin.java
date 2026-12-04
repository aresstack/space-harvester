package com.aresstack.spaceharvester.deck.sqllab;

import java.util.Objects;

/**
 * Ein Anmeldeverfahren, das der Server-Adapter anbietet. Das Fachmodell kennt nur Kennung und Namen; was das
 * Verfahren tut, weiß allein der Adapter. Das Verbindungsformular zeigt die Auswahl, sobald es mehr als eines gibt.
 *
 * @param id    Kennung, mit der ein {@link SqlLabProfile} das Verfahren nennt
 * @param label Name für die Auswahl
 */
public record SqlLabLogin(String id, String label) {

    public SqlLabLogin {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(label, "label");
    }
}
