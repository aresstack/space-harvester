package com.aresstack.spaceharvester.deck.sqllab.superset;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.superset.client.ApiException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpHeaders;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Aus den Fehlern des erzeugten Clients werden Gründe und Meldungen für Menschen. */
class SupersetErrorsTest {

    private static final HttpHeaders NO_HEADERS = HttpHeaders.of(Map.of(), (name, value) -> true);

    @Test
    void takesTheReasonFromTheStatus() {
        assertThat(reason(401, "{\"msg\": \"Missing Authorization Header\"}")).isEqualTo(Reason.LOGIN_REQUIRED);
        assertThat(reason(403, "{\"message\": \"Forbidden\"}")).isEqualTo(Reason.DENIED);
        assertThat(reason(404, "{\"message\": \"Not found\"}")).isEqualTo(Reason.NOT_FOUND);
        assertThat(reason(408, "")).isEqualTo(Reason.TIMED_OUT);
        assertThat(reason(400, "{\"message\": \"Bad request\"}")).isEqualTo(Reason.REJECTED);
        assertThat(reason(422, "")).isEqualTo(Reason.REJECTED);
        assertThat(reason(500, "<html>Internal Server Error</html>")).isEqualTo(Reason.SERVER);
        assertThat(reason(502, "")).isEqualTo(Reason.SERVER);
    }

    @Test
    void readsTheMessageInEveryFormSupersetUses() {
        assertThat(message(400, "{\"errors\": [{\"message\": \"relation fehlt\", \"error_type\": "
                + "\"GENERIC_DB_ENGINE_ERROR\"}]}")).isEqualTo("Abfrage: relation fehlt");
        assertThat(message(400, "{\"message\": \"Bad request\"}")).isEqualTo("Abfrage: Bad request");
        assertThat(message(400, "{\"message\": {\"sql\": [\"Missing data for required field.\"]}}"))
                .isEqualTo("Abfrage: sql: Missing data for required field.");
        assertThat(message(401, "{\"msg\": \"Missing Authorization Header\"}"))
                .isEqualTo("Abfrage: Der Server verlangt eine Anmeldung (Missing Authorization Header)");
        assertThat(message(500, "<html>kaputt</html>")).isEqualTo("Abfrage: HTTP 500");
        assertThat(message(403, "")).isEqualTo("Abfrage: Keine Berechtigung (HTTP 403)");
    }

    @Test
    void recognisesATimeoutOfTheDatabaseByItsErrorType() {
        assertThat(reason(400, "{\"errors\": [{\"message\": \"zu langsam\", \"error_type\": "
                + "\"SQLLAB_TIMEOUT_ERROR\"}]}")).isEqualTo(Reason.TIMED_OUT);
    }

    @Test
    void readsARedirectToTheLoginPageAsAMissingLogin() {
        HttpHeaders toLogin = HttpHeaders.of(Map.of("Location", List.of("/login/?next=/api/v1/database/")),
                (name, value) -> true);

        assertThat(SupersetErrors.translate("Abfrage", new ApiException(302, "Found", toLogin, "")).reason())
                .isEqualTo(Reason.LOGIN_REQUIRED);
        assertThat(reason(301, "")).isEqualTo(Reason.UNREACHABLE);
    }

    @Test
    void explainsWhatWentWrongOnTheWay() {
        assertThat(SupersetErrors.translate("Abfrage", new ApiException(new HttpTimeoutException("request timed out")))
                .reason()).isEqualTo(Reason.TIMED_OUT);
        assertThat(SupersetErrors.translate("Abfrage", new ApiException(new InterruptedException())).reason())
                .isEqualTo(Reason.STOPPED);
        SqlLabException unreachable = SupersetErrors.translate("Tabellen lesen",
                new ApiException(new ConnectException("Connection refused")));
        assertThat(unreachable.reason()).isEqualTo(Reason.UNREACHABLE);
        assertThat(unreachable).hasMessage("Tabellen lesen: Server nicht erreichbar (Connection refused)");
    }

    @Test
    void keepsARefusalOfTheAccessAsItIs() {
        SqlLabException refusal = new SqlLabException(Reason.NOT_ALLOWED, "Nicht gesendet");

        assertThat(SupersetErrors.translate("Abfrage", new ApiException((IOException) refusal))).isSameAs(refusal);
    }

    private static Reason reason(int status, String body) {
        return SupersetErrors.translate("Abfrage", new ApiException(status, "HTTP " + status, NO_HEADERS, body))
                .reason();
    }

    private static String message(int status, String body) {
        return SupersetErrors.translate("Abfrage", new ApiException(status, "HTTP " + status, NO_HEADERS, body))
                .getMessage();
    }
}
