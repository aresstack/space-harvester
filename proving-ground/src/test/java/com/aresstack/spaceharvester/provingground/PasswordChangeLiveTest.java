package com.aresstack.spaceharvester.provingground;

import com.aresstack.spaceharvester.browser.runtime.BrowserChannel;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntime;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntimeConfig;
import com.aresstack.spaceharvester.browser.runtime.Readiness;
import com.aresstack.spaceharvester.browser.runtime.RunningBrowser;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.run.Credentials;
import com.aresstack.spaceharvester.provingground.run.ProjectRunner;
import com.aresstack.spaceharvester.provingground.run.RunOptions;
import com.aresstack.spaceharvester.provingground.run.UserCredentials;
import com.aresstack.spaceharvester.provingground.site.FieldLogin;
import com.aresstack.spaceharvester.provingground.site.LoginDetection;
import com.aresstack.spaceharvester.provingground.site.LoginFields;
import com.aresstack.spaceharvester.provingground.site.PasswordChange;
import com.aresstack.spaceharvester.provingground.site.PasswordRules;
import com.aresstack.spaceharvester.provingground.site.SiteLogin;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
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
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Auftrag 3b with a real browser: an invented shop logs in over fields and changes the password on its own page, with
 * and without the field for the current password. The vault of the test is a map the credentials read on every use,
 * as KeePass is read: after „Ja“ the next login of the role takes the new password, after „Nein“ the vault is
 * unchanged. Only a local test server is visited; all data invented.
 */
@Tag("live")
class PasswordChangeLiveTest {

    private static final String USER = "kasse.login";
    private static final String OLD = "Birne.Kern";
    private static final String PAGE = "/konto/passwort";
    private static final String NEW_FIELD = "#neu";
    private static final String REPEAT_FIELD = "#wdh";
    private static final String CURRENT_FIELD = "#alt";
    private static final String SUBMIT = "button[type='submit']";

    @TempDir
    Path data;

    private BrowserRuntime runtime;
    private HttpServer server;
    private String base;
    /** The password the shop takes now. */
    private final AtomicReference<String> shopPassword = new AtomicReference<>(OLD);
    /** Whether the page of the change asks for the current password. */
    private volatile boolean asksCurrent = true;
    /** The vault of the test: entry → password, read on every use. */
    private final Map<String, String> vault = new HashMap<>();

    @BeforeEach
    void start() throws IOException {
        BrowserChannel channel = BrowserChannel.of(System.getenv().getOrDefault("PROVING_GROUND_TEST_CHANNEL",
                BrowserChannel.FIREFOX.id()));
        String executable = System.getenv().getOrDefault("PROVING_GROUND_TEST_EXECUTABLE", "");
        runtime = new BrowserRuntime(BrowserRuntimeConfig.of(channel, executable, data.resolve("browser"),
                Duration.ofMinutes(2)));
        Readiness readiness = runtime.readiness();
        assumeTrue(readiness.isReady(), "SKIPPED (environment-gated live test): " + readiness.render());
        vault.put("Obstladen/Kasse", OLD);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/login", this::login);
        server.createContext("/konto", this::account);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void login(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            send(exchange, 200, "<!doctype html><html lang=\"de\"><head><meta charset=\"utf-8\"><title>Anmeldung"
                    + "</title></head><body><form method=\"post\" action=\"/login\"><input name=\"username\">"
                    + "<input name=\"password\" type=\"password\"><button type=\"submit\">Anmelden</button></form>"
                    + "</body></html>", null);
            return;
        }
        Map<String, String> form = form(exchange);
        if (USER.equals(form.get("username")) && shopPassword.get().equals(form.get("password"))) {
            exchange.getResponseHeaders().set("Location", "/konto");
            send(exchange, 303, "", "session=kasse; Path=/");
        } else {
            send(exchange, 200, "<!doctype html><title>Fehler</title><h1 id=\"status\">Anmeldung fehlgeschlagen</h1>",
                    null);
        }
    }

    private void account(HttpExchange exchange) throws IOException {
        String cookie = exchange.getRequestHeaders().getFirst("Cookie");
        if (cookie == null || !cookie.contains("session=kasse")) {
            exchange.getResponseHeaders().set("Location", "/login");
            send(exchange, 302, "", null);
            return;
        }
        if (exchange.getRequestURI().getPath().equals(PAGE)) {
            if ("POST".equals(exchange.getRequestMethod())) {
                Map<String, String> form = form(exchange);
                boolean currentOk = !asksCurrent || shopPassword.get().equals(form.get("alt"));
                if (currentOk && form.get("neu") != null && form.get("neu").equals(form.get("wdh"))) {
                    shopPassword.set(form.get("neu"));
                    send(exchange, 200, page("Passwort geändert"), null);
                } else {
                    send(exchange, 200, page("Passwort nicht geändert"), null);
                }
                return;
            }
            send(exchange, 200, "<!doctype html><html lang=\"de\"><head><meta charset=\"utf-8\"><title>Passwort"
                    + "</title></head><body><form method=\"post\" action=\"" + PAGE + "\">"
                    + (asksCurrent ? "<input id=\"alt\" name=\"alt\" type=\"password\">" : "")
                    + "<input id=\"neu\" name=\"neu\" type=\"password\"><input id=\"wdh\" name=\"wdh\" "
                    + "type=\"password\"><button type=\"submit\">Ändern</button></form></body></html>", null);
            return;
        }
        send(exchange, 200, page("Konto"), null);
    }

