package com.aresstack.askai.research.runtime.search;

import com.aresstack.askai.browser.playwright.TestBrowserLauncher;
import com.aresstack.askai.browser.search.LegacyBrowserSearchDefaults;
import com.aresstack.askai.browser.search.engine.BrowserSearchEngineSelection;
import com.aresstack.askai.browser.search.engine.EngineAcquisitionMode;
import com.aresstack.askai.browser.playwright.PlaywrightChatEngine;
import com.aresstack.enterpriseai.astu.chat.ChatConversationId;
import com.aresstack.enterpriseai.browser.api.engine.BrowserInstance;
import com.sun.net.httpserver.HttpServer;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * The chat's web search end to end in a real search browser: a search page of the host's own (a URL with
 * {@code {query}}, like an intranet portal) is searched in the search browser, its results come back as hits, and a
 * hit the chat's block list refuses is left out. The browser comes from {@link TestBrowserLauncher} (environment);
 * without one the test is skipped with the reason.
 */
public class SearchBrowserWebSearchLiveTest {

    @Test
    public void aSearchPageOfTheHostsOwnIsSearchedInTabsOfTheChatsBrowser() throws Exception {
        TestBrowserLauncher launcher = TestBrowserLauncher.fromEnvironment();
        assumeTrue("SKIPPED (environment-gated): " + launcher.readiness().render(),
                launcher.readiness().render().startsWith("READY"));
        HttpServer content = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        content.createContext("/", exchange -> respond(exchange, "<html><body>Inhalt</body></html>"));
        content.start();
        String base = "http://127.0.0.1:" + content.getAddress().getPort();
        // A structurally valid portal result page: navigation plus three similar result blocks.
        HttpServer portal = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        portal.createContext("/find", exchange -> respond(exchange, "<!doctype html><html><head><title>Find</title>"
                + "</head><body><nav><a href='/videos?q=x'>Videos</a><a href='/settings'>Settings</a></nav>"
                + "<main><ul id='r'>"
                + "<li><h2><a href='" + base + "/a'>Trennungsgeld Merkblatt (result)</a></h2>"
                + "<p>Explanatory snippet describing when the separation allowance is paid.</p></li>"
                + "<li><h2><a href='" + base + "/b'>Umzugskosten Merkblatt (result)</a></h2>"
                + "<p>Explanatory snippet describing which removal costs are refunded.</p></li>"
                + "<li><h2><a href='" + base + "/gesperrt'>Third Merkblatt (result)</a></h2>"
                + "<p>Explanatory snippet describing the third target of this search.</p></li>"
                + "</ul></main></body></html>"));
        portal.start();
        String searchPage = "http://127.0.0.1:" + portal.getAddress().getPort() + "/find?q={query}";
        BrowserSearchEngineSelection selection = new BrowserSearchEngineSelection(Collections.singletonList(
                new BrowserSearchEngineSelection.Entry(searchPage, true, 1, 0, 0, Collections.<String>emptyList(),
                        Collections.<String>emptyList())), EngineAcquisitionMode.FIRST_USABLE);
        SearchBrowserWebSearch search = new SearchBrowserWebSearch(launcher, () -> true,
                LegacyBrowserSearchDefaults::create, chat -> selection);
        BrowserInstance chatBrowser = chatBrowser(launcher);
        try {
            String hits = search.search(new ChatConversationId("chat-1"), chatBrowser, "Trennungsgeld", null,
                    url -> url.contains("/gesperrt"));

            assertTrue(hits, hits.contains(base + "/a") && hits.contains("Trennungsgeld Merkblatt"));
            assertFalse(hits, hits.contains("/gesperrt"));
            assertEquals("the search tabs close again; the chat's own tab stays", 1, tabs(chatBrowser));
        } finally {
            chatBrowser.stop();
            search.close();
            portal.stop(0);
            content.stop(0);
        }
    }

