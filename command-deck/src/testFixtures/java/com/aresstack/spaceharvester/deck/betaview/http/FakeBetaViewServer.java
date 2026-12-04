package com.aresstack.spaceharvester.deck.betaview.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ein Schein-BetaView-Server für Tests und Bildschirmfotos: spricht dasselbe Struts-Protokoll wie der echte Server,
 * soweit MainframeMate es nutzt (Anmeldung mit Formular-Token und Weiterleitung, CSRF-Token aus
 * {@code getAppContext.action}, Suche über {@code select}/{@code result}/{@code showResult}, Dokumentbrowser mit
 * Reitern, Seiten als JSON, Download-Dialog, Lesezeichen, gespeicherte Suchen). Alle Daten sind erfunden. Prüft
 * Sitzungs-Cookie, CSRF-Token und Formular-Token wie der echte Server und leitet sonst zur Anmeldung um.
 */
public final class FakeBetaViewServer implements AutoCloseable {

    public static final String USER = "pilot";
    public static final String PASSWORD = "sternenstaub";
    public static final String FAVORITE = "F001";
    public static final String CONTEXT = "/betaview/";

    /**
     * Ein erfundenes Dokument. {@code report} und {@code recipient} sind leer im ursprünglichen Bestand
     * ({@link #documents()}); das Archiv über mehrere Tage ({@link #archive()}) füllt sie.
     */
    public record Doc(String docId, String title, String timestamp, String jobName, String form, String extension,
                      String report, String recipient, List<String> pages) {

        public Doc(String docId, String title, String timestamp, String jobName, String form, String report,
                   String recipient, List<String> pages) {
            this(docId, title, timestamp, jobName, form, "", report, recipient, pages);
        }

        public Doc(String docId, String title, String timestamp, String jobName, String form, List<String> pages) {
            this(docId, title, timestamp, jobName, form, "", "", "", pages);
        }

        /** Das Datum des Zeitstempels, {@code TT.MM.JJJJ}. */
        String date() {
            return timestamp.length() >= DATE_LENGTH ? timestamp.substring(0, DATE_LENGTH) : timestamp;
        }

        /** Die Uhrzeit des Zeitstempels, {@code HH:mm}. */
        String time() {
            return timestamp.length() > DATE_LENGTH ? timestamp.substring(DATE_LENGTH).strip() : "";
        }
    }

    private static final int DATE_LENGTH = "TT.MM.JJJJ".length();

    private static final List<Doc> DOCS = List.of(
            new Doc("A1B2C3D4", "Tagesabschluss Ladelauf", "21.11.2026 06:12", "LADEJOB1", "PROD",
                    List.of(page("TAGESABSCHLUSS LADELAUF", 1, "SAETZE GELESEN      12.480", "SAETZE GELADEN      12.473",
                                    "ABGEWIESEN               7"),
                            page("TAGESABSCHLUSS LADELAUF", 2, "ABWEISUNGSGRUENDE", "  PRUEFZIFFER FALSCH     4",
                                    "  DATUM UNGUELTIG        3"))),
            new Doc("B2C3D4E5", "Protokoll Entladelauf", "21.11.2026 06:40", "ENTLADE1", "PROD",
                    List.of(page("PROTOKOLL ENTLADELAUF", 1, "DATEIEN ERZEUGT          3", "SAETZE GESCHRIEBEN  8.112",
                            "ENDE OHNE FEHLER"))),
            new Doc("C3D4E5F6", "Statistik Monatslauf", "20.11.2026 22:05", "STATJOB1", "TEST",
                    List.of(page("STATISTIK MONATSLAUF", 1, "BELEGE NOVEMBER     41.207", "DAVON KORRIGIERT       118"),
                            page("STATISTIK MONATSLAUF", 2, "VERTEILUNG NACH TAGEN", "  01.11.  1.402", "  02.11.  1.388"),
                            page("STATISTIK MONATSLAUF", 3, "ENDE DER STATISTIK"))));

    /** Erfundene Listentypen: Titel, Jobname, Form, Report, Empfänger, Entstehungszeit, Zeilen der ersten Seite. */
    private static final String[][] LIST_TYPES = {
            {"Buchungsjournal", "BUCHJ01", "PROD", "BUJ", "FACHBEREICH ZAHLUNG", "05:10",
                    "BUCHUNGEN GESAMT    4.211|DAVON STORNO          17|SUMME SOLL   1.204.118,20"},
            {"Mahnliste Stufe 1", "MAHN01", "PROD", "MAH", "FORDERUNGSMANAGEMENT", "06:30",
                    "OFFENE POSTEN         312|MAHNUNGEN ERZEUGT     298|ZURUECKGESTELLT        14"},
            {"Fehlerprotokoll Nachtlauf", "NACHT01", "PROD", "FEP", "RECHENZENTRUM BETRIEB", "03:45",
                    "SCHRITTE GELAUFEN      42|WARNUNGEN               3|ABBRUECHE               0"},
            {"Statistik Tageslauf", "STAT02", "TEST", "STA", "CONTROLLING", "22:15",
                    "VORGAENGE ERFASST   9.870|DURCHLAUFZEIT MITTEL 4 MIN|SPITZE UM 10 UHR"}};

    /** Tage des Archivs. */
    private static final List<String> ARCHIVE_DAYS = List.of("01.12.2026", "02.12.2026", "03.12.2026");

    private static final List<Doc> ARCHIVE = buildArchive();

    private static List<Doc> buildArchive() {
        List<Doc> docs = new ArrayList<>();
        for (int day = 0; day < ARCHIVE_DAYS.size(); day++) {
            for (int type = 0; type < LIST_TYPES.length; type++) {
                String[] t = LIST_TYPES[type];
                String title = t[0].toUpperCase(java.util.Locale.ROOT);
                docs.add(new Doc(String.format(java.util.Locale.ROOT, "D%d%03d", day + 1, type + 1), t[0], ARCHIVE_DAYS.get(day) + " " + t[5], t[1],
                        t[2], t[3], t[4], List.of(page(title, 1, t[6].split("\\|")),
                        page(title, 2, "EMPFAENGER " + t[4], "ERZEUGT VON " + t[1], "ENDE DER LISTE"))));
            }
        }
        return List.copyOf(docs);
    }

