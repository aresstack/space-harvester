package com.aresstack.spaceharvester.deck.betaview.http;

import com.aresstack.spaceharvester.deck.betaview.Bookmark;
import com.aresstack.spaceharvester.deck.betaview.DocumentTab;
import com.aresstack.spaceharvester.deck.betaview.InfoLine;
import com.aresstack.spaceharvester.deck.betaview.NameAndDescription;
import com.aresstack.spaceharvester.deck.betaview.OpenedDocument;
import com.aresstack.spaceharvester.deck.betaview.ResultTable;
import com.aresstack.spaceharvester.deck.betaview.SavedSearch;
import com.aresstack.spaceharvester.deck.betaview.SelectionMask;
import com.fasterxml.jackson.jr.ob.JSON;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;

/**
 * Liest die Seiten des BetaView-Servers. Jede Regel stammt aus MainframeMate ({@code HiddenInputExtractor},
 * {@code AppContextCsrfTokenParser}, {@code HtmlResultsTableModel}, {@code DocumentTabParser},
 * {@code DocumentPreviewPanel}, {@code SidebarPanel}, {@code BetaViewDocumentTab}, {@code BetaViewDocumentTabManager}),
 * dort gegen den echten Server erprobt; hier nur ohne Swing zusammengefasst.
 */
final class BetaViewHtml {

