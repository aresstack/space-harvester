package com.aresstack.spaceharvester.application.enrichment.embedding;

import com.aresstack.spaceharvester.application.enrichment.ProcessingNotAllowedException;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Die Freigabe der Seite, die der aufrufende Thread gerade rechnet, geprüft unmittelbar bevor eine Anfrage an den
 * Embedding-Dienst hinausgeht (ADR 0015). Ein Prozessor prüft die Freigabe am Anfang seiner Berechnung; seine Anfragen
 * können danach noch auf einen freien Platz warten ({@code EmbeddingPool}, {@code ai.parallel}) oder darauf, dass der
 * Dienst seine Form kennt. Wird die Freigabe in dieser Zeit entzogen, geht keine dieser Anfragen mehr hinaus: Wer
 * vorher eingereiht war, schickt danach nichts mehr an den Dienst.
 *
 * <p>Nur im Thread der Berechnung gültig; ohne {@link #during} gilt keine Bedingung (etwa für Suchanfragen).
 */
public final class ServiceRelease {

    private static final ThreadLocal<BooleanSupplier> CURRENT = new ThreadLocal<>();

    private ServiceRelease() {
    }

    /** Rechnet {@code work}; jede Anfrage an den Dienst darin geht nur hinaus, solange {@code released} gilt. */
    public static <T> T during(BooleanSupplier released, Supplier<T> work) {
        Objects.requireNonNull(released, "released");
        BooleanSupplier previous = CURRENT.get();
        CURRENT.set(released);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /**
     * Unmittelbar vor einer Anfrage an den Dienst.
     *
     * @throws ProcessingNotAllowedException wenn die Freigabe der gerechneten Seite inzwischen entzogen ist
     */
    public static void check() {
        BooleanSupplier released = CURRENT.get();
        if (released != null && !released.getAsBoolean()) {
            throw new ProcessingNotAllowedException("Freigabe für den KI-Dienst während der Berechnung entzogen");
        }
    }
}
