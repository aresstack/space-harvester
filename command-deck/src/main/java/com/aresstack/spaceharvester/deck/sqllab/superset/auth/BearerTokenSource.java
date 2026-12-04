package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import java.io.IOException;
import java.net.URI;

/**
 * Port: woher das Bearer-Token für einen Superset-Server kommt. Die Anmeldung
 * ({@link BearerTokenAuthentication}) kennt nur diesen Port; wie das Token beschafft wird, ist austauschbar. Die App
 * liefert heute den persönlichen API-Schlüssel aus dem Passwortspeicher; ein Verfahren, das ein Token erst holt
 * (Anmeldung an der Superset-API, OpenID Connect), implementiert denselben Port.
 *
 * <p>Alle Aufrufe können blockieren und laufen nie auf dem EDT.
 */
public interface BearerTokenSource {

    /**
     * Die Quelle für genau eine Verbindung, einmal beim Verbinden gefragt. Eine Quelle, bei der der Nutzer wählt,
     * welcher Zugang gilt, hält hier seine Wahl fest: Die Verbindung liest danach immer denselben Zugang, auch wenn
     * inzwischen für eine andere Verbindung ein anderer gewählt wurde. Alle weiteren Aufrufe der Verbindung gehen an
     * das Ergebnis.
     *
     * @throws IOException mit einem lesbaren Grund, wenn für diesen Server nichts gewählt ist
     */
    default BearerTokenSource forConnection(URI server) throws IOException {
        return this;
    }

    /**
     * Liest das Token für diesen Server, jedes Mal frisch (ein inzwischen ersetzter Schlüssel gilt sofort). Der
     * Aufrufer schließt das Ergebnis.
     *
     * @param server Basisadresse des Servers, an den das Token gehen soll; eine Quelle gibt ein Token nur für den
     *               Server heraus, für den es hinterlegt ist
     * @throws IOException mit einem lesbaren Grund, wenn es kein Token gibt (nichts hinterlegt, Passwortspeicher
     *                     nicht erreichbar, hinterlegt für einen anderen Server); nie mit dem Wert
     */
    BearerSecret token(URI server) throws IOException;

    /** Der Server hat das Token angenommen. */
    default void accepted(URI server) {
    }

    /**
     * Der Server hat das Token abgelehnt (widerrufen, abgelaufen, falscher Eintrag).
     *
     * @param reason Grund für den Nutzer, ohne den Wert
     */
    default void rejected(URI server, String reason) {
    }
}
