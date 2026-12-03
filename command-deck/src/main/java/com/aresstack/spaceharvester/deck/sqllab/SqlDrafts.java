package com.aresstack.spaceharvester.deck.sqllab;

import java.util.Optional;

/**
 * Port der SQL-Entwürfe: lesen, anlegen und ändern, was im Editor steht. Die Oberfläche setzt ihn um. Er kann nichts
 * ausführen; eine Änderung am Entwurf löst nie eine Ausführung aus. Aufrufe dürfen aus jedem Thread kommen.
 */
public interface SqlDrafts {

    /** Der Entwurf, den der Editor gerade zeigt. */
    Optional<SqlDraft> current();

    /**
     * Ersetzt den Text des gezeigten Entwurfs (im Editor rückgängig zu machen). Ohne Entwurf entsteht einer.
     *
     * @throws IllegalStateException wenn gerade kein Editor da ist (keine Verbindung gezeigt)
     */
    SqlDraft write(String sql);

    /**
     * Legt einen neuen Entwurf an und zeigt ihn; der bisherige bleibt in seinem Reiter.
     *
     * @throws IllegalStateException wenn gerade kein Editor da ist
     */
    SqlDraft create(String title, String sql);
}
