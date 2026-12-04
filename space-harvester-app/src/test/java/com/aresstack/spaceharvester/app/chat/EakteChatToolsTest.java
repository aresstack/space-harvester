package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Die Auswahl der E-Akte als Werkzeug; alle Daten erfunden. */
class EakteChatToolsTest {

    private static final ChatToolset DEADLINES = new ChatToolset() {
        @Override
        public List<AiChat.Tool> definitions() {
            return List.of(new AiChat.Tool("fristen_auswerten", "Fristen", "{}"));
        }

        @Override
        public String run(AiChat.ToolCall call) {
            return "Fristen-Tabelle";
        }

        @Override
        public String describe(AiChat.ToolCall call) {
            return "Fristen werden ausgewertet …";
        }
    };

    @Test
    void readsTheSelectionWithContentsAndLeavesTheRestToTheDeadlines() {
        EakteChatTools tools = new EakteChatTools(contents -> "Pfad: Akte 0815-2026 › Bescheid.pdf"
                + (contents ? "\nInhalt: leer" : ""), DEADLINES);

        assertThat(tools.definitions()).extracting(AiChat.Tool::name)
                .containsExactly(EakteChatTools.SELECTION, "fristen_auswerten");
        assertThat(tools.run(new AiChat.ToolCall("1", EakteChatTools.SELECTION, "{}")))
                .contains("Pfad: Akte 0815-2026 › Bescheid.pdf", "Inhalt: leer");
        assertThat(tools.viewContext()).isEqualTo("Pfad: Akte 0815-2026 › Bescheid.pdf");
        assertThat(tools.run(new AiChat.ToolCall("2", "fristen_auswerten", "{}"))).isEqualTo("Fristen-Tabelle");
        assertThat(EakteChatTools.rules()).anySatisfy(rule -> assertThat(rule).contains("Erfinde nie Namen"));
    }

    @Test
    void withoutSelectionItSaysSo() {
        EakteChatTools tools = new EakteChatTools(contents -> "", null);
        assertThat(tools.run(new AiChat.ToolCall("1", EakteChatTools.SELECTION, "{}")))
                .isEqualTo(EakteChatTools.NOTHING);
        assertThat(tools.viewContext()).isEmpty();
    }
}