    private static final Pattern HIDDEN_INPUT = Pattern.compile(
            "<input\\s+[^>]*type\\s*=\\s*['\"]hidden['\"][^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME = Pattern.compile("name\\s*=\\s*['\"]([^'\"]+)['\"]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern VALUE = Pattern.compile("value\\s*=\\s*['\"]([^'\"]*)['\"]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CSRF = Pattern.compile(
            "\"csrfToken\"\\s*:\\s*\\{\\s*\"field\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"name\"\\s*:\\s*\"([^\"]+)\"\\s*,"
                    + "\\s*\"value\"\\s*:\\s*\"([^\"]+)\"\\s*\\}", Pattern.CASE_INSENSITIVE);
    private static final Pattern ACTION_IN_SCRIPT = Pattern.compile("['\"]([^'\"]+\\.action[^'\"]*)['\"]");
    private static final Pattern LINK_ID = Pattern.compile("closeSingleDocument\\.action\\?linkID=([A-F0-9]+)");
    private static final Pattern DOC_ID = Pattern.compile("docid=([A-F0-9]+)");
    private static final Pattern FAV_ID = Pattern.compile("favid=([A-Za-z0-9]+)");
    private static final Pattern EXECUTE_BY_ID = Pattern.compile("executeByID\\((\\d+)\\)");
    private static final Pattern EDIT_BY_ID = Pattern.compile("editByID\\((\\d+)\\)");

    private BetaViewHtml() {
    }

    /** Alle versteckten Felder ({@code <input type="hidden">}) mit Name und Wert, in Reihenfolge. */
    static Map<String, String> hiddenInputs(String html) {
        Map<String, String> result = new LinkedHashMap<>();
        if (html == null) {
            return result;
        }
        Matcher inputs = HIDDEN_INPUT.matcher(html);
        while (inputs.find()) {
            String tag = inputs.group();
            String name = first(NAME, tag);
            if (name == null) {
                continue;
            }
            String value = first(VALUE, tag);
            result.put(name, value == null ? "" : value);
        }
        return result;
    }

    /**
     * Die sichtbaren Felder der Auswahlmaske: Eingabefelder, Auswahllisten und Optionsfelder mit Name, Beschriftung,
     * Vorgabe und Auswahlwerten. Verborgene Felder, Knöpfe und Tokens gehören nicht dazu. Optionsfelder gleichen Namens
     * werden ein Feld mit ihren Werten. Die Beschriftung kommt aus {@code label for}, einem umschließenden
     * {@code label}, {@code title} oder dem Text der Tabellenzelle davor.
     */
    static SelectionMask selectionMask(String favoriteId, String html) {
        Document page = Jsoup.parse(html == null ? "" : html);
        Map<String, SelectionMask.Field> fields = new LinkedHashMap<>();
        for (Element element : page.select("input, select, textarea")) {
            String name = element.attr("name").trim();
            String type = element.is("select") ? "select" : element.is("textarea") ? "text"
                    : element.attr("type").trim().toLowerCase(java.util.Locale.ROOT);
            if (type.isEmpty()) {
                type = "text";
            }
            if (name.isEmpty() || List.of("hidden", "submit", "button", "reset", "image", "password").contains(type)
                    || name.toLowerCase(java.util.Locale.ROOT).contains("token")) {
                continue;
            }
            String label = label(page, element);
            if ("select".equals(type)) {
                List<SelectionMask.Option> options = new ArrayList<>();
                String value = "";
                for (Element option : element.select("option")) {
                    String optionValue = option.hasAttr("value") ? option.attr("value") : option.text();
                    options.add(new SelectionMask.Option(optionValue.trim(), option.text().trim()));
                    if (option.hasAttr("selected")) {
                        value = optionValue.trim();
                    }
                }
                fields.put(name, new SelectionMask.Field(name, label, type, value, options));
            } else if ("radio".equals(type)) {
                SelectionMask.Field known = fields.get(name);
                List<SelectionMask.Option> options = new ArrayList<>(known == null ? List.of() : known.options());
                options.add(new SelectionMask.Option(element.attr("value").trim(), label));
                String value = element.hasAttr("checked") ? element.attr("value").trim()
                        : known == null ? "" : known.value();
                fields.put(name, new SelectionMask.Field(name, groupLabel(element), type, value, options));
            } else if ("checkbox".equals(type)) {
                fields.put(name, new SelectionMask.Field(name, label, type, element.hasAttr("checked")
                        ? element.attr("value").trim() : "", List.of(new SelectionMask.Option(
                        element.attr("value").trim(), label))));
            } else {
                fields.put(name, new SelectionMask.Field(name, label, type, element.is("textarea") ? element.text()
                        .trim() : element.attr("value").trim(), List.of()));
            }
        }
        return new SelectionMask(favoriteId, List.copyOf(fields.values()));
    }

    private static String label(Document page, Element element) {
        String id = element.id();
        if (!id.isEmpty()) {
            Element label = page.selectFirst("label[for=" + id + "]");
            if (label != null && !label.text().isBlank()) {
                return label.text().trim();
            }
        }
        Element wrapping = element.closest("label");
        if (wrapping != null && !wrapping.text().isBlank()) {
            return wrapping.text().trim();
        }
        if (!element.attr("title").isBlank()) {
            return element.attr("title").trim();
        }
        Element cell = element.closest("td");
        Element before = cell == null ? null : cell.previousElementSibling();
        return before == null ? "" : before.text().trim();
    }

    /** Die Beschriftung einer Gruppe von Optionsfeldern: {@code legend} des Rahmens oder die Zelle davor. */
    private static String groupLabel(Element radio) {
        Element fieldset = radio.closest("fieldset");
        Element legend = fieldset == null ? null : fieldset.selectFirst("legend");
        if (legend != null && !legend.text().isBlank()) {
            return legend.text().trim();
        }
        Element cell = radio.closest("td");
        Element before = cell == null ? null : cell.previousElementSibling();
        return before == null ? "" : before.text().trim();
    }

    /** Das CSRF-Token aus dem JSON von {@code getAppContext.action}. */
    static Optional<String> csrfToken(String appContextJson) {
        if (appContextJson == null) {
            return Optional.empty();
        }
        Matcher matcher = CSRF.matcher(appContextJson);
        return matcher.find() ? Optional.of(matcher.group(3)) : Optional.empty();
    }

    /** Ob die Seite die Anmeldemaske ist (Formular an {@code login.action} mit Kennwortfeld). */
    static boolean looksLikeLoginForm(String html) {
        if (html == null || html.isBlank()) {
            return false;
        }
        Document doc = Jsoup.parse(html);
        return doc.selectFirst("form[action*=login.action] input[name=password]") != null;
    }

    /** Die Trefferliste: erste Tabelle, Spalten aus {@code thead th} (sonst aus der ersten Zeile). */
    static ResultTable resultTable(String html) {
        if (html == null || html.isBlank()) {
            return ResultTable.empty();
        }
        Document page = Jsoup.parse(html);
        Element table = page.selectFirst("table");
        if (table == null) {
            return ResultTable.empty();
        }
        List<String> columns = new ArrayList<>();
        Elements headers = table.select("thead th");
        if (headers.isEmpty()) {
            Element firstRow = table.selectFirst("tbody tr");
            if (firstRow != null) {
                firstRow.select("td").forEach(cell -> columns.add(cell.text().trim()));
            }
        } else {
            headers.forEach(header -> columns.add(header.text().trim()));
        }
        List<ResultTable.Row> rows = new ArrayList<>();
        for (Element tr : table.select("tbody tr")) {
            Elements cells = tr.select("td");
            if (cells.isEmpty()) {
                continue;
            }
            List<String> values = new ArrayList<>();
            for (int i = 0; i < cells.size() && i < columns.size(); i++) {
                Element cell = cells.get(i);
                Element link = cell.selectFirst("a");
                values.add((link != null ? link.text() : cell.text()).trim());
            }
            String action = "";
            Element link = tr.selectFirst("a");
            if (link != null) {
                String onclick = link.attr("onclick");
                String found = onclick.isEmpty() ? null : first(ACTION_IN_SCRIPT, onclick);
                if (found == null && !link.attr("href").isEmpty()) {
                    found = link.attr("href");
                }
                if (found != null) {
                    action = Parser.unescapeEntities(found, false).trim();
                }
            }
            rows.add(new ResultTable.Row(values, action));
        }
        return new ResultTable(columns, rows, moreHints(page));
    }

    /** Blätterverweise und Zähltexte, etwa „weiter“, „Seite 1 von 3“ oder „500 von 1.234 Treffern“. */
    private static final Pattern MORE_TEXT = Pattern.compile(
            "(?iu)\\b(weiter|nächste|naechste|next|mehr|more|seite\\s*\\d+|page\\s*\\d+)\\b|\\d+\\s*(von|of|/)\\s*\\d"
                    + "|\\d+\\s*(treffer|dokumente|ergebnisse|hits|results|documents)|[»›]");

    /**
     * Was die Ergebnisseite außerhalb der Trefferliste über weitere Treffer sagt: kurze Texte, die nach Blättern oder
     * Zählen aussehen, ohne die Tabelle selbst. Wie das echte BetaView blättert, ist nicht belegt; deshalb wird nur
     * weitergegeben, nicht gedeutet.
     */
    static List<String> moreHints(Document page) {
        Element body = page.body();
        if (body == null) {
            return List.of();
        }
        Element rest = body.clone();
        Element ownTable = rest.selectFirst("table");
        if (ownTable != null) {
            ownTable.remove();
        }
        rest.select("script, style, form").remove();
        java.util.LinkedHashSet<String> hints = new java.util.LinkedHashSet<>();
        for (Element element : rest.getAllElements()) {
            if (!element.ownText().isBlank() || element.is("a")) {
                String text = element.is("a") ? element.text().trim() : element.ownText().trim();
                if (!text.isEmpty() && text.length() <= HINT_MAX && MORE_TEXT.matcher(text).find()) {
                    hints.add(text);
                }
            }
        }
        return List.copyOf(hints);
    }

    /** Länger ist kein Blätter- oder Zähltext mehr, sondern Fließtext der Seite. */
    private static final int HINT_MAX = 120;

    /** Die Reiter des Dokumentbrowsers ({@code #we_id_docbrowser_tabs li}). */
    static List<DocumentTab> documentTabs(String html) {
        List<DocumentTab> tabs = new ArrayList<>();
        if (html == null || html.isEmpty()) {
            return tabs;
        }
        for (Element li : Jsoup.parse(html).select("#we_id_docbrowser_tabs li")) {
            Element content = li.selectFirst(".el_tab_content");
            Element link = content == null ? null : content.selectFirst("a");
            if (link == null) {
                continue;
            }
            String href = link.attr("href").trim();
            Elements parts = content.select(".el_tab_element");
            String timestamp = parts.size() > 0 ? parts.get(0).text().trim() : "";
            String title = parts.size() > 1 ? parts.get(1).text().trim() : "";
            String linkId = "";
            Element close = content.selectFirst("button.el_tab_close");
            if (close != null) {
                linkId = orEmpty(first(LINK_ID, close.attr("onclick")));
                if (linkId.isEmpty() && close.id().startsWith("we_id_close_btn_")) {
                    linkId = close.id().substring("we_id_close_btn_".length());
                }
            }
            tabs.add(new DocumentTab(orEmpty(first(DOC_ID, href)), orEmpty(first(FAV_ID, href)), linkId, title,
                    timestamp, Parser.unescapeEntities(href, false).trim(), li.hasClass("active")));
        }
        return tabs;
    }

    /**
     * Ein geöffnetes Dokument: Reiter, Seitenzahl ({@code #numberPages}), Kennung ({@code #we-documentid}) und die
     * Kurzinfo. Ohne aktiven Reiter steht das Dokument unter der Aktion, mit der es geöffnet wurde.
     */
    static OpenedDocument openedDocument(String html, String action, String fallbackTitle) {
        Document doc = Jsoup.parse(html == null ? "" : html);
        List<DocumentTab> tabs = documentTabs(html);
        DocumentTab active = tabs.stream().filter(DocumentTab::active).findFirst()
                .orElseGet(() -> new DocumentTab("", "", "", fallbackTitle, "", action, true));
        if (!tabs.contains(active)) {
            tabs.add(active);
        }
        Element docIdField = doc.selectFirst("#we-documentid");
        String documentId = docIdField == null ? "" : docIdField.attr("value").trim();
        int pages = 1;
        Element numberPages = doc.selectFirst("#numberPages");
        if (numberPages != null) {
            try {
                pages = Integer.parseInt(numberPages.attr("value").trim());
            } catch (NumberFormatException ignored) {
                pages = 1;
            }
        }
        Element headlineElement = doc.selectFirst("#we_id_docprops_headline");
        List<InfoLine> info = new ArrayList<>();
        if (!documentId.isEmpty()) {
            info.add(new InfoLine("Dokument-ID", documentId));
        }
        info.add(new InfoLine("Seiten", String.valueOf(Math.max(1, pages))));
        for (Element row : doc.select(".el_panel_info .row")) {
            Elements labels = row.select(".el_label_desc");
            Elements values = row.select(".el_label_value");
            for (int i = 0; i < Math.min(labels.size(), values.size()); i++) {
                InfoLine line = new InfoLine(labels.get(i).text(), values.get(i).text());
                if (!line.label().isEmpty() || !line.value().isEmpty()) {
                    info.add(line);
                }
            }
        }
        Element block = doc.selectFirst("#we_id_document_info");
        if (block != null) {
            for (Element row : block.select("div.row")) {
                Elements cols = row.select("div[class*=col]");
                if (cols.size() >= 2) {
                    InfoLine line = new InfoLine(cols.get(0).text(), cols.get(1).text());
                    if (!line.label().isEmpty() || !line.value().isEmpty()) {
                        info.add(line);
                    }
                }
            }
        }
        return new OpenedDocument(active, tabs, pages, headlineElement == null ? "" : headlineElement.text(), info);
    }

    /**
     * Text einer Seite aus dem JSON von {@code document.page.get.action}: das Feld {@code "text"} ist eine Liste von
     * Zeilen. Ohne dieses Feld kommt die Antwort unverändert zurück (wie in MainframeMate).
     */
    static String pageText(String json) {
        if (json == null) {
            return "";
        }
        // Der echte Server packt die Zeilen in {"messages":[],"payload":{"docId":…,"text":[…]}}; MainframeMate sucht
        // das erste "text"-Feld, egal wie tief (BetaViewDocumentTab.parsePageText). Rohes JSON zeigen wir nie.
        Object text = textField(jsonObject(json));
        if (text instanceof String plain) {
            return plain.replace("\r", "");
        }
        if (!(text instanceof List<?> lines)) {
            return mainframeMatePageText(json);
        }
        StringBuilder out = new StringBuilder();
        for (Object line : lines) {
            out.append(line == null ? "" : String.valueOf(line).replace("\r", "")).append('\n');
        }
        return out.toString();
    }

    /**
     * 1:1 aus MainframeMate ({@code BetaViewDocumentTab.parsePageText}): das erste {@code "text"} im Rohtext, dann das
     * Feld bis {@code ]}, Zeilen an Kommas außerhalb von Anführungszeichen. Greift, wenn die Antwort kein sauberes JSON
     * ist; ohne {@code "text"} bleibt die Antwort wie bei MainframeMate.
     */
    static String mainframeMatePageText(String json) {
        StringBuilder sb = new StringBuilder();
        int textIdx = json.indexOf("\"text\"");
        if (textIdx < 0) {
            return json;
        }
        int arrStart = json.indexOf('[', textIdx);
        if (arrStart < 0) {
            return json;
        }
        int arrEnd = json.indexOf(']', arrStart);
        if (arrEnd < 0) {
            return json;
        }
        String arr = json.substring(arrStart + 1, arrEnd);
        boolean inStr = false;
        boolean esc = false;
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            char c = arr.charAt(i);
            if (esc) {
                switch (c) {
                    case '/' -> line.append('/');
                    case 'n' -> line.append('\n');
                    case 't' -> line.append('\t');
                    case '"' -> line.append('"');
                    case '\\' -> line.append('\\');
                    default -> line.append(c);
                }
                esc = false;
            } else if (c == '\\') {
                esc = true;
            } else if (c == '"') {
                inStr = !inStr;
            } else if (c == ',' && !inStr) {
                sb.append(line).append('\n');
                line.setLength(0);
            } else {
                line.append(c);
            }
        }
        if (line.length() > 0) {
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /** Das erste Feld {@code text} (Liste oder Text), auch in {@code payload} oder tiefer verschachtelt. */
    private static Object textField(Object node) {
        if (node instanceof Map<?, ?> map) {
            Object direct = map.get("text");
            if (direct instanceof List<?> || direct instanceof String) {
                return direct;
            }
            for (Object value : map.values()) {
                Object found = textField(value);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Die gespeicherten Suchen ({@code .el_wall_btn} mit Formular an {@code executeSavedSelection}). */
    static List<SavedSearch> savedSearches(String html) {
        List<SavedSearch> result = new ArrayList<>();
        if (html == null) {
            return result;
        }
        for (Element item : Jsoup.parse(html).select(".el_wall_btn")) {
            Element name = item.selectFirst("[name=we_id_selection_name]");
            if (name == null) {
                continue;
            }
            Element description = item.selectFirst("[name=selection_desc]");
            String action = "";
            String tokenName = "";
            String tokenValue = "";
            Element form = item.selectFirst("form[action*=executeSavedSelection]");
            if (form != null) {
                action = form.attr("action");
                if (action.contains("/")) {
                    action = action.substring(action.lastIndexOf('/') + 1);
                }
                Element tokenNameInput = form.selectFirst("input[name=struts.token.name]");
                if (tokenNameInput != null) {
                    tokenName = tokenNameInput.attr("value");
                    for (Element input : form.select("input")) {
                        if (input.attr("name").equals(tokenName)) {
                            tokenValue = input.attr("value");
                        }
                    }
                }
            }
            if (action.isEmpty()) {
                Element link = item.selectFirst("a[href*=savedSelection]");
                String id = link == null ? null : first(EXECUTE_BY_ID, link.attr("href"));
                if (id != null) {
                    action = "executeSavedSelection.action?ssID=" + id;
                }
            }
            Element idInput = item.selectFirst("input[name=ssIDForm]");
            result.add(new SavedSearch(decoded(name.text()), description == null ? "" : decoded(description.text()),
                    Parser.unescapeEntities(action, false), tokenName, tokenValue,
                    idInput == null ? "" : idInput.attr("value")));
        }
        return result;
    }

    /**
     * Die Felder des Formulars einer gespeicherten Suche, wie der Browser sie beim Absenden schickt: alle benannten
     * Eingaben außer Knöpfen und nicht angehakten Kästchen, in der Reihenfolge der Seite. Gefunden wird das Formular
     * über die Kennung ({@code ssIDForm}) oder die Aktion; leer, wenn es in der Liste fehlt.
     */
    static Map<String, String> savedSearchForm(String html, SavedSearch search) {
        Map<String, String> result = new LinkedHashMap<>();
        if (html == null) {
            return result;
        }
        for (Element form : Jsoup.parse(html).select("form[action*=executeSavedSelection]")) {
            Element idInput = form.selectFirst("input[name=ssIDForm]");
            String id = idInput == null ? "" : idInput.attr("value");
            String action = form.attr("action");
            action = Parser.unescapeEntities(action.substring(action.lastIndexOf('/') + 1), false);
            boolean match = !search.id().isEmpty() ? search.id().equals(id) : action.equals(search.action());
            if (!match) {
                continue;
            }
            for (Element input : form.select("input[name], select[name], textarea[name]")) {
                String type = input.attr("type").toLowerCase(java.util.Locale.ROOT);
                if (type.equals("submit") || type.equals("button") || type.equals("reset") || type.equals("image")
                        || type.equals("file")) {
                    continue;
                }
                if ((type.equals("checkbox") || type.equals("radio")) && !input.hasAttr("checked")) {
                    continue;
                }
                String value;
                if (input.tagName().equals("select")) {
                    Element option = input.selectFirst("option[selected]");
                    option = option == null ? input.selectFirst("option") : option;
                    value = option == null ? "" : option.hasAttr("value") ? option.attr("value") : option.text();
                } else if (input.tagName().equals("textarea")) {
                    value = input.wholeText();
                } else {
                    value = input.attr("value");
                }
                result.put(input.attr("name"), value);
            }
            return result;
        }
        return result;
    }

    /** Manche Namen kommen doppelt kodiert ({@code R&amp;uuml;ck}); jsoup löst nur eine Stufe auf. */
    private static String decoded(String text) {
        return text.indexOf('&') >= 0 && text.indexOf(';') > text.indexOf('&')
                ? Parser.unescapeEntities(text, false) : text;
    }

    /** Die gemerkten Dokumente ({@code .el_wall_btn} mit {@code a.we_id_bookmark_link}). */
    static List<Bookmark> bookmarks(String html) {
        List<Bookmark> result = new ArrayList<>();
        if (html == null) {
            return result;
        }
        for (Element item : Jsoup.parse(html).select(".el_wall_btn")) {
            Element name = item.selectFirst("[name=bookmark_name]");
            if (name == null) {
                continue;
            }
            Element description = item.selectFirst("[name=bookmark_desc]");
            Element link = item.selectFirst("a.we_id_bookmark_link");
            String action = link == null ? "" : Parser.unescapeEntities(link.attr("href").trim(), false);
            int id = -1;
            Element edit = item.selectFirst("a[id^=we_id_bookmark_edit]");
            String found = edit == null ? null : first(EDIT_BY_ID, edit.attr("href"));
            if (found != null) {
                id = Integer.parseInt(found);
            }
            result.add(new Bookmark(name.text(), description == null ? "" : description.text(), action, id));
        }
        return result;
    }

    /**
     * Offene Reiter des Dokumentbrowsers aus dem JSON von {@code getDBBookmarksJSON.json.action}: Einträge mit
     * {@code "fav":"<docbrowsertab>"}.
     */
    static List<DocumentTab> openTabs(String json) {
        List<DocumentTab> result = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return result;
        }
        if (!(jsonObject(json).get("dbbookmarks") instanceof List<?> entries)) {
            return result;
        }
        for (Object item : entries) {
            if (!(item instanceof Map<?, ?> entry) || !"<docbrowsertab>".equals(text(entry, "fav"))) {
                continue;
            }
            String link = text(entry, "link");
            String docId = "";
            String favId = "";
            for (String part : link.split("&")) {
                if (part.startsWith("docid=")) {
                    docId = part.substring(6);
                } else if (part.startsWith("favid=")) {
                    favId = part.substring(6);
                }
            }
            result.add(new DocumentTab(docId, favId, text(entry, "linkID"), text(entry, "name"),
                    text(entry, "description"), "opendocumentlink.action?" + link, false));
        }
        return result;
    }

    /** Ein JSON-Objekt als Map; kein oder kaputtes JSON ergibt eine leere Map. */
    private static Map<String, Object> jsonObject(String json) {
        try {
            Map<String, Object> map = JSON.std.mapFrom(json);
            return map == null ? Map.of() : map;
        } catch (IOException | RuntimeException e) {
            return Map.of();
        }
    }

    private static String text(Map<?, ?> entry, String key) {
        Object value = entry.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    /** Dokumentinformationen ({@code .row} mit {@code .el_label_desc}/{@code .el_label_value}). */
    static List<InfoLine> properties(String html) {
        Document doc = Jsoup.parse(html == null ? "" : html);
        List<InfoLine> lines = new ArrayList<>();
        for (Element row : doc.select(".row")) {
            Elements labels = row.select(".el_label_desc");
            Elements values = row.select(".el_label_value");
            for (int i = 0; i < Math.min(labels.size(), values.size()); i++) {
                InfoLine line = new InfoLine(labels.get(i).text(), values.get(i).text());
                if (!line.label().isEmpty() || !line.value().isEmpty()) {
                    lines.add(line);
                }
            }
            if (labels.isEmpty() && values.isEmpty() && !row.text().isBlank()) {
                lines.add(new InfoLine("", row.text()));
            }
        }
        if (lines.isEmpty() && !doc.text().isBlank()) {
            lines.add(new InfoLine("", doc.text()));
        }
        return lines;
    }

    /**
     * Notizen wie {@code BetaViewDocumentTab.loadNotes} in MainframeMate: die Texte aus {@code .we_note_text},
     * {@code .el_note_content} oder {@code textarea}; ohne solche „Keine Notizen vorhanden.“, wenn der Server 0 zählt,
     * sonst der ganze Text der Antwort.
     */
    static String notes(String html) {
        Document doc = Jsoup.parse(html == null ? "" : html);
        StringBuilder text = new StringBuilder();
        for (Element note : doc.select(".we_note_text, .el_note_content, textarea")) {
            String t = note.text().trim();
            if (!t.isEmpty()) {
                text.append(t).append("\n\n");
            }
        }
        if (text.length() == 0) {
            Element container = doc.selectFirst("#we_id_doc_notes_container_content");
            text.append("0".equals(container != null ? container.attr("data-counttotal") : "0")
                    ? "Keine Notizen vorhanden." : doc.text());
        }
        return text.toString().trim();
    }

    /** Markierte Bereiche wie MainframeMate: die Hold/Hide-Konfiguration, sonst „Keine markierten Bereiche.“. */
    static String markedRanges(String json) {
        String body = json == null ? "" : json;
        return body.contains("\"holdLineIndex\"") ? "Hold/Hide-Konfiguration:\n" + body
                : "Keine markierten Bereiche.";
    }

    /** Der sichtbare Text einer HTML-Antwort (Ergebnis der Volltextsuche). */
    static String plainText(String html) {
        return Jsoup.parse(html == null ? "" : html).text();
    }

    /** Druckinformationen: der Text von {@code .modal-body}, ohne ihn die ganze Antwort (wie MainframeMate). */
    static String printInfo(String html) {
        String body = html == null ? "" : html;
        String text = Jsoup.parse(body).select(".modal-body").text();
        return text.isEmpty() ? body : text;
    }

    /** Vorschlag für ein Lesezeichen ({@code #we_id_bookmark_name}, {@code #we_id_bookmark_desc}). */
    static NameAndDescription bookmarkProposal(String html) {
        Document doc = Jsoup.parse(html == null ? "" : html);
        Element name = doc.selectFirst("#we_id_bookmark_name");
        Element description = doc.selectFirst("#we_id_bookmark_desc");
        return new NameAndDescription(name == null ? "" : name.attr("value"),
                description == null ? "" : description.attr("value"));
    }


    private static String first(Pattern pattern, String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
