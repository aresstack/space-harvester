package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.ai.AiChatException;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Angelo 03.12.2026: HTTP 400, „Der Prompt umfasst 156761 Tokens und 8192 Tokens sind für die Antwort reserviert;
 * zusammen überschreiten sie die Kontextlänge des Modells von 128000 Tokens“. Die Zahlen der Ablehnung eichen die
 * Schätzung, der Hinweis nennt die nötige Kontextlänge.
 */
class ContextOverflowTest {

    private static final String KIPITZ = "HTTP 400: Die Anfrage überschreitet die Kontextlänge des Modells "
            + "`openai/gpt-oss-120b`: Der Prompt umfasst 156761 Tokens und 8192 Tokens sind für die Antwort reserviert; "
            + "zusammen überschreiten sie die Kontextlänge des Modells von 128000 Tokens. Bitte kürzen Sie den Prompt "
            + "oder verringern Sie max_tokens. (code=context_length_exceeded)";

    private static AiChatException rejected(String message) {
        return new AiChatException(AiChatException.Kind.INVALID_REQUEST, 400, message, null);
    }

    @Test
    void theNumbersOfTheRejectionAreReadFromEveryKnownService() {
        assertThat(ContextOverflow.promptTokens(rejected(KIPITZ), 128_000)).hasValue(156_761);
        assertThat(ContextOverflow.contextTokens(rejected(KIPITZ))).hasValue(128_000);
        assertThat(ContextOverflow.answerTokens(rejected(KIPITZ))).hasValue(8192);

        AiChatException vllm = rejected("This model's maximum context length is 128000 tokens. However, you "
                + "requested 164953 tokens (156761 in the messages, 8192 in the completion). Please reduce the length "
                + "of the messages or completion.");
        assertThat(ContextOverflow.promptTokens(vllm, 128_000)).hasValue(156_761);
        assertThat(ContextOverflow.contextTokens(vllm)).hasValue(128_000);
        assertThat(ContextOverflow.answerTokens(vllm)).hasValue(8192);

        AiChatException openAi = new AiChatException(AiChatException.Kind.INVALID_REQUEST, 400, "Fehler",
                new IllegalStateException("This model's maximum context length is 128000 tokens. However, your "
                        + "messages resulted in 156761 tokens. Please reduce the length of the messages."));
        assertThat(ContextOverflow.promptTokens(openAi, 128_000)).as("Ursache in der Kette").hasValue(156_761);

        AiChatException llama = rejected("request (156761 tokens) exceeds the available context size (128000 tokens), "
                + "try increasing it");
        assertThat(ContextOverflow.promptTokens(llama, 128_000)).hasValue(156_761);
        assertThat(ContextOverflow.contextTokens(llama)).hasValue(128_000);

        AiChatException grouped = rejected("Der Prompt umfasst 156.761 Tokens; Kontextlänge des Modells von 128.000");
        assertThat(ContextOverflow.promptTokens(grouped, 128_000)).hasValue(156_761);
        assertThat(ContextOverflow.contextTokens(grouped)).hasValue(128_000);
    }

    @Test
    void withoutANamedPromptTheLargestNumberAboveTheContextLengthCounts() {
        AiChatException unknown = rejected("context length exceeded for gpt-oss-120b: 131072 > 128000");
        assertThat(ContextOverflow.promptTokens(unknown, 128_000)).hasValue(131_072);
        assertThat(ContextOverflow.promptTokens(rejected("context length exceeded"), 128_000)).isEmpty();
    }

    @Test
    void theNoticeNamesTheNeededContextLengthAndNeverGoesBackToTheModel() {
        ModelBudget budget = new ModelBudget(128_000, 8192);
        String notice = ContextOverflow.notice(156_761, budget,
                new ContextOverflow.Offloaded(12, 2, false, false, 0), true);
        assertThat(notice).startsWith(ContextOverflow.NOTICE_HEAD)
                .contains("ca. 156.761 Tokens").contains("fasst 128.000, davon 8.192 für die Antwort")
                .contains("12 Werkzeugergebnisse und 2 frühere Nachrichten nur noch als Verweis mit")
                .contains("mindestens ca. 165.000 Tokens");
        assertThat(ContextOverflow.notice(130_000, budget, new ContextOverflow.Offloaded(1, 0, false, false, 0), true))
                .contains("ging ein Werkzeugergebnis nur noch als Verweis mit");
        assertThat(ContextOverflow.notice(130_000, budget, new ContextOverflow.Offloaded(0, 3, false, false, 2), false))
                .as("ohne Werkzeuge liest das Modell nichts nach")
                .contains("blieben 3 frühere Nachrichten und 2 Suchauszüge weg.").doesNotContain("Verweis");

        String answer = "Die Antwort.\n\n" + notice;
        assertThat(ContextOverflow.withoutNotice(answer)).isEqualTo("Die Antwort.");
        assertThat(ContextOverflow.withoutNotice("Ohne Hinweis.")).isEqualTo("Ohne Hinweis.");
    }

