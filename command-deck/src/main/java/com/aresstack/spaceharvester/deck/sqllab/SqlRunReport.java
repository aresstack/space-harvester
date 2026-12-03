package com.aresstack.spaceharvester.deck.sqllab;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Was aus einer Ausführung geworden ist, die der Nutzer gestartet hat.
 *
 * @param run     die Ausführung
 * @param state   Endzustand
 * @param result  das Ergebnis bei {@link SqlRunState#SUCCESS}, sonst {@code null}
 * @param error   der Grund, wenn sie nicht gelang, sonst {@code null}
 * @param started wann sie begann
 * @param took    wie lange sie dauerte
 */
public record SqlRunReport(SqlRun run, SqlRunState state, SqlResult result, String error, Instant started,
                           Duration took) {

    public SqlRunReport {
        Objects.requireNonNull(run, "run");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(started, "started");
        Objects.requireNonNull(took, "took");
    }

    public Optional<SqlResult> resultIfAny() {
        return Optional.ofNullable(result);
    }
}