    /**
     * A search page named only by its address: the search browser finds its search field, types the words and reads the
     * results; the result URL it reached is remembered, so the next search opens it directly instead of the page.
     */
    @Test
    public void aSearchPageNamedOnlyByItsAddressIsSearchedThroughItsFieldAndItsResultUrlIsRemembered() throws Exception {
        TestBrowserLauncher launcher = TestBrowserLauncher.fromEnvironment();
        assumeTrue("SKIPPED (environment-gated): " + launcher.readiness().render(),
                launcher.readiness().render().startsWith("READY"));
        HttpServer content = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        content.createContext("/", exchange -> respond(exchange, "<html><body>Inhalt</body></html>"));
        content.start();
        String base = "http://127.0.0.1:" + content.getAddress().getPort();
        java.util.List<String> visited = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        HttpServer portal = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        portal.createContext("/", exchange -> {
            visited.add(exchange.getRequestURI().toString());
            if (exchange.getRequestURI().getPath().startsWith("/find")) {
                respond(exchange, "<!doctype html><html><head><title>Treffer</title></head><body>"
                        + "<nav><a href='/'>Start</a><a href='/hilfe'>Hilfe</a></nav><main><ul id='r'>"
                        + "<li><h2><a href='" + base + "/a'>Trennungsgeld Merkblatt (result)</a></h2>"
                        + "<p>Explanatory snippet describing when the separation allowance is paid.</p></li>"
                        + "<li><h2><a href='" + base + "/b'>Umzugskosten Merkblatt (result)</a></h2>"
                        + "<p>Explanatory snippet describing which removal costs are refunded.</p></li>"
                        + "<li><h2><a href='" + base + "/c'>Reisekosten Merkblatt (result)</a></h2>"
                        + "<p>Explanatory snippet describing which travel costs are refunded.</p></li>"
                        + "</ul></main></body></html>");
            } else {
                respond(exchange, "<!doctype html><html><head><title>Portal</title></head><body>"
                        + "<header><form action='/find' method='get'><input type='search' name='text' "
                        + "aria-label='Suche'><button>Suchen</button></form></header>"
                        + "<main><p>Willkommen im Portal.</p></main></body></html>");
            }
        });
        portal.start();
        String page = "http://127.0.0.1:" + portal.getAddress().getPort() + "/";
        BrowserSearchEngineSelection selection = new BrowserSearchEngineSelection(Collections.singletonList(
                new BrowserSearchEngineSelection.Entry(page, true, 1, 0, 0, Collections.<String>emptyList(),
                        Collections.<String>emptyList())), EngineAcquisitionMode.FIRST_USABLE);
        SearchBrowserWebSearch search = new SearchBrowserWebSearch(launcher, () -> true,
                LegacyBrowserSearchDefaults::create, chat -> selection);
        BrowserInstance chatBrowser = chatBrowser(launcher);
        BrowserInstance nextChatBrowser = null;
        try {
            String first = search.search(new ChatConversationId("chat-1"), chatBrowser, "Trennungsgeld", null,
                    url -> false);
            assertTrue(first, first.contains(base + "/a"));
            int startPageVisits = java.util.Collections.frequency(visited, "/");
            assertTrue(visited.toString(), startPageVisits >= 1);

            // The chat's browser ends with the answer; the next one still knows the result URL.
            chatBrowser.stop();
            nextChatBrowser = chatBrowser(launcher);
            String second = search.search(new ChatConversationId("chat-1"), nextChatBrowser, "Reisekosten", null,
                    url -> false);
            assertTrue(second, second.contains(base + "/c"));
            assertTrue("remembered result URL, no second visit of the page: " + visited,
                    java.util.Collections.frequency(visited, "/") == startPageVisits
                            && visited.contains("/find?text=Reisekosten"));
        } finally {
            chatBrowser.stop();
            if (nextChatBrowser != null) {
                nextChatBrowser.stop();
            }
            search.close();
            portal.stop(0);
            content.stop(0);
        }
    }

