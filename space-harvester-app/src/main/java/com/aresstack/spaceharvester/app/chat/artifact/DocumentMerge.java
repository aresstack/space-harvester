package com.aresstack.spaceharvester.app.chat.artifact;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.writing4j.acronym.SentenceSegmenter;
import com.aresstack.writing4j.engine.RepeatCheck;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Zwei Dokumente abschnittsweise zusammenführen (ADR 0057): Die Quelle wird Abschnitt für Abschnitt in das Ziel
 * eingearbeitet. Ein Modellaufruf ordnet die Abschnitte nur nach den Gliederungen zu (§2), Abschnitte ohne Partner
 * werden wörtlich übernommen, nur Paare mit zwei verschiedenen Texten verbindet je ein Unterauftrag (§3), und jeder
 * verbundene Text wird ohne Modell gegen beide Ausgangstexte geprüft (§4). Fehlt danach eine Aussage, stehen beide Texte
 * unverändert untereinander. So gilt für jeden Abschnitt: unberührt, wörtlich übernommen, oder verbunden und geprüft.
 *
 * <p>Reine Logik ohne Speicher und Oberfläche: Das Ergebnis ist ein neues {@link SectionDocument} samt Bericht; der
 * Aufrufer schreibt es als eine Revision.
 */
public final class DocumentMerge {

    /** Vorsilbe der Abschnitte der Quelle in der Zuordnung, damit sie sich nicht mit denen des Ziels mischen. */
    static final String SOURCE_PREFIX = "q";
    /** Beginn der Notiz an der Revision; die Info-Karte zeigt den Rest in der Zeile „Zusammengeführt“. */
    static final String NOTE_PREFIX = "Zusammengeführt ";

    static final String ASSIGN_PROMPT = """
            Du ordnest die Abschnitte zweier Dokumente einander zu. Du bekommst nur die beiden Gliederungen, keinen \
            Text. Die Quelle wird in das Ziel eingearbeitet.
            Antworte je Abschnitt der Quelle (q1, q2, …) mit genau einer Zeile und sonst nichts:
            q1 zu a3    (behandelt dasselbe wie Abschnitt a3 des Ziels und wird damit verbunden)
            q2 nach a5  (wird ein eigener Abschnitt hinter Abschnitt a5 des Ziels)
            q3 vorne    (wird ein eigener Abschnitt ganz vorn)
            Jede Kennung der Quelle genau einmal. Nur Kennungen des Ziels aus seiner Gliederung. Verbinde nur, was \
            wirklich dasselbe Thema hat; sonst nach.""";

    static final String JOIN_PROMPT = """
            Du verbindest Fassungen desselben Abschnitts zu einem gemeinsamen Text. Regeln:
            - Jede Aussage jeder Fassung bleibt erhalten, mit allen Zahlen, Namen, Bedingungen und Einschränkungen. Nur \
            was doppelt dasteht, steht danach einmal da.
            - Übernimm die Sätze wörtlich und formuliere nicht um. Ordne sie nur sinnvoll an.
            - Tabellenzeilen, Listenpunkte, Codeblöcke und Grafikverweise wie ![Titel](artefakt:G1) übernimmst du \
            Zeichen für Zeichen.
            - Keine Überschrift, keine Einleitung, keine Erklärung: Antworte nur mit dem gemeinsamen Text in \
            Markdown.""";

