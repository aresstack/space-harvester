package com.aresstack.spaceharvester.app.chat.browser;

import com.aresstack.enterpriseai.astu.approval.ApprovalDecision;
import com.aresstack.enterpriseai.astu.approval.ApprovalPromptPort;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Der erste Browser-Schritt eines Chats im Profil Intern so, wie die App ihn ausführt (die Suche als Tab im Browser des
 * Chats, kein eigener Suchbrowser): {@link ChatWebBrowser#start} mit
 * der Browser-Laufzeit und dem installierten Browser, die Werkzeuge über {@link BrowserChatTools} und, wie der Chat
 * mit mehreren Werkzeugen einer Runde, Seite öffnen und Websuche gleichzeitig. Jeder Aufruf muss zurückkommen; sonst
 * nennt der Test den Aufruf und die Stacks der wartenden Threads. Nur mit {@value #CHANNEL_ENV} (CI: Firefox, auch unter
 * Unternehmensrichtlinien).
 */
class ChatWebBrowserFirefoxLiveTest {

    static final String CHANNEL_ENV = "CHAT_BROWSER_TEST_CHANNEL";
    static final String EXECUTABLE_ENV = "CHAT_BROWSER_TEST_EXECUTABLE";
    /** Großzügig für einen CI-Runner; ein Aufruf, der länger braucht, kommt nicht mehr zurück. */
    private static final long CALL_SECONDS = 120;

    @TempDir
    Path data;

    @Test
    void openingAPageAndSearchingInternallyInOneRoundBothComeBack() throws Exception {
        String channel = System.getenv(CHANNEL_ENV);
        assumeTrue(channel != null && !channel.isBlank(), "ohne " + CHANNEL_ENV + " übersprungen");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith("/find")) {
                respond(exchange, "<!doctype html><html><head><title>Treffer</title></head><body>"
                        + "<nav><a href='/'>Start</a><a href='/hilfe'>Hilfe</a></nav><main><ul>"
                        + "<li><h2><a href='http://localhost:" + server.getAddress().getPort()
                        + "/a'>Reisekosten Merkblatt</a></h2><p>Wann Reisekosten erstattet werden.</p></li>"
                        + "<li><h2><a href='http://localhost:" + server.getAddress().getPort()
                        + "/b'>Trennungsgeld Merkblatt</a></h2><p>Wann Trennungsgeld gezahlt wird.</p></li>"
                        + "<li><h2><a href='http://localhost:" + server.getAddress().getPort()
                        + "/c'>Umzugskosten Merkblatt</a></h2><p>Welche Umzugskosten erstattet werden.</p></li>"
                        + "</ul></main></body></html>");
            } else if (path.equals("/")) {
                respond(exchange, "<!doctype html><html><head><title>Portal</title></head><body><form action='/find'>"
                        + "<input type='search' name='q' aria-label='Suche'><button>Suchen</button></form>"
                        + "<p>Willkommen im Portal</p></body></html>");
            } else {
                respond(exchange, "<html><head><title>Seite</title></head><body><p>Inhalt " + path
                        + "</p></body></html>");
            }
        });
        server.start();
        Map<String, String> values = new HashMap<>();
        BrowserSettings settings = new BrowserSettings(new BrowserSettings.Store() {
            @Override
            public synchronized String get(String key) {
                return values.get(key);
            }

            @Override
            public synchronized void putAll(Map<String, String> changes) {
                values.putAll(changes);
            }
        });
        settings.saveChannel(channel);
        String executable = System.getenv(EXECUTABLE_ENV);
        if (executable != null && !executable.isBlank()) {
            settings.saveExecutable(channel, executable);
        }
        ChatWebBrowser browser = ChatWebBrowser.start(data, settings);
        assertThat(browser).as(ChatWebBrowser.unavailable()).isNotNull();
        List<String> asked = new ArrayList<>();
        browser.searchPageQuestion(() -> {
            asked.add("gefragt");
            return base + "/";
        });
        browser.profile("chat-1", true);
        ApprovalPromptPort approve = (request, timeout) -> ApprovalDecision.of(request,
                ApprovalDecision.Outcome.APPROVED);
        BrowserChatTools tools = new BrowserChatTools(browser.tools("chat-1"), call -> browser.asking(approve, call));
        JsonMapper json = JsonMapper.builder().build();
        ExecutorService round = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "chat-tool");
            thread.setDaemon(true);
            return thread;
        });
        int before = com.aresstack.spaceharvester.browser.runtime.BrowserRuntime.launches();
        long turn = browser.beginTurn("chat-1", progress -> { });
        try {
            Future<String> opened = round.submit(() -> tools.run("browser_navigate",
                    json.readTree("{\"url\":\"" + base + "/start\"}")));
            Future<String> searched = round.submit(() -> tools.run("browser_search",
                    json.readTree("{\"query\":\"Reisekosten\"}")));

            String page = await("browser_navigate", opened);
            String hits = await("browser_search", searched);

            assertThat(page).contains("Inhalt /start");
            assertThat(hits).contains("Reisekosten Merkblatt");
            assertThat(asked).hasSize(1);
            // Angelo 28.11.: ein Browser, die Suche als Tab – Suchen und Öffnen starten zusammen genau einen Browser.
            assertThat(com.aresstack.spaceharvester.browser.runtime.BrowserRuntime.launches() - before)
                    .as("Browserstarts für Suchen und Öffnen").isEqualTo(1);
        } finally {
            Path failures = data.resolve("logs").resolve("browser-start-failures.log");
            if (java.nio.file.Files.exists(failures)) {
                System.out.println("[chat-browser] " + failures + ":\n" + java.nio.file.Files.readString(failures));
            }
            browser.endTurn("chat-1", turn);
            browser.shutdown();
            round.shutdownNow();
            server.stop(0);
        }
    }

    /**
     * Angelo 28.11.: Mit einer Adresse im Auftrag startete ein Fenster, dann ein zweites, und erst das zweite öffnete
     * die Adresse. Eine genannte Adresse öffnet genau einen Browser mit genau einem Fenster, auch beim zweiten Aufruf.
     */
    @Test
    void aNamedAddressOpensInTheOneBrowserThatStarts() throws Exception {
        String channel = System.getenv(CHANNEL_ENV);
        assumeTrue(channel != null && !channel.isBlank(), "ohne " + CHANNEL_ENV + " übersprungen");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> respond(exchange, "<html><head><title>Seite</title></head><body><p>"
                + "Inhalt " + exchange.getRequestURI().getPath() + "</p></body></html>"));
        server.start();
        Map<String, String> values = new HashMap<>();
        BrowserSettings settings = new BrowserSettings(new BrowserSettings.Store() {
            @Override
            public synchronized String get(String key) {
                return values.get(key);
            }

            @Override
            public synchronized void putAll(Map<String, String> changes) {
                values.putAll(changes);
            }
        });
        settings.saveChannel(channel);
        String executable = System.getenv(EXECUTABLE_ENV);
        if (executable != null && !executable.isBlank()) {
            settings.saveExecutable(channel, executable);
        }
        ChatWebBrowser browser = ChatWebBrowser.start(data, settings);
        assertThat(browser).as(ChatWebBrowser.unavailable()).isNotNull();
        browser.searchPageQuestion(() -> {
            throw new AssertionError("mit einer Adresse wird nicht nach der Suchseite gefragt");
        });
        browser.profile("chat-2", true);
        ApprovalPromptPort approve = (request, timeout) -> ApprovalDecision.of(request,
                ApprovalDecision.Outcome.APPROVED);
        BrowserChatTools tools = new BrowserChatTools(browser.tools("chat-2"), call -> browser.asking(approve, call));
        JsonMapper json = JsonMapper.builder().build();
        ExecutorService round = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "chat-tool");
            thread.setDaemon(true);
            return thread;
        });
        int before = com.aresstack.spaceharvester.browser.runtime.BrowserRuntime.launches();
        long turn = browser.beginTurn("chat-2", progress -> { });
        try {
            String page = await("browser_navigate", round.submit(() -> tools.run("browser_navigate",
                    json.readTree("{\"url\":\"" + base + "/reisekosten\"}"))));
            String tabs = await("browser_tabs", round.submit(() -> tools.run("browser_tabs",
                    json.readTree("{}"))));
            System.out.println("[chat-browser] browser_tabs:\n" + tabs);
            String again = await("browser_navigate", round.submit(() -> tools.run("browser_navigate",
                    json.readTree("{\"url\":\"" + base + "/trennungsgeld\"}"))));

            assertThat(page).contains("Inhalt /reisekosten");
            assertThat(again).contains("Inhalt /trennungsgeld");
            assertThat(com.aresstack.spaceharvester.browser.runtime.BrowserRuntime.launches() - before)
                    .as("Browserstarts für eine genannte Adresse").isEqualTo(1);
            assertThat(tabs.lines().filter(line -> line.contains(base)).count())
                    .as("Fenster mit der Adresse:\n" + tabs).isEqualTo(1);
            assertThat(tabs.lines().filter(line -> line.contains("tab-")).count())
                    .as("Fenster des Browsers:\n" + tabs).isEqualTo(1);
        } finally {
            Path failures = data.resolve("logs").resolve("browser-start-failures.log");
            if (java.nio.file.Files.exists(failures)) {
                System.out.println("[chat-browser] " + failures + ":\n" + java.nio.file.Files.readString(failures));
            }
            browser.endTurn("chat-2", turn);
            browser.shutdown();
            round.shutdownNow();
            server.stop(0);
        }
    }

    /**
     * Angelo 30.11.2026: Mit „Browserfenster wiederverwenden“ bleibt der Browser zwischen den Antworten offen (die zweite
     * Frage startet keinen neuen); ist er inzwischen beendet, startet er beim nächsten Schritt einfach neu.
     */
    @Test
    void aReusedBrowserStaysOpenBetweenAnswersAndStartsAgainAfterItEnded() throws Exception {
        String channel = System.getenv(CHANNEL_ENV);
        assumeTrue(channel != null && !channel.isBlank(), "ohne " + CHANNEL_ENV + " übersprungen");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> respond(exchange, "<html><head><title>Seite</title></head><body><p>"
                + "Inhalt " + exchange.getRequestURI().getPath() + "</p></body></html>"));
        server.start();
        Map<String, String> values = new HashMap<>();
        BrowserSettings settings = new BrowserSettings(new BrowserSettings.Store() {
            @Override
            public synchronized String get(String key) {
                return values.get(key);
            }

            @Override
            public synchronized void putAll(Map<String, String> changes) {
                values.putAll(changes);
            }
        });
        settings.saveChannel(channel);
        String executable = System.getenv(EXECUTABLE_ENV);
        if (executable != null && !executable.isBlank()) {
            settings.saveExecutable(channel, executable);
        }
        settings.saveReuseBrowser(true);
        ChatWebBrowser browser = ChatWebBrowser.start(data, settings);
        assertThat(browser).as(ChatWebBrowser.unavailable()).isNotNull();
        ApprovalPromptPort approve = (request, timeout) -> ApprovalDecision.of(request,
                ApprovalDecision.Outcome.APPROVED);
        BrowserChatTools tools = new BrowserChatTools(browser.tools("chat-3"), call -> browser.asking(approve, call));
        JsonMapper json = JsonMapper.builder().build();
        ExecutorService round = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "chat-tool");
            thread.setDaemon(true);
            return thread;
        });
        int before = com.aresstack.spaceharvester.browser.runtime.BrowserRuntime.launches();
        try {
            for (String path : new String[]{"/erste", "/zweite"}) {
                long turn = browser.beginTurn("chat-3", progress -> { });
                String page = await("browser_navigate", round.submit(() -> tools.run("browser_navigate",
                        json.readTree("{\"url\":\"" + base + path + "\"}"))));
                browser.endTurn("chat-3", turn);
                assertThat(page).contains("Inhalt " + path);
            }
            assertThat(com.aresstack.spaceharvester.browser.runtime.BrowserRuntime.launches() - before)
                    .as("zwei Antworten, ein Browserstart").isEqualTo(1);

            // Der Browser endet zwischen zwei Antworten (wie nach einem Absturz oder Schließen des Fensters).
            long turn = browser.beginTurn("chat-3", progress -> { });
            await("browser_close", round.submit(() -> tools.run("browser_close", json.readTree("{}"))));
            browser.endTurn("chat-3", turn);
            long next = browser.beginTurn("chat-3", progress -> { });
            String again = await("browser_navigate", round.submit(() -> tools.run("browser_navigate",
                    json.readTree("{\"url\":\"" + base + "/dritte\"}"))));
            browser.endTurn("chat-3", next);

            assertThat(again).as("startet ohne Fehler neu").contains("Inhalt /dritte");
            assertThat(com.aresstack.spaceharvester.browser.runtime.BrowserRuntime.launches() - before)
                    .as("nach dem Ende ein neuer Start").isEqualTo(2);
        } finally {
            browser.shutdown();
            round.shutdownNow();
            server.stop(0);
        }
    }

    private static String await(String call, Future<String> result) throws Exception {
        try {
            String text = result.get(CALL_SECONDS, TimeUnit.SECONDS);
            System.out.println("[chat-browser] " + call + " kam zurück: " + text.lines().findFirst().orElse(""));
            return text;
        } catch (TimeoutException hung) {
            StringBuilder dump = new StringBuilder();
            for (var entry : Thread.getAllStackTraces().entrySet()) {
                dump.append("[chat-browser] Thread ").append(entry.getKey().getName()).append(" (")
                        .append(entry.getKey().getState()).append("):\n");
                for (StackTraceElement element : entry.getValue()) {
                    dump.append("    at ").append(element).append('\n');
                }
            }
            System.out.println(dump);
            throw new AssertionError(call + " kam nicht innerhalb von " + CALL_SECONDS + " s zurück");
        }
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
