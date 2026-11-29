package com.aresstack.spaceharvester.browser.runtime;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Real browser starts through the runtime. In CI it runs against the installed standard Firefox (acceptance of
 * ADR 0046: no additional browser install), locally against whatever {@code BROWSER_RUNTIME_TEST_CHANNEL}
 * (firefox, chrome, msedge, camoufox; default firefox) and {@code BROWSER_RUNTIME_TEST_EXECUTABLE} name. Skips when
 * that browser is not there. Only a local test server is visited.
 */
@Tag("live")
class BrowserRuntimeLiveTest {

    /** The id the manifest key of the test extension fixes (test resources, test-extension/manifest.json). */
    private static final String TEST_EXTENSION_ID = "ofpaeodcbjebddnanmlejfdbngidmjlg";
    private static final double NAVIGATION_MILLIS = Duration.ofSeconds(30).toMillis();

    @TempDir
    Path data;

    private BrowserRuntime runtime;
    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws IOException {
        BrowserChannel channel = BrowserChannel.of(System.getenv().getOrDefault("BROWSER_RUNTIME_TEST_CHANNEL",
                BrowserChannel.FIREFOX.id()));
        String executable = System.getenv().getOrDefault("BROWSER_RUNTIME_TEST_EXECUTABLE", "");
        runtime = new BrowserRuntime(BrowserRuntimeConfig.of(channel, executable, data, Duration.ofMinutes(2)));
        Readiness readiness = runtime.readiness();
        assumeTrue(readiness.isReady(), "SKIPPED (environment-gated live test): " + readiness.render());
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String name = exchange.getRequestURI().getPath().replace("/", "");
            byte[] body = ("<!doctype html><html><head><title>" + name + "</title></head><body><p>page " + name
                    + "</p></body></html>").getBytes(StandardCharsets.UTF_8);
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
     * The chat's browser and the search browser of one round start at the same moment: the launches run one after
     * the other, each against its own start limit, and both browsers come up.
     */
    @Test
    void twoStartsAtOnceLaunchOneAfterTheOther() throws Exception {
        java.util.concurrent.ExecutorService starts = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<RunningBrowser> chat = starts.submit(
                    () -> runtime.persistent("chat-at-once", true, null));
            java.util.concurrent.Future<RunningBrowser> search = starts.submit(
                    () -> runtime.ephemeral(true, null));
            try (RunningBrowser first = chat.get(); RunningBrowser second = search.get()) {
                assertNotNull(first.browser());
                assertNotNull(second.browser());
            }
            assertEquals(1, BrowserRuntime.mostLaunchesAtOnce(), "never two launches side by side");
        } finally {
            starts.shutdownNow();
        }
    }

    /** playwright4j#79: without the back-forward cache a history traversal settles and page.url() follows it. */
    @Test
    void backNavigationSettlesOnAPersistentProfile() throws Exception {
        try (RunningBrowser browser = runtime.persistent("chat-back", true, null)) {
            BrowserContext context = browser.context();
            assertNotNull(context);
            Page page = context.pages().isEmpty() ? context.newPage() : context.pages().get(0);
            assertBackSettles(page);
        }
    }

    @Test
    void backNavigationSettlesOnAnEphemeralBrowser() throws Exception {
        try (RunningBrowser browser = runtime.ephemeral(true, null)) {
            assertNull(browser.context(), "contexts of an ephemeral browser come from the caller");
            BrowserContext context = browser.browser().newContext();
            assertBackSettles(context.newPage());
            context.close();
        }
    }

    private void assertBackSettles(Page page) {
        page.setDefaultTimeout(NAVIGATION_MILLIS);
        page.navigate(base + "first");
        page.navigate(base + "second");
        page.goBack();
        assertEquals(base + "first", page.url());
        assertEquals("first", page.title());
        page.goForward();
        assertEquals(base + "second", page.url());
    }

