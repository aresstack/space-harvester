package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.AccountNumbers.NumberHit;
import com.aresstack.spaceharvester.application.deadlines.AccountNumbers.NumberLabel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.ACCOUNT_LABELS;
import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.ACCOUNT_WORD;
import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.BOUNDARY_LABELS;
import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.numbers;
import static com.aresstack.spaceharvester.application.deadlines.IdentifierExtractor.BOOK_ADVANCE_WORD;
import static com.aresstack.spaceharvester.application.deadlines.IdentifierExtractor.BOOK_CUSTODY_WORD;
import static com.aresstack.spaceharvester.application.deadlines.IdentifierExtractor.PASS_THROUGH;

/**
 * Der Aufbau eines Dokuments im {@link FlowText Lesetext}: Kopf, Betreff, Bezüge und Sachverhalte. Die Mustersuche
 * liest daraus ihre Felder; die KI-Stufe und die Validierung bekommen dieselben Sachverhalte über
 * {@link IdentifierExtractor#parts}.
 *
 * <p>Ein Brief (Anrede auf der ersten Seite) hat einen Kopf bis zur Anrede. Betreff und Bezug laufen dort über
 * mehrere Zeilen und beginnen nie einen Sachverhalt, auch wenn ein Kennzeichen oder ein Buch darin steht; ein Betreff
 * ohne Beschriftung ist der Absatz direkt vor dem Bezug. Der Text nach der Anrede ist ein Sachverhalt, solange keine
 * Überschrift und kein anderes Konto einen neuen beginnt. Ohne Anrede beginnt ein Sachverhalt an einer
 * Überschriftzeile mit Buch oder Abschnitt und an einer Kontogrenze; der Kopf reicht bis zum ersten Sachverhalt.
 *
 * <p>Eine Kontogrenze belegt ein weiteres Konto. Die Nummer hinter einem Kontowort („Vorschusskonto 0755 1234“) ist
 * dafür nur ein Beleg, nie ein Anfang: Erst eine zweite, andere Nummer trennt, siehe {@link #accountStart}.
 *
 * <p>Eine Vorschrift oder ein Nachschlagetext hat keine Sachverhalte; {@link #referenceReason} sagt, woran das
 * erkannt wurde.
 */
final class DecreeLayout {

    /** Länger ist keine Überschrift mehr, sondern Text. */
    private static final int HEADING_MAX_CHARS = 100;
    /** Rund eine Briefseite: Nur dort stehen Anrede, Betreff und Bezug eines Briefs und das Inhaltsverzeichnis. */
    private static final int FIRST_PAGE_CHARS = 4000;
    /** Ab so vielen Überschriften ohne ein einziges Konto ist ein Text ohne Briefkopf eine Vorschrift. */
    private static final int REFERENCE_MIN_HEADINGS = 5;

    private static final Pattern SECTION_HEADING = Pattern.compile(
            "^(?:\\d+\\.?\\s*)?(?:Unterabschnitt|Abschnitt|UNTERABSCHNITT|ABSCHNITT)\\s+\\d+");
    /** Eine Überschrift beginnt mit einem Großbuchstaben oder einer Nummer, nie klein wie eine Fortsetzungszeile. */
    private static final Pattern HEADING_START = Pattern.compile("^[\\p{Lu}\\d§(]");
    private static final Pattern NUMBERED = Pattern.compile("^\\d+[.)]\\s");
    /** Zeilenende, nach dem die nächste Zeile neu beginnt. */
    private static final Pattern ENDS_UNIT = Pattern.compile("[.!?:]$");
    /** „Beschriftung: Wert“; solche Zeilen gehören zu keinem Satz. */
    static final Pattern LABEL_LINE = Pattern.compile("^\\s*[\\p{L}][\\p{L} .\\-/]{1,40}:\\s*\\S");
    /** Die Beschriftungen eines Geschäftszeichens. */
    static final String FILE_LABELS = "Geschäftszeichen|Aktenzeichen|GZ|Az";
    /** Zeilen mit Dokumentbeschriftung beginnen nie einen Sachverhalt, auch wenn ein Buch darin steht. */
    private static final Pattern DOCUMENT_LINE = Pattern.compile("(?i)^\\s*(?:Betreff|Bezug|" + FILE_LABELS + ")\\b");
    /** Geschäftszeichen oder DOK-Kennung am Zeilenanfang: Das Dokument ist ein Vorgang, keine Vorschrift. */
    private static final Pattern FILE_LINE = Pattern.compile(
            "(?im)^\\s*(?:" + FILE_LABELS + "|DOK)\\b\\s*[:.]?\\s*\\S");

