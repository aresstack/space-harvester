package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException.Reason;
import com.aresstack.spaceharvester.superset.client.model.ApiV1MeGet200Response;
import com.aresstack.spaceharvester.superset.client.model.UserResponseSchema;
import java.util.function.Function;

/** Liest die Antwort des Verbindungstests ({@code GET /api/v1/me/}): wer angemeldet ist. */
final class SignedInUser {

    private SignedInUser() {
    }

    /**
     * @param rejected  macht aus dem Grund die Ausnahme „Anmeldung abgelehnt“ des Verfahrens
     * @param anonymous der Grund, wenn der Server die Anfrage als anonym behandelt
     * @return der Name des angemeldeten Benutzers, leer wenn der Server keinen nennt
     */
    static String name(ApiV1MeGet200Response answer, Function<String, SqlLabException> rejected, String anonymous)
            throws SqlLabException {
        UserResponseSchema user = answer == null ? null : answer.getResult();
        if (user == null) {
            throw new SqlLabException(Reason.UNREACHABLE, "Anmeldung prüfen: Der Server hat keinen Benutzer genannt. "
                    + "Ist die Adresse die eines Superset-Servers?");
        }
        if (Boolean.TRUE.equals(user.getIsAnonymous())) {
            throw rejected.apply(anonymous);
        }
        String name = (text(user.getFirstName()) + " " + text(user.getLastName())).strip();
        return name.isEmpty() ? text(user.getUsername()) : name;
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }
}
