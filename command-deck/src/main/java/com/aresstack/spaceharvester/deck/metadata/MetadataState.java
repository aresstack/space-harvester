package com.aresstack.spaceharvester.deck.metadata;

/** Zustand einer Verbindung zu OpenMetadata. */
public enum MetadataState {
    CONNECTING("Verbinde …"),
    CONNECTED("Verbunden"),
    /** Verbunden gewesen, aber die Anmeldung fehlt oder ist abgelaufen: neu anmelden, die Sitzung bleibt. */
    LOGIN_REQUIRED("Anmeldung abgelaufen"),
    DISCONNECTED("Getrennt"),
    /** Verbinden gescheitert; der Grund steht in der Sitzung. */
    FAILED("Fehler");

    private final String label;

    MetadataState(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
