package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.ui.content.ProgramAnalyses;
import com.aresstack.spaceharvester.mainframe.outline.Outline;
import com.aresstack.spaceharvester.mainframe.outline.SourceLanguage;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProgramReadingChatToolsTest {

    private static final String NATURAL = """
            DEFINE DATA LOCAL
            1 #BETRAG (P7.2)
            1 #RABATT (P3)
            END-DEFINE
            IF #BETRAG > 1000
              #RABATT := 5
            END-IF
            END
            """;

    @Test
    void theChatReadsTheProgramAnalysisOfTheShownEditor() {
        AtomicReference<Optional<ProgramAnalyses.Program>> shown = new AtomicReference<>(Optional.empty());
        ProgramReadingChatTools tools = new ProgramReadingChatTools(null, shown::get);

        assertThat(tools.definitions()).extracting(AiChat.Tool::name).containsExactly(
                ProgramReadingChatTools.DATA, ProgramReadingChatTools.IDENTIFIERS, ProgramReadingChatTools.RULES);
        assertThat(tools.run(call(ProgramReadingChatTools.RULES, "{}"))).isEqualTo(ProgramReadingChatTools.NO_PROGRAM);

        shown.set(Optional.of(new ProgramAnalyses.Program(new Object(), "LIB/RABATT",
                    Optional.of(SourceLanguage.NATURAL), Optional.empty(),
                NATURAL, null)));
        assertThat(tools.run(call(ProgramReadingChatTools.RULES, "{}"))).isEqualTo(ProgramReadingChatTools.READING);

        shown.set(Optional.of(new ProgramAnalyses.Program(new Object(), "NOTIZ.TXT", Optional.empty(),
                Optional.empty(), "Text", null)));
        assertThat(tools.run(call(ProgramReadingChatTools.RULES, "{}"))).contains("keinem Parser")
                .isNotEqualTo(ProgramReadingChatTools.READING);

        shown.set(Optional.of(new ProgramAnalyses.Program(new Object(), "LIB/RABATT",
                Optional.of(SourceLanguage.NATURAL),
                Optional.of(Outline.parse(SourceLanguage.NATURAL, NATURAL, "LIB/RABATT")), NATURAL, null)));
        assertThat(tools.run(call(ProgramReadingChatTools.RULES, "{}")))
                .contains("Zeile 5 | Entscheidung | IF #BETRAG > 1000 | Datenobjekte: #BETRAG");
        assertThat(tools.run(call(ProgramReadingChatTools.DATA, "{\"name\":\"rab\"}")))
                .contains("#RABATT | LOCAL | Stufe 1 | Format P3").contains("gesetzt in Zeile 6")
                .doesNotContain("#BETRAG |");
        assertThat(tools.run(call(ProgramReadingChatTools.IDENTIFIERS, "{}"))).contains("BETRAG | 1 Verwendungen");
    }

    private static AiChat.ToolCall call(String name, String arguments) {
        return new AiChat.ToolCall("1", name, arguments);
    }
}
