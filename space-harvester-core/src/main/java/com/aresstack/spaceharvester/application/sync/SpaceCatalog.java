package com.aresstack.spaceharvester.application.sync;

import java.time.Instant;
import java.util.Objects;

/**
 * Bestand eines Space im Cache, ohne Quellenzugriff (ADR 0014): wie viele Seiten der Katalog kennt und wie viele davon
 * mit Inhalt vorliegen. Seitenkatalog und Inhalte haben getrennte Lebenszyklen; viele bekannte Seiten ohne Inhalt sind
 * kein Fehler, Inhalte beschafft die Suche.
 *
 * @param sourceId      Quellen-ID
 * @param spaceKey      Space-Key
 * @param state         ob der Katalog den Space erfasst hat
 * @param knownPages    Seiten mit Kopfdaten im Katalog
 * @param cachedPages   davon Seiten mit Inhalt im Cache
 * @param stalePages    Seiten, deren Stand laut letzter Generation veraltet ist
 * @param withheldPages gesperrte Seiten: für das technische Konto nicht sichtbar, nicht in der Suche
 * @param generation    bestätigte Generation oder {@code null}
 * @param confirmedAt   wann sie bestätigt wurde, oder {@code null}
 * @param changesSince  ab wann die nächste Änderungssuche fragt, oder {@code null}
 */
public record SpaceCatalog(String sourceId, String spaceKey, State state, int knownPages, int cachedPages,
                           int stalePages, int withheldPages, Long generation, Instant confirmedAt,
                           Instant changesSince) {

    public enum State {
        /** Der Cache kennt keine Seite des Space. */
        UNKNOWN,
        /** Einzelne Seiten sind bekannt, etwa durch Suche oder Abruf, aber keine Inventur hat den Space erfasst. */
        PARTIAL,
        /** Eine bestätigte Generation führt den Space, meist aus einer Inventur. */
        CATALOGED
    }

    public SpaceCatalog {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(spaceKey, "spaceKey");
        Objects.requireNonNull(state, "state");
    }

    static SpaceCatalog of(String sourceId, String spaceKey, SyncBaseline baseline, int knownPages,
                           int cachedPages) {
        return of(sourceId, spaceKey, baseline == null ? null : new Head(baseline.generation(),
                baseline.confirmedAt(), baseline.stalePageIds().size(), baseline.withheldPageIds().size(),
                baseline.changesSince()), knownPages, cachedPages);
    }

    /**
     * Wie {@link #of(String, String, SyncBaseline, int, int)}, nur aus dem Kopf der bestätigten Generation, ohne ihre
     * Seiten zu lesen.
     *
     * @param head der Kopf oder {@code null}, solange keine Generation bestätigt ist
     */
    public static SpaceCatalog of(String sourceId, String spaceKey, Head head, int knownPages, int cachedPages) {
        State state = head != null ? State.CATALOGED : knownPages > 0 ? State.PARTIAL : State.UNKNOWN;
        return new SpaceCatalog(sourceId, spaceKey, state, knownPages, cachedPages,
                head == null ? 0 : head.stalePages(), head == null ? 0 : head.withheldPages(),
                head == null ? null : head.generation(), head == null ? null : head.confirmedAt(),
                head == null ? null : head.changesSince());
    }

    /**
     * Was der Bestand von der bestätigten Generation braucht; Bedeutung wie in {@link SyncBaseline}, Seiten nur
     * gezählt.
     */
    public record Head(long generation, Instant confirmedAt, int stalePages, int withheldPages,
                       Instant changesSince) {
    }
}
