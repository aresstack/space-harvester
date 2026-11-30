package com.aresstack.spaceharvester.app.ui.deck.visual;

import com.aresstack.spaceharvester.application.podcast.PagePodcasts;
import com.aresstack.spaceharvester.application.podcast.PodcastWriter;
import com.aresstack.spaceharvester.mainframe.dependency.CallNode;
import com.aresstack.spaceharvester.mainframe.dependency.SourceRelations;
import com.aresstack.spaceharvester.mainframe.diagram.FlowLabels;
import com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter.DiagramType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Was der Diagramm-Podcast über ein Programm erfährt (Angelo 28.11.2026): die nummerierten Schritte des Ablaufs, die
 * Mindmap als Einführung (externe Aufrufe, Unterprogramme, Datenbankzugriffe) und aus den Querverweisen, wo das
 * Programm in der Kette steht. Rechnet nur, ohne Swing und ohne KI.
 */
final class ProgramMaterial {

    private ProgramMaterial() {
    }

    /** Was man in jeder Ansicht sieht, für die Planung der Folge. */
    static String describe(DiagramType type) {
        return switch (type) {
            case MINDMAP -> "Überblick in einem Bild: das Programm in der Mitte, rundherum seine externen Aufrufe, "
                    + "Unterprogramme und Datenbankzugriffe; gut für die Einführung";
            case STRUCTURE -> "der Aufbau des Programms: Abschnitte, Unterprogramme und wie sie ineinander stecken";
            case SEQUENCE -> "wer wen in welcher Reihenfolge aufruft, als Sequenz von Aufrufen";
            case ER_DIAGRAM -> "die Datenstruktur: Dateien bzw. Tabellen und ihre Felder";
            case FLOWCHART -> "der Ablauf mit den nummerierten Schritten, Verzweigungen und Aufrufen; hier wird der "
                    + "besprochene Schritt markiert";
        };
    }

    /**
     * Die Ansichten für die Planung; die Ansicht mit den Schritten (Ablauf) steht zuletzt, die Mindmap zuerst, denn
     * ohne Antwort des Modells beginnt die Folge mit der ersten und erzählt die Schritte in der letzten.
     */
    static List<PodcastWriter.View> views(List<DiagramType> types) {
        List<DiagramType> ordered = new ArrayList<>(types);
        ordered.sort(Comparator.comparingInt(ProgramMaterial::rank));
        List<PodcastWriter.View> views = new ArrayList<>();
        for (DiagramType type : ordered) {
            views.add(new PodcastWriter.View(type.getLabel(), describe(type)));
        }
        return views;
    }

    private static int rank(DiagramType type) {
        return switch (type) {
            case MINDMAP -> 0;
            case STRUCTURE -> 1;
            case SEQUENCE -> 2;
            case ER_DIAGRAM -> 3;
            case FLOWCHART -> 4;
        };
    }

    /**
     * Das Programm für den Podcast.
     *
     * @param source   der Quelltext des Programms (für die Zeilennummern der Schritte)
     * @param details  was zu den Knoten des Ablaufs gehört; Knoten mit Nummer sind die Schritte
     * @param mindmap  der Mermaid-Text der Mindmap, leer ohne
     * @param language die Sprache, {@code null} unbekannt
     */
    static PagePodcasts.Program program(String id, String name, String language, String source,
                                        Map<String, FlowLabels.Detail> details, String mindmap,
                                        SourceRelations.Analysis relations, List<PodcastWriter.View> views) {
        return new PagePodcasts.Program(id, name, overview(language, mindmap, relations), steps(details, source),
                views);
    }

    /** Die Schritte in der Reihenfolge ihrer Nummern, je Nummer einmal. */
    static List<PagePodcasts.Step> steps(Map<String, FlowLabels.Detail> details) {
        return steps(details, null);
    }