    /**
     * Erfundene Listentypen eines größeren Bestands ({@link #manyTypes}): Titel, Jobname, Form, Extension, Report
     * (ein Typ ist Form + Extension + Report; Zinsabrechnung hat keinen Report), Empfänger, Uhrzeiten der Generationen
     * eines Tages, an welchen Tagen (Abstand zum letzten Tag; leer = jeden Tag), Zeilen der ersten Seite. Zwei Typen
     * entstehen viele Male am Tag und füllen jede breite Suche; andere nur selten.
     */
    private static final String[][] MANY_TYPES = {
            {"Buchungsbeleg", "BUCHB01", "ZAHL", "BELEG", "BUB", "FACHBEREICH ZAHLUNG",
                    "07:05 07:50 08:35 09:20 10:05 10:50 11:35 12:20 13:05 13:50 14:35 15:20 16:05 16:50", "",
                    "BELEG NR 1     BETRAG 120,00|BELEG NR 2     BETRAG  48,10"},
            {"Kontoauszug", "KONTO01", "ZAHL", "KONTO", "KTA", "FACHBEREICH ZAHLUNG",
                    "07:15 08:15 09:15 10:15 11:15 12:15 13:15 14:15 15:15 16:15", "",
                    "KONTO 4711   ALTER SALDO 1.200,00|NEUER SALDO 1.320,00"},
            {"Buchungsjournal", "BUCHJ01", "ZAHL", "JOURNAL", "BUJ", "FACHBEREICH ZAHLUNG", "05:10", "",
                    "BUCHUNGEN GESAMT    4.211|DAVON STORNO          17|SUMME SOLL   1.204.118,20"},
            {"Lastschriftrueckgaben", "LAST01", "ZAHL", "LASTRUECK", "LSR", "FACHBEREICH ZAHLUNG", "09:40", "",
                    "RUECKGABEN            23|DAVON WIDERSPRUCH      5|BETRAG GESAMT   2.310,55"},
            {"Fehlerprotokoll Nachtlauf", "NACHT01", "BETR", "PROTOKOLL", "FEP", "RECHENZENTRUM BETRIEB", "03:45", "",
                    "SCHRITTE GELAUFEN      42|WARNUNGEN               3|ABBRUECHE               0"},
            {"Archivierungsprotokoll", "ARCH01", "BETR", "PROTOKOLL", "ARP", "RECHENZENTRUM BETRIEB", "01:15",
                    "0 2 4 6", "DOKUMENTE ARCHIVIERT 18.204|BAENDER BESCHRIEBEN     2"},
            {"Mahnliste Stufe 1", "MAHN01", "FORD", "MAHNUNG", "MA1", "FORDERUNGSMANAGEMENT", "06:30", "",
                    "OFFENE POSTEN         312|MAHNUNGEN ERZEUGT     298|ZURUECKGESTELLT        14"},
            {"Mahnliste Stufe 2", "MAHN02", "FORD", "MAHNUNG", "MA2", "FORDERUNGSMANAGEMENT", "06:35", "3",
                    "OFFENE POSTEN          41|ZWEITE MAHNUNG         39|AN INKASSO              2"},
            {"Statistik Tageslauf", "STAT02", "CTRL", "STATISTIK", "TAG", "CONTROLLING", "22:15", "",
                    "VORGAENGE ERFASST   9.870|DURCHLAUFZEIT MITTEL 4 MIN|SPITZE UM 10 UHR"},
            {"Wochenstatistik", "STATW01", "CTRL", "STATISTIK", "WOCHE", "CONTROLLING", "23:00", "6",
                    "VORGAENGE WOCHE    61.330|VERAENDERUNG ZUR VORWOCHE +2 %"},
            {"Zinsabrechnung", "ZINS01", "KRED", "ZINSEN", "", "FACHBEREICH KREDIT", "05:50", "2",
                    "KONTEN ABGERECHNET  1.902|ZINSEN GESAMT   88.410,12"},
            {"Personalkostenliste", "PERS01", "PERS", "KOSTEN", "PKL", "PERSONALABTEILUNG", "04:20", "5",
                    "MITARBEITER          214|KOSTENSTELLEN         18"}};

    /** Report der Mahnliste Stufe 1: ihre Generationen unterscheiden sich von Tag zu Tag (zum Vergleichen). */
    public static final String MAHNUNG_STUFE_1 = "MA1";
    /** Offene Posten der Mahnliste Stufe 1 am letzten Tag; jeden Tag davor um {@value #DUNNING_STEP} weniger. */
    public static final int DUNNING_OPEN = 312;
    public static final int DUNNING_STEP = 11;
    /** Zurückgestellte Mahnungen je Tag; die übrigen offenen Posten werden gemahnt. */
    private static final int DUNNING_HELD = 14;

    /** Die erste Seite der Mahnliste Stufe 1 vor {@code back} Tagen (erfundene Zahlen). */
    private static String[] dunning(int back) {
        int open = DUNNING_OPEN - DUNNING_STEP * back;
        return new String[]{"OFFENE POSTEN       " + open, "MAHNUNGEN ERZEUGT   " + (open - DUNNING_HELD),
                "ZURUECKGESTELLT      " + DUNNING_HELD};
    }

    /** Tage des größeren Bestands, bis zum letzten Tag einschließlich. */
    public static final int MANY_TYPES_DAYS = 7;

    /** Wie viele Listentypen der größere Bestand hat. */
    public static final int MANY_TYPES_COUNT = MANY_TYPES.length;

