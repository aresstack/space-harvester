package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.application.knowledge.KnowledgeGraph;
import com.aresstack.spaceharvester.application.knowledge.PageStatements;
import com.aresstack.spaceharvester.application.knowledge.ParsedStatements;
import com.aresstack.spaceharvester.application.knowledge.StatementAnalysisJobs;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.standing.PageStanding;
import com.aresstack.spaceharvester.application.standing.ReadingList;
import com.aresstack.spaceharvester.application.standing.ReadingReason;
import com.aresstack.spaceharvester.application.standing.SentenceText;
import com.aresstack.spaceharvester.application.standing.Standing;
import com.aresstack.spaceharvester.application.standing.StandingBasis;
import com.aresstack.spaceharvester.application.standing.StandingReason;
import com.aresstack.spaceharvester.application.standing.StatementKind;
import com.aresstack.spaceharvester.application.standing.StatementStanding;
import com.aresstack.spaceharvester.application.standing.StatusQuoEntry;
import com.aresstack.spaceharvester.application.standing.StatusQuoView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Angelo 28.11.2026: Fehlt eine Analyse, fragt der Chat „Indexieren / Nicht jetzt“; „Nicht jetzt“ ist kein Fehler und
 * keine Sperre, „Indexieren“ wartet nicht, ein späterer Aufruf liefert Ergebnis oder Fortschritt.
 */
class AreaAnalysisChatToolsTest {

    private final FakeArea area = new FakeArea();
    private final List<String> asked = new ArrayList<>();
    private final List<Boolean> answers = new ArrayList<>();
    private final AreaAnalysisChatTools tools = new AreaAnalysisChatTools(null, area, (title, description) -> {
        asked.add(title + ": " + description);
        return answers.removeFirst();
    });

    @AfterEach
    void forget() {
        AreaAnalysisChatTools.forgetIndexed();
    }

    @Test
    void missingAnalysesAreOfferedAndNotNowIsNoErrorAndNoLock() {
        area.coverage = new StatementAnalysisJobs.Coverage(1, 3, 1, 0, 0);

        answers.add(false);
        String declined = run(AreaAnalysisChatTools.STATUS_QUO, "{}");
        assertThat(declined).isEqualTo(AreaAnalysisChatTools.DECLINED).contains("kein Fehler")
                .contains("nicht von dir aus erneut");
        assertThat(asked).singleElement().asString().startsWith(AreaAnalysisChatTools.CONSENT_TITLE)
                .contains("4 Seiten von 5").contains("Space DEV");
        assertThat(area.indexed).isZero();

        // Der Benutzer will es später doch: dieselbe Rückfrage, kein Nein von früher.
        answers.add(true);
        String started = run(AreaAnalysisChatTools.READING_LIST, "{}");
        assertThat(asked).hasSize(2);
        assertThat(area.indexed).isEqualTo(1);
        assertThat(started).contains("zugestimmt").contains("angestoßen").contains("warte nicht");

        // Während der Auftrag läuft: Fortschritt, keine Rückfrage.
        area.indexing = true;
        area.coverage = new StatementAnalysisJobs.Coverage(3, 2, 0, 1, 0);
        assertThat(run(AreaAnalysisChatTools.STATUS_QUO, "{}"))
                .isEqualTo("Noch nicht fertig: Die Analyse des Bereichs läuft, 3 von 5 Seiten sind analysiert (60 %). "
                        + "Das ist kein Fehler; später dasselbe Werkzeug erneut aufrufen.");
        assertThat(asked).hasSize(2);

        // Fertig: das Ergebnis.
        area.indexing = false;
        area.coverage = new StatementAnalysisJobs.Coverage(5, 0, 0, 1, 0);
        assertThat(run(AreaAnalysisChatTools.STATUS_QUO, "{}")).startsWith("Status quo des Bereichs: 2 Aussagen")
                .contains("- 1. [gilt] „Der Sachbearbeiter muss den Antrag prüfen.“ – Aussage: Der Sachbearbeiter "
                        + "prüfen (Seite wiki/1 „Antrag“)")
                .contains("- 2. [überholt]");
        assertThat(area.delivered).containsExactly(new PageKey("wiki", "1"));
    }

    @Test
    void afterIndexingWhatIsStillMissingComesWithANoteUntilAskedAgain() {
        area.coverage = new StatementAnalysisJobs.Coverage(0, 2, 0, 0, 0);
        answers.add(true);
        run(AreaAnalysisChatTools.READING_LIST, "{}");

        area.coverage = new StatementAnalysisJobs.Coverage(1, 1, 0, 0, 0);
        assertThat(run(AreaAnalysisChatTools.READING_LIST, "{\"thema\":\"Antrag\"}"))
                .startsWith("Hinweis: Nur 1 von 2 Seiten haben eine aktuelle Analyse")
                .contains("Leseempfehlung des Bereichs zum Thema „Antrag“: 1 Seite; häufigste Begriffe: Antrag")
                .contains("1. wiki/1 „Antrag“ – 7 Punkte (2 geltende Aussagen +4; 3 Erwähnungen des Themas +3; "
                        + "1 häufige Begriffe (Antrag) +1)")
                // Ein häufiger Begriff, der auf keiner gezeigten, freigegebenen Seite steht, geht nicht hinaus.
                .doesNotContain("Geheimprojekt");
        assertThat(area.topic).isEqualTo("Antrag");
        assertThat(asked).hasSize(1);

        answers.add(false);
        assertThat(run(AreaAnalysisChatTools.READING_LIST, "{\"indexieren\":true}"))
                .isEqualTo(AreaAnalysisChatTools.DECLINED);
        assertThat(asked).hasSize(2);
    }

