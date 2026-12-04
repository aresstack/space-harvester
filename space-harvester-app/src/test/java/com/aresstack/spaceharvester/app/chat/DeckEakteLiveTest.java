package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.ui.AppContext;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Echttest des Chats im Command Deck › E-Akte gegen einen Ollama-Server (Streaming), Angelo 04.12.2026: Die KI sah weder
 * Aktennummer noch Titel der Knoten und erfand Namen. „Aktuelle Seite mitsenden“ ist aus, das Modell muss die Auswahl
 * also selbst lesen ({@value EakteChatTools#SELECTION}) und die Mappe darüber wörtlich nennen. Alle Namen erfunden, im
 * Format, das der Baum liefert. Läuft nur mit {@code -PchatLiveOllama=http://localhost:11434}
 * [{@code -PchatLiveModel=gemma4:12b}]; in der CI übersprungen.
 */
@EnabledIfSystemProperty(named = "chat.live.ollama", matches = "https?://.+")
class DeckEakteLiveTest {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    static final String CASE = "Kenntnisnahme XYZ-A 4100-2026.00042-0001-XYZ_BII.C.2-07";
    static final String PROCESS = "XYZ-A 4100-2026.00042-0001-XYZ_BII.C.2-07-Prüfung Sternwarte";
    static final String DOCUMENT = "Einrichtung Sammelkonto 12 34 567.pdf";
    /** So, wie {@code EakteBrowser.chatNode} den gewählten Knoten beschreibt. */
    static final String SELECTION = """
            Gewählt in der E-Akte: Dokument „%3$s“
            Namen stehen wörtlich so, wie der Baum sie zeigt (Aktenzeichen inklusive).
            Pfad: Arbeitsvorrat › %1$s › %2$s › %3$s
            Darüber (von oben nach unten):
            1. Mappe „Arbeitsvorrat“
            2. Mappe „%1$s“ (Angelegt: 02.12.2026 09:14)
            3. Mappe „%2$s“ (Angelegt: 02.12.2026 09:20; Geändert: 03.12.2026 16:05)
            Angaben des Servers zum gewählten Knoten:
            - Typ: PDF
            - Größe: 84,2 KB
            - Geändert: 03.12.2026 16:05
            - Angelegt: 03.12.2026 16:05""".formatted(CASE, PROCESS, DOCUMENT);

    @TempDir
    Path home;

    private AppContext context;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    @Test
    void aRealModelNamesTheFoldersAboveTheChosenDocumentVerbatim() throws Exception {
        String model = System.getProperty("chat.live.model", "gemma4:12b");
        context = TerminalMaskFixture.runtime(home, """
                  ai:
                    provider: ollama
                    base-url: %s
                    chat-model: %s
                """.formatted(System.getProperty("chat.live.ollama"), model));
        Workspace workspace = TerminalMaskFixture.workspace(context);
        EakteChatTools eakte = new EakteChatTools(contents -> SELECTION, null);
        DeckChatTools tools = new DeckChatTools(() -> null, () -> true, eakte);
        String area = "Command Deck › E-Akte";
        String system = DeckChatTools.systemMessage(area,
                "Dort sieht er Mappen und Dokumente der E-Akte (Fabasoft) über WebDAV.", EakteChatTools.rules(),
                DeckChatTools.VIEW_WITHHELD);

        TerminalMaskFixture.Recording port = new TerminalMaskFixture.Recording(workspace.aiChat());
        TerminalMaskFixture.Events events = new TerminalMaskFixture.Events();
        new ChatTurn(workspace, port, model, null, List.of(), "Ich will ein neues Dokument anlegen, das genauso heißt "
                + "wie der Vorgang, in dem das gewählte Dokument liegt, und eins, das so heißt wie die Akte darüber. "
                + "Nenne mir beide Titel.", null, area, events, Runnable::run)
                .withToolset(tools, system).start();
        boolean finished = events.done.await(10, TimeUnit.MINUTES);

        System.out.println("[live] Modell " + model + ", Anfragen " + port.requests.size() + ", Werkzeuge "
                + events.using);
        System.out.println("[live] Antwort: " + events.completed + (events.failed == null ? ""
                : " / Fehler: " + events.failed));
        assertThat(finished).isTrue();
        assertThat(events.failed).isNull();
        assertThat(events.using).contains("Liest die Auswahl in der E-Akte");
        assertThat(events.completed).contains(PROCESS).contains(CASE);
    }
}
