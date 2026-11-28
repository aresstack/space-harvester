package com.aresstack.spaceharvester.provingground.versuch;

import com.aresstack.spaceharvester.browser.runtime.BrowserChannel;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntime;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntimeConfig;
import com.aresstack.spaceharvester.browser.runtime.Readiness;
import com.aresstack.spaceharvester.browser.runtime.RunningBrowser;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.recorder.Recorder;
import com.aresstack.spaceharvester.provingground.recorder.RecorderOptions;
import com.aresstack.spaceharvester.provingground.run.Totp;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Versuch 0b (ADR 0050, Abschnitt 2 und 8): nimmt mit dem vorhandenen Recorder eine erfundene Testsitzung mit fünf
 * Testfällen auf und schreibt das Sitzungsprotokoll (Aktionen mit startTime, code und ARIA-Schnappschuss) als JSONL.
 * Die Rückmeldungen und Bemerkungen stehen als eigene Einträge mit Zeitstempel derselben Uhr im Protokoll; für den
 * Versuch werden sie hier von Hand gesetzt. Läuft nur, wenn {@code VERSUCH_0B_AUSGABE} gesetzt ist (nicht in der CI).
 * Alle Daten, Masken und Texte sind erfunden; besucht wird nur ein lokaler Testserver.
 */
@Tag("live")
class SessionRecordingLiveTest {

    private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    @TempDir
    Path data;

    private final Map<String, String> members = new LinkedHashMap<>();
    private final AtomicInteger nextMember = new AtomicInteger(1001);

