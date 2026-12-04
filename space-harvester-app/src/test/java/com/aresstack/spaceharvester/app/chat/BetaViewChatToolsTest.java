package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.deck.betaview.BetaViewProfile;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSession;
import com.aresstack.spaceharvester.deck.betaview.BetaViewSessions;
import com.aresstack.spaceharvester.deck.betaview.ConnectionState;
import com.aresstack.spaceharvester.deck.betaview.DocumentTab;
import com.aresstack.spaceharvester.deck.betaview.http.FakeBetaViewServer;
import com.aresstack.spaceharvester.deck.betaview.http.HttpBetaViewServer;
import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Die BetaView-Werkzeuge des Chats gegen die Attrappe: Texte für das Modell, Verdichten, Aufräumen am Ende der Frage. */
class BetaViewChatToolsTest {

    private static final long WAIT_SECONDS = 20;
    /** Obergrenze der Regeln in Zeichen: Sie gehen bei jeder Frage im BetaView-Bereich mit (Abnahme ADR 0054). */
    private static final int RULES_MAX = 1500;
    private static final String DAY = "\"zeitraum\":\"datum\",\"von\":\"01.12.2026\",\"bis\":\"01.12.2026\"";

    private FakeBetaViewServer fake;
    private ExecutorService background;
    private BetaViewSession session;
    private BetaViewChatTools tools;
    private int calls;

    @BeforeEach
    void connect() throws Exception {
        connect(new FakeBetaViewServer(FakeBetaViewServer.archive()));
    }

    private void connect(FakeBetaViewServer server) throws Exception {
        if (fake != null) {
            background.close();
            fake.close();
        }
        fake = server;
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
        tools = new BetaViewChatTools(session, () -> session, FakeBetaViewServer.FAVORITE, "de",
                "Favorit " + FakeBetaViewServer.FAVORITE);
    }

    @AfterEach
    void stop() {
        background.close();
        fake.close();
    }

    private String run(String tool, String arguments) {
        return tools.run(new AiChat.ToolCall(String.valueOf(++calls), tool, arguments));
    }

    private List<String> tabs() throws Exception {
        return session.openTabs().get(WAIT_SECONDS, TimeUnit.SECONDS).stream().map(DocumentTab::title).toList();
    }

    @Test
    void theOverviewNamesTheTypeTheMaskOfTheServerAndTheKnownPatterns() {
        String overview = run(BetaViewChatTools.OVERVIEW, "{}");
        assertThat(overview).contains("Ein Listentyp ist Form + Extension + Report", "Gespeicherte Suchen (0)",
                "Auswahlmaske des Favoriten " + FakeBetaViewServer.FAVORITE,
                "- EXTENSION „Extension“ (Vorgabe *)",
                "- timeunit „Einheit“ (select, Vorgabe days): days = Tage; hours = Stunden; minutes = Minuten",
                "% für genau eines", "Zeiträume", "Bekannte Muster dieser Installation",
                "APZF – Produktion (Format)", "BKnnBANK", "Report BA001 – Protokolle Ladeprogramm, Typen: A – PROTOKOLL",
                "%<Nummer>*", "APABBBNK", "zuerst über den Zeitraum, dann über Anfangsstücke der Extension");
        assertThat(overview).as("das Vorgehen steht im Überblick").contains("Vorgehen:", "Listentypen finden (Stufe 1)",
                "Die Typenliste ist das Dokument „" + BetaViewChatTools.TYPE_LIST + "“",
                "ohne gelesenes Beispiel ist ein Typ nicht fertig");
    }

