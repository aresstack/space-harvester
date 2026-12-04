package com.aresstack.spaceharvester.deck.betaview;

import java.util.List;

/**
 * Die Auswahlmaske eines Favoriten, wie der Server sie zeigt ({@code select.action}): ihre sichtbaren Felder mit
 * Beschriftung, Vorgabe und Auswahlwerten. Gelesen, nicht im Programm hinterlegt, weil Felder und Werte je
 * Installation und Favorit abweichen können (ADR 0054).
 */
public record SelectionMask(String favoriteId, List<Field> fields) {

    public SelectionMask {
        fields = List.copyOf(fields);
    }

    /**
     * Ein Feld der Maske.
     *
     * @param name    Name im Formular, etwa {@code EXTENSION}
     * @param label   Beschriftung auf der Seite, leer ohne
     * @param type    {@code text}, {@code select}, {@code radio}, {@code checkbox} …
     * @param value   Vorgabe
     * @param options Auswahlwerte (Auswahlliste, Optionsfelder), leer bei freien Feldern
     */
    public record Field(String name, String label, String type, String value, List<Option> options) {
        public Field {
            options = List.copyOf(options);
        }
    }

    /** Ein Auswahlwert: was gesendet wird, und was die Seite dazu zeigt. */
    public record Option(String value, String label) {
    }
}