    @Test
    void recordSession() throws Exception {
        String out = System.getenv("VERSUCH_0B_AUSGABE");
        assumeTrue(out != null && !out.isBlank(), "SKIPPED: VERSUCH_0B_AUSGABE nicht gesetzt");
        BrowserChannel channel = BrowserChannel.of(System.getenv().getOrDefault("PROVING_GROUND_TEST_CHANNEL",
                BrowserChannel.FIREFOX.id()));
        String executable = System.getenv().getOrDefault("PROVING_GROUND_TEST_EXECUTABLE", "");
        BrowserRuntime runtime = new BrowserRuntime(BrowserRuntimeConfig.of(channel, executable, data,
                Duration.ofMinutes(2)));
        Readiness readiness = runtime.readiness();
        assumeTrue(readiness.isReady(), "SKIPPED: " + readiness.render());

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        List<JsonObject> log = new ArrayList<>();
        String[] otp = {null};
        TestCase recorded = new TestCase("Sitzung");
        try (RunningBrowser browser = runtime.ephemeral(true, null, false);
             BrowserContext context = browser.browser().newContext();
             Recorder recorder = Recorder.start(context, recorded, RecorderOptions.defaults())) {
            Page page = context.newPage();
            Runnable sync = recorder::processPending;

            // Testfall 1: Anmeldung
            note(log, "bemerkung_anfang", "Ich melde mich jetzt als Tester an.");
            page.navigate(base + "/login");
            sync.run();
            page.getByLabel("Benutzer").click();
            page.keyboard().type("tester.eins");
            sync.run();
            page.getByLabel("Passwort").click();
            page.keyboard().type("pw-eins");
            sync.run();
            page.getByLabel("Einmalcode").click();
            otp[0] = Totp.code(SECRET, Instant.now());
            page.keyboard().type(otp[0]);
            sync.run();
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Anmelden")).click();
            page.getByText("Willkommen").waitFor();
            sync.run();
            pause();
            note(log, "bemerkung_ende", "Die Startseite ist da und begrüßt mich mit meinem Namen.");
            note(log, "bestanden", null);
            pause();

            // Testfall 2: Mitglied anlegen
            note(log, "bemerkung_anfang", "Jetzt lege ich ein neues Mitglied an.");
            page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mitglied anlegen")).click();
            sync.run();
            page.getByLabel("Name").click();
            page.keyboard().type("Erika Beispiel");
            sync.run();
            page.getByLabel("Geburtsdatum").click();
            page.keyboard().type("01.02.1980");
            sync.run();
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Speichern")).click();
            page.getByRole(AriaRole.STATUS).waitFor();
            sync.run();
            pause();
            note(log, "bemerkung_ende", "Die Mitgliedsnummer wird angezeigt, das ist wichtig für die Ausleihe.");
            note(log, "bestanden", null);
            pause();

            // Testfall 3: Ausleihe für das Mitglied aus Testfall 2
            page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Zur Startseite")).click();
            sync.run();
            note(log, "bemerkung_anfang", "Ich leihe für das Mitglied von eben ein Buch aus.");
            page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Ausleihe")).click();
            sync.run();
            page.getByLabel("Mitgliedsnummer").click();
            page.keyboard().type("1001");
            sync.run();
            page.getByLabel("Buch").selectOption("wetter");
            sync.run();
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Ausleihen")).click();
            page.getByRole(AriaRole.STATUS).waitFor();
            sync.run();
            pause();
            note(log, "bemerkung_ende", "Rückgabedatum steht da, drei Wochen, passt.");
            note(log, "bestanden", null);
            pause();

            // Testfall 4: Buchsuche mit Umlaut, schlägt fehl
            page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Zur Startseite")).click();
            sync.run();
            note(log, "bemerkung_anfang", "Jetzt die Suche. Das Buch mit den Märchen müsste es geben.");
            page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Buchsuche")).click();
            sync.run();
            page.getByLabel("Suchbegriff").click();
            page.keyboard().type("Märchen");
            sync.run();
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Suchen")).click();
            page.getByRole(AriaRole.STATUS).waitFor();
            sync.run();
            pause();
            note(log, "bemerkung_ende", "Keine Treffer. Ohne Umlaut findet er es, mit Umlaut nicht.");
            note(log, "nicht_bestanden",
                    "„Märchen aus dem Nordwald“ wird mit dem Suchbegriff „Märchen“ nicht gefunden.");
            pause();

            // Testfall 5: Profil ändern, ohne jede Rückmeldung
            page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Zur Startseite")).click();
            sync.run();
            page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Mein Profil")).click();
            sync.run();
            page.getByLabel("Telefon").click();
            page.keyboard().type("0123 456789");
            sync.run();
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Speichern")).click();
            page.getByRole(AriaRole.STATUS).waitFor();
            sync.run();
            note(log, "sitzung_ende", null);
            log.get(log.size() - 1).addProperty("ariaSnapshot", page.locator("body").ariaSnapshot());
            recorder.stop();
        } finally {
            server.stop(0);
        }

        List<JsonObject> actions = new ArrayList<>();
        for (TestStep step : recorded.steps()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("art", "aktion");
            entry.add("aktion", step.toJson());
            actions.add(entry);
        }
        List<JsonObject> all = new ArrayList<>(actions);
        all.addAll(log);
        all.sort((a, b) -> Double.compare(time(a), time(b)));
        Path file = Path.of(out);
        Files.createDirectories(file.toAbsolutePath().getParent());
        StringBuilder jsonl = new StringBuilder();
        // Platzhalter wie in ADR 0050, Abschnitt 8: Benutzername und Einmalcode durch Vergleich mit den Werten der Rolle;
        // das Passwort zusätzlich auch im ARIA-Schnappschuss, wo der Recorder es nicht ersetzt.
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("pw-eins", "{{secret.Passwort}}");
        secrets.put("tester.eins", "{{user.login}}");
        secrets.put(otp[0], "{{otp()}}");
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (JsonObject entry : all) {
            String line = GSON.toJson(entry);
            for (Map.Entry<String, String> secret : secrets.entrySet()) {
                int n = line.split(java.util.regex.Pattern.quote(secret.getKey()), -1).length - 1;
                counts.merge(secret.getValue(), n, Integer::sum);
                line = line.replace(secret.getKey(), secret.getValue());
            }
            jsonl.append(line).append('\n');
        }
        Files.writeString(file, jsonl.toString(), StandardCharsets.UTF_8);
        System.out.println("SITZUNG " + file + " mit " + actions.size() + " Aktionen und " + log.size()
                + " Rückmeldungen/Bemerkungen");
        System.out.println("ERSETZT " + counts);
    }

    private static double time(JsonObject entry) {
        if (entry.has("zeit")) {
            return entry.get("zeit").getAsDouble();
        }
        JsonObject action = entry.getAsJsonObject("aktion");
        return action.has("startTime") ? action.get("startTime").getAsDouble() : 0;
    }

    private static void note(List<JsonObject> log, String kind, String text) {
        JsonObject entry = new JsonObject();
        entry.addProperty("art", kind);
        // Playwrights startTime ist Wanduhrzeit in Millisekunden; die Einträge nehmen dieselbe Uhr.
        entry.addProperty("zeit", (double) System.currentTimeMillis());
        if (text != null) {
            entry.addProperty("text", text);
        }
        log.add(entry);
    }

