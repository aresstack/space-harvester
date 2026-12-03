package com.aresstack.spaceharvester.application.recognition;

import com.aresstack.spaceharvester.document.PdfTextLayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liest die Antwort eines Erkennungsmodells als Textblöcke einer Seite.
 *
 * <p><b>DocTags</b> (Granite-Docling, SmolDocling): Jedes Element beginnt mit vier Positionsmarken
 * {@code <loc_x0><loc_y0><loc_x1><loc_y1>} auf einem Raster von {@value #GRID} je Seitenkante (links oben 0/0, wie
 * {@code DOCTAGS_RESOLUTION} in docling-core), danach der Text bis zum schließenden Element. Tabellen ({@code <otsl>})
 * trennen Zellen mit {@code <fcel>}/{@code <ecel>} und Zeilen mit {@code <nl>}; daraus werden Zeilen mit Leerzeichen
 * zwischen den Zellen. Bilder ({@code <picture>}) ohne Text fallen weg.</p>
 *
 * <p><b>Reiner Text</b> (jedes andere Vision-Modell): ohne Positionsmarken wird jede nicht leere Zeile ein Block, die
 * Blöcke liegen in der Reihenfolge der Antwort gleichmäßig von oben nach unten über die Seite verteilt. Suche und
 * Extraktion finden den Text dann, die Stelle auf der Seite ist aber nur ungefähr.</p>
 */
public final class DocTags {

    /** Rasterweite der Positionsmarken je Seitenkante (docling-core {@code DOCTAGS_RESOLUTION}). */
    public static final int GRID = 500;
    /** Rand der Seite bei Text ohne Positionen, als Anteil der Seitenkante. */
    static final float PLAIN_MARGIN = 0.05f;

    private static final Pattern LOCATED = Pattern.compile(
            "<loc_(\\d+)><loc_(\\d+)><loc_(\\d+)><loc_(\\d+)>");
    private static final Pattern ANY_LOC = Pattern.compile("<loc_\\d+>");
    private static final Pattern CELL = Pattern.compile("<(fcel|ecel|lcel|ucel|xcel|ched|rhed|srow)>");
    private static final Pattern ROW = Pattern.compile("<nl>");
    private static final Pattern TAG = Pattern.compile("</?[a-zA-Z_][a-zA-Z0-9_]*>");

    private DocTags() {
    }

    /** Die Blöcke der Antwort, in ihrer Reihenfolge. */
    public static List<PdfTextLayer.Block> parse(String answer) {
        if (answer == null || answer.isBlank()) {
            return List.of();
        }
        Matcher located = LOCATED.matcher(answer);
        if (!located.find()) {
            return plain(answer);
        }
        List<PdfTextLayer.Block> blocks = new ArrayList<>();
        located.reset();
        int[] box = null;
        int start = 0;
        while (located.find()) {
            if (box != null) {
                add(blocks, box, answer.substring(start, located.start()));
            }
            box = new int[] {
                Integer.parseInt(located.group(1)), Integer.parseInt(located.group(2)),
                Integer.parseInt(located.group(3)), Integer.parseInt(located.group(4))};
            start = located.end();
        }
        if (box != null) {
            add(blocks, box, answer.substring(start));
        }
        return blocks;
    }

    /** Ob die Antwort Positionsmarken trägt. */
    public static boolean positioned(String answer) {
        return answer != null && LOCATED.matcher(answer).find();
    }

    private static void add(List<PdfTextLayer.Block> blocks, int[] box, String raw) {
        String text = text(raw);
        if (text.isBlank()) {
            return;
        }
        float left = Math.min(box[0], box[2]) / (float) GRID;
        float right = Math.max(box[0], box[2]) / (float) GRID;
        float top = Math.min(box[1], box[3]) / (float) GRID;
        float bottom = Math.max(box[1], box[3]) / (float) GRID;
        blocks.add(new PdfTextLayer.Block(text, left, top, right, bottom));
    }

    /** Der Text eines Elements ohne Auszeichnung; Tabellenzeilen werden Zeilen. */
    static String text(String raw) {
        String text = ANY_LOC.matcher(raw).replaceAll("");
        text = ROW.matcher(text).replaceAll("\n");
        text = CELL.matcher(text).replaceAll(" ");
        text = TAG.matcher(text).replaceAll("");
        text = unescape(text);
        StringBuilder lines = new StringBuilder();
        for (String line : text.split("\\R")) {
            String cleaned = line.replaceAll("[ \\t]+", " ").strip();
            if (!cleaned.isEmpty()) {
                if (!lines.isEmpty()) {
                    lines.append('\n');
                }
                lines.append(cleaned);
            }
        }
        return lines.toString();
    }

    private static String unescape(String text) {
        return text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&");
    }

    private static List<PdfTextLayer.Block> plain(String answer) {
        List<String> lines = new ArrayList<>();
        for (String line : TAG.matcher(answer).replaceAll("").split("\\R")) {
            String cleaned = line.replaceAll("[ \\t]+", " ").strip();
            if (!cleaned.isEmpty() && !fence(cleaned)) {
                lines.add(unescape(cleaned));
            }
        }
        List<PdfTextLayer.Block> blocks = new ArrayList<>();
        float usable = 1f - 2 * PLAIN_MARGIN;
        for (int i = 0; i < lines.size(); i++) {
            float top = PLAIN_MARGIN + usable * i / lines.size();
            float bottom = PLAIN_MARGIN + usable * (i + 1) / lines.size();
            blocks.add(new PdfTextLayer.Block(lines.get(i), PLAIN_MARGIN, top, 1f - PLAIN_MARGIN, bottom));
        }
        return blocks;
    }

    /** Eine Zeile wie {@code ```} oder {@code ```text}, mit der manche Modelle die Antwort einrahmen. */
    private static boolean fence(String line) {
        return line.startsWith("```") && line.substring(3).strip().toLowerCase(Locale.ROOT).matches("[a-z]*");
    }
}
