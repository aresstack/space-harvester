package com.aresstack.spaceharvester.deck.sqllab;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * Port zum Server, der SQL Lab anbietet (Apache Superset). Der Adapter ({@code ...sqllab.superset}) spricht dessen
 * REST-API; das Fachmodell kennt davon nichts.
 */
public interface SqlLabServer {

    /** Die Anmeldeverfahren, die der Adapter anbietet; das erste ist die Vorgabe. Nie leer. */
    List<SqlLabLogin> logins();

    /**
     * Öffnet eine Verbindung und meldet dabei mit dem Verfahren an, das das Profil nennt. Blockiert, bis die
     * Anmeldung steht, also nie auf dem EDT. Wird der Thread unterbrochen, bricht das Verbinden ab.
     *
     * @param step nimmt kurze Hinweise, was gerade geschieht (etwa ein Schritt der Anmeldung)
     * @throws SqlLabException wenn der Server nicht erreichbar ist oder die Anmeldung scheitert
     */
    SqlLabConnection connect(SqlLabProfile profile, Consumer<String> step) throws IOException;
}