    @Test
    void anAreaTheCatalogDoesNotKnowYetCanStillBeIndexed() {
        area.coverage = new StatementAnalysisJobs.Coverage(0, 0, 0, 0, 0);
        answers.add(true);

        assertThat(run(AreaAnalysisChatTools.STATUS_QUO, "{}")).contains("angestoßen");
        assertThat(asked).singleElement().asString().contains("noch nicht analysiert");
        area.indexing = true;
        assertThat(run(AreaAnalysisChatTools.STATUS_QUO, "{}")).isEqualTo(AreaAnalysisChatTools.RUNNING_UNKNOWN);
        area.indexing = false;
        assertThat(run(AreaAnalysisChatTools.STATUS_QUO, "{}")).isEqualTo(AreaAnalysisChatTools.NOTHING_TO_ANALYZE);
    }

    @Test
    void pagesThatCannotBeReleasedStayOut() {
        area.coverage = new StatementAnalysisJobs.Coverage(2, 0, 0, 0, 0);
        area.releasable = false;

        assertThat(run(AreaAnalysisChatTools.STATUS_QUO, "{}")).doesNotContain("Sachbearbeiter")
                .contains("2 Aussagen von Seiten, die nicht für die KI freigegeben werden konnten");
    }

    @Test
    void theToolsAreOfferedNextToTheAreaTools() {
        assertThat(tools.definitions()).extracting(AiChat.Tool::name)
                .containsExactly(AreaAnalysisChatTools.STATUS_QUO, AreaAnalysisChatTools.READING_LIST);
        assertThat(new AreaAnalysisChatTools(null, null, (t, d) -> true)
                .run(new AiChat.ToolCall("1", AreaAnalysisChatTools.STATUS_QUO, "{}")))
                .isEqualTo(AreaAnalysisChatTools.NO_AREA);
    }

    private String run(String tool, String arguments) {
        return tools.run(new AiChat.ToolCall("1", tool, arguments));
    }

    private static final class FakeArea implements AreaAnalysisChatTools.Area {
        StatementAnalysisJobs.Coverage coverage;
        boolean indexing;
        int indexed;
        boolean releasable = true;
        String topic;
        final List<PageKey> delivered = new ArrayList<>();

        @Override
        public String key() {
            return "wiki/DEV";
        }

        @Override
        public String label() {
            return "Space DEV der Quelle wiki";
        }

        @Override
        public StatementAnalysisJobs.Coverage coverage() {
            return coverage;
        }

        @Override
        public boolean indexing() {
            return indexing;
        }

        @Override
        public void index() {
            indexed++;
        }

        @Override
        public StatusQuoView statusQuo(BooleanSupplier cancelled) {
            Map<Standing, Integer> counts = new EnumMap<>(Standing.class);
            counts.put(Standing.GILT, 1);
            counts.put(Standing.UEBERHOLT, 1);
            return new StatusQuoView(List.of(entry("s0", Standing.GILT), entry("s1", Standing.UEBERHOLT)), List.of(),
                    List.of(), counts, counts, List.of());
        }

        @Override
        public ReadingList readingList(String topic, BooleanSupplier cancelled) {
            this.topic = topic;
            return new ReadingList(topic, List.of("Antrag", "Geheimprojekt"), Instant.parse("2026-11-01T00:00:00Z"), List.of(
                    new ReadingList.Recommendation(page(), 7, List.of(
                            new ReadingList.Part(ReadingReason.CURRENT_STATEMENTS, 2, 4, List.of()),
                            new ReadingList.Part(ReadingReason.TOPIC_MENTIONS, 3, 3, List.of()),
                            new ReadingList.Part(ReadingReason.TOP_TERMS, 1, 1, List.of("Antrag"))),
                            new PageStanding(page(), Map.of(), Map.of(), Standing.GILT, StandingBasis.STATEMENTS,
                                    StandingReason.MAJORITY, List.of(), null))));
        }

        @Override
        public Map<String, SentenceText> sentences(List<StatusQuoEntry> entries) {
            return Map.of("wiki/1#s0.v1", new SentenceText("Der Sachbearbeiter muss den Antrag prüfen.", null, 0, 42,
                    36, 42, false));
        }

        @Override
        public Optional<String> deliver(PageKey page) {
            if (!releasable) {
                return Optional.empty();
            }
            if (!delivered.contains(page)) {
                delivered.add(page);
            }
            return Optional.of("Antrag");
        }

        private static KnowledgeGraph.PageRef page() {
            return new KnowledgeGraph.PageRef(new PageKey("wiki", "1"), "DEV", "Antrag", PageStatements.State.CURRENT,
                    null);
        }

        private static StatusQuoEntry entry(String sentence, Standing standing) {
            ParsedStatements.Statement statement = new ParsedStatements.Statement("wiki/1#" + sentence + ".v1", 0, 36,
                    42, "prüfen", "prüfen", ParsedStatements.Voice.ACTIVE, ParsedStatements.Clause.MAIN, true,
                    List.of(), Set.of());
            return new StatusQuoEntry(page(), statement, StatementKind.ACTION, "Der Sachbearbeiter", "sachbearbeiter",
                    null, ParsedStatements.Quality.PLAUSIBLE, new StatementStanding(standing, StandingBasis.FEATURES,
                    StandingReason.TEMPORALITY_GILT), null, false);
        }
    }
}
