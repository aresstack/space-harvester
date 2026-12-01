package com.aresstack.spaceharvester.app.ui;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Prüft ein Werkzeug-Symbol, bevor es in die Sammlung kommt, und baut die Anfrage, mit der die KI eines zeichnet.
 * Ein Symbol ist ein kleines SVG aus einfachen Formen in {@code currentColor}: kein Skript, kein Verweis nach außen,
 * kein Text, kein eingebettetes Bild. Nur so ist ein von der KI gezeichnetes Symbol harmlos und passt sich der Farbe
 * der Karte an.
 */
final class ToolSymbolSvg {

    /** Größter Umfang eines Symbols in Zeichen; ein einfaches Strichsymbol braucht ein paar hundert. */
    static final int MAX_CHARS = 8000;

    /** Erlaubte Elemente: nur einfache Formen. */
    private static final List<String> ELEMENTS = List.of("svg", "g", "path", "circle", "ellipse", "rect", "line",
            "polyline", "polygon");
    private static final Pattern ELEMENT = Pattern.compile("<\\s*([a-zA-Z][a-zA-Z0-9:_-]*)");
    /** Ereignis-Attribute ({@code onload=…}) und alles, was nach außen verweist. */
    private static final Pattern FORBIDDEN = Pattern.compile(
            "\\son[a-z]+\\s*=|href|url\\s*\\(|<!|javascript:|data:|@import", Pattern.CASE_INSENSITIVE);
    private static final Pattern XML_DECLARATION = Pattern.compile("^<\\?xml[^>]*\\?>\\s*");

    static final String SYSTEM = "Du zeichnest kleine Symbole für eine Desktop-Anwendung. Antworte ausschließlich "
            + "mit einem einzigen SVG-Element, ohne Erklärung und ohne Markdown.";

    private ToolSymbolSvg() {
    }

    /** Die Anfrage für ein neues Symbol zu einem Werkzeug. */
    static String prompt(String tool, String label, List<String> avoid) {
        StringBuilder text = new StringBuilder();
        text.append("Zeichne ein Werkzeug-Symbol für das Werkzeug „").append(tool).append("“");
        if (label != null && !label.isBlank()) {
            text.append(" (es zeigt zum Beispiel: „").append(label.strip()).append("“)");
        }
        text.append(".\n");
        text.append("""
                Regeln:
                - <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" \
                stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                - Nur die Elemente path, circle, ellipse, rect, line, polyline, polygon und g.
                - Kein Text, keine Bilder, keine Skripte, keine Verweise, keine Farben außer currentColor.
                - Ein einfaches, gut erkennbares Handwerkszeug als Strichzeichnung, das zur Tätigkeit passt, \
                in der Mitte der Fläche, höchstens zwölf Formen.
                """);
        if (avoid != null && !avoid.isEmpty()) {
            text.append("- Nicht wieder eines dieser vorhandenen Werkzeuge: ").append(String.join(", ", avoid))
                    .append(".\n");
        }
        return text.toString();
    }

    /** Das SVG aus der Antwort der KI (sie schreibt manchmal doch einen Satz oder Codezaun dazu). */
    static String extract(String answer) {
        if (answer == null) {
            throw new IllegalArgumentException("Keine Antwort der KI.");
        }
        int start = answer.indexOf("<svg");
        int end = answer.lastIndexOf("</svg>");
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("Die Antwort der KI enthält kein SVG.");
        }
        return answer.substring(start, end + "</svg>".length());
    }

    /**
     * Prüft ein Symbol und liefert es als UTF-8; wirft {@link IllegalArgumentException} mit dem Grund, wenn es nicht
     * in die Sammlung darf.
     */
    static byte[] check(String svg) {
        byte[] bytes = checkText(svg);
        if (com.aresstack.spaceharvester.mermaid.SvgRenderer.renderToBufferedImageForced(colored(bytes, "#000000"),
                24f) == null) {
            throw new IllegalArgumentException("Das Symbol lässt sich nicht zeichnen.");
        }
        return bytes;
    }

    /** Wie {@link #check}, ohne es probehalber zu zeichnen (beim Laden der schon geprüften Sammlung). */
    static byte[] checkText(String svg) {
        if (svg == null) {
            throw new IllegalArgumentException("Kein SVG.");
        }
        String text = XML_DECLARATION.matcher(svg.strip()).replaceFirst("");
        if (text.length() > MAX_CHARS) {
            throw new IllegalArgumentException("Das Symbol ist zu groß (" + text.length() + " Zeichen).");
        }
        if (!text.startsWith("<svg") || !text.endsWith("</svg>")) {
            throw new IllegalArgumentException("Kein einzelnes SVG-Element.");
        }
        if (!text.contains("viewBox")) {
            throw new IllegalArgumentException("Dem Symbol fehlt die viewBox.");
        }
        if (FORBIDDEN.matcher(text).find()) {
            throw new IllegalArgumentException("Das Symbol enthält Verweise, Skripte oder Ereignisse.");
        }
        var elements = ELEMENT.matcher(text);
        while (elements.find()) {
            String name = elements.group(1).toLowerCase(Locale.ROOT);
            if (!ELEMENTS.contains(name)) {
                throw new IllegalArgumentException("Nicht erlaubtes Element im Symbol: " + name);
            }
        }
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Das Symbol in einer festen Farbe statt {@code currentColor}, quadratisch: Ohne Breite und Höhe am Wurzelelement
     * rechnet Batik die Höhe nicht aus der viewBox, und das Bild wurde doppelt so hoch wie breit.
     */
    static byte[] colored(byte[] svg, String color) {
        String text = new String(svg, StandardCharsets.UTF_8).replace("currentColor", color);
        int root = text.indexOf("<svg");
        int close = text.indexOf('>', root);
        if (root >= 0 && close > root && !ROOT_SIZE.matcher(text.substring(root, close)).find()) {
            text = text.substring(0, root + "<svg".length()) + " width=\"24\" height=\"24\""
                    + text.substring(root + "<svg".length());
        }
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static final Pattern ROOT_SIZE = Pattern.compile("\\s(width|height)\\s*=");
}
