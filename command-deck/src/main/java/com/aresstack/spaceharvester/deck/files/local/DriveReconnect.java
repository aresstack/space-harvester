package com.aresstack.spaceharvester.deck.files.local;

/**
 * Stellt ein getrenntes Laufwerk wieder her, bevor der Dateibrowser „nicht gefunden“ meldet – etwa ein dauerhaft
 * verbundenes Windows-Netzlaufwerk, das der Explorer als „nicht verbunden“ zeigt. Aufgerufen nur, wenn ein Ordner
 * gelesen werden soll und es ihn nicht gibt, also nur auf Klick.
 */
@FunctionalInterface
public interface DriveReconnect {

    /** Nichts wiederherstellen (andere Betriebssysteme, Tests). */
    DriveReconnect NONE = location -> Outcome.notApplicable();

    /** Versucht, das Laufwerk von {@code location} wiederherzustellen. */
    Outcome reconnect(String location);

    /**
     * Ergebnis: nicht zuständig (kein hinterlegtes Netzlaufwerk), wiederhergestellt oder gescheitert mit einem Grund
     * für Menschen.
     */
    record Outcome(boolean attempted, String problem) {

        public static Outcome notApplicable() {
            return new Outcome(false, null);
        }

        public static Outcome restored() {
            return new Outcome(true, null);
        }

        public static Outcome failed(String problem) {
            return new Outcome(true, problem);
        }

        public boolean isFailed() {
            return attempted && problem != null;
        }
    }
}
