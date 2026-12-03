package com.aresstack.spaceharvester.deck.metadata;

import java.io.IOException;
import java.util.Objects;

/** Ein Lesevorgang bei OpenMetadata ist gescheitert; {@link #reason()} sagt, woran, die Meldung ist für Menschen. */
public final class MetadataException extends IOException {

    /** Woran es lag. */
    public enum Reason {
        /** Der Server verlangt eine Anmeldung, oder sie ist abgelaufen. */
        LOGIN_REQUIRED,
        /** Angemeldet, aber ohne Recht für diesen Vorgang. */
        DENIED,
        /** Das Objekt gibt es nicht (mehr). */
        NOT_FOUND,
        /** Der Server hat die Anfrage abgelehnt. */
        REJECTED,
        /** Fehler im Server. */
        SERVER,
        /** Der Server ist nicht erreichbar, oder die Antwort war nicht lesbar. */
        UNREACHABLE,
        /** Die Anfrage hat das Programm nicht verlassen: Der Bereich ändert keine Metadaten. */
        NOT_ALLOWED
    }

    private final Reason reason;

    public MetadataException(Reason reason, String message) {
        this(reason, message, null);
    }

    public MetadataException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }
}
