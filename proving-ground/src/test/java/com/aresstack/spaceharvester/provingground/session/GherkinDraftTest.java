package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.gherkin.GherkinRun;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ADR 0050, step 8: the chat's draft, checked against the session's time line and rendered as Gherkin and Java. */
class GherkinDraftTest {

    @TempDir
    Path folder;

    private static TestStep step(String name, String selector, String code) {
        JsonObject action = new JsonObject();
        action.addProperty("name", name);
        if (selector != null) {
            action.addProperty("selector", selector);
        }
        return TestStep.action("page@1", action).withCode(code);
    }

    private final TestStep open = TestStep.navigate("page@1", "http://127.0.0.1/buecherei")
            .withCode("page.navigate(\"http://127.0.0.1/buecherei\");");
    private final TestStep user = step("fill", "internal:label=\"Benutzer\"i",
            "page.getByLabel(\"Benutzer\").fill(\"{{user.login}}\");");
    private final TestStep login = step("click", "internal:role=button[name=\"Anmelden\"i]",
            "page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(\"Anmelden\")).click();");
    private final TestStep search = step("fill", "internal:label=\"Suche\"i",
            "page.getByLabel(\"Suche\").fill(\"Märchen\");");

    private List<SessionEntry> session() {
        return List.of(new SessionEntry.Started(1_000, "Bücherei", "ausleihe"),
                new SessionEntry.Remark(1_500, 3_000, "Ich melde mich jetzt als Ausleihe an", true),
                new SessionEntry.Action(2_000, open, "http://127.0.0.1/buecherei"),
                new SessionEntry.Action(3_000, user, "http://127.0.0.1/buecherei"),
                new SessionEntry.Action(4_000, login, "http://127.0.0.1/buecherei"),
                // the same step reported again (a popup attached): counts once, at its first place
                new SessionEntry.Action(4_500, login, "http://127.0.0.1/start"),
                new SessionEntry.Remark(5_000, 7_000, "Jetzt suche ich nach Märchen", true),
                new SessionEntry.Action(6_000, search, "http://127.0.0.1/start"),
                new SessionEntry.Feedback(8_000, false, "Kein Treffer, obwohl es Märchenbücher gibt"));
    }

    @Test
    void theTimeLineNumbersEveryActionOnceAndShowsWhatWasSaid() {
        SessionTimeline timeline = SessionTimeline.of(session());
        assertEquals(List.of(1, 2, 3, 4), timeline.actions().stream().map(SessionTimeline.Action::number).toList());
        assertEquals("http://127.0.0.1/start", timeline.action(3).url());
        String text = timeline.render();
        assertTrue(text.contains("0:00 Sitzung beginnt, Webseite Bücherei, Rolle ausleihe"), text);
        assertTrue(text.contains("0:00–0:02 gesagt: „Ich melde mich jetzt als Ausleihe an“"), text);
        assertTrue(text.contains("0:03 A3 click internal:role=button"), text);
        assertTrue(text.contains("0:07 Rückmeldung: nicht bestanden, Grund: Kein Treffer"), text);
        assertEquals(1, text.lines().filter(line -> line.contains(" A3 ")).count());
        assertFalse(text.contains("page.getBy")); // the model never sees nor writes the code
    }

    @Test
    void stageOneNamesWhatIsLeftUntilEveryActionHasItsSentence() {
        SessionTimeline timeline = SessionTimeline.of(session());
        GherkinDraft draft = GherkinDraft.ofSteps(List.of(
                new GherkinDraft.Step("Angenommen", "ich bin als Ausleihe angemeldet", List.of(1, 2)),
                new GherkinDraft.Step("Wenn", "ich nach \"Märchen\" suche", List.of(4, 9)),
                new GherkinDraft.Step("Dann", "ich bin als Ausleihe angemeldet", List.of(2))), "test", 0);
        GherkinDraft.StepsCheck check = draft.checkSteps(timeline);
        assertFalse(check.fits());
        assertEquals(List.of(9), check.unknown());
        assertEquals(List.of(2), check.twice());
        assertEquals(List.of("ich bin als Ausleihe angemeldet"), check.repeated());
        assertEquals(List.of(3), check.left().stream().map(SessionTimeline.Action::number).toList());
        assertTrue(check.render().contains("Noch keinem Schritt zugeordnet:\n  A3 click"), check.render());

        GherkinDraft fitting = draft.withSteps(List.of(
                new GherkinDraft.Step("Angenommen", "ich bin als Ausleihe angemeldet", List.of(1, 2, 3)),
                new GherkinDraft.Step("Wenn", "ich nach \"Märchen\" suche", List.of(4))), "test", 1);
        assertTrue(fitting.checkSteps(timeline).fits(), fitting.checkSteps(timeline).render());
    }

