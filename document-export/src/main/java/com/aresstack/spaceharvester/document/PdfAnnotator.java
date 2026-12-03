package com.aresstack.spaceharvester.document;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationHighlight;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationUnderline;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Schreibt die Ergebnisse einer Analyse in eine Kopie des untersuchten PDF, damit jemand sie beim Lesen direkt an der
 * Stelle sieht (Angelo, 03.12.2026): Jede Angabe mit Textstelle wird unterstrichen und trägt einen Kommentar
 * („Information: Wert (Stand)“), Schlagworte werden wie mit einem Textmarker hervorgehoben (verneinte in Grau mit
 * Hinweis), und am Ende steht eine Analyseseite mit den festgestellten Angaben samt Sprung zur Stelle, den Angaben
 * ohne Textstelle, den offenen Punkten und den Schlagworten. Das Original wird nie verändert; das Ergebnis ist eine
 * Arbeitskopie.
 *
 * <p>Kommentare und Markierungen sind gewöhnliche PDF-Anmerkungen ({@code Underline}, {@code Highlight}); jeder
 * übliche Betrachter zeigt sie und führt sie in seiner Kommentarliste. Ein PDF ohne Text (reiner Scan) und ein
 * geschütztes PDF werden nicht verändert; das Ergebnis sagt, warum.</p>
 */
public final class PdfAnnotator {

    /** Verfasser aller Anmerkungen, wie ihn der Betrachter in der Kommentarliste zeigt. */
    public static final String AUTHOR = "Space Harvester";
    /** Überschrift der Analyseseite. */
    public static final String ANALYSIS_TITLE = "Analyse";
    /** Fester Hinweis auf der Analyseseite: Die Angaben sind Vorarbeit, keine Prüfung. */
    public static final String NOTICE = "Experimentell, nicht fachlich geprüft. Die Angaben sind maschinell erzeugte "
            + "Vorarbeit und ersetzen keine Prüfung.";
    static final String FACTS_TITLE = "Festgestellte Angaben";
    static final String UNPLACED_TITLE = "Angaben ohne Textstelle im Dokument";
    static final String OPEN_TITLE = "Offene Punkte zur Prüfung";
    static final String KEYWORDS_TITLE = "Schlagworte";
    static final String HINTS_TITLE = "Hinweise";
    /** Angelo, 03.12.2026: für gescannte PDFs nur die Meldung, zuerst die Texterkennung laufen zu lassen. */
    static final String NO_TEXT = "Dieses PDF enthält keinen Text, vermutlich ein Scan. Es wurde nicht annotiert. "
            + "Bitte zuerst im Text-Reiter die Texterkennung (OCR) starten.";
    static final String PASSWORD = "Das PDF ist mit einem Passwort geschützt und wird nicht verändert.";
    static final String ENCRYPTED = "Das PDF ist geschützt und wird nicht verändert.";
    static final String SIGNED = "Das Original ist signiert. Diese Arbeitskopie trägt Kommentare; die Signatur gilt "
            + "nur für das Original.";
    static final String SUBJECT_FACT = "Extraktion";
    static final String SUBJECT_KEYWORD = "Schlagwort";
    static final String NEGATED_SUFFIX = " (hier verneint)";
    /** Unter einer Angabe, deren Auszug mehrfach im Dokument steht, ohne dass feststeht, welche Stelle gemeint ist. */
    static final String AMBIGUOUS = "Der Auszug steht mehrfach im Dokument. Welche Stelle gemeint ist, ist nicht "
            + "eindeutig.";
    /** Legende unter „Festgestellte Angaben“: die drei Farben der Unterstreichung. */
    static final String LEGEND_EXPLICIT = "ausdrücklich im Text";
    static final String LEGEND_DERIVED = "abgeleitet";
    static final String LEGEND_CONFLICT = "Widerspruch";
    private static final String NOTE_JOIN = ", ";
    /** Zeile eines Schlagworts auf der Analyseseite: verneinte Stellen neben den übrigen bzw. nur verneinte. */
    private static final String NEGATED_ON = ", verneint auf ";
    private static final String NEGATED_ONLY = " (nur verneint)";