    private static final java.time.format.DateTimeFormatter DAY =
            java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /**
     * Ein größerer erfundener Bestand: {@value #MANY_TYPES_DAYS} Tage bis {@code lastDay}, zwölf Listentypen, von
     * manchen viele Exemplare am Tag, von anderen eins in der Woche. Neueste zuerst, wie eine Ergebnisliste.
     */
    public static List<Doc> manyTypes(java.time.LocalDate lastDay) {
        List<Doc> docs = new ArrayList<>();
        int number = 0;
        for (int back = 0; back < MANY_TYPES_DAYS; back++) {
            String day = lastDay.minusDays(back).format(DAY);
            for (String[] t : MANY_TYPES) {
                if (!t[7].isEmpty() && !List.of(t[7].split(" ")).contains(Integer.toString(back))) {
                    continue;
                }
                String title = t[0].toUpperCase(java.util.Locale.ROOT);
                String[] first = MAHNUNG_STUFE_1.equals(t[4]) ? dunning(back) : t[8].split("\\|");
                for (String time : t[6].split(" ")) {
                    docs.add(new Doc(String.format(java.util.Locale.ROOT, "L%04d", ++number), t[0], day + " " + time,
                            t[1], t[2], t[3], t[4], t[5], List.of(page(title, 1, first),
                            page(title, 2, "EMPFAENGER " + t[5], "ERZEUGT VON JOB " + t[1] + " UM " + time,
                                    "ENDE DER LISTE"))));
                }
            }
        }
        docs.sort(java.util.Comparator.comparing((Doc doc) -> sortable(doc.date()) + doc.timestamp().substring(
                DATE_LENGTH)).reversed());
        return List.copyOf(docs);
    }

    private final HttpServer server;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final AtomicInteger counter = new AtomicInteger();
    /** Der Bestand dieses Servers; Tests nehmen Dokumente heraus ({@link #remove}). */
    private final List<Doc> docs;
    /** Ob die Trefferliste Report und Empfänger zeigt: sobald der Bestand sie trägt. */
    private final boolean extended;
    /**
     * Ob die Trefferliste Generationen zeigt wie in den Herstellerunterlagen (Datum, Uhrzeit, Form, Extension, Report,
     * Jobname, Seiten): sobald der Bestand Extensions trägt ({@link #manyTypes}).
     */
    private final boolean generations;
    private volatile int pageLimit = Integer.MAX_VALUE;
    /** Jetzt für relative Zeiträume (heute, letzte n Stunden …); ohne Angabe gelten sie nicht, wie bisher. */
    private volatile java.time.LocalDateTime now;
    private volatile Map<String, String> lastDownload = Map.of();

    private static final class Session {
        boolean loggedIn;
        String csrf;
        final Set<String> strutsTokens = ConcurrentHashMap.newKeySet();
        /** Die Tokens der zuletzt gezeichneten Liste gespeicherter Suchen; jede neue Liste ersetzt sie. */
        final Set<String> listTokens = ConcurrentHashMap.newKeySet();
        /** Meldung für den nächsten Sitzungsstatus. */
        volatile String message;
        List<Doc> lastResult = List.of();
        Map<String, String> lastFilter = Map.of();
        final List<Doc> openDocs = new ArrayList<>();
        Doc current;
        int currentPage = 1;
        final List<String[]> bookmarks = new ArrayList<>();
        final List<String[]> savedSearches = new ArrayList<>();
    }

    /** Der ursprüngliche Bestand: drei Dokumente ohne Empfänger ({@link #documents()}). */
    public FakeBetaViewServer() throws IOException {
        this(DOCS);
    }

    /** Ein Server mit eigenem Bestand, etwa {@link #archive()}. */
    public FakeBetaViewServer(List<Doc> documents) throws IOException {
        docs = new CopyOnWriteArrayList<>(documents);
        extended = documents.stream().anyMatch(doc -> !doc.recipient().isEmpty());
        generations = documents.stream().anyMatch(doc -> !doc.extension().isEmpty());
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(CONTEXT, this::handle);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
    }

