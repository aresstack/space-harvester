package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.ui.AppContext;
import com.aresstack.spaceharvester.deck.betaview.BetaViewProfile;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSession;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSessions;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.http.FakeBetaViewServer;
import com.aresstack.spaceharvester.deck.betaview.http.HttpBetaViewServer;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Abnahmetest von ADR 0054, Schritt 2, mit echtem Modell (Ollama, Streaming): Der erfundene Bestand der Attrappe hat
 * zwölf Listentypen über sieben Tage, eine breite Suche zeigt auf ihrer Ergebnisseite nur einen Teil davon und nennt
 * außerhalb der Tabelle die Trefferzahl. Das Modell muss durch Zerschneiden alle Typen finden, sie in die Typenliste
 * (Dokument-Artefakt) schreiben und die abgesuchten Ausschnitte nennen. Läuft nur mit
 * {@code -PchatLiveOllama=http://localhost:11434} [{@code -PchatLiveModel=gemma4:12b}] [{@code -PchatLiveContext=32768}]; in der CI übersprungen.
 * Schlägt er fehl, werden die Werkzeugtexte verbessert, nicht der Test.
 */
@EnabledIfSystemProperty(named = "chat.live.ollama", matches = "https?://.+")
class DeckBetaViewLiveTest {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    private static final long WAIT_SECONDS = 30;
    /** So viele Treffer zeigt die Ergebnisseite der Attrappe; ein Tag passt ganz darauf, die Woche nicht. */
    private static final int PAGE = 40;
    /** Die Frage des Tests, wörtlich. */
    static final String QUESTION = "Finde heraus, welche Listentypen es in BetaView in den letzten 7 Tagen gibt, und "
            + "führe sie in der Typenliste.";

    @TempDir
    Path home;

    private AppContext context;
    private FakeBetaViewServer fake;
    private ExecutorService background;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
        if (background != null) {
            background.close();
        }
        if (fake != null) {
            fake.close();
        }
    }

    @Test
    void aRealModelFindsAllListTypesBySlicingAndWritesTheTypeList() throws Exception {
        String model = System.getProperty("chat.live.model", "gemma4:12b");
        context = TerminalMaskFixture.runtime(home, """
                  ai:
                    provider: ollama
                    base-url: %s
                    chat-model: %s
                    context-tokens: %s
                """.formatted(System.getProperty("chat.live.ollama"), model,
                System.getProperty("chat.live.context", "32768")));
        Workspace workspace = TerminalMaskFixture.workspace(context);
        LocalDateTime now = LocalDateTime.now();
        fake = new FakeBetaViewServer(FakeBetaViewServer.manyTypes(now.toLocalDate())).pageLimit(PAGE)
                .now(now.toLocalDate().atTime(23, 59));
        background = Executors.newVirtualThreadPerTaskExecutor();
        BetaViewSession session = new BetaViewSessions(new HttpBetaViewServer(HttpClientFactory.direct(),
                Duration.ofSeconds(WAIT_SECONDS)), background)
                .open(new BetaViewProfile(fake.address(), FakeBetaViewServer.USER),
                        FakeBetaViewServer.PASSWORD.toCharArray());
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (session.state() == ConnectionState.CONNECTING && System.nanoTime() < until) {
            Thread.onSpinWait();
        }
        assertThat(session.state()).isEqualTo(ConnectionState.CONNECTED);

        BetaViewChatTools betaView = new BetaViewChatTools(session, () -> session, FakeBetaViewServer.FAVORITE, "de",
                "Favorit " + FakeBetaViewServer.FAVORITE + ", Sprache de");
        DeckChatTools tools = new DeckChatTools(() -> null, () -> true, betaView);
        String area = "Command Deck › BetaView";
        String system = DeckChatTools.systemMessage(area, "Dort sucht er Belege und Listen auf einem "
                + "BetaView-Dokumentserver. BetaView archiviert die Listen des Mainframes, die an Empfänger in den "
                + "Fachbereichen gingen.", BetaViewChatTools.rules(), "Suchmaske, keine Trefferliste offen.");

        // Schreibumgebung an (Schalter „Schreiben“): die Typenliste wird ein Dokument-Artefakt des Chats.
        ChatStore chats = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        Path folder = chats.folder(new ChatNode("betaview", null, null));
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);
        DocumentChatTools writing = new DocumentChatTools(store, folder, chat.id(), () -> null, artifact -> { });

        TerminalMaskFixture.Recording port = new TerminalMaskFixture.Recording(workspace.aiChat());
        TerminalMaskFixture.Events events = new TerminalMaskFixture.Events();
        new ChatTurn(workspace, port, model, null, List.of(), QUESTION, null, area, events, Runnable::run)
                .withToolset(tools, system).writing(writing)
                // Wie in der App bei Ollama: Kontextlänge bekannt, und eine zu lange Anfrage geht nie still gekürzt raus.
                .budget(com.aresstack.spaceharvester.app.runtime.ModelBudget.chat(
                        Integer.valueOf(System.getProperty("chat.live.context", "32768")), null, null))
                .truncatesSilently(true).start();
        boolean finished = events.done.await(30, TimeUnit.MINUTES);

        List<ChatArtifact> documents = store.list(folder, chat.id());
        String typeList = documents.stream().filter(d -> d.title().contains("Typenliste")).map(ChatArtifact::content)
                .findFirst().orElse("");
        System.out.println("[live] Frage: " + QUESTION);
        System.out.println("[live] Modell " + model + ", Kontext " + System.getProperty("chat.live.context", "32768") + ", Anfragen " + port.requests.size() + ", Werkzeuge "
                + events.using);
        System.out.println("[live] Typenliste:\n" + typeList);
        System.out.println("[live] Antwort: " + events.completed + (events.failed == null ? ""
                : " / Fehler: " + events.failed));
        assertThat(finished).isTrue();
        assertThat(events.failed).isNull();
        assertThat(String.join("\n", events.using)).contains("BetaView: sucht Listen");
        String list = typeList.toUpperCase(Locale.ROOT);
        // Alle zwölf Typen, auch die seltenen, die eine breite Suche nicht zeigt.
        // Je Typ (Erkennungsmerkmal in der Überschrift) der Empfänger aus den Eigenschaften seines gelesenen Beispiels.
        java.util.Map<String, String> recipients = new java.util.LinkedHashMap<>();
        for (String report : List.of("BUB", "KTA", "BUJ", "LSR")) {
            recipients.put(report, "FACHBEREICH ZAHLUNG");
        }
        recipients.put("FEP", "RECHENZENTRUM BETRIEB");
        recipients.put("ARP", "RECHENZENTRUM BETRIEB");
        recipients.put("MA1", "FORDERUNGSMANAGEMENT");
        recipients.put("MA2", "FORDERUNGSMANAGEMENT");
        recipients.put("TAG", "CONTROLLING");
        recipients.put("WOCHE", "CONTROLLING");
        recipients.put("ZINSEN", "FACHBEREICH KREDIT");
        recipients.put("PKL", "PERSONALABTEILUNG");
        List<String> sections = List.of(list.split("\n#+ "));
        recipients.forEach((report, recipient) -> {
            assertThat(list).as("Typ " + report + " in der Typenliste").contains(report);
            String section = sections.stream().filter(part -> part.lines().findFirst().orElse("").contains(report))
                    .findFirst().orElse("");
            assertThat(section).as("Empfänger des Typs " + report + " aus seinem gelesenen Beispiel")
                    .contains(recipient);
        });
        assertThat(list).as("abgesuchte Ausschnitte").contains(BetaViewChatTools.SEARCHED.toUpperCase(Locale.ROOT));
        // Am Ende der Frage bleibt kein Reiter des Chats beim Server stehen (das Schließen läuft in der Warteschlange).
        assertThat(session.openTabs().get(WAIT_SECONDS, TimeUnit.SECONDS)).isEmpty();
    }
}