    private static final PDRectangle SHEET = PDRectangle.A4;
    private static final float MARGIN = 56f;
    private static final float TITLE_SIZE = 16f;
    private static final float HEADING_SIZE = 12f;
    private static final float TEXT_SIZE = 10f;
    private static final float SMALL_SIZE = 8.5f;
    private static final float LEADING = 1.4f;
    private static final float PAGE_COLUMN = 64f;
    private static final float BULLET_INDENT = 12f;
    private static final float MARKER_OPACITY = 0.45f;
    /** Strichstärke der Unterstreichung in Punkt. */
    private static final float UNDERLINE_WIDTH = 1.6f;
    /** Legende der Analyseseite: Länge des Farbstrichs und Abstand zum Wort. */
    private static final float LEGEND_STROKE = 18f;
    private static final float LEGEND_GAP = 4f;
    /** Abstand über der Stelle, zu der ein Sprung von der Analyseseite führt. */
    private static final float JUMP_ABOVE = 36f;
    private static final Color TEXT = new Color(0x1F, 0x2A, 0x37);
    private static final Color MUTED = new Color(0x6B, 0x6B, 0x6B);
    private static final Color LINK = new Color(0x1F, 0x5F, 0xAF);
    private static final Color RULE = new Color(0xBF, 0xC7, 0xD0);
    private static final Color NOTICE_FILL = new Color(0xFF, 0xF4, 0xCC);

    /** Aussage einer Markierung; bestimmt Art und Farbe der Anmerkung. */
    public enum Tone {
        /** Steht ausdrücklich im Dokument: grün unterstrichen. */
        EXPLICIT(new Color(0x1E, 0x8E, 0x3E), false),
        /** Aus dem Dokument abgeleitet: orange unterstrichen. */
        DERIVED(new Color(0xD9, 0x82, 0x00), false),
        /** Widersprüchliche Aussagen: rot unterstrichen. */
        CONFLICT(new Color(0xC6, 0x28, 0x28), false),
        /** Schlagwort: gelber Textmarker. */
        KEYWORD(new Color(0xFF, 0xE6, 0x33), true),
        /** Verneintes Schlagwort: grauer Textmarker. */
        NEGATED(new Color(0xB8, 0xBE, 0xC6), true);

        private final Color color;
        private final boolean marker;

        Tone(Color color, boolean marker) {
            this.color = color;
            this.marker = marker;
        }

        /** Die Farbe der Anmerkung. */
        public Color color() {
            return color;
        }

        /** Ob die Stelle wie mit einem Textmarker hervorgehoben wird (sonst unterstrichen). */
        public boolean marker() {
            return marker;
        }
    }

    /**
     * Die wievielte Stelle eines Auszugs gemeint ist, wenn er im Dokument mehrfach steht: gezählt in Lesereihenfolge
     * im Text, den die Analyse gelesen hat ({@link PassageLocator#locateAll}).
     *
     * @param index Nummer der Stelle ab 1, {@code 0} unbekannt
     * @param total wie oft der Auszug in jenem Text steht, {@code 0} unbekannt
     */
    public record Occurrence(int index, int total) {

        /** Nicht bekannt: Die Angabe wird nur platziert, wenn ihr Auszug im PDF genau einmal steht. */
        public static final Occurrence UNKNOWN = new Occurrence(0, 0);

        public Occurrence {
            if (index < 1 || total < index) {
                index = 0;
                total = 0;
            }
        }

        boolean known() {
            return index > 0;
        }

        /**
         * Die gemeinte unter den Stellen, an denen der Auszug im Dokument steht ({@code spots} in Lesereihenfolge);
         * {@code null}, wenn er fehlt oder mehrfach steht und sich nicht sicher sagen lässt, welche Stelle die
         * Analyse meint. Steht er mehrfach, gilt die Nummer der Analyse nur, wenn das Dokument ihn genauso oft führt
         * wie der Text, den die Analyse gelesen hat. Geraten wird nie: Eine Unterstreichung an der falschen Stelle
         * (etwa an einer verneinten Wiederholung) wäre ein falscher Beleg.
         */
        <T> T pick(List<T> spots) {
            if (spots.size() == 1) {
                return spots.get(0);
            }
            return known() && total == spots.size() ? spots.get(index - 1) : null;
        }
    }