    /** Basisadresse, etwa {@code http://127.0.0.1:12345/betaview/}. */
    public URI address() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + CONTEXT);
    }

    /** Alle Anfragen bisher als {@code METHODE aktion}, ohne Query. */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    /** Das Formular des letzten Downloads. */
    public Map<String, String> lastDownload() {
        return lastDownload;
    }

    public static List<Doc> documents() {
        return DOCS;
    }

    /** Vier Listentypen an drei Tagen, je mit Empfänger und Report (alles erfunden). */
    public static List<Doc> archive() {
        return ARCHIVE;
    }

    /**
     * Zeigt höchstens {@code rows} Treffer je Ergebnisseite und darunter einen Blätterverweis mit Zähltext, wie es ein
     * Server mit Trefferobergrenze tun könnte (erfunden; wie das echte BetaView blättert, ist nicht belegt).
     */
    public FakeBetaViewServer pageLimit(int rows) {
        pageLimit = rows;
        return this;
    }

    /** Lässt relative Zeiträume ab diesem Zeitpunkt gelten (heute, gestern, letzte 7 Tage, letzte n Tage/Stunden/Minuten). */
    public FakeBetaViewServer now(java.time.LocalDateTime when) {
        now = when;
        return this;
    }

    /** Nimmt ein Dokument aus dem Bestand: spätere Suchen finden es nicht mehr. */
    public void remove(String docId) {
        docs.removeIf(doc -> doc.docId().equals(docId));
    }

    /** Die Reiter, die der Server für die angemeldeten Sitzungen gerade offen hält (Titel). */
    public List<String> openTitles() {
        List<String> titles = new ArrayList<>();
        sessions.values().forEach(session -> session.openDocs.forEach(doc -> titles.add(doc.title())));
        return titles;
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private static String page(String title, int number, String... lines) {
        StringBuilder text = new StringBuilder("1" + title + "                              SEITE " + number);
        for (String line : lines) {
            text.append('\n').append(' ').append(line);
        }
        return text.toString();
    }

    // ---------------------------------------------------------------------------------------------------------

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String action = path.substring(path.lastIndexOf('/') + 1);
            String method = exchange.getRequestMethod();
            requests.add(method + " " + action);
            Map<String, String> query = parse(exchange.getRequestURI().getRawQuery());
            Map<String, String> form = "POST".equals(method)
                    ? parse(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    : Map.of();
            Session session = session(exchange);
            switch (action) {
                case "login.action" -> login(exchange, session, method, form);
                case "welcome.action" -> html(exchange, "<html><body><h1>Willkommen bei BetaView</h1></body></html>");
                case "getAppContext.action" -> {
                    if (!session.loggedIn) {
                        redirect(exchange, CONTEXT + "login.action");
                    } else {
                        send(exchange, 200, "application/json", "{\"user\":\"" + USER + "\",\"csrfToken\":{\"field\":"
                                + "\"csrfToken\",\"name\":\"csrfToken\",\"value\":\"" + session.csrf + "\"}}");
                    }
                }
                default -> {
                    if (!session.loggedIn || !csrfOk(session, query, form)) {
                        redirect(exchange, CONTEXT + "login.action");
                        return;
                    }
                    work(exchange, session, action, query, form);
                }
            }
        }
    }

    private void login(HttpExchange exchange, Session session, String method, Map<String, String> form)
            throws IOException {
        if ("GET".equals(method)) {
            html(exchange, loginForm(session));
            return;
        }
        if (!strutsOk(session, form) || !USER.equals(form.get("userName"))
                || !PASSWORD.equals(form.get("password"))) {
            html(exchange, loginForm(session));
            return;
        }
        session.loggedIn = true;
        session.csrf = "csrf-" + UUID.randomUUID();
        redirect(exchange, CONTEXT + "welcome.action");
    }

    private void work(HttpExchange exchange, Session session, String action, Map<String, String> query,
                      Map<String, String> form) throws IOException {
        switch (action) {
            case "select.action" -> {
                if (!FAVORITE.equals(query.get("favoriteID"))) {
                    html(exchange, "<html><body>Favorit unbekannt</body></html>");
                } else {
                    html(exchange, selectPage(session));
                }
            }
            case "result.action" -> {
                if (!strutsOk(session, form)) {
                    html(exchange, "<html><body>Ungültiges Token</body></html>");
                    return;
                }
                session.lastFilter = form;
                session.lastResult = filter(form);
                redirect(exchange, CONTEXT + "showResult.action");
            }
            case "showResult.action" -> html(exchange, resultPage(session.lastResult));
            case "executeSavedSelection.action" -> {
                // Wie der echte Server: veraltetes Token oder unvollständiges Formular → HTTP 400.
                if (!strutsOk(session, form) || !"ja".equals(form.get("ssParaMode"))) {
                    send(exchange, 400, "text/html;charset=UTF-8", "<html><body>Bad Request</body></html>");
                    return;
                }
                int id = Integer.parseInt(query.getOrDefault("ssID", "0"));
                String[] saved = session.savedSearches.get(id - 1);
                if (BROKEN_LAYOUT.equals(saved[0])) {
                    // So antwortet der echte Server, wenn das Layout der Suche fehlt (auch im Browser).
                    send(exchange, 400, "application/json; charset=UTF-8", "{ \"errors\":[\"Das Layout existiert "
                            + "nicht (in Ihrer Sprache). Bitte l&ouml;schen Sie die gespeicherte Suche. \"]}");
                    return;
                }
                session.lastResult = filter(parse(saved[2]));
                html(exchange, resultPage(session.lastResult));
            }
            case "open.action" -> {
                int index = Integer.parseInt(query.getOrDefault("index", "0"));
                openDoc(exchange, session, session.lastResult.get(index));
            }
            case "opendocumentlink.action" -> {
                if (OFFLINE_DOC.equals(query.get("docid"))) {
                    // Wie der echte Server: Ablehnung ohne Text, der Grund steht danach im Sitzungsstatus.
                    session.message = "Das Dokument ist offline.";
                    send(exchange, 400, "text/html;charset=UTF-8", "");
                    return;
                }
                openDoc(exchange, session, byId(query.get("docid")));
            }
            case "getSessionStatus.action" -> {
                String message = session.message;
                session.message = null;
                send(exchange, message == null ? 200 : 400, "application/json; charset=UTF-8",
                        "{\"messages\":[" + (message == null ? "" : "{\"key\":\"x\",\"text\":\"" + message
                                + "\",\"type\":\"error\"}") + "],\"successful\":" + (message == null) + "}");
            }
            case "document.viewer.navigation.action" -> {
                session.currentPage = Integer.parseInt(query.getOrDefault("directItem", "1"));
                send(exchange, 200, "application/json", "{\"ok\":true}");
            }
            case "document.page.get.action" -> {
                int index = Integer.parseInt(form.getOrDefault("pageIndex", "0"));
                String text = session.current.pages().get(index);
                // Wie der echte Server: Zeilen in "payload" (Angelo, 24.11.: sonst stand rohes JSON im Viewer).
                StringBuilder json = new StringBuilder("{\"messages\":[],\"payload\":{\"docId\":\"D"
                        + (index + 1) + "\",\"page\":" + (index + 1) + ",\"text\":[");
                String[] lines = text.split("\n");
                for (int i = 0; i < lines.length; i++) {
                    json.append(i == 0 ? "" : ",").append('"').append(lines[i].replace("\"", "\\\"")).append('"');
                }
                send(exchange, 200, "application/json", json.append("]}}").toString());
            }
            case "downloadDialog.action" -> html(exchange, "<html><body><form>" + tokenFields(session)
                    + hidden("function", "download") + hidden("pages", String.valueOf(session.current.pages().size()))
                    + hidden("csvEnabled", "true") + hidden("docid", session.current.docId())
                    + hidden("doctype", "txt") + "</form></body></html>");
            case "downloadWithOptions.action" -> {
                if (!strutsOk(session, form)) {
                    html(exchange, "<html><body>Ungültiges Token</body></html>");
                    return;
                }
                lastDownload = Map.copyOf(form);
                List<String> pages = session.current.pages();
                String body = switch (form.getOrDefault("printStyle", "")) {
                    case "printCurrentPage" -> pages.get(session.currentPage - 1);
                    case "printRange" -> String.join("\n", pages.subList(
                            Integer.parseInt(form.get("rangeBegin")) - 1, Integer.parseInt(form.get("rangeEnd"))));
                    default -> String.join("\n", pages);
                };
                send(exchange, 200, "CSV".equals(form.get("downloadFormat")) ? "text/csv" : "text/plain", body);
            }
            case "docbrowser.documentproperties.get.action" -> html(exchange, "<html><body>"
                    + row("Titel", session.current.title()) + row("Erstellt", session.current.timestamp())
                    + row("Jobname", session.current.jobName()) + row("Form", session.current.form())
                    + (session.current.recipient().isEmpty() ? "" : row("Empfänger", session.current.recipient()))
                    + (session.current.extension().isEmpty() ? "" : row("Extension", session.current.extension())
                    + row("Report", session.current.report()))
                    + row("Seiten", String.valueOf(session.current.pages().size())) + "</body></html>");
            case "docbrowser.bookmark.get.action" -> html(exchange, "<html><body><form>" + tokenFields(session)
                    + "<input id=\"we_id_bookmark_name\" name=\"bookmark_name\" value=\"" + session.current.title()
                    + "\"><input id=\"we_id_bookmark_desc\" name=\"bookmark_desc\" value=\""
                    + session.current.timestamp() + "\">" + hidden("indexDocResultList", "-1")
                    + hidden("source", "docbrowser") + "</form></body></html>");
            case "bookmarks.add.action" -> {
                if (!strutsOk(session, form)) {
                    html(exchange, "<html><body>Ungültiges Token</body></html>");
                    return;
                }
                session.bookmarks.add(new String[] {form.get("bookmark_name"), form.get("bookmark_desc"),
                        session.current.docId()});
                html(exchange, "<html><body>ok</body></html>");
            }
            case "bookmarks.list.action" -> {
                StringBuilder html = new StringBuilder("<html><body>");
                for (int i = 0; i < session.bookmarks.size(); i++) {
                    String[] b = session.bookmarks.get(i);
                    html.append("<div class=\"el_wall_btn\"><div name=\"bookmark_name\">").append(b[0])
                            .append("</div><div name=\"bookmark_desc\">").append(b[1])
                            .append("</div><a class=\"we_id_bookmark_link\" href=\"opendocumentlink.action?docid=")
                            .append(b[2]).append("&amp;favid=").append(FAVORITE).append("\">öffnen</a>")
                            .append("<a id=\"we_id_bookmark_edit_").append(i + 1)
                            .append("\" href=\"javascript:bwe.bookmarks.editByID(").append(i + 1)
                            .append(")\">bearbeiten</a></div>");
                }
                html(exchange, html.append("</body></html>").toString());
            }
            case "savedSelection.fetchAddDialog.action" -> html(exchange, "<html><body><form>" + tokenFields(session)
                    + "</form></body></html>");
            case "savedSelection.add.action" -> {
                if (!strutsOk(session, form)) {
                    html(exchange, "<html><body>Ungültiges Token</body></html>");
                    return;
                }
                session.savedSearches.add(new String[] {form.get("selection_name"), form.get("selection_desc"),
                        encode(session.lastFilter)});
                html(exchange, "<html><body>ok</body></html>");
            }
            case "savedSelection.list.action" -> {
                session.strutsTokens.removeAll(session.listTokens);
                session.listTokens.clear();
                StringBuilder html = new StringBuilder("<html><body>");
                for (int i = 0; i < session.savedSearches.size(); i++) {
                    String[] s = session.savedSearches.get(i);
                    html.append("<div class=\"el_wall_btn we-saved-selection\"><div name=\"we_id_selection_name\">")
                            .append(s[0]).append("</div><div name=\"selection_desc\">").append(s[1])
                            .append("</div><form action=\"/betaview/executeSavedSelection.action?ssID=").append(i + 1)
                            .append("\">").append(listTokenFields(session)).append(hidden("ssIDForm",
                                    String.valueOf(i + 1))).append(hidden("ssParaMode", "ja"))
                            .append("<input type=\"submit\" name=\"go\" value=\"Ausführen\"></form></div>");
                }
                html(exchange, html.append("</body></html>").toString());
            }
            case "getDBBookmarksJSON.json.action" -> {
                StringBuilder json = new StringBuilder("{\"dbbookmarks\":[");
                for (int i = 0; i < session.openDocs.size(); i++) {
                    Doc doc = session.openDocs.get(i);
                    json.append(i == 0 ? "" : ",").append("{\"fav\":\"<docbrowsertab>\",\"link\":\"docid=")
                            .append(doc.docId()).append("&favid=").append(FAVORITE).append("\",\"linkID\":\"")
                            .append(linkId(doc)).append("\",\"name\":\"").append(doc.title())
                            .append("\",\"description\":\"").append(doc.timestamp()).append("\"}");
                }
                send(exchange, 200, "application/json", json.append("]}").toString());
            }
            case "closeSingleDocument.action" -> {
                session.openDocs.removeIf(doc -> linkId(doc).equals(query.get("linkID")));
                if (session.current != null && !session.openDocs.contains(session.current)) {
                    session.current = null;
                }
                html(exchange, "<html><body>ok</body></html>");
            }
            case "closeAllDocuments.action" -> {
                session.openDocs.clear();
                session.current = null;
                html(exchange, "<html><body>ok</body></html>");
            }
            case "document.notes.list.action" -> html(exchange, session.current.title().startsWith("Tagesabschluss")
                    ? "<html><body><div class=\"we_note_text\">Bitte bis Freitag prüfen</div></body></html>"
                    : "<html><body><div id=\"we_id_doc_notes_container_content\" data-counttotal=\"0\"></div>"
                    + "</body></html>");
            case "holdhide.list.action" -> send(exchange, 200, "application/json", "{\"holdhide\":[]}");
            case "document.search.action" -> {
                String needle = form.getOrDefault("searchString", "");
                StringBuilder hits = new StringBuilder("<html><body><ul>");
                List<String> pages = session.current.pages();
                for (int i = 0; i < pages.size(); i++) {
                    for (String line : pages.get(i).split("\n")) {
                        if (line.toLowerCase(java.util.Locale.ROOT).contains(needle.toLowerCase(java.util.Locale.ROOT))) {
                            hits.append("<li>Seite ").append(i + 1).append(": ").append(line.trim()).append("</li>");
                        }
                    }
                }
                html(exchange, hits.append("</ul></body></html>").toString());
            }
            case "printDialog.action" -> html(exchange, "<html><body><div class=\"modal-body\">Drucker: Etage 3, "
                    + session.current.pages().size() + " Seiten</div></body></html>");
            default -> send(exchange, 404, "text/plain", "unbekannt: " + action);
        }
    }

    private void openDoc(HttpExchange exchange, Session session, Doc doc) throws IOException {
        if (!session.openDocs.contains(doc)) {
            session.openDocs.add(doc);
        }
        session.current = doc;
        session.currentPage = 1;
        StringBuilder html = new StringBuilder("<html><body><ul id=\"we_id_docbrowser_tabs\">");
        for (Doc open : session.openDocs) {
            html.append("<li").append(open == doc ? " class=\"active\"" : "").append("><div class=\"el_tab_content\">")
                    .append("<a href=\"opendocumentlink.action?docid=").append(open.docId()).append("&amp;favid=")
                    .append(FAVORITE).append("\"><span class=\"el_tab_element\">").append(open.timestamp())
                    .append("</span><span class=\"el_tab_element\">").append(open.title()).append("</span></a>")
                    .append("<button class=\"el_tab_close\" id=\"we_id_close_btn_").append(linkId(open))
                    .append("\" onclick=\"bwe.ajax('closeSingleDocument.action?linkID=").append(linkId(open))
                    .append("')\">x</button></div></li>");
        }
        html.append("</ul><input type=\"hidden\" id=\"we-documentid\" value=\"").append(doc.docId()).append("\">")
                .append("<input type=\"hidden\" id=\"numberPages\" value=\"").append(doc.pages().size()).append("\">")
                .append("<div id=\"we_id_docprops_headline\">").append(doc.title()).append("</div>")
                .append("<div class=\"el_panel_info\"><div class=\"row\"><span class=\"el_label_desc\">Jobname</span>")
                .append("<span class=\"el_label_value\">").append(doc.jobName()).append("</span></div>")
                .append("<div class=\"row\"><span class=\"el_label_desc\">Erstellt</span><span class=\"el_label_value\">")
                .append(doc.timestamp()).append("</span></div></div>")
                .append("<form id=\"we_id_doc_navigation_form\">").append(tokenFields(session))
                .append("</form></body></html>");
        html(exchange, html.toString());
    }

    private static String linkId(Doc doc) {
        return "L" + doc.docId();
    }

    private Doc byId(String docId) {
        return docs.stream().filter(doc -> doc.docId().equals(docId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unbekanntes Dokument " + docId));
    }

    private List<Doc> filter(Map<String, String> form) {
        boolean byDate = "date".equals(form.get("lastdate"));
        String from = form.getOrDefault("datefrom", "");
        String to = form.getOrDefault("dateto", "");
        String title = form.getOrDefault("TITLE", "").toLowerCase(java.util.Locale.ROOT);
        java.util.function.Predicate<Doc> relative = relative(form);
        return docs.stream()
                .filter(doc -> matches(form.get("JOBNAME"), doc.jobName()))
                .filter(doc -> matches(form.get("FORM"), doc.form()))
                .filter(doc -> matches(form.get("EXTENSION"), doc.extension()))
                .filter(doc -> matches(form.get("REPORT"), doc.report()))
                .filter(doc -> matches(form.get("RECI"), doc.recipient()))
                .filter(doc -> title.isEmpty() || (title.contains("*") ? matches(title, doc.title())
                        : doc.title().toLowerCase(java.util.Locale.ROOT).contains(title)))
                .filter(doc -> !byDate || within(doc.date(), from, to))
                .filter(doc -> byDate || relative.test(doc))
                .toList();
    }

    /** Der relative Zeitraum des Formulars gegen {@link #now}; ohne {@code now} passt alles. */
    private java.util.function.Predicate<Doc> relative(Map<String, String> form) {
        java.time.LocalDateTime at = now;
        if (at == null) {
            return doc -> true;
        }
        java.time.LocalDate today = at.toLocalDate();
        String kind = form.getOrDefault("lastsel", "");
        if ("today".equals(kind) || "yesterday".equals(kind) || "last7days".equals(kind)) {
            java.time.LocalDate first = "today".equals(kind) ? today
                    : "yesterday".equals(kind) ? today.minusDays(1) : today.minusDays(6);
            java.time.LocalDate last = "yesterday".equals(kind) ? today.minusDays(1) : today;
            return doc -> {
                java.time.LocalDate date = java.time.LocalDate.parse(doc.date(), DAY);
                return !date.isBefore(first) && !date.isAfter(last);
            };
        }
        if ("individual".equals(kind)) {
            long amount = Long.parseLong(form.getOrDefault("lasthoursdaysvalue", "0").strip());
            java.time.temporal.ChronoUnit unit = switch (form.getOrDefault("timeunit", "days")) {
                case "hours" -> java.time.temporal.ChronoUnit.HOURS;
                case "minutes" -> java.time.temporal.ChronoUnit.MINUTES;
                default -> java.time.temporal.ChronoUnit.DAYS;
            };
            java.time.LocalDateTime since = at.minus(amount, unit);
            return doc -> {
                java.time.LocalDateTime stamp = java.time.LocalDateTime.parse(doc.timestamp(),
                        java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"));
                return !stamp.isBefore(since) && !stamp.isAfter(at);
            };
        }
        return doc -> true;
    }

    /** Platzhalter wie der Server: {@code *} steht für beliebig viele Zeichen; ohne Angabe passt alles. */
    private static boolean matches(String pattern, String value) {
        if (pattern == null || pattern.isBlank() || "*".equals(pattern.strip())) {
            return true;
        }
        List<String> parts = new ArrayList<>();
        for (String part : pattern.strip().split("\\*", -1)) {
            List<String> single = new ArrayList<>();
            for (String piece : part.split("%", -1)) {
                single.add(piece.isEmpty() ? "" : java.util.regex.Pattern.quote(piece));
            }
            parts.add(String.join(".", single));
        }
        return java.util.regex.Pattern.compile(String.join(".*", parts), java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(value).matches();
    }

    /** Ob {@code date} (TT.MM.JJJJ) im Bereich liegt; leere Grenzen sind offen. */
    private static boolean within(String date, String from, String to) {
        String key = sortable(date);
        return (from.isBlank() || key.compareTo(sortable(from)) >= 0) && (to.isBlank() || key.compareTo(sortable(to)) <= 0);
    }

    private static String sortable(String date) {
        String[] parts = date.strip().split("\\.");
        return parts.length == 3 ? parts[2] + parts[1] + parts[0] : date;
    }

    private String resultPage(List<Doc> found) {
        if (generations) {
            return generationPage(found);
        }
        StringBuilder html = new StringBuilder("<html><body><table id=\"resulttable\"><thead><tr><th>Erstellt</th>"
                + "<th>Titel</th><th>Jobname</th><th>Form</th>" + (extended ? "<th>Report</th><th>Empfänger</th>" : "")
                + "<th>Seiten</th></tr></thead><tbody>");
        int shown = Math.min(found.size(), pageLimit);
        for (int i = 0; i < shown; i++) {
            Doc doc = found.get(i);
            html.append("<tr><td><a href=\"#\" onclick=\"javascript:bwe.result.openDocument('open.action?index=")
                    .append(i).append("&amp;source=resulttable');\">").append(doc.timestamp()).append("</a></td><td>")
                    .append(doc.title()).append("</td><td>").append(doc.jobName()).append("</td><td>")
                    .append(doc.form()).append("</td><td>");
            if (extended) {
                html.append(doc.report()).append("</td><td>").append(doc.recipient()).append("</td><td>");
            }
            html.append(doc.pages().size()).append("</td></tr>");
        }
        html.append("</tbody></table>");
        if (shown < found.size()) {
            html.append("<div class=\"el_pagination\"><span>Treffer 1 - ").append(shown).append(" von ")
                    .append(found.size()).append("</span> <a href=\"showResult.action?page=2\">weiter</a></div>");
        }
        return html.append("</body></html>").toString();
    }

    /** Die Trefferliste als Generationen: Datum, Uhrzeit, Form, Extension, Report, Jobname, Seiten. */
    private String generationPage(List<Doc> found) {
        StringBuilder html = new StringBuilder("<html><body><table id=\"resulttable\"><thead><tr><th>Datum</th>"
                + "<th>Uhrzeit</th><th>Form</th><th>Extension</th><th>Report</th><th>Jobname</th><th>Seiten</th></tr>"
                + "</thead><tbody>");
        int shown = Math.min(found.size(), pageLimit);
        for (int i = 0; i < shown; i++) {
            Doc doc = found.get(i);
            html.append("<tr><td><a href=\"#\" onclick=\"javascript:bwe.result.openDocument('open.action?index=")
                    .append(i).append("&amp;source=resulttable');\">").append(doc.date()).append("</a></td><td>")
                    .append(doc.time()).append("</td><td>").append(doc.form()).append("</td><td>")
                    .append(doc.extension()).append("</td><td>").append(doc.report()).append("</td><td>")
                    .append(doc.jobName()).append("</td><td>").append(doc.pages().size()).append("</td></tr>");
        }
        html.append("</tbody></table>");
        // Der Zähltext steht immer da, der Blätterverweis nur, wenn nicht alles auf die Seite passt.
        html.append("<div class=\"el_pagination\"><span>Treffer 1 - ").append(shown).append(" von ")
                .append(found.size()).append("</span>");
        if (shown < found.size()) {
            html.append(" <a href=\"showResult.action?page=2\">weiter</a>");
        }
        return html.append("</div></body></html>").toString();
    }

    /**
     * Die Auswahlmaske des Favoriten mit den Feldern, die das Formular {@code result.action} nimmt (erfundene
     * Beschriftungen, Feldnamen wie im Protokollcode).
     */
    private String selectPage(Session session) {
        return "<html><body><form action=\"result.action\">" + tokenFields(session)
                + "<table>"
                + "<tr><td>Zeitraum</td><td>"
                + "<label><input type=\"radio\" name=\"lastsel\" value=\"last7days\" checked>Letzte 7 Tage</label>"
                + "<label><input type=\"radio\" name=\"lastsel\" value=\"today\">Heute</label>"
                + "<label><input type=\"radio\" name=\"lastsel\" value=\"yesterday\">Gestern</label>"
                + "<label><input type=\"radio\" name=\"lastsel\" value=\"individual\">Individuell</label></td></tr>"
                + "<tr><td>Letzte</td><td><input name=\"lasthoursdaysvalue\" value=\"60\"></td></tr>"
                + "<tr><td>Einheit</td><td><select name=\"timeunit\"><option value=\"days\" selected>Tage</option>"
                + "<option value=\"hours\">Stunden</option><option value=\"minutes\">Minuten</option></select></td></tr>"
                + "<tr><td>Von</td><td><input name=\"datefrom\" title=\"Datum von\"><input name=\"timefrom\" "
                + "title=\"Uhrzeit von\"></td></tr>"
                + "<tr><td>Bis</td><td><input name=\"dateto\" title=\"Datum bis\"><input name=\"timeto\" "
                + "title=\"Uhrzeit bis\"></td></tr>"
                + field("FORM", "Form") + field("EXTENSION", "Extension") + field("REPORT", "Report")
                + field("JOBNAME", "Jobname") + field("FOLDER", "Ordner") + field("TAB", "Reiter")
                + field("TITLE", "Titel") + field("RECI", "Empfänger")
                + "<tr><td>Online</td><td><select name=\"ONLINE\"><option value=\"\">alle</option><option "
                + "value=\"JA\">ja</option><option value=\"NEIN\">nein</option></select></td></tr>"
                + "<tr><td>Verarbeitung</td><td><select name=\"PROCESS\"><option value=\"\">alle</option><option "
                + "value=\"LIST\">Liste</option><option value=\"REPORT\">Report</option></select></td></tr>"
                + "<tr><td>Listenstatus</td><td><select name=\"LGRSTAT\"><option value=\"\">alle</option>"
                + "<option value=\"H\">H</option><option value=\"C\">C</option><option value=\"N\">N</option>"
                + "<option value=\"T\">T</option></select></td></tr>"
                + "</table><input type=\"submit\" value=\"Suchen\"></form></body></html>";
    }

    private static String field(String name, String label) {
        return "<tr><td><label for=\"f_" + name + "\">" + label + "</label></td><td><input id=\"f_" + name
                + "\" name=\"" + name + "\" value=\"*\"></td></tr>";
    }

    private String loginForm(Session session) {
        return "<html><body><form action=\"login.action\" method=\"post\">" + tokenFields(session)
                + hidden("newpasswordmode", "false") + hidden("favoriteID", "")
                + "<input name=\"userName\"><input type=\"password\" name=\"password\"></form></body></html>";
    }

    private String tokenFields(Session session) {
        String token = "T" + counter.incrementAndGet();
        session.strutsTokens.add(token);
        return hidden("struts.token.name", "token") + hidden("token", token);
    }

    private String listTokenFields(Session session) {
        String fields = tokenFields(session);
        session.listTokens.add("T" + counter.get());
        return fields;
    }

    /** Kennung eines gemerkten Dokuments, das auf dem Server offline ist. */
    public static final String OFFLINE_DOC = "OFFLINE1";

    /** Name einer gespeicherten Suche, deren Layout auf dem Server fehlt. */
    public static final String BROKEN_LAYOUT = "Altes Layout";

    /** Ein Struts-Token gilt genau einmal. */
    private static boolean strutsOk(Session session, Map<String, String> form) {
        String name = form.get("struts.token.name");
        return name != null && session.strutsTokens.remove(form.getOrDefault(name, ""));
    }

    private static boolean csrfOk(Session session, Map<String, String> query, Map<String, String> form) {
        if (session.csrf.equals(query.get("csrfToken")) || session.csrf.equals(form.get("csrfToken"))) {
            return true;
        }
        // Formulare mit Struts-Token schicken kein CSRF-Token mit (wie im Browser).
        return form.containsKey("struts.token.name");
    }

    private static String hidden(String name, String value) {
        return "<input type=\"hidden\" name=\"" + name + "\" value=\"" + value + "\">";
    }

    private static String row(String label, String value) {
        return "<div class=\"row\"><span class=\"el_label_desc\">" + label + "</span><span class=\"el_label_value\">"
                + value + "</span></div>";
    }

    private Session session(HttpExchange exchange) {
        String cookie = exchange.getRequestHeaders().getFirst("Cookie");
        if (cookie != null) {
            for (String part : cookie.split(";")) {
                String[] pair = part.trim().split("=", 2);
                if (pair.length == 2 && pair[0].equals("JSESSIONID") && sessions.containsKey(pair[1])) {
                    return sessions.get(pair[1]);
                }
            }
        }
        String id = UUID.randomUUID().toString();
        Session created = new Session();
        sessions.put(id, created);
        exchange.getResponseHeaders().add("Set-Cookie", "JSESSIONID=" + id + "; Path=/betaview; HttpOnly");
        return created;
    }

    private static Map<String, String> parse(String raw) {
        Map<String, String> result = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return result;
        }
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            String[] parts = pair.split("=", 2);
            result.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "");
        }
        return result;
    }

    private static String encode(Map<String, String> form) {
        StringBuilder out = new StringBuilder();
        form.forEach((key, value) -> out.append(out.length() == 0 ? "" : "&")
                .append(java.net.URLEncoder.encode(key, StandardCharsets.UTF_8)).append('=')
                .append(java.net.URLEncoder.encode(value, StandardCharsets.UTF_8)));
        return out.toString();
    }

    private static void redirect(HttpExchange exchange, String location) throws IOException {
        exchange.getResponseHeaders().add("Location", location);
        exchange.sendResponseHeaders(302, -1);
    }

    private static void html(HttpExchange exchange, String html) throws IOException {
        send(exchange, 200, "text/html;charset=UTF-8", html);
    }

    private static void send(HttpExchange exchange, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }
}
