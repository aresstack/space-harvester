package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.superset.client.ApiException;
import com.aresstack.spaceharvester.superset.client.api.SecurityApi;
import com.aresstack.spaceharvester.superset.client.model.ApiV1QueryStopPost200Response;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

/**
 * Das CSRF-Token einer Sitzung am Superset-Server ({@code GET /api/v1/security/csrf_token/}), nur im Arbeitsspeicher
 * und in keiner Meldung. Superset verlangt es für schreibende Anfragen und bindet es an das Sitzungs-Cookie. Es wird
 * beim ersten Gebrauch geholt und neu, wenn der Server es ablehnt.
 */
final class CsrfToken {

    private static final String HEADER = "X-CSRFToken";
    private static final String REFERER = "Referer";
    /** Methoden, die nichts ändern: Für sie verlangt Superset kein CSRF-Token (RFC 9110, sichere Methoden). */
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final int NOT_FOUND = 404;

    /** Übersetzt einen gescheiterten Abruf in die Meldung des Verfahrens. */
    @FunctionalInterface
    interface Failure {

        IOException translate(String doing, ApiException failed);
    }

    private final SecurityApi security;
    private final BooleanSupplier renewLogin;
    private final Failure failure;
    /** Wer diese Sperre hält, darf die Anmeldung erneuern; nie umgekehrt. */
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicBoolean refused = new AtomicBoolean();
    private volatile String value;
    /** Der Server kennt den CSRF-Endpunkt nicht (HTTP 404): schreibende Anfragen gehen dann ohne. */
    private volatile boolean unknown;

    /**
     * @param renewLogin erneuert die Anmeldung, wenn der Server beim Abruf eine Anmeldung verlangt (HTTP 401, eine
     *                   Weiterleitung zur Anmeldeseite oder deren HTML statt JSON); {@code true}, wenn das
     *                   gelungen ist. Das ist keine Wiederholung von SQL: Die schreibende Anfrage, für die das
     *                   CSRF-Token geholt wird, ist noch nicht gesendet
     */
    CsrfToken(SecurityApi security, BooleanSupplier renewLogin, Failure failure) {
        this.security = security;
        this.renewLogin = renewLogin;
        this.failure = failure;
    }

    /**
     * Ergänzt eine schreibende Anfrage um das Token und einen {@code Referer} desselben Servers, wie Superset es für
     * Sitzungen verlangt; eine lesende bleibt, wie sie ist.
     *
     * @param referer die Adresse des Servers mit abschließendem Schrägstrich
     */
    void apply(HttpRequest.Builder request, String method, String referer) throws IOException {
        if (SAFE_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            return;
        }
        String known = get();
        if (known != null) {
            request.setHeader(HEADER, known);
            request.setHeader(REFERER, referer);
        }
    }

    /** Das Token; beim ersten Gebrauch geholt. {@code null}, wenn der Server keines kennt. */
    String get() throws IOException {
        String known = value;
        if (known != null || unknown) {
            return known;
        }
        lock.lock();
        try {
            if (value == null && !unknown) {
                fetch(true);
            }
            return value;
        } finally {
            lock.unlock();
        }
    }

    private void fetch(boolean mayRenew) throws IOException {
        try {
            ApiV1QueryStopPost200Response answer = security.apiV1SecurityCsrfTokenGet();
            String fetched = answer == null ? null : answer.getResult();
            if (fetched == null || fetched.isBlank()) {
                throw new SqlLabException(Reason.UNREACHABLE,
                        "CSRF-Token holen: Der Server hat kein Token geliefert; die Anfrage wurde nicht gesendet");
            }
            value = fetched.strip();
        } catch (ApiException failed) {
            if (failed.getCode() == NOT_FOUND) {
                unknown = true;
                return;
            }
            if (mayRenew && SessionFailures.loginRequired(failed) && renewLogin.getAsBoolean()) {
                fetch(false);
                return;
            }
            throw failure.translate("CSRF-Token holen", failed);
        }
    }

    /** Der Server hat das Token abgelehnt; {@link #takeRefused()} meldet das genau einmal. */
    void markRefused() {
        refused.set(true);
    }

    boolean takeRefused() {
        return refused.getAndSet(false);
    }

    /** Holt ein neues Token; {@code true}, wenn der Server eines geliefert hat. */
    boolean renew() {
        lock.lock();
        try {
            value = null;
            fetch(true);
            return value != null;
        } catch (IOException | RuntimeException failed) {
            return false;
        } finally {
            lock.unlock();
        }
    }

    /** Verwirft das Token (neue Sitzung am Server, Trennen). */
    void forget() {
        value = null;
    }

    boolean held() {
        return value != null;
    }
}
