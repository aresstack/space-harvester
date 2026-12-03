package com.aresstack.spaceharvester.provingground.run;

import com.aresstack.spaceharvester.provingground.player.JUnitExport;
import com.aresstack.spaceharvester.provingground.player.JavaTestClass;

import com.aresstack.spaceharvester.provingground.expressions.ExpressionException;
import com.aresstack.spaceharvester.provingground.model.ScopeEntry;
import com.aresstack.spaceharvester.provingground.model.StepBinding;
import com.aresstack.spaceharvester.provingground.model.StepRole;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.player.PlaybackOptions;
import com.aresstack.spaceharvester.provingground.player.Pages;
import com.aresstack.spaceharvester.provingground.player.RunResult;
import com.aresstack.spaceharvester.provingground.player.Screenshots;
import com.aresstack.spaceharvester.provingground.player.StepResult;
import com.aresstack.spaceharvester.provingground.player.StepEnvironment;
import com.aresstack.spaceharvester.provingground.player.TestPlayer;
import com.aresstack.spaceharvester.provingground.site.LoginDetection;
import com.aresstack.spaceharvester.provingground.site.LoginSentry;
import com.aresstack.spaceharvester.provingground.site.LoginUser;
import com.aresstack.spaceharvester.provingground.site.SiteLogin;
import com.microsoft.playwright.BrowserContext;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Runs a test project in WD4J's order, the browser actions over the Playwright API ({@link TestPlayer}):
 *
 * <pre>
 * project beforeAll
 *   suite beforeAll                                 (before its first test case)
 *     per test case:
 *       project beforeEach, suite beforeEach, test case beforeAll/beforeEach
 *       preconditions (project, suite, test case; each with its own, deepest first, each once)
 *       the steps (each as its user, in that user's own browser context)
 *       test case afterEach/afterAll, suite afterEach, project afterEach
 *   suite afterAll
 * project afterAll
 * </pre>
 *
 * A failing before entry stops what depends on it (the test case, or the suite or project it belongs to); a failing
 * precondition stops its test case. After checks run anyway, they may explain the failure. Every test case starts with
 * fresh browser contexts.
 */
public final class ProjectRunner {

    /** Reads the actions of a test case (the JSONL file in the project directory). */
    @FunctionalInterface
    public interface CaseSource {
        TestCase read(TestCaseEntry testCase) throws IOException;

        /** Where the reference images of the test case's screenshot comparisons are, or null (none known). */
        default Path screenshotReferences(TestCaseEntry testCase) {
            return null;
        }

        /** The Java source of a test case written in Java ({@link TestCaseEntry#java()}). */
        default String java(TestCaseEntry testCase) throws IOException {
            throw new IOException("Java-Quelle von " + testCase.id() + " nicht lesbar");
        }

        /** The Gherkin file of a Gherkin test case ({@link TestCaseEntry#gherkin()}). */
        default Path feature(TestCaseEntry testCase) throws IOException {
            throw new IOException("Gherkin-Datei von " + testCase.id() + " nicht lesbar");
        }

        /** The Java sources of the project's Gherkin steps; none by default. */
        default List<String> steps() throws IOException {
            return List.of();
        }
    }

    private final TestPlayer player = new TestPlayer();

    /** The error of a line of a Gherkin test case without a step (ADR 0050, section 4). */
    public static final String NOT_IMPLEMENTED = "Noch nicht umgesetzt: Zu dieser Zeile gibt es noch keinen Schritt.";

    /** Runs the project in {@code directory} (its test case files), with users' access data from {@code credentials}. */
    public ProjectRunResult run(TestProject project, Path directory, ContextFactory contexts, Credentials credentials,
                                RunOptions options) {
        return run(project, files(directory), contexts, credentials, options);
    }

    /** The test cases' files in the project directory {@code directory}. */
    public static CaseSource files(Path directory) {
        return new CaseSource() {
            @Override
            public TestCase read(TestCaseEntry testCase) throws IOException {
                return com.aresstack.spaceharvester.provingground.store.ProjectFile.readCase(directory, testCase);
            }

            @Override
            public Path screenshotReferences(TestCaseEntry testCase) {
                return com.aresstack.spaceharvester.provingground.store.ProjectFile.screenshotReferences(directory,
                        testCase);
            }

            @Override
            public String java(TestCaseEntry testCase) throws IOException {
                return com.aresstack.spaceharvester.provingground.store.ProjectFile.readJava(directory, testCase);
            }

            @Override
            public Path feature(TestCaseEntry testCase) throws IOException {
                return com.aresstack.spaceharvester.provingground.store.ProjectFile.featureFile(directory, testCase);
            }

            @Override
            public List<String> steps() throws IOException {
                return com.aresstack.spaceharvester.provingground.store.ProjectFile.readSteps(directory);
            }
        };
    }

    public ProjectRunResult run(TestProject project, CaseSource source, ContextFactory contexts,
                                Credentials credentials, RunOptions options) {
        List<String> problems = project.problems();
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("Testprojekt fehlerhaft:\n" + String.join("\n", problems));
        }
        for (String reference : options.only()) {
            if (project.testCase(reference) == null) {
                throw new IllegalArgumentException("Testfall unbekannt: " + reference);
            }
        }
        Run run = new Run(project, source, contexts, credentials, options);
        return run.project();
    }

    /**
     * Logs {@code user} of {@code project} in on {@code context} as a run does (task 3, the start of a test session):
     * watched by the website's adapter ({@code options.login()}), a new page opens the address from the role's
     * KeePass entry ({@code {{user.url}}}) and is logged in when the login page comes. The context and the page stay
     * open; answers the page. Fails when the entry has no address or the login fails (the message names no value).
     */
    public com.microsoft.playwright.Page logIn(TestProject project, TestUser user, BrowserContext context,
                                               Credentials credentials, RunOptions options) {
        return new Run(project, null, entryUser -> context, credentials, options).logIn(user, context);
    }

    /**
     * A test case as the JUnit test "Als JUnit-Test ausführen" runs: the steps of its preconditions (deepest first),
     * then its own, each as its user.
     *
     * @param export   the exported class
     * @param ownFirst the index of the test case's first own step among the exported steps
     */
    public record CaseExport(JUnitExport.Result export, int ownFirst) {

        /** The line in the source where the test case's own step {@code index} starts, or 0. */
        public int line(int index) {
            int at = ownFirst + index;
            return index < 0 || at >= export.stepLines().size() ? 0 : export.stepLines().get(at);
        }
    }

    /** The test case {@code reference} with its preconditions as one JUnit test (see {@link CaseExport}). */
    public static CaseExport export(TestProject project, CaseSource source, String reference, JUnitExport.Launch launch)
            throws IOException {
        TestCaseEntry entry = project.testCase(reference);
        if (entry == null) {
            throw new IllegalArgumentException("Testfall unbekannt: " + reference);
        }
        TestSuite suite = project.suite(reference.substring(0, reference.indexOf('/')));
        return export(project, source, preconditionsOf(project, suite, entry), reference, entry, launch);
    }

    private static CaseExport export(TestProject project, CaseSource source, List<String> preconditions,
                                     String reference, TestCaseEntry entry, JUnitExport.Launch launch)
            throws IOException {
        List<TestStep> steps = new ArrayList<>();
        List<String> users = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        java.util.Map<String, TestCaseEntry> all = new java.util.LinkedHashMap<>();
        for (String precondition : preconditions) {
            all.put(precondition, recorded(project.testCase(precondition)));
        }
        all.put(reference, entry);
        int ownFirst = 0;
        for (java.util.Map.Entry<String, TestCaseEntry> part : all.entrySet()) {
            if (part.getKey().equals(reference)) {
                ownFirst = steps.size();
            }
            TestCase read = source.read(part.getValue());
            for (int i = 0; i < read.size(); i++) {
                steps.add(read.step(i));
                users.add(project.userName(part.getValue(), read.step(i)));
                parts.add(part.getKey());
            }
        }
        return new CaseExport(JUnitExport.export(new TestCase(entry.name(), steps), users, parts, launch), ownFirst);
    }

    /** A precondition is played from its recorded steps; a test case written in Java cannot serve as one. */
    private static TestCaseEntry recorded(TestCaseEntry precondition) throws IOException {
        if (precondition.java()) {
            throw new IOException("Der Java-Testfall „" + precondition.name()
                    + "“ kann keine Vorbedingung sein: Er läuft nur als ganze Testklasse");
        }
        return precondition;
    }

    /** Project, suite and own preconditions with theirs, deepest first, each once, never the test case itself. */
    static List<String> preconditionsOf(TestProject project, TestSuite suite, TestCaseEntry entry) {
        String self = TestProject.reference(suite, entry);
        LinkedHashSet<String> order = new LinkedHashSet<>();
        List<String> direct = new ArrayList<>(project.preconditions());
        direct.addAll(suite.preconditions());
        direct.addAll(entry.preconditions());
        for (String reference : direct) {
            order.addAll(project.preconditionsOf(reference));
            order.add(reference);
        }
        for (String own : project.preconditionsOf(self)) {
            order.add(own);
        }
        order.remove(self);
        return List.copyOf(order);
    }

    private final class Run {

        private final TestProject project;
        private final CaseSource source;
        private final ContextFactory contexts;
        private final RunOptions options;
        private final RunVariables variables;
        private final LoginSentry sentry;
        private Pages pages = new Pages();

        Run(TestProject project, CaseSource source, ContextFactory contexts, Credentials credentials,
            RunOptions options) {
            this.project = project;
            this.source = source;
            this.contexts = contexts;
            this.options = options;
            this.variables = new RunVariables(credentials);
            variables.functions(RunFunctions.registry(project, options.clock()));
            variables.page(() -> pages.current());
            SiteLogin login = options.login();
            sentry = login == null ? null : new LoginSentry(login.detection(),
                    login.strategy() != null ? login.strategy() : this::playRecordedLogin, login.alsoWhenOpened());
        }

        /** See {@link ProjectRunner#logIn}. */
        com.microsoft.playwright.Page logIn(TestUser user, BrowserContext context) {
            UserCredentials access = variables.credentials(user);
            String address = access == null ? null : access.address().get();
            if (address == null || address.isBlank()) {
                throw new IllegalArgumentException("Der KeePass-Eintrag der Rolle " + user.name()
                        + " hat keine Adresse (URL-Feld)");
            }
            opened(user, context);
            com.microsoft.playwright.Page page = context.newPage();
            page.navigate(address.strip());
            if (sentry != null) {
                sentry.loginIfNeeded(context);
            }
            return page;
        }

        /** A new context of {@code user}: watched for the website's login page when the run logs in. */
        private void opened(TestUser user, BrowserContext context) {
            if (sentry == null || user == null) {
                return;
            }
            sentry.watch(context, new LoginUser(user, variables.credentials(user), options.clock(), variables::secret),
                    () -> {
                        UserCredentials access = variables.credentials(user);
                        return access == null ? null : LoginDetection.hostOf(access.address().get());
                    });
        }

        /**
         * The adapter "aufgenommen" (ADR 0050 section 6): the recorded login test case played on the login page as the
         * role, with the role's values, by the one player. Its first page is the page that shows the login.
         */
        private void playRecordedLogin(com.microsoft.playwright.Page page, LoginUser user) {
            TestCase recorded = options.login().recorded();
            Pages own = new Pages();
            if (recorded.size() > 0) {
                own.put(recorded.step(0).pageGuid(), page);
            }
            own.setCurrent(page);
            TestUser role = user.testUser();
            RunResult played = player.play(recorded, new StepEnvironment() {
                @Override
                public BrowserContext context(TestStep step) {
                    return page.context();
                }

                @Override
                public String resolve(String value, TestStep step) {
                    try {
                        return variables.resolve(value, role);
                    } catch (ExpressionException missing) {
                        throw new IllegalStateException(missing.getMessage(), missing);
                    }
                }

                @Override
                public String redact(String text) {
                    return variables.redact(text);
                }
            }, own, PlaybackOptions.defaults().withActionTimeout(options.actionTimeout()));
            if (!played.passed()) {
                StepResult failure = played.failure();
                throw new IllegalStateException("Aufgenommene Anmeldung „" + recorded.name() + "“, Schritt "
                        + (failure.index() + 1) + ": " + failure.error());
            }
        }

        ProjectRunResult project() {
            TestUser defaultUser = project.user(project.defaultUser());
            variables.enter("Projekt", project.scope().templates());
            List<CheckResult> setup = set("Projekt · beforeAll", project.scope().beforeAll(), defaultUser);
            List<SuiteRunResult> suites = new ArrayList<>();
            if (setup.isEmpty()) {
                for (TestSuite suite : project.suites()) {
                    List<TestCaseEntry> selected = suite.cases().stream()
                            .filter(testCase -> options.only().isEmpty()
                                    || options.only().contains(TestProject.reference(suite, testCase)))
                            .toList();
                    if (!selected.isEmpty()) {
                        suites.add(suite(suite, selected));
                    }
                }
            }
            List<CheckResult> checks = check("Projekt · afterAll", project.scope().afterAll(), defaultUser);
            variables.leave();
            return new ProjectRunResult(project.name(), setup, suites, checks);
        }

        private SuiteRunResult suite(TestSuite suite, List<TestCaseEntry> selected) {
            TestUser defaultUser = project.user(project.defaultUser());
            String label = "Suite " + suite.id();
            variables.enter(label, suite.scope().templates());
            List<CheckResult> setup = set(label + " · beforeAll", suite.scope().beforeAll(), defaultUser);
            List<CaseRunResult> cases = new ArrayList<>();
            if (setup.isEmpty()) {
                for (TestCaseEntry testCase : selected) {
                    cases.add(testCase(suite, testCase));
                }
            }
            List<CheckResult> checks = check(label + " · afterAll", suite.scope().afterAll(), defaultUser);
            variables.leave();
            return new SuiteRunResult(suite.id(), suite.name(), setup, cases, checks);
        }

        private CaseRunResult testCase(TestSuite suite, TestCaseEntry entry) {
            String reference = TestProject.reference(suite, entry);
            TestUser user = userOf(entry);
            List<CheckResult> setup = new ArrayList<>();
            // beforeEach values belong to their level but are set anew for every test case
            setup.addAll(setOn(1, "Projekt · beforeEach", project.scope().beforeEach(), user));
            setup.addAll(setOn(0, "Suite " + suite.id() + " · beforeEach", suite.scope().beforeEach(), user));
            variables.enter(reference, entry.scope().templates());
            pages = new Pages();
            List<RunResult> preconditions = new ArrayList<>();
            java.util.Map<String, TestCaseEntry> before = new java.util.LinkedHashMap<>();
            java.util.Map<String, RunVariables.Level> levels = new java.util.HashMap<>();
            RunResult steps = null;
            List<Integer> secretChecks = List.of();
            String error = null;
            List<CheckResult> checks = new ArrayList<>();
            Path output = options.outputDirectory() == null ? null
                    : options.outputDirectory().resolve(UserSessions.safe(suite.id()))
                    .resolve(UserSessions.safe(entry.id()));
            UserSessions sessions = new UserSessions(contexts, options.actionTimeout(), output, entry.name(),
                    this::opened);
            try {
                if (setup.isEmpty()) {
                    setup.addAll(set(reference + " · beforeAll", entry.scope().beforeAll(), user));
                    setup.addAll(set(reference + " · beforeEach", entry.scope().beforeEach(), user));
                }
                if (setup.isEmpty() && entry.gherkin()) {
                    // the feature is the whole test: its preconditions are its „Angenommen“ lines
                    steps = asGherkin(entry, sessions, output);
                } else if (setup.isEmpty() && entry.java()) {
                    // the Java class is the whole test: what its preconditions did is in its code
                    steps = asJava(entry, output);
                } else if (setup.isEmpty()) {
                    boolean ready = true;
                    for (String precondition : preconditionsOf(suite, entry)) {
                        TestCaseEntry other = project.testCase(precondition);
                        variables.enter(precondition, other.scope().templates());
                        try {
                            List<CheckResult> own = new ArrayList<>();
                            own.addAll(set(precondition + " · beforeAll", other.scope().beforeAll(), userOf(other)));
                            own.addAll(set(precondition + " · beforeEach", other.scope().beforeEach(),
                                    userOf(other)));
                            setup.addAll(own);
                            if (!own.isEmpty()) {
                                ready = false;
                                break;
                            }
                            if (options.junit() != null) {
                                // one exported test, so a login in a precondition carries over to the case; its
                                // level (templates, before values) comes back while its steps run
                                before.put(precondition, other);
                                levels.put(precondition, variables.leaveKeeping());
                                variables.enter(precondition, List.of());
                                continue;
                            }
                            RunResult played = play(other, sessions, output, "vorbedingung-" + other.id());
                            preconditions.add(played);
                            checks.addAll(check(precondition + " · afterEach", other.scope().afterEach(),
                                    userOf(other)));
                            checks.addAll(check(precondition + " · afterAll", other.scope().afterAll(),
                                    userOf(other)));
                            if (!played.passed()) {
                                ready = false;
                                break;
                            }
                        } finally {
                            variables.leave();
                        }
                    }
                    if (ready && options.junit() != null) {
                        steps = asJUnit(before, levels, reference, entry, output);
                        for (java.util.Map.Entry<String, TestCaseEntry> done : before.entrySet()) {
                            String precondition = done.getKey();
                            TestCaseEntry other = done.getValue();
                            variables.enter(levels.get(precondition));
                            try {
                                checks.addAll(check(precondition + " · afterEach", other.scope().afterEach(),
                                        userOf(other)));
                                checks.addAll(check(precondition + " · afterAll", other.scope().afterAll(),
                                        userOf(other)));
                            } finally {
                                variables.leave();
                            }
                        }
                    } else if (ready) {
                        TestCase[] read = new TestCase[1];
                        steps = play(entry, sessions, output, "fehler", testCase -> read[0] = testCase);
                        // a check saved before passwords were taken out of it: told, the file stays (29.11.)
                        secretChecks = StoredSecrets.checksWithSecrets(read[0], variables.secrets());
                    }
                }
            } catch (IOException | RuntimeException failed) {
                error = variables.redact(failed.getMessage() == null ? failed.toString() : failed.getMessage());
            }
            checks.addAll(check(reference + " · afterEach", entry.scope().afterEach(), user));
            checks.addAll(check(reference + " · afterAll", entry.scope().afterAll(), user));
            variables.leave();
            checks.addAll(check("Suite " + suite.id() + " · afterEach", suite.scope().afterEach(), user));
            checks.addAll(check("Projekt · afterEach", project.scope().afterEach(), user));
            sessions.close();
            pages = new Pages();
            return new CaseRunResult(reference, entry.name(), setup, preconditions, steps, checks, sessions.traces(),
                    error, secretChecks);
        }

        private RunResult play(TestCaseEntry entry, UserSessions sessions, Path output, String screenshotName)
                throws IOException {
            return play(entry, sessions, output, screenshotName, testCase -> { });
        }

        /** As above; {@code read} gets the test case as read for playing (read once, the source counts reads). */
        private RunResult play(TestCaseEntry entry, UserSessions sessions, Path output, String screenshotName,
                               java.util.function.Consumer<TestCase> read) throws IOException {
            TestCase testCase = source.read(recorded(entry));
            read.accept(testCase);
            PlaybackOptions playback = PlaybackOptions.defaults().withActionTimeout(options.actionTimeout())
                    .withScreenshotOnFailure(output == null ? null : output.resolve(screenshotName + ".png"))
                    .withScreenshotReferences(source.screenshotReferences(entry));
            return player.play(testCase, new Environment(entry, sessions), pages, playback);
        }

        /**
         * The test case, after the steps of its preconditions, as one exported JUnit test, run with this run's values:
         * users, passwords and one-time codes as the steps would get them (from the application's vault), handed into
         * the test. The test never reads the vault itself.
         */
        private RunResult asJUnit(java.util.Map<String, TestCaseEntry> preconditions,
                                  java.util.Map<String, RunVariables.Level> levels, String reference,
                                  TestCaseEntry entry, Path output) throws IOException {
            JUnitExport.Launch launch = options.junit();
            JUnitExport.Result exported = export(project, source, List.copyOf(preconditions.keySet()), reference,
                    entry, new JUnitExport.Launch(launch.firefox(), launch.channel(), launch.executable(),
                            options.actionTimeout().toMillis())).export();
            String description = "JUnit-Test " + exported.className();
            long started = System.nanoTime();
            // the level of the precondition whose steps run now sits on the case's, as when its steps are played
            boolean[] entered = {false};
            // whose reference images a screenshot comparison uses: the test case the following steps come from
            TestCaseEntry[] part = {entry};
            java.util.function.Consumer<String> partOf = name -> {
                part[0] = preconditions.getOrDefault(name, entry);
                if (entered[0]) {
                    variables.leave();
                    entered[0] = false;
                }
                RunVariables.Level level = levels.get(name);
                if (level != null) {
                    variables.enter(level);
                    entered[0] = true;
                }
            };
            try {
                JUnitExport.run(exported, hooks(partOf, () -> part[0], output));
                return new RunResult(entry.name(), List.of(new StepResult(0, description, StepResult.Status.PASSED,
                        (System.nanoTime() - started) / 1_000_000L, null)), null, null);
            } catch (Throwable failed) {
                return failedRun(entry, description, started, failed);
            } finally {
                if (entered[0]) {
                    variables.leave();
                }
            }
        }

        /**
         * A Gherkin test case (ADR 0050, step 5): its feature on Cucumber-JVM with the project's steps; the steps get
         * the pages of this run (each user in its own browser context, logged in through the website's adapter), its
         * values, and recorded test cases played as steps. One result per line of the feature, a line without a step
         * fails as „noch nicht umgesetzt“.
         */
        private RunResult asGherkin(TestCaseEntry entry, UserSessions sessions, Path output) throws IOException {
            Path feature = source.feature(entry);
            String description = "Gherkin " + feature.getFileName();
            long started = System.nanoTime();
            com.aresstack.spaceharvester.provingground.gherkin.Browser.Session session = new GherkinSession(entry,
                    sessions, output);
            List<Integer> lines = scenarioLines(entry, feature);
            if (lines == null) {
                return new RunResult(entry.name(), List.of(new StepResult(0, description, StepResult.Status.FAILED, 0,
                        "Szenario „" + entry.name() + "“ fehlt in " + feature.getFileName())), null, null);
            }
            com.aresstack.spaceharvester.provingground.gherkin.GherkinRun.Outcome outcome =
                    com.aresstack.spaceharvester.provingground.gherkin.GherkinRun.run(feature, lines, source.steps(),
                            session);
            List<StepResult> results = new ArrayList<>();
            for (var error : outcome.errors()) {
                results.add(new StepResult(results.size(), "Schritte " + error.unit() + ", Zeile " + error.line(),
                        StepResult.Status.FAILED, 0, error.message()));
            }
            for (var scenario : outcome.scenarios()) {
                for (var line : scenario.lines()) {
                    StepResult.Status status = switch (line.status()) {
                        case PASSED -> StepResult.Status.PASSED;
                        // a step written „noch nicht umgesetzt“ fails the run like a line without a step
                        case FAILED, UNDEFINED, AMBIGUOUS, PENDING -> StepResult.Status.FAILED;
                        case SKIPPED, UNUSED -> StepResult.Status.SKIPPED;
                    };
                    String error = line.undefined() || line.status() == com.aresstack.spaceharvester.provingground.gherkin.GherkinRun.Status.PENDING ? NOT_IMPLEMENTED
                            : line.error();
                    results.add(new StepResult(results.size(), scenario.name() + " › " + line.keyword() + " "
                            + line.text(), status, 0, error == null ? null : variables.redact(error.strip())));
                }
            }
            if (outcome.failure() != null) {
                results.add(new StepResult(results.size(), description, StepResult.Status.FAILED,
                        (System.nanoTime() - started) / 1_000_000L, variables.redact(outcome.failure())));
            }
            return new RunResult(entry.name(), results, null, null);
        }

        /**
         * Which scenarios of {@code feature} belong to the Gherkin test case {@code entry}: all, when the file is the test
         * case's own; the one named like it, when the file is a suite's feature or other test cases use it too (a
         * suite's feature holds the scenarios of all its test cases, Angelo 01.12.2026); null, when it shares the file
         * and no scenario has its name.
         */
        private List<Integer> scenarioLines(TestCaseEntry entry, Path feature) throws IOException {
            boolean shared = project.suites().stream().flatMap(suite -> suite.cases().stream())
                    .filter(other -> other != entry && entry.featureFile().equals(other.featureFile())).findAny()
                    .isPresent()
                    || project.suites().stream().anyMatch(suite -> entry.featureFile().equals(suite.featureFile()));
            if (!shared) {
                return List.of();
            }
            String text = java.nio.file.Files.readString(feature, java.nio.charset.StandardCharsets.UTF_8);
            int line = com.aresstack.spaceharvester.provingground.gherkin.FeatureText.scenarioLine(text, entry.name());
            return line > 0 ? List.of(line) : null;
        }

        /** What the steps of a Gherkin test case get from this run ({@link com.aresstack.spaceharvester.provingground.gherkin.Browser}). */
        private final class GherkinSession implements com.aresstack.spaceharvester.provingground.gherkin.Browser.Session {
            private final TestCaseEntry entry;
            private final UserSessions sessions;
            private final Path output;
            /** Contexts whose pages log in where Playwright looks before an action, as in a JUnit class. */
            private final java.util.Set<BrowserContext> watched = java.util.Collections.newSetFromMap(
                    new java.util.IdentityHashMap<>());

            GherkinSession(TestCaseEntry entry, UserSessions sessions, Path output) {
                this.entry = entry;
                this.sessions = sessions;
                this.output = output;
            }

            @Override
            public com.microsoft.playwright.Page page(String role) {
                TestUser user = role == null ? userOf(entry) : project.user(role);
                if (role != null && user == null) {
                    throw new IllegalArgumentException("Rolle unbekannt: " + role);
                }
                BrowserContext context = sessions.context(user); // no user: the context without login, as elsewhere
                if (watched.add(context)) {
                    context.onPage(opened -> {
                        // a page a step opened (a popup, a new tab) is the page of the next step, as when recording
                        pages.setCurrent(opened);
                        if (sentry != null) {
                            watch(opened); // it logs in before the next action, as in a class
                        }
                    });
                    if (sentry != null) {
                        context.pages().forEach(this::watch);
                    }
                }
                com.microsoft.playwright.Page current = pages.current();
                if (current != null && !current.isClosed() && current.context() == context) {
                    return current;
                }
                List<com.microsoft.playwright.Page> open = context.pages();
                com.microsoft.playwright.Page page = open.isEmpty() ? context.newPage() : open.get(open.size() - 1);
                pages.setCurrent(page);
                return page;
            }

            @Override
            public String value(String text, String role) {
                try {
                    return variables.resolve(text, role == null ? userOf(entry) : project.user(role));
                } catch (ExpressionException missing) {
                    throw new IllegalStateException(missing.getMessage(), missing);
                }
            }

            @Override
            public void testCase(String reference) {
                TestCaseEntry other = project.testCase(reference);
                if (other == null) {
                    throw new IllegalArgumentException("Testfall unbekannt: " + reference);
                }
                RunResult played;
                variables.enter(reference, other.scope().templates());
                try {
                    played = play(other, sessions, output, "schritt-" + other.id());
                } catch (IOException unreadable) {
                    throw new java.io.UncheckedIOException(unreadable);
                } finally {
                    variables.leave();
                }
                if (!played.passed()) {
                    StepResult failed = played.failure();
                    throw new AssertionError("Testfall " + reference + ": " + failed.description()
                            + (failed.error() == null ? "" : ": " + failed.error()));
                }
            }

            private void watch(com.microsoft.playwright.Page page) {
                BrowserContext context = page.context();
                page.addLocatorHandler(page.locator("body"), handled -> sentry.loginIfNeeded(context),
                        new com.microsoft.playwright.Page.AddLocatorHandlerOptions().setNoWaitAfter(true));
            }

            @Override
            public void afterLine() {
                com.microsoft.playwright.Page current = pages.current();
                if (sentry != null && current != null && !current.isClosed()) {
                    sentry.loginIfNeeded(current.context());
                }
            }
        }

        /** A test case written in Java: its class, run with this run's values; one result per test method. */
        private RunResult asJava(TestCaseEntry entry, Path output) throws IOException {
            String code = source.java(entry);
            String description = "Java-Test " + JavaTestClass.className(code);
            long started = System.nanoTime();
            try {
                List<StepResult> results = new ArrayList<>();
                for (JavaTestClass.Outcome outcome : JavaTestClass.run(code, hooks(null, () -> entry, output))) {
                    String message = switch (outcome.result()) {
                        case PASSED -> null;
                        case FAILED -> message(outcome.failure());
                        case SKIPPED, ABORTED -> outcome.reason();
                    };
                    StepResult.Status status = switch (outcome.result()) {
                        case PASSED -> StepResult.Status.PASSED;
                        case FAILED -> StepResult.Status.FAILED;
                        case SKIPPED -> StepResult.Status.SKIPPED;
                        case ABORTED -> StepResult.Status.ABORTED;
                    };
                    results.add(new StepResult(results.size(), description + " · " + outcome.method(), status,
                            outcome.millis(), message == null ? null : variables.redact(message.strip())));
                }
                return new RunResult(entry.name(), results, null, null);
            } catch (Throwable failed) {
                return failedRun(entry, description, started, failed);
            }
        }

        /**
         * What Space Harvester hands into a JUnit class: values as the steps would get them (from the vault), and the
         * screenshot comparison as the playback does it, with the reference images of {@code shown} (the test case the
         * running steps come from); mismatches go to {@code output}.
         */
        private JUnitExport.Hooks hooks(java.util.function.Consumer<String> partOf,
                                        java.util.function.Supplier<TestCaseEntry> shown, Path output) {
            return new JUnitExport.Hooks((text, user) -> {
                try {
                    return variables.resolve(text, project.user(user));
                } catch (ExpressionException missing) {
                    throw new IllegalStateException(missing.getMessage(), missing);
                }
            }, partOf, options.junitStarted(), browser -> {
                Screenshots compare = new Screenshots(source.screenshotReferences(shown.get()), output,
                        options.actionTimeout()).bind(browser);
                return compare::expect;
            }, sentry == null ? null : (context, role) -> openedInClass(context, role, shown.get()));
        }

        /**
         * A new context of a JUnit or Java class (Nachtrag 2b A): watched like one of the normal run, by the same
         * sentry and adapter. A class has no "after the step" for the run, so each of its pages logs in where Playwright
         * looks before an action ({@code addLocatorHandler} on the page's body): at that moment the page is between
         * two actions, as after a step of the normal run; the handler does nothing while no page waits for the login.
         */
        private void openedInClass(Object context, String role, TestCaseEntry entry) {
            // without a role the test case's user, else the project's default user, as in the normal run
            TestUser user = role != null ? project.user(role) : entry == null ? null : userOf(entry);
            if (!(context instanceof BrowserContext browserContext) || user == null) {
                return;
            }
            opened(user, browserContext);
            browserContext.onPage(page -> page.addLocatorHandler(page.locator("body"),
                    handled -> sentry.loginIfNeeded(browserContext),
                    new com.microsoft.playwright.Page.AddLocatorHandlerOptions().setNoWaitAfter(true)));
        }

        private RunResult failedRun(TestCaseEntry entry, String description, long started, Throwable failed) {
            if (failed instanceof Error error && !(failed instanceof AssertionError)) {
                throw error;
            }
            String message = failed.getMessage() == null ? failed.toString() : failed.getMessage();
            return new RunResult(entry.name(), List.of(new StepResult(0, description, StepResult.Status.FAILED,
                    (System.nanoTime() - started) / 1_000_000L, variables.redact(message.strip()))), null, null);
        }

        private List<String> preconditionsOf(TestSuite suite, TestCaseEntry entry) {
            return ProjectRunner.preconditionsOf(project, suite, entry);
        }

        private TestUser userOf(TestCaseEntry entry) {
            return project.user(project.userName(entry, null));
        }

        private TestUser userOf(TestCaseEntry entry, TestStep step) {
            return project.user(project.userName(entry, step));
        }

        /** Before entries onto the innermost level; answers the failed ones. */
        private List<CheckResult> set(String hook, List<ScopeEntry> entries, TestUser user) {
            return setOn(0, hook, entries, user);
        }

        /** Before entries onto the level {@code outward} steps out from the innermost one. */
        private List<CheckResult> setOn(int outward, String hook, List<ScopeEntry> entries, TestUser user) {
            List<CheckResult> failed = new ArrayList<>();
            for (ScopeEntry entry : entries) {
                if (!entry.enabled()) {
                    continue;
                }
                try {
                    variables.setOn(outward, entry, user);
                } catch (ExpressionException | RuntimeException broken) {
                    failed.add(new CheckResult(hook, entry.name(), entry.description(), null, false,
                            variables.redact(message(broken))));
                }
            }
            return failed;
        }

        /** After entries: evaluate, check, report. */
        private List<CheckResult> check(String hook, List<ScopeEntry> entries, TestUser user) {
            List<CheckResult> results = new ArrayList<>();
            for (ScopeEntry entry : entries) {
                if (!entry.enabled()) {
                    continue;
                }
                try {
                    String value = variables.resolve(entry.expression(), user);
                    boolean passed = true;
                    String error = null;
                    if (entry.check() != null && !entry.check().type().isEmpty()) {
                        String expected = variables.resolve(entry.check().expected(), user);
                        passed = entry.check().test(value, expected);
                        if (!passed) {
                            error = "Prüfung nicht erfüllt: " + entry.check().type() + " \"" + expected + "\"";
                        }
                    }
                    results.add(new CheckResult(hook, entry.name(), entry.description(), variables.redact(value),
                            passed, error == null ? null : variables.redact(error)));
                } catch (ExpressionException | RuntimeException broken) {
                    results.add(new CheckResult(hook, entry.name(), entry.description(), null, false,
                            variables.redact(message(broken))));
                }
            }
            return results;
        }

        private static String message(Throwable broken) {
            return broken.getMessage() == null ? broken.getClass().getSimpleName() : broken.getMessage();
        }

        /** The steps of one test case: its users' contexts, its values, its descriptions. */
        private final class Environment implements StepEnvironment {

            private final TestCaseEntry entry;
            private final UserSessions sessions;

            Environment(TestCaseEntry entry, UserSessions sessions) {
                this.entry = entry;
                this.sessions = sessions;
            }

            @Override
            public BrowserContext context(TestStep step) {
                return sessions.context(userOf(entry, step));
            }

            @Override
            public String resolve(String value, TestStep step) {
                try {
                    return variables.resolve(value, userOf(entry, step));
                } catch (ExpressionException missing) {
                    throw new IllegalStateException(missing.getMessage(), missing);
                }
            }

            @Override
            public String redact(String text) {
                return variables.redact(text);
            }

            @Override
            public void afterStep(TestStep step) {
                if (sentry != null) {
                    sentry.loginIfNeeded(context(step));
                }
            }

            @Override
            public String describe(TestStep step) {
                StepBinding binding = entry.binding(step.id());
                StepRole role = binding.role() != null ? binding.role() : StepRole.of(step);
                String what = binding.description().isEmpty() ? variables.redact(step.describe())
                        : binding.description();
                String user = binding.user() != null ? " [" + binding.user() + "]" : "";
                return label(role) + " " + what + user;
            }

            @Override
            public Duration minDuration(TestStep step) {
                return entry.binding(step.id()).minDuration();
            }
        }
    }

    static String label(StepRole role) {
        return switch (role) {
            case GIVEN -> "Given";
            case WHEN -> "When";
            case THEN -> "Then";
        };
    }
}
