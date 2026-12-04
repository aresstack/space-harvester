package com.aresstack.spaceharvester.deck.sqllab.superset;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Erweiterungspunkt für die Anmeldung am Superset-Server (Strategie). Fachmodell, Oberfläche und Chat kennen kein
 * Verfahren; welche es gibt, legt allein fest, wer {@link SupersetSqlLabServer} baut. Die Schnittstelle trägt die
 * Verfahren, die Superset kennt:
 *
 * <ul>
 * <li>JWT/Bearer: {@link #open} holt das Token, {@link Session#apply} setzt {@code Authorization},
 *     {@link Session#renew} erneuert es.</li>
 * <li>Cookie-Sitzung: {@link #configure} setzt den {@code CookieHandler}, {@link #open} meldet an.</li>
 * <li>CSRF-Token: {@link Session#apply} ergänzt es bei schreibenden Anfragen (die Methode steht dabei),
 *     {@link Session#judge} erkennt ein abgelehntes Token.</li>
 * <li>SSO, auch über ein Browserfenster: {@link #open} blockiert, bis der Nutzer angemeldet ist, und übernimmt die
 *     Sitzung in den {@code CookieHandler}.</li>
 * </ul>
 *
 * <p>Der HTTP-Client, den {@link #open} bekommt, ist der ungefilterte der Verbindung (Proxy und TLS-Vertrauen der
 * App). Er bleibt in der Anmeldung; Katalog und Executor senden nur über ihre gefilterten Zugänge
 * ({@link SupersetAccess}) und nur an den Server der Verbindung.
 */
@FunctionalInterface
public interface SupersetAuthentication {

    /** Stellt den HTTP-Client ein, bevor er gebaut wird (etwa einen {@code CookieHandler}). */
    default void configure(HttpClient.Builder client) {
    }

    /**
     * Meldet an und liefert die Sitzung, die jede weitere Anfrage ergänzt. Blockiert, bis die Anmeldung steht; läuft
     * nie auf dem EDT. Bricht der Nutzer das Verbinden ab, wird der Thread unterbrochen: Das Verfahren räumt dann auf
     * (etwa ein Browserfenster) und endet mit einer {@link IOException}.
     *
     * @param client HTTP-Client der Verbindung, für die Anfragen der Anmeldung selbst
     * @param server Basisadresse des Servers
     * @param step   nimmt einen kurzen Hinweis für den Nutzer, was gerade geschieht (etwa „Bitte im Browserfenster
     *               anmelden“); die Oberfläche zeigt ihn, solange verbunden wird
     */
    default Session open(HttpClient client, URI server, Consumer<String> step) throws IOException {
        return open(client, server);
    }

    /** Wie {@link #open(HttpClient, URI, Consumer)}, für Verfahren ohne Hinweise. */
    Session open(HttpClient client, URI server) throws IOException;

    /** Eine Anmeldung, solange die Verbindung besteht. Wird von mehreren Threads zugleich benutzt. */
    @FunctionalInterface
    interface Session extends AutoCloseable {

        /**
         * Ergänzt eine Anfrage, bevor sie gesendet wird. Anfragen gehen nur an den Server der Verbindung; das prüft
         * der Adapter vorher.
         *
         * @param request die Anfrage, um Kopfzeilen zu ergänzen
         * @param method  ihre HTTP-Methode
         * @param uri     ihr Ziel
         */
        void apply(HttpRequest.Builder request, String method, URI uri) throws IOException;

        /**
         * Sieht jede Antwort und sagt, ob sie von einer fehlenden oder abgelaufenen Anmeldung kommt (401,
         * Weiterleitung zur Anmeldeseite, HTML statt JSON, abgelehntes CSRF-Token). Vorgabe: nur HTTP 401.
         */
        default Verdict judge(Reply reply) {
            return reply.status() == Reply.UNAUTHORIZED ? Verdict.LOGIN_REQUIRED : Verdict.ACCEPTED;
        }

        /**
         * {@link #judge} hat {@link Verdict#LOGIN_REQUIRED} gemeldet: Gelegenheit, die Anmeldung ohne den Nutzer zu
         * erneuern (neues Token). Liefert {@code true}, wenn das gelungen ist. Eine lesende Anfrage (GET) geht dann
         * genau einmal neu hinaus; eine schreibende, also auch das Ausführen von SQL, wiederholt der Adapter nie von
         * selbst.
         */
        default boolean renew() throws IOException {
            return false;
        }

        /**
         * Die Basisadresse der Anwendung, unter der ihre REST-API liegt. Vorgabe: die eingetippte. Ein Verfahren,
         * das sie bei der Anmeldung vom Server selbst erfährt, nennt diese (etwa wenn die Adresse einer Seite
         * eingetippt wurde, {@code …/sqllab/}, statt der Adresse der Anwendung).
         *
         * @param typed die Basisadresse aus dem Profil
         */
        default URI server(URI typed) {
            return typed;
        }

        /** Meldet ab, soweit das Verfahren das kennt. */
        @Override
        default void close() {
        }
    }

    /**
     * Was die Sitzung von einer Antwort sieht.
     *
     * @param method    Methode der Anfrage
     * @param uri       Ziel der Anfrage
     * @param status    HTTP-Status der Antwort
     * @param headers   Kopfzeilen der Antwort ({@code Content-Type}, {@code Location})
     * @param errorBody Text der Antwort, wenn sie kein Erfolg ist (Status ab 300), sonst leer
     */
    record Reply(String method, URI uri, int status, HttpHeaders headers, String errorBody) {

        static final int UNAUTHORIZED = 401;

        public Reply {
            Objects.requireNonNull(method, "method");
            Objects.requireNonNull(uri, "uri");
            Objects.requireNonNull(headers, "headers");
            Objects.requireNonNull(errorBody, "errorBody");
        }
    }

    /** Urteil der Sitzung über eine Antwort. */
    enum Verdict {
        /** Die Antwort gilt; Fehler darin sind Fehler des Vorgangs. */
        ACCEPTED,
        /** Die Anmeldung fehlt oder ist abgelaufen. */
        LOGIN_REQUIRED
    }

    /** Ohne Anmeldung: für Server, die keine verlangen, und für nachgestellte Server in Tests. */
    static SupersetAuthentication none() {
        return (client, server) -> (request, method, uri) -> { };
    }
}