    /** Die Anrede beendet den Kopf eines Briefs. */
    private static final Pattern SALUTATION = Pattern.compile(
            "(?i)^\\s*(?:sehr\\s+(?:geehrte|verehrte)|guten\\s+tag\\b|liebe[r]?\\s+(?:kolleg|frau|herr))");
    private static final Pattern SUBJECT_START = Pattern.compile("(?i)^\\s*(?:Betreff|Betr\\.)(?!\\p{L})\\s*[:.]?\\s*");
    private static final Pattern REFERENCE_START = Pattern.compile(
            "(?i)^\\s*Bezug(?!\\p{L})(?!\\s+(?:nehmend|genommen))\\s*[:.]?\\s*");
    /** Beschriftungen des Kopfs; an ihnen endet ein mehrzeiliger Betreff oder Bezug. */
    private static final Pattern HEAD_LABEL = Pattern.compile("(?i)^\\s*(?:Betreff|Betr\\.|Bezug|Anlagen?|"
            + FILE_LABELS + "|DOK|Datum|Referat|Seite\\s+\\d)(?!\\p{L})");
    /** „hier: …“ setzt den Betreff fort, auch wenn es wie „Beschriftung: Wert“ aussieht. */
    private static final Pattern HERE = Pattern.compile("(?i)^\\s*hier\\s*:");
    /** Zeilen des Absenderblocks sind kein Betreff. */
    private static final Pattern INFO_LINE = Pattern.compile("(?i)@|\\bwww\\.|^\\s*(?:Tel|Telefon|Fax|E-Mail|Mail)\\b");
    /** Wovon ein Dokument zu Vorschüssen und Verwahrungen spricht: Vorschuss, Vorschüsse, Verwahrung, Verwahrkonto. */
    private static final Pattern TOPIC = Pattern.compile("(?i)\\b(?:Vorsch(?:u(?:ss|ß)|üsse)|Verwahr)\\p{L}*");
    /** Woran eine Vorschrift oder ein Nachschlagetext zu erkennen ist: eine Zeile, die nur dieses Wort trägt. */
    private static final Pattern REFERENCE_MARKER = Pattern.compile(
            "(?im)^\\s*(Inhaltsverzeichnis|Inhaltsübersicht|Gliederung|Glossar)\\s*:?\\s*$");

    final FlowText flow;
    final String text;
    final List<Line> lines;
    /** Zeilen eines Betreffs oder Bezugs; sie beginnen nie einen Sachverhalt. */
    final boolean[] blockLine;
    final List<Block> blocks = new ArrayList<>();
    final List<Matter> matters;
    /** Bis hier stehen die Angaben zum Dokument: bis zur Anrede, ohne Anrede bis zum ersten Sachverhalt. */
    final int headEnd;
    /** Warum das Dokument eine Vorschrift oder ein Nachschlagetext ist; leer bei einem Einzelfall. */
    final String referenceReason;

