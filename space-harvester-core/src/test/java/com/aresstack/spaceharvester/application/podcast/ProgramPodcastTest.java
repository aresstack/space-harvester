package com.aresstack.spaceharvester.application.podcast;

import com.aresstack.spaceharvester.application.podcast.PodcastPlan.Topic;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Der Podcast zu den Diagrammen eines Programms (Angelo 28.11.2026). */
class ProgramPodcastTest {

    private static final List<PodcastWriter.View> VIEWS = List.of(
            new PodcastWriter.View("Mindmap", "Überblick"),
            new PodcastWriter.View("Struktur", "Aufbau"),
            new PodcastWriter.View("Ablauf", "nummerierte Schritte"));

    private static PagePodcasts.Program program(int steps) {
        List<PagePodcasts.Step> list = new ArrayList<>();
        for (int i = 1; i <= steps; i++) {
            list.add(new PagePodcasts.Step(i, "Titel " + i, "CALLNAT 'P" + i + "'"));
        }
        return new PagePodcasts.Program("ndv\nLIB/PROG.NSP", "PROG.NSP", "Aufgerufen von: A.", list, VIEWS);
    }

    @Test
    void readsTheChosenViewAndMarksOfEachTopic() {
        List<String> repairs = new ArrayList<>();

        PodcastPlan plan = PodcastWriter.readOutline("{\"title\":\"T\",\"topics\":["
                + "{\"title\":\"Einführung\",\"stories\":[],\"view\":\"mindmap\",\"marks\":[\"SUBPROG\"]},"
                + "{\"title\":\"Start\",\"stories\":[1,2],\"view\":\"Ablauf\"},"
                + "{\"title\":\"Ende\",\"stories\":[],\"view\":\"Kaleidoskop\"}]}", 2, PodcastWriter.Format.PROGRAM,
                VIEWS, repairs);

        assertThat(plan.topics()).extracting(Topic::view).containsExactly("Mindmap", "Ablauf", "Ablauf", null);
        assertThat(plan.topics().get(0).marks()).containsExactly("SUBPROG");
        assertThat(repairs).anyMatch(repair -> repair.contains("Kaleidoskop"));
    }

    @Test
    void keepsTheStepsInTheirOrderOneTwoThree() {
        List<String> repairs = new ArrayList<>();

        PodcastPlan plan = PodcastWriter.readOutline("{\"topics\":["
                + "{\"title\":\"Einführung\",\"stories\":[]},"
                + "{\"title\":\"Später\",\"stories\":[4,3],\"view\":\"Ablauf\"},"
                + "{\"title\":\"Zuerst\",\"stories\":[1,2],\"view\":\"Ablauf\"},"
                + "{\"title\":\"Abschluss\",\"stories\":[]}]}", 4, PodcastWriter.Format.PROGRAM, VIEWS, repairs);

        assertThat(plan.topics()).extracting(Topic::title)
                .containsExactly("Einführung", "Zuerst", "Schritt 2", "Später", "Schritt 4", "Abschluss");
        assertThat(plan.topics()).extracting(Topic::stories).containsExactly(List.of(), List.of(1), List.of(2),
                List.of(3), List.of(4), List.of());
        assertThat(repairs).contains("Grobübersicht: Schritte in ihre Reihenfolge gebracht");
    }

    @Test
    void aForgottenStepGetsItsOwnTopicAtItsPlace() {
        PodcastPlan plan = PodcastWriter.readOutline("{\"topics\":["
                + "{\"title\":\"Einführung\",\"stories\":[]},"
                + "{\"title\":\"Eins\",\"stories\":[1],\"view\":\"Ablauf\"},"
                + "{\"title\":\"Drei\",\"stories\":[3],\"view\":\"Ablauf\"},"
                + "{\"title\":\"Abschluss\",\"stories\":[]}]}", 3, PodcastWriter.Format.PROGRAM, VIEWS,
                new ArrayList<>());

        assertThat(plan.topics()).extracting(Topic::title)
                .containsExactly("Einführung", "Eins", "Schritt 2", "Drei", "Abschluss");
        assertThat(plan.topics().get(2).view()).isEqualTo("Ablauf");
    }