    @Test
    void withATypeListInTheChatTheOverviewPointsThereFirstInsteadOfOfferingPatterns(@TempDir Path home) {
        ChatStore chats = new ChatStore(() -> home.resolve(ChatStore.FOLDER));
        Path folder = chats.folder(new ChatNode("betaview", null, null));
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        ChatArtifactStore store = new ChatArtifactStore(chats);
        DocumentChatTools writing = new DocumentChatTools(store, folder, chat.id(), () -> null, artifact -> { });
        tools.documents(writing);
        assertThat(run(BetaViewChatTools.OVERVIEW, "{}")).as("ohne Typenliste wie bisher")
                .contains("Bekannte Muster dieser Installation").doesNotContain("Die Typenliste gibt es schon");

        store.createDocument(folder, chat.id(), BetaViewChatTools.TYPE_LIST,
                "# BetaView-Typenliste\n\n## FORD.MAHNUNG.MA1 Mahnliste Stufe 1\n\nForm FORD, Extension MAHNUNG.",
                ChatArtifact.Origin.AI);
        String overview = run(BetaViewChatTools.OVERVIEW, "{}");
        assertThat(overview.lines().skip(1).findFirst().orElse("")).as("an erster Stelle die Typenliste")
                .startsWith("Die Typenliste gibt es schon, Dokument D1 „" + BetaViewChatTools.TYPE_LIST + "“");
        assertThat(overview).as("mit Gliederung und Weg zu den Filterwerten")
                .contains("## FORD.MAHNUNG.MA1 Mahnliste Stufe 1", "mit Form, Extension, Report und dem Titel seines Beispiels",
                        DocumentChatTools.READ + " ohne abschnitt");
        assertThat(overview).as("keine Beispielmuster, mit denen das Modell am Typ vorbeisucht")
                .doesNotContain("Bekannte Muster dieser Installation", "APZF – Produktion (Format)");
    }

    @Test
    void aSearchShowsTheFilterTheRowsReadAndTheHitIds() {
        String found = run(BetaViewChatTools.SEARCH, "{" + DAY + ",\"empfaenger\":\"CONTROL*\",\"zeilen\":true}");
        assertThat(found).contains("Suche S1", "Zeitraum 01.12.2026 bis 01.12.2026", "Empfänger CONTROL*",
                "Gelesen: 1 Zeile", "außerhalb der Tabelle: (keiner)",
                "S1-1 | 01.12.2026 22:15 | Statistik Tageslauf");
        assertThat(found).doesNotContain("open.action", "index=");
    }

    @Test
    void theTextOutsideTheTableIsPassedOnAsItIs() {
        fake.pageLimit(5);
        String found = run(BetaViewChatTools.SEARCH, "{\"zeilen\":true}");
        assertThat(found).contains("Gelesen: 5 Zeilen", "außerhalb der Tabelle: „Treffer 1 - 5 von 12“, „weiter“");
    }

    @Test
    void aSearchIsCondensedByListTypeWithValueCountsAndNewestGeneration() throws Exception {
        connect(new FakeBetaViewServer(FakeBetaViewServer.manyTypes(java.time.LocalDate.of(2026, 12, 3)))
                .pageLimit(40));
        String found = run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"03.12.2026\"}");
        assertThat(found).contains("Suche S1", "Gelesen: 30 Zeilen", "außerhalb der Tabelle: „Treffer 1 - 30 von 30“",
                "Ganz gelesen: Die Seite nennt 30, gelesen sind 30.",
                "- Form: 4 verschiedene: ZAHL ×26", "- Extension: ",
                "BELEG ×14", "Gruppen über Form, Extension, Report (der Listentyp", "8 Gruppen",
                "ZAHL.BELEG.BUB · 14 Treffer · 03.12.2026 07:05 bis 03.12.2026 16:50 · Jobname BUCHB01 · Beispiel: S1-",
                "neueste Generation");
        assertThat(found).doesNotContain("open.action");

