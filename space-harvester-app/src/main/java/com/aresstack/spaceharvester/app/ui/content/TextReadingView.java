package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.reading.ReadingView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Die Leseansicht aus dem gespeicherten Lesetext, für Quellen ohne eigene Leseansicht (Angelo 02.12.2026): Eine als
 * indexiert markierte Datei zeigte in der Suchvorschau nur „Diese Quelle hat keine Leseansicht; der Text steht unter
 * ‚Inhalt‘“, obwohl ihr Text vorlag. Gezeigt wird derselbe ungekürzte Text, den Suche und Chat lesen
 * ({@code Workspace.pageText}): Überschriften als Überschriften, jede Zeile ein Absatz.
 */
final class TextReadingView {

    /** Tiefste Überschriftenebene im HTML. */
    private static final int DEEPEST_HEADING = 6;

    private TextReadingView() {
    }

    /**
     * Die Ansicht {@code without} (ohne Inhalt, etwa {@link ReadingView.Status#UNSUPPORTED}) mit dem Lesetext
     * {@code text} als Inhalt; {@code null}, wenn es keinen Text gibt.
     */
    static ReadingView of(ReadingView without, PageText text) {
        Objects.requireNonNull(without, "without");
        if (text == null || text.text().isBlank()) {
            return null;
        }
        return new ReadingView(without.header(), ReadingView.Status.AVAILABLE, without.version(), html(text), "",
                text.text(), List.of(), without.foreign(), true, without.renderedAt());
    }

    /** Der Text als HTML: Zeilen, an denen ein Abschnitt beginnt, als Überschrift seiner Ebene, sonst Absätze. */
    static String html(PageText text) {
        Map<Integer, Integer> headings = new HashMap<>();
        for (PageText.Section section : text.sections()) {
            headings.putIfAbsent(section.start(), Math.max(1, Math.min(DEEPEST_HEADING, section.level())));
        }
        String body = text.text();
        StringBuilder html = new StringBuilder();
        int at = 0;
        while (at <= body.length()) {
            int end = body.indexOf('\n', at);
            if (end < 0) {
                end = body.length();
            }
            String line = body.substring(at, end).strip();
            if (!line.isEmpty()) {
                Integer level = headings.get(at);
                if (level != null) {
                    String heading = line.replaceFirst("^#{1,6}\\s+", "").replaceFirst("\\s#+$", "");
                    html.append("<h").append(level).append('>').append(escape(heading)).append("</h").append(level)
                            .append('>');
                } else {
                    html.append("<p>").append(escape(line)).append("</p>");
                }
            }
            at = end + 1;
        }
        return html.toString();
    }

    private static String escape(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                case '&' -> escaped.append("&amp;");
                case '"' -> escaped.append("&quot;");
                default -> escaped.append(c);
            }
        }
        return escaped.toString();
    }
}