    @Test
    void interleavedTopicsAreMergedSoTheStepsRunInOrder() {
        PodcastPlan plan = PodcastWriter.readOutline("{\"topics\":["
                + "{\"title\":\"Einführung\",\"stories\":[]},"
                + "{\"title\":\"A\",\"stories\":[1,3],\"view\":\"Ablauf\"},"
                + "{\"title\":\"B\",\"stories\":[2,4],\"view\":\"Ablauf\"},"
                + "{\"title\":\"Abschluss\",\"stories\":[]}]}", 4, PodcastWriter.Format.PROGRAM, VIEWS,
                new ArrayList<>());

        assertThat(plan.topics().stream().flatMap(topic -> topic.stories().stream()).toList())
                .containsExactly(1, 2, 3, 4);
    }

    @Test
    void aForgottenStepInsideATopicJoinsThatTopic() {
        PodcastPlan plan = PodcastWriter.readOutline("{\"topics\":["
                + "{\"title\":\"Einführung\",\"stories\":[]},"
                + "{\"title\":\"A\",\"stories\":[1,3],\"view\":\"Ablauf\"},"
                + "{\"title\":\"Abschluss\",\"stories\":[]}]}", 3, PodcastWriter.Format.PROGRAM, VIEWS,
                new ArrayList<>());

        assertThat(plan.topics().stream().flatMap(topic -> topic.stories().stream()).toList())
                .containsExactly(1, 2, 3);
    }

    @Test
    void everyStepGetsItsOwnTopicSoTheDiagramMovesOn() {
        PodcastPlan plan = PodcastWriter.readOutline("{\"topics\":["
                + "{\"title\":\"Einführung\",\"stories\":[]},"
                + "{\"title\":\"Start\",\"stories\":[1,2,3],\"view\":\"Ablauf\",\"marks\":[\"X\"]},"
                + "{\"title\":\"Abschluss\",\"stories\":[]}]}", 3, PodcastWriter.Format.PROGRAM, VIEWS,
                new ArrayList<>());

        assertThat(plan.topics()).extracting(Topic::stories)
                .containsExactly(List.of(), List.of(1), List.of(2), List.of(3), List.of());
        assertThat(plan.topics()).extracting(Topic::view)
                .containsExactly(null, "Ablauf", "Ablauf", "Ablauf", null);
        assertThat(plan.topics()).extracting(Topic::title)
                .containsExactly("Einführung", "Start", "Schritt 2", "Schritt 3", "Abschluss");
    }

    @Test
    void hasNoFixedLimitOfTopics() {
        StringBuilder topics = new StringBuilder("{\"title\":\"Einführung\",\"stories\":[]}");
        for (int i = 1; i <= 20; i++) {
            topics.append(",{\"title\":\"S").append(i).append("\",\"stories\":[").append(i).append("]}");
        }

        PodcastPlan plan = PodcastWriter.readOutline("{\"topics\":[" + topics + "]}", 20,
                PodcastWriter.Format.PROGRAM, VIEWS, new ArrayList<>());

        assertThat(plan.topics()).hasSize(21);
    }

    @Test
    void withoutAnAnswerTheIntroductionUsesTheFirstViewAndEveryStepTheLast() {
        PodcastWriter.Material material = program(2).material(PagePodcasts.Reading.DEFAULT);

        PodcastPlan plan = PodcastWriter.fallbackOutline(material, new ArrayList<>());

        assertThat(plan.topics()).extracting(Topic::view).containsExactly("Mindmap", "Ablauf", "Ablauf", "Mindmap");
        assertThat(plan.topics()).extracting(Topic::stories)
                .containsExactly(List.of(), List.of(1), List.of(2), List.of());
    }