    /**
     * Eine Angabe der Analyse.
     *
     * @param label      Name der Information, etwa „Bewirtschafternummer“
     * @param value      Wert; leer, wenn es keinen gibt
     * @param state      Stand für Menschen, etwa „ausdrücklich“
     * @param excerpt    wörtlicher Auszug der Fundstelle; leer ohne (die Angabe steht dann nur auf der Analyseseite)
     * @param tone       Aussage, bestimmt die Farbe
     * @param note       Erläuterung, leer ohne
     * @param occurrence welche Stelle gemeint ist, wenn der Auszug mehrfach im Dokument steht
     */
    public record Fact(String label, String value, String state, String excerpt, Tone tone, String note,
                       Occurrence occurrence) {
        public Fact {
            label = label == null ? "" : label.strip();
            value = value == null ? "" : value.strip();
            state = state == null ? "" : state.strip();
            excerpt = excerpt == null ? "" : excerpt.strip();
            Objects.requireNonNull(tone, "tone");
            note = note == null ? "" : note.strip();
            occurrence = occurrence == null ? Occurrence.UNKNOWN : occurrence;
        }

        /** Eine Angabe, von der nicht bekannt ist, welche von mehreren gleichen Stellen gemeint ist. */
        public Fact(String label, String value, String state, String excerpt, Tone tone, String note) {
            this(label, value, state, excerpt, tone, note, Occurrence.UNKNOWN);
        }

        /** „Information: Wert (Stand)“, wie der Kommentar und die Analyseseite es schreiben. */
        public String line() {
            StringBuilder line = new StringBuilder(label);
            if (!value.isEmpty()) {
                line.append(": ").append(value);
            }
            if (!state.isEmpty()) {
                line.append(" (").append(state).append(')');
            }
            return line.toString();
        }

        /** {@link #line()} mit der Erläuterung dahinter, etwa „Fristende: 31.12.2026 (abgeleitet), aus …“. */
        public String noted() {
            return note.isEmpty() ? line() : line() + NOTE_JOIN + note;
        }
    }

    /**
     * Ein Schlagwort im Text einer Seite.
     *
     * @param start   Anfang im Seitentext
     * @param end     Ende (exklusiv)
     * @param term    das Schlagwort, wie es auf der Analyseseite heißt
     * @param negated ob die Stelle das Schlagwort verneint („keine durchlaufenden Gelder“)
     */
    public record Hit(int start, int end, String term, boolean negated) {
    }

    /** Sucht Schlagworte im Text einer Seite; die Fachlogik kennt die Begriffe, der Annotierer nicht. */
    public interface Keywords {

        /** Ohne Schlagworte. */
        Keywords NONE = pageText -> List.of();

        /** Alle Stellen im Seitentext, auch verneinte. */
        List<Hit> find(String pageText);
    }

    /**
     * Was in das PDF geschrieben wird.
     *
     * @param title    Name des Dokuments für die Analyseseite
     * @param facts    Angaben der Analyse in Lieferreihenfolge
     * @param keywords Schlagwortsuche je Seite
     * @param open     offene Punkte, die zu prüfen sind, je ein Satz
     * @param hints    Hinweise zum Ergebnis als Ganzes (etwa: nur die Mustersuche ist gelaufen)
     */
    public record Request(String title, List<Fact> facts, Keywords keywords, List<String> open, List<String> hints) {
        public Request {
            title = title == null ? "" : title.strip();
            facts = List.copyOf(facts);
            keywords = keywords == null ? Keywords.NONE : keywords;
            open = List.copyOf(open);
            hints = List.copyOf(hints);
        }
    }

    /** Was aus dem PDF geworden ist. */
    public enum Outcome {
        /** Die Kopie trägt Anmerkungen und die Analyseseite. */
        ANNOTATED,
        /** Das PDF hat keinen Text (reiner Scan); nichts geschrieben. */
        NO_TEXT,
        /** Das PDF ist geschützt; nichts geschrieben. */
        PROTECTED
    }

    /**
     * Ergebnis eines Laufs.
     *
     * @param outcome  was geschehen ist
     * @param pdf      die annotierte Kopie; leer, wenn nichts geschrieben wurde
     * @param placed   Angaben, die an ihrer Textstelle stehen
     * @param unplaced Angaben, die nur auf der Analyseseite stehen
     * @param keywords hervorgehobene Schlagwort-Stellen, ohne verneinte
     * @param negated  verneinte Schlagwort-Stellen
     * @param reason   Satz für den Benutzer, wenn nichts geschrieben wurde; sonst leer
     */
    public record Result(Outcome outcome, byte[] pdf, int placed, int unplaced, int keywords, int negated,
                         String reason) {

        static Result refused(Outcome outcome, String reason) {
            return new Result(outcome, new byte[0], 0, 0, 0, 0, reason);
        }

        /** Ob eine annotierte Kopie vorliegt. */
        public boolean annotated() {
            return outcome == Outcome.ANNOTATED;
        }
    }

