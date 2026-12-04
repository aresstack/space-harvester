package com.aresstack.spaceharvester.deck.sqllab;

import java.io.IOException;
import java.util.function.Consumer;

/**
 * Port zum Ausführen von SQL. Getrennt vom {@link SqlCatalog}: Nur {@link SqlLabSession#run} ruft ihn auf, und nur
 * nach einer ausdrücklichen Nutzeraktion. Die Werkzeuge des KI-Assistenten bekommen ihn nie.
 */
public interface SqlExecutor {

    /**
     * Führt die Abfrage aus und liefert ihr Ergebnis, gleich ob der Server sofort antwortet oder im Hintergrund
     * arbeitet und das Ergebnis nachliefert. Blockiert bis zum Ende, also nie auf dem EDT.
     *
     * @param watch erfährt die Zwischenstände, im Thread der Ausführung
     * @throws SqlLabException mit dem Grund, wenn die Abfrage scheitert, abgebrochen wird oder die Zeit abläuft
     */
    SqlResult execute(SqlRun run, Consumer<SqlProgress> watch) throws IOException;

    /**
     * Bricht eine laufende Ausführung beim Server ab; {@link #execute} endet danach mit
     * {@link SqlLabException.Reason#STOPPED} oder dem Fehler, den der Server dafür meldet. Aus einem anderen Thread.
     */
    void stop(SqlRun run) throws IOException;
}
