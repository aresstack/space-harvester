package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.app.runtime.ModelBudget;
import com.aresstack.spaceharvester.application.snapshot.PageKey;

import java.util.List;
import java.util.Objects;

/**
 * Die Trefferliste der Suche, die der Benutzer gerade vor sich hat (Angelo 02.12.2026): Mit eingeschalteter
 * Seiten-Pille geht sie an den Chat, wie sonst die offene Seite. Nur Bezüge (Titel, Quelle, Space, Kennung), nie
 * Seitentexte und nie gekürzte Seiten: Eine Seite liest das Modell bei Bedarf mit {@value ChatTools#READ} vollständig.
 *
 * @param query   der gesuchte Text
 * @param area    der Bereich der Suche, leer für alle Wissensquellen
 * @param entries die Treffer in der gezeigten Reihenfolge
 */
public record SearchHits(String query, String area, List<Entry> entries) {

    /** Ein Treffer: Seite, Titel, Name der Quelle, Space und, bei einem Anhangstreffer, der Anhang. */
    public record Entry(PageKey key, String title, String source, String space, String attachment) {
        public Entry {
            Objects.requireNonNull(key, "key");
        }
    }

    /** Kopf der Trefferliste in der Systemnachricht. */
    static final String HEAD = "Offene Suche: Der Benutzer hat diese Trefferliste der Suche in der App vor sich. Die "
            + "Seiten stehen hier nur als Bezug, ohne Text; lies eine Seite mit " + ChatTools.READ + " und ihrer "
            + "Kennung vollständig, bevor du dich auf ihren Inhalt stützt.";

    public SearchHits {
        query = query == null ? "" : query;
        area = area == null ? "" : area;
        entries = entries == null ? List.of() : List.copyOf(entries);
    }

    /** Die Seiten der Treffer, damit das Modell sie lesen darf: Was der Benutzer sieht, sieht der Bot. */
    public List<PageKey> keys() {
        return entries.stream().map(Entry::key).toList();
    }

    /**
     * Die Liste als Block für die Systemnachricht, höchstens {@code room} Einheiten ({@link ModelBudget}). Jeder Treffer
     * steht ganz oder gar nicht da; passen nicht alle, nennt die letzte Zeile, wie viele fehlen. {@code null}, wenn
     * nicht einmal der Kopf passt.
     */
    public String format(int room) {
        StringBuilder head = new StringBuilder("\n\n").append(HEAD).append("\nSuche: „").append(oneLine(query))
                .append('“');
        if (!area.isBlank()) {
            head.append(" in ").append(oneLine(area));
        }
        head.append(", ").append(entries.size()).append(" Treffer").append(':');
        String tailReserve = "\n… und 99999 weitere Treffer, zu viele für die Anfrage.";
        long used = units(head) + units(tailReserve);
        if (used > room) {
            return null;
        }
        StringBuilder text = new StringBuilder(head);
        int listed = 0;
        for (Entry entry : entries) {
            String line = line(listed + 1, entry);
            long cost = units(line);
            if (used + cost > room) {
                break;
            }
            text.append(line);
            used += cost;
            listed++;
        }
        if (listed < entries.size()) {
            text.append("\n… und ").append(entries.size() - listed).append(" weitere Treffer, zu viele für die Anfrage.");
        }
        return text.toString();
    }

    private static String line(int number, Entry entry) {
        StringBuilder line = new StringBuilder("\n").append(number).append(". ")
                .append(entry.title() == null || entry.title().isBlank() ? entry.key().pageId() : oneLine(entry.title()));
        if (entry.attachment() != null && !entry.attachment().isBlank()) {
            line.append(" (Treffer im Anhang „").append(oneLine(entry.attachment())).append("“)");
        }
        if (entry.source() != null && !entry.source().isBlank()) {
            line.append(" – ").append(oneLine(entry.source()));
        }
        if (entry.space() != null && !entry.space().isBlank()) {
            line.append(" › ").append(oneLine(entry.space()));
        }
        return line.append(" – Kennung: ").append(ChatTools.ref(entry.key())).toString();
    }

    private static long units(CharSequence text) {
        String value = text.toString();
        return ModelBudget.units(value, 0, value.length());
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }
}
