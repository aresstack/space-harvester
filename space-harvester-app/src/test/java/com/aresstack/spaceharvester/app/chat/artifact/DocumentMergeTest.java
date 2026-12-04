package com.aresstack.spaceharvester.app.chat.artifact;

import com.aresstack.spaceharvester.ai.AiChat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Zwei Dokumente abschnittsweise zusammenführen (ADR 0057); erfundene Texte, Modell als Attrappe. */
class DocumentMergeTest {

    static final String TARGET = """
            # Gartenplan

            ## Boden

            Der Boden ist lehmig. Im Herbst kommen 20 Liter Kompost je Quadratmeter dazu.

            ## Aussaat

            Möhren säen wir im April in Reihen mit 25 Zentimetern Abstand.

            ## Werkzeug

            - Spaten
            - Rechen
            """;

    static final String SOURCE = """
            ## Boden

            Der Boden ist lehmig. Eine Bodenprobe im März zeigte einen pH-Wert von 6,5 im ganzen Beet.

            ## Bewässerung

            Gegossen wird morgens.

            | Beet | Liter |
            |---|---|
            | Möhren | 4 |

            ## Werkzeug

            - Spaten
            - Rechen
            """;

    static final String JOINED_SOIL = "Der Boden ist lehmig. Im Herbst kommen 20 Liter Kompost je Quadratmeter dazu. "
            + "Eine Bodenprobe im März zeigte einen pH-Wert von 6,5 im ganzen Beet.";

    /** Die Unteraufträge als Attrappe: Zuordnungen der Reihe nach, Paare über eine Funktion. */
    static final class Fake implements DocumentChatTools.SubTasks {
        final Deque<String> assignments = new ArrayDeque<>();
        final List<List<AiChat.Message>> assignCalls = Collections.synchronizedList(new ArrayList<>());
        final List<List<AiChat.Message>> joinCalls = Collections.synchronizedList(new ArrayList<>());
        Function<List<AiChat.Message>, String> joiner = messages -> JOINED_SOIL;
        BiPredicate<List<AiChat.Message>, String> fits = (messages, expected) -> true;
        String failure;
        volatile boolean stopped;
        final ExecutorService pool;

        Fake(int agents) {
            pool = Executors.newFixedThreadPool(agents);
        }

        @Override
        public Answer ask(List<AiChat.Message> messages) {
            if (messages.get(0).text().equals(DocumentMerge.ASSIGN_PROMPT)) {
                assignCalls.add(messages);
                return Answer.of(assignments.isEmpty() ? "" : assignments.poll());
            }
            joinCalls.add(messages);
            return failure != null ? Answer.failed(failure) : Answer.of(joiner.apply(messages));
        }

        @Override
        public boolean fits(List<AiChat.Message> messages, String expectedAnswer) {
            return fits.test(messages, expectedAnswer);
        }

        @Override
        public boolean cancelled() {
            return stopped;
        }

        @Override
        public <T> CompletableFuture<T> submit(Supplier<T> work) {
            return CompletableFuture.supplyAsync(work, pool);
        }
    }

    private final List<Fake> fakes = new ArrayList<>();

    private Fake fake(int agents) {
        Fake fake = new Fake(agents);
        fakes.add(fake);
        return fake;
    }

    @AfterEach
    void closePools() {
        fakes.forEach(fake -> fake.pool.shutdownNow());
    }

    private static DocumentMerge.Result merge(String target, String source, Fake tasks) {
        List<String> progress = new ArrayList<>();
        DocumentMerge.Result result = DocumentMerge.merge("Gartenplan", SectionDocument.parse(target), "Gartennotizen",
                SectionDocument.parse(source), tasks, progress::add);
        assertThat(progress).last().asString().contains("von");
        return result;
    }

