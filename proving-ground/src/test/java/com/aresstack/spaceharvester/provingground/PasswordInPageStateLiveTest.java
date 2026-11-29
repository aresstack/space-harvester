package com.aresstack.spaceharvester.provingground;

import com.aresstack.spaceharvester.browser.runtime.BrowserChannel;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntime;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntimeConfig;
import com.aresstack.spaceharvester.browser.runtime.Readiness;
import com.aresstack.spaceharvester.browser.runtime.RunningBrowser;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.player.PlaybackOptions;
import com.aresstack.spaceharvester.provingground.player.RunResult;
import com.aresstack.spaceharvester.provingground.player.TestPlayer;
import com.aresstack.spaceharvester.provingground.recorder.Recorder;
import com.aresstack.spaceharvester.provingground.recorder.RecorderOptions;
import com.aresstack.spaceharvester.provingground.store.TestCaseFile;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Versuch 0b: a check of the page state ({@code assertSnapshot}, Playwright's "Assert snapshot") over a filled password
 * field keeps no part of the password, whatever Playwright makes of it (its pattern for digits, YAML quotes,
 * characters with a meaning in patterns), also where the page shows the password as text or in a name (heading, cell,
 * button); the page states of the
 * other actions neither. Played back with the password from outside, the check holds. Only a local test server is
 * visited; all passwords invented. Browser as in {@link RecordAndPlayLiveTest}.
 */
@Tag("live")
class PasswordInPageStateLiveTest {

    /** The password field, and the page showing what was typed (as a careless application might). */
    private static final String FORM = """
            <!doctype html><html lang="de"><head><meta charset="utf-8"><title>Anmeldung</title></head><body>
            <div id="app">
              <label>Passwort <input type="password" name="pw"></label>
              <p id="echo"></p>
              <h2 id="title"></h2>
              <table><tr><td id="cell"></td></tr></table>
              <button type="button" id="again"></button>
              <label>Name <input name="name"></label>
            </div>
            <script>
              document.querySelector('[name=pw]').addEventListener('input', event => {
                document.getElementById('echo').textContent = 'Eingegeben: ' + event.target.value;
                // in names too: a heading, a cell with ": " in it, a button
                document.getElementById('title').textContent = event.target.value;
                document.getElementById('cell').textContent = 'Code: ' + event.target.value;
                document.getElementById('again').textContent = event.target.value;
              });
            </script></body></html>
            """;

    /** A short PIN, and a later page whose address and locators hold a longer number beginning with it (29.11.). */
    private static final String PIN_FORM = """
            <!doctype html><html lang="de"><head><meta charset="utf-8"><title>PIN</title></head><body>
              <label>PIN <input type="password" name="pin"></label>
              <a href="/kunde/12345">Kunde 12345</a>
            </body></html>
            """;
    private static final String CUSTOMER = """
            <!doctype html><html lang="de"><head><meta charset="utf-8"><title>Kunde</title></head><body>
              <h1>Kunde 12345</h1>
              <button type="button" onclick="this.textContent = 'Akte geöffnet'">Akte 12345 öffnen</button>
            </body></html>
            """;

    @TempDir
    Path data;

    private BrowserRuntime runtime;
    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws IOException {
        BrowserChannel channel = BrowserChannel.of(System.getenv().getOrDefault("PROVING_GROUND_TEST_CHANNEL",
                BrowserChannel.FIREFOX.id()));
        String executable = System.getenv().getOrDefault("PROVING_GROUND_TEST_EXECUTABLE", "");
        runtime = new BrowserRuntime(BrowserRuntimeConfig.of(channel, executable, data, Duration.ofMinutes(2)));
        Readiness readiness = runtime.readiness();
        assumeTrue(readiness.isReady(), "SKIPPED (environment-gated live test): " + readiness.render());
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String page = path.startsWith("/pin") ? PIN_FORM : path.startsWith("/kunde/") ? CUSTOMER : FORM;
            byte[] body = page.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    /**
     * {@code password}, and the parts of it that must not be anywhere (Playwright's pattern keeps the rest): digits
     * with letters, digits only, digits at several places, characters with a meaning in patterns and YAML.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '\'', value = {
            "Zebra-7319|Zebra",
            "73194628|73194628",
            "ab12cd34-56|ab12cd34",
            "Pa.s(s)*w/rd\"9|Pa.s(s)*w/rd",
            "'-Ab 12: #x'|-Ab"})
    void aSnapshotCheckOverAFilledPasswordFieldKeepsNoPartOfIt(String password, String part) throws Exception {
        TestCase recorded = new TestCase("Seitenzustand");
        try (RunningBrowser browser = runtime.ephemeral(true, null, false);
             BrowserContext context = browser.browser().newContext();
             Recorder recorder = Recorder.start(context, recorded, RecorderOptions.defaults())) {
            Page page = context.newPage();
            page.navigate(base);
            recorder.processPending();
            page.getByLabel("Passwort").click();
            page.keyboard().type(password);
            recorder.processPending();
            // what Playwright's toolbar button "Assert snapshot" does in the page, then a click on a free spot
            page.evaluate("mode => window.__pw_recorderSetMode(mode)", "assertingSnapshot");
            page.locator("#app").click(new Locator.ClickOptions().setPosition(400, 2));
            page.evaluate("mode => window.__pw_recorderSetMode(mode)", "recording");
            page.getByLabel("Name").click();
            page.keyboard().type("Bea");
            recorder.processPending();
            recorder.stop();
        }
        recorded.steps().forEach(step -> System.out.println("  " + step.name() + " " + step.code()
                + " " + step.actionJson()));
        TestStep check = recorded.steps().stream().filter(step -> "assertSnapshot".equals(step.name())).findFirst()
                .orElseThrow(() -> new AssertionError("no snapshot check recorded: " + recorded.steps()));
        assertTrue(check.ariaSnapshot().contains("textbox \"Passwort\""), check.ariaSnapshot());
        assertTrue(check.ariaSnapshot().contains("Eingegeben"), "the page shows the password: " + check.ariaSnapshot());
        recorded.steps().forEach(step -> assertFalse(step.toJson().toString().contains(part)
                || String.valueOf(step.ariaSnapshot()).contains(part), "no part of the password: " + step.toJson()));

        Path file = data.resolve("tests").resolve("seitenzustand" + TestCaseFile.EXTENSION);
        TestCaseFile.write(recorded, file);
        String stored = Files.readString(file, StandardCharsets.UTF_8);
        assertFalse(stored.contains(part), "no part of the password in the file: " + stored);

        // the check still compares the rest of the page and holds when played back with the password from outside
        try (RunningBrowser browser = runtime.ephemeral(true, null, false);
             BrowserContext context = browser.browser().newContext()) {
            RunResult result = new TestPlayer().play(TestCaseFile.read(file), context, PlaybackOptions.defaults()
                    .withVariables(Map.of("secret.Passwort", password)));
            System.out.println(result.render());
            assertTrue(result.passed(), result.render());
        }
    }

    /**
     * 29.11., rule 4: a short PIN („1234“), later a link and a button whose names hold „12345“ and an address with it.
     * The steps stay as recorded, a notice names them without the value, and the case plays with another PIN.
     */
    @org.junit.jupiter.api.Test
    void aShortPinInALaterLocatorLeavesTheStepAndIsNamed() throws Exception {
        String pin = "1234";
        TestCase recorded = new TestCase("PIN");
        java.util.List<String> notices = new java.util.concurrent.CopyOnWriteArrayList<>();
        try (RunningBrowser browser = runtime.ephemeral(true, null, false);
             BrowserContext context = browser.browser().newContext();
             Recorder recorder = Recorder.start(context, recorded, RecorderOptions.defaults())) {
            recorder.onNotice(notices::add);
            Page page = context.newPage();
            page.navigate(base + "pin");
            recorder.processPending();
            page.getByLabel("PIN").click();
            page.keyboard().type(pin);
            recorder.processPending();
            page.getByText("Kunde 12345").click();
            page.waitForURL("**/kunde/12345");
            recorder.processPending();
            page.getByText("Akte 12345 öffnen").click();
            recorder.processPending();
            recorder.stop();
        }
        recorded.steps().forEach(step -> System.out.println("  " + step.name() + " " + step.code()
                + " " + step.actionJson()));
        java.util.List<TestStep> clicks = recorded.steps().stream()
                .filter(step -> "click".equals(step.name()) && step.selector().contains("12345")).toList();
        // Playwright picks the shortest unique name: the link may be „Kunde“, the button keeps „Akte 12345 öffnen“
        assertFalse(clicks.isEmpty(), "the step stays: " + recorded.steps());
        clicks.forEach(step -> assertFalse(step.selector().contains("{{") || step.code().contains("{{"),
                "locator and code unchanged: " + step.toJson()));
        assertTrue(clicks.get(0).code().contains("12345"), clicks.get(0).code());
        assertFalse(notices.isEmpty(), "a notice names the steps");
        notices.forEach(notice -> {
            assertTrue(notice.matches("Schritt \\d+ enthält eine Zeichenfolge, die einem Passwort gleicht\\. "
                    + "Bitte prüfen\\."), notice);
            assertFalse(notice.contains(pin), notice);
        });

        Path file = data.resolve("tests").resolve("pin" + TestCaseFile.EXTENSION);
        TestCaseFile.write(recorded, file);
        try (RunningBrowser browser = runtime.ephemeral(true, null, false);
             BrowserContext context = browser.browser().newContext()) {
            RunResult result = new TestPlayer().play(TestCaseFile.read(file), context, PlaybackOptions.defaults()
                    .withVariables(Map.of("secret.PIN", "9876")));
            System.out.println(result.render());
            assertTrue(result.passed(), result.render());
        }
    }

    /**
     * A test case saved before #1836, its check holding the password as Playwright's pattern: the run plays it as
     * before (green), names the check in its result without the value, and changes nothing in the file.
     */
    @org.junit.jupiter.api.Test
    void aSavedCheckWithThePasswordIsNamedByTheRunAndTheFileStays() throws Exception {
        String password = "Zebra-7319";
        Path directory = data.resolve("projekt");
        com.aresstack.spaceharvester.provingground.model.TestCase saved = new TestCase("Alt", java.util.List.of(
                step("openPage", null, null, "Page page = context.newPage();\npage.navigate(\"{{start}}\");"),
                step("fill", "internal:label=\"Passwort\"i", "{{secret.Passwort}}",
                        "page.getByLabel(\"Passwort\").fill(\"{{secret.Passwort}}\");"),
                step("assertSnapshot", "#app", null,
                        "assertThat(page.locator(\"#app\")).matchesAriaSnapshot(\"- paragraph: \\\"/Eingegeben: Zebra-\\\\\\\\d+/\\\"\");")
                        .withAriaSnapshot("- paragraph: \"/Eingegeben: Zebra-\\\\d+/\"")));
        Path file = directory.resolve("alt/alt.jsonl");
        TestCaseFile.write(saved, file);
        String before = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(before.contains("Zebra"), "saved as before #1836: " + before);
        com.aresstack.spaceharvester.provingground.model.TestCaseEntry entry =
                com.aresstack.spaceharvester.provingground.model.TestCaseEntry.of("alt", "Alt", "alt/alt.jsonl");
        com.aresstack.spaceharvester.provingground.store.ProjectFile.write(
                new com.aresstack.spaceharvester.provingground.model.TestProject("Live",
                        com.aresstack.spaceharvester.provingground.model.Scope.EMPTY.withBeforeAll(java.util.List.of(
                                com.aresstack.spaceharvester.provingground.model.ScopeEntry.variable("start", base))),
                        java.util.List.of(), java.util.List.of(
                        new com.aresstack.spaceharvester.provingground.model.TestUser("sb", "Test/SB", "")), "sb",
                        java.util.List.of(com.aresstack.spaceharvester.provingground.model.TestSuite.of("alt", "Alt",
                                java.util.List.of(entry)))), directory);
        com.aresstack.spaceharvester.provingground.run.Credentials vault = user ->
                new com.aresstack.spaceharvester.provingground.run.UserCredentials("bea.login", () -> password,
                        () -> null);
        com.aresstack.spaceharvester.provingground.run.ProjectRunResult result;
        try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
            result = new com.aresstack.spaceharvester.provingground.run.ProjectRunner().run(
                    com.aresstack.spaceharvester.provingground.store.ProjectFile.read(directory), directory,
                    user -> browser.browser().newContext(), vault,
                    com.aresstack.spaceharvester.provingground.run.RunOptions.defaults()
                            .withActionTimeout(Duration.ofSeconds(5)));
        }
        String report = result.render();
        System.out.println(report);
        assertTrue(result.passed(), "the run goes on as before: " + report);
        assertEquals(java.util.List.of(3), result.cases().get(0).secretChecks(), report);
        assertTrue(report.contains("Prüfung in Schritt 3 von „Alt“ enthält ein Passwort"), report);
        assertFalse(report.contains(password), report);
        assertEquals(before, Files.readString(file, StandardCharsets.UTF_8), "nothing changes without a click");
    }

    private static TestStep step(String name, String selector, String text, String code) {
        com.google.gson.JsonObject action = new com.google.gson.JsonObject();
        action.addProperty("name", name);
        if (selector != null) {
            action.addProperty("selector", selector);
        }
        if (text != null) {
            action.addProperty("text", text);
        }
        return TestStep.action("page@1", action).withCode(code);
    }
}
