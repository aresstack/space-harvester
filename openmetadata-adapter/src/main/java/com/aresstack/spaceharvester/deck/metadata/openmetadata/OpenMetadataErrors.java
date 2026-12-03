package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import com.aresstack.spaceharvester.deck.metadata.MetadataException;
import com.aresstack.spaceharvester.deck.metadata.MetadataException.Reason;
import java.io.IOException;
import org.openmetadata.sdk.exceptions.ApiException;
import org.openmetadata.sdk.exceptions.AuthenticationException;
import org.openmetadata.sdk.exceptions.ForbiddenException;
import org.openmetadata.sdk.exceptions.InvalidRequestException;
import org.openmetadata.sdk.exceptions.OpenMetadataException;
import org.openmetadata.sdk.exceptions.RateLimitException;

/** Übersetzt die Ausnahmen des SDK in die Gründe des Fachmodells ({@link MetadataException}). */
final class OpenMetadataErrors {

    private static final int NOT_FOUND = 404;
    private static final int SERVER_FIRST = 500;

    private OpenMetadataErrors() {
    }

    static MetadataException of(RuntimeException error) {
        if (error instanceof OpenMetadataHttp.ReadOnlyRefusal refused) {
            return new MetadataException(Reason.NOT_ALLOWED, refused.getMessage(), refused);
        }
        if (error instanceof AuthenticationException) {
            return new MetadataException(Reason.LOGIN_REQUIRED, "Anmeldung fehlt oder ist abgelaufen ("
                    + error.getMessage() + ")", error);
        }
        if (error instanceof ForbiddenException) {
            return new MetadataException(Reason.DENIED, "Keine Berechtigung: " + error.getMessage(), error);
        }
        if (error instanceof InvalidRequestException || error instanceof RateLimitException) {
            return new MetadataException(Reason.REJECTED, error.getMessage(), error);
        }
        if (error instanceof ApiException api) {
            int status = api.getStatusCode();
            Reason reason = status == NOT_FOUND ? Reason.NOT_FOUND
                    : status >= SERVER_FIRST ? Reason.SERVER : Reason.REJECTED;
            String message = status == NOT_FOUND ? "Nicht gefunden: " + error.getMessage() : error.getMessage();
            return new MetadataException(reason, message, error);
        }
        if (error instanceof OpenMetadataException && error.getCause() instanceof IOException) {
            return new MetadataException(Reason.UNREACHABLE, error.getMessage(), error);
        }
        String message = error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName() : error.getMessage();
        return new MetadataException(Reason.UNREACHABLE, "Antwort nicht lesbar: " + message, error);
    }
}
