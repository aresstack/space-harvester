package com.aresstack.spaceharvester.provingground;

import com.aresstack.spaceharvester.browser.runtime.BrowserChannel;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntime;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntimeConfig;
import com.aresstack.spaceharvester.browser.runtime.Readiness;
import com.aresstack.spaceharvester.browser.runtime.RunningBrowser;
import com.aresstack.spaceharvester.provingground.model.Scope;
import com.aresstack.spaceharvester.provingground.model.ScopeEntry;
import com.aresstack.spaceharvester.provingground.model.StepBinding;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.run.Credentials;
import com.aresstack.spaceharvester.provingground.run.ProjectRunResult;
import com.aresstack.spaceharvester.provingground.run.ProjectRunner;
import com.aresstack.spaceharvester.provingground.player.JUnitExport;
import com.aresstack.spaceharvester.provingground.run.RunOptions;
import com.aresstack.spaceharvester.provingground.run.Totp;
import com.aresstack.spaceharvester.provingground.run.UserCredentials;
import com.aresstack.spaceharvester.provingground.site.FieldLogin;
import com.aresstack.spaceharvester.provingground.site.LoginAdapters;
import com.aresstack.spaceharvester.provingground.site.LoginDetection;
import com.aresstack.spaceharvester.provingground.site.LoginFields;
import com.aresstack.spaceharvester.provingground.site.LoginStrategy;
import com.aresstack.spaceharvester.provingground.site.SiteLogin;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import com.aresstack.spaceharvester.provingground.store.TestCaseFile;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Login adapters with a real browser (ADR 0050 section 6): an invented application redirects to its login page until
 * a session cookie is set. The run sees the redirect, logs in exactly once per page call, with one-time code, as two
 * roles side by side and as the default role, over fields, as own Java compiled at run time and as a recorded test
 * case; a wrong password fails without a loop and without showing it. Browser as in {@link ProjectRunLiveTest}; all
 * data invented, only a local test server is visited.
 */
@Tag("live")
class LoginAdapterLiveTest {

    private static final String SB_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    private static final String LOGIN = """
            <!doctype html><html lang="de"><head><meta charset="utf-8"><title>Anmeldung</title></head><body>
            <form method="post" action="/login?next=%s">
              <label>Benutzer <input name="username"></label>
              <label>Passwort <input name="password" type="password"></label>
              <label>Code <input name="otp"></label>
              <button type="submit">Anmelden</button>
            </form></body></html>
            """;

    /**
     * Task 3: user name, one-time code and password typed into the application again, then a note. The fields stand
     * below a heading: the top middle of a page is under Playwright's recorder toolbar ({@code x-pw-overlay}, top 0,
     * centred, above everything, catching the pointer), which the tester drags aside, a test cannot.
     */
    private static final String FORM = """
            <!doctype html><html lang="de"><head><meta charset="utf-8"><title>Formular</title></head><body>
            <h1>Formular</h1>
            <p><label>Benutzer <input name="kennung"></label></p>
            <p><label>Code <input name="code"></label></p>
            <p><label>Passwort <input name="kennwort" type="password"></label></p>
            <p><label>Notiz <input name="notiz"></label></p>
            <button type="button" onclick="document.getElementById('ok').textContent='Gespeichert'">Speichern</button>
            <p id="ok"></p></body></html>
            """;

    @TempDir
    Path data;

    private BrowserRuntime runtime;
    private HttpServer server;
    private String base;
    /** A central login server (2b B): the same loopback, under its other name, so on another host than the app. */
    private HttpServer central;
    private String centralBase;
    /** Whether the app sends to the central login server instead of its own login page. */
    private volatile boolean viaCentral;
    private final AtomicInteger logins = new AtomicInteger();
    /** Calls of the account page: the JUnit mode costs no page call more than the normal run (2b A). */
    private final AtomicInteger accountCalls = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        BrowserChannel channel = BrowserChannel.of(System.getenv().getOrDefault("PROVING_GROUND_TEST_CHANNEL",
                BrowserChannel.FIREFOX.id()));
        String executable = System.getenv().getOrDefault("PROVING_GROUND_TEST_EXECUTABLE", "");
        runtime = new BrowserRuntime(BrowserRuntimeConfig.of(channel, executable, data.resolve("browser"),
                Duration.ofMinutes(2)));
        Readiness readiness = runtime.readiness();
        assumeTrue(readiness.isReady(), "SKIPPED (environment-gated live test): " + readiness.render());
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/login", this::login);
        server.createContext("/konto", exchange -> {
            accountCalls.incrementAndGet();
            String cookie = exchange.getRequestHeaders().getFirst("Cookie");
            if (cookie == null || !cookie.startsWith("session=")) {
                exchange.getResponseHeaders().set("Location", (viaCentral ? centralBase : "/") + "login?next=/konto");
                send(exchange, 302, "", null);
                return;
            }
            send(exchange, 200, "<!doctype html><html lang=\"de\"><head><meta charset=\"utf-8\"><title>Konto</title>"
                    + "</head><body><h1 id=\"status\">Angemeldet als " + cookie.substring("session=".length())
                    + "</h1><a href=\"/formular\">Formular</a></body></html>", null);
        });
        // task 3: a form where the tester types the role's values again (as a careless application might ask)
        server.createContext("/formular", exchange -> send(exchange, 200, FORM, null));
        // back from the central login server with its ticket: the app sets its own session
        server.createContext("/rueckkehr", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            String ticket = query == null ? "" : query.replaceFirst("^ticket=", "");
            exchange.getResponseHeaders().set("Location", "/konto");
            send(exchange, 303, "", "session=" + ticket + "; Path=/");
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        central = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        central.createContext("/login", this::login);
        // a page of the login server that sends to its login page by itself, not reached via the app
        central.createContext("/weiter", exchange -> {
            exchange.getResponseHeaders().set("Location", "/login?next=/konto");
            send(exchange, 302, "", null);
        });
        central.start();
        centralBase = "http://localhost:" + central.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
        if (central != null) {
            central.stop(0);
        }
    }