    @Test
    void sectionsWithoutPartnerAreTakenLiterallyAndOnlyPairsGoToTheModel() {
        Fake tasks = fake(2);
        tasks.assignments.add("q1 zu a2\nq2 nach a3\nq3 zu a4");

        DocumentMerge.Result result = merge(TARGET, SOURCE, tasks);

        assertThat(tasks.joinCalls).as("nur das Paar mit zwei verschiedenen Texten").hasSize(1);
        assertThat(tasks.assignCalls.get(0).get(1).text()).as("nur die Gliederungen, kein Text")
                .contains("q2 ## Bewässerung").doesNotContain("Gegossen");
        SectionDocument doc = result.document();
        assertThat(doc.section("a2").text()).isEqualTo(JOINED_SOIL);
        SectionDocument.Section watering = doc.sections().get(3);
        assertThat(watering.heading()).isEqualTo("Bewässerung");
        assertThat(watering.text()).as("Zeichen für Zeichen").isEqualTo(SectionDocument.parse(SOURCE).sections()
                .get(1).text());
        assertThat(doc.sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("Gartenplan", "Boden", "Aussaat", "Bewässerung", "Werkzeug");
        assertThat(result.lines()).extracting(DocumentMerge.Line::how).containsExactly(DocumentMerge.How.JOINED,
                DocumentMerge.How.VERBATIM, DocumentMerge.How.KEPT);
        assertThat(result.lines().get(0).proven()).isEqualTo(4).isEqualTo(result.lines().get(0).claims());
        assertThat(result.touched()).contains("a2", watering.id()).doesNotContain("a4", "a3");
        assertThat(result.sums()).isEqualTo("3 Abschnitte, 1 wörtlich übernommen, 1 verbunden (alle Aussagen belegt), "
                + "0 untereinander gestellt, 1 unverändert übernommen");
    }

    @Test
    void aWrongAssignmentIsAskedOnceAndWhatIsStillMissingGoesToTheEnd() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 zu a9\nq1 nach a2");
        tasks.assignments.add("q2 nach a3\nq7 zu a2");

        DocumentMerge.Result result = merge(TARGET, SOURCE, tasks);

        assertThat(tasks.assignCalls).hasSize(2);
        String asked = tasks.assignCalls.get(1).get(3).text();
        assertThat(asked).contains("a9 gibt es im Ziel nicht", "q1 steht 2-mal da", "q2 fehlt", "q3 fehlt");
        assertThat(tasks.joinCalls).as("nichts zu verbinden").isEmpty();
        assertThat(result.document().sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("Gartenplan", "Boden", "Aussaat", "Bewässerung", "Werkzeug", "Boden", "Werkzeug");
        assertThat(result.lines()).extracting(DocumentMerge.Line::fellBack).containsExactly(true, false, true);
        assertThat(result.document().markdown()).as("kein Abschnitt der Quelle fehlt")
                .contains("pH-Wert von 6,5", "| Möhren | 4 |");
        assertThat(result.sums()).contains("2 ohne Zuordnung ans Ende gestellt");
    }

    @Test
    void aLeftOutSentenceIsAskedForOnceThenBothTextsStandOneBelowTheOther() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 zu a2\nq2 nach a3\nq3 zu a4");
        String targetText = "Der Boden ist lehmig. Im Herbst kommen 20 Liter Kompost je Quadratmeter dazu.";
        tasks.joiner = messages -> messages.size() == 2 ? targetText : JOINED_SOIL;

        DocumentMerge.Result asked = merge(TARGET, SOURCE, tasks);
        assertThat(tasks.joinCalls).hasSize(2);
        assertThat(tasks.joinCalls.get(1).get(3).text())
                .contains("- Eine Bodenprobe im März zeigte einen pH-Wert von 6,5 im ganzen Beet.");
        assertThat(asked.lines().get(0).how()).isEqualTo(DocumentMerge.How.JOINED);
        assertThat(asked.lines().get(0).reason()).isEqualTo("nach einer Nachfrage");

        Fake stubborn = fake(1);
        stubborn.assignments.add("q1 zu a2\nq2 nach a3\nq3 zu a4");
        stubborn.joiner = messages -> targetText;
        DocumentMerge.Result stacked = merge(TARGET, SOURCE, stubborn);
        assertThat(stubborn.joinCalls).as("genau eine Nachfrage").hasSize(2);
        assertThat(stacked.lines().get(0).how()).isEqualTo(DocumentMerge.How.STACKED);
        assertThat(stacked.lines().get(0).reason()).isEqualTo("1 von 4 Aussagen fehlten auch nach der Nachfrage");
        assertThat(stacked.document().section("a2").text()).isEqualTo(targetText + "\n\n"
                + "Der Boden ist lehmig. Eine Bodenprobe im März zeigte einen pH-Wert von 6,5 im ganzen Beet.");
    }

