package com.aresstack.spaceharvester.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import java.util.ArrayList;
import java.util.List;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * „Abbrechen“ beendet die KI-Anfrage wirklich, und eine abgebrochene Erzeugung darf einer neuen für dasselbe Werkzeug
 * nichts mehr dazwischenfunken (spät eintreffende Antwort ordnet nichts zu und speichert nichts).
 */
class ToolSymbolsPanelTest {

    private static final String SYMBOL = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\" fill=\"none\" "
            + "stroke=\"currentColor\" stroke-width=\"2\"><circle cx=\"12\" cy=\"12\" r=\"%d\"/></svg>";

    @TempDir
    java.nio.file.Path home;

    @Test
    void aStoppedGenerationIsCancelledAndItsLateAnswerChangesNothing() throws Exception {
        ToolSymbols symbols = new ToolSymbols(home.resolve(ToolSymbols.FILE_NAME), home.resolve(ToolSymbols.FOLDER_NAME));
        List<AiChat.Listener> listeners = new ArrayList<>();
        List<boolean[]> cancelled = new ArrayList<>();
        AiChat chat = (request, listener) -> {
            listeners.add(listener);
            boolean[] flag = {false};
            cancelled.add(flag);
            return () -> flag[0] = true;
        };
        ToolSymbols.Tool tool = new ToolSymbols.Tool("lesen", "Liest eine Seite");
        ToolSymbolsPanel[] panel = new ToolSymbolsPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            symbols.remember(tool.name(), tool.label());
            panel[0] = new ToolSymbolsPanel(symbols, () -> new ToolSymbolsPanel.Target(chat, "modell"));
            panel[0].generate(tool);
            panel[0].stop(tool.name());
            panel[0].generate(tool);
        });
        assertThat(listeners).hasSize(2);
        assertThat(cancelled.get(0)[0]).as("die erste Anfrage wird beim Abbrechen beendet").isTrue();
        int before = symbols.symbols().size();

        listeners.get(0).completed(String.format(SYMBOL, 4));
        SwingUtilities.invokeAndWait(() -> { });
        assertThat(symbols.symbols()).as("die späte Antwort der abgebrochenen Erzeugung wird nicht gespeichert")
                .hasSize(before);
        assertThat(symbols.chosenByUser(tool.name())).isFalse();

        listeners.get(1).completed(String.format(SYMBOL, 7));
        SwingUtilities.invokeAndWait(() -> { });
        assertThat(symbols.symbols()).hasSize(before + 1);
        assertThat(symbols.chosenByUser(tool.name())).as("die laufende Erzeugung ordnet ihr Symbol zu").isTrue();
        assertThat(cancelled.get(1)[0]).isFalse();
        symbols.flush();
    }
}