    private DecreeLayout(FlowText flow) {
        this.flow = flow;
        this.text = flow.text();
        this.lines = lines(text);
        this.blockLine = new boolean[lines.size()];
        int salutation = salutation();
        boolean letter = salutation >= 0;
        if (letter) {
            unlabelledSubject(salutation);
        }
        List<int[]> starts = starts(salutation); // {Zeile, 1 = Überschrift}
        long headings = starts.stream().filter(start -> start[1] == 1).count();
        if (letter && (starts.isEmpty() ? signals(salutation) : starts.get(0)[1] == 0)) {
            // Im Brief gehört der Text ab der Anrede zum ersten Sachverhalt, nicht erst ab dem ersten Kennzeichen.
            int body = firstBodyLine(salutation);
            if (starts.isEmpty()) {
                if (body < lines.size()) {
                    starts.add(new int[]{body, 0});
                }
            } else {
                starts.get(0)[0] = Math.min(starts.get(0)[0], body);
            }
        }
        this.referenceReason = letter ? "" : referenceReason(headings);
        if (!referenceReason.isEmpty()) {
            starts.clear();
        }
        this.matters = matters(starts);
        this.headEnd = letter ? lines.get(salutation).start()
                : matters.isEmpty() ? text.length() : matters.get(0).start();
    }

    /** Der Aufbau des Texts; gelesen wird sein {@link FlowText Lesetext}. */
    static DecreeLayout of(String original) {
        return new DecreeLayout(FlowText.of(original));
    }

    private static List<Line> lines(String text) {
        List<Line> lines = new ArrayList<>();
        int offset = 0;
        while (true) {
            int end = text.indexOf('\n', offset);
            if (end < 0) {
                lines.add(new Line(offset, text.length()));
                return lines;
            }
            lines.add(new Line(offset, end));
            offset = end + 1;
        }
    }

    String line(int index) {
        Line line = lines.get(index);
        return text.substring(line.start(), line.end());
    }

    int lineAt(int offset) {
        int low = 0;
        int high = lines.size() - 1;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (lines.get(middle).start() <= offset) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }

    boolean inBlock(int offset) {
        return blockLine[lineAt(offset)];
    }

    /** Der Betreff, wenn es einen gibt. */
    Optional<Block> subject() {
        return blocks.stream().filter(Block::subject).findFirst();
    }

    /** Die Zeile der Anrede auf der ersten Seite, sonst -1. */
    private int salutation() {
        for (int i = 0; i < lines.size() && lines.get(i).start() < FIRST_PAGE_CHARS; i++) {
            if (SALUTATION.matcher(line(i)).find()) {
                return i;
            }
        }
        return -1;
    }

    private int firstBodyLine(int salutation) {
        int body = salutation + 1;
        while (body < lines.size() && line(body).isBlank()) {
            body++;
        }
        return body;
    }

    /**
     * Betreff ohne Beschriftung (Brief): der Absatz direkt vor dem ersten Bezug, wenn der Kopf keinen
     * beschrifteten Betreff hat. Zeilen des Absenderblocks, Datumszeilen und Beschriftungen gehören nicht dazu.
     */
    private void unlabelledSubject(int salutation) {
        for (int reference = 0; reference < salutation; reference++) {
            String line = line(reference);
            if (SUBJECT_START.matcher(line).find()) {
                return;
            }
            if (REFERENCE_START.matcher(line).find()) {
                int first = reference;
                while (first > 0 && subjectLine(first - 1)) {
                    first--;
                }
                if (first < reference) {
                    addBlock(new Block(true, false, first, reference - 1, lines.get(first).start()));
                }
                return;
            }
        }
    }

    private boolean subjectLine(int index) {
        String line = line(index);
        return !line.isBlank() && !HEAD_LABEL.matcher(line).find() && !LABEL_LINE.matcher(line).find()
                && !INFO_LINE.matcher(line).find() && IdentifierNormalizer.datesIn(line).isEmpty();
    }

    private void addBlock(Block block) {
        blocks.add(block);
        for (int i = block.firstLine(); i <= block.lastLine(); i++) {
            blockLine[i] = true;
        }
    }

    /** Der beschriftete Betreff oder Bezug, der in dieser Zeile beginnt, samt Fortsetzungszeilen; sonst leer. */
    private Optional<Block> blockAt(int index, int limit) {
        String line = line(index);
        Matcher start = SUBJECT_START.matcher(line);
        boolean subject = start.find();
        if (!subject) {
            start = REFERENCE_START.matcher(line);
            if (!start.find()) {
                return Optional.empty();
            }
        }
        int indent = indent(line);
        int last = index;
        while (last + 1 < limit && continuesBlock(last + 1, indent)) {
            last++;
        }
        return Optional.of(new Block(subject, true, index, last, lines.get(index).start() + start.end()));
    }