    @Test
    void aMissingNumberIsAMissingClaimAndRowsItemsAndCodeStayLiteral() {
        String sentence = "Im Herbst kommen 20 Liter Kompost je Quadratmeter dazu.";
        List<DocumentMerge.Claim> claims = DocumentMerge.claims(sentence);
        assertThat(DocumentMerge.missing(claims, "Im Herbst kommen je Quadratmeter 20 Liter Kompost dazu."))
                .as("umgestellt, aber jede Zahl und die Inhaltswörter da").isEmpty();
        assertThat(DocumentMerge.missing(claims, "Im Herbst kommen 30 Liter Kompost je Quadratmeter dazu."))
                .as("andere Zahl").hasSize(1);

        String literal = """
                | Beet | Liter |
                |---|---|
                | Möhren | 4 |

                - Spaten mit Holzstiel

                ```
                giessen(morgens);
                ```
                """;
        List<DocumentMerge.Claim> kept = DocumentMerge.claims(literal);
        assertThat(kept).extracting(DocumentMerge.Claim::kind).containsExactly(DocumentMerge.ClaimKind.ROW,
                DocumentMerge.ClaimKind.ROW, DocumentMerge.ClaimKind.ITEM, DocumentMerge.ClaimKind.BLOCK);
        assertThat(DocumentMerge.missing(kept, "|Beet|Liter|\n|--|--|\n|  Möhren | 4|\n\n* Spaten mit Holzstiel\n\n"
                + "```\ngiessen(morgens);\n```")).as("Leerraum und Listenzeichen zählen nicht").isEmpty();
        assertThat(DocumentMerge.missing(kept, "| Beet | Liter |\n| Möhren | 5 |\n- Spaten\n```\ngiessen(abends);\n```"))
                .extracting(DocumentMerge.Claim::kind).containsExactly(DocumentMerge.ClaimKind.ROW,
                        DocumentMerge.ClaimKind.ITEM, DocumentMerge.ClaimKind.BLOCK);
        assertThat(DocumentMerge.missing(DocumentMerge.claims("Siehe ![Beet](artefakt:G2) unten."),
                "Siehe unten.")).extracting(DocumentMerge.Claim::kind).contains(DocumentMerge.ClaimKind.GRAPHIC);
    }

    @Test
    void aListItemMustStandAsAWholeItem() {
        List<DocumentMerge.Claim> claims = DocumentMerge.claims("- 5 Liter Wasser\n");
        assertThat(DocumentMerge.missing(claims, "- 15 Liter Wasser")).hasSize(1);
        assertThat(DocumentMerge.missing(claims, "1. 5 Liter Wasser")).isEmpty();
    }

    @Test
    void tablesWithoutOuterPipesAreCheckedCellByCell() {
        List<DocumentMerge.Claim> claims = DocumentMerge.claims("Beet | Liter\n--- | ---\nMöhren | 4\nBohnen | 6\n");
        assertThat(claims).extracting(DocumentMerge.Claim::kind).containsOnly(DocumentMerge.ClaimKind.ROW).hasSize(3);
        assertThat(DocumentMerge.missing(claims, "| Beet | Liter |\n|---|---|\n| Möhren | 4 |\n| Bohnen | 6 |"))
                .as("mit äußeren Strichen gleichwertig").isEmpty();
        assertThat(DocumentMerge.missing(claims, "Beet | Liter\n--- | ---\nMöhren | 4\nBohnen | 7"))
                .extracting(DocumentMerge.Claim::text).containsExactly("|Bohnen|6|");
    }

