package com.aresstack.spaceharvester.deck.sqllab;

/** Eine Tabelle oder Sicht eines Schemas. */
public record SqlTable(String name, Kind kind) {

    /** Art des Objekts. */
    public enum Kind {
        TABLE("Tabelle"),
        VIEW("Sicht"),
        MATERIALIZED_VIEW("Materialisierte Sicht");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }
}
