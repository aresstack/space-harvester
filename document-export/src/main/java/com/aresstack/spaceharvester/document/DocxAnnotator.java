package com.aresstack.spaceharvester.document;

import com.aresstack.spaceharvester.document.PdfAnnotator.Fact;
import com.aresstack.spaceharvester.document.PdfAnnotator.Hit;
import com.aresstack.spaceharvester.document.PdfAnnotator.Outcome;
import com.aresstack.spaceharvester.document.PdfAnnotator.Request;
import com.aresstack.spaceharvester.document.PdfAnnotator.Result;
import com.aresstack.spaceharvester.document.PdfAnnotator.Tone;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.poifs.crypt.Decryptor;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFComment;
import org.apache.poi.xwpf.usermodel.XWPFComments;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHyperlink;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTShd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTUnderline;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHighlightColor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STShd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STUnderline;

import javax.xml.namespace.QName;
import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Schreibt die Ergebnisse einer Analyse in eine Kopie des untersuchten Word-Dokuments ({@code .docx}), so wie
 * {@link PdfAnnotator} es für ein PDF tut (Angelo, 03.12.2026: „In einem Word-Dokument könnte man zum Beispiel auch
 * Kommentare machen“): Jede Angabe mit Textstelle bekommt einen Word-Kommentar („Information: Wert (Stand)“) und ist
 * in der Farbe ihres Stands unterstrichen, Schlagworte sind hervorgehoben (verneinte in Grau), und am Ende steht auf
 * einer neuen Seite die Analyse mit den festgestellten Angaben samt Sprung zur Stelle, den Angaben ohne Textstelle,
 * den offenen Punkten und den Schlagworten. Auftrag und Ergebnis sind die des PDF ({@link Request}, {@link Result}).
 *
 * <p>Gelesen wird der Fließtext samt Tabellen und Inhaltssteuerelementen, in Lesereihenfolge; Kopf- und Fußzeilen,
 * Fußnoten und Textfelder bleiben unberührt. Eine Textstelle mitten in einem Lauf teilt den Lauf, auch einen mit
 * Tabulatoren oder Zeilenumbrüchen; seine Formatierung bleibt. Ein Dokument ohne
 * Text und ein mit Kennwort geschütztes werden nicht verändert; das Ergebnis sagt, warum. Alte {@code .doc}-Dateien
 * kann diese Klasse nicht lesen.</p>
 */
public final class DocxAnnotator {

    static final String NO_TEXT = "Dieses Word-Dokument enthält keinen Text. Es wurde nicht annotiert.";
    static final String PASSWORD = "Das Dokument ist mit einem Kennwort geschützt und wird nicht verändert.";
    /** Text des Sprungs von einer Angabe der Analyse zu ihrer Textstelle. */
    static final String JUMP = "zur Stelle";
    static final String INITIALS = "SH";
    /** Vorsatz der Textmarken, zu denen die Analyse springt. */
    static final String BOOKMARK = "sh_stelle_";

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final QName ID = new QName(W, "id", "w");
    private static final QName NAME = new QName(W, "name", "w");
    private static final QName SPACE = new QName("http://www.w3.org/XML/1998/namespace", "space", "xml");
    /** Eintrag, an dem ein OLE2-Behälter als altes Word-Dokument zu erkennen ist. */
    private static final String OLD_WORD_ENTRY = "WordDocument";
    private static final String SIGNATURE_ORIGIN = "application/vnd.openxmlformats-package.digital-signature-origin";
    /** Elemente eines Absatzes, in denen Läufe liegen; gelöschter Text ({@code w:del}) zählt nicht. */
    private static final Set<String> RUN_CONTAINERS = Set.of("hyperlink", "smartTag", "ins", "fldSimple", "customXml",
            "sdt", "sdtContent");
    /** Elemente des Fließtexts, in denen Absätze liegen: Tabellen und Inhaltssteuerelemente samt ihren Teilen. */
    private static final Set<String> BLOCK_CONTAINERS = Set.of("tbl", "tr", "tc", "sdt", "sdtContent", "customXml");
    private static final QName PROPERTIES = new QName(W, "rPr");
    private static final String BULLET = "• ";
    private static final String LINK_COLOR = "1F5FAF";
    private static final String MUTED_COLOR = "6B6B6B";
    private static final String NOTICE_FILL = "FFF4CC";
    private static final int TITLE_SIZE = 16;
    private static final int HEADING_SIZE = 12;
    private static final int TEXT_SIZE = 10;
    private static final int SMALL_SIZE = 9;
    /** Einzug der Aufzählung und Abstände in Zwanzigstel Punkt, der Einheit von Word. */
    private static final int BULLET_INDENT = 240;
    private static final int HEADING_ABOVE = 240;
    private static final int LINE_BELOW = 60;

