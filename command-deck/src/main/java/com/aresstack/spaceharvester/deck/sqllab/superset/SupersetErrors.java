package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.superset.client.ApiException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Übersetzt die Fehler des erzeugten Clients in {@link SqlLabException}: Grund aus dem HTTP-Status, Meldung aus der
 * Antwort des Servers, soweit er eine nennt.
 */
final class SupersetErrors {

    private static final int REDIRECT_CLASS = 3;
    private static final int CLIENT_ERROR_CLASS = 4;
    private static final int STATUS_CLASS_DIVISOR = 100;
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;
    private static final int NOT_FOUND = 404;
    private static final int REQUEST_TIMED_OUT = 408;
    /** So nennt Superset in {@code error_type} eine abgelaufene Abfrage. */
    private static final String TIMEOUT_MARK = "TIMEOUT";
    private static final String LOGIN_MARK = "login";
    private static final ObjectMapper JSON = new ObjectMapper();

    private SupersetErrors() {
    }

    /**
     * @param doing was gerade versucht wurde, für den Anfang der Meldung (etwa „Tabellen lesen“)
     */
    static SqlLabException translate(String doing, ApiException error) {
        // Eine Anfrage, die der Zugang nicht senden darf, bleibt, was sie ist.
        for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof SqlLabException own) {
                return own;
            }
        }
        int status = error.getCode();
        if (status <= 0) {
            return transport(doing, error);
        }
        Answer answer = Answer.read(error.getResponseBody());
        Reason reason = reason(status, answer, error);
        String detail = answer.message().isEmpty() ? "HTTP " + status : answer.message();
        return new SqlLabException(reason, doing + ": " + switch (reason) {
            case LOGIN_REQUIRED -> "Der Server verlangt eine Anmeldung (" + detail + ")";
            case DENIED -> "Keine Berechtigung (" + detail + ")";
            case NOT_FOUND -> "Nicht gefunden (" + detail + ")";
            default -> detail;
        }, error);
    }

    private static Reason reason(int status, Answer answer, ApiException error) {
        if (status == UNAUTHORIZED) {
            return Reason.LOGIN_REQUIRED;
        }
        if (status == FORBIDDEN) {
            return Reason.DENIED;
        }
        if (status == NOT_FOUND) {
            return Reason.NOT_FOUND;
        }
        if (status == REQUEST_TIMED_OUT || answer.types().stream().anyMatch(type -> type.contains(TIMEOUT_MARK))) {
            return Reason.TIMED_OUT;
        }
        if (status / STATUS_CLASS_DIVISOR == REDIRECT_CLASS) {
            // Superset leitet nicht angemeldete Aufrufe zur Anmeldeseite um.
            String target = error.getResponseHeaders() == null ? ""
                    : error.getResponseHeaders().firstValue("Location").orElse("");
            return target.toLowerCase(Locale.ROOT).contains(LOGIN_MARK) ? Reason.LOGIN_REQUIRED : Reason.UNREACHABLE;
        }
        return status / STATUS_CLASS_DIVISOR == CLIENT_ERROR_CLASS ? Reason.REJECTED : Reason.SERVER;
    }

    private static SqlLabException transport(String doing, ApiException error) {
        Throwable cause = error.getCause() == null ? error : error.getCause();
        if (cause instanceof HttpTimeoutException) {
            return new SqlLabException(Reason.TIMED_OUT, doing + ": Der Server hat nicht rechtzeitig geantwortet",
                    error);
        }
        if (cause instanceof InterruptedException) {
            return new SqlLabException(Reason.STOPPED, doing + ": abgebrochen", error);
        }
        if (cause instanceof JacksonException) {
            return new SqlLabException(Reason.UNREACHABLE, doing + ": Die Antwort des Servers war nicht lesbar ("
                    + firstLine(cause.getMessage()) + ")", error);
        }
        String message = cause.getMessage() == null || cause.getMessage().isBlank()
                ? cause.getClass().getSimpleName() : cause.getMessage();
        return new SqlLabException(Reason.UNREACHABLE, doing + ": Server nicht erreichbar (" + message + ")", error);
    }

    private static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        int end = text.indexOf('\n');
        return end < 0 ? text : text.substring(0, end);
    }

    /**
     * Was der Server zu einem Fehler sagt. Superset kennt mehrere Formen: {@code errors[].message} mit
     * {@code error_type}, {@code message} als Text oder als Felder mit Meldungen, {@code msg} (Token fehlt).
     */
    private record Answer(String message, List<String> types) {

        private static final Answer NONE = new Answer("", List.of());

        static Answer read(String body) {
            if (body == null || body.isBlank()) {
                return NONE;
            }
            JsonNode root;
            try {
                root = JSON.readTree(body);
            } catch (JacksonException notJson) {
                return NONE;
            }
            List<String> messages = new ArrayList<>();
            List<String> types = new ArrayList<>();
            for (JsonNode entry : root.path("errors")) {
                add(messages, entry.path("message"));
                add(types, entry.path("error_type"));
            }
            if (messages.isEmpty()) {
                add(messages, root.path("message"));
            }
            if (messages.isEmpty()) {
                add(messages, root.path("msg"));
            }
            return new Answer(String.join("; ", messages), types);
        }

        /** Text direkt; Felder mit Meldungen als „feld: meldung“. */
        private static void add(List<String> into, JsonNode node) {
            if (node.isString()) {
                if (!node.asString().isBlank()) {
                    into.add(node.asString().strip());
                }
            } else if (node.isArray()) {
                node.forEach(item -> add(into, item));
            } else if (node.isObject()) {
                for (String field : node.propertyNames()) {
                    List<String> inner = new ArrayList<>();
                    add(inner, node.get(field));
                    if (!inner.isEmpty()) {
                        into.add(field + ": " + String.join(", ", inner));
                    }
                }
            }
        }
    }
}