    /** research4j #1: a lasting profile of its own per key; sign-ins (cookies) survive a restart. */
    @Test
    void theProfileOfAKeyLastsAcrossRestartsAndIsLockedWhileItRuns() throws Exception {
        Path profile;
        try (RunningBrowser first = runtime.persistent("chat-a", true, null)) {
            profile = first.profileDirectory();
            assertTrue(profile.startsWith(data.resolve("browser-profiles").resolve(runtime.config().channel().id())),
                    "the profile lies in the host's data folder, never in the user's browser profile: " + profile);
            Page page = first.context().pages().isEmpty() ? first.context().newPage() : first.context().pages().get(0);
            page.navigate(base + "login");
            page.evaluate("() => { document.cookie = 'signedIn=yes; max-age=86400; path=/'; }");
            try (RunningBrowser overlapping = runtime.persistent("chat-a", true, null)) {
                assertFalse(profile.equals(overlapping.profileDirectory()),
                        "a second browser of the same profile never shares it");
            }
        }
        try (RunningBrowser again = runtime.persistent("chat-a", true, null)) {
            assertEquals(profile, again.profileDirectory());
            // Chromium writes its cookie store only every 30 s and not on close (measured 27.11.2026 with Chromium:
            // the cookie survived only after a 35 s wait), so the sign-in check holds for Firefox and Camoufox.
            assumeTrue(runtime.config().channel().firefoxFamily(),
                    "Chromium does not flush its cookie store on close");
            Page page = again.context().pages().isEmpty() ? again.context().newPage() : again.context().pages().get(0);
            page.navigate(base + "again");
            assertTrue(String.valueOf(page.evaluate("() => document.cookie")).contains("signedIn=yes"),
                    "the sign-in survived the restart");
        }
    }

    /** Chrome/Edge: an unpacked extension is loaded over the DevTools protocol and runs in the pages. */
    @Test
    void chromeAndEdgeLoadTheExtensionOnAPersistentProfile() throws Exception {
        assumeTrue(!runtime.config().channel().firefoxFamily(), "the extension path is for Chrome/Edge");
        try (RunningBrowser browser = runtime.persistent("chat-extension", true, testExtension())) {
            assertTrue(browser.addonLoaded(), "extension not loaded: " + browser.addonFailure());
            Page page = browser.context().pages().isEmpty() ? browser.context().newPage()
                    : browser.context().pages().get(0);
            page.navigate(base + "extension");
            page.waitForSelector("html[data-runtime-test-extension=loaded]");
        }
    }

    /**
     * The installed Firefox: the add-on is installed after the start as a temporary add-on over Playwright's BiDi
     * session and runs in the pages, on a lasting profile and on an ephemeral browser.
     */
    @Test
    void theInstalledFirefoxLoadsTheAddon() throws Exception {
        assumeTrue(runtime.config().channel() == BrowserChannel.FIREFOX, "the BiDi add-on path is for Firefox");
        try (RunningBrowser browser = runtime.persistent("chat-addon", true, testExtension())) {
            if (!addonAsThePolicyAllows(browser)) {
                return;
            }
            Page page = browser.context().pages().isEmpty() ? browser.context().newPage()
                    : browser.context().pages().get(0);
            page.navigate(base + "extension");
            page.waitForSelector("html[data-runtime-test-extension=loaded]");
        }
        try (RunningBrowser browser = runtime.ephemeral(true, testExtension())) {
            assertTrue(browser.addonLoaded(), "add-on not loaded: " + browser.addonFailure());
            BrowserContext context = browser.browser().newContext();
            try {
                Page page = context.newPage();
                page.navigate(base + "extension");
                page.waitForSelector("html[data-runtime-test-extension=loaded]");
            } finally {
                context.close();
            }
        }
    }