    @Test
    void stageOneBecomesAnnotatedStepsWithTheRecordedCodeAndStageTwoAFeatureOfKnownSteps() throws Exception {
        SessionTimeline timeline = SessionTimeline.of(session());
        GherkinDraft draft = GherkinDraft.ofSteps(List.of(
                new GherkinDraft.Step("Angenommen", "ich bin als Ausleihe angemeldet", List.of(1, 2, 3)),
                new GherkinDraft.Step("Wenn", "ich nach \"Märchen\" suche", List.of(4))), "test", 0);
        String steps = draft.steps(GherkinDraft.stepsClass("20261201-101500"), timeline, List.of());
        for (String expected : List.of("public class Sitzung20261201101500",
                "@Angenommen(\"ich bin als Ausleihe angemeldet\")",
                "page.getByLabel(\"Benutzer\").fill(v(\"{{user.login}}\"));",
                "@Wenn(\"ich nach {string} suche\")", "public void ichNachMaerchenSuche(String text1)",
                "page.getByLabel(\"Suche\").fill(text1);")) {
            assertTrue(steps.contains(expected), expected + " in " + steps);
        }
        assertEquals(List.of(), GherkinRun.check(List.of(steps)));
        // a sentence an existing step already says gets no second step
        assertFalse(draft.steps("Neu", timeline, List.of(steps)).contains("ich nach"));

        String other = """
                package schritte;
                import io.cucumber.java.de.Dann;
                public class Andere {
                    @Dann("sehe ich {int} Treffer")
                    public void treffer(int n) {
                    }
                }
                """;
        GherkinDraft whole = draft.withFeature("Bücherei", List.of(
                new GherkinDraft.Scenario("Buch suchen", List.of(
                        new GherkinDraft.Line("Angenommen", "ich bin als Ausleihe angemeldet"),
                        new GherkinDraft.Line("Wenn", "ich nach \"Märchen\" suche"),
                        new GherkinDraft.Line("Dann", "sehe ich 3 Treffer"))),
                new GherkinDraft.Scenario("Nur suchen", List.of(
                        new GherkinDraft.Line("Wenn", "ich nach \"Märchen\" suche"),
                        new GherkinDraft.Line("Dann", "steht oben Willkommen")))), "test", 2);
        assertEquals("""
                # language: de
                Funktionalität: Bücherei

                  Szenario: Buch suchen
                    Angenommen ich bin als Ausleihe angemeldet
                    Wenn ich nach "Märchen" suche
                    Dann sehe ich 3 Treffer

                  Szenario: Nur suchen
                    Wenn ich nach "Märchen" suche
                    Dann steht oben Willkommen
                """, whole.featureText());
        GherkinDraft.FeatureCheck check = whole.checkFeature(timeline, List.of(other));
        assertEquals(List.of("Nur suchen: Dann steht oben Willkommen"), check.missing());
        assertEquals(List.of("Nur suchen"), check.opening());
    }

    @Test
    void theDraftIsKeptNextToTheSessionLog() throws Exception {
        Path log = folder.resolve("20261201-101500" + SessionLog.EXTENSION);
        GherkinDraft draft = GherkinDraft.ofSteps(List.of(new GherkinDraft.Step("Wenn", "ich suche", List.of(4, 5))),
                "gpt", 42).withFeature("Bücherei", List.of(new GherkinDraft.Scenario("Buch suchen", List.of(
                        new GherkinDraft.Line("Wenn", "ich suche")))), "gpt", 43)
                .withStepsStatus(GherkinDraft.Status.ACCEPTED, 44);
        draft.write(log);
        assertEquals("20261201-101500.gherkin.json", GherkinDraft.fileOf(log).getFileName().toString());
        assertEquals(Optional.of(draft), GherkinDraft.read(log));
        assertEquals(Optional.empty(), GherkinDraft.read(folder.resolve("andere" + SessionLog.EXTENSION)));
    }

    private Path record(Path project, String name, List<SessionEntry> entries) throws Exception {
        Path log = project.resolve(SessionLog.FOLDER).resolve(name + SessionLog.EXTENSION);
        java.nio.file.Files.createDirectories(log.getParent());
        try (SessionLog writer = SessionLog.open(log, 0, null)) {
            for (SessionEntry entry : entries) {
                writer.append(entry);
            }
        }
        return log;
    }