    /**
     * Ob die Zeile den Betreff oder Bezug darüber fortsetzt: nie an einer Beschriftung des Kopfs (auch eingerückt
     * nicht), sonst eingerückt immer und bündig bis zur Leerzeile, zur nächsten Beschriftung, zu einem Satzende oder
     * zu einer nummerierten Überschrift. „hier: …“ setzt immer fort.
     */
    private boolean continuesBlock(int index, int indent) {
        String line = line(index);
        if (line.isBlank() || blockLine[index] || SALUTATION.matcher(line).find()) {
            return false;
        }
        if (HERE.matcher(line).find()) {
            return true;
        }
        if (HEAD_LABEL.matcher(line).find()) {
            return false;
        }
        if (indent(line) > indent) {
            return true;
        }
        if (LABEL_LINE.matcher(line).find() || ENDS_UNIT.matcher(line(index - 1).strip()).find()) {
            return false;
        }
        return !(NUMBERED.matcher(line.strip()).find() && headingText(line.strip()));
    }

    private static int indent(String line) {
        int indent = 0;
        while (indent < line.length() && (line.charAt(indent) == ' ' || line.charAt(indent) == '\t')) {
            indent++;
        }
        return indent;
    }

    /**
     * Die Anfänge der Sachverhalte als {Zeile, 1 = Überschrift}. Nebenbei entstehen die Blöcke Betreff und Bezug:
     * im Brief nur vor der Anrede, sonst nur vor dem ersten Sachverhalt.
     */
    private List<int[]> starts(int salutation) {
        boolean letter = salutation >= 0;
        List<List<Mark>> marks = boundaryMarks();
        List<int[]> starts = new ArrayList<>();
        Seen seen = new Seen();
        int index = 0;
        while (index < lines.size()) {
            boolean head = letter ? index < salutation : starts.isEmpty();
            if (head && !blockLine[index]) {
                Optional<Block> block = blockAt(index, letter ? salutation : lines.size());
                if (block.isPresent()) {
                    addBlock(block.get());
                    index = block.get().lastLine() + 1;
                    continue;
                }
            }
            if (blockLine[index] || (letter && index <= salutation)) {
                index++;
                continue;
            }
            boolean heading = heading(index);
            Optional<AccountStart> account = heading ? Optional.empty()
                    : accountStart(index, marks.get(index), seen, starts.isEmpty());
            if (starts.isEmpty() && account.filter(AccountStart::other).isPresent()) {
                // Die Nummer davor stand hinter einem Kontowort und hat nichts begonnen: Ihr Sachverhalt beginnt
                // rückwirkend an ihrem Absatz, im Brief nie vor dem Text nach der Anrede.
                starts.add(new int[]{Math.max(paragraphStart(seen.firstLine), salutation + 1), 0});
            }
            if (heading || account.isPresent()) {
                int start = heading ? index : account.get().line();
                starts.add(new int[]{start, heading ? 1 : 0});
                seen.clear();
                for (int line = start; line < index; line++) {
                    seen.add(marks.get(line), line); // der Absatzanfang gehört schon zum neuen Sachverhalt
                }
            }
            seen.add(marks.get(index), index);
            index++;
        }
        return starts;
    }