    /**
     * The installed Firefox: an add-on reports back to the app from its OWN surface, never from the visited page
     * (Angelo 28.11.2026: no injection into the page, it can falsify a test). The add-on has no content script; its
     * panel (sidebar and toolbar popup) shows "Bestanden" and "Nicht bestanden", a click goes to its background page,
     * which posts the verdict to the app's loopback endpoint (the way the research add-on talks to its bridge). Runs
     * in CI also under the company policy that blocks add-ons.
     */
    @Test
    void theInstalledFirefoxsAddonReportsAClickInItsPanelToTheApp() throws Exception {
        assumeTrue(runtime.config().channel() == BrowserChannel.FIREFOX, "the BiDi add-on path is for Firefox");
        java.util.concurrent.CompletableFuture<String> panel = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<String> verdict = new java.util.concurrent.CompletableFuture<>();
        server.createContext("/report/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            (exchange.getRequestURI().getPath().endsWith("/hello") ? panel : verdict).complete(body);
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        try (RunningBrowser browser = runtime.persistent("report-addon", true, reportAddon(base + "report"))) {
            if (!addonAsThePolicyAllows(browser)) {
                return;
            }
            String panelUrl = panel.get((long) NAVIGATION_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS);
            assertTrue(panelUrl.startsWith("moz-extension://"), panelUrl);
            Page site = browser.context().pages().isEmpty() ? browser.context().newPage()
                    : browser.context().pages().get(0);
            site.navigate(base + "site");
            assertEquals(0, site.locator("button").count(), "the add-on put nothing into the visited page");

            // The panel document (what the sidebar and the popup show) clicks "Nicht bestanden" itself: Playwright
            // can neither navigate to nor script an add-on page (report.json click).
            assertEquals("Nicht bestanden", verdict.get((long) NAVIGATION_MILLIS,
                    java.util.concurrent.TimeUnit.MILLISECONDS));
        }
    }

    /**
     * The company policy of the CI job ({@code BROWSER_RUNTIME_TEST_POLICY}): under {@code addons-blocked}
     * (ExtensionSettings "*" blocked) Firefox refuses even the temporary add-on of the remote session; the start then
     * names Firefox's reason and the browser runs on without it. Otherwise (no policy, or the add-on's id allowed by
     * the admin) the add-on must be loaded. Answers whether it is.
     */
    private boolean addonAsThePolicyAllows(RunningBrowser browser) {
        if ("addons-blocked".equals(System.getenv("BROWSER_RUNTIME_TEST_POLICY"))) {
            assertFalse(browser.addonLoaded(), "the policy blocks add-ons, yet one was loaded");
            assertTrue(browser.addonFailure().contains("webExtension.install"), browser.addonFailure());
            Page page = browser.context().newPage();
            page.navigate(base + "without-addon");
            assertEquals("without-addon", page.title(), "the browser runs on without its add-on");
            return false;
        }
        assertTrue(browser.addonLoaded(), "add-on not loaded: " + browser.addonFailure());
        return true;
    }

    /** The report add-on (test resources, test-addon-firefox-report) with the app's endpoint in its report.json. */
    private static BrowserAddon reportAddon(String endpoint) {
        return new BrowserAddon() {
            @Override
            public Path prepare(Path parent, boolean chromium) throws IOException {
                String source = "test-addon-firefox-report";
                Path directory = Files.createDirectories(parent.resolve(source));
                for (String file : new String[]{"manifest.json", "background.js", "panel.html", "panel.js"}) {
                    try (InputStream in = BrowserRuntimeLiveTest.class.getResourceAsStream("/" + source + "/" + file)) {
                        Files.copy(in, directory.resolve(file));
                    }
                }
                Files.writeString(directory.resolve("report.json"),
                        "{\"endpoint\":\"" + endpoint + "\",\"click\":\"Nicht bestanden\"}");
                return directory;
            }

            @Override
            public String chromiumExtensionId() {
                return null;
            }
        };
    }

    /** An add-on that cannot be loaded is reported, never dropped silently; the browser still runs. */
    @Test
    void anAddonTheBrowserCannotLoadIsReported() throws Exception {
        try (RunningBrowser browser = runtime.ephemeral(true, testExtension())) {
            if (runtime.config().channel().firefoxFamily()) {
                return; // Firefox and Camoufox load their add-on on an ephemeral browser as well
            }
            assertFalse(browser.addonLoaded());
            assertNotNull(browser.addonFailure());
            assertTrue(browser.browser().isConnected());
        }
    }

    private static BrowserAddon testExtension() {
        return new BrowserAddon() {
            @Override
            public Path prepare(Path parent, boolean chromium) throws IOException {
                // Chrome/Edge take a Manifest V3 extension, Firefox a Manifest V2 add-on (as the research add-on).
                String source = chromium ? "test-extension" : "test-addon-firefox";
                Path directory = Files.createDirectories(parent.resolve(source));
                for (String file : new String[]{"manifest.json", "mark.js"}) {
                    try (InputStream in = BrowserRuntimeLiveTest.class.getResourceAsStream("/" + source + "/" + file)) {
                        Files.copy(in, directory.resolve(file));
                    }
                }
                return directory;
            }

            @Override
            public String chromiumExtensionId() {
                return TEST_EXTENSION_ID;
            }
        };
    }
}
