package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.sqllab.superset.SupersetAuthentication;
import java.util.Locale;

/**
 * Woran eine Sitzung an einer Antwort von Superset erkennt, dass die Anmeldung fehlt oder das CSRF-Token nicht gilt;
 * dasselbe für jedes Anmeldeverfahren.
 */
final class SessionReplies {

    static final String LOCATION = "location";
    /** Wie die Anmeldeseite von Superset in einer Weiterleitung heißt. */
    static final String LOGIN_MARK = "login";
    private static final String CONTENT_TYPE = "content-type";
    private static final String HTML = "text/html";
    private static final String API_PATH = "/api/";
    private static final String CSRF_MARK = "csrf";
    private static final int OK = 200;
    private static final int FIRST_REDIRECT = 300;
    private static final int FIRST_CLIENT_ERROR = 400;
    private static final int BAD_REQUEST = 400;
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;

    private SessionReplies() {
    }

    /** HTTP 401, eine Weiterleitung zur Anmeldeseite oder eine HTML-Seite statt JSON: Die Anmeldung gilt nicht. */
    static boolean loginRequired(SupersetAuthentication.Reply reply) {
        return reply.status() == UNAUTHORIZED || redirectsToLogin(reply) || loginPageInsteadOfJson(reply);
    }

    /** HTTP 400 oder 403, deren Text CSRF nennt: Das CSRF-Token gilt nicht. HTTP 403 ohne CSRF bleibt ein Fehler. */
    static boolean csrfRefused(SupersetAuthentication.Reply reply) {
        return (reply.status() == BAD_REQUEST || reply.status() == FORBIDDEN)
                && reply.errorBody().toLowerCase(Locale.ROOT).contains(CSRF_MARK);
    }

    private static boolean redirectsToLogin(SupersetAuthentication.Reply reply) {
        return reply.status() >= FIRST_REDIRECT && reply.status() < FIRST_CLIENT_ERROR
                && reply.headers().firstValue(LOCATION)
                .map(target -> target.toLowerCase(Locale.ROOT).contains(LOGIN_MARK)).orElse(false);
    }

    /** HTTP 200 mit einer HTML-Seite auf einem API-Pfad ist keine Antwort der API, sondern die Anmeldeseite. */
    private static boolean loginPageInsteadOfJson(SupersetAuthentication.Reply reply) {
        String path = reply.uri().getRawPath() == null ? "" : reply.uri().getRawPath();
        return reply.status() == OK && path.contains(API_PATH)
                && reply.headers().firstValue(CONTENT_TYPE)
                .map(type -> type.toLowerCase(Locale.ROOT).startsWith(HTML)).orElse(false);
    }
}