    /**
     * Angelo 28.11.2026: an intranet portal lists ITS OWN documents as hits, grouped in categories shown at the same
     * time; its category tabs and pager lead back to the search page. The hits are the documents, never the portal's
     * own search links.
     */
    @Test
    public void anIntranetPortalsOwnDocumentsInSeveralCategoriesAreItsHits() throws Exception {
        TestBrowserLauncher launcher = TestBrowserLauncher.fromEnvironment();
        assumeTrue("SKIPPED (environment-gated): " + launcher.readiness().render(),
                launcher.readiness().render().startsWith("READY"));
        HttpServer portal = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        portal.createContext("/", exchange -> {
            if (exchange.getRequestURI().getPath().startsWith("/suche")) {
                respond(exchange, "<!doctype html><html><head><title>Suche</title></head><body>"
                        + "<nav><a href='/'>Startseite</a><a href='/hilfe'>Hilfe</a></nav>"
                        + "<div role='tablist'><a href='/suche?text=Trennungsgeld&amp;cat=alle'>Alle</a>"
                        + "<a href='/suche?text=Trennungsgeld&amp;cat=dokumente'>Dokumente</a>"
                        + "<a href='/suche?text=Trennungsgeld&amp;cat=formulare'>Formulare</a></div><main>"
                        + "<section><h2>Dokumente</h2><ul>"
                        + "<li><h3><a href='/dokumente/trennungsgeld-merkblatt'>Trennungsgeld Merkblatt</a></h3>"
                        + "<p>Wann Trennungsgeld gezahlt wird und welche Fristen gelten.</p></li>"
                        + "<li><h3><a href='/dokumente/trennungsgeld-verordnung'>Trennungsgeldverordnung Hinweise</a>"
                        + "</h3><p>Erläuterungen zur Verordnung mit Beispielen aus der Praxis.</p></li>"
                        + "<li><h3><a href='/dokumente/trennungsgeld-faq'>Trennungsgeld häufige Fragen</a></h3>"
                        + "<p>Antworten auf die häufigsten Fragen zu Anspruch und Höhe.</p></li></ul></section>"
                        + "<section><h2>Formulare</h2><ul>"
                        + "<li><h3><a href='/formulare/trennungsgeld-antrag'>Antrag auf Trennungsgeld</a></h3>"
                        + "<p>Formular für den Erstantrag mit Ausfüllhinweisen.</p></li>"
                        + "<li><h3><a href='/formulare/trennungsgeld-abrechnung'>Abrechnung Trennungsgeld</a></h3>"
                        + "<p>Formular für die monatliche Abrechnung der Ansprüche.</p></li></ul></section>"
                        + "</main><a href='/suche?text=Trennungsgeld&amp;seite=2'>Weiter</a></body></html>");
            } else {
                respond(exchange, "<!doctype html><html><head><title>Portal</title></head><body>"
                        + "<header><form action='/suche' method='get'><input type='search' name='text' "
                        + "aria-label='Suche'><button>Suchen</button></form></header>"
                        + "<main><p>Willkommen im Portal.</p></main></body></html>");
            }
        });
        portal.start();
        String page = "http://127.0.0.1:" + portal.getAddress().getPort() + "/";
        BrowserSearchEngineSelection selection = new BrowserSearchEngineSelection(Collections.singletonList(
                new BrowserSearchEngineSelection.Entry(page, true, 1, 0, 0, Collections.<String>emptyList(),
                        Collections.<String>emptyList())), EngineAcquisitionMode.FIRST_USABLE);
        SearchBrowserWebSearch search = new SearchBrowserWebSearch(launcher, () -> true,
                LegacyBrowserSearchDefaults::create, chat -> selection);
        BrowserInstance chatBrowser = chatBrowser(launcher);
        try {
            String hits = search.search(new ChatConversationId("chat-1"), chatBrowser, "Trennungsgeld", null,
                    url -> false);
            for (String document : new String[]{"/dokumente/trennungsgeld-merkblatt",
                    "/dokumente/trennungsgeld-verordnung", "/formulare/trennungsgeld-antrag"}) {
                assertTrue(document + " in: " + hits, hits.contains(page + document.substring(1)));
            }
            assertFalse("the portal's own search links are no hits: " + hits, hits.contains("cat=")
                    || hits.contains("seite=2"));
            assertFalse("the portal's menu is no hit: " + hits, hits.contains(page + "hilfe"));
        } finally {
            chatBrowser.stop();
            search.close();
            portal.stop(0);
        }
    }

    /** A chat's browser as the chat runtime starts it, on a profile folder of its own. */
    private static BrowserInstance chatBrowser(TestBrowserLauncher launcher) throws Exception {
        return new PlaywrightChatEngine(launcher, true, 30_000L).start(
                java.nio.file.Files.createTempDirectory("chat-profile"));
    }

    /** How many tabs the chat's browser has open. */
    private static int tabs(BrowserInstance browser) throws Exception {
        com.aresstack.enterpriseai.browser.api.engine.BrowserConnection connection = browser.connect();
        try {
            return connection.tabs().size();
        } finally {
            connection.disconnect();
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
