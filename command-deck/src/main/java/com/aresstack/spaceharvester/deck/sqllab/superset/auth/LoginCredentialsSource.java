package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.access.ServerCredentials;
import java.io.IOException;
import java.net.URI;

/**
 * Port: woher Benutzer und Kennwort für die Anmeldung an einem Superset-Server kommen. Die Anmeldung
 * ({@link KeycloakSessionAuthentication}) kennt nur diesen Port; die App liefert die Zugangsdaten aus dem
 * Passwortspeicher.
 *
 * <p>Alle Aufrufe können blockieren und laufen nie auf dem EDT.
 */
public interface LoginCredentialsSource {

    /**
     * Die Quelle für genau eine Verbindung, einmal beim Verbinden gefragt. Eine Quelle, bei der der Nutzer wählt,
     * welcher Zugang gilt, hält hier seine Wahl fest: Die Verbindung liest danach immer denselben Zugang, auch wenn
     * inzwischen für eine andere Verbindung ein anderer gewählt wurde. Alle weiteren Aufrufe der Verbindung gehen an
     * das Ergebnis.
     *
     * @throws IOException mit einem lesbaren Grund, wenn für diesen Server nichts gewählt ist
     */
    default LoginCredentialsSource forConnection(URI server) throws IOException {
        return this;
    }

    /**
     * Liest Benutzer und Kennwort für diesen Server, jedes Mal frisch. Der Aufrufer schließt das Ergebnis.
     *
     * @param server Basisadresse des Servers, an dem angemeldet wird; eine Quelle gibt Zugangsdaten nur für den
     *               Server heraus, für den sie hinterlegt sind
     * @throws IOException mit einem lesbaren Grund, wenn es keine gibt; nie mit dem Kennwort
     */
    ServerCredentials credentials(URI server) throws IOException;

    /**
     * Ob die Zugangsdaten ohne Zutun des Nutzers erneut gesendet werden dürfen (abgelaufene Sitzung). Nein, solange
     * ihre letzte Anmeldung irgendwo abgelehnt wurde: Schutz vor der Kontosperre.
     */
    default boolean mayRenew(URI server) {
        return true;
    }

    /** Der Anmeldedienst hat Benutzer und Kennwort angenommen, und der Server hat die Sitzung angelegt. */
    default void accepted(URI server) {
    }

    /**
     * Der Anmeldedienst hat Benutzer oder Kennwort abgelehnt.
     *
     * @param reason Grund für den Nutzer, ohne das Kennwort
     */
    default void rejected(URI server, String reason) {
    }
}