    private void login(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            send(exchange, 200, LOGIN.formatted("/konto"), null);
            return;
        }
        logins.incrementAndGet();
        Map<String, String> form = new HashMap<>();
        for (String pair : new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                form.put(pair.substring(0, equals), URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
            }
        }
        Instant now = Instant.now();
        String code = form.getOrDefault("otp", "");
        boolean sb = "sb.login".equals(form.get("username")) && "pw-sb".equals(form.get("password"))
                && (code.equals(Totp.code(SB_SECRET, now))
                || code.equals(Totp.code(SB_SECRET, now.minusSeconds(Totp.DEFAULT_PERIOD_SECONDS))));
        boolean pruefer = "pruefer.login".equals(form.get("username")) && "pw-pruefer".equals(form.get("password"));
        if ((sb || pruefer) && exchange.getHttpContext().getServer() == central) {
            exchange.getResponseHeaders().set("Location", base + "rueckkehr?ticket=" + form.get("username"));
            send(exchange, 303, "", null);
        } else if (sb || pruefer) {
            exchange.getResponseHeaders().set("Location", "/konto");
            send(exchange, 303, "", "session=" + form.get("username") + "; Path=/");
        } else {
            send(exchange, 200, LOGIN.formatted("/konto"), null);
        }
    }

    private static void send(HttpExchange exchange, int status, String html, String cookie) throws IOException {
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        if (cookie != null) {
            exchange.getResponseHeaders().set("Set-Cookie", cookie);
        }
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }

    /** The vault: addresses on the test server's host, so the login page is recognised there. */
    private Credentials vault() {
        return vault(base);
    }

    private Credentials vault(String sbAddress) {
        return user -> switch (user.name()) {
            case "sb" -> new UserCredentials("sb.login", () -> "pw-sb", () -> SB_SECRET, null, () -> sbAddress);
            case "pruefer" -> new UserCredentials("pruefer.login", () -> "pw-pruefer", () -> null, null, () -> base);
            case "falsch" -> new UserCredentials("sb.login", () -> "pw-falsch", () -> SB_SECRET, null, () -> base);
            default -> null;
        };
    }

    @Test
    void overFieldsTwoRolesSideBySideAndTheDefaultRoleEachLoggedInOnce() throws Exception {
        ProjectRunResult result = run(project("sb", "pruefer"), new SiteLogin(LoginDetection.DEFAULTS,
                new FieldLogin(LoginFields.DEFAULTS), null));
        String report = result.render();
        assertTrue(result.passed(), report);
        assertEquals(2, logins.get(), "one login per role, though the page was called twice each: " + report);
        assertFalse(report.contains("pw-sb") || report.contains("pw-pruefer"), report);
        assertEquals(ACCOUNT_CALLS, accountCalls.get(), report);
    }

    /**
     * Account page calls of {@link #project(String, String)} with two roles: the default role's first call (sent to
     * the login page), the server's forward after the login, its second call; the second role's call and forward.
     */
    private static final int ACCOUNT_CALLS = 5;

    @Test
    void ownJavaCompiledAtRunTime() throws Exception {
        ProjectRunResult result = run(project("sb", "pruefer"), new SiteLogin(LoginDetection.DEFAULTS,
                LoginAdapters.compile(LoginAdapters.template("TestAnmeldung")), null));
        assertTrue(result.passed(), result.render());
        assertEquals(2, logins.get(), result.render());
    }

    @Test
    void aRecordedLoginTestCase() throws Exception {
        TestCase recorded = new TestCase("Anmelden", List.of(
                step("page@a", "fill", "input[name=\"username\"]", "{{user.login}}",
                        "page.locator(\"input[name=\\\"username\\\"]\").fill(\"{{user.login}}\");"),
                step("page@a", "fill", "input[name=\"password\"]", "{{secret.Passwort}}",
                        "page.locator(\"input[name=\\\"password\\\"]\").fill(\"{{secret.Passwort}}\");"),
                step("page@a", "fill", "input[name=\"otp\"]", "{{otp()}}",
                        "page.locator(\"input[name=\\\"otp\\\"]\").fill(\"{{otp()}}\");"),
                step("page@a", "click", "button", null, "page.locator(\"button\").click();")));
        ProjectRunResult result = run(project("sb", null), new SiteLogin(LoginDetection.DEFAULTS, null, recorded));
        assertTrue(result.passed(), result.render());
        assertEquals(1, logins.get(), result.render());
    }

    /**
     * 2b C: the block while an adapter runs is per context. The page of the second role is sent to the login page
     * exactly while the first role logs in; it is still logged in at its next step.
     */
    @Test
    void aRedirectOfAnotherRoleDuringALoginIsNotLost() throws Exception {
        LoginStrategy fields = new FieldLogin(LoginFields.DEFAULTS);
        LoginStrategy meanwhile = (page, user) -> {
            if ("sb".equals(user.role())) {
                for (com.microsoft.playwright.BrowserContext other : page.context().browser().contexts()) {
                    if (other != page.context() && !other.pages().isEmpty()) {
                        other.pages().get(0).navigate(base + "konto");
                    }
                }
            }
            fields.performLogin(page, user);
        };
        Path directory = data.resolve("tests");
        TestCase steps = new TestCase("Zwei", List.of(
                step("page@2", "openPage", null, null, "Page page1 = context.newPage();\npage1.navigate(\"{{start}}login\");"),
                step("page@1", "openPage", null, null, "Page page = context.newPage();\npage.navigate(\"{{start}}konto\");"),
                step("page@2", "click", "body", null, "page1.locator(\"body\").click();"),
                TestStep.assertText("page@2", "#status", "Angemeldet als pruefer.login", false).withCode(
                        "assertThat(page1.locator(\"#status\")).hasText(\"Angemeldet als pruefer.login\");")));
        TestCaseFile.write(steps, directory.resolve("zwei/zwei.jsonl"));
        TestCaseEntry entry = TestCaseEntry.of("zwei", "Zwei", "zwei/zwei.jsonl")
                .withBinding(steps.step(0).id(), StepBinding.NONE.withUser("pruefer"))
                .withBinding(steps.step(2).id(), StepBinding.NONE.withUser("pruefer"))
                .withBinding(steps.step(3).id(), StepBinding.NONE.withUser("pruefer"));
        ProjectFile.write(new TestProject("Live", Scope.EMPTY.withBeforeAll(List.of(ScopeEntry.variable("start", base))),
                List.of(), List.of(new TestUser("sb", "Test/SB", ""), new TestUser("pruefer", "Test/Pruefer", "")),
                "sb", List.of(TestSuite.of("zwei", "Zwei", List.of(entry)))), directory);
        ProjectRunResult result = run(ProjectFile.read(directory), new SiteLogin(LoginDetection.DEFAULTS, meanwhile,
                null));
        assertTrue(result.passed(), result.render());
        assertEquals(2, logins.get(), result.render());
    }

    /**
     * 2b B: the app sends to a central login server on another host. With „Anmeldeseite darf auf einem anderen
     * Server liegen“ the run logs in there exactly once (the chain began at the app, the host of the KeePass entry);
     * without it, the login page on the other host is not the app's and nobody logs in.
     */
    @Test
    void aLoginPageOnAnotherServerCountsOnlyWhenAllowed() throws Exception {
        viaCentral = true;
        SiteLogin allowed = new SiteLogin(LoginDetection.DEFAULTS.withOtherServer(true),
                new FieldLogin(LoginFields.DEFAULTS), null);
        ProjectRunResult result = run(project("sb", null), allowed);
        assertTrue(result.passed(), result.render());
        assertEquals(1, logins.get(), "one login on the central server: " + result.render());

        logins.set(0);
        ProjectRunResult notAllowed = run(project("sb", null), new SiteLogin(LoginDetection.DEFAULTS,
                new FieldLogin(LoginFields.DEFAULTS), null));
        assertFalse(notAllowed.passed(), notAllowed.render());
        assertEquals(0, logins.get(), notAllowed.render());
    }

    /**
     * 2b B: a page with /login on another host that was not reached via the app is not logged in, even with the
     * checkbox: neither when a page of that server sends there by itself, nor when a step opens it directly.
     */
    @Test
    void aForeignLoginPageNotReachedViaTheAppIsNotLoggedIn() throws Exception {
        for (String address : List.of(centralBase + "weiter", centralBase + "login")) {
            logins.set(0);
            Path directory = data.resolve("fremd-" + address.length() + address.charAt(address.length() - 1));
            ProjectRunResult result;
            try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
                result = new ProjectRunner().run(project("sb", null, directory, address), directory,
                        user -> browser.browser().newContext(), vault(), RunOptions.defaults()
                                .withActionTimeout(Duration.ofSeconds(3)).withLogin(new SiteLogin(
                                        LoginDetection.DEFAULTS.withOtherServer(true),
                                        new FieldLogin(LoginFields.DEFAULTS), null, true)));
            }
            System.out.println(result.render());
            assertFalse(result.passed(), address + ": " + result.render());
            assertEquals(0, logins.get(), address + ": " + result.render());
        }
    }

    @Test
    void aWrongPasswordFailsOnceWithoutShowingIt() throws Exception {
        ProjectRunResult result = run(project("falsch", null), new SiteLogin(LoginDetection.DEFAULTS,
                new FieldLogin(LoginFields.DEFAULTS), null));
        String report = result.render();
        assertFalse(result.passed(), report);
        String error = result.cases().get(0).steps().failure().error();
        assertTrue(error.contains("Anmeldung als Rolle falsch fehlgeschlagen")
                && error.contains("die Anmeldeseite /login erscheint weiter"), error);
        assertEquals(1, logins.get(), "no loop: " + report);
        assertFalse(report.contains("pw-falsch"), report);
    }

    @Test
    void withoutAnAdapterTheRunStaysOnTheLoginPageAsBefore() throws Exception {
        ProjectRunResult result = run(project("sb", null), null);
        assertFalse(result.passed(), result.render());
        assertEquals(0, logins.get());
    }

    /**
     * „Anmeldung testen“: the address from KeePass is redirected to the login page, or is the login page itself;
     * either way the probe logs in once and names the role and the page reached, never a secret.
     */
    @Test
    void theLoginProbeOpensTheKeePassAddressLogsInAndNamesThePage() throws Exception {
        com.aresstack.spaceharvester.provingground.site.Website site = com.aresstack.spaceharvester.provingground
                .site.Website.named("live", "Live");
        TestUser sb = new TestUser("sb", "Test/SB", "");
        for (String address : List.of(base + "konto", base + "login")) {
            logins.set(0);
            Path directory = data.resolve("probe-" + logins.hashCode() + address.length());
            TestProject probe = com.aresstack.spaceharvester.provingground.site.LoginProbe.write(site, sb, directory);
            ProjectRunResult result;
            try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
                result = new ProjectRunner().run(probe, directory, user -> browser.browser().newContext(),
                        vault(address), RunOptions.defaults().withActionTimeout(Duration.ofSeconds(5))
                                .withLogin(new SiteLogin(LoginDetection.DEFAULTS, new FieldLogin(LoginFields.DEFAULTS),
                                        null, true)));
            }
            String report = com.aresstack.spaceharvester.provingground.site.LoginProbe.report(result, sb);
            assertEquals("Angemeldet als Rolle sb, Seite /konto", report, address + ": " + result.render());
            assertEquals(1, logins.get(), address);
        }
    }

    /** The browser of the exported or Java test: the test's own, as {@link ProjectRunLiveTest} starts it. */
    private static JUnitExport.Launch launch() {
        BrowserChannel channel = BrowserChannel.of(System.getenv().getOrDefault("PROVING_GROUND_TEST_CHANNEL",
                BrowserChannel.FIREFOX.id()));
        String executable = com.aresstack.spaceharvester.browser.runtime.BrowserExecutables.effective(channel.id(),
                System.getenv().getOrDefault("PROVING_GROUND_TEST_EXECUTABLE", ""));
        return new JUnitExport.Launch(channel.firefoxFamily(), channel.launchChannel(), executable, 5000);
    }

    /** {@code project} run as exported JUnit tests (the class opens its own browser), logging in by {@code login}. */
    private ProjectRunResult runAsJUnit(TestProject project, SiteLogin login) {
        ProjectRunResult result = new ProjectRunner().run(project, data.resolve("tests"), user -> {
            throw new AssertionError("the exported test opens its own browser");
        }, vault(), RunOptions.defaults().withActionTimeout(Duration.ofSeconds(5)).withJunit(launch())
                .withLogin(login));
        System.out.println(result.render());
        return result;
    }

    private static SiteLogin fields() {
        return new SiteLogin(LoginDetection.DEFAULTS, new FieldLogin(LoginFields.DEFAULTS), null);
    }

    /**
     * 2b A: the recorded case has no login steps; in JUnit mode the class gets each new context through
     * {@code opened}, and the same sentry and adapter log both roles in, once each, though one class holds both.
     */
    @Test
    void inJUnitModeTheAdapterLogsInBothRolesOfOneClass() throws Exception {
        ProjectRunResult result = runAsJUnit(project("sb", "pruefer"), fields());
        String report = result.render();
        assertTrue(result.passed(), report);
        assertEquals(2, logins.get(), "one login per role: " + report);
        assertFalse(report.contains("pw-sb") || report.contains("pw-pruefer"), report);
        // the handler on body logs in only when a page waits for it: no page call more than in the normal run
        assertEquals(ACCOUNT_CALLS, accountCalls.get(), report);
    }

    /**
     * 2b A: a failed login in JUnit mode ends the test with the sentry's message (once, without a loop, without the
     * password), not with the timeout of the next action. While the adapter types and clicks, Playwright runs no
     * handler of that page (its _performLocatorHandlersCheckpoint returns while a handler runs), so it logs in once.
     */
    @Test
    void inJUnitModeAFailedLoginEndsTheTestWithTheSentrysMessage() throws Exception {
        ProjectRunResult result = runAsJUnit(project("falsch", null), fields());
        String report = result.render();
        assertFalse(result.passed(), report);
        assertTrue(report.contains("Anmeldung als Rolle falsch fehlgeschlagen")
                && report.contains("die Anmeldeseite /login erscheint weiter"), report);
        assertEquals(1, logins.get(), "no loop: " + report);
        assertFalse(report.contains("pw-falsch"), report);
    }

    /** 2b A: the same case as a Java test case (its exported class as the source) logs in the same way. */
    @Test
    void aJavaTestCaseIsLoggedInByTheAdapter() throws Exception {
        TestProject project = javaCase(project("sb", "pruefer"), source -> source);
        ProjectRunResult result = new ProjectRunner().run(project, data.resolve("tests"), user -> {
            throw new AssertionError("the Java test opens its own browser");
        }, vault(), RunOptions.defaults().withActionTimeout(Duration.ofSeconds(5)).withLogin(fields()));
        String report = result.render();
        System.out.println(report);
        assertTrue(result.passed(), report);
        assertEquals(2, logins.get(), report);
    }

    /**
     * 2b A: a class without the field (written before, or by hand) runs as today: nobody logs it in, it stays on the
     * login page and fails there, and handing the other values still works.
     */
    @Test
    void aClassWithoutTheFieldRunsAsToday() throws Exception {
        TestProject project = javaCase(project("sb", null), source -> source
                .replace("public static java.util.function.BiConsumer<Object, String> opened;", "")
                .replaceAll("if \\(opened != null\\) \\{\\s*opened\\.accept\\(context, role\\);\\s*}", ""));
        ProjectRunResult result = new ProjectRunner().run(project, data.resolve("tests"), user -> {
            throw new AssertionError("the Java test opens its own browser");
        }, vault(), RunOptions.defaults().withActionTimeout(Duration.ofSeconds(5)).withLogin(fields()));
        String report = result.render();
        System.out.println(report);
        assertFalse(result.passed(), report);
        assertEquals(0, logins.get(), "nobody logs in: " + report);
        assertTrue(report.contains("Angemeldet als"), "fails at the check on the login page: " + report);
    }

    /**
     * A limit of the handler on body (review of #1842): Playwright runs it before an action and before a waiting
     * check, also one on the page ({@code assertThat(page).hasURL}, seen here: it logs in). A call that does not wait
     * ({@code page.title()}) right after the redirect still sees the login page.
     */
    @Test
    void aCallThatDoesNotWaitRightAfterTheRedirectSeesTheLoginPage() throws Exception {
        ProjectRunResult url = runWithFirst("assertThat(page).hasURL(java.util.regex.Pattern.compile(\".*/konto$\"));");
        assertTrue(url.passed(), url.render());
        assertEquals(1, logins.get(), "the waiting check on the page logs in: " + url.render());

        logins.set(0);
        ProjectRunResult title = runWithFirst("org.junit.jupiter.api.Assertions.assertEquals(\"Konto\", page.title());");
        assertFalse(title.passed(), title.render());
        assertTrue(title.render().contains("but was: <Anmeldung>"), title.render());
        assertEquals(0, logins.get(), title.render());
    }

    /** The account case as a Java test case whose first call after opening the page is {@code probe}. */
    private ProjectRunResult runWithFirst(String probe) throws Exception {
        TestProject project = javaCase(project("sb", null), source -> source.replaceFirst(
                "(assertThat\\(page\\.locator\\(\"#status\"\\)\\)\\.hasText\\()",
                java.util.regex.Matcher.quoteReplacement(probe + "\n    ") + "$1"));
        assertTrue(Files.readString(data.resolve("tests/konto/KontoTest.java")).contains(probe));
        ProjectRunResult result = new ProjectRunner().run(project, data.resolve("tests"), user -> {
            throw new AssertionError("the Java test opens its own browser");
        }, vault(), RunOptions.defaults().withActionTimeout(Duration.ofSeconds(5)).withLogin(fields()));
        System.out.println(result.render());
        return result;
    }

    /**
     * Task 3, acceptance: a test session logged in by the adapter, several actions, feedback passed and failed with a
     * reason, a remark typed and one spoken; times in order on one clock; user name and one-time code as
     * placeholders, no secret value in the file (also not in any page state after the password field was filled);
     * readable while the session is still open (as after a crash); a section cut from it plays as a test case.
     */
    @Test
    void aTestSessionLogsInRecordsAndCutsAPlayableTestCase() throws Exception {
        TestProject project = project("sb", null);
        TestUser sb = project.user("sb");
        Credentials vault = vault(base + "konto");
        Path file = data.resolve("sitzung" + com.aresstack.spaceharvester.provingground.session.SessionLog.EXTENSION);
        java.time.Clock clock = java.time.Clock.systemUTC();
        String code;
        List<com.aresstack.spaceharvester.provingground.session.SessionEntry> whileOpen;
        try (RunningBrowser browser = runtime.ephemeral(true, null, false);
             com.microsoft.playwright.BrowserContext context = browser.browser().newContext()) {
            var log = com.aresstack.spaceharvester.provingground.session.SessionLog.open(file, 0, null);
            var placeholders = new com.aresstack.spaceharvester.provingground.session.Placeholders(vault.of(sb),
                    List.of(), clock, com.aresstack.spaceharvester.provingground.session.Placeholders.DEFAULT_OTP_WINDOWS);
            var session = com.aresstack.spaceharvester.provingground.session.TestSession.start(context, log, clock,
                    placeholders, "Testseite", "sb", null, failed -> { throw new AssertionError(failed); });
            com.microsoft.playwright.Page page = new ProjectRunner().logIn(project, sb, context, vault,
                    RunOptions.defaults().withActionTimeout(Duration.ofSeconds(5)).withLogin(fields()));
            assertEquals(1, logins.get(), "logged in by the adapter");
            // no recorder while the adapter logs in: the glass of its toolbar caught the click on the login button
            // (Firefox in CI: „x-pw-glass intercepts pointer events“)
            assertNull(session.recorder(), "the recorder starts with record()");
            session.record(page);
            page.getByText("Formular").click();
            page.waitForURL("**/formular");
            session.recorder().processPending();
            // a spoken section comes while the user name is half typed: it writes only itself and finishes no step
            // (review of #1847, F), so the half value is nowhere in the file
            page.getByLabel("Benutzer").click();
            page.keyboard().type("sb.lo");
            session.recorder().processPending();
            session.spoken(clock.millis(), clock.millis(), "Ich tippe gerade den Namen");
            page.keyboard().type("gin");
            session.recorder().processPending();
            code = Totp.code(SB_SECRET, clock.instant());
            type(session, page, "Code", code);
            type(session, page, "Passwort", "pw-sb");
            type(session, page, "Notiz", "Zweiter Versuch");
            page.getByText("Speichern").click();
            session.recorder().processPending();
            session.feedback(true, null);
            // a step written by a feedback keeps no page state in the recorder either (review of #1845)
            page.getByLabel("Notiz").click();
            session.recorder().processPending();
            List<TestStep> kept = session.recorder().testCase().steps();
            kept.subList(0, kept.size() - 1).forEach(step -> assertTrue(step.ariaSnapshot() == null,
                    "written, no page state kept: " + step.name()));
            long opened = clock.millis();
            session.feedback(false, "Eine Bestätigung mit Datum");
            session.remark("Speichern dauert lange");
            var speech = new com.aresstack.spaceharvester.provingground.session.SpeechTime(opened);
            session.spoken(speech.at(10), speech.at(20), "Das Feld Notiz ist zu kurz");
            whileOpen = com.aresstack.spaceharvester.provingground.session.SessionLog.read(file);
            session.end();
        }
        String stored = java.nio.file.Files.readString(file);
        System.out.println(stored);
        assertFalse(stored.contains("pw-sb") || stored.contains(code) || stored.contains("sb.login"),
                "no value of the role in the file");
        assertFalse(stored.contains("sb.lo"), "no half typed value in the file: " + stored);
        assertTrue(stored.contains("{{user.login}}") && stored.contains("{{otp()}}")
                && stored.contains("{{secret.Passwort}}"), stored);
        var entries = com.aresstack.spaceharvester.provingground.session.SessionLog.read(file);
        assertTrue(whileOpen.size() >= entries.size() - 2, "written while the session runs: " + whileOpen.size());
        assertTrue(entries.get(0) instanceof com.aresstack.spaceharvester.provingground.session.SessionEntry.Started);
        assertTrue(entries.get(entries.size() - 1)
                instanceof com.aresstack.spaceharvester.provingground.session.SessionEntry.Ended);
        for (int i = 1; i < entries.size(); i++) {
            assertTrue(entries.get(i - 1).at() <= entries.get(i).at(), "in the order of the one clock: " + stored);
        }
        assertEquals(2, entries.stream().filter(entry -> entry
                instanceof com.aresstack.spaceharvester.provingground.session.SessionEntry.Feedback).count());
        assertEquals(3, entries.stream().filter(entry -> entry
                instanceof com.aresstack.spaceharvester.provingground.session.SessionEntry.Remark).count());
        assertEquals(1, entries.stream().filter(entry -> entry
                instanceof com.aresstack.spaceharvester.provingground.session.SessionEntry.Action action
                && "fill".equals(action.step().name()) && "{{user.login}}".equals(action.step().text())).count(),
                "the user name step exactly once, as a placeholder: " + stored);

        // the recorder started on the open page (after the login): exactly one step opens it before the first click
        List<String> beforeClick = new java.util.ArrayList<>();
        for (var entry : entries.subList(1, entries.size())) {
            if (entry instanceof com.aresstack.spaceharvester.provingground.session.SessionEntry.Action action) {
                if ("click".equals(action.step().name())) {
                    break;
                }
                beforeClick.add(action.step().name());
            }
        }
        assertEquals(List.of("navigate"), beforeClick, "one step opens the page: " + stored);
        // a section from the first entry after „start“ plays with one page and one login
        TestCase whole = com.aresstack.spaceharvester.provingground.session.SessionCut.testCase("Alles", entries, 1,
                entries.size() - 1);
        assertEquals(1, whole.steps().stream().map(TestStep::pageGuid).distinct().count(), "one page: " + stored);
        assertEquals(1, play(whole, "alles", vault), "one login for the whole section");

        // the section from the click on „Formular“ to the end plays as a test case, logged in by the adapter
        int from = -1;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i) instanceof com.aresstack.spaceharvester.provingground.session.SessionEntry.Action action
                    && "click".equals(action.step().name())) {
                from = i;
                break;
            }
        }
        assertTrue(from > 0, stored);
        TestCase cut = com.aresstack.spaceharvester.provingground.session.SessionCut.testCase("Formular", entries,
                from, entries.size() - 1);
        cut = new TestCase("Formular", new java.util.ArrayList<>(cut.steps()));
        cut.add(TestStep.assertText(cut.step(1).pageGuid(), "#ok", "Gespeichert", false)
                .withCode("assertThat(page.locator(\"#ok\")).hasText(\"Gespeichert\");"));
        assertEquals(1, play(cut, "formular", vault), "logged in once by the adapter");
    }

    /**
     * ADR 0050, step 8 (Angelo 01.12.2026): a test session recorded while the tester tells what he does becomes a Gherkin
     * proposal whose lines name their actions (here as the chat would map them), and the proposal runs as it is, without
     * writing a feature or a step class into the project: the steps are the code Playwright recorded, the role logs in
     * through the adapter. With {@code GHERKIN_SESSION_OUT} set, the session log is kept there (for the chat's run).
     */
    @Test
    void aToldTestSessionBecomesAGherkinProposalThatRunsFromTheRecording() throws Exception {
        TestProject project = project("sb", null);
        TestUser sb = project.user("sb");
        Credentials vault = vault(base + "konto");
        Path directory = data.resolve("tests");
        Path file = directory.resolve(com.aresstack.spaceharvester.provingground.session.SessionLog.FOLDER)
                .resolve("20261201-101500" + com.aresstack.spaceharvester.provingground.session.SessionLog.EXTENSION);
        java.time.Clock clock = java.time.Clock.systemUTC();
        try (RunningBrowser browser = runtime.ephemeral(true, null, false);
             com.microsoft.playwright.BrowserContext context = browser.browser().newContext()) {
            var log = com.aresstack.spaceharvester.provingground.session.SessionLog.open(file, 0, null);
            var placeholders = new com.aresstack.spaceharvester.provingground.session.Placeholders(vault.of(sb),
                    List.of(), clock, com.aresstack.spaceharvester.provingground.session.Placeholders.DEFAULT_OTP_WINDOWS);
            var session = com.aresstack.spaceharvester.provingground.session.TestSession.start(context, log, clock,
                    placeholders, "Testseite", "sb", null, failed -> { throw new AssertionError(failed); });
            com.microsoft.playwright.Page page = new ProjectRunner().logIn(project, sb, context, vault,
                    RunOptions.defaults().withActionTimeout(Duration.ofSeconds(5)).withLogin(fields()));
            session.record(page);
            long said = clock.millis();
            page.getByText("Formular").click();
            page.waitForURL("**/formular");
            session.recorder().processPending();
            session.spoken(said, clock.millis(), "Ich öffne das Formular für eine neue Notiz");
            said = clock.millis();
            type(session, page, "Notiz", "Rückruf am Montag");
            session.spoken(said, clock.millis(), "Als Notiz schreibe ich Rückruf am Montag");
            said = clock.millis();
            page.getByText("Speichern").click();
            session.recorder().processPending();
            session.spoken(said, clock.millis(), "Jetzt speichere ich, danach muss Gespeichert dastehen");
            session.feedback(true, null);
            session.end();
        }
        var entries = com.aresstack.spaceharvester.provingground.session.SessionLog.read(file);
        var timeline = com.aresstack.spaceharvester.provingground.session.SessionTimeline.of(entries);
        System.out.println(timeline.render());
        String out = System.getenv("GHERKIN_SESSION_OUT");
        if (out != null && !out.isBlank()) {
            java.nio.file.Files.createDirectories(Path.of(out));
            java.nio.file.Files.copy(file, Path.of(out).resolve(file.getFileName()),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        // the chat's mapping: opening and the click on „Formular“, typing the note, saving
        List<Integer> open = new java.util.ArrayList<>();
        List<Integer> note = new java.util.ArrayList<>();
        List<Integer> save = new java.util.ArrayList<>();
        for (var action : timeline.actions()) {
            String selector = String.valueOf(action.step().selector());
            if (selector.contains("Speichern")) {
                save.add(action.number());
            } else if (selector.contains("Notiz")) {
                note.add(action.number());
            } else {
                open.add(action.number());
            }
        }
        // stage 1, as the chat would annotate the recording: each section of code gets its sentence; the value the
        // tester named becomes a parameter
        List<com.aresstack.spaceharvester.provingground.session.GherkinDraft.Step> steps = List.of(
                new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Step("Angenommen",
                        "ich habe das Formular für eine neue Notiz geöffnet", open),
                new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Step("Wenn",
                        "ich als Notiz \"Rückruf am Montag\" eintrage", note),
                new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Step("Und",
                        "ich die Notiz speichere", save));
        var draft = com.aresstack.spaceharvester.provingground.session.GherkinDraft.ofSteps(steps, "von Hand",
                clock.millis());
        var stepsCheck = draft.checkSteps(timeline);
        assertTrue(stepsCheck.fits(), stepsCheck.render());
        String stepClass = draft.steps("Sitzung", timeline, List.of());
        System.out.println(stepClass);
        assertTrue(stepClass.contains("@Wenn(\"ich als Notiz {string} eintrage\")"), stepClass);
        // stage 2: a feature of the known steps, the second scenario uses the step with another value
        draft = draft.withFeature("Notizen", List.of(
                new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Scenario("Rückruf notieren",
                        List.of(new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Line("Angenommen",
                                        "ich habe das Formular für eine neue Notiz geöffnet"),
                                new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Line("Wenn",
                                        "ich als Notiz \"Rückruf am Montag\" eintrage"),
                                new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Line("Und",
                                        "ich die Notiz speichere"))),
                new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Scenario("Termin notieren",
                        List.of(new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Line("Angenommen",
                                        "ich habe das Formular für eine neue Notiz geöffnet"),
                                new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Line("Wenn",
                                        "ich als Notiz \"Termin am Dienstag\" eintrage"),
                                new com.aresstack.spaceharvester.provingground.session.GherkinDraft.Line("Und",
                                        "ich die Notiz speichere")))), "von Hand", clock.millis());
        var featureCheck = draft.checkFeature(timeline, ProjectFile.readSteps(directory));
        assertTrue(featureCheck.fits(), featureCheck.render());
        draft.write(file);
        var runnable = com.aresstack.spaceharvester.provingground.session.DraftProject.of(project, directory,
                "20261201-101500",
                com.aresstack.spaceharvester.provingground.session.GherkinDraft.read(file).orElseThrow(), timeline,
                com.aresstack.spaceharvester.provingground.session.DraftProject.role(timeline), data.resolve("lauf"));
        ProjectRunResult result;
        try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
            result = new ProjectRunner().run(runnable.project(), runnable.source(),
                    user -> browser.browser().newContext(), vault, RunOptions.defaults()
                            .withActionTimeout(Duration.ofSeconds(5)).withLogin(fields())
                            .withOnly(List.of(runnable.reference())));
        }
        String report = result.render();
        System.out.println(report);
        assertTrue(result.passed(), report);
        assertEquals(6, result.cases().get(0).steps().steps().size(), "one result per line: " + report);
        assertFalse(java.nio.file.Files.exists(directory.resolve("schritte")), "no step class in the project");
    }

    /**
     * ADR 0050, step 5: a Gherkin test case on Cucumber-JVM. Its first line plays the recorded test case „Konto“ as a
     * step, the other lines are Java steps of the project compiled at run time; the steps get the run's pages, logged
     * in through the adapter, also a second role's page opened in the middle of a line, once each.
     */
    @Test
    void aGherkinTestCaseRunsOnCucumberWithTheRunsLoggedInPages() throws Exception {
        Path directory = data.resolve("tests");
        TestProject recorded = project("sb", null);
        java.nio.file.Files.writeString(directory.resolve("konto/formular.feature"), """
                # language: de
                Funktionalität: Formular

                  Szenario: Notiz speichern
                    Angenommen der Testfall "konto/konto" wurde abgespielt
                    Wenn ich im Formular die Notiz "Hallo" speichere
                    Dann steht "Gespeichert" unter dem Formular
                    Und als pruefer steht "Angemeldet als pruefer.login" auf dem Konto
                """);
        java.nio.file.Files.createDirectories(directory.resolve(ProjectFile.STEPS_FOLDER));
        java.nio.file.Files.writeString(ProjectFile.stepFile(directory, "Formular"), """
                package schritte;

                import com.aresstack.spaceharvester.provingground.gherkin.Browser;
                import com.microsoft.playwright.Page;
                import io.cucumber.java.de.Dann;
                import io.cucumber.java.de.Wenn;

                import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

                public class Formular {

                    @Wenn("ich im Formular die Notiz {string} speichere")
                    public void speichern(String notiz) {
                        Page page = Browser.page();
                        page.navigate(Browser.value("{{start}}formular"));
                        page.getByLabel("Notiz").fill(notiz);
                        page.getByText("Speichern").click();
                    }

                    @Dann("steht {string} unter dem Formular")
                    public void gespeichert(String text) {
                        assertThat(Browser.page().locator("#ok")).hasText(text);
                    }

                    @Dann("als {word} steht {string} auf dem Konto")
                    public void konto(String rolle, String text) {
                        Page page = Browser.page(rolle);
                        page.navigate(Browser.value("{{start}}konto"));
                        assertThat(page.locator("#status")).hasText(text);
                    }
                }
                """);
        TestSuite suite = recorded.suites().get(0);
        TestProject project = new TestProject(recorded.name(), recorded.scope(), recorded.preconditions(),
                recorded.users(), recorded.defaultUser(), List.of(TestSuite.of(suite.id(), suite.name(),
                List.of(suite.cases().get(0), TestCaseEntry.of("formular", "Formular", "konto/konto.jsonl")
                        .withFeatureFile("konto/formular.feature")))));
        ProjectFile.write(project, directory);
        ProjectRunResult result;
        try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
            result = new ProjectRunner().run(ProjectFile.read(directory), directory,
                    user -> browser.browser().newContext(), vault(), RunOptions.defaults()
                            .withActionTimeout(Duration.ofSeconds(5)).withLogin(fields())
                            .withOnly(List.of("konto/formular")));
        }
        String report = result.render();
        System.out.println(report);
        assertTrue(result.passed(), report);
        assertTrue(report.contains("Notiz speichern › Wenn ich im Formular die Notiz \"Hallo\" speichere"), report);
        assertEquals(2, logins.get(), "sb by the recorded case, pruefer in the middle of a line, once each: "
                + report);
        assertFalse(report.contains("pw-sb") || report.contains("pw-pruefer"), report);
    }

    /** Plays {@code cut} as the only case of a project as role sb; passes or fails the test, gives the logins. */
    private int play(TestCase cut, String id, Credentials vault) throws Exception {
        Path directory = data.resolve("schnitt-" + id);
        TestCaseFile.write(cut, directory.resolve(id + "/" + id + ".jsonl"));
        ProjectFile.write(new TestProject("Live", Scope.EMPTY, List.of(), List.of(new TestUser("sb", "Test/SB", "")),
                "sb", List.of(TestSuite.of(id, cut.name(), List.of(TestCaseEntry.of(id, cut.name(),
                        id + "/" + id + ".jsonl"))))), directory);
        logins.set(0);
        ProjectRunResult played;
        try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
            played = new ProjectRunner().run(ProjectFile.read(directory), directory,
                    user -> browser.browser().newContext(), vault, RunOptions.defaults()
                            .withActionTimeout(Duration.ofSeconds(5)).withLogin(fields()));
        }
        System.out.println(played.render());
        assertTrue(played.passed(), played.render());
        return logins.get();
    }

    /** Clicks the field labelled {@code label} and types {@code text}, as a tester does. */
    private static void type(com.aresstack.spaceharvester.provingground.session.TestSession session,
                             com.microsoft.playwright.Page page, String label, String text) {
        page.getByLabel(label).click();
        page.keyboard().type(text);
        session.recorder().processPending();
    }

    /** {@code project}'s case made a Java test case: its exported class, changed by {@code edit}, as its source. */
    private TestProject javaCase(TestProject project, java.util.function.UnaryOperator<String> edit)
            throws IOException {
        Path directory = data.resolve("tests");
        ProjectRunner.CaseExport export = ProjectRunner.export(project, ProjectRunner.files(directory), "konto/konto",
                launch());
        String source = edit.apply(export.export().source());
        if (source.contains("opened")) {
            assertTrue(source.contains("Anmelde-Adapter"), "the class says the login is not part of it");
        }
        TestSuite suite = project.suites().get(0);
        TestCaseEntry entry = suite.cases().get(0).withJavaFile("konto/" + export.export().className() + ".java");
        ProjectFile.writeJava(directory, entry, source);
        TestProject changed = project.withSuite(suite.withCase(entry));
        ProjectFile.write(changed, directory);
        return ProjectFile.read(directory);
    }

    private ProjectRunResult run(TestProject project, SiteLogin login) throws Exception {
        Path directory = data.resolve("tests");
        try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
            RunOptions options = RunOptions.defaults().withActionTimeout(Duration.ofSeconds(5));
            ProjectRunResult result = new ProjectRunner().run(project, directory,
                    user -> browser.browser().newContext(), vault(), login == null ? options
                            : options.withLogin(login));
            System.out.println(result.render());
            return result;
        }
    }

    private static TestStep step(String page, String name, String selector, String text, String code) {
        JsonObject action = new JsonObject();
        action.addProperty("name", name);
        if (selector != null) {
            action.addProperty("selector", selector);
        }
        if (text != null) {
            action.addProperty("text", text);
        }
        return TestStep.action(page, action).withCode(code);
    }

    /**
     * One test case that opens the account twice as the default role and, when {@code second} is set, once as that
     * role; every page call is redirected to the login page until the role is logged in.
     */
    private TestProject project(String defaultRole, String second) throws IOException {
        return project(defaultRole, second, data.resolve("tests"), base + "konto");
    }

    /** As above, the page called being {@code address}. */
    private TestProject project(String defaultRole, String second, Path directory, String address)
            throws IOException {
        String login = defaultRole.equals("falsch") ? "sb.login" : defaultRole + ".login";
        List<TestStep> steps = new java.util.ArrayList<>(List.of(
                step("page@1", "openPage", null, null,
                        "Page page = context.newPage();\npage.navigate(\"{{konto}}\");"),
                TestStep.assertText("page@1", "#status", "Angemeldet als " + login, false).withCode(
                        "assertThat(page.locator(\"#status\")).hasText(\"Angemeldet als " + login + "\");"),
                step("page@1", "navigate", null, null, "page.navigate(\"{{konto}}\");"),
                TestStep.assertText("page@1", "#status", "Angemeldet als " + login, false).withCode(
                        "assertThat(page.locator(\"#status\")).hasText(\"Angemeldet als " + login + "\");")));
        if (second != null) {
            steps.add(step("page@2", "openPage", null, null,
                    "Page page1 = context.newPage();\npage1.navigate(\"{{start}}konto\");"));
            steps.add(TestStep.assertText("page@2", "#status", "Angemeldet als " + second + ".login", false)
                    .withCode("assertThat(page1.locator(\"#status\")).hasText(\"Angemeldet als " + second
                            + ".login\");"));
        }
        TestCase konto = new TestCase("Konto", steps);
        TestCaseFile.write(konto, directory.resolve("konto/konto.jsonl"));
        TestCaseEntry entry = TestCaseEntry.of("konto", "Konto", "konto/konto.jsonl");
        if (second != null) {
            entry = entry.withBinding(konto.step(4).id(), StepBinding.NONE.withUser(second))
                    .withBinding(konto.step(5).id(), StepBinding.NONE.withUser(second));
        }
        TestProject model = new TestProject("Live", Scope.EMPTY.withBeforeAll(List.of(
                ScopeEntry.variable("start", base), ScopeEntry.variable("konto", address))), List.of(),
                List.of(new TestUser("sb", "Test/SB", ""), new TestUser("pruefer", "Test/Pruefer", ""),
                        new TestUser("falsch", "Test/Falsch", "")), defaultRole,
                List.of(TestSuite.of("konto", "Konto", List.of(entry))));
        ProjectFile.write(model, directory);
        return ProjectFile.read(directory);
    }
}
