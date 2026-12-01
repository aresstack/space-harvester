package com.aresstack.spaceharvester.application.enrichment;

import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Gemeinsamer Backoff eines KI-Dienstes für alle wartenden Berechnungen (Angelo 01.12.2026: nicht je Seite). Scheitert
 * eine Berechnung am Dienst, warten alle anderen derselben Art, statt jede für sich mit eigener Pause anzufragen. Nach
 * der Pause fragt genau eine Berechnung an (Probe); antwortet der Dienst, laufen alle weiter, scheitert sie, verdoppelt
 * sich die gemeinsame Pause bis zum Höchstwert (Angelo 30.11.2026: KI-Fehler unbegrenzt, exponentiell wiederholen).
 */
final class ServiceBackoff {

    /** Ergebnis von {@link #enter}: sofort anfragen ({@code pause} null) oder so lange warten und erneut fragen. */
    record Entry(Duration pause, long generation, boolean probe) {

        boolean allowed() {
            return pause == null;
        }
    }

    private final LongSupplier nanos;
    private int failures;
    private long openAt;
    private boolean probing;
    /** Zählt jeden gemeldeten Fehlschlag; ein Fehlschlag einer älteren Anfrage zählt nicht erneut. */
    private long generation;

    ServiceBackoff() {
        this(System::nanoTime);
    }

    ServiceBackoff(LongSupplier nanos) {
        this.nanos = Objects.requireNonNull(nanos, "nanos");
    }

    /**
     * Ob eine Berechnung jetzt anfragen darf.
     *
     * @param step so lange wartet eine Berechnung höchstens, solange eine Probe läuft
     */
    synchronized Entry enter(Duration step) {
        if (failures == 0) {
            return new Entry(null, generation, false);
        }
        long left = openAt - nanos.getAsLong();
        if (left > 0) {
            return new Entry(Duration.ofNanos(left), generation, false);
        }
        if (probing) {
            return new Entry(step, generation, false);
        }
        probing = true;
        return new Entry(null, generation, true);
    }

    /**
     * Der Dienst hat geantwortet: alle Wartenden fragen sofort an. Eine verspätete Antwort aus der Zeit vor dem
     * letzten Fehlschlag öffnet das Tor nicht (Copilot #1924); nur die Probe oder eine Anfrage des jetzigen Stands.
     */
    synchronized void answered(Entry entry) {
        if (!entry.probe() && entry.generation() != generation) {
            return;
        }
        failures = 0;
        probing = false;
        generation++;
    }

    /**
     * Der Dienst ist ausgefallen.
     *
     * @return die gemeinsame Pause bis zur nächsten Probe und die Zahl der gezählten Fehlversuche
     */
    synchronized Failure failed(Entry entry, Duration first, Duration max) {
        if (entry.probe()) {
            probing = false;
        }
        if (entry.generation() == generation) {
            failures++;
            generation++;
            openAt = nanos.getAsLong() + Enrichments.retryDelay(failures, first, max).toNanos();
        }
        return new Failure(failures, Duration.ofNanos(Math.max(0, openAt - nanos.getAsLong())));
    }

    /** Die Anfrage kam ohne Antwort und ohne Dienstfehler zurück (etwa unbrauchbare Antwort): eine Probe ist frei. */
    synchronized void released(Entry entry) {
        if (entry.probe()) {
            probing = false;
        }
    }

    /** Gemeinsamer Stand nach einem Fehlschlag. */
    record Failure(int tries, Duration delay) {
    }
}