    /**
     * Je Zeile die Nummern, an denen eine Kontogrenze liegen kann: Bewirtschafternummern und Objektkonten, die dort
     * hinter ihrer Beschriftung beginnen, und die Nummer hinter einem Kontowort, wenn ihre Stellenzahl sie als
     * Objektkonto ausweist. Eine abgeleitete Lesung trennt nie stärker als die beschriftete: Die zehnstellige Nummer
     * hinter einem Kontowort ist wie die Buchungsstelle keine Grenze. Keine Grenze ist auch eine verneinte Nennung
     * und eine Nummer, die vorher schon hinter einer Beschriftung stand; die ist ein Rückverweis, kein weiteres Konto.
     */
    private List<List<Mark>> boundaryMarks() {
        List<List<Mark>> marks = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            marks.add(new ArrayList<>());
        }
        for (NumberLabel label : BOUNDARY_LABELS) {
            for (NumberHit hit : numbers(label, text, 0, text.length())) {
                if (hit.position() == 0) {
                    marks.get(lineAt(hit.labelStart())).add(new Mark(hit.key(), hit.digits(), hit.labelStart(), false));
                }
            }
        }
        Map<String, Integer> labelled = labelledNumbers();
        for (NumberHit hit : numbers(ACCOUNT_WORD, text, 0, text.length())) {
            Optional<String> key = AccountNumbers.wordKey(hit).filter(AccountNumbers::isBoundary);
            boolean reference = labelled.getOrDefault(hit.digits(), text.length()) < hit.labelStart();
            if (hit.position() == 0 && key.isPresent() && !reference && !negated(hit.labelStart())) {
                marks.get(lineAt(hit.labelStart())).add(new Mark(key.get(), hit.digits(), hit.labelStart(), true));
            }
        }
        return marks;
    }

    /** Je Nummer die erste Stelle im Dokument, an der sie hinter einer Beschriftung steht. */
    private Map<String, Integer> labelledNumbers() {
        Map<String, Integer> first = new HashMap<>();
        for (NumberLabel label : ACCOUNT_LABELS) {
            for (NumberHit hit : numbers(label, text, 0, text.length())) {
                first.merge(hit.digits(), hit.start(), Math::min);
            }
        }
        return first;
    }

    /**
     * Ob die Nennung an dieser Stelle verneint ist: Die Verneinung steht in ihrem Teilsatz vor ihr („nicht für das
     * Vorschusskonto …“). Eine Verneinung dahinter gehört zur Aussage über das Konto („Für das Vorschusskonto …
     * gilt dies nicht“, „… dürfen die Beträge nicht über … hinaus bestehen“) und lässt die Nennung gelten: Eine zu
     * viel gezogene Grenze ist sichtbar, eine fehlende schreibt Angaben still dem falschen Konto zu. Gelesen wird
     * ihr Absatz.
     */
    private boolean negated(int offset) {
        int first = lineAt(offset);
        int last = first;
        while (first > 0 && !line(first - 1).isBlank()) {
            first--;
        }
        while (last + 1 < lines.size() && !line(last + 1).isBlank()) {
            last++;
        }
        int from = lines.get(first).start();
        return Negations.before(text.substring(from, lines.get(last).end()), offset - from);
    }

    /**
     * Die Zeile, in der wegen eines Kontos ein Sachverhalt beginnt, sonst leer. Das erste beschriftete Kennzeichen
     * beginnt den ersten. Danach in einer Zeile „Beschriftung: Wert“ jede wiederholte Beschriftung; im Fließtext nur
     * eine andere Nummer als bisher, und nur in einem neuen Absatz, dessen Anfang dann die Grenze ist.
     *
     * <p>Die Nummer hinter einem Kontowort zählt immer wie Fließtext: Sie beginnt nie den ersten Sachverhalt und
     * wiederholt keine Beschriftung. Als andere Nummer desselben Kennzeichens trennt sie aber, und eine beschriftete
     * Nummer im Fließtext trennt auch von ihr.
     */
    private Optional<AccountStart> accountStart(int index, List<Mark> marks, Seen seen, boolean first) {
        boolean labelled = false;
        for (Mark mark : marks) {
            labelled |= !mark.derived();
            boolean tabular = !mark.derived()
                    && text.substring(lines.get(index).start(), mark.labelStart()).isBlank();
            if (tabular && (first || seen.repeats(mark.key()))) {
                return Optional.of(new AccountStart(index, false));
            }
            if (!tabular && seen.hasOther(mark.key(), mark.digits())) {
                int paragraph = paragraphStart(index);
                if (paragraph > seen.lastLine(mark.key())) {
                    return Optional.of(new AccountStart(paragraph, true));
                }
            }
        }
        return first && labelled ? Optional.of(new AccountStart(index, false)) : Optional.empty();
    }

    /** Die erste Zeile des Absatzes; davor steht eine Leerzeile, ein Betreff oder ein Bezug. */
    private int paragraphStart(int index) {
        int paragraph = index;
        while (paragraph > 0 && !line(paragraph - 1).isBlank() && !blockLine[paragraph - 1]) {
            paragraph--;
        }
        return paragraph;
    }

    /**
     * Überschrift eines Sachverhalts: kurze Zeile ohne Satzende und ohne Datum, mit Buch oder mit Abschnitt am
     * Anfang, die nicht den Satz der Vorzeile fortsetzt. Eine nummerierte Zeile („1. Vorschussbuch“) setzt nie fort.
     */
    private boolean heading(int index) {
        String stripped = line(index).strip();
        if (!headingText(stripped)) {
            return false;
        }
        return NUMBERED.matcher(stripped).find() || !continuesLine(index);
    }

    private static boolean headingText(String stripped) {
        if (stripped.isEmpty() || stripped.length() > HEADING_MAX_CHARS || stripped.endsWith(".")
                || DOCUMENT_LINE.matcher(stripped).find() || !HEADING_START.matcher(stripped).find()
                || !IdentifierNormalizer.datesIn(stripped).isEmpty()) {
            return false;
        }
        return BOOK_ADVANCE_WORD.matcher(stripped).find() || BOOK_CUSTODY_WORD.matcher(stripped).find()
                || SECTION_HEADING.matcher(stripped).find();
    }

    /** Ob die Zeile den Text der Vorzeile fortsetzt: Die Vorzeile ist weder leer noch zu Ende noch eine Angabe. */
    private boolean continuesLine(int index) {
        if (index == 0) {
            return false;
        }
        String before = line(index - 1);
        return !before.isBlank() && !ENDS_UNIT.matcher(before.strip()).find()
                && !LABEL_LINE.matcher(before).find();
    }

    /**
     * Ob der Brief von einem Konto oder von Vorschüssen und Verwahrungen handelt: im Betreff oder im Text nach der
     * Anrede, auch ohne Überschrift und ohne Beschriftung. Eine Rechnung mit Zahlungsfrist ist damit kein Sachverhalt.
     */
    private boolean signals(int salutation) {
        int from = lines.get(salutation).end();
        if (TOPIC.matcher(text).region(from, text.length()).find()
                || PASS_THROUGH.matcher(text).region(from, text.length()).find()) {
            return true;
        }
        for (Block block : blocks) {
            if (block.subject() && TOPIC.matcher(text)
                    .region(block.valueStart(), lines.get(block.lastLine()).end()).find()) {
                return true;
            }
        }
        for (NumberLabel label : ACCOUNT_LABELS) {
            if (!numbers(label, text, from, text.length()).isEmpty()) {
                return true;
            }
        }
        return !numbers(ACCOUNT_WORD, text, from, text.length()).isEmpty();
    }

    /**
     * Warum der Text eine Vorschrift oder ein Nachschlagetext ist, sonst leer. Nie mit Geschäftszeichen,
     * DOK-Kennung, Betreff oder Bezug auf der ersten Seite; dann ein Inhaltsverzeichnis oder Glossar, oder viele
     * Überschriften ohne ein einziges Konto.
     */
    private String referenceReason(long headings) {
        int firstPage = Math.min(text.length(), FIRST_PAGE_CHARS);
        if (!blocks.isEmpty() || FILE_LINE.matcher(text).region(0, firstPage).find()) {
            return "";
        }
        String head = "kein Geschäftszeichen, kein Betreff, kein Bezug und keine Anrede";
        Matcher marker = REFERENCE_MARKER.matcher(text).region(0, firstPage);
        if (marker.find()) {
            return head + ", aber „" + marker.group(1) + "“ auf der ersten Seite";
        }
        boolean accounts = BOUNDARY_LABELS.stream()
                .anyMatch(label -> !numbers(label, text, 0, text.length()).isEmpty());
        if (headings >= REFERENCE_MIN_HEADINGS && !accounts) {
            return head + ", aber " + headings + " Überschriften ohne Konto";
        }
        return "";
    }

    private List<Matter> matters(List<int[]> starts) {
        List<Matter> matters = new ArrayList<>();
        for (int i = 0; i < starts.size(); i++) {
            Line line = lines.get(starts.get(i)[0]);
            int start = line.start();
            int end = i + 1 < starts.size() ? lines.get(starts.get(i + 1)[0]).start() : text.length();
            boolean heading = starts.get(i)[1] == 1;
            matters.add(new Matter(start, end, heading ? text.substring(start, line.end()).strip()
                    : "Sachverhalt " + (i + 1), heading ? line.end() : start));
        }
        return matters;
    }

    /** Ein Sachverhalt: Bereich im Lesetext und seine Überschrift (oder „Sachverhalt n“). */
    record Matter(int start, int end, String heading, int headingEnd) {
    }

    /** Eine Zeile des Lesetexts. */
    record Line(int start, int end) {
    }

    /** Betreff oder Bezug über eine oder mehrere Zeilen; {@code valueStart} ist die Stelle hinter der Beschriftung. */
    record Block(boolean subject, boolean labelled, int firstLine, int lastLine, int valueStart) {
    }

    /**
     * Eine Nummer, an der eine Kontogrenze liegen kann.
     *
     * @param derived hinter einem Kontowort gelesen; das Kennzeichen sagt dann die Stellenzahl, keine Beschriftung
     */
    private record Mark(String key, String digits, int labelStart, boolean derived) {
    }

    /**
     * Der Anfang eines Sachverhalts an einer Kontogrenze.
     *
     * @param other wegen einer anderen Nummer als bisher, also nach der Regel für Fließtext
     */
    private record AccountStart(int line, boolean other) {
    }

    /** Die Kennzeichen, die im laufenden Sachverhalt schon standen. */
    private static final class Seen {

        /** Kennzeichen hinter ihrer Beschriftung; nur sie kann eine Zeile wiederholen. */
        private final Set<String> labelled = new HashSet<>();
        private final Set<String> keys = new HashSet<>();
        private final Set<String> values = new HashSet<>();
        /** Je Kennzeichen die letzte Zeile mit einer Nummer hinter einem Kontowort. */
        private final Map<String, Integer> derivedLines = new HashMap<>();
        /** Die letzte Zeile mit einem beschrifteten Kennzeichen. */
        private int labelledLine = -1;
        int firstLine = -1;

        /** Ob diese Beschriftung schon stand. */
        boolean repeats(String key) {
            return labelled.contains(key);
        }

        /** Ob zu diesem Kennzeichen schon eine andere Nummer stand, beschriftet oder hinter einem Kontowort. */
        boolean hasOther(String key, String digits) {
            return keys.contains(key) && !values.contains(key + "=" + digits);
        }

        /**
         * Die letzte Zeile, hinter der ein Absatz für dieses Kennzeichen neu beginnt: die letzte mit einem
         * beschrifteten Kennzeichen, gleich welchem, und die letzte mit einer Nummer desselben Kennzeichens hinter
         * einem Kontowort. Eine abgeleitete Nummer hält nur ihr eigenes Kennzeichen auf; an den Grenzen der anderen
         * ändert ein Kontowort nichts.
         */
        int lastLine(String key) {
            return Math.max(labelledLine, derivedLines.getOrDefault(key, -1));
        }

        void add(List<Mark> marks, int line) {
            for (Mark mark : marks) {
                if (mark.derived()) {
                    derivedLines.put(mark.key(), line);
                } else {
                    labelled.add(mark.key());
                    labelledLine = line;
                }
                keys.add(mark.key());
                values.add(mark.key() + "=" + mark.digits());
                firstLine = firstLine < 0 ? line : firstLine;
            }
        }

        void clear() {
            labelled.clear();
            keys.clear();
            values.clear();
            derivedLines.clear();
            labelledLine = -1;
            firstLine = -1;
        }
    }
}
