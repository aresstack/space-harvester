package com.aresstack.spaceharvester.deck.sqllab;

import java.io.IOException;
import java.util.Objects;

/** Ein Vorgang in SQL Lab ist gescheitert; {@link #reason()} sagt, woran, die Meldung ist für Menschen. */
public final class SqlLabException extends IOException {

    /** Woran es lag. */
    public enum Reason {
        /** Der Server verlangt eine Anmeldung, oder sie ist abgelaufen. */
        LOGIN_REQUIRED,
        /** Angemeldet, aber ohne Recht für diesen Vorgang. */
        DENIED,
        /** Datenbank, Schema, Tabelle oder Dataset gibt es nicht (mehr). */
        NOT_FOUND,
        /** Der Server hat die Anfrage abgelehnt, etwa wegen eines Fehlers im SQL. */
        REJECTED,
        /** Die Abfrage wurde abgebrochen. */
        STOPPED,
        /** Die Abfrage lief länger, als der Server erlaubt. */
        TIMED_OUT,
        /** Fehler im Server. */
        SERVER,
        /** Der Server ist nicht erreichbar, oder die Antwort war nicht lesbar. */
        UNREACHABLE,
        /** Die Anfrage hat das Programm nicht verlassen: Dieser Zugang darf sie nicht senden. */
        NOT_ALLOWED,
        /**
         * Die Anmeldung war abgelaufen und ist erneuert, aber die Anfrage wurde nicht von selbst wiederholt (SQL
         * führt nur der Nutzer aus): noch einmal auslösen.
         */
        NOT_REPEATED
    }

    private final Reason reason;

    public SqlLabException(Reason reason, String message) {
        this(reason, message, null);
    }

    public SqlLabException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }
}
