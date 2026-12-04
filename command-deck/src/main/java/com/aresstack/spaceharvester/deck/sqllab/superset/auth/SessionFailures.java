package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.http.HttpTargets;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.superset.client.ApiException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.security.cert.CertificateException;
import java.util.Locale;
import java.util.function.Function;
import javax.net.ssl.SSLException;
import tools.jackson.core.JacksonException;

/**
 * Übersetzt einen gescheiterten eigenen Aufruf einer Anmeldung (Verbindungstest, CSRF-Token) in eine Meldung für den
 * Nutzer; nie mit Token, Cookie oder Rumpf. Was eine Ablehnung für das Verfahren heißt, sagt {@link Wording}.
 */
final class SessionFailures {

    private static final int FIRST_REDIRECT = 300;
    private static final int FIRST_CLIENT_ERROR = 400;
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;
    private static final int NOT_FOUND = 404;
    private static final int FIRST_SERVER_ERROR = 500;
    /** Nur zum Auflösen einer Weiterleitung ohne Rechner; steht in keiner Meldung. */
    private static final String RELATIVE_BASE = "https://relative.invalid";

    /**
     * Die Worte eines Verfahrens für eine abgelehnte Anmeldung.
     *
     * @param unauthorized    HTTP 401, etwa „Der Server lehnt das Token ab“
     * @param sentToLogin     Zusatz bei einer Weiterleitung zur Anmeldeseite, etwa „er nimmt das Token nicht an“
     * @param loginPageNoJson eine HTML-Seite statt JSON, etwa „vermutlich eine Anmeldeseite; er nimmt …“
     */
    record Wording(String unauthorized, String sentToLogin, String loginPageNoJson) {
    }

    private SessionFailures() {
    }

    /**
     * @param rejected macht aus dem Grund die Ausnahme „Anmeldung abgelehnt“ des Verfahrens (und meldet sie dort,
     *                 wo das Verfahren es braucht)
     */
    static IOException refused(String doing, ApiException failed, Wording wording,
                               Function<String, SqlLabException> rejected) {
        int status = failed.getCode();
        if (status <= 0) {
            return transport(doing, failed, wording);
        }
        if (status == UNAUTHORIZED) {
            return rejected.apply(doing + ": " + wording.unauthorized() + " (HTTP " + status + ")");
        }
        if (status >= FIRST_REDIRECT && status < FIRST_CLIENT_ERROR) {
            if (sentToLogin(failed)) {
                return rejected.apply(doing + ": Der Server leitet zur Anmeldeseite weiter (HTTP " + status
                        + ", weiter zu " + target(failed) + "); " + wording.sentToLogin());
            }
            // Kein Urteil über die Anmeldung: Die Adresse stimmt nicht (etwa http statt https oder ein Unterpfad fehlt).
            return new SqlLabException(Reason.UNREACHABLE, doing + ": Der Server leitet weiter statt zu antworten "
                    + "(HTTP " + status + "). Stimmt die Adresse des Superset-Servers?", failed);
        }
        if (status == FORBIDDEN) {
            return new SqlLabException(Reason.DENIED, doing + ": Keine Berechtigung (HTTP " + status + ")", failed);
        }
        if (status == NOT_FOUND) {
            return new SqlLabException(Reason.NOT_FOUND, doing + ": Der Server kennt den Endpunkt nicht (HTTP "
                    + status + "). Stimmt die Adresse des Superset-Servers?", failed);
        }
        return new SqlLabException(status >= FIRST_SERVER_ERROR ? Reason.SERVER : Reason.REJECTED,
                doing + ": Der Server antwortet mit HTTP " + status, failed);
    }

    /**
     * Ob der Server mit dieser Antwort auf einen eigenen Aufruf eine Anmeldung verlangt: HTTP 401, eine
     * Weiterleitung zur Anmeldeseite oder deren HTML statt JSON. Dieselben Fälle, die {@link #refused} als
     * abgelehnte Anmeldung meldet.
     */
    static boolean loginRequired(ApiException failed) {
        int status = failed.getCode();
        if (status <= 0) {
            return noJson(failed);
        }
        return status == UNAUTHORIZED
                || status >= FIRST_REDIRECT && status < FIRST_CLIENT_ERROR && sentToLogin(failed);
    }

