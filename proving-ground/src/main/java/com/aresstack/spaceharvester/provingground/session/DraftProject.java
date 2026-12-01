package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.run.ProjectRunner;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * A Gherkin proposal of a test session made runnable without writing it into the project (Angelo 01.12.2026: the
 * recording and its transcript stay the source): its feature goes into the run's own folder, its steps are rendered from
 * the recording ({@link GherkinDraft#steps}) and run beside the project's steps, as a Gherkin test case of an extra
 * suite that exists only for this run. The role of the session logs in, as for any test case.
 *
 * @param project   the project with the extra suite
 * @param source    the project's files, plus the proposal's feature and steps
 * @param reference the test case to run ({@code <suite>/<case>})
 */
public record DraftProject(TestProject project, ProjectRunner.CaseSource source, String reference) {

    /** The id of the suite that holds the proposal during a run. */
    public static final String SUITE = "sitzungsvorschlag";

    /**
     * @param base    the project folder (its step classes run as well)
     * @param session the name of the session (its step class is named after it)
     * @param folder where the feature of this run is written
     * @param role   the role of the session, or null
     */
    public static DraftProject of(TestProject project, Path base, String session, GherkinDraft draft,
                                  SessionTimeline timeline, String role, Path folder) throws IOException {
        Files.createDirectories(folder);
        String name = GherkinDraft.stepsClass(session);
        Path feature = folder.resolve(name + ".feature");
        Files.writeString(feature, draft.featureText(), StandardCharsets.UTF_8);
        List<String> existing = known(base, session);
        List<String> steps = new ArrayList<>(existing);
        steps.add(draft.steps(name, timeline, existing));
        TestCaseEntry entry = TestCaseEntry.of("vorschlag", draft.feature().isEmpty() ? "Vorschlag" : draft.feature(),
                SUITE + "/vorschlag.jsonl").withFeatureFile(SUITE + "/vorschlag.feature");
        if (role != null && project.user(role) != null) {
            entry = entry.withUser(role);
        }
        TestSuite suite = TestSuite.of(SUITE, "Vorschlag aus der Sitzung", List.of(entry));
        ProjectRunner.CaseSource files = ProjectRunner.files(base);
        TestCaseEntry running = entry;
        ProjectRunner.CaseSource source = new ProjectRunner.CaseSource() {
            @Override
            public com.aresstack.spaceharvester.provingground.model.TestCase read(TestCaseEntry testCase)
                    throws IOException {
                return testCase.id().equals(running.id()) && testCase.gherkin()
                        ? new com.aresstack.spaceharvester.provingground.model.TestCase(testCase.name())
                        : files.read(testCase);
            }

            @Override
            public Path screenshotReferences(TestCaseEntry testCase) {
                return files.screenshotReferences(testCase);
            }

            @Override
            public String java(TestCaseEntry testCase) throws IOException {
                return files.java(testCase);
            }

            @Override
            public Path feature(TestCaseEntry testCase) throws IOException {
                return testCase.featureFile() != null && testCase.featureFile().equals(running.featureFile())
                        ? feature : files.feature(testCase);
            }

            @Override
            public List<String> steps() {
                return steps;
            }
        };
        return new DraftProject(project.withSuite(suite), source, SUITE + "/" + entry.id());
    }

    /**
     * The steps known besides the draft of {@code session}: the step classes of the project and the steps of the other
     * sessions' drafts (stage 1), the oldest session first; a sentence an earlier class says gets no second step.
     */
    public static List<String> known(Path base, String session) throws IOException {
        List<String> known = new ArrayList<>(ProjectFile.readSteps(base));
        List<Path> logs = new ArrayList<>(SessionLog.logs(base.resolve(SessionLog.FOLDER)));
        java.util.Collections.reverse(logs);
        for (Path log : logs) {
            String other = SessionLog.name(log);
            if (other.equals(session)) {
                continue;
            }
            java.util.Optional<GherkinDraft> draft = GherkinDraft.read(log);
            if (draft.isPresent() && !draft.get().steps().isEmpty()) {
                known.add(draft.get().steps(GherkinDraft.stepsClass(other), SessionTimeline.of(SessionLog.read(log)),
                        known));
            }
        }
        return known;
    }

    /** The role a session ran as (its start entry), or null. */
    public static String role(SessionTimeline timeline) {
        for (SessionEntry entry : timeline.entries()) {
            if (entry instanceof SessionEntry.Started started) {
                return started.role();
            }
        }
        return null;
    }
}