        String byJob = run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"03.12.2026\","
                + "\"verdichten_nach\":[\"Jobname\"]}");
        assertThat(byJob).contains("Suche S2", "Gruppen über Jobname: 8 Gruppen", "BUCHB01 · 14 Treffer");
    }

    @Test
    void rulesAndDefinitionsStaySmallBecauseTheyGoWithEveryQuestion() {
        int rules = String.join("\n", BetaViewChatTools.rules()).length();
        int definitions = tools.definitions().stream()
                .mapToInt(t -> t.name().length() + t.description().length() + t.parametersSchemaJson().length()).sum();
        System.out.println("[größe] Regeln " + rules + " Zeichen, Werkzeugdefinitionen " + definitions + " Zeichen");
        assertThat(rules).isLessThan(RULES_MAX);
    }

    @Test
    void theTimeOfAGroupIsItsClockTimeWithinOneDay() {
        assertThat(BetaViewChatTools.when("03.12.2026 07:05", "03.12.2026 16:50")).isEqualTo("Uhrzeit 07:05 bis 16:50");
        assertThat(BetaViewChatTools.when("03.12.2026 06:30", "03.12.2026 06:30")).isEqualTo("Uhrzeit 06:30");
        assertThat(BetaViewChatTools.when("01.12.2026 06:30", "03.12.2026 06:30"))
                .isEqualTo("01.12.2026 06:30 bis 03.12.2026 06:30");
        assertThat(BetaViewChatTools.when("", "")).isEmpty();
    }

    @Test
    void twoGenerationsOfATypeReadDifferentPages() throws Exception {
        connect(new FakeBetaViewServer(FakeBetaViewServer.manyTypes(java.time.LocalDate.of(2026, 12, 3)))
                .pageLimit(40).now(java.time.LocalDateTime.of(2026, 12, 3, 23, 59)));
        String found = run(BetaViewChatTools.SEARCH, "{\"form\":\"FORD\",\"extension\":\"MAHNUNG\","
                + "\"report\":\"MA1\",\"zeilen\":true}");
        assertThat(found).contains("S1-1 | 03.12.2026", "S1-2 | 02.12.2026");
        assertThat(run(BetaViewChatTools.READ, "{\"treffer\":\"S1-1\"}")).contains("OFFENE POSTEN       312",
                "Exemplar: Datum 03.12.2026 · Uhrzeit 06:30 · Form FORD · Extension MAHNUNG · Report MA1 · Jobname MAHN01");
        assertThat(run(BetaViewChatTools.READ, "{\"treffer\":\"S1-2\"}")).contains("OFFENE POSTEN       301",
                "Exemplar: Datum 02.12.2026 · Uhrzeit 06:30");
    }

    @Test
    void aSearchThatHitsExactlyOneTypeShowsItsGenerationsWithoutZeilen() throws Exception {
        // Architekt 04.12.2026: Bei genau einem Typ gibt es nichts zu verdichten; die Generationen kommen einzeln.
        connect(new FakeBetaViewServer(FakeBetaViewServer.manyTypes(java.time.LocalDate.of(2026, 12, 3)))
                .pageLimit(40).now(java.time.LocalDateTime.of(2026, 12, 3, 23, 59)));
        String found = run(BetaViewChatTools.SEARCH, "{\"form\":\"FORD\",\"extension\":\"MAHNUNG\","
                + "\"report\":\"MA1\",\"zeitraum\":\"letzte_7_tage\"}");
        assertThat(found).contains("Spalten: Kennung | ", "S1-1 | 03.12.2026", "S1-2 | 02.12.2026", "Ganz gelesen.")
                .doesNotContain("Gruppen über")
                .as("was die Trefferliste nicht enthält").contains("nicht ihren Inhalt", "ohne Lesen kannst du nichts "
                        + "über Unterschiede sagen");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"03.12.2026\"}"))
                .as("mehrere Typen bleiben verdichtet").contains("Gruppen über").doesNotContain("nicht ihren Inhalt");
    }

    @Test
    void completenessIsNeverSilentlyAssumed() {
        assertThat(BetaViewChatTools.completeness(List.of("Treffer 1 - 30 von 30"), 30))
                .isEqualTo(BetaViewChatTools.Completeness.COMPLETE);
        assertThat(BetaViewChatTools.completeness(List.of("Treffer 1 - 40 von 59"), 40))
                .isEqualTo(BetaViewChatTools.Completeness.INCOMPLETE);
        assertThat(BetaViewChatTools.completeness(List.of("Seite 1 von 3"), 40))
                .as("Seite n von m mit m > 1").isEqualTo(BetaViewChatTools.Completeness.INCOMPLETE);
        assertThat(BetaViewChatTools.completeness(List.of("Seite 1 von 1"), 40))
                .isEqualTo(BetaViewChatTools.Completeness.COMPLETE);
        assertThat(BetaViewChatTools.completeness(List.of("weiter"), 40))
                .as("Weiter-Verweis ohne Zahl").isEqualTo(BetaViewChatTools.Completeness.INCOMPLETE);
        assertThat(BetaViewChatTools.completeness(List.of("»"), 40)).isEqualTo(BetaViewChatTools.Completeness.INCOMPLETE);
        assertThat(BetaViewChatTools.completeness(List.of("Next page"), 40))
                .isEqualTo(BetaViewChatTools.Completeness.INCOMPLETE);
        assertThat(BetaViewChatTools.completeness(List.of(), 40)).isEqualTo(BetaViewChatTools.Completeness.UNKNOWN);
        assertThat(BetaViewChatTools.completeness(List.of("mehr"), 40))
                .as("ein Text ohne Zahl und Blättern").isEqualTo(BetaViewChatTools.Completeness.UNKNOWN);
    }

    @Test
    void aPageWithoutCountOrPagingTextSaysSoInsteadOfClaimingCompleteness() {
        // Der ursprüngliche Bestand zeigt unter einer ganz passenden Trefferliste keinen Zähltext.
        String found = run(BetaViewChatTools.SEARCH, "{" + DAY + "}");
        assertThat(found).contains("außerhalb der Tabelle: (keiner)",
                "Ob dieser Ausschnitt ganz gelesen ist, zeigt die Seite nicht.").doesNotContain("Ganz gelesen");
        fake.pageLimit(5);
        assertThat(run(BetaViewChatTools.SEARCH, "{}")).contains("NICHT GANZ GELESEN");
    }

    @Test
    void anIncompleteCutOffersItsPartsAsReadySearches() throws Exception {
        connect(new FakeBetaViewServer(FakeBetaViewServer.manyTypes(java.time.LocalDate.of(2026, 12, 3)))
                .pageLimit(40));
        String week = run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"02.12.2026\","
                + "\"bis\":\"03.12.2026\"}");
        assertThat(week).contains("„Treffer 1 - 40 von 59“", "NICHT GANZ GELESEN: Die Seite nennt 59, gelesen sind 40", "Teile zum Weitersuchen",
                "je Tag zeitraum datum mit von = bis = 03.12.2026, 02.12.2026.");

        fake.pageLimit(10);
        String day = run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"03.12.2026\"}");
        assertThat(day).contains("extension B*", "extension K*", "weitere Anfangsstücke der Extension");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"03.12.2026\"}"
                .replace("}", ",\"zeilen\":true}"))).doesNotContain("Teile zum Weitersuchen");
    }

    @Test
    void afterADayOfAnIncompletePeriodTheRemainingDaysAreNamedUntilNoneIsLeft() throws Exception {
        connect(new FakeBetaViewServer(FakeBetaViewServer.manyTypes(java.time.LocalDate.of(2026, 12, 3)))
                .pageLimit(40));
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"01.12.2026\","
                + "\"bis\":\"03.12.2026\"}")).contains("NICHT GANZ GELESEN").doesNotContain("NOCH OFFEN");
        assertThat(tools.unfinished()).as("ohne Schreibumgebung nie etwas offen").isEmpty();
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"03.12.2026\"}"))
                .contains("NOCH OFFEN aus dem gefragten Zeitraum (2 Tage): 02.12.2026, 01.12.2026.",
                        "Beispiele liest du erst, wenn kein Tag mehr offen ist");
        assertThat(run(BetaViewChatTools.READ, "{\"treffer\":\"S2-1\"}"))
                .contains("NOCH OFFEN aus dem gefragten Zeitraum (2 Tage)");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"01.12.2026\"}"))
                .contains("NOCH OFFEN aus dem gefragten Zeitraum (1 Tag): 02.12.2026.");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"02.12.2026\"}"))
                .contains("Alle Tage des gefragten Zeitraums sind jetzt einzeln gesucht.").doesNotContain("NOCH OFFEN");
        String read = run(BetaViewChatTools.READ, "{\"treffer\":\"S2-1\"}");
        assertThat(read).doesNotContain("NOCH OFFEN").contains("NOCH ZU LESEN (")
                .as("das gelesene Beispiel ist erledigt").doesNotContain("S2-1 (");

    }

    @Test
    void untilEveryExampleIsReadTheOutputNamesTheUnreadOnes() throws Exception {
        connect(new FakeBetaViewServer(FakeBetaViewServer.manyTypes(java.time.LocalDate.of(2026, 12, 3)))
                .pageLimit(40));
        String day = run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"03.12.2026\"}");
        assertThat(day).as("der Typ so, wie die Überschrift in der Typenliste lautet")
                .contains("FORD.MAHNUNG.MA1 · ", "Überschrift eines Abschnitts der Typenliste ist der Typ, wie er hier "
                        + "am Zeilenanfang steht, etwa „## CTRL.STATISTIK.TAG“");
        assertThat(day).contains("NOCH ZU LESEN (8 Beispiele für Empfänger und Zweck in der Typenliste): S1-1 (",
                "(ZAHL.BELEG.BUB · Job BUCHB01 · Uhrzeit 07:05 bis 16:50)", "(FORD.MAHNUNG.MA1 · Job MAHN01 · Uhrzeit 06:30)");
        String first = run(BetaViewChatTools.READ, "{\"treffer\":\"S1-1\"}");
        assertThat(first).as("die Eigenschaften tragen den Empfänger").contains("Empfänger: ")
                .contains("NOCH ZU LESEN (7 Beispiele");
        // Ein späterer Ausschnitt meldet einen gelesenen Typ nicht erneut.
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"02.12.2026\"}"))
                .doesNotContain("S2-1 (");
    }

    @Test
    void openWorkIsReportedOnlyAfterTheModelWroteTheTypeListItself(@TempDir Path home) throws Exception {
        connect(new FakeBetaViewServer(FakeBetaViewServer.manyTypes(java.time.LocalDate.of(2026, 12, 3)))
                .pageLimit(40));
        ChatStore chats = new ChatStore(() -> home.resolve(ChatStore.FOLDER));
        Path folder = chats.folder(new ChatNode("betaview", null, null));
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Start", 1), 1);
        chats.save(folder, chat);
        DocumentChatTools writing = new DocumentChatTools(new ChatArtifactStore(chats), folder, chat.id(), () -> null,
                artifact -> { });
        tools.documents(writing);
        // Gezielte Frage mit breiter, unvollständiger Suche über mehrere Tage: ohne Schreiben an der Typenliste nichts.
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"01.12.2026\","
                + "\"bis\":\"03.12.2026\",\"report\":\"*\"}")).contains("NICHT GANZ GELESEN");
        assertThat(tools.unfinished()).isEmpty();

        writing.run(new AiChat.ToolCall("w1", DocumentChatTools.CREATE, "{\"titel\":\""
                + BetaViewChatTools.TYPE_LIST + "\",\"text\":\"# " + BetaViewChatTools.TYPE_LIST + "\"}"));
        assertThat(tools.unfinished()).as("Stufe 1: Typenliste angelegt, Tage offen")
                .startsWith("NOCH OFFEN aus dem gefragten Zeitraum (3 Tage)");
    }

    @Test
    void aSplitTypeNameShowsTheFiltersActuallyUsed() {
        assertThat(run(BetaViewChatTools.SEARCH, "{\"form\":\"CTRL.STATISTIK.TAG\"}"))
                .contains("Form CTRL", "Extension STATISTIK", "Report TAG").doesNotContain("Form CTRL.STATISTIK");
    }

    @Test
    void anInvalidPeriodIsRejectedWithTheValidFormsAndOnlyAMissingOneTakesTheDefault() {
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"letzte\"}"))
                .startsWith("BetaView: zeitraum letzte braucht anzahl").contains("zeitraum letzte_3_tage",
                        "Gültig: heute, gestern").doesNotContain("Suche S");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"letzte_3_tage\"}")).contains("Zeitraum letzte 3")
                .doesNotContain("BetaView: ");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"letzte_5_stunden\"}")).contains("Zeitraum letzte 5")
                .doesNotContain("BetaView: ");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"letzte_0_tage\"}"))
                .startsWith("BetaView: In letzte_0_tage muss N ab 1 sein");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"3\",\"bis\":\"T03.01.2025\"}"))
                .startsWith("BetaView: Ungültiges Datum „3“");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"woche\"}")).startsWith("BetaView: Unbekannter zeitraum");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"datum\",\"von\":\"03.12.2026\","
                + "\"bis\":\"01.12.2026\"}")).contains("liegt nach bis");
        assertThat(run(BetaViewChatTools.SEARCH, "{}")).as("fehlende Angabe: Vorgabe, und die Ausgabe nennt sie")
                .contains("Zeitraum ").doesNotContain("BetaView: ");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"letzte\",\"anzahl\":3}"))
                .contains("Zeitraum letzte 3");
    }

    @Test
    void theOverviewNamesTodayWithTheValidPeriods() {
        String today = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"));
        assertThat(run(BetaViewChatTools.OVERVIEW, "{}")).contains("Heute ist " + today + ". Zeiträume",
                "letzte (mit anzahl ab 1");
    }

    @Test
    void aWholeTypeNameInFormIsSplitIntoItsFields() {
        assertThat(BetaViewChatTools.typeFields("FORD.MAHNUNG.MA1", "", "")).containsExactly("FORD", "MAHNUNG", "MA1");
        assertThat(BetaViewChatTools.typeFields("FORD.MAHNUNG.MA1 Mahnliste Stufe 1", "MAHNUNG", ""))
                .containsExactly("FORD", "MAHNUNG", "MA1");
        assertThat(BetaViewChatTools.typeFields("KRED.ZINSEN.", "", "")).containsExactly("KRED", "ZINSEN", "");
        assertThat(BetaViewChatTools.typeFields("APZF", "BK18*", "*A")).containsExactly("APZF", "BK18*", "*A");
    }

    @Test
    void periodsGoDownToHoursAndMasksPassThrough() throws Exception {
        connect(new FakeBetaViewServer(FakeBetaViewServer.manyTypes(java.time.LocalDate.of(2026, 12, 3)))
                .now(java.time.LocalDateTime.of(2026, 12, 3, 23, 30)));
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"letzte\",\"anzahl\":2,\"einheit\":\"stunden\"}"))
                .contains("Zeitraum letzte 2 Stunden", "Gelesen: 1 Zeile", "CTRL.STATISTIK.TAG");
        assertThat(run(BetaViewChatTools.SEARCH, "{\"zeitraum\":\"heute\",\"extension\":\"PROT%KOLL\"}"))
                .contains("Extension PROT%KOLL", "BETR.PROTOKOLL.FEP", "BETR.PROTOKOLL.ARP");
    }

    @Test
    void aListPageComesWholeWithItsPropertiesAndTheOwnTabIsClosedAtTheEnd() throws Exception {
        run(BetaViewChatTools.SEARCH, "{" + DAY + "}");
        String page = run(BetaViewChatTools.READ, "{\"treffer\":\"S1-2\"}");
        assertThat(page).contains("Liste S1-2 „Mahnliste Stufe 1“ · Seite 1 von 2", "Eigenschaften:",
                "Jobname: MAHN01", "OFFENE POSTEN");
        assertThat(run(BetaViewChatTools.READ, "{\"treffer\":\"S1-2\",\"seite\":2}"))
                .contains("EMPFAENGER FORDERUNGSMANAGEMENT").doesNotContain("Eigenschaften:");
        assertThat(run(BetaViewChatTools.FIND, "{\"treffer\":\"S1-2\",\"begriff\":\"Mahnungen\"}"))
                .contains("MAHNUNGEN ERZEUGT");
        assertThat(tabs()).containsExactly("Mahnliste Stufe 1");

        tools.questionEnded();
        assertThat(tabs()).isEmpty();
    }

    @Test
    void describeNamesTheConcreteActivity() {
        run(BetaViewChatTools.SEARCH, "{" + DAY + "}");
        assertThat(tools.describe(new AiChat.ToolCall("x", BetaViewChatTools.READ, "{\"treffer\":\"S1-2\"}")))
                .isEqualTo("BetaView: liest S1-2 „Mahnliste Stufe 1“, Seite 1");
        assertThat(tools.describe(new AiChat.ToolCall("y", BetaViewChatTools.SEARCH, "{\"report\":\"MAH\"}")))
                .isEqualTo("BetaView: sucht Listen (MAH)");
    }
}