    /**
     * Prüft, ob sich das PDF annotieren lässt, ohne etwas zu schreiben: leer, wenn ja; sonst das Ergebnis mit dem
     * Grund (kein Text, geschützt). So kann ein Auftrag die teure Analyse für ein PDF sparen, das er nicht annotieren
     * kann.
     *
     * @throws IOException wenn das PDF beschädigt ist
     */
    public static Optional<Result> refusal(byte[] pdf) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        PDDocument opened;
        try {
            opened = Loader.loadPDF(pdf, "", null, null, IOUtils.createMemoryOnlyStreamCache());
        } catch (InvalidPasswordException e) {
            return Optional.of(Result.refused(Outcome.PROTECTED, PASSWORD));
        }
        try (PDDocument document = opened) {
            if (document.isEncrypted()) {
                return Optional.of(Result.refused(Outcome.PROTECTED, ENCRYPTED));
            }
            for (int page = 0; page < document.getNumberOfPages(); page++) {
                if (!PdfPageText.read(document, page).isBlank()) {
                    return Optional.empty();
                }
            }
            return Optional.of(Result.refused(Outcome.NO_TEXT, NO_TEXT));
        }
    }

    /**
     * Schreibt die Angaben in eine Kopie von {@code pdf}.
     *
     * @throws IOException wenn das PDF beschädigt ist oder sich nicht schreiben lässt
     */
    public Result annotate(byte[] pdf, Request request) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        Objects.requireNonNull(request, "request");
        PDDocument opened;
        try {
            opened = Loader.loadPDF(pdf, "", null, null, IOUtils.createMemoryOnlyStreamCache());
        } catch (InvalidPasswordException e) {
            return Result.refused(Outcome.PROTECTED, PASSWORD);
        }
        try (PDDocument document = opened) {
            if (document.isEncrypted()) {
                return Result.refused(Outcome.PROTECTED, ENCRYPTED);
            }
            return annotate(document, request);
        }
    }

    private Result annotate(PDDocument document, Request request) throws IOException {
        int pages = document.getNumberOfPages();
        List<Fact> waiting = new ArrayList<>();
        List<Fact> unplaced = new ArrayList<>();
        // Nach Identität: Zwei gleichlautende Angaben können verschiedene Stellen meinen.
        Set<Fact> ambiguous = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Fact fact : request.facts()) {
            (fact.excerpt().isEmpty() ? unplaced : waiting).add(fact);
        }
        Map<String, Placement> placements = new LinkedHashMap<>();
        Map<String, Term> terms = new LinkedHashMap<>();
        int keywordCount = 0;
        int negatedCount = 0;
        boolean anyText = false;
        List<PdfPageText> texts = new ArrayList<>();
        for (int index = 0; index < pages; index++) {
            PdfPageText text = PdfPageText.read(document, index);
            texts.add(text);
            anyText |= !text.isBlank();
        }
        if (!anyText) {
            return Result.refused(Outcome.NO_TEXT, NO_TEXT);
        }
        Map<String, List<Spot>> spots = new HashMap<>();
        for (Fact fact : waiting) {
            List<Spot> found = spots.computeIfAbsent(fact.excerpt(), excerpt -> spots(texts, excerpt));
            Spot spot = fact.occurrence().pick(found);
            if (spot == null) {
                unplaced.add(fact);
                if (!found.isEmpty()) {
                    ambiguous.add(fact);
                }
                continue;
            }
            placements.computeIfAbsent(spot.index() + ":" + spot.start() + ":" + spot.end(),
                    key -> new Placement(spot.index(), document.getPage(spot.index()), spot.quads())).facts.add(fact);
        }
        for (int index = 0; index < pages; index++) {
            PdfPageText text = texts.get(index);
            if (text.isBlank()) {
                continue;
            }
            PDPage page = document.getPage(index);
            List<PDAnnotation> annotations = page.getAnnotations();
            Map<String, Hit> hits = new LinkedHashMap<>();
            for (Hit hit : request.keywords().find(text.text())) {
                hits.putIfAbsent(hit.start() + ":" + hit.end(), hit);
            }
            for (Hit hit : hits.values()) {
                List<float[]> quads = text.quads(hit.start(), hit.end());
                if (quads.isEmpty()) {
                    continue;
                }
                Tone tone = hit.negated() ? Tone.NEGATED : Tone.KEYWORD;
                annotations.add(markup(tone, quads, SUBJECT_KEYWORD,
                        SUBJECT_KEYWORD + ": " + hit.term() + (hit.negated() ? NEGATED_SUFFIX : ""), page, document));
                Term term = terms.computeIfAbsent(hit.term(), name -> new Term());
                (hit.negated() ? term.negated : term.pages).add(index + 1);
                term.seen(page, quads, hit.negated());
                if (hit.negated()) {
                    negatedCount++;
                } else {
                    keywordCount++;
                }
            }
            page.setAnnotations(annotations);
        }
        for (Placement placement : placements.values()) {
            List<PDAnnotation> annotations = placement.page.getAnnotations();
            annotations.add(markup(placement.tone(), placement.quads, SUBJECT_FACT, placement.comment(),
                    placement.page, document));
            placement.page.setAnnotations(annotations);
        }
        List<String> hints = new ArrayList<>(request.hints());
        if (!document.getSignatureDictionaries().isEmpty()) {
            hints.add(SIGNED);
        }
        new Sheet(document).write(request, placements.values(), unplaced, ambiguous, terms, hints);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.save(out);
        int placed = placements.values().stream().mapToInt(placement -> placement.facts.size()).sum();
        return new Result(Outcome.ANNOTATED, out.toByteArray(), placed, unplaced.size(), keywordCount, negatedCount,
                "");
    }

    /** Eine Stelle eines Auszugs im PDF: Seite ab 0, Bereich im Seitentext und seine Flächen. */
    private record Spot(int index, int start, int end, List<float[]> quads) {
    }

    /** Alle Stellen des Auszugs über alle Seiten, in Lesereihenfolge; nur solche, die sich markieren lassen. */
    private static List<Spot> spots(List<PdfPageText> texts, String excerpt) {
        List<Spot> all = new ArrayList<>();
        for (int index = 0; index < texts.size(); index++) {
            PdfPageText text = texts.get(index);
            if (text.isBlank()) {
                continue;
            }
            for (int[] found : PassageLocator.locateAll(text.text(), excerpt)) {
                List<float[]> quads = text.quads(found[0], found[1]);
                if (!quads.isEmpty()) {
                    all.add(new Spot(index, found[0], found[1], quads));
                }
            }
        }
        return all;
    }

    /** Eine Unterstreichung oder Textmarkierung mit Kommentar über {@code quads}. */
    private static PDAnnotationTextMarkup markup(Tone tone, List<float[]> quads, String subject, String comment,
                                                 PDPage page, PDDocument document) {
        PDAnnotationTextMarkup annotation = tone.marker() ? new PDAnnotationHighlight() : new PDAnnotationUnderline();
        float[] points = new float[quads.size() * 8];
        for (int i = 0; i < quads.size(); i++) {
            System.arraycopy(quads.get(i), 0, points, i * 8, 8);
        }
        annotation.setQuadPoints(points);
        annotation.setRectangle(PdfPageText.bounds(quads));
        annotation.setColor(new PDColor(tone.color().getRGBColorComponents(null), PDDeviceRGB.INSTANCE));
        if (tone.marker()) {
            annotation.setConstantOpacity(MARKER_OPACITY);
        } else {
            PDBorderStyleDictionary line = new PDBorderStyleDictionary();
            line.setWidth(UNDERLINE_WIDTH);
            annotation.setBorderStyle(line);
        }
        annotation.setContents(comment);
        annotation.setTitlePopup(AUTHOR);
        annotation.setSubject(subject);
        Calendar now = Calendar.getInstance();
        annotation.setCreationDate(now);
        annotation.setModifiedDate(now);
        annotation.setPrinted(true);
        annotation.setPage(page);
        annotation.constructAppearances(document);
        return annotation;
    }

    /** Angaben, die an derselben Textstelle stehen: eine Anmerkung mit einer Zeile je Angabe. */
    private static final class Placement {

        private final int index;
        private final PDPage page;
        private final List<float[]> quads;
        private final List<Fact> facts = new ArrayList<>();

        Placement(int index, PDPage page, List<float[]> quads) {
            this.index = index;
            this.page = page;
            this.quads = quads;
        }

        /** Die auffälligste Aussage der Angaben: Widerspruch vor abgeleitet vor ausdrücklich. */
        Tone tone() {
            Tone tone = Tone.EXPLICIT;
            for (Fact fact : facts) {
                if (fact.tone() == Tone.CONFLICT) {
                    return Tone.CONFLICT;
                }
                if (fact.tone() == Tone.DERIVED) {
                    tone = Tone.DERIVED;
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

    /** Ein Schlagwort über das ganze Dokument: Seiten mit Stellen, Seiten mit verneinten Stellen. */
    private static final class Term {

        private final TreeSet<Integer> pages = new TreeSet<>();
        private final TreeSet<Integer> negated = new TreeSet<>();
        private PDPage jumpPage;
        private float jumpTop;
        private boolean jumpNegated = true;

        /** Merkt die erste Stelle für den Sprung von der Analyseseite; eine nicht verneinte geht vor. */
        void seen(PDPage page, List<float[]> quads, boolean negated) {
            if (jumpPage == null || (jumpNegated && !negated)) {
                jumpPage = page;
                jumpTop = PdfPageText.bounds(quads).getUpperRightY();
                jumpNegated = negated;
            }
        }
    }

    /** Die Analyseseite am Ende: schreibt von oben nach unten und beginnt bei Bedarf ein neues Blatt. */
    private static final class Sheet {

        private final PDDocument document;
        private final PdfFonts fonts;
        private PDPage page;
        private PDPageContentStream stream;
        private float y;

        Sheet(PDDocument document) throws IOException {
            this.document = document;
            this.fonts = PdfFonts.dejaVu(document);
        }

        void write(Request request, Iterable<Placement> placements, List<Fact> unplaced, Set<Fact> ambiguous,
                   Map<String, Term> terms, List<String> hints) throws IOException {
            newPage();
            try {
                line(ANALYSIS_TITLE, fonts.bold, TITLE_SIZE, TEXT, 0, width());
                if (!request.title().isEmpty()) {
                    paragraph(request.title(), fonts.regular, TEXT_SIZE, MUTED, 0, width());
                }
                y -= 6f;
                notice();
                boolean any = false;
                for (Placement placement : placements) {
                    for (Fact fact : placement.facts) {
                        if (!any) {
                            heading(FACTS_TITLE);
                            legend();
                            any = true;
                        }
                        fact(fact, placement);
                    }
                }
                if (!unplaced.isEmpty()) {
                    heading(UNPLACED_TITLE);
                    for (Fact fact : unplaced) {
                        bullet(fact.noted(), TEXT);
                        if (!fact.excerpt().isEmpty()) {
                            paragraph("„" + fact.excerpt() + "“", fonts.italic, SMALL_SIZE, MUTED, BULLET_INDENT,
                                    width() - BULLET_INDENT);
                        }
                        if (ambiguous.contains(fact)) {
                            paragraph(AMBIGUOUS, fonts.regular, SMALL_SIZE, MUTED, BULLET_INDENT,
                                    width() - BULLET_INDENT);
                        }
                    }
                }
                if (!request.open().isEmpty()) {
                    heading(OPEN_TITLE);
                    for (String open : request.open()) {
                        bullet(open, TEXT);
                    }
                }
                if (!terms.isEmpty()) {
                    heading(KEYWORDS_TITLE);
                    for (Map.Entry<String, Term> term : terms.entrySet()) {
                        keyword(term.getKey(), term.getValue());
                    }
                }
                if (!hints.isEmpty()) {
                    heading(HINTS_TITLE);
                    for (String hint : hints) {
                        bullet(hint, TEXT);
                    }
                }
            } finally {
                stream.close();
            }
        }

        private static String pages(TreeSet<Integer> pages) {
            StringBuilder text = new StringBuilder(pages.size() == 1 ? "Seite " : "Seiten ");
            boolean first = true;
            for (int page : pages) {
                if (!first) {
                    text.append(", ");
                }
                text.append(page);
                first = false;
            }
            return text.toString();
        }

        private float width() {
            return SHEET.getWidth() - 2 * MARGIN;
        }

        private void newPage() throws IOException {
            if (stream != null) {
                stream.close();
            }
            page = new PDPage(SHEET);
            document.addPage(page);
            stream = new PDPageContentStream(document, page);
            y = SHEET.getHeight() - MARGIN;
        }

        private void room(float height) throws IOException {
            if (y - height < MARGIN) {
                newPage();
            }
        }

        private void heading(String text) throws IOException {
            room(HEADING_SIZE * LEADING * 3);
            y -= 10f;
            line(text, fonts.bold, HEADING_SIZE, TEXT, 0, width());
            stream.setStrokingColor(RULE);
            stream.setLineWidth(0.8f);
            stream.moveTo(MARGIN, y - 1f);
            stream.lineTo(MARGIN + width(), y - 1f);
            stream.stroke();
            y -= 6f;
        }

        /** Der feste Hinweis in einem gelben Kasten. */
        private void notice() throws IOException {
            List<String> lines = wrap(clean(NOTICE, fonts.regular), fonts.regular, TEXT_SIZE, width() - 16f);
            float height = lines.size() * TEXT_SIZE * LEADING + 10f;
            room(height);
            stream.setNonStrokingColor(NOTICE_FILL);
            stream.addRect(MARGIN, y - height, width(), height);
            stream.fill();
            y -= 5f;
            for (String each : lines) {
                y -= TEXT_SIZE * LEADING;
                text(each, fonts.regular, TEXT_SIZE, TEXT, MARGIN + 8f, y + TEXT_SIZE * 0.3f);
            }
            y -= 5f;
        }

        /** Eine Angabe mit „Seite n“ rechts; die erste Zeile springt zur Stelle. */
        private void fact(Fact fact, Placement placement) throws IOException {
            row(fact.noted(), fact.tone().color(), "Seite " + (placement.index + 1), placement.page,
                    PdfPageText.bounds(placement.quads).getUpperRightY());
        }

        /** Ein Schlagwort mit seinen Seiten rechts; die Zeile springt zur ersten Stelle. */
        private void keyword(String name, Term term) throws IOException {
            String body = term.pages.isEmpty() ? name + NEGATED_ONLY
                    : term.negated.isEmpty() ? name : name + NEGATED_ON + pages(term.negated);
            row(body, MUTED, pages(term.pages.isEmpty() ? term.negated : term.pages), term.jumpPage, term.jumpTop);
        }

        /** Eine Zeile mit {@code label} rechts; ihre erste Zeile springt zu {@code top} auf der Seite {@code target}. */
        private void row(String content, Color bullet, String label, PDPage target, float top) throws IOException {
            String body = clean(content, fonts.regular);
            float column = Math.max(PAGE_COLUMN, fonts.width(label, fonts.regular, TEXT_SIZE) + BULLET_INDENT);
            List<String> lines = wrap(body, fonts.regular, TEXT_SIZE, width() - BULLET_INDENT - column);
            room(lines.size() * TEXT_SIZE * LEADING);
            boolean first = true;
            for (String each : lines) {
                room(TEXT_SIZE * LEADING);
                y -= TEXT_SIZE * LEADING;
                float baseline = y + TEXT_SIZE * 0.3f;
                if (first) {
                    text("•", fonts.regular, TEXT_SIZE, bullet, MARGIN, baseline);
                    float labelWidth = fonts.width(label, fonts.regular, TEXT_SIZE);
                    text(label, fonts.regular, TEXT_SIZE, LINK, MARGIN + width() - labelWidth, baseline);
                    PDAnnotationLink link = new PDAnnotationLink();
                    link.setRectangle(new PDRectangle(MARGIN, y, width(), TEXT_SIZE * LEADING));
                    PDBorderStyleDictionary border = new PDBorderStyleDictionary();
                    border.setWidth(0);
                    link.setBorderStyle(border);
                    PDPageXYZDestination destination = new PDPageXYZDestination();
                    destination.setPage(target);
                    destination.setTop(Math.round(top + JUMP_ABOVE));
                    PDActionGoTo jump = new PDActionGoTo();
                    jump.setDestination(destination);
                    link.setAction(jump);
                    List<PDAnnotation> annotations = page.getAnnotations();
                    annotations.add(link);
                    page.setAnnotations(annotations);
                    first = false;
                }
                text(each, fonts.regular, TEXT_SIZE, TEXT, MARGIN + BULLET_INDENT, baseline);
            }
        }

        /** Was die drei Farben der Unterstreichung bedeuten: je ein Strich in der Farbe und sein Wort. */
        private void legend() throws IOException {
            room(SMALL_SIZE * LEADING);
            y -= SMALL_SIZE * LEADING;
            float baseline = y + SMALL_SIZE * 0.3f;
            float x = MARGIN + BULLET_INDENT;
            String[] words = {LEGEND_EXPLICIT, LEGEND_DERIVED, LEGEND_CONFLICT};
            Tone[] tones = {Tone.EXPLICIT, Tone.DERIVED, Tone.CONFLICT};
            for (int i = 0; i < words.length; i++) {
                stream.setStrokingColor(tones[i].color());
                stream.setLineWidth(UNDERLINE_WIDTH);
                stream.moveTo(x, baseline + SMALL_SIZE * 0.3f);
                stream.lineTo(x + LEGEND_STROKE, baseline + SMALL_SIZE * 0.3f);
                stream.stroke();
                x += LEGEND_STROKE + LEGEND_GAP;
                text(words[i], fonts.regular, SMALL_SIZE, MUTED, x, baseline);
                x += fonts.width(words[i], fonts.regular, SMALL_SIZE) + 3 * LEGEND_GAP;
            }
            y -= 2f;
        }

        private void bullet(String text, Color color) throws IOException {
            List<String> lines = wrap(clean(text, fonts.regular), fonts.regular, TEXT_SIZE, width() - BULLET_INDENT);
            boolean first = true;
            for (String each : lines) {
                room(TEXT_SIZE * LEADING);
                y -= TEXT_SIZE * LEADING;
                float baseline = y + TEXT_SIZE * 0.3f;
                if (first) {
                    text("•", fonts.regular, TEXT_SIZE, MUTED, MARGIN, baseline);
                    first = false;
                }
                text(each, fonts.regular, TEXT_SIZE, color, MARGIN + BULLET_INDENT, baseline);
            }
        }

        private void paragraph(String text, PDFont font, float size, Color color, float indent, float width)
                throws IOException {
            for (String each : wrap(clean(text, font), font, size, width)) {
                room(size * LEADING);
                y -= size * LEADING;
                text(each, font, size, color, MARGIN + indent, y + size * 0.3f);
            }
        }

        private void line(String text, PDFont font, float size, Color color, float indent, float width)
                throws IOException {
            paragraph(text, font, size, color, indent, width);
        }

        private void text(String text, PDFont font, float size, Color color, float x, float baseline)
                throws IOException {
            stream.beginText();
            stream.setNonStrokingColor(color);
            stream.newLineAtOffset(x, baseline);
            fonts.show(stream, text, font, size);
            stream.endText();
        }

        /** Ohne Steuerzeichen und Umbrüche; ein Zeichen, das keine Schrift kennt, wird ersetzt statt zu scheitern. */
        private String clean(String text, PDFont font) {
            StringBuilder clean = new StringBuilder();
            for (int i = 0; i < text.length(); ) {
                int codePoint = text.codePointAt(i);
                i += Character.charCount(codePoint);
                if (Character.isWhitespace(codePoint) || Character.isISOControl(codePoint)) {
                    clean.append(' ');
                } else if (fonts.canShowAny(codePoint, font)) {
                    clean.appendCodePoint(codePoint);
                } else {
                    clean.append(PdfFonts.REPLACEMENT);
                }
            }
            return clean.toString().strip();
        }

        /** Bricht an Leerzeichen; ein Wort, das allein zu breit ist, wird geteilt. */
        private List<String> wrap(String text, PDFont font, float size, float width) throws IOException {
            List<String> lines = new ArrayList<>();
            StringBuilder line = new StringBuilder();
            for (String word : text.split(" +")) {
                String candidate = line.length() == 0 ? word : line + " " + word;
                if (fonts.width(candidate, font, size) <= width) {
                    line.setLength(0);
                    line.append(candidate);
                    continue;
                }
                if (line.length() > 0) {
                    lines.add(line.toString());
                    line.setLength(0);
                }
                String rest = word;
                while (fonts.width(rest, font, size) > width && rest.length() > 1) {
                    int cut = rest.length() - 1;
                    while (cut > 1 && fonts.width(rest.substring(0, cut), font, size) > width) {
                        cut--;
                    }
                    lines.add(rest.substring(0, cut));
                    rest = rest.substring(cut);
                }
                line.append(rest);
            }
            if (line.length() > 0 || lines.isEmpty()) {
                lines.add(line.toString());
            }
            return lines;
        }
    }
}
