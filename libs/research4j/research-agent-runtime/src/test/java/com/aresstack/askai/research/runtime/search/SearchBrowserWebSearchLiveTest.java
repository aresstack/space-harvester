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

    /**
     * Angelo 29.11.2026: a portal files its hits in any number of categories, some shown, some collapsed (a closed
     * {@code <details>}, a disclosure button over a hidden list). Every category's hits are found and listed under
     * their category.
     */
    @Test
    public void aPortalsHitsInShownAndCollapsedCategoriesAreListedPerCategory() throws Exception {
        TestBrowserLauncher launcher = TestBrowserLauncher.fromEnvironment();
        assumeTrue("SKIPPED (environment-gated): " + launcher.readiness().render(),
                launcher.readiness().render().startsWith("READY"));
        HttpServer portal = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        portal.createContext("/", exchange -> {
            if (exchange.getRequestURI().getPath().startsWith("/suche")) {
                respond(exchange, "<!doctype html><html><head><title>Suche</title></head><body>"
                        + "<nav><a href='/'>Startseite</a></nav><main><h1>Suchergebnisse</h1>"
                        + "<section><h2>Dokumente</h2><ul>"
                        + "<li><h3><a href='/dokumente/reisekosten-merkblatt'>Reisekosten Merkblatt</a></h3>"
                        + "<p>Was bei Dienstreisen erstattet wird und welche Belege nötig sind.</p></li>"
                        + "<li><h3><a href='/dokumente/reisekosten-faq'>Reisekosten häufige Fragen</a></h3>"
                        + "<p>Antworten zu Tagegeld, Übernachtung und Fahrtkosten.</p></li></ul></section>"
                        + "<details><summary>Formulare (2)</summary><ul>"
                        + "<li><h3><a href='/formulare/reisekosten-antrag'>Antrag auf Reisekosten</a></h3>"
                        + "<p>Formular für die Erstattung nach der Dienstreise.</p></li>"
                        + "<li><h3><a href='/formulare/reisekosten-vorschuss'>Vorschuss für Reisekosten</a></h3>"
                        + "<p>Formular für einen Abschlag vor Antritt der Reise.</p></li></ul></details>"
                        + "<section><h2>Richtlinien</h2>"
                        + "<button type='button' aria-expanded='false' aria-controls='richtlinien' "
                        + "onclick=\"document.getElementById('richtlinien').hidden=false;"
                        + "this.setAttribute('aria-expanded','true')\">Anzeigen</button>"
                        + "<ul id='richtlinien' hidden>"
                        + "<li><h3><a href='/richtlinien/reisekosten-richtlinie'>Reisekostenrichtlinie</a></h3>"
                        + "<p>Die verbindliche Richtlinie zu Dienstreisen im Haus.</p></li>"
                        + "<li><h3><a href='/richtlinien/reisekosten-ausland'>Reisekosten im Ausland</a></h3>"
                        + "<p>Besondere Sätze und Regeln für Reisen ins Ausland.</p></li></ul></section>"
                        + "</main></body></html>");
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
            String hits = search.search(new ChatConversationId("chat-1"), chatBrowser, "Reisekosten", null,
                    url -> false);
            String[][] categories = {
                    {"Dokumente", "/dokumente/reisekosten-merkblatt", "/dokumente/reisekosten-faq"},
                    {"Formulare (2)", "/formulare/reisekosten-antrag", "/formulare/reisekosten-vorschuss"},
                    {"Richtlinien", "/richtlinien/reisekosten-richtlinie", "/richtlinien/reisekosten-ausland"}};
            for (String[] category : categories) {
                int heading = hits.indexOf(SearchBrowserWebSearch.CATEGORY + category[0] + " (");
                assertTrue("category " + category[0] + " in: " + hits, heading >= 0);
                for (int i = 1; i < category.length; i++) {
                    int hit = hits.indexOf(page + category[i].substring(1));
                    assertTrue(category[i] + " in: " + hits, hit > heading);
                    int next = hits.indexOf(SearchBrowserWebSearch.CATEGORY, heading + 1);
                    assertTrue(category[i] + " under " + category[0] + ": " + hits, next < 0 || hit < next);
                }
            }
        } finally {
            chatBrowser.stop();
            search.close();
            portal.stop(0);
        }
    }

    /**
     * Angelo 29.11.2026: a portal that shows each category under a tab of its own (like Google): the "all" tab first,
     * every other tab a hit list of its own. Each tab is read, its hits are listed under its name, and a hit of the
     * "all" tab takes the category of the tab that lists it too. The pager is no tab.
     */
    @Test
    public void aPortalsCategoryTabsAreReadAndTheirHitsListedUnderTheirNames() throws Exception {
        // the page heading "Suchergebnisse" is over all hits and no category; "Alle" holds every tab and is none
        TestBrowserLauncher launcher = TestBrowserLauncher.fromEnvironment();
        assumeTrue("SKIPPED (environment-gated): " + launcher.readiness().render(),
                launcher.readiness().render().startsWith("READY"));
        HttpServer portal = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        java.util.List<String> pagerOpened = new java.util.concurrent.CopyOnWriteArrayList<String>();
        portal.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getQuery() == null ? "" : exchange.getRequestURI().getQuery();
            if (path.startsWith("/suche")) {
                if (query.contains("seite=")) {
                    pagerOpened.add(query);
                }
                String tab = query.contains("cat=formulare") ? "formulare"
                        : query.contains("cat=dokumente") ? "dokumente" : "alle";
                StringBuilder list = new StringBuilder("<ul>");
                if (!"formulare".equals(tab)) {
                    list.append("<li><h3><a href='/dokumente/reisekosten-merkblatt'>Reisekosten Merkblatt</a></h3>"
                            + "<p>Was bei Dienstreisen erstattet wird und welche Belege nötig sind.</p></li>"
                            + "<li><h3><a href='/dokumente/reisekosten-faq'>Reisekosten häufige Fragen</a></h3>"
                            + "<p>Antworten zu Tagegeld, Übernachtung und Fahrtkosten.</p></li>");
                }
                if ("dokumente".equals(tab)) {
                    list.append("<li><h3><a href='/dokumente/reisekosten-beispiele'>Reisekosten Beispiele</a></h3>"
                            + "<p>Rechenbeispiele für typische Dienstreisen im Inland.</p></li>");
                }
                if (!"dokumente".equals(tab)) {
                    list.append("<li><h3><a href='/formulare/reisekosten-antrag'>Antrag auf Reisekosten</a></h3>"
                            + "<p>Formular für die Erstattung nach der Dienstreise.</p></li>");
                }
                if ("formulare".equals(tab)) {
                    list.append("<li><h3><a href='/formulare/reisekosten-vorschuss'>Vorschuss für Reisekosten</a></h3>"
                            + "<p>Formular für einen Abschlag vor Antritt der Reise.</p></li>"
                            + "<li><h3><a href='/formulare/reisekosten-belege'>Belegliste für Reisekosten</a></h3>"
                            + "<p>Vordruck zum Auflisten aller Belege einer Reise.</p></li>");
                }
                list.append("</ul>");
                respond(exchange, "<!doctype html><html><head><title>Suche</title></head><body><main>"
                        + "<h1>Suchergebnisse</h1>"
                        + "<div class='reiter'><a href='/suche?text=Reisekosten&amp;cat=alle'>Alle</a> "
                        + "<a href='/suche?text=Reisekosten&amp;cat=dokumente'>Dokumente</a> "
                        + "<a href='/suche?text=Reisekosten&amp;cat=formulare'>Formulare</a></div>"
                        + list + "<a href='/suche?text=Reisekosten&amp;seite=2'>2</a></main></body></html>");
            } else {
                respond(exchange, "<!doctype html><html><head><title>Portal</title></head><body>"
                        + "<header><form action='/suche' method='get'><input type='search' name='text' "
                        + "aria-label='Suche'><button>Suchen</button></form></header>"
                        + "<main><p>Willkommen im Portal.</p></main></body></html>");
            }
        });
        portal.start();
        String page = "http://127.0.0.1:" + portal.getAddress().getPort() + "/";
        // the portal named by its address (searched through its field) and by its URL template
        for (String engine : new String[]{page, page + "suche?text={query}"}) {
            readTabsOf(launcher, portal, page, engine, pagerOpened);
        }
        portal.stop(0);
    }

    private void readTabsOf(TestBrowserLauncher launcher, HttpServer portal, String page, String engine,
                            java.util.List<String> pagerOpened) throws Exception {
        BrowserSearchEngineSelection selection = new BrowserSearchEngineSelection(Collections.singletonList(
                new BrowserSearchEngineSelection.Entry(engine, true, 1, 0, 0, Collections.<String>emptyList(),
                        Collections.<String>emptyList())), EngineAcquisitionMode.FIRST_USABLE);
        SearchBrowserWebSearch search = new SearchBrowserWebSearch(launcher, () -> true,
                LegacyBrowserSearchDefaults::create, chat -> selection);
        BrowserInstance chatBrowser = chatBrowser(launcher);
        try {
            String hits = search.search(new ChatConversationId("chat-1"), chatBrowser, "Reisekosten", null,
                    url -> false);
            String[][] categories = {
                    {"Dokumente", "/dokumente/reisekosten-merkblatt", "/dokumente/reisekosten-faq"},
                    {"Formulare", "/formulare/reisekosten-antrag", "/formulare/reisekosten-vorschuss"}};
            for (String[] category : categories) {
                int heading = hits.indexOf(SearchBrowserWebSearch.CATEGORY + category[0] + " (");
                assertTrue("category " + category[0] + " in: " + hits, heading >= 0);
                for (int i = 1; i < category.length; i++) {
                    int hit = hits.indexOf(page + category[i].substring(1));
                    assertTrue(category[i] + " in: " + hits, hit > heading);
                    int next = hits.indexOf(SearchBrowserWebSearch.CATEGORY, heading + 1);
                    assertTrue(category[i] + " under " + category[0] + ": " + hits, next < 0 || hit < next);
                }
            }
            assertFalse(engine + ": every hit has its tab's category: " + hits,
                    hits.contains(SearchBrowserWebSearch.WITHOUT_CATEGORY));
            assertTrue("the pager is no category tab: " + pagerOpened, pagerOpened.isEmpty());
        } finally {
            chatBrowser.stop();
            search.close();
        }
    }

    /**
     * A portal whose categories form an exclusive accordion: opening one closes the one open before. Every category's
     * hits are read, the one open at first included.
     */
    @Test
    public void anExclusiveAccordionsCategoriesAreAllRead() throws Exception {
        TestBrowserLauncher launcher = TestBrowserLauncher.fromEnvironment();
        assumeTrue("SKIPPED (environment-gated): " + launcher.readiness().render(),
                launcher.readiness().render().startsWith("READY"));
        String[][] groups = {
                {"Dokumente", "/dokumente/reisekosten-merkblatt", "Reisekosten Merkblatt",
                        "/dokumente/reisekosten-faq", "Reisekosten häufige Fragen",
                        "/dokumente/reisekosten-beispiele", "Reisekosten Beispiele"},
                {"Formulare", "/formulare/reisekosten-antrag", "Antrag auf Reisekosten",
                        "/formulare/reisekosten-vorschuss", "Vorschuss für Reisekosten",
                        "/formulare/reisekosten-belege", "Belegliste für Reisekosten"},
                {"Richtlinien", "/richtlinien/reisekosten-richtlinie", "Reisekostenrichtlinie",
                        "/richtlinien/reisekosten-ausland", "Reisekosten im Ausland",
                        "/richtlinien/reisekosten-inland", "Reisekosten im Inland"}};
        StringBuilder accordion = new StringBuilder("<main><h1>Suchergebnisse</h1><script>"
                + "function zeige(id){document.querySelectorAll('.gruppe').forEach(g=>g.hidden=g.id!==id);"
                + "document.querySelectorAll('[aria-controls]').forEach(b=>b.setAttribute('aria-expanded',"
                + "String(b.getAttribute('aria-controls')===id)));}</script>");
        for (int g = 0; g < groups.length; g++) {
            String id = "g" + g;
            accordion.append("<h2><button type='button' aria-controls='").append(id).append("' aria-expanded='")
                    .append(g == 0).append("' onclick=\"zeige('").append(id).append("')\">").append(groups[g][0])
                    .append("</button></h2><ul class='gruppe' id='").append(id).append("'")
                    .append(g == 0 ? "" : " hidden").append(">");
            for (int h = 1; h < groups[g].length; h += 2) {
                accordion.append("<li><h3><a href='").append(groups[g][h]).append("'>").append(groups[g][h + 1])
                        .append("</a></h3><p>Erläuterungen und Hinweise zu ").append(groups[g][h + 1])
                        .append(" für Beschäftigte.</p></li>");
            }
            accordion.append("</ul>");
        }
        accordion.append("</main>");
        HttpServer portal = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        portal.createContext("/", exchange -> {
            if (exchange.getRequestURI().getPath().startsWith("/suche")) {
                respond(exchange, "<!doctype html><html><head><title>Suche</title></head><body>" + accordion
                        + "</body></html>");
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
            String hits = search.search(new ChatConversationId("chat-1"), chatBrowser, "Reisekosten", null,
                    url -> false);
            for (String[] group : groups) {
                int heading = hits.indexOf(SearchBrowserWebSearch.CATEGORY + group[0] + " (");
                assertTrue("category " + group[0] + " in: " + hits, heading >= 0);
                for (int h = 1; h < group.length; h += 2) {
                    int hit = hits.indexOf(page + group[h].substring(1));
                    assertTrue(group[h] + " in: " + hits, hit > heading);
                    int next = hits.indexOf(SearchBrowserWebSearch.CATEGORY, heading + 1);
                    assertTrue(group[h] + " under " + group[0] + ": " + hits, next < 0 || hit < next);
                }
            }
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
