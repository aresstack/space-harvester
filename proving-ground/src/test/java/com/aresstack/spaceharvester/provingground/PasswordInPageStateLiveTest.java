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
            byte[] body = FORM.getBytes(StandardCharsets.UTF_8);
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
}
