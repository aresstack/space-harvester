package com.aresstack.spaceharvester.deck.sqllab;

import java.util.Objects;

/**
 * Zwischenstand einer laufenden Ausführung.
 *
 * @param state   Zustand
 * @param percent Fortschritt in Prozent, wie der Server ihn meldet (0 ohne Angabe)
 */
public record SqlProgress(SqlRunState state, int percent) {

    private static final int FULL = 100;

    public SqlProgress {
        Objects.requireNonNull(state, "state");
        percent = Math.max(0, Math.min(FULL, percent));
    }
}