    /** Was Bytes für den annotierten Export sind. */
    public enum Kind {
        /** Ein Dokument im heutigen Word-Format ({@code .docx}); ob es sich lesen lässt, zeigt erst das Öffnen. */
        DOCX,
        /** Mit einem Kennwort verschlüsselt; der Inhalt ist ohne Kennwort nicht zu sehen. */
        PROTECTED,
        /** Das alte Word-Format ({@code .doc}), das diese Klasse nicht liest. */
        OLD_WORD,
        /** Etwas anderes. */
        OTHER
    }

    /** Erkennt am Inhalt, nicht am Namen, was {@code bytes} sind. */
    public static Kind kind(byte[] bytes) {
        FileMagic magic = bytes == null || bytes.length == 0 ? FileMagic.UNKNOWN : FileMagic.valueOf(bytes);
        if (magic == FileMagic.OOXML) {
            return Kind.DOCX;
        }
        if (magic != FileMagic.OLE2) {
            return Kind.OTHER;
        }
        // Ein verschlüsseltes .docx und ein altes .doc liegen beide in einem OLE2-Behälter; der Eintrag unterscheidet.
        try (POIFSFileSystem container = new POIFSFileSystem(new ByteArrayInputStream(bytes))) {
            if (container.getRoot().hasEntry(Decryptor.DEFAULT_POIFS_ENTRY)) {
                return Kind.PROTECTED;
            }
            return container.getRoot().hasEntry(OLD_WORD_ENTRY) ? Kind.OLD_WORD : Kind.OTHER;
        } catch (IOException | RuntimeException e) {
            return Kind.OTHER;
        }
    }

    /**
     * Prüft, ob sich das Dokument annotieren lässt, ohne etwas zu schreiben: leer, wenn ja; sonst das Ergebnis mit dem
     * Grund (kein Text, geschützt). So kann ein Auftrag die teure Analyse sparen.
     *
     * @throws IOException wenn die Bytes kein lesbares Word-Dokument sind
     */
    public static Optional<Result> refusal(byte[] docx) throws IOException {
        Objects.requireNonNull(docx, "docx");
        if (kind(docx) == Kind.PROTECTED) {
            return Optional.of(Result.refused(Outcome.PROTECTED, PASSWORD));
        }
        try (XWPFDocument document = open(docx)) {
            return paragraphs(document).stream().anyMatch(paragraph -> !text(paragraph).isBlank())
                    ? Optional.empty() : Optional.of(Result.refused(Outcome.NO_TEXT, NO_TEXT));
        }
    }

    /**
     * Schreibt die Angaben in eine Kopie von {@code docx}.
     *
     * @throws IOException wenn die Bytes kein lesbares Word-Dokument sind oder es sich nicht schreiben lässt
     */
    public Result annotate(byte[] docx, Request request) throws IOException {
        Objects.requireNonNull(docx, "docx");
        Objects.requireNonNull(request, "request");
        if (kind(docx) == Kind.PROTECTED) {
            return Result.refused(Outcome.PROTECTED, PASSWORD);
        }
        try (XWPFDocument document = open(docx)) {
            return annotate(document, request);
        }
    }

