package com.aresstack.spaceharvester.source.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.enterpriseai.chat.api.ChatCompletionException;
import com.aresstack.enterpriseai.chat.api.ChatErrorKind;
import com.aresstack.spaceharvester.ai.AiChatException;
import org.junit.jupiter.api.Test;

/** Fehlende Anmeldung mit HTTP 400 ist für den Chat eine Anmeldung, keine ungültige Anfrage (Angelo 04.12.2026). */
class RemoteAiChatFailureTest {

    private static final String MISSING_KEY = "HTTP 400: {\"message\": \"Apikey fehlt im 'Authorization' Header.\", "
            + "\"type\": \"invalid_request_error\", \"param\": null, \"code\": \"invalid_request\"}";

    @Test
    void missingKeyWithStatus400IsAuthentication() {
        ChatCompletionException error = new ChatCompletionException(ChatErrorKind.INVALID_REQUEST, 400, MISSING_KEY,
                null);

        AiChatException failure = RemoteAi.chatFailure(error, MISSING_KEY, false);

        assertThat(failure.kind()).isEqualTo(AiChatException.Kind.AUTHENTICATION);
        assertThat(failure.statusCode()).isEqualTo(400);
        assertThat(failure.getMessage()).startsWith(RemoteAi.NO_KEY_SENT).contains("Apikey fehlt");
    }

    @Test
    void rejectedKeyKeepsMessageWithoutNoKeyHint() {
        ChatCompletionException error = new ChatCompletionException(ChatErrorKind.INVALID_REQUEST, 400, MISSING_KEY,
                null);

        AiChatException failure = RemoteAi.chatFailure(error, MISSING_KEY, true);

        assertThat(failure.kind()).isEqualTo(AiChatException.Kind.AUTHENTICATION);
        assertThat(failure.getMessage()).isEqualTo(MISSING_KEY);
    }

    @Test
    void otherRejectionStaysInvalidRequest() {
        String message = "HTTP 400: {\"message\": \"\\\"auto\\\" tool choice requires --enable-auto-tool-choice\"}";
        ChatCompletionException error = new ChatCompletionException(ChatErrorKind.INVALID_REQUEST, 400, message, null);

        AiChatException failure = RemoteAi.chatFailure(error, message, false);

        assertThat(failure.kind()).isEqualTo(AiChatException.Kind.INVALID_REQUEST);
        assertThat(failure.getMessage()).isEqualTo(message);
    }

    @Test
    void contextLengthMentioningTokensIsNoAuthentication() {
        String message = "HTTP 400: This model's maximum context length is 128000 tokens.";
        ChatCompletionException error = new ChatCompletionException(ChatErrorKind.INVALID_REQUEST, 400, message, null);

        assertThat(RemoteAi.chatFailure(error, message, false).kind())
                .isEqualTo(AiChatException.Kind.INVALID_REQUEST);
    }

    @Test
    void transportFailureIsUntouched() {
        ChatCompletionException error = new ChatCompletionException(ChatErrorKind.TRANSPORT, "Authorization proxy down");

        assertThat(RemoteAi.chatFailure(error, "x", false).kind()).isEqualTo(AiChatException.Kind.TRANSPORT);
    }
}