    /**
     * Die Schritte in der Reihenfolge ihrer Nummern, je Nummer einmal; ihr Code mit den Zeilennummern des Programms
     * davor, damit der Podcast je Beitrag sagen kann, welche Zeilen er erklärt (Angelo 30.11.2026).
     */
    static List<PagePodcasts.Step> steps(Map<String, FlowLabels.Detail> details, String source) {
        Map<Integer, int[]> lines = stepLines(source, details);
        List<PagePodcasts.Step> steps = new ArrayList<>();
        for (FlowLabels.Detail detail : numbered(details)) {
            // Die Erklärung gibt es erst beim Klick (#1828); der Podcast erklärt den Schritt selbst aus dem Quelltext
            boolean titled = detail.title() != null && !detail.title().isBlank();
            String title = titled ? detail.title().strip() : detail.heading();
            int[] range = lines.get(detail.number());
            String text = (titled && detail.heading() != null ? detail.heading() + "\n" : "") + "Code:\n"
                    + (range == null ? detail.code() : numberedLines(source, range[0], range[1]));
            steps.add(new PagePodcasts.Step(detail.number(), title, text));
        }
        return steps;
    }

    /** Die Knoten mit Nummer, nach Nummer, je Nummer einmal. */
    private static List<FlowLabels.Detail> numbered(Map<String, FlowLabels.Detail> details) {
        List<FlowLabels.Detail> numbered = details.values().stream().filter(detail -> detail.number() > 0)
                .sorted(Comparator.comparingInt(FlowLabels.Detail::number)).toList();
        List<FlowLabels.Detail> result = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        for (FlowLabels.Detail detail : numbered) {
            if (seen.add(detail.number())) {
                result.add(detail);
            }
        }
        return result;
    }

    /**
     * Wo der Code jedes Schritts im Programm steht, als {@code [erste, letzte]} Zeile (ab 1); Schritte, deren Code
     * sich nicht findet, fehlen. Gesucht wird die Stelle, an der die meisten Zeilen des Codes der Reihe nach
     * übereinstimmen (ohne Einrückung, Leerzeilen zählen nicht); bei Gleichstand die erste noch nicht vergebene.
     */
    static Map<Integer, int[]> stepLines(String source, Map<String, FlowLabels.Detail> details) {
        Map<Integer, int[]> result = new java.util.LinkedHashMap<>();
        if (source == null || source.isEmpty() || details == null) {
            return result;
        }
        String[] program = source.replace("\r", "").split("\n", -1);
        Set<Integer> used = new java.util.HashSet<>();
        for (FlowLabels.Detail detail : numbered(details)) {
            List<String> code = new ArrayList<>();
            for (String line : (detail.code() == null ? "" : detail.code()).replace("\r", "").split("\n")) {
                if (!line.isBlank()) {
                    code.add(line.strip());
                }
            }
            if (code.isEmpty()) {
                continue;
            }
            int bestStart = -1;
            int bestEnd = -1;
            int bestHits = 0;
            for (int start = 0; start < program.length; start++) {
                if (!program[start].strip().equals(code.get(0))) {
                    continue;
                }
                int hits = 1;
                int end = start;
                int at = start + 1;
                for (int k = 1; k < code.size() && at < program.length; k++) {
                    while (at < program.length && program[at].isBlank()) {
                        at++;
                    }
                    if (at < program.length && program[at].strip().equals(code.get(k))) {
                        hits++;
                        end = at;
                        at++;
                    } else {
                        break;
                    }
                }
                if (hits > bestHits || hits == bestHits && used.contains(bestStart) && !used.contains(start)) {
                    bestHits = hits;
                    bestStart = start;
                    bestEnd = end;
                }
            }
            if (bestStart >= 0) {
                used.add(bestStart);
                result.put(detail.number(), new int[] {bestStart + 1, bestEnd + 1});
            }
        }
        return result;
    }

    /**
     * Der Schritt, dessen Zeilen {@code [from, to]} am meisten überdecken; ohne Überdeckung der nächstgelegene, 0 ohne
     * Schritte.
     */
    static int stepFor(Map<Integer, int[]> ranges, int from, int to) {
        // Überdeckung zählt vor Nähe; bei gleicher Überdeckung gewinnt der engere Schritt (verschachtelte Blöcke)
        Comparator<int[]> better = Comparator.<int[]>comparingInt(range -> Math.min(to, range[1])
                        - Math.max(from, range[0]) + 1 > 0 ? 1 : 0)
                .thenComparingInt(range -> Math.max(0, Math.min(to, range[1]) - Math.max(from, range[0]) + 1))
                .thenComparingInt(range -> Math.min(to, range[1]) - Math.max(from, range[0]) + 1 > 0
                        ? -(range[1] - range[0]) : 0)
                .thenComparingInt(range -> -Math.min(Math.abs(range[0] - to), Math.abs(from - range[1])));
        int best = 0;
        int[] bestRange = null;
        for (Map.Entry<Integer, int[]> entry : ranges.entrySet()) {
            if (bestRange == null || better.compare(entry.getValue(), bestRange) > 0) {
                bestRange = entry.getValue();
                best = entry.getKey();
            }
        }
        return best;
    }