    private static XWPFDocument open(byte[] docx) throws IOException {
        try {
            return new XWPFDocument(new ByteArrayInputStream(docx));
        } catch (POIXMLException | IllegalArgumentException e) {
            throw new IOException("Kein lesbares Word-Dokument (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    private Result annotate(XWPFDocument document, Request request) throws IOException {
        List<CTP> paragraphs = paragraphs(document);
        // Der Text des Dokuments: die Absätze, je mit einem Zeilenumbruch getrennt; starts[i] ist der Anfang von i.
        StringBuilder whole = new StringBuilder();
        int[] starts = new int[paragraphs.size()];
        for (int index = 0; index < paragraphs.size(); index++) {
            starts[index] = whole.length();
            whole.append(text(paragraphs.get(index))).append('\n');
        }
        String text = whole.toString();
        if (text.isBlank()) {
            return Result.refused(Outcome.NO_TEXT, NO_TEXT);
        }

        List<Fact> unplaced = new ArrayList<>();
        // Nach Identität: Zwei gleichlautende Angaben können verschiedene Stellen meinen.
        Set<Fact> ambiguous = Collections.newSetFromMap(new IdentityHashMap<>());
        Map<String, Placement> placements = new LinkedHashMap<>();
        Map<String, List<int[]>> known = new HashMap<>();
        for (Fact fact : request.facts()) {
            if (fact.excerpt().isEmpty()) {
                unplaced.add(fact);
                continue;
            }
            List<int[]> spots = known.computeIfAbsent(fact.excerpt(), excerpt -> PassageLocator.locateAll(text, excerpt));
            int[] spot = fact.occurrence().pick(spots);
            if (spot == null) {
                unplaced.add(fact);
                if (!spots.isEmpty()) {
                    ambiguous.add(fact);
                }
                continue;
            }
            placements.computeIfAbsent(spot[0] + ":" + spot[1], key -> new Placement(spot[0], spot[1])).facts.add(fact);
        }
        List<Mark> marks = new ArrayList<>();
        Map<String, Term> terms = new LinkedHashMap<>();
        for (int index = 0; index < paragraphs.size(); index++) {
            String paragraph = text.substring(starts[index], end(starts, index, text));
            Map<String, Hit> hits = new LinkedHashMap<>();
            for (Hit hit : request.keywords().find(paragraph)) {
                hits.putIfAbsent(hit.start() + ":" + hit.end(), hit);
            }
            for (Hit hit : hits.values()) {
                Mark mark = new Mark(starts[index] + hit.start(), starts[index] + hit.end(), hit.negated());
                marks.add(mark);
                terms.computeIfAbsent(hit.term(), name -> new Term()).seen(mark);
            }
        }

        // Erst alle Läufe an den Grenzen der Stellen teilen, dann anbringen: Danach verschiebt sich nichts mehr.
        Layout layout = new Layout(paragraphs, starts, text.length());
        for (Placement placement : placements.values()) {
            layout.cut(placement.start);
            layout.cut(placement.end);
        }
        for (Mark mark : marks) {
            layout.cut(mark.start);
            layout.cut(mark.end);
        }
        Ids ids = new Ids(document);
        int placed = 0;
        for (var each = placements.values().iterator(); each.hasNext(); ) {
            Placement placement = each.next();
            List<XmlObject> runs = layout.runs(placement.start, placement.end);
            if (runs.isEmpty()) {
                // Die Stelle liegt in keinem Lauf mit Text (etwa nur in einem Zeilenumbruch): ohne Textstelle führen.
                unplaced.addAll(placement.facts);
                each.remove();
                continue;
            }
            placement.bookmark = BOOKMARK + ids.nextBookmark;
            bookmark(runs.get(0), ids.nextBookmark++, placement.bookmark);
            comment(document, ids, runs, placement.comment());
            for (XmlObject run : runs) {
                underline(run, placement.tone());
            }
            placed += placement.facts.size();
        }
        int keywordCount = 0;
        int negatedCount = 0;
        for (Mark mark : marks) {
            List<XmlObject> runs = layout.runs(mark.start, mark.end);
            if (runs.isEmpty()) {
                mark.dropped = true;
                continue;
            }
            mark.bookmark = BOOKMARK + ids.nextBookmark;
            bookmark(runs.get(0), ids.nextBookmark++, mark.bookmark);
            for (XmlObject run : runs) {
                highlight(run, mark.negated);
            }
            if (mark.negated) {
                negatedCount++;
            } else {
                keywordCount++;
            }
        }
        List<String> hints = new ArrayList<>(request.hints());
        if (!document.getPackage().getPartsByContentType(SIGNATURE_ORIGIN).isEmpty()) {
            hints.add(PdfAnnotator.SIGNED);
        }
        new Analysis(document).write(request, placements.values(), unplaced, ambiguous, terms, hints);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.write(out);
        return new Result(Outcome.ANNOTATED, out.toByteArray(), placed, unplaced.size(), keywordCount, negatedCount,
                "");
    }

    private static int end(int[] starts, int index, String text) {
        // ohne den Zeilenumbruch, der den Absatz vom nächsten trennt
        return (index + 1 < starts.length ? starts[index + 1] : text.length()) - 1;
    }

    // --- Text des Dokuments ---------------------------------------------------------------------------------------

    /** Die Absätze des Fließtexts in Lesereihenfolge, auch die in Tabellen und in Inhaltssteuerelementen. */
    private static List<CTP> paragraphs(XWPFDocument document) {
        List<CTP> all = new ArrayList<>();
        collectParagraphs(document.getDocument().getBody(), all);
        return all;
    }

    private static void collectParagraphs(XmlObject parent, List<CTP> all) {
        try (XmlCursor cursor = parent.newCursor()) {
            if (!cursor.toFirstChild()) {
                return;
            }
            do {
                QName name = cursor.getName();
                if (name == null || !W.equals(name.getNamespaceURI())) {
                    continue;
                }
                if ("p".equals(name.getLocalPart()) && cursor.getObject() instanceof CTP paragraph) {
                    all.add(paragraph);
                } else if (BLOCK_CONTAINERS.contains(name.getLocalPart())) {
                    collectParagraphs(cursor.getObject(), all);
                }
            } while (cursor.toNextSibling());
        }
    }

    /** Ein Lauf mit seinem Text und seiner Lage im Text des Absatzes. */
    private record Piece(XmlObject run, int start, int end) {
    }

    private static String text(CTP paragraph) {
        StringBuilder text = new StringBuilder();
        for (XmlObject run : runs(paragraph)) {
            text.append(text(run));
        }
        return text.toString();
    }

    private static List<Piece> pieces(CTP paragraph) {
        List<Piece> pieces = new ArrayList<>();
        int at = 0;
        for (XmlObject run : runs(paragraph)) {
            String text = text(run);
            pieces.add(new Piece(run, at, at + text.length()));
            at += text.length();
        }
        return pieces;
    }

    /** Die Läufe eines Absatzes in Lesereihenfolge, auch die in Hyperlinks und eingefügtem Text. */
    private static List<XmlObject> runs(XmlObject parent) {
        List<XmlObject> runs = new ArrayList<>();
        collectRuns(parent, runs);
        return runs;
    }

    private static void collectRuns(XmlObject parent, List<XmlObject> runs) {
        try (XmlCursor cursor = parent.newCursor()) {
            if (!cursor.toFirstChild()) {
                return;
            }
            do {
                QName name = cursor.getName();
                if (name == null || !W.equals(name.getNamespaceURI())) {
                    continue;
                }
                if ("r".equals(name.getLocalPart())) {
                    runs.add(cursor.getObject());
                } else if (RUN_CONTAINERS.contains(name.getLocalPart())) {
                    // Reihenfolge wahren: erst die Läufe dieses Behälters, dann weiter
                    collectRuns(cursor.getObject(), runs);
                }
            } while (cursor.toNextSibling());
        }
    }

    /** Der Text eines Laufs: seine Textstücke, Tabulatoren und Zeilenumbrüche als je ein Zeichen. */
    private static String text(XmlObject run) {
        StringBuilder text = new StringBuilder();
        try (XmlCursor cursor = run.newCursor()) {
            if (!cursor.toFirstChild()) {
                return "";
            }
            do {
                text.append(text(cursor));
            } while (cursor.toNextSibling());
        }
        return text.toString();
    }

    /** Was das Kind eines Laufs, auf dem {@code child} steht, zum Text beiträgt; leer für alles ohne Text. */
    private static String text(XmlCursor child) {
        QName name = child.getName();
        if (name == null || !W.equals(name.getNamespaceURI())) {
            return "";
        }
        return switch (name.getLocalPart()) {
            case "t" -> child.getTextValue();
            case "tab" -> "\t";
            case "br", "cr" -> "\n";
            case "noBreakHyphen" -> "-";
            default -> "";
        };
    }

    /**
     * Teilt einen Lauf nach {@code at} Zeichen: Der Lauf behält den Anfang, eine Kopie mit derselben Formatierung
     * dahinter den Rest. Auch ein Lauf mit mehreren Textstücken, Tabulatoren oder Zeilenumbrüchen wird geteilt; was
     * keinen Text trägt (ein Bild, eine Fußnote, ein Feldzeichen), bleibt genau einmal erhalten.
     */
    private static void split(XmlObject run, int at) {
        XmlObject tail;
        try (XmlCursor from = run.newCursor(); XmlCursor behind = run.newCursor()) {
            behind.toEndToken();
            behind.toNextToken();
            from.copyXml(behind);
            behind.toPrevSibling();
            tail = behind.getObject();
        }
        keep(run, at, true);
        keep(tail, at, false);
    }

    /**
     * Lässt dem Lauf nur seine Kinder vor ({@code head}) oder hinter der Stelle {@code split}; ein Textstück auf der
     * Stelle behält seinen Teil. Die Formatierung bleibt immer, ein Kind ohne Text genau an der Stelle bleibt vorn.
     */
    private static void keep(XmlObject run, int split, boolean head) {
        List<XmlObject> dropped = new ArrayList<>();
        try (XmlCursor cursor = run.newCursor()) {
            if (!cursor.toFirstChild()) {
                return;
            }
            int at = 0;
            do {
                if (PROPERTIES.equals(cursor.getName())) {
                    continue;
                }
                String text = text(cursor);
                int end = at + text.length();
                if (at < split && split < end) {
                    cursor.setTextValue(head ? text.substring(0, split - at) : text.substring(split - at));
                    // Leerzeichen am Rand eines geteilten Textstücks gingen sonst verloren.
                    cursor.setAttributeText(SPACE, "preserve");
                } else if (head != (text.isEmpty() ? at <= split : end <= split)) {
                    dropped.add(cursor.getObject());
                }
                at = end;
            } while (cursor.toNextSibling());
        }
        for (XmlObject child : dropped) {
            try (XmlCursor cursor = child.newCursor()) {
                cursor.removeXml();
            }
        }
    }

    /** Die Absätze mit ihren Läufen; teilt Läufe an Grenzen und liefert die Läufe eines Bereichs. */
    private static final class Layout {

        private final List<CTP> paragraphs;
        private final int[] starts;
        private final int length;

        Layout(List<CTP> paragraphs, int[] starts, int length) {
            this.paragraphs = paragraphs;
            this.starts = starts;
            this.length = length;
        }

        private int paragraphAt(int offset) {
            int index = 0;
            while (index + 1 < starts.length && starts[index + 1] <= offset) {
                index++;
            }
            return index;
        }

        /** Sorgt dafür, dass bei {@code offset} eine Laufgrenze liegt. */
        void cut(int offset) {
            if (offset <= 0 || offset >= length) {
                return;
            }
            int index = paragraphAt(offset);
            int local = offset - starts[index];
            for (Piece piece : pieces(paragraphs.get(index))) {
                if (piece.start() < local && local < piece.end()) {
                    split(piece.run(), local - piece.start());
                    return;
                }
            }
        }

        /** Die Läufe mit Text, die den Bereich berühren, in Lesereihenfolge; über Absätze hinweg. */
        List<XmlObject> runs(int start, int end) {
            List<XmlObject> runs = new ArrayList<>();
            for (int index = paragraphAt(start); index < paragraphs.size() && starts[index] < end; index++) {
                int from = start - starts[index];
                int to = end - starts[index];
                for (Piece piece : pieces(paragraphs.get(index))) {
                    if (piece.end() > piece.start() && piece.end() > from && piece.start() < to) {
                        runs.add(piece.run());
                    }
                }
            }
            return runs;
        }
    }

    // --- Anbringen ------------------------------------------------------------------------------------------------

    /** Die nächsten freien Nummern für Kommentare und Textmarken; vorhandene bleiben. */
    private static final class Ids {

        private int nextComment;
        private int nextBookmark;

        Ids(XWPFDocument document) {
            XWPFComments comments = document.getDocComments();
            if (comments != null) {
                for (XWPFComment comment : comments.getComments()) {
                    nextComment = Math.max(nextComment, number(comment.getId()) + 1);
                }
            }
            XmlObject[] bookmarks = document.getDocument().selectPath(
                    "declare namespace w='" + W + "' .//w:bookmarkStart");
            for (XmlObject bookmark : bookmarks) {
                try (XmlCursor cursor = bookmark.newCursor()) {
                    nextBookmark = Math.max(nextBookmark, number(cursor.getAttributeText(ID)) + 1);
                }
            }
        }

        private static int number(String id) {
            try {
                return id == null ? -1 : Integer.parseInt(id.strip());
            } catch (NumberFormatException e) {
                return -1;
            }
        }
    }

    /** Eine Textmarke unmittelbar vor {@code run}: das Ziel eines Sprungs aus der Analyse. */
    private static void bookmark(XmlObject run, int id, String name) {
        try (XmlCursor cursor = run.newCursor()) {
            cursor.beginElement(new QName(W, "bookmarkStart", "w"));
            cursor.insertAttributeWithValue(ID, String.valueOf(id));
            cursor.insertAttributeWithValue(NAME, name);
            cursor.toNextToken();
            cursor.beginElement(new QName(W, "bookmarkEnd", "w"));
            cursor.insertAttributeWithValue(ID, String.valueOf(id));
        }
    }

    /** Ein Kommentar über die Läufe: Bereich vom ersten bis zum letzten, dahinter der Verweis. */
    private static void comment(XWPFDocument document, Ids ids, List<XmlObject> runs, String text) {
        XWPFComments comments = document.getDocComments() == null ? document.createComments()
                : document.getDocComments();
        String id = String.valueOf(ids.nextComment++);
        XWPFComment comment = comments.createComment(new BigInteger(id));
        comment.setAuthor(PdfAnnotator.AUTHOR);
        comment.setInitials(INITIALS);
        comment.setDate(Calendar.getInstance());
        for (String line : text.split("\n")) {
            comment.createParagraph().createRun().setText(line);
        }
        try (XmlCursor cursor = runs.get(0).newCursor()) {
            cursor.beginElement(new QName(W, "commentRangeStart", "w"));
            cursor.insertAttributeWithValue(ID, id);
        }
        try (XmlCursor cursor = runs.get(runs.size() - 1).newCursor()) {
            cursor.toEndToken();
            cursor.toNextToken();
            cursor.beginElement(new QName(W, "commentRangeEnd", "w"));
            cursor.insertAttributeWithValue(ID, id);
            cursor.toNextToken();
            cursor.beginElement(new QName(W, "r", "w"));
            cursor.beginElement(new QName(W, "commentReference", "w"));
            cursor.insertAttributeWithValue(ID, id);
        }
    }

    private static CTRPr properties(XmlObject run) {
        CTR typed = (CTR) run;
        return typed.isSetRPr() ? typed.getRPr() : typed.addNewRPr();
    }

    /**
     * Unterstreicht den Lauf in der Farbe des Stands. Formatierung des Originals wird nie ersetzt (UX-Manager,
     * 03.12.2026): Ist der Lauf schon unterstrichen, bleibt seine Unterstreichung; der Kommentar zeigt die Stelle.
     */
    private static void underline(XmlObject run, Tone tone) {
        CTRPr properties = properties(run);
        if (properties.sizeOfUArray() > 0) {
            return;
        }
        CTUnderline underline = properties.addNewU();
        underline.setVal(STUnderline.SINGLE);
        underline.setColor(hex(tone.color()));
    }

    /** Hebt den Lauf hervor, gelb oder (verneint) hellgrau; eine Hervorhebung des Originals bleibt. */
    private static void highlight(XmlObject run, boolean negated) {
        CTRPr properties = properties(run);
        if (properties.sizeOfHighlightArray() > 0) {
            return;
        }
        properties.addNewHighlight().setVal(negated ? STHighlightColor.LIGHT_GRAY : STHighlightColor.YELLOW);
    }

    private static String hex(Color color) {
        return String.format(Locale.ROOT, "%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
    }

    /** Angaben, die an derselben Textstelle stehen: ein Kommentar mit einer Zeile je Angabe. */
    private static final class Placement {

        private final int start;
        private final int end;
        private final List<Fact> facts = new ArrayList<>();
        private String bookmark;

        Placement(int start, int end) {
            this.start = start;
            this.end = end;
        }

        /** Die Farbe der Stelle: die schwerste Aussage ihrer Angaben. */
        Tone tone() {
            Tone tone = Tone.EXPLICIT;
            for (Fact fact : facts) {
                if (fact.tone().ordinal() > tone.ordinal() && !fact.tone().marker()) {
                    tone = fact.tone();
                }
            }
            return tone;
        }

        String comment() {
            StringBuilder comment = new StringBuilder();
            for (Fact fact : facts) {
                if (comment.length() > 0) {
                    comment.append('\n');
                }
                comment.append(fact.noted());
            }
            return comment.toString();
        }
    }

    /** Eine Schlagwort-Stelle im Text des Dokuments. */
    private static final class Mark {

        private final int start;
        private final int end;
        private final boolean negated;
        private String bookmark;
        private boolean dropped;

        Mark(int start, int end, boolean negated) {
            this.start = start;
            this.end = end;
            this.negated = negated;
        }
    }

    /** Ein Schlagwort über das ganze Dokument: seine Stellen. */
    private static final class Term {

        private final List<Mark> marks = new ArrayList<>();

        void seen(Mark mark) {
            marks.add(mark);
        }

        private List<Mark> shown() {
            return marks.stream().filter(mark -> !mark.dropped).toList();
        }

        int count() {
            return shown().size();
        }

        int negated() {
            return (int) shown().stream().filter(mark -> mark.negated).count();
        }

        /** Die erste Stelle für den Sprung aus der Analyse; eine nicht verneinte geht vor. */
        String jump() {
            return shown().stream().filter(mark -> !mark.negated).findFirst()
                    .or(() -> shown().stream().findFirst()).map(mark -> mark.bookmark).orElse(null);
        }
    }

    // --- Analyse am Ende ------------------------------------------------------------------------------------------

    /** Die Analyse am Ende des Dokuments, auf einer neuen Seite; ohne Formatvorlagen, damit sie überall gleich aussieht. */
    private static final class Analysis {

        private final XWPFDocument document;

        Analysis(XWPFDocument document) {
            this.document = document;
        }

        void write(Request request, Iterable<Placement> placements, List<Fact> unplaced, Set<Fact> ambiguous,
                   Map<String, Term> terms, List<String> hints) {
            XWPFParagraph title = document.createParagraph();
            title.setPageBreak(true);
            run(title, PdfAnnotator.ANALYSIS_TITLE, TITLE_SIZE, true, null);
            if (!request.title().isEmpty()) {
                run(document.createParagraph(), request.title(), TEXT_SIZE, false, MUTED_COLOR);
            }
            XWPFParagraph notice = document.createParagraph();
            CTShd fill = notice.getCTP().isSetPPr() && notice.getCTP().getPPr().isSetShd()
                    ? notice.getCTP().getPPr().getShd()
                    : (notice.getCTP().isSetPPr() ? notice.getCTP().getPPr() : notice.getCTP().addNewPPr()).addNewShd();
            fill.setVal(STShd.CLEAR);
            fill.setColor("auto");
            fill.setFill(NOTICE_FILL);
            run(notice, PdfAnnotator.NOTICE, TEXT_SIZE, true, null);
            boolean any = false;
            for (Placement placement : placements) {
                for (Fact fact : placement.facts) {
                    if (!any) {
                        heading(PdfAnnotator.FACTS_TITLE);
                        legend();
                        any = true;
                    }
                    XWPFParagraph line = bullet(fact.noted(), hex(fact.tone().color()));
                    jump(line, placement.bookmark);
                }
            }
            if (!unplaced.isEmpty()) {
                heading(PdfAnnotator.UNPLACED_TITLE);
                for (Fact fact : unplaced) {
                    bullet(fact.noted(), null);
                    if (!fact.excerpt().isEmpty()) {
                        XWPFRun excerpt = run(indented(), "„" + fact.excerpt() + "“", SMALL_SIZE, false, MUTED_COLOR);
                        excerpt.setItalic(true);
                    }
                    if (ambiguous.contains(fact)) {
                        run(indented(), PdfAnnotator.AMBIGUOUS, SMALL_SIZE, false, MUTED_COLOR);
                    }
                }
            }
            if (!request.open().isEmpty()) {
                heading(PdfAnnotator.OPEN_TITLE);
                for (String open : request.open()) {
                    bullet(open, null);
                }
            }
            if (!terms.isEmpty()) {
                heading(PdfAnnotator.KEYWORDS_TITLE);
                for (Map.Entry<String, Term> term : new TreeMap<>(terms).entrySet()) {
                    XWPFParagraph line = bullet(term.getKey() + " (" + places(term.getValue()) + ")", MUTED_COLOR);
                    jump(line, term.getValue().jump());
                }
            }
            if (!hints.isEmpty()) {
                heading(PdfAnnotator.HINTS_TITLE);
                for (String hint : hints) {
                    bullet(hint, null);
                }
            }
        }

        /** „3 Stellen, davon 1 verneint“. */
        private static String places(Term term) {
            int count = term.count();
            int negated = term.negated();
            String places = count + (count == 1 ? " Stelle" : " Stellen");
            if (negated == count) {
                return places + ", verneint";
            }
            return negated == 0 ? places : places + ", davon " + negated + " verneint";
        }

        private void heading(String text) {
            XWPFParagraph heading = document.createParagraph();
            heading.setSpacingBefore(HEADING_ABOVE);
            heading.setSpacingAfter(LINE_BELOW);
            heading.setKeepNext(true);
            run(heading, text, HEADING_SIZE, true, null);
        }

        /** Die drei Farben der Unterstreichung mit ihrem Wort, je in ihrer Farbe unterstrichen. */
        private void legend() {
            XWPFParagraph legend = document.createParagraph();
            legend.setSpacingAfter(LINE_BELOW);
            Tone[] tones = {Tone.EXPLICIT, Tone.DERIVED, Tone.CONFLICT};
            String[] words = {PdfAnnotator.LEGEND_EXPLICIT, PdfAnnotator.LEGEND_DERIVED, PdfAnnotator.LEGEND_CONFLICT};
            for (int index = 0; index < tones.length; index++) {
                if (index > 0) {
                    run(legend, "   ", SMALL_SIZE, false, MUTED_COLOR);
                }
                XWPFRun word = run(legend, words[index], SMALL_SIZE, false, MUTED_COLOR);
                word.setUnderline(UnderlinePatterns.SINGLE);
                word.setUnderlineColor(hex(tones[index].color()));
            }
        }

        /** Eine Zeile der Aufzählung; {@code bulletColor} färbt nur den Punkt. */
        private XWPFParagraph bullet(String text, String bulletColor) {
            XWPFParagraph line = document.createParagraph();
            line.setAlignment(ParagraphAlignment.LEFT);
            line.setIndentationLeft(BULLET_INDENT);
            line.setIndentationHanging(BULLET_INDENT);
            line.setSpacingAfter(LINE_BELOW);
            XWPFRun point = run(line, BULLET, TEXT_SIZE, bulletColor != null, bulletColor);
            point.setBold(bulletColor != null);
            run(line, text, TEXT_SIZE, false, null);
            return line;
        }

        private XWPFParagraph indented() {
            XWPFParagraph line = document.createParagraph();
            line.setIndentationLeft(BULLET_INDENT);
            line.setSpacingAfter(LINE_BELOW);
            return line;
        }

        /** Hängt den Sprung zur Textmarke an die Zeile; ohne Textmarke nichts. */
        private static void jump(XWPFParagraph line, String bookmark) {
            if (bookmark == null) {
                return;
            }
            run(line, "  ", TEXT_SIZE, false, null);
            CTHyperlink link = line.getCTP().addNewHyperlink();
            link.setAnchor(bookmark);
            CTR run = link.addNewR();
            run.addNewT().setStringValue(JUMP);
            CTRPr properties = run.addNewRPr();
            properties.addNewColor().setVal(LINK_COLOR);
            properties.addNewU().setVal(STUnderline.SINGLE);
            properties.addNewSz().setVal(BigInteger.valueOf(TEXT_SIZE * 2L));
        }

        private static XWPFRun run(XWPFParagraph paragraph, String text, int size, boolean bold, String color) {
            XWPFRun run = paragraph.createRun();
            run.setText(text);
            run.setFontSize(size);
            run.setBold(bold);
            if (color != null) {
                run.setColor(color);
            }
            return run;
        }
    }
}
