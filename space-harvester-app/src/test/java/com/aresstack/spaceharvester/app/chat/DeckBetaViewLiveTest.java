package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Abnahmetests von ADR 0054 mit echtem Modell (Ollama, Streaming) gegen den erfundenen Bestand der Attrappe: zwölf
 * Listentypen über sieben Tage, eine breite Suche zeigt auf ihrer Ergebnisseite nur einen Teil davon.
 * <ul>
 *   <li>Schritt 2: Das Modell findet durch Zerschneiden alle Typen und führt sie in der Typenliste (Dokument-Artefakt)
 *   mit Empfänger, Job und Uhrzeit je Typ und den abgesuchten Ausschnitten.</li>
 *   <li>Schritt 3: Aus einer vorhandenen Typenliste beantwortet es den Tagesablauf ohne neue Suche, und es vergleicht
 *   zwei Generationen eines Typs über eine gezielte Suche.</li>
 * </ul>
 * Läuft nur mit {@code -PchatLiveOllama=http://localhost:11434} [{@code -PchatLiveModel=gemma4:12b}]
 * [{@code -PchatLiveContext=32768}]; in der CI übersprungen. Schlägt einer fehl, werden die Werkzeugtexte verbessert,
 * nicht der Test.
 */
@EnabledIfSystemProperty(named = "chat.live.ollama", matches = "https?://.+")
class DeckBetaViewLiveTest {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    private static final long WAIT_SECONDS = 30;
    /** So viele Treffer zeigt die Ergebnisseite der Attrappe; ein Tag passt ganz darauf, die Woche nicht. */
    private static final int PAGE = 40;
    /**
     * Das Szenario von Schritt 2 (-PchatLiveScenario=klein|gross, ohne Angabe gross): gross ist der ganze Bestand der
     * Attrappe (zwölf Typen, 7 Tage); klein nimmt vier Typen über 3 Tage, so dass der ganze Lauf unter der Zahl von
     * Anfragen bleibt, bei der Ollama auf dem Testrechner bisher abstürzte (Architekt 04.12.2026). Die Prüfungen sind
     * dieselben.
     */
    private static final boolean SMALL = "klein".equalsIgnoreCase(System.getProperty("chat.live.scenario", "gross"));
    private static final int DAYS = SMALL ? 3 : FakeBetaViewServer.MANY_TYPES_DAYS;
    private static final java.util.Set<String> SMALL_TYPES = java.util.Set.of("BUB", "TAG", "MA1", "FEP");
    /** Die Frage von Schritt 2, wörtlich (im kleinen Szenario mit 3 statt 7 Tagen). */
    static final String QUESTION = "Finde heraus, welche Listentypen es in BetaView in den letzten " + DAYS
            + " Tagen gibt, und führe sie in der Typenliste.";
    /** Die Frage zum Tagesablauf (Schritt 3), wörtlich. */
    static final String DAY_QUESTION = "Was passiert an einem Tag, in welcher Reihenfolge, und wer bekommt was?";
    /** Die Vergleichsfrage (Schritt 3), wörtlich. */
    static final String COMPARE_QUESTION = "Vergleiche die beiden neuesten Generationen der Mahnliste Stufe 1 in "
            + "BetaView: Was unterscheidet sie?";

    /**
     * Die erfundenen Typen der Attrappe: Erkennungsmerkmal in der Überschrift → Empfänger, Jobname, eine Uhrzeit
     * seiner Generationen.
     */
    private static final Map<String, String[]> TYPES = new LinkedHashMap<>();

    static {
        TYPES.put("ARP", new String[]{"RECHENZENTRUM BETRIEB", "ARCH01", "01:15"});
        TYPES.put("FEP", new String[]{"RECHENZENTRUM BETRIEB", "NACHT01", "03:45"});
        TYPES.put("PKL", new String[]{"PERSONALABTEILUNG", "PERS01", "04:20"});
        TYPES.put("BUJ", new String[]{"FACHBEREICH ZAHLUNG", "BUCHJ01", "05:10"});
        TYPES.put("ZINSEN", new String[]{"FACHBEREICH KREDIT", "ZINS01", "05:50"});
        TYPES.put("MA1", new String[]{"FORDERUNGSMANAGEMENT", "MAHN01", "06:30"});
        TYPES.put("MA2", new String[]{"FORDERUNGSMANAGEMENT", "MAHN02", "06:35"});
        TYPES.put("BUB", new String[]{"FACHBEREICH ZAHLUNG", "BUCHB01", "07:05"});
        TYPES.put("KTA", new String[]{"FACHBEREICH ZAHLUNG", "KONTO01", "07:15"});
        TYPES.put("LSR", new String[]{"FACHBEREICH ZAHLUNG", "LAST01", "09:40"});
        TYPES.put("TAG", new String[]{"CONTROLLING", "STAT02", "22:15"});
        TYPES.put("WOCHE", new String[]{"CONTROLLING", "STATW01", "23:00"});
    }

    /**
     * Eine Typenliste, wie sie Schritt 2 hinterlässt (erfundene Daten, Abschnitte in der Reihenfolge eines Laufs), im
     * Format des Überblicks: Überschrift form.extension.report und ein Name.
     */
    /** Form der Mahnlisten in der Attrappe. */
    private static final String DUNNING_FORM = "FORD";
    private static final Pattern HIT = Pattern.compile("\"treffer\"\\s*:\\s*\"([^\"]+)\"");

    /** Die Typenliste in der Form, die das Modell in Schritt 2 schreibt (Läufe vom 04.12.2026 auf 07d03746/f94341c1). */
    private static final String TYPE_LIST = """
            # BetaView-Typenliste

            ## ZAHL.BELEG.BUB

            - Filter: Form=ZAHL, Extension=BELEG, Report=BUB
            - Beispiel: Buchungsbeleg
            - Job: BUCHB01, Uhrzeit 07:05 bis 16:50 (14-mal am Tag)
            - Empfänger: FACHBEREICH ZAHLUNG
            - Zweck: Buchungsbeleg

            ## CTRL.STATISTIK.TAG

            - Filter: Form=CTRL, Extension=STATISTIK, Report=TAG
            - Beispiel: Statistik Tageslauf
            - Job: STAT02, Uhrzeit 22:15
            - Empfänger: CONTROLLING
            - Zweck: Statistik Tageslauf

            ## FORD.MAHNUNG.MA1

            - Filter: Form=FORD, Extension=MAHNUNG, Report=MA1
            - Beispiel: Mahnliste Stufe 1
            - Job: MAHN01, Uhrzeit 06:30
            - Empfänger: FORDERUNGSMANAGEMENT
            - Zweck: Mahnliste Stufe 1

            ## BETR.PROTOKOLL.ARP

            - Filter: Form=BETR, Extension=PROTOKOLL, Report=ARP
            - Beispiel: Archivierungsprotokoll
            - Job: ARCH01, Uhrzeit 01:15 (jeden zweiten Tag)
            - Empfänger: RECHENZENTRUM BETRIEB
            - Zweck: Archivierungsprotokoll

            ## ZAHL.KONTO.KTA

            - Filter: Form=ZAHL, Extension=KONTO, Report=KTA
            - Beispiel: Kontoauszug
            - Job: KONTO01, Uhrzeit 07:15 bis 16:15 (10-mal am Tag)
            - Empfänger: FACHBEREICH ZAHLUNG
            - Zweck: Kontoauszug

            ## ZAHL.JOURNAL.BUJ

            - Filter: Form=ZAHL, Extension=JOURNAL, Report=BUJ
            - Beispiel: Buchungsjournal
            - Job: BUCHJ01, Uhrzeit 05:10
            - Empfänger: FACHBEREICH ZAHLUNG
            - Zweck: Buchungsjournal

            ## BETR.PROTOKOLL.FEP

            - Filter: Form=BETR, Extension=PROTOKOLL, Report=FEP
            - Beispiel: Fehlerprotokoll Nachtlauf
            - Job: NACHT01, Uhrzeit 03:45
            - Empfänger: RECHENZENTRUM BETRIEB
            - Zweck: Fehlerprotokoll Nachtlauf

            ## ZAHL.LASTRUECK.LSR

            - Filter: Form=ZAHL, Extension=LASTRUECK, Report=LSR
            - Beispiel: Lastschriftrueckgaben
            - Job: LAST01, Uhrzeit 09:40
            - Empfänger: FACHBEREICH ZAHLUNG
            - Zweck: Lastschriftrueckgaben

            ## KRED.ZINSEN.

            - Filter: Form=KRED, Extension=ZINSEN, Report=
            - Beispiel: Zinsabrechnung
            - Job: ZINS01, Uhrzeit 05:50 (selten)
            - Empfänger: FACHBEREICH KREDIT
            - Zweck: Zinsabrechnung

            ## FORD.MAHNUNG.MA2

            - Filter: Form=FORD, Extension=MAHNUNG, Report=MA2
            - Beispiel: Mahnliste Stufe 2
            - Job: MAHN02, Uhrzeit 06:35 (selten)
            - Empfänger: FORDERUNGSMANAGEMENT
            - Zweck: Mahnliste Stufe 2

            ## PERS.KOSTEN.PKL

            - Filter: Form=PERS, Extension=KOSTEN, Report=PKL
            - Beispiel: Personalkostenliste
            - Job: PERS01, Uhrzeit 04:20 (selten)
            - Empfänger: PERSONALABTEILUNG
            - Zweck: Personalkostenliste

            ## CTRL.STATISTIK.WOCHE

            - Filter: Form=CTRL, Extension=STATISTIK, Report=WOCHE
            - Beispiel: Wochenstatistik
            - Job: STATW01, Uhrzeit 23:00 (einmal in der Woche)
            - Empfänger: CONTROLLING
            - Zweck: Wochenstatistik

            ## Abgesuchte Ausschnitte

            Die letzten 7 Tage, jeder Tag einzeln, jeweils ganz gelesen.
            """;

    @TempDir
    Path home;

    private AppContext context;
    private FakeBetaViewServer fake;
    private ExecutorService background;
    private BetaViewSession session;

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
        Turn turn = ask(QUESTION, null);
        String list = turn.typeList().toUpperCase(Locale.ROOT);
        assertThat(String.join("\n", turn.events.using)).contains("BetaView: sucht Listen");
        List<String> sections = List.of(list.split("\n#+ "));
        // Je Typ Empfänger (aus dem gelesenen Beispiel), Jobname und Uhrzeit (aus der Verdichtung).
        TYPES.forEach((report, facts) -> {
            if (SMALL && !SMALL_TYPES.contains(report)) {
                return;
            }
            assertThat(list).as("Typ " + report + " in der Typenliste").contains(report);
            String section = sections.stream().filter(part -> part.lines().findFirst().orElse("").contains(report))
                    .findFirst().orElse("");
            assertThat(section.lines().findFirst().orElse("")).as("Überschrift form.extension.report (3b)")
                    .containsPattern("[A-Z]+\\.[A-Z]+\\.[A-Z0-9]*").doesNotContain("|");
            assertThat(section).as("Empfänger des Typs " + report + " aus seinem gelesenen Beispiel")
                    .contains(facts[0]);
            assertThat(section).as("Job und Uhrzeit des Typs " + report).contains(facts[1], facts[2]);
        });
        assertThat(list).as("abgesuchte Ausschnitte").contains(BetaViewChatTools.SEARCHED.toUpperCase(Locale.ROOT));
        // Am Ende der Frage bleibt kein Reiter des Chats beim Server stehen (das Schließen läuft in der Warteschlange).
        assertThat(session.openTabs().get(WAIT_SECONDS, TimeUnit.SECONDS)).isEmpty();
    }

    @Test
    void theDailyScheduleComesFromTheTypeListWithoutSearchingAgain() throws Exception {
        Turn turn = ask(DAY_QUESTION, TYPE_LIST);
        assertThat(String.join("\n", turn.events.using)).as("keine erneute Suche")
                .doesNotContain("BetaView: sucht");
        assertThat(turn.calls(BetaViewChatTools.SEARCH)).as("kein " + BetaViewChatTools.SEARCH + " im Verlauf")
                .isEmpty();
        String answer = turn.events.completed.toUpperCase(Locale.ROOT);
        for (String recipient : List.of("RECHENZENTRUM BETRIEB", "PERSONALABTEILUNG", "FACHBEREICH ZAHLUNG",
                "FACHBEREICH KREDIT", "FORDERUNGSMANAGEMENT", "CONTROLLING")) {
            assertThat(answer).as("Empfänger " + recipient).contains(recipient);
        }
        // Zeitliche Reihenfolge: Nachtlauf vor Mahnungen vor Buchungen am Tag vor der Tagesstatistik am Abend.
        List<Integer> order = new ArrayList<>();
        for (String time : List.of("01:15", "06:30", "09:40", "22:15")) {
            assertThat(answer).as("Uhrzeit " + time).contains(time);
            order.add(answer.indexOf(time));
        }
        assertThat(order).as("Uhrzeiten in zeitlicher Reihenfolge").isSorted();
    }

    @Test
    void twoGenerationsOfATypeAreComparedThroughATargetedSearch() throws Exception {
        Turn turn = ask(COMPARE_QUESTION, TYPE_LIST);
        List<AiChat.ToolCall> searches = turn.calls(BetaViewChatTools.SEARCH);
        // Verlangt ist das Ergebnis, nicht der Weg (zeilen=true ist nur ein Mittel): auf den Typ eingegrenzt gesucht,
        // zwei verschiedene Exemplare gelesen und beide Zahlen der Attrappe genannt.
        assertThat(searches).as("Suche auf den Typ eingegrenzt (Form und Report)")
                .anyMatch(call -> call.argumentsJson().contains(FakeBetaViewServer.MAHNUNG_STUFE_1)
                        && call.argumentsJson().contains(DUNNING_FORM));
        assertThat(turn.calls(BetaViewChatTools.READ).stream()
                .map(call -> HIT.matcher(call.argumentsJson()).results().map(m -> m.group(1)).findFirst().orElse(""))
                .filter(hit -> !hit.isEmpty()).distinct()).as("zwei verschiedene Exemplare gelesen")
                .hasSizeGreaterThanOrEqualTo(2);
        int newest = FakeBetaViewServer.DUNNING_OPEN;
        int before = newest - FakeBetaViewServer.DUNNING_STEP;
        assertThat(turn.events.completed).as("der Unterschied, den die Attrappe vorgibt: offene Posten")
                .contains(String.valueOf(newest), String.valueOf(before));
    }

    /** Ein Chat-Turn mit Werkzeugen und Schreibumgebung; {@code typeList} liegt vorher als Dokument im Chat. */
    private Turn ask(String question, String typeList) throws Exception {
        String model = System.getProperty("chat.live.model", "gemma4:12b");
        String contextTokens = System.getProperty("chat.live.context", "32768");
        context = TerminalMaskFixture.runtime(home, """
                  ai:
                    provider: ollama
                    base-url: %s
                    chat-model: %s
                    context-tokens: %s
                """.formatted(System.getProperty("chat.live.ollama"), model, contextTokens));
        Workspace workspace = TerminalMaskFixture.workspace(context);
        LocalDateTime now = LocalDateTime.now();
        List<FakeBetaViewServer.Doc> docs = FakeBetaViewServer.manyTypes(now.toLocalDate());
        if (SMALL && typeList == null) {
            java.time.format.DateTimeFormatter day = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");
            List<String> days = java.util.stream.IntStream.range(0, DAYS)
                    .mapToObj(back -> now.toLocalDate().minusDays(back).format(day)).toList();
            docs = docs.stream().filter(doc -> SMALL_TYPES.contains(doc.report())
                    && days.contains(doc.timestamp().substring(0, doc.timestamp().indexOf(' ')))).toList();
        }
        fake = new FakeBetaViewServer(docs).pageLimit(PAGE)
                .now(now.toLocalDate().atTime(23, 59));
        background = Executors.newVirtualThreadPerTaskExecutor();
        session = new BetaViewSessions(new HttpBetaViewServer(HttpClientFactory.direct(),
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

        // Schreibumgebung an (Schalter „Schreiben“): die Typenliste ist ein Dokument-Artefakt des Chats.
        ChatStore chats = new ChatStore(() -> home.resolve("data").resolve(ChatStore.FOLDER));
        Path folder = chats.folder(new ChatNode("betaview", null, null));
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);
        if (typeList != null) {
            store.createDocument(folder, chat.id(), BetaViewChatTools.TYPE_LIST, typeList, ChatArtifact.Origin.AI);
        }
        DocumentChatTools writing = new DocumentChatTools(store, folder, chat.id(), () -> null, artifact -> { });

        TerminalMaskFixture.Recording port = new TerminalMaskFixture.Recording(workspace.aiChat());
        TerminalMaskFixture.Events events = new TerminalMaskFixture.Events();
        new ChatTurn(workspace, port, model, null, List.of(), question, null, area, events, Runnable::run)
                .withToolset(tools, system).writing(writing)
                // Wie in der App bei Ollama: Kontextlänge bekannt, und eine zu lange Anfrage geht nie still gekürzt raus.
                .budget(com.aresstack.spaceharvester.app.runtime.ModelBudget.chat(Integer.valueOf(contextTokens), null,
                        null))
                .truncatesSilently(true).start();
        boolean finished = events.done.await(30, TimeUnit.MINUTES);

        Turn turn = new Turn(port, events, store, folder, chat.id());
        System.out.println("[live] Frage: " + question);
        System.out.println("[live] Modell " + model + ", Kontext " + contextTokens + ", Anfragen "
                + port.requests.size() + ", Werkzeuge " + events.using);
        System.out.println("[live] Typenliste:\n" + turn.typeList());
        System.out.println("[live] Antwort: " + events.completed + (events.failed == null ? ""
                : " / Fehler: " + events.failed));
        assertThat(finished).isTrue();
        assertThat(events.failed).isNull();
        return turn;
    }

    /** Was ein Turn hinterlassen hat. */
    private record Turn(TerminalMaskFixture.Recording port, TerminalMaskFixture.Events events, ChatArtifactStore store,
                        Path folder, String chatId) {

        String typeList() {
            return store.list(folder, chatId).stream().filter(d -> d.title().contains("Typenliste"))
                    .map(ChatArtifact::content).findFirst().orElse("");
        }

        /** Die Werkzeugaufrufe des Modells mit diesem Namen, aus allen Anfragen, ohne Wiederholungen. */
        List<AiChat.ToolCall> calls(String tool) {
            Map<String, AiChat.ToolCall> calls = new LinkedHashMap<>();
            for (AiChat.Request request : port.requests) {
                for (AiChat.Message message : request.messages()) {
                    if (message.toolCalls() != null) {
                        message.toolCalls().stream().filter(call -> tool.equals(call.name()))
                                .forEach(call -> calls.putIfAbsent(call.id() + call.argumentsJson(), call));
                    }
                }
            }
            return List.copyOf(calls.values());
        }
    }
}
