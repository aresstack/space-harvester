package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.function.Consumer;

/**
 * Erweiterungspunkt „Anmeldung bei OpenMetadata“. Ein Verfahren bereitet den HTTP-Client vor ({@link #configure}),
 * meldet sich beim Verbinden an ({@link #open}) und versieht danach jede Anfrage mit seinen Angaben
 * ({@link Credentials#apply}). Zugangsdaten bleiben im Verfahren; der Adapter schreibt sie nirgends hin.
 *
 * <p>Gebaut ist nur {@link #NONE}. Welche Anmeldung ein Server verlangt (die REST-API von OpenMetadata nennt
 * JWT-Bearer-Token; davor kann eine Einmalanmeldung stehen), wird in einem eigenen Auftrag geklärt.
 */
public interface OpenMetadataAuthentication {

    /** Ohne Anmeldung: für Server, die Lesezugriffe ohne Anmeldung erlauben, und für Tests. */
    OpenMetadataAuthentication NONE = (http, server, step) -> request -> { };

    /** Bereitet den HTTP-Client vor (etwa einen Cookie-Speicher setzen). Vorgabe: nichts. */
    default void configure(HttpClient.Builder builder) {
    }

    /**
     * Meldet an. Blockiert, also nie auf dem EDT; ein unterbrochener Thread bricht ab.
     *
     * @param http   der Client, über den auch alle späteren Anfragen gehen
     * @param server Adresse des Servers, wie der Nutzer sie eingibt (ohne {@code /api})
     * @param step   kurze Hinweise, was gerade geschieht, für die Statuszeile
     */
    Credentials open(HttpClient http, URI server, Consumer<String> step) throws IOException;

    /** Was eine Anmeldung jeder Anfrage mitgibt. */
    @FunctionalInterface
    interface Credentials {

        /** Ergänzt eine Anfrage (etwa um {@code Authorization}). */
        void apply(HttpRequest.Builder request);

        /**
         * Erneuert die Anmeldung, nachdem der Server mit HTTP 401 geantwortet hat. Der Adapter wiederholt danach die
         * Anfrage einmal (nur lesende Anfragen gehen hinaus).
         *
         * @return ob erneuert wurde; {@code false} meldet dem Nutzer, dass die Anmeldung fehlt
         */
        default boolean renew() throws IOException {
            return false;
        }
    }
}