    private static String page(String status) {
        return "<!doctype html><html lang=\"de\"><head><meta charset=\"utf-8\"><title>" + status + "</title></head>"
                + "<body><h1 id=\"status\">" + status + "</h1></body></html>";
    }

    private static Map<String, String> form(HttpExchange exchange) throws IOException {
        Map<String, String> form = new HashMap<>();
        for (String pair : new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                form.put(pair.substring(0, equals), URLDecoder.decode(pair.substring(equals + 1),
                        StandardCharsets.UTF_8));
            }
        }
        return form;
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

    /** The credentials as the app hands them to a run: read from the vault on every use (Auftrag 3b, point 7). */
    private Credentials credentials() {
        return user -> new UserCredentials(USER, () -> vault.get(user.vaultEntry()), () -> null, null, () -> base + "konto");
    }

    private final TestUser role = new TestUser("kasse", "Obstladen/Kasse", "");
    private final TestProject project = new TestProject("Obstladen", null, List.of(), List.of(role), "kasse",
            List.of(), "obst");
    private final SiteLogin login = new SiteLogin(LoginDetection.DEFAULTS, new FieldLogin(LoginFields.DEFAULTS), null);

    /** Logs in as the role in a new context and returns the page reached. */
    private Page logIn(RunningBrowser browser, Credentials credentials) {
        BrowserContext context = browser.browser().newContext();
        return new ProjectRunner().logIn(project, role, context, credentials,
                RunOptions.defaults().withActionTimeout(Duration.ofSeconds(10)).withLogin(login));
    }

    private PasswordChange change(boolean withCurrent) {
        return PasswordChange.NONE.withPath(PAGE).withFields(withCurrent ? CURRENT_FIELD : "", NEW_FIELD,
                REPEAT_FIELD, SUBMIT);
    }

    @Test
    void afterYesTheVaultHoldsTheNewPasswordAndTheNextLoginTakesIt() throws Exception {
        Credentials credentials = credentials();
        String[] asked = new String[2];
        String submitted;
        try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
            Page page = logIn(browser, credentials);
            UserCredentials access = credentials.of(role);
            submitted = change(true).run(page, access.address().get(), access.login(), access.password().get(),
                    (user, old) -> {
                        asked[0] = user;
                        asked[1] = old;
                        return PasswordRules.DEFAULTS.suggest(user, old, LocalDate.now(), new SecureRandom());
                    });
            assertEquals("Passwort geändert", page.locator("#status").textContent());
            assertEquals(USER, asked[0]);
            assertEquals(OLD, asked[1], "the rules compare with the old password");
            assertTrue(PasswordRules.DEFAULTS.violations(submitted, USER, OLD, LocalDate.now()).isEmpty());

            vault.put(role.vaultEntry(), submitted); // „Ja“: the one place the new password is written

            Page again = logIn(browser, credentials);
            assertEquals("Konto", again.locator("#status").textContent(),
                    "the same credentials read the new password at the next login");
        }
        assertEquals(submitted, shopPassword.get());
    }

    @Test
    void withoutAFieldForTheCurrentPasswordAndAfterNoTheVaultIsUnchanged() throws Exception {
        asksCurrent = false;
        Credentials credentials = credentials();
        try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
            Page page = logIn(browser, credentials);
            UserCredentials access = credentials.of(role);
            String submitted = change(false).run(page, access.address().get(), access.login(),
                    access.password().get(), (user, old) -> "Quitte#77");
            assertEquals("Quitte#77", submitted);
            assertEquals("Passwort geändert", page.locator("#status").textContent());
        }
        // „Nein“: nothing written
        assertEquals(OLD, vault.get(role.vaultEntry()));
    }

    @Test
    void cancellingTheDialogSubmitsNothing() throws Exception {
        Credentials credentials = credentials();
        try (RunningBrowser browser = runtime.ephemeral(true, null, false)) {
            Page page = logIn(browser, credentials);
            UserCredentials access = credentials.of(role);
            assertNull(change(true).run(page, access.address().get(), access.login(), access.password().get(),
                    (user, old) -> null));
        }
        assertEquals(OLD, shopPassword.get());
        assertEquals(OLD, vault.get(role.vaultEntry()));
    }
}
