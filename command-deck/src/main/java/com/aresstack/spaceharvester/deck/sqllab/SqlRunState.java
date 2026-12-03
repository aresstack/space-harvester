package com.aresstack.spaceharvester.deck.sqllab;

/** Zustand einer Ausführung. */
public enum SqlRunState {
    /** Angenommen, läuft noch nicht. */
    PENDING("Wartet", false),
    RUNNING("Läuft", false),
    /** Die Abfrage ist fertig, der Server stellt das Ergebnis bereit. */
    FETCHING("Hole Ergebnis", false),
    SUCCESS("Fertig", true),
    FAILED("Fehler", true),
    STOPPED("Abgebrochen", true),
    TIMED_OUT("Zeit abgelaufen", true);

    private final String label;
    private final boolean finished;

    SqlRunState(String label, boolean finished) {
        this.label = label;
        this.finished = finished;
    }

    public String label() {
        return label;
    }

    /** Ob sich der Zustand nicht mehr ändert. */
    public boolean finished() {
        return finished;
    }
}