    /** Die Zeilen {@code first} bis {@code last} des Programms mit ihren Nummern davor, ohne Leerzeilen. */
    static String numberedLines(String source, int first, int last) {
        String[] program = source.replace("\r", "").split("\n", -1);
        StringBuilder text = new StringBuilder();
        for (int number = Math.max(1, first); number <= Math.min(last, program.length); number++) {
            String line = program[number - 1];
            if (!line.isBlank()) {
                text.append(number).append(": ").append(line.stripTrailing()).append('\n');
            }
        }
        return text.toString();
    }

    /** Der Zusammenhang in Sätzen: Sprache, Aufrufer und Aufgerufene, dann die Mindmap. */
    static String overview(String language, String mindmap, SourceRelations.Analysis relations) {
        StringBuilder text = new StringBuilder();
        if (language != null && !language.isBlank()) {
            text.append("Sprache: ").append(language).append(". ");
        }
        // Querverweise vor der Mindmap: eine lange Mindmap würde sie sonst aus dem gekürzten Material schieben
        if (relations != null) {
            List<String> callers = names(relations.callers().root().orElse(null));
            if (!callers.isEmpty()) {
                text.append("Aufgerufen von: ").append(String.join(", ", callers)).append(". ");
            } else {
                text.append("Aufrufer sind in den Querverweisen nicht bekannt. ");
            }
            List<String> callees = names(relations.callees().root().orElse(null));
            if (!callees.isEmpty()) {
                text.append("Ruft selbst auf: ").append(String.join(", ", callees)).append(". ");
            }
        }
        List<String> map = mindmapLines(mindmap);
        if (!map.isEmpty()) {
            text.append("Die Mindmap zeigt: ").append(String.join("; ", map)).append(". ");
        }
        return text.toString().strip();
    }

    /** Die Beschriftungen der Mindmap ohne Mermaid-Syntax, in ihrer Reihenfolge, je eine einmal. */
    static List<String> mindmapLines(String mermaid) {
        Set<String> lines = new LinkedHashSet<>();
        if (mermaid == null) {
            return List.of();
        }
        for (String raw : mermaid.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.equalsIgnoreCase("mindmap") || line.startsWith("%%")
                    || line.startsWith("classDef") || line.startsWith(":::")) {
                continue;
            }
            // Formen der Mindmap: id((Text)), id(Text), id[Text], id))Text((, id{{Text}}
            String label = line.replaceAll("^[\\w-]*\\s*[\\(\\[\\{\\)]+", "").replaceAll("[\\)\\]\\}\\(]+$", "")
                    .replaceAll(":::\\S+", "").replace("\"", "").strip();
            if (!label.isEmpty()) {
                lines.add(label);
            }
        }
        return List.copyOf(lines);
    }

    /** Die Namen der ersten Ebene einer Hierarchie (ohne die Wurzel), je einer einmal, mit Art. */
    static List<String> names(CallNode root) {
        if (root == null) {
            return List.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (CallNode child : root.children()) {
            collect(child, names);
        }
        return List.copyOf(names);
    }

    private static void collect(CallNode node, Set<String> names) {
        if (node.target() == null && !node.children().isEmpty() && node.kind() == null) {
            // Gruppenknoten (etwa eine Überschrift je Art): seine Einträge zählen
            for (CallNode child : node.children()) {
                collect(child, names);
            }
            return;
        }
        String label = node.label().replaceAll("\\s*\\[Zeile \\d+]", "").replaceAll("^[^\\p{L}\\p{N}]+", "").strip();
        if (!label.isEmpty()) {
            names.add(node.kind() == null || label.toUpperCase().contains(node.kind().toUpperCase()) ? label
                    : label + " (" + node.kind() + ")");
        }
    }
}