    private static boolean sentToLogin(ApiException failed) {
        return location(failed).toLowerCase(Locale.ROOT).contains(SessionReplies.LOGIN_MARK);
    }

    private static String location(ApiException failed) {
        return failed.getResponseHeaders() == null ? ""
                : failed.getResponseHeaders().firstValue(SessionReplies.LOCATION).orElse("");
    }

    /**
     * Wohin die Antwort weiterleitet, für eine Meldung: Pfad und nur die Namen der Parameter, bei einer Adresse auf
     * einem genannten Rechner auch dieser; nie Werte von Parametern.
     */
    private static String target(ApiException failed) {
        String location = location(failed).trim();
        try {
            URI uri = URI.create(location.replace(" ", "%20"));
            if (uri.getHost() != null) {
                return HttpTargets.safe(uri);
            }
            String safe = HttpTargets.safe(URI.create(RELATIVE_BASE).resolve(uri));
            return safe.substring(RELATIVE_BASE.length());
        } catch (IllegalArgumentException unreadable) {
            return "einer unlesbaren Adresse";
        }
    }

    /** Der Rumpf war kein JSON; Abbruch, Frist und TLS gehen vor (sie sind kein Urteil über die Anmeldung). */
    private static boolean noJson(ApiException failed) {
        for (Throwable cause = failed.getCause(); cause != null; cause = cause.getCause()) {
            if (known("", cause, failed) != null) {
                return false;
            }
            if (cause instanceof JacksonException) {
                return true;
            }
        }
        return false;
    }

    private static IOException transport(String doing, ApiException failed, Wording wording) {
        for (Throwable cause = failed.getCause(); cause != null; cause = cause.getCause()) {
            SqlLabException known = known(doing, cause, failed);
            if (known != null) {
                return known;
            }
            if (cause instanceof JacksonException) {
                return new SqlLabException(Reason.LOGIN_REQUIRED, doing + ": Der Server hat kein JSON geliefert, "
                        + wording.loginPageNoJson(), failed);
            }
        }
        return unreachable(doing, failed.getCause() == null ? failed : failed.getCause(), failed);
    }

    /** Ein Fehler des Netzes bei einer Anfrage, die nicht über den erzeugten Client ging (der Anmeldeweg). */
    static SqlLabException network(String doing, IOException failed) {
        for (Throwable cause = failed; cause != null; cause = cause.getCause()) {
            SqlLabException known = known(doing, cause, failed);
            if (known != null) {
                return known;
            }
        }
        if (failed instanceof InterruptedIOException) {
            return new SqlLabException(Reason.STOPPED, doing + ": abgebrochen", failed);
        }
        return unreachable(doing, failed, failed);
    }

    /** Abbruch, Frist und TLS; {@code null}, wenn {@code cause} nichts davon ist. */
    private static SqlLabException known(String doing, Throwable cause, Throwable failed) {
        if (cause instanceof InterruptedException) {
            return new SqlLabException(Reason.STOPPED, doing + ": abgebrochen", failed);
        }
        if (cause instanceof HttpTimeoutException) {
            return new SqlLabException(Reason.TIMED_OUT, doing + ": Der Server hat nicht rechtzeitig geantwortet",
                    failed);
        }
        if (cause instanceof SSLException tls) {
            return new SqlLabException(Reason.UNREACHABLE, doing + ": " + (untrusted(tls)
                    ? "Das Zertifikat des Servers wurde nicht als vertrauenswürdig erkannt. Fehlt die "
                    + "Zertifizierungsstelle im TLS-Vertrauen der App?"
                    : "Die verschlüsselte Verbindung kam nicht zustande.") + " (" + tls.getMessage() + ")", failed);
        }
        return null;
    }

    private static SqlLabException unreachable(String doing, Throwable cause, Throwable failed) {
        String detail = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
        return new SqlLabException(Reason.UNREACHABLE, doing + ": Der Server ist nicht erreichbar (" + detail + ")",
                failed);
    }

    /** Ob die Verbindung an der Prüfung des Zertifikats scheiterte (und nicht etwa am Protokoll). */
    private static boolean untrusted(SSLException tls) {
        for (Throwable cause = tls; cause != null; cause = cause.getCause()) {
            if (cause instanceof CertificateException) {
                return true;
            }
        }
        return false;
    }
}