    @Test
    void theFailureSaysWhatWouldHelp() {
        ModelBudget budget = new ModelBudget(128_000, 8192);
        String failure = ContextOverflow.failure(156_761, budget,
                new ContextOverflow.Offloaded(3, 0, true, true, 0));
        assertThat(failure).contains("auch nachdem 3 Werkzeugergebnisse, die offene Seite und die Frage selbst nur "
                + "noch als Verweis mitgingen").contains("ca. 156.761 Tokens").contains("mindestens ca. 165.000");
        assertThat(ContextOverflow.failure(5000, null, ContextOverflow.Offloaded.NONE))
                .contains("Kontextlänge ist nicht bekannt").contains("Einstellungen › KI-Dienst › Modelle eintragen");
    }

    @Test
    void referencesAreRecognizedAndNameTheTool() {
        String tool = ContextOverflow.toolReference("dokument_anlegen", 4100, 7);
        assertThat(tool).startsWith(ContextOverflow.REFERENCE).contains("dokument_anlegen").contains("4.100")
                .as("nie das Werkzeug erneut ausführen, sondern das gehaltene Ergebnis lesen")
                .contains("nicht erneut auf").contains(ContextOverflow.READ_MESSAGE + " (nummer 7");
        assertThat(ContextOverflow.isReference(tool)).isTrue();
        assertThat(ContextOverflow.isReference(ContextOverflow.messageReference(3, true, 900, true)))
                .isTrue();
        assertThat(ContextOverflow.messageReference(3, true, 900, true)).contains(ContextOverflow.READ_MESSAGE);
        assertThat(ContextOverflow.messageReference(3, true, 900, false)).doesNotContain(ContextOverflow.READ_MESSAGE);
        assertThat(ContextOverflow.isReference("Quelle [1] Seite")).isFalse();
    }

    @Test
    void theGaugeCountsWhatTheServiceMeasuredAndTheNewWithTheMeasuredRatio() {
        TokenGauge gauge = new TokenGauge();
        List<AiChat.Message> first = List.of(AiChat.Message.system("Rolle"), AiChat.Message.user("Frage"));
        long estimate = ChatRoom.estimate(first, List.of());
        assertThat(gauge.tokens(first, List.of())).as("ohne Messung die Schätzung").isEqualTo(estimate);

        gauge.measured(first, List.of(), estimate);
        assertThat(gauge.ratio()).isEqualTo(1.0);
        List<AiChat.Message> second = new java.util.ArrayList<>(first);
        String har = "{\"url\":\"https://x/a?b=c\",\"v\":\"QUJD\"}".repeat(300);
        second.add(AiChat.Message.tool("c1", har));
        long more = ChatRoom.estimate(second, List.of()) - estimate;
        // Der Dienst zählt für die HAR-Zeilen doppelt so viele Tokens wie geschätzt.
        gauge.measured(second, List.of(), estimate + 2 * more);
        assertThat(gauge.ratio()).isGreaterThanOrEqualTo(2.0);

        List<AiChat.Message> third = new java.util.ArrayList<>(second);
        third.add(AiChat.Message.tool("c2", har));
        assertThat(gauge.tokens(third, List.of())).as("gemessen plus Neues mit dem gemessenen Verhältnis")
                .isEqualTo(estimate + 4 * more);
        // Eine Anfrage, die die gemessene nicht verlängert (etwas ausgelagert), zählt ganz mit dem Verhältnis.
        List<AiChat.Message> other = List.of(AiChat.Message.system("Rolle"), AiChat.Message.user("Andere Frage"));
        assertThat(gauge.tokens(other, List.of()))
                .isEqualTo((long) Math.ceil(ChatRoom.estimate(other, List.of()) * gauge.ratio()));
    }

    @Test
    void afterAMeasurementTheRoomForToolResultsShrinksByTheMeasuredRatio() {
        ModelBudget budget = new ModelBudget(20_000, 1_000);
        List<AiChat.Message> asked = List.of(AiChat.Message.system("Rolle"), AiChat.Message.user("Frage"));
        TokenGauge gauge = new TokenGauge();
        int before = ChatRoom.left(budget, gauge, asked, List.of(), 1);
        assertThat(before).as("ohne Messung wie die Schätzung")
                .isEqualTo(ChatRoom.left(budget, asked, List.of(), 1));
        // Der Dienst meldet das Dreifache der Schätzung (usage.prompt_tokens), etwa wegen JSON im Systemtext.
        gauge.measured(asked, List.of(), 3 * ChatRoom.estimate(asked, List.of()));
        int after = ChatRoom.left(budget, gauge, asked, List.of(), 1);
        assertThat(after).as("ein Drittel der Zeichen, damit das nächste Ergebnis in echten Tokens passt")
                .isLessThan(before / 2).isGreaterThan(before / 4);
    }
}