    @Test
    void whitespaceInsideCodeKeepsTwoVersionsApart() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 zu a2");
        tasks.joiner = messages -> "```\nprint(\"a b\")\n```";
        DocumentMerge.Result result = merge("# T\n\n## Code\n\n```\nprint(\"a b\")\n```\n",
                "## Code\n\n```\nprint(\"a  b\")\n```\n", tasks);
        assertThat(tasks.joinCalls).as("kein Duplikat: Leerraum im Code zählt").isNotEmpty();
        assertThat(result.lines().get(0).how()).isEqualTo(DocumentMerge.How.STACKED);
        assertThat(result.document().section("a2").text()).contains("print(\"a  b\")");
    }

    @Test
    void aStopAfterTheLastAnswerStillWritesNothing() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 zu a2\nq2 nach a3\nq3 zu a4");
        tasks.joiner = messages -> {
            tasks.stopped = true;
            return JOINED_SOIL;
        };
        assertThatThrownBy(() -> merge(TARGET, SOURCE, tasks)).isInstanceOf(DocumentMerge.Aborted.class);
    }

    @Test
    void aPairThatDoesNotFitIntoOneRequestGetsNoModelCall() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 zu a2\nq2 nach a3\nq3 zu a4");
        tasks.fits = (messages, expected) -> messages.get(0).text().equals(DocumentMerge.ASSIGN_PROMPT);

        DocumentMerge.Result result = merge(TARGET, SOURCE, tasks);

        assertThat(tasks.joinCalls).isEmpty();
        assertThat(result.lines().get(0).how()).isEqualTo(DocumentMerge.How.STACKED);
        assertThat(result.lines().get(0).reason()).isEqualTo("passt nicht vollständig in eine Anfrage");
        assertThat(result.document().section("a2").text()).contains("20 Liter", "pH-Wert von 6,5");
    }

    @Test
    void oneParallelAgentGivesTheSameDocumentAsFour() {
        String target = "# Plan\n\n## A\n\nAlpha eins steht hier.\n\n## B\n\nBeta eins steht hier.\n\n## C\n\n"
                + "Gamma eins steht hier.\n\n## D\n\nDelta eins steht hier.\n";
        String source = "## A\n\nAlpha zwei steht dort.\n\n## B\n\nBeta zwei steht dort.\n\n## C\n\n"
                + "Gamma zwei steht dort.\n\n## D\n\nDelta zwei steht dort.\n";
        Function<List<AiChat.Message>, String> joiner = messages -> {
            String frame = messages.get(1).text();
            String first = frame.substring(frame.indexOf("Fassung 1:\n") + 11, frame.indexOf("\n\nFassung 2:"));
            String second = frame.substring(frame.indexOf("Fassung 2:\n") + 11);
            return first + " " + second;
        };
        List<String> documents = new ArrayList<>();
        for (int agents : new int[]{1, 4}) {
            Fake tasks = fake(agents);
            tasks.assignments.add("q1 zu a2\nq2 zu a3\nq3 zu a4\nq4 zu a5");
            tasks.joiner = joiner;
            DocumentMerge.Result result = merge(target, source, tasks);
            assertThat(tasks.joinCalls).hasSize(4);
            assertThat(result.count(DocumentMerge.How.JOINED)).isEqualTo(4);
            documents.add(result.document().markdown());
        }
        assertThat(documents.get(1)).isEqualTo(documents.get(0)).contains("Delta eins steht hier. Delta zwei");
    }

    @Test
    void aFailedCallAbortsTheWholeMerge() {
        Fake tasks = fake(2);
        tasks.assignments.add("q1 zu a2\nq2 nach a3\nq3 zu a4");
        tasks.failure = "Abgebrochen.";
        assertThatThrownBy(() -> merge(TARGET, SOURCE, tasks)).isInstanceOf(DocumentMerge.Aborted.class)
                .hasMessage("Abgebrochen.");
    }

    @Test
    void anIntroductionWithoutHeadingStaysAnIntroductionOnlyAtTheFront() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 vorne\nq2 nach a3");
        String source = "Vorwort ohne Überschrift.\n\n## Ernte\n\nIm Juli.\n";

        DocumentMerge.Result result = merge(TARGET, source, tasks);

        // Mit Titelzeile wird das Vorwort Text unter dem Titel (Abnahme ADR 0057).
        SectionDocument doc = result.document();
        assertThat(doc.sections().get(0).heading()).isEqualTo("Gartenplan");
        assertThat(doc.sections().get(0).text()).isEqualTo("Vorwort ohne Überschrift.");
        assertThat(doc.sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("Gartenplan", "Boden", "Aussaat", "Ernte", "Werkzeug");
    }

    @Test
    void withoutATitleLineAnIntroductionStaysAnIntroductionAtTheVeryFront() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 vorne\nq2 nach a2");
        String target = TARGET.substring(TARGET.indexOf("## Boden"));

        DocumentMerge.Result result = merge(target, "Vorwort ohne Überschrift.\n\n## Ernte\n\nIm Juli.\n", tasks);

        SectionDocument doc = result.document();
        assertThat(doc.sections().get(0).level()).isZero();
        assertThat(doc.sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("", "Boden", "Aussaat", "Ernte", "Werkzeug");
    }

    @Test
    void aNewSectionUpFrontComesBelowTheTitleLine() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 vorne\nq2 vorne");
        DocumentMerge.Result result = merge(TARGET, "## Lage\n\nSüdhang.\n\n### Sonne\n\nAb 9 Uhr.\n", tasks);
        assertThat(result.document().sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("Gartenplan", "Lage", "Sonne", "Boden", "Aussaat", "Werkzeug");
    }

    @Test
    void aTopLevelSectionUpFrontStillComesDirectlyBelowTheTitleLine() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 vorne");
        DocumentMerge.Result result = merge(TARGET, "# Vorwort\n\nGeschrieben im Winter.\n", tasks);
        assertThat(result.document().sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("Gartenplan", "Vorwort", "Boden", "Aussaat", "Werkzeug");
    }

    /** Ziel mit Unterabschnitten: a1 Titel, a2 Nutzung, a3 Zeiten, a4 Kosten, a5 Anfahrt. */
    static final String NESTED = """
            # Vereinsheim

            ## Nutzung

            Für alle Mitglieder.

            ### Zeiten

            Samstags von 10 bis 16 Uhr.

            ### Kosten

            Kostenlos für Mitglieder.

            ## Anfahrt

            Über den Feldweg.
            """;

    @Test
    void aNewSectionAfterAParentComesBehindTheParentsSubsections() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 nach a2");
        DocumentMerge.Result result = merge(NESTED, "## Grillplatz\n\nAb 18 Uhr geschlossen.\n", tasks);
        assertThat(result.document().sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("Vereinsheim", "Nutzung", "Zeiten", "Kosten", "Grillplatz", "Anfahrt");
    }

    @Test
    void aDeeperNewSectionStaysDirectlyBehindItsParent() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 nach a2");
        DocumentMerge.Result result = merge(NESTED, "### Regeln\n\nKein Rauchen.\n", tasks);
        assertThat(result.document().sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("Vereinsheim", "Nutzung", "Regeln", "Zeiten", "Kosten", "Anfahrt");
    }

    @Test
    void twoSourceSectionsBehindTheSameParentKeepTheirOrder() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 nach a2\nq2 nach a2");
        DocumentMerge.Result result = merge(NESTED,
                "## Grillplatz\n\nAb 18 Uhr geschlossen.\n\n## Spielplatz\n\nFür Kinder bis 12.\n", tasks);
        assertThat(result.document().sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("Vereinsheim", "Nutzung", "Zeiten", "Kosten", "Grillplatz", "Spielplatz", "Anfahrt");
    }

    @Test
    void aSourceSectionAndItsSubsectionStayTogether() {
        Fake tasks = fake(1);
        tasks.assignments.add("q1 nach a2\nq2 nach a2");
        DocumentMerge.Result result = merge(NESTED,
                "## Grillplatz\n\nAb 18 Uhr geschlossen.\n\n### Kohle\n\nBringt jeder selbst mit.\n", tasks);
        List<SectionDocument.Section> all = result.document().sections();
        assertThat(all).extracting(SectionDocument.Section::heading)
                .containsExactly("Vereinsheim", "Nutzung", "Zeiten", "Kosten", "Grillplatz", "Kohle", "Anfahrt");
        assertThat(all).extracting(SectionDocument.Section::level).containsExactly(1, 2, 3, 3, 2, 3, 2);
    }

    @Test
    void theTitleLineOfTheSourceJoinsTheTitleOfTheTarget() {
        // Echtlauf 04.12.2026: Die Titelzeile der Quelle kam als zweite Überschrift ganz nach vorn.
        Fake tasks = fake(1);
        tasks.assignments.add("q1 vorne\nq2 nach a3");
        DocumentMerge.Result result = DocumentMerge.merge("Gartenplan", SectionDocument.parse(TARGET),
                "Gartennotizen", SectionDocument.parse("# Gartennotizen\n\n## Ernte\n\nIm Juli.\n"), tasks,
                text -> { });
        assertThat(result.document().sections()).extracting(SectionDocument.Section::heading)
                .containsExactly("Gartenplan", "Boden", "Aussaat", "Ernte", "Werkzeug");
        assertThat(result.lines().get(0).where()).isEqualTo(new DocumentMerge.Placement(DocumentMerge.Kind.JOIN, "a1"));
        assertThat(result.lines().get(0).how()).isEqualTo(DocumentMerge.How.KEPT);
    }

    @Test
    void anEmptyTargetTakesEverySourceSectionInOrderWithoutAnyModel() {
        Fake tasks = fake(1);
        DocumentMerge.Result result = DocumentMerge.merge("Leer", SectionDocument.empty(), "Gartennotizen",
                SectionDocument.parse(SOURCE), tasks, text -> { });
        assertThat(tasks.assignCalls).isEmpty();
        assertThat(result.document().markdown()).isEqualTo(SectionDocument.parse(SOURCE).markdown());
    }
}