    @Test
    void aFeatureMayUseTheStepsOfOtherSessionsAndTheRunHasThemAll() throws Exception {
        Path project = folder.resolve("projekt");
        // an older session: logging in
        Path older = record(project, "20261130-090000", session());
        GherkinDraft.ofSteps(List.of(
                new GherkinDraft.Step("Angenommen", "ich bin als Ausleihe angemeldet", List.of(1, 2, 3))), "test", 0)
                .write(older);
        // this session: only searching, its feature starts with the older session's step
        Path log = record(project, "20261201-101500", List.of(new SessionEntry.Started(1_000, "Bücherei", "ausleihe"),
                new SessionEntry.Remark(1_500, 2_500, "Wenn ich nach Märchen suche", true),
                new SessionEntry.Action(2_000, search, "http://127.0.0.1/start")));
        SessionTimeline timeline = SessionTimeline.of(SessionLog.read(log));
        GherkinDraft draft = GherkinDraft.ofSteps(List.of(
                new GherkinDraft.Step("Wenn", "ich nach \"Märchen\" suche", List.of(1))), "test", 0)
                .withFeature("Bücherei", List.of(new GherkinDraft.Scenario("Suchen", List.of(
                        new GherkinDraft.Line("Angenommen", "ich bin als Ausleihe angemeldet"),
                        new GherkinDraft.Line("Wenn", "ich nach \"Krimis\" suche")))), "test", 1);
        assertFalse(draft.checkFeature(timeline, List.of()).fits(), "without the other session one line is missing");
        List<String> known = DraftProject.known(project, "20261201-101500");
        assertTrue(draft.checkFeature(timeline, known).fits(), draft.checkFeature(timeline, known).render());

        DraftProject runnable = DraftProject.of(new com.aresstack.spaceharvester.provingground.model.TestProject(
                "Bücherei", null, List.of(), List.of(), null, List.of()), project, "20261201-101500", draft, timeline,
                null, folder.resolve("lauf"));
        List<String> steps = runnable.source().steps();
        assertEquals(2, steps.size(), "the older session's class and this one's");
        assertTrue(steps.get(0).contains("class Sitzung20261130090000"), steps.get(0));
        assertEquals(List.of(), GherkinRun.check(steps));
        assertTrue(new com.aresstack.spaceharvester.provingground.gherkin.StepIndex(steps).undefined(
                draft.featureText()).isEmpty());
    }

    @Test
    void theTesterChangesBothStagesAsText() {
        GherkinDraft draft = GherkinDraft.ofSteps(List.of(
                new GherkinDraft.Step("Angenommen", "ich bin angemeldet", List.of(1, 2)),
                new GherkinDraft.Step("Wenn", "ich nach \"Märchen\" suche", List.of(3))), "gpt", 0)
                .withStepsStatus(GherkinDraft.Status.ACCEPTED, 1);
        assertEquals("Angenommen ich bin angemeldet   [A1, A2]\nWenn ich nach \"Märchen\" suche   [A3]\n",
                draft.stepsText());
        GherkinDraft changed = draft.withStepsText("Angenommen ich bin als Ausleihe angemeldet [A1,A2]\n\n"
                + "Wenn ich nach \"Märchen\" suche   [3, A4]\n", "Benutzer", 2);
        assertEquals(List.of(new GherkinDraft.Step("Angenommen", "ich bin als Ausleihe angemeldet", List.of(1, 2)),
                new GherkinDraft.Step("Wenn", "ich nach \"Märchen\" suche", List.of(3, 4))), changed.steps());
        assertEquals(GherkinDraft.Status.PROPOSED, changed.stepsStatus());
        IllegalArgumentException broken = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> draft.withStepsText("Wenn ich suche\n", "Benutzer", 3));
        assertTrue(broken.getMessage().startsWith("Zeile 1 "), broken.getMessage());

        GherkinDraft feature = changed.withFeatureText("""
                # language: de
                Funktionalität: Bücherei
                  Szenario: Suchen
                    Gegeben sei ich bin als Ausleihe angemeldet
                    Wenn ich nach "Krimis" suche
                  Szenario: Nochmal
                    Angenommen ich bin als Ausleihe angemeldet
                """, "Benutzer", 4);
        assertEquals("Bücherei", feature.feature());
        assertEquals(List.of(new GherkinDraft.Scenario("Suchen", List.of(
                        new GherkinDraft.Line("Angenommen", "ich bin als Ausleihe angemeldet"),
                        new GherkinDraft.Line("Wenn", "ich nach \"Krimis\" suche"))),
                new GherkinDraft.Scenario("Nochmal", List.of(
                        new GherkinDraft.Line("Angenommen", "ich bin als Ausleihe angemeldet")))), feature.scenarios());
        assertEquals(feature, feature.withFeatureText(feature.featureText(), "Benutzer", 4));
    }

    @Test
    void anActionWithoutCodeNeverPassesSilently() {
        JsonObject check = new JsonObject();
        check.addProperty("name", "assertSnapshot");
        TestStep withoutCode = TestStep.action("page@1", check);
        SessionTimeline timeline = SessionTimeline.of(List.of(new SessionEntry.Started(1_000, "Bücherei", "ausleihe"),
                new SessionEntry.Action(2_000, open, "http://127.0.0.1/buecherei"),
                new SessionEntry.Action(3_000, withoutCode, "http://127.0.0.1/buecherei")));
        GherkinDraft draft = GherkinDraft.ofSteps(List.of(
                new GherkinDraft.Step("Angenommen", "ich sehe die Bücherei", List.of(1, 2))), "test", 0);
        String code = GherkinDraft.code(draft.steps().get(0), timeline);
        assertTrue(code.contains("page.navigate("), code);
        assertTrue(code.strip().endsWith(");") && code.contains("throw new PendingException(\"Ohne Java-Code: "), code);
        assertEquals(List.of(), GherkinRun.check(List.of(draft.steps("Sitzung", timeline, List.of()))));
    }
}