    private static final Pattern LINE = Pattern.compile(
            "(?iu)\\bq\\s*(\\d+)\\b[^\\p{L}\\d]*(zu|nach|hinter|vorne|vorn|anfang)\\b[^\\p{L}\\d]*(a\\d+)?");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
    private static final Pattern ROW = Pattern.compile("^\\s*\\|.*\\|\\s*$");
    private static final Pattern SEPARATOR_ROW = Pattern.compile("^[\\s|:\\-]+$");
    /** Trennzeile einer Tabelle, auch ohne äußere Striche: {@code --- | :---:}. */
    private static final Pattern DELIMITER_ROW = Pattern.compile(
            "^\\s*\\|?\\s*:?-+:?\\s*(?:\\|\\s*:?-+:?\\s*)*\\|?\\s*$");
    private static final Pattern ITEM = Pattern.compile("^\\s*(?:[-*+]|\\d{1,9}[.)])\\s+(.+)$");
    private static final Pattern QUOTE = Pattern.compile("^\\s*>\\s?");
    private static final Pattern GRAPHIC = Pattern.compile(
            "!\\[[^\\]\\n]*]\\(" + Pattern.quote(DocumentChatTools.LINK_SCHEME) + "G\\d{1,6}\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WORDLESS = Pattern.compile("^[^\\p{L}\\d]*$");
    private static final SentenceSegmenter SENTENCES = SentenceSegmenter.splitter();
    /** Die Grenzen sind die Einstellungen von Writing4j, keine neuen Zahlen (ADR 0057 §4). */
    private static final RepeatCheck REPEATS = new RepeatCheck(null, null);

    private DocumentMerge() {
    }

    /** Die Abbruchmeldung: ein Aufruf ist gescheitert oder der Benutzer hat abgebrochen; nichts wird geschrieben. */
    static final class Aborted extends RuntimeException {
        Aborted(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------ Zuordnung (§2)

    /** Wohin ein Abschnitt der Quelle kommt. */
    enum Kind { JOIN, AFTER, FRONT, END }

    /** @param target Kennung des Ziels bei {@link Kind#JOIN} und {@link Kind#AFTER}, sonst {@code null} */
    record Placement(Kind kind, String target) {
    }

    /** Die geprüfte Zuordnung: je Abschnitt der Quelle (ab 1) sein Platz, und was an der Antwort falsch war. */
    record Assignment(Map<Integer, Placement> placements, List<String> problems) {
        Assignment {
            placements = Map.copyOf(placements);
            problems = List.copyOf(problems);
        }

        boolean valid() {
            return problems.isEmpty();
        }
    }

    /** Die beiden Gliederungen für den Zuordnungsaufruf: Kennung, Ebene, Überschrift, Wortzahl; kein Text. */
    static String outlines(String targetTitle, SectionDocument target, String sourceTitle, SectionDocument source) {
        StringBuilder out = new StringBuilder("Ziel „").append(targetTitle).append("“:\n")
                .append(DocumentChatTools.outline(target)).append("\n\nQuelle „").append(sourceTitle).append("“:\n");
        List<SectionDocument.Section> sections = source.sections();
        for (int i = 0; i < sections.size(); i++) {
            SectionDocument.Section section = sections.get(i);
            out.append(SOURCE_PREFIX).append(i + 1).append(' ');
            if (section.level() == 0) {
                out.append("[Einleitung]");
            } else {
                out.append("#".repeat(section.level())).append(' ').append(section.heading());
            }
            out.append(" (").append(section.words()).append(" Wörter)\n");
        }
        return out.toString().stripTrailing();
    }

    /**
     * Prüft die Antwort des Zuordnungsaufrufs: Jede Kennung der Quelle genau einmal, jede genannte Kennung des Ziels
     * gibt es. Gültige Zeilen werden übernommen, auch wenn andere falsch sind.
     */
    static Assignment parse(String answer, SectionDocument target, int count) {
        Map<Integer, List<Placement>> seen = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        target.sections().forEach(section -> ids.add(section.id().toLowerCase(java.util.Locale.ROOT)));
        Matcher match = LINE.matcher(answer == null ? "" : answer);
        while (match.find()) {
            int number;
            try {
                number = Integer.parseInt(match.group(1));
            } catch (NumberFormatException tooLong) {
                continue;
            }
            String word = match.group(2).toLowerCase(java.util.Locale.ROOT);
            String id = match.group(3) == null ? null : match.group(3).toLowerCase(java.util.Locale.ROOT);
            if (number < 1 || number > count) {
                problems.add(SOURCE_PREFIX + number + " gibt es in der Quelle nicht (nur " + SOURCE_PREFIX + "1 bis "
                        + SOURCE_PREFIX + count + ").");
                continue;
            }
            Placement placement;
            if (word.startsWith("vorn") || word.equals("anfang")) {
                placement = new Placement(Kind.FRONT, null);
            } else if (id == null) {
                problems.add(SOURCE_PREFIX + number + ": Die Kennung des Ziels fehlt.");
                placement = null;
            } else if (!ids.contains(id)) {
                problems.add(SOURCE_PREFIX + number + ": " + id + " gibt es im Ziel nicht.");
                placement = null;
            } else {
                placement = new Placement(word.equals("zu") ? Kind.JOIN : Kind.AFTER, canonical(target, id));
            }
            seen.computeIfAbsent(number, key -> new ArrayList<>()).add(placement);
        }
        Map<Integer, Placement> placements = new LinkedHashMap<>();
        for (int number = 1; number <= count; number++) {
            List<Placement> lines = seen.get(number);
            if (lines == null) {
                problems.add(SOURCE_PREFIX + number + " fehlt.");
            } else if (lines.size() > 1) {
                problems.add(SOURCE_PREFIX + number + " steht " + lines.size() + "-mal da, gehört aber genau einmal "
                        + "dazu.");
            } else if (lines.get(0) != null) {
                placements.put(number, lines.get(0));
            }
        }
        return new Assignment(placements, problems);
    }

    private static String canonical(SectionDocument target, String id) {
        return target.sections().stream().map(SectionDocument.Section::id).filter(each -> each.equalsIgnoreCase(id))
                .findFirst().orElse(id);
    }

    /** Die Nachfrage nach einer falschen Zuordnung: die Fehler wörtlich. */
    static String assignmentProblems(Assignment assignment) {
        return "Die Zuordnung ist so nicht verwendbar:\n- " + String.join("\n- ", assignment.problems())
                + "\nAntworte noch einmal mit allen Zeilen, je Abschnitt der Quelle genau eine.";
    }

    // ------------------------------------------------------------------ Aussagen (§4)

    /** Art einer Aussage: wörtlich zu halten (Block, Zeile, Punkt, Grafik) oder ein Satz. */
    enum ClaimKind { BLOCK, ROW, ITEM, GRAPHIC, SENTENCE }

    record Claim(ClaimKind kind, String text) {
    }

    /**
     * Die Aussagen eines Abschnittstexts: Codeblöcke, Tabellenzeilen, Listenpunkte und Grafikverweise wörtlich, alles
     * andere Satz für Satz ({@link SentenceSegmenter} von Writing4j).
     */
    static List<Claim> claims(String markdown) {
        List<Claim> claims = new ArrayList<>();
        StringBuilder paragraph = new StringBuilder();
        StringBuilder block = null;
        char marker = 0;
        int length = 0;
        List<String> all = lines(markdown);
        boolean[] table = tableRows(all);
        for (int index = 0; index < all.size(); index++) {
            String line = all.get(index);
            if (block != null) {
                block.append('\n').append(line.stripTrailing());
                Matcher fence = FENCE.matcher(line);
                if (fence.matches() && fence.group(1).charAt(0) == marker && fence.group(1).length() >= length
                        && fence.group(2).isBlank()) {
                    claims.add(new Claim(ClaimKind.BLOCK, block.toString()));
                    block = null;
                }
                continue;
            }
            Matcher fence = FENCE.matcher(line);
            if (fence.matches()) {
                flush(paragraph, claims);
                block = new StringBuilder(line.stripTrailing());
                marker = fence.group(1).charAt(0);
                length = fence.group(1).length();
                continue;
            }
            Matcher graphics = GRAPHIC.matcher(line);
            String rest = line;
            while (graphics.find()) {
                claims.add(new Claim(ClaimKind.GRAPHIC, graphics.group()));
            }
            rest = GRAPHIC.matcher(rest).replaceAll(" ");
            if (rest.isBlank()) {
                flush(paragraph, claims);
                continue;
            }
            if (table[index]) {
                flush(paragraph, claims);
                if (!SEPARATOR_ROW.matcher(rest).matches()) {
                    claims.add(new Claim(ClaimKind.ROW, row(rest)));
                }
                continue;
            }
            Matcher item = ITEM.matcher(rest);
            if (item.matches()) {
                flush(paragraph, claims);
                claims.add(new Claim(ClaimKind.ITEM, spaced(item.group(1))));
                continue;
            }
            paragraph.append(QUOTE.matcher(rest).replaceFirst("")).append(' ');
        }
        if (block != null) {
            // Ein nicht geschlossener Codeblock reicht bis zum Ende des Texts.
            claims.add(new Claim(ClaimKind.BLOCK, block.toString()));
        }
        flush(paragraph, claims);
        return claims;
    }

    private static void flush(StringBuilder paragraph, List<Claim> claims) {
        String text = spaced(paragraph.toString());
        paragraph.setLength(0);
        if (text.isEmpty()) {
            return;
        }
        for (String sentence : SENTENCES.sentences(text)) {
            String plain = spaced(sentence);
            if (!plain.isEmpty() && !WORDLESS.matcher(plain).matches()) {
                claims.add(new Claim(ClaimKind.SENTENCE, plain));
            }
        }
    }

    /**
     * Die Aussagen, die im gemeinsamen Text fehlen: Wörtliches muss wörtlich darin stehen (Leerraum zählt nicht,
     * Tabellenzeilen Zelle für Zelle, Listenpunkte ohne ihr Zeichen); ein Satz wörtlich, oder {@link RepeatCheck}
     * findet ihn (genug gemeinsame Inhaltswörter nach Stamm und jede Zahl des Satzes).
     */
    static List<Claim> missing(List<Claim> claims, String merged) {
        String text = merged == null ? "" : merged;
        String flat = spaced(text);
        String blocks = trailingStripped(text);
        Set<String> rows = new LinkedHashSet<>();
        Set<String> items = new LinkedHashSet<>();
        List<String> all = lines(text);
        for (String line : all) {
            Matcher item = ITEM.matcher(line);
            if (item.matches()) {
                items.add(spaced(item.group(1)));
            }
        }
        boolean[] table = tableRows(all);
        for (int i = 0; i < all.size(); i++) {
            if (table[i] && !SEPARATOR_ROW.matcher(all.get(i)).matches()) {
                rows.add(row(all.get(i)));
            }
        }
        RepeatCheck.Memory memory = null;
        List<Claim> missing = new ArrayList<>();
        for (Claim claim : claims) {
            boolean found = switch (claim.kind()) {
                case BLOCK -> blocks.contains(claim.text());
                case ROW -> rows.contains(claim.text());
                case GRAPHIC -> text.contains(claim.text());
                // Ein ganzer Listenpunkt, nicht nur ein Stück davon: „5 Liter“ steckt auch in „15 Liter“.
                case ITEM -> items.contains(claim.text());
                case SENTENCE -> {
                    if (flat.contains(claim.text())) {
                        yield true;
                    }
                    if (memory == null) {
                        memory = REPEATS.memory(List.of(text));
                    }
                    yield memory.repeats(claim.text());
                }
            };
            if (!found) {
                missing.add(claim);
            }
        }
        return missing;
    }

    /** Die Nachfrage an den Unterauftrag mit den fehlenden Aussagen, wörtlich. */
    static String missingRequest(List<Claim> missing) {
        StringBuilder out = new StringBuilder("Im gemeinsamen Text fehlen diese Aussagen. Füge jede wörtlich ein und "
                + "gib den ganzen gemeinsamen Text noch einmal aus, ohne Erklärung:\n");
        for (Claim claim : missing) {
            out.append(claim.kind() == ClaimKind.BLOCK ? "\n" + claim.text() + "\n" : "- " + claim.text() + "\n");
        }
        return out.toString().stripTrailing();
    }

    /**
     * Welche Zeilen zu einer Tabelle gehören: Zeilen mit äußeren Strichen, und Tabellen ohne äußere Striche
     * (Kopfzeile mit {@code |}, darunter eine Trennzeile, danach jede Zeile mit {@code |} bis zur Leerzeile).
     */
    private static boolean[] tableRows(List<String> lines) {
        boolean[] table = new boolean[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            if (ROW.matcher(lines.get(i)).matches()) {
                table[i] = true;
            }
            if (i > 0 && lines.get(i).contains("|") && DELIMITER_ROW.matcher(lines.get(i)).matches()
                    && lines.get(i - 1).contains("|") && !lines.get(i - 1).isBlank()) {
                table[i - 1] = true;
                table[i] = true;
                for (int j = i + 1; j < lines.size() && !lines.get(j).isBlank() && lines.get(j).contains("|"); j++) {
                    table[j] = true;
                }
            }
        }
        return table;
    }

    private static String row(String line) {
        String inner = line.strip();
        if (inner.startsWith("|")) {
            inner = inner.substring(1);
        }
        if (inner.endsWith("|") && !inner.endsWith("\\|")) {
            inner = inner.substring(0, inner.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        for (String cell : inner.split("\\|", -1)) {
            cells.add(spaced(cell));
        }
        return "|" + String.join("|", cells) + "|";
    }

    /**
     * Ob zwei Texte gleich sind; nur Leerraum am Zeilenende zählt nicht. Leerraum im Text kann Bedeutung tragen (Code,
     * Zeichenketten), darum kein Zusammenfassen wie bei {@link #spaced}.
     */
    private static boolean same(String a, String b) {
        return trailingStripped(a).strip().equals(trailingStripped(b).strip());
    }

    private static String spaced(String text) {
        return text == null ? "" : text.replace(' ', ' ').replaceAll("\\s+", " ").strip();
    }

    private static String trailingStripped(String text) {
        StringBuilder out = new StringBuilder();
        for (String line : lines(text)) {
            out.append(line.stripTrailing()).append('\n');
        }
        return out.toString();
    }

    private static List<String> lines(String text) {
        return List.of((text == null ? "" : text).replace("\r\n", "\n").replace('\r', '\n').split("\n", -1));
    }

    // ------------------------------------------------------------------ Verbinden (§3)

    /** Wie ein Abschnitt der Quelle ins Ziel kam. */
    enum How {
        /** Eigener Abschnitt, wörtlich eingefügt, ohne Modell. */
        VERBATIM,
        /** Mit einem Abschnitt des Ziels verbunden und geprüft. */
        JOINED,
        /** Unverändert unter den Text des Ziels gestellt. */
        STACKED,
        /** Ohne Modell übernommen: eine Seite leer oder beide Texte gleich. */
        KEPT
    }

    /** Das Ergebnis eines Paars: der gemeinsame Text und wie er zustande kam. */
    record Joined(String text, How how, int proven, int claims, String reason) {
    }

    /** Eine Zeile des Berichts je Abschnitt der Quelle. */
    record Line(int source, String heading, Placement where, String placedAs, boolean fellBack, How how, int proven,
                int claims, String reason) {
    }

    /** Das zusammengeführte Dokument, die berührten Abschnitte und der Bericht. */
    record Result(SectionDocument document, List<String> touched, List<Line> lines) {
        Result {
            touched = List.copyOf(touched);
            lines = List.copyOf(lines);
        }

        long count(How how) {
            return lines.stream().filter(line -> line.how() == how).count();
        }

        long fellBack() {
            return lines.stream().filter(Line::fellBack).count();
        }

        /** Die Summen in einer Zeile, für die Notiz an der Revision und die Info-Karte. */
        String sums() {
            StringBuilder out = new StringBuilder().append(lines.size()).append(lines.size() == 1 ? " Abschnitt"
                    : " Abschnitte");
            out.append(", ").append(count(How.VERBATIM)).append(" wörtlich übernommen");
            long joined = count(How.JOINED);
            out.append(", ").append(joined).append(" verbunden").append(joined > 0 ? " (alle Aussagen belegt)" : "");
            out.append(", ").append(count(How.STACKED)).append(" untereinander gestellt");
            long kept = count(How.KEPT);
            if (kept > 0) {
                out.append(", ").append(kept).append(" unverändert übernommen");
            }
            long fell = fellBack();
            if (fell > 0) {
                out.append(", ").append(fell).append(" ohne Zuordnung ans Ende gestellt");
            }
            return out.toString();
        }
    }

    /**
     * Führt die Quelle in das Ziel: Zuordnung (höchstens zwei Aufrufe, dann Anhängen), Paare über {@code tasks} im
     * Vorrat der Unteraufträge, Abschnitte ohne Partner wörtlich. Meldet den Stand an {@code progress}.
     *
     * @throws Aborted wenn ein Aufruf scheitert oder abgebrochen wird; dann ist nichts geändert
     */
    static Result merge(String targetTitle, SectionDocument target, String sourceTitle, SectionDocument source,
                        DocumentChatTools.SubTasks tasks, Consumer<String> progress) {
        List<SectionDocument.Section> sources = source.sections();
        int total = sources.size();
        progress.accept("Führt zusammen, ordnet " + total + (total == 1 ? " Abschnitt" : " Abschnitte") + " zu");
        Map<Integer, Placement> placements = new LinkedHashMap<>(assign(targetTitle, target, sourceTitle, source,
                tasks));
        // Die Titelzeile der Quelle (oberste Überschrift ohne Text, wie der Titel) gehört zum Titel des Ziels: Das Ziel
        // behält seinen Titel, eine zweite Titelzeile mitten im Dokument trüge nichts bei (Echtlauf 04.12.2026).
        String titleOfTarget = titleSection(target, targetTitle, false);
        if (titleOfTarget != null && titleSection(source, sourceTitle, true) != null) {
            placements.put(1, new Placement(Kind.JOIN, titleOfTarget));
        }
        Set<Integer> fellBack = new LinkedHashSet<>();
        for (int number = 1; number <= total; number++) {
            if (!placements.containsKey(number)) {
                fellBack.add(number);
            }
        }
        // Paare: je Abschnitt des Ziels die Abschnitte der Quelle, die zu ihm gehören, in der Reihenfolge der Quelle.
        Map<String, List<Integer>> pairs = new LinkedHashMap<>();
        for (SectionDocument.Section section : target.sections()) {
            for (int number = 1; number <= total; number++) {
                Placement placement = placements.get(number);
                if (placement != null && placement.kind() == Kind.JOIN && placement.target().equals(section.id())) {
                    pairs.computeIfAbsent(section.id(), key -> new ArrayList<>()).add(number);
                }
            }
        }
        int[] done = {total - pairs.values().stream().mapToInt(List::size).sum()};
        report(progress, done[0], total);
        Map<String, CompletableFuture<Joined>> running = new LinkedHashMap<>();
        BlockingQueue<Integer> finished = new LinkedBlockingQueue<>();
        for (Map.Entry<String, List<Integer>> pair : pairs.entrySet()) {
            SectionDocument.Section own = target.section(pair.getKey());
            List<SectionDocument.Section> partners = pair.getValue().stream().map(n -> sources.get(n - 1)).toList();
            CompletableFuture<Joined> future = withoutModel(own, partners) ? CompletableFuture.completedFuture(
                    keep(own, partners)) : tasks.submit(() -> join(own, partners, tasks));
            int size = pair.getValue().size();
            future.whenComplete((joined, failure) -> finished.add(size));
            running.put(pair.getKey(), future);
        }
        for (int i = 0; i < running.size(); i++) {
            try {
                done[0] += finished.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Aborted("Abgebrochen.");
            }
            report(progress, done[0], total);
        }
        Map<String, Joined> joined = new LinkedHashMap<>();
        for (Map.Entry<String, CompletableFuture<Joined>> each : running.entrySet()) {
            try {
                joined.put(each.getKey(), each.getValue().join());
            } catch (java.util.concurrent.CompletionException | java.util.concurrent.CancellationException failed) {
                Throwable cause = failed.getCause() == null ? failed : failed.getCause();
                throw new Aborted(cause instanceof Aborted ? cause.getMessage()
                        : "Ein Unterauftrag ist gescheitert (" + cause.getClass().getSimpleName() + ").");
            }
        }
        if (tasks.cancelled()) {
            throw new Aborted("Abgebrochen.");
        }
        return assemble(target, sources, placements, fellBack, pairs, joined);
    }

    /**
     * Die Kennung des ersten Abschnitts, wenn er die Titelzeile ist: Ebene 1, und mit {@code empty} ohne Text und mit
     * der Überschrift gleich dem Titel des Dokuments; sonst {@code null}.
     */
    static String titleSection(SectionDocument document, String title, boolean empty) {
        if (document.sections().isEmpty()) {
            return null;
        }
        SectionDocument.Section first = document.sections().get(0);
        if (first.level() != 1) {
            return null;
        }
        if (empty && (!first.text().isBlank() || !spaced(first.heading()).equalsIgnoreCase(spaced(title)))) {
            return null;
        }
        return first.id();
    }

    private static void report(Consumer<String> progress, int done, int total) {
        progress.accept("Führt zusammen, Abschnitt " + Math.min(done, total) + " von " + total);
    }

    /** Die Zuordnung: ein Aufruf, bei Fehlern eine Nachfrage; was danach fehlt, kommt ans Ende. */
    private static Map<Integer, Placement> assign(String targetTitle, SectionDocument target, String sourceTitle,
                                                  SectionDocument source, DocumentChatTools.SubTasks tasks) {
        int count = source.sections().size();
        if (count == 0 || target.sections().isEmpty()) {
            return Map.of();
        }
        List<AiChat.Message> messages = new ArrayList<>(List.of(AiChat.Message.system(ASSIGN_PROMPT),
                AiChat.Message.user(outlines(targetTitle, target, sourceTitle, source))));
        // Je Abschnitt eine kurze Zeile; die Antwort ist nie länger als die Gliederung der Quelle.
        String expected = outlines(targetTitle, SectionDocument.empty(), sourceTitle, source);
        if (!tasks.fits(messages, expected)) {
            return Map.of();
        }
        String answer = ask(tasks, messages);
        Assignment first = parse(answer, target, count);
        if (first.valid()) {
            return first.placements();
        }
        messages.add(AiChat.Message.assistant(answer));
        messages.add(AiChat.Message.user(assignmentProblems(first)));
        if (!tasks.fits(messages, expected)) {
            return first.placements();
        }
        return parse(ask(tasks, messages), target, count).placements();
    }

    private static String ask(DocumentChatTools.SubTasks tasks, List<AiChat.Message> messages) {
        DocumentChatTools.SubTasks.Answer answer = tasks.ask(List.copyOf(messages));
        if (answer == null || answer.failure() != null) {
            throw new Aborted(answer == null ? "Der Modellaufruf ist gescheitert." : answer.failure());
        }
        return answer.text() == null ? "" : answer.text();
    }

    /** Ob ein Paar ohne Modell geht: eine Seite leer oder alle Texte gleich. */
    static boolean withoutModel(SectionDocument.Section own, List<SectionDocument.Section> partners) {
        return distinct(own, partners).isEmpty() || own.text().isBlank() && distinct(own, partners).size() == 1;
    }

    /** Die Texte der Partner, die nicht leer und nicht gleich dem Ziel sind, ohne Doppelte. */
    private static List<String> distinct(SectionDocument.Section own, List<SectionDocument.Section> partners) {
        Set<String> texts = new LinkedHashSet<>();
        for (SectionDocument.Section partner : partners) {
            if (!partner.text().isBlank() && !same(partner.text(), own.text())) {
                texts.add(partner.text());
            }
        }
        List<String> list = new ArrayList<>();
        for (String text : texts) {
            if (list.stream().noneMatch(each -> same(each, text))) {
                list.add(text);
            }
        }
        return list;
    }

    private static Joined keep(SectionDocument.Section own, List<SectionDocument.Section> partners) {
        List<String> others = distinct(own, partners);
        String text = own.text().isBlank() && !others.isEmpty() ? others.get(0) : own.text();
        return new Joined(text, How.KEPT, 0, 0, own.text().isBlank() && !others.isEmpty() ? "Ziel war leer"
                : "gleich oder leer");
    }

    /** Beide Texte unverändert untereinander: zuerst das Ziel, dann die Quelle. */
    static String stacked(SectionDocument.Section own, List<SectionDocument.Section> partners) {
        StringBuilder out = new StringBuilder(own.text());
        for (String text : distinct(own, partners)) {
            out.append(out.isEmpty() ? "" : "\n\n").append(text);
        }
        return out.toString();
    }

    /** Ein Paar mit verschiedenen Texten: ein Unterauftrag, Beleg, höchstens eine Nachfrage, sonst untereinander. */
    static Joined join(SectionDocument.Section own, List<SectionDocument.Section> partners,
                       DocumentChatTools.SubTasks tasks) {
        List<String> others = distinct(own, partners);
        List<Claim> claims = new ArrayList<>(claims(own.text()));
        others.forEach(text -> claims.addAll(claims(text)));
        StringBuilder frame = new StringBuilder("Abschnitt „").append(own.level() == 0 ? "Einleitung" : own.heading())
                .append("“\n\nFassung 1:\n").append(own.text());
        for (int i = 0; i < others.size(); i++) {
            frame.append("\n\nFassung ").append(i + 2).append(":\n").append(others.get(i));
        }
        String expected = stacked(own, partners);
        List<AiChat.Message> messages = new ArrayList<>(List.of(AiChat.Message.system(JOIN_PROMPT),
                AiChat.Message.user(frame.toString())));
        if (!tasks.fits(messages, expected)) {
            return new Joined(expected, How.STACKED, 0, claims.size(), "passt nicht vollständig in eine Anfrage");
        }
        String answer = cleaned(ask(tasks, messages));
        List<Claim> missing = missing(claims, answer);
        if (missing.isEmpty()) {
            return new Joined(answer, How.JOINED, claims.size(), claims.size(), "");
        }
        messages.add(AiChat.Message.assistant(answer));
        messages.add(AiChat.Message.user(missingRequest(missing)));
        if (!tasks.fits(messages, expected)) {
            return new Joined(expected, How.STACKED, claims.size() - missing.size(), claims.size(),
                    "Nachfrage passt nicht vollständig in eine Anfrage");
        }
        String again = cleaned(ask(tasks, messages));
        List<Claim> still = missing(claims, again);
        if (still.isEmpty()) {
            return new Joined(again, How.JOINED, claims.size(), claims.size(), "nach einer Nachfrage");
        }
        return new Joined(expected, How.STACKED, claims.size() - still.size(), claims.size(),
                still.size() + " von " + claims.size() + " Aussagen fehlten auch nach der Nachfrage");
    }

    /** Die Antwort ohne einen Zaun ```markdown um den ganzen Text. */
    static String cleaned(String answer) {
        String text = answer == null ? "" : answer.strip();
        Matcher whole = Pattern.compile("(?s)^```(?:markdown|md)\\s*\\n(.*)\\n```$").matcher(text);
        return whole.matches() ? whole.group(1).strip() : text;
    }

    // ------------------------------------------------------------------ Zusammensetzen (§5)

    private static Result assemble(SectionDocument target, List<SectionDocument.Section> sources,
                                   Map<Integer, Placement> placements, Set<Integer> fellBack,
                                   Map<String, List<Integer>> pairs, Map<String, Joined> joined) {
        SectionDocument doc = target;
        Set<String> touched = new LinkedHashSet<>();
        Map<String, String> tails = new LinkedHashMap<>();
        Line[] lines = new Line[sources.size()];
        for (Map.Entry<String, List<Integer>> pair : pairs.entrySet()) {
            String id = pair.getKey();
            Joined result = joined.get(id);
            SectionDocument.Section own = doc.section(id);
            if (!result.text().equals(own.text())) {
                SectionDocument.Change change = doc.replaceText(id, result.text());
                doc = change.document();
                touched.addAll(change.touched());
                if (!change.touched().isEmpty()) {
                    tails.put(id, change.touched().get(change.touched().size() - 1));
                }
            }
            for (int number : pair.getValue()) {
                SectionDocument.Section partner = sources.get(number - 1);
                boolean unchanged = partner.text().isBlank() || same(partner.text(), own.text());
                How how = unchanged ? How.KEPT : result.how();
                lines[number - 1] = new Line(number, label(partner), placements.get(number), id, false, how,
                        unchanged ? 0 : result.proven(), unchanged ? 0 : result.claims(),
                        unchanged ? "gleich oder leer" : result.reason());
            }
        }
        // „vorne“ heißt bei einer Titelzeile direkt unter dem Titel, sonst ganz vorn.
        String front = soleTitle(doc);
        for (int number = 1; number <= sources.size(); number++) {
            Placement placement = placements.get(number);
            if (placement == null || placement.kind() == Kind.JOIN) {
                continue;
            }
            SectionDocument.Section section = sources.get(number - 1);
            String anchor = placement.kind() == Kind.FRONT ? front : tails.getOrDefault(placement.target(),
                    placement.target());
            // Nur „nach aX“ springt über die Unterabschnitte von aX; „vorne“ bleibt direkt unter dem Titel.
            String after = anchor == null || placement.kind() == Kind.FRONT ? anchor
                    : behindDeeper(doc, anchor, section.level());
            Placed placed = place(doc, after, placement.kind() == Kind.FRONT && after == null, section);
            doc = placed.document();
            touched.addAll(placed.touched());
            if (placement.kind() == Kind.FRONT) {
                front = placed.last();
            } else {
                tails.put(placement.target(), placed.last());
            }
            lines[number - 1] = new Line(number, label(section), placement, placed.at(), false, How.VERBATIM, 0, 0,
                    "");
        }
        for (int number : fellBack) {
            SectionDocument.Section section = sources.get(number - 1);
            List<SectionDocument.Section> now = doc.sections();
            String after = now.isEmpty() ? null : now.get(now.size() - 1).id();
            Placed placed = place(doc, after, after == null, section);
            doc = placed.document();
            touched.addAll(placed.touched());
            lines[number - 1] = new Line(number, label(section), new Placement(Kind.END, null), placed.at(),
                    true, How.VERBATIM, 0, 0, "");
        }
        return new Result(doc, new ArrayList<>(touched), List.of(lines));
    }

    private record Placed(SectionDocument document, List<String> touched, String at, String last) {
    }

    /**
     * Der Abschnitt, hinter den ein neuer Abschnitt der Ebene {@code level} „nach {@code anchor}“ gehört: hinter
     * {@code anchor} und hinter allen direkt folgenden Abschnitten, die tiefer liegen als der neue. So bleiben
     * Unterabschnitte des Ziels unter ihrem Elternabschnitt; eine Einleitung (Ebene 0) bleibt direkt dahinter.
     */
    static String behindDeeper(SectionDocument doc, String anchor, int level) {
        List<SectionDocument.Section> all = doc.sections();
        int at = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id().equals(anchor)) {
                at = i;
                break;
            }
        }
        if (at < 0 || level == 0) {
            return anchor;
        }
        while (at + 1 < all.size() && all.get(at + 1).level() > level) {
            at++;
        }
        return all.get(at).id();
    }

    /** Die Titelzeile des Ziels: der erste Abschnitt, wenn er auf Ebene 1 steht und der einzige dort ist. */
    static String soleTitle(SectionDocument doc) {
        List<SectionDocument.Section> all = doc.sections();
        if (all.isEmpty() || all.get(0).level() != 1) {
            return null;
        }
        return all.stream().filter(section -> section.level() == 1).count() == 1 ? all.get(0).id() : null;
    }

    /**
     * Setzt einen Abschnitt der Quelle wörtlich hinter {@code after} (ganz vorn, wenn {@code front}). Eine Einleitung
     * ohne Überschrift wird an den Text davor angehängt, nur ganz vorn bleibt sie eine Einleitung: mitten im Dokument
     * gäbe es für sie keine Grenze.
     */
    private static Placed place(SectionDocument doc, String after, boolean front, SectionDocument.Section section) {
        if (section.level() > 0) {
            SectionDocument.Change change = doc.insertAfter(front ? null : after, section.level(), section.heading(),
                    section.text());
            List<String> ids = change.touched();
            return new Placed(change.document(), ids, ids.get(0), ids.get(ids.size() - 1));
        }
        if (section.text().isBlank()) {
            return new Placed(doc, List.of(), after == null ? "-" : after, after);
        }
        boolean intro = front || after == null;
        if (intro && (doc.sections().isEmpty() || doc.sections().get(0).level() > 0)) {
            SectionDocument.Change change = doc.insertIntroduction(section.text());
            List<String> ids = change.touched();
            return new Placed(change.document(), ids, ids.get(0), ids.get(ids.size() - 1));
        }
        String into = intro ? doc.sections().get(0).id() : after;
        SectionDocument.Section host = doc.section(into);
        SectionDocument.Change change = doc.replaceText(into, host.text().isBlank() ? section.text()
                : host.text() + "\n\n" + section.text());
        List<String> ids = change.touched();
        return new Placed(change.document(), ids, into, ids.isEmpty() ? into : ids.get(ids.size() - 1));
    }

    private static String label(SectionDocument.Section section) {
        return section.level() == 0 ? "Einleitung" : section.heading();
    }

    // ------------------------------------------------------------------ Info-Karte (§6)

    /**
     * Die Summen der Zusammenführung, die den gezeigten Stand des Dokuments ergeben hat, für die Zeile
     * „Zusammengeführt“ der Info-Karte; {@code null}, wenn es keine gab oder sie rückgängig gemacht wurde. Folgt dem
     * Verlauf wie „Rückgängig“: über die Vorgänger und bei einem rückgängig gemachten Stand über den Stand, den er
     * zurückgeholt hat.
     */
    public static String mergedNote(ChatArtifact artifact) {
        if (artifact == null || artifact.revisions().isEmpty()) {
            return null;
        }
        ChatArtifact.Revision revision = artifact.current();
        for (int guard = artifact.revisions().size() + 1; revision != null && guard > 0; guard--) {
            if (revision.note().startsWith(NOTE_PREFIX)) {
                return revision.note().substring(NOTE_PREFIX.length()).strip();
            }
            if (ChatArtifactStore.UNDO_NOTE.equals(revision.note())) {
                revision = restored(artifact, revision);
            } else {
                revision = revision.parent() > 0 ? artifact.revision(revision.parent()) : null;
            }
        }
        return null;
    }

    /** Der Stand, den ein „Rückgängig“ zurückgeholt hat: derselbe Vorgänger und dieselben Abschnitte. */
    private static ChatArtifact.Revision restored(ChatArtifact artifact, ChatArtifact.Revision undo) {
        List<ChatArtifact.Revision> all = artifact.revisions();
        for (int i = all.size() - 1; i >= 0; i--) {
            ChatArtifact.Revision each = all.get(i);
            if (each.number() < undo.number() && each.parent() == undo.parent()
                    && !ChatArtifactStore.UNDO_NOTE.equals(each.note())
                    && each.document().sections().equals(undo.document().sections())) {
                return each;
            }
        }
        return undo.parent() > 0 ? artifact.revision(undo.parent()) : null;
    }
}