    @Test
    void theSceneNamesTheNumbersOnTheBlocks() {
        List<PagePodcasts.Step> steps = List.of(new PagePodcasts.Step(3, "a", ""), new PagePodcasts.Step(7, "b", ""));
        PagePodcasts.Program program = new PagePodcasts.Program("x", "P", "", steps, VIEWS);

        PagePodcasts.Scene scene = PagePodcasts.scene(new Topic("T", "", 0.5, List.of(), List.of(2, 1, 9), "Ablauf",
                List.of()), program);

        assertThat(scene.steps()).containsExactly(7, 3);
        assertThat(scene.view()).isEqualTo("Ablauf");
    }

    @Test
    void theMaterialNamesTheProgramItsContextAndEveryStep() {
        PodcastWriter.Material material = program(2).material(PagePodcasts.Reading.DEFAULT);

        assertThat(material.format()).isEqualTo(PodcastWriter.Format.PROGRAM);
        assertThat(material.format().pictures()).isFalse();
        assertThat(material.overview()).contains("PROG.NSP").contains("Aufgerufen von: A.");
        assertThat(material.stories()).extracting(PodcastWriter.Story::title)
                .containsExactly("Schritt 1: Titel 1", "Schritt 2: Titel 2");
        assertThat(material.views()).isEqualTo(VIEWS);
    }

    @Test
    void theClosingOfAProgramKnowsTheContextToo() {
        PodcastWriter.Material material = program(1).material(PagePodcasts.Reading.DEFAULT);
        PodcastPlan plan = PodcastWriter.fallbackOutline(material, new ArrayList<>());

        String closing = PodcastWriter.topicMaterial(material, plan, plan.topics().size() - 1);

        assertThat(closing).contains("Aufgerufen von: A.");
    }

    @Test
    void storesViewAndMarksWithThePlan(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) {
        PodcastStore store = new PodcastStore(folder);
        PodcastPlan plan = new PodcastPlan("T", List.of(new Topic("E", "", 0.5, List.of(), List.of(), "Mindmap",
                List.of("SUB")), new Topic("S", "", 0.5, List.of(), List.of(1))), List.of());

        store.savePlan("0123abcd", plan);

        PodcastPlan read = store.plan("0123abcd").orElseThrow();
        assertThat(read.topics().get(0).view()).isEqualTo("Mindmap");
        assertThat(read.topics().get(0).marks()).containsExactly("SUB");
        assertThat(read.topics().get(1).view()).isNull();
    }

    @Test
    void everyTurnKeepsTheLinesItExplains(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) {
        List<PodcastPlan.Turn> turns = PodcastWriter.readTurns("{\"turns\":["
                + "{\"speaker\":\"host\",\"text\":\"Zuerst wird geprüft.\",\"lines\":\"175-180\"},"
                + "{\"speaker\":\"cohost\",\"text\":\"Und dann?\",\"lines\":[182,190]},"
                + "{\"speaker\":\"host\",\"text\":\"Dann ist Schluss.\"}]}",
                new PodcastPlan.Segment("S", List.of()));

        assertThat(turns).extracting(PodcastPlan.Turn::code).containsExactly("175-180", "182-190", null);

        PodcastStore store = new PodcastStore(folder);
        store.saveScript("0123abcd", 0, 0, turns);
        assertThat(store.script("0123abcd", 0, 0).orElseThrow()).extracting(PodcastPlan.Turn::code)
                .containsExactly("175-180", "182-190", null);
    }

    @Test
    void aLineNamesItsCodeAsFromTo() {
        assertThat(new Podcast.Line(true, "x", -1, "175-180").codeLines().orElseThrow()).containsExactly(175, 180);
        assertThat(new Podcast.Line(true, "x", -1, "190").codeLines().orElseThrow()).containsExactly(190, 190);
        assertThat(new Podcast.Line(true, "x").codeLines()).isEmpty();
    }
}