    private static void pause() throws InterruptedException {
        Thread.sleep(300);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        Map<String, String> query = parse(exchange.getRequestURI().getRawQuery());
        if ("POST".equals(exchange.getRequestMethod())) {
            query.putAll(parse(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
        }
        String html;
        switch (path) {
            case "/login" -> {
                if ("POST".equals(exchange.getRequestMethod())) {
                    boolean ok = "tester.eins".equals(query.get("user")) && "pw-eins".equals(query.get("pw"))
                            && query.getOrDefault("code", "").matches("\\d{6}");
                    if (ok) {
                        exchange.getResponseHeaders().set("Location", "/start");
                        send(exchange, 303, "");
                        return;
                    }
                    html = page("Anmeldung", "<p role=\"alert\">Anmeldung fehlgeschlagen</p>");
                } else {
                    html = page("Anmeldung", """
                            <h1>Stadtbücherei Beispielstadt</h1>
                            <form method="post" action="/login">
                              <label>Benutzer <input name="user"></label>
                              <label>Passwort <input name="pw" type="password"></label>
                              <label>Einmalcode <input name="code"></label>
                              <button type="submit">Anmelden</button>
                            </form>""");
                }
            }
            case "/start" -> html = page("Start", """
                    <h1>Willkommen, Tester Eins</h1>
                    <nav><ul>
                      <li><a href="/mitglied">Mitglied anlegen</a></li>
                      <li><a href="/ausleihe">Ausleihe</a></li>
                      <li><a href="/suche">Buchsuche</a></li>
                      <li><a href="/profil">Mein Profil</a></li>
                    </ul></nav>""");
            case "/mitglied" -> {
                if (query.containsKey("name")) {
                    String number = String.valueOf(nextMember.getAndIncrement());
                    members.put(number, query.get("name"));
                    html = page("Mitglied", "<h1>Mitglied anlegen</h1><p role=\"status\">Mitglied " + number
                            + " angelegt: " + escape(query.get("name")) + "</p>" + HOME);
                } else {
                    html = page("Mitglied", """
                            <h1>Mitglied anlegen</h1>
                            <form method="post" action="/mitglied">
                              <label>Name <input name="name"></label>
                              <label>Geburtsdatum <input name="geb"></label>
                              <button type="submit">Speichern</button>
                            </form>""" + HOME);
                }
            }
            case "/ausleihe" -> {
                if (query.containsKey("nr")) {
                    String member = members.get(query.get("nr"));
                    html = page("Ausleihe", "<h1>Ausleihe</h1><p role=\"status\">" + (member == null
                            ? "Mitglied unbekannt"
                            : "„Das Wetter im Gebirge“ ausgeliehen an " + escape(member) + " bis 19.12.2026")
                            + "</p>" + HOME);
                } else {
                    html = page("Ausleihe", """
                            <h1>Ausleihe</h1>
                            <form method="post" action="/ausleihe">
                              <label>Mitgliedsnummer <input name="nr"></label>
                              <label>Buch <select name="buch"><option value="">-</option>
                                <option value="wetter">Das Wetter im Gebirge</option>
                                <option value="nordwald">Märchen aus dem Nordwald</option></select></label>
                              <button type="submit">Ausleihen</button>
                            </form>""" + HOME);
                }
            }
            case "/suche" -> {
                if (query.containsKey("q")) {
                    // Erfundener Fehler: Umlaute im Suchbegriff finden nichts.
                    String q = query.get("q").toLowerCase();
                    boolean hit = !q.matches(".*[äöü].*") && ("maerchen aus dem nordwald".contains(q)
                            || "das wetter im gebirge".contains(q));
                    html = page("Buchsuche", "<h1>Buchsuche</h1><p role=\"status\">" + (hit ? "1 Treffer"
                            : "Keine Treffer") + "</p>" + HOME);
                } else {
                    html = page("Buchsuche", """
                            <h1>Buchsuche</h1>
                            <form method="get" action="/suche">
                              <label>Suchbegriff <input name="q"></label>
                              <button type="submit">Suchen</button>
                            </form>""" + HOME);
                }
            }
            case "/profil" -> {
                if (query.containsKey("tel")) {
                    html = page("Profil", "<h1>Mein Profil</h1><p role=\"status\">Profil gespeichert</p>" + HOME);
                } else {
                    html = page("Profil", """
                            <h1>Mein Profil</h1>
                            <form method="post" action="/profil">
                              <label>Telefon <input name="tel"></label>
                              <label>E-Mail <input name="mail"></label>
                              <button type="submit">Speichern</button>
                            </form>""" + HOME);
                }
            }
            default -> html = page("Nicht gefunden", "<h1>Nicht gefunden</h1>");
        }
        send(exchange, 200, html);
    }

    private static final String HOME = "<p><a href=\"/start\">Zur Startseite</a></p>";

    private static String page(String title, String body) {
        return "<!doctype html><html lang=\"de\"><head><meta charset=\"utf-8\"><title>" + title
                + "</title></head><body>" + body + "</body></html>";
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static Map<String, String> parse(String raw) {
        Map<String, String> map = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return map;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                map.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return map;
    }

    private static void send(HttpExchange exchange, int status, String html) throws IOException {
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }
}
