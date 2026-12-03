package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.AccountNumbers.NumberHit;
import com.aresstack.spaceharvester.application.deadlines.AccountNumbers.NumberLabel;
import com.aresstack.spaceharvester.application.deadlines.DecreeLayout.Block;
import com.aresstack.spaceharvester.application.deadlines.DecreeLayout.Line;
import com.aresstack.spaceharvester.application.deadlines.DecreeLayout.Matter;
import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldMerge;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.Processor;
import com.aresstack.spaceharvester.application.extraction.Qualifier;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import com.aresstack.spaceharvester.application.passages.SentenceSegmenter;
import com.aresstack.spaceharvester.nlp.lexicon.GermanLexicon;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.ACCOUNT_DIGITS;
import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.ACCOUNT_LABELS;
import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.ACCOUNT_WORD;
import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.BOOKING_DIGITS;
import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.DIGITS;
import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.LABEL_END;
import static com.aresstack.spaceharvester.application.deadlines.AccountNumbers.numbers;
import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.*;
import static com.aresstack.spaceharvester.application.deadlines.DecreeLayout.LABEL_LINE;
import static com.aresstack.spaceharvester.application.deadlines.FlowText.flat;

/**
 * Regex-Stufe der Fristenextraktion (ADR 0035, Abschnitt 3, Stufe 1): Kennzeichen hinter ihrer Beschriftung, Buch,
 * Abschnitt, Frist-, Ausnahme- und Geltungssätze, je mit Rohschreibweise, normalisiertem Wert und genauer Fundstelle.
 * Es wird nichts ergänzt und nichts berechnet: Ein Fristende steht nur da, wenn das Dokument es nennt. Wo die Stufe
 * eine Angabe nur aus dem Zusammenhang zuordnet (eine Kontonummer hinter „Einzelvorschusskonto“, ein Betreff ohne
 * Beschriftung), steht sie als abgeleitet mit dem Grund in der Bemerkung.
 *
 * <p>Gelesen wird der {@link FlowText Lesetext}: der Originaltext ohne Silbentrennung am Zeilenende. Fundstellen und
 * die Grenzen der Sachverhalte gelten trotzdem im Originaltext.
 *
 * <p>Ein Brief (Anrede auf der ersten Seite) hat einen Kopf bis zur Anrede; dort stehen die Angaben zum Dokument,
 * auch ohne Beschriftung (Betreff als Absatz vor dem Bezug, Datum allein in der Zeile). Kennzeichen im Betreff
 * beginnen keinen Sachverhalt. Der Text nach der Anrede ist ein Sachverhalt, solange keine Überschrift und kein
 * anderes Konto einen neuen beginnt. Ohne Anrede trennt die Stufe wie bisher an Überschriftzeilen mit Buch oder
 * Abschnitt und an Kontogrenzen (eine zweite Bewirtschafternummer oder ein zweites Objektkonto); die Angaben zum
 * Dokument stehen dann vor dem ersten Sachverhalt. Eine Überschrift ist nie die Fortsetzungszeile eines Satzes. Ein
 * Wert gehört immer nur zu dem Sachverhalt, in dessen Text er steht.
 *
 * <p>Eine Vorschrift oder ein Nachschlagetext (kein Geschäftszeichen, kein Betreff, kein Bezug, keine Anrede, aber
 * ein Inhaltsverzeichnis oder viele Überschriften ohne Konto) ist kein Einzelfall: Dann bildet die Stufe keine
 * Sachverhalte und meldet die Einschätzung als {@link DeadlineFieldKeys#DOCUMENT_CLASS}.
 *
 * <p>Ein Fristsatz braucht ein Fristsignal (Frist, spätestens, bis zum, „im Haushaltsjahr seiner Entstehung“ …) und
 * eine Regelung: ein Modalverb, einen „zu“-Infinitiv wie „auszugleichen“ oder ein Regelverb wie „erfolgt“. Die
 * Verneinung wird am Teilsatz geprüft ({@link Negations}); Modalverb und Verneinung stehen in der Bemerkung, damit
 * „darf nicht“ nicht als Erlaubnis gelesen wird. Setzt das Dokument selbst verbindlich eine abweichende Frist
 * („abweichend von Nr. 6 … spätestens bis zum …“), zählt das wie eine Genehmigung; ob der Aussteller dafür zuständig
 * ist, prüft der {@link DeadlineRuleEvaluator}.
 */
public final class IdentifierExtractor implements ExtractionStage {

    /** Steigt, wenn sich die Muster ändern; Ergebnisse der alten Version gelten dann als veraltet. */
    public static final Processor PROCESSOR = new Processor("deadline-regex", "4");

    private static final String LINE_VALUE = "(\\S[^\\n]*?)\\s*$";

    /** Angaben zum Dokument in einer Zeile; Betreff und Bezug laufen über mehrere Zeilen und stehen als Block. */
    private static final List<Label> DOCUMENT_LABELS = List.of(
            line(FILE_REFERENCE, "Geschäftszeichen", "(?:" + DecreeLayout.FILE_LABELS + ")",
                    IdentifierNormalizer::fileReference),
            new Label(DOK_ID, "DOK-Kennung", Pattern.compile("(?im)^\\s*DOK" + LABEL_END
                    + "((?:[A-Z]{2,6}\\.)?[0-9][0-9 ./\\-]*[0-9])"),
                    raw -> Optional.of(IdentifierNormalizer.fileReference(raw))),
            line(DIVISION, "Referat", "Referat(?!@)", IdentifierNormalizer::fileReference),
            new Label(DOCUMENT_DATE, "Datum", Pattern.compile(
                    "(?im)^\\s*(?:(?:Datum\\s*:?|[\\p{L}][\\p{L} .\\-]*,)\\s*(?:den\\s+)?)?("
                            + IdentifierNormalizer.DATE_TEXT + ")\\s*$"),
                    raw -> IdentifierNormalizer.germanDate(raw).map(Object::toString)));

    static final Pattern BOOK_ADVANCE_WORD = Pattern.compile("(?i)\\bVorschu(?:ss|ß)buch(?:es|s)?\\b");
    static final Pattern BOOK_CUSTODY_WORD = Pattern.compile("(?i)\\bVerwahr(?:ungs)?buch(?:es|s)?\\b");
    /** „Vorschuss- oder Verwahrungsbuch“: Der Ergänzungsstrich steht für das zweite Buch, beide sind genannt. */
    private static final String BOOK_JOIN = "\\s*(?:und|oder|bzw\\.|sowie|/)\\s*";
    private static final Pattern BOOK_ADVANCE_ELLIPSIS = Pattern.compile(
            "(?i)\\bVorschu(?:ss|ß)-(?=" + BOOK_JOIN + "Verwahr(?:ungs)?buch)");
    private static final Pattern BOOK_CUSTODY_ELLIPSIS = Pattern.compile(
            "(?i)\\bVerwahr(?:ungs)?-(?=" + BOOK_JOIN + "Vorschu(?:ss|ß)buch)");
    private static final Pattern SECTION_WORD = Pattern.compile("(?i)\\bAbschnitt\\s+(\\d+)");
    private static final Pattern SUBSECTION_WORD = Pattern.compile("(?i)\\bUnterabschnitt\\s+(\\d+)");
    /**
     * Die Nummer in Klammern hinter „Abschnitt 3“ und „Unterabschnitt 5“: Buchungskonten sind Abschnitte, Objektkonten
     * Unterabschnitte (Nr. 2.3 VO/VW-RiB).
     */
    private static final Pattern SECTION_NUMBER = Pattern.compile(
            "(?i)\\bAbschnitt\\s+\\d+\\s*\\(\\s*(" + DIGITS + ")\\s*\\)");
    private static final Pattern SUBSECTION_NUMBER = Pattern.compile(
            "(?i)\\bUnterabschnitt\\s+\\d+\\s*\\(\\s*(" + DIGITS + ")\\s*\\)");
    static final Pattern PASS_THROUGH = Pattern.compile("(?i)\\bdurchlaufende[n]?\\s+Geld(?:er|ern)\\b");
    /** Ein neuer Bezug beginnt mit einer Aufzählung („1.“, „a)“, „-“); sonst mit einem Großbuchstaben. */
    private static final Pattern ITEM_START = Pattern.compile("^(?:\\d+[.)]|\\p{Ll}\\)|[-–•])\\s+");
    /** Zeilenende, nach dem derselbe Bezug weitergeht. */
    private static final Pattern ITEM_CONTINUES = Pattern.compile("(?i)(?:[-–,]|\\b(?:und|vom|des|der|für))$");
    private static final Pattern ITEM_TRAILER = Pattern.compile("\\s*[;,–-]+\\s*$");
    private static final String TIME_UNIT =
            "(?:tag|woche|monat|quartal|jahr|haushaltsjahr|kalenderjahr|rechnungsjahr|frist)\\p{L}*";
    /** „innerhalb“ zählt nur mit Zeiteinheit: „innerhalb eines Monats“, nicht „innerhalb des gleichen Sachbuchs“. */
    private static final Pattern DEADLINE_SIGNAL = Pattern.compile("(?i)\\b(?:frist\\p{L}*|\\p{L}+frist\\p{L}*"
            + "|spätestens|bis\\s+zum|bis\\s+spätestens|binnen|unverzüglich"
            + "|innerhalb\\s+(?:\\S+\\s+){0,3}?" + TIME_UNIT
            + "|so\\s+schnell\\s+wie\\s+möglich"
            + "|haushaltsjahr\\p{L}*\\s+(?:seiner|ihrer|der)\\s+entstehung"
            + "|ende\\s+des\\s+(?:\\p{L}+\\s+)*(?:haushaltsjahr|jahr|monat)\\p{L}*)\\b");
    private static final Pattern ZU_INFINITIVE = Pattern.compile(
            "(?i)\\b(?:ab|an|auf|aus|ein|um|zurück|vor|nach|weiter)zu\\p{L}+en\\b|\\bzu\\s+\\p{L}+en\\b");
    /** Regelverben in der Gegenwart: „Der Ausgleich erfolgt spätestens …“; „endete“ ist ein Bericht, keine Regel. */
    private static final Pattern RULE_VERB = Pattern.compile(
            "(?i)\\b(?:erfolgt|erfolgen|endet|enden|beträgt|betragen)\\b");
    private static final Pattern WORD = Pattern.compile("\\p{L}+");
    private static final Pattern DEADLINE_END_DATE = Pattern.compile(
            "(?i)\\b(?:bis\\s+(?:spätestens\\s+)?(?:zum|am)?|spätestens\\s+(?:zum|am|bis\\s+zum)?)\\s*"
                    + "(" + IdentifierNormalizer.DATE_TEXT + ")");
    static final Pattern EXTENSION = Pattern.compile("(?i)\\b(?:verlänger\\p{L}*|fristverlänger\\p{L}*)");
    /** Ausnahme von einer Frist: „ausgenommen“, „Ausnahme“, „abweichend von“. */
    static final Pattern EXCEPTION = Pattern.compile("(?i)\\b(?:ausgenommen|ausnahme\\p{L}*|ausnahmsweise"
            + "|abweichend\\s+(?:von|hiervon|davon)|in\\s+abweichung\\s+(?:von|zu))\\b");
    /** Das Dokument weicht selbst ab; mit einer Frist im selben Satz ist das seine eigene Fristsetzung. */
    private static final Pattern DEVIATION = Pattern.compile(
            "(?i)\\b(?:abweichend\\s+(?:von|hiervon|davon)|in\\s+abweichung\\s+(?:von|zu)|ausnahmsweise)\\b");
    private static final String VALID_WORD = "\\b(?:gilt|gelten|gültig|befristet)\\s+(?:(?-i:[a-zäöüß]+)\\s+){0,2}?"
            + "bis\\s+(?:zum\\s+|einschließlich\\s+)?";
    /** Geltung bis zu einem Datum: „gilt bis zum 31.12.2028“, „ist bis zum 31.12.2028 befristet“. */
    private static final Pattern VALID_UNTIL_DATE = Pattern.compile("(?i)" + VALID_WORD + "("
            + IdentifierNormalizer.DATE_TEXT + ")|\\bbis\\s+(?:zum\\s+)?(" + IdentifierNormalizer.DATE_TEXT
            + ")\\s+(?:befristet|gültig)\\b");
    /** Geltung bis zum Ende eines Jahres: „gilt bis zum Ablauf des Jahres 2028“. */
    private static final Pattern VALID_UNTIL_YEAR = Pattern.compile("(?i)" + VALID_WORD
            + "(?:Ablauf|Ende)\\s+des\\s+(?:Haushalts|Kalender)?jahres\\s+(\\d{4})\\b");
    private static final Pattern PAYMENT_REFERENCE = Pattern.compile(
            "(?i)\\b(?:je(?:de[rsn]?)?\\s+(?:einzelne[nr]?\\s+)?(?:zahlung|buchung|betrag)|einzelne[nr]?\\s+(?:zahlung|buchung|betr\\p{L}+))\\b");
    private static final Pattern ACCOUNT_REFERENCE = Pattern.compile("(?i)\\b(?:das|des|dem)\\s+(?:gesamte[nm]?\\s+)?konto\\b");
    /** Abkürzungen, hinter deren Punkt der Satz weitergeht („gem. Nr. 2.4 VO/VW-RiB“). */
    private static final Pattern ABBREVIATION_END = Pattern.compile(
            "\\b(?:Nrn?|gem|Abs|Art|Ziff|Tz|Buchst|vgl|ggf|bzw|ca|z\\.\\s?B|i\\.\\s?V\\.\\s?m|i\\.\\s?S\\.\\s?d"
                    + "|d\\.\\s?h|u\\.\\s?a)\\.$");

    private static final Pattern DATE = Pattern.compile(IdentifierNormalizer.DATE_TEXT);

    private static final String NOTE_WRAPPED = "Nummer läuft über das Zeilenende";
    private static final String NOTE_OTHER_CLAUSE = "Verneinung in einem anderen Teilsatz, bitte prüfen";
    private static final String NOTE_CONTRAST = "Gegenüberstellung nicht … sondern";
    static final String NOTE_OWN_DEADLINE = "das Dokument setzt die abweichende Frist selbst";
    private static final String NOTE_DEVIATION_NEGATED = "Abweichung verneint, bitte prüfen";
    private static final String SUBJECT_SECTION = "Betreff";

    private final SentenceSegmenter sentences;

    /** @param sentences Satzgrenzen, produktiv {@code OpenNlpSentenceSegmenter.german(…)} (ADR 0020) */
    public IdentifierExtractor(SentenceSegmenter sentences) {
        this.sentences = Objects.requireNonNull(sentences, "sentences");
    }

    @Override
    public Processor processor() {
        return PROCESSOR;
    }

    @Override
    public DocumentAnalysis extract(AnalysisInput input, DocumentAnalysis previous) {
        DecreeLayout layout = DecreeLayout.of(input.text());
        Reading reading = new Reading(layout);
        List<ExtractedField> document = reading.documentFields();
        List<AnalysisSection> sections = new ArrayList<>();
        for (int i = 0; i < layout.matters.size(); i++) {
            Matter matter = layout.matters.get(i);
            String matterId = matterId(i);
            List<Span> spans = reading.sentences(matter);
            List<ExtractedField> account = reading.account(matter, spans);
            List<ExtractedField> deadlines = reading.deadlines(matter, spans, document);
            if (!account.isEmpty()) {
                sections.add(new AnalysisSection(matterId, matter.heading(), SECTION_ACCOUNT, account));
            }
            if (!deadlines.isEmpty()) {
                sections.add(new AnalysisSection(matterId, matter.heading(), SECTION_DEADLINES, deadlines));
            }
        }
        if (!document.isEmpty()) {
            sections.add(0, new AnalysisSection("", "", SECTION_DOCUMENT, document));
        }
        List<AnalysisNote> notes = input.truncated()
                ? List.of(new AnalysisNote(AnalysisNote.Code.TEXT_TRUNCATED,
                "Der Text wurde beim Lesen gekürzt; der Rest ist nicht durchsucht.", PROCESSOR))
                : List.of();
        return new DocumentAnalysis(input.document(), AnalysisState.COMPLETED, sections, "", false, notes,
                List.of(PROCESSOR));
    }

    // --- Sachverhalte ------------------------------------------------------------------------------------------

    /**
     * Die Teile für KI-Stufe und Validierung (ADR 0035, Abschnitt 4), als Bereiche im Originaltext: der Kopf vor dem
     * ersten Sachverhalt (ohne Kennung) und jeder Sachverhalt mit derselben Kennung wie seine Abschnitte hier. Ohne
     * Sachverhalt leer; dann gilt das ganze Dokument als ein Teil.
     */
    public static List<DocumentPart> parts(AnalysisInput input) {
        DecreeLayout layout = DecreeLayout.of(input.text());
        List<Matter> matters = layout.matters;
        List<DocumentPart> parts = new ArrayList<>();
        if (!matters.isEmpty() && !layout.text.substring(0, matters.get(0).start()).isBlank()) {
            parts.add(new DocumentPart("", "", 0, layout.flow.origin(matters.get(0).start())));
        }
        for (int i = 0; i < matters.size(); i++) {
            Matter matter = matters.get(i);
            parts.add(new DocumentPart(matterId(i), matter.heading(), layout.flow.origin(matter.start()),
                    layout.flow.origin(matter.end())));
        }
        return List.copyOf(parts);
    }

    private static String matterId(int index) {
        return "sachverhalt-" + (index + 1);
    }

    /** Ein Bereich im Lesetext mit dem Namen, unter dem seine Fundstellen stehen. */
    private record Range(int start, int end, String section) {
    }

    /** Ein Satz im Lesetext und sein Absatz. */
    private record Span(int start, int end, int paragraph) {
    }

    // --- Lesen -------------------------------------------------------------------------------------------------

    /** Ein Lauf über ein Dokument: liest Felder aus dem Lesetext und rechnet ihre Fundstellen ins Original zurück. */
    private final class Reading {

        private final DecreeLayout layout;
        private final String text;

        Reading(DecreeLayout layout) {
            this.layout = layout;
            this.text = layout.text;
        }

        // --- Angaben zum Dokument ------------------------------------------------------------------------------

        List<ExtractedField> documentFields() {
            List<ExtractedField> fields = new ArrayList<>();
            for (Label label : DOCUMENT_LABELS.subList(0, 3)) {
                find(label, fields);
            }
            for (Block block : layout.blocks) {
                if (block.subject()) {
                    subject(block, fields);
                } else {
                    references(block, fields);
                }
            }
            find(DOCUMENT_LABELS.get(3), fields);
            if (!layout.referenceReason.isEmpty()) {
                fields.add(field(DOCUMENT_CLASS, "Einordnung", CLASS_REFERENCE, CLASS_REFERENCE, SourceReference.NONE)
                        .withStatus(FieldStatus.DERIVED)
                        .withNote(layout.referenceReason + "; keine Sachverhalte gebildet"));
            }
            return fields;
        }

        /** Eine Angabe in einer Zeile des Kopfs; Zeilen eines Betreffs oder Bezugs zählen nicht. */
        private void find(Label label, List<ExtractedField> fields) {
            if (layout.headEnd <= 0) {
                return;
            }
            Matcher m = label.pattern().matcher(text).region(0, layout.headEnd);
            while (m.find()) {
                String raw = m.group(1);
                Optional<String> value = label.normalize().apply(raw);
                if (value.isPresent() && !layout.inBlock(m.start(1))) {
                    FieldMerge.add(fields, field(label.key(), label.label(), value.get(), raw,
                            source(SECTION_DOCUMENT, m.start(1), m.end(1), raw)));
                }
            }
        }

        private void subject(Block block, List<ExtractedField> fields) {
            int start = skipBlank(block.valueStart(), layout.lines.get(block.lastLine()).end());
            int end = layout.lines.get(block.lastLine()).end();
            String value = flat(text.substring(start, end));
            if (value.isEmpty()) {
                return;
            }
            ExtractedField field = field(SUBJECT, "Betreff", value, value, source(SECTION_DOCUMENT, start, end, value));
            FieldMerge.add(fields, block.labelled() ? field : field.withStatus(FieldStatus.DERIVED)
                    .withNote("ohne Beschriftung: der Absatz direkt vor dem Bezug"));
        }

        /**
         * Die Bezüge eines Blocks, je einer in eigener Gruppe (mehrere Bezüge sind kein Widerspruch). Ein neuer Bezug
         * beginnt nach einem Semikolon am Zeilenende, mit einer Aufzählung oder, wenn der bisherige schon ein Datum
         * nennt, mit einem Großbuchstaben; sonst läuft der Bezug in der nächsten Zeile weiter.
         */
        private void references(Block block, List<ExtractedField> fields) {
            int itemStart = -1;
            int itemEnd = -1;
            for (int index = block.firstLine(); index <= block.lastLine(); index++) {
                Line line = layout.lines.get(index);
                int start = skipBlank(index == block.firstLine() ? block.valueStart() : line.start(), line.end());
                if (start >= line.end()) {
                    continue;
                }
                if (itemStart >= 0
                        && startsItem(text.substring(itemStart, itemEnd), text.substring(start, line.end()))) {
                    addReference(itemStart, itemEnd, fields);
                    itemStart = -1;
                }
                if (itemStart < 0) {
                    itemStart = start;
                }
                itemEnd = line.end();
            }
            if (itemStart >= 0) {
                addReference(itemStart, itemEnd, fields);
            }
        }

        private boolean startsItem(String item, String line) {
            String before = item.strip();
            if (before.endsWith(";") || ITEM_START.matcher(line).find()) {
                return true;
            }
            return Character.isUpperCase(line.charAt(0)) && !IdentifierNormalizer.datesIn(item).isEmpty()
                    && !ITEM_CONTINUES.matcher(before).find();
        }

        private void addReference(int start, int end, List<ExtractedField> fields) {
            String value = ITEM_TRAILER.matcher(flat(text.substring(start, end))).replaceFirst("");
            value = ITEM_START.matcher(value).replaceFirst("");
            if (value.isEmpty()) {
                return;
            }
            String group = "bezug-" + (fields.stream().filter(f -> f.key().equals(REFERENCED_DOCUMENT)).count() + 1);
            FieldMerge.add(fields, field(REFERENCED_DOCUMENT, "Bezug", value, value,
                    source(SECTION_DOCUMENT, start, end, value)).inGroup(group));
        }

        private int skipBlank(int from, int to) {
            int at = from;
            while (at < to && Character.isWhitespace(text.charAt(at))) {
                at++;
            }
            return at;
        }

        // --- Sätze ---------------------------------------------------------------------------------------------

        /** Die Sätze eines Sachverhalts; ein Satz darf über Zeilenumbrüche laufen, nie über eine Kontoangabe hinweg. */
        List<Span> sentences(Matter matter) {
            List<Span> spans = new ArrayList<>();
            int paragraph = 0;
            for (int[] range : paragraphs(text, matter.headingEnd(), matter.end())) {
                String body = text.substring(range[0], range[1]);
                List<Span> own = new ArrayList<>();
                int cursor = 0;
                for (String sentence : sentences.sentences(body)) {
                    int at = body.indexOf(sentence, cursor);
                    if (at < 0 || sentence.isEmpty()) {
                        continue;
                    }
                    cursor = at + sentence.length();
                    own.add(new Span(range[0] + at, range[0] + cursor, paragraph));
                }
                spans.addAll(rejoined(own));
                paragraph++;
            }
            return spans;
        }

        /**
         * Fügt zusammen, was die Satztrennung zu früh getrennt hat: hinter einer Abkürzung („gem.“, „Nr.“), vor einem
         * klein geschriebenen Wort und mitten in einem Datum („31.“, „März 2028“) geht der Satz weiter.
         */
        private List<Span> rejoined(List<Span> spans) {
            List<Span> joined = new ArrayList<>();
            for (Span span : spans) {
                if (!joined.isEmpty()) {
                    Span last = joined.get(joined.size() - 1);
                    if (ABBREVIATION_END.matcher(text.substring(last.start(), last.end())).find()
                            || Character.isLowerCase(text.charAt(span.start())) || cutsDate(last, span)) {
                        joined.set(joined.size() - 1, new Span(last.start(), span.end(), last.paragraph()));
                        continue;
                    }
                }
                joined.add(span);
            }
            return joined;
        }

        /** Ob zwischen den beiden Stücken ein Datum durchgeschnitten ist. */
        private boolean cutsDate(Span last, Span next) {
            Matcher date = DATE.matcher(text).region(last.start(), next.end());
            while (date.find() && date.start() < last.end()) {
                if (date.end() > next.start() && IdentifierNormalizer.germanDate(flat(date.group())).isPresent()) {
                    return true;
                }
            }
            return false;
        }

        /** Der Satz um die Stelle; außerhalb jedes Satzes die Zeile. */
        private int[] sentenceAround(List<Span> spans, int at) {
            for (Span span : spans) {
                if (span.start() <= at && at < span.end()) {
                    return new int[]{span.start(), span.end()};
                }
            }
            Line line = layout.lines.get(layout.lineAt(at));
            return new int[]{line.start(), line.end()};
        }

        // --- Konto ---------------------------------------------------------------------------------------------

        /**
         * Kennzeichen, Buch, Abschnitt und Kategorie eines Sachverhalts. Gibt es nur einen Sachverhalt, gehören die
         * Kennzeichen aus dem Betreff dazu; weicht dort eine Nummer ab, stehen beide als Widerspruch.
         */
        List<ExtractedField> account(Matter matter, List<Span> spans) {
            List<Range> ranges = new ArrayList<>();
            ranges.add(new Range(matter.start(), matter.end(), matter.heading()));
            Optional<Range> subject = layout.matters.size() == 1 ? layout.subject().map(block -> new Range(
                    block.valueStart(), layout.lines.get(block.lastLine()).end(), SUBJECT_SECTION)) : Optional.empty();
            subject.ifPresent(ranges::add);

            List<ExtractedField> fields = new ArrayList<>();
            for (NumberLabel label : ACCOUNT_LABELS) {
                addNumbers(label, ranges, fields);
            }
            addAccountWords(ranges, fields);

            Range heading = new Range(matter.start(), matter.headingEnd(), matter.heading());
            Range body = new Range(matter.headingEnd(), matter.end(), matter.heading());
            if (!addBooks(heading, fields) && !addBooks(body, fields)) {
                subject.ifPresent(range -> addBooks(range, fields));
            }
            List<Range> bookSentences = new ArrayList<>();
            bookSentences.add(heading);
            for (Span span : spans) {
                if (BOOK_ADVANCE_WORD.matcher(text).region(span.start(), span.end()).find()
                        || BOOK_CUSTODY_WORD.matcher(text).region(span.start(), span.end()).find()) {
                    bookSentences.add(new Range(span.start(), span.end(), matter.heading()));
                }
            }
            // Abschnitt und Unterabschnitt aus der Überschrift, sonst aus dem Satz, der das Buch nennt.
            // „\\bAbschnitt“ trifft „Unterabschnitt“ nicht: zwischen r und a liegt keine Wortgrenze
            addSection(SUBSECTION_WORD, SUBSECTION, "Unterabschnitt", bookSentences, fields);
            addSection(SECTION_WORD, SECTION, "Abschnitt", bookSentences, fields);
            for (Range range : bookSentences) {
                addBracketed(SECTION_NUMBER, BOOKING_POINT, "Buchungsstelle", BOOKING_DIGITS, "Abschnitt", range,
                        fields);
                addBracketed(SUBSECTION_NUMBER, OBJECT_ACCOUNT, "Objektkonto", ACCOUNT_DIGITS, "Unterabschnitt", range,
                        fields);
            }
            addCategory(matter, spans, fields);
            return fields;
        }

        /**
         * Die Nummern einer Beschriftung. Verschiedene Nummern derselben Beschriftung widersprechen sich, außer das
         * Dokument zählt sie selbst auf („Buchungsstelle A und B“): Dann steht jede in eigener Gruppe.
         */
        private void addNumbers(NumberLabel label, List<Range> ranges, List<ExtractedField> fields) {
            List<NumberHit> hits = new ArrayList<>();
            List<String> sections = new ArrayList<>();
            for (Range range : ranges) {
                for (NumberHit hit : numbers(label, text, range.start(), range.end())) {
                    hits.add(hit);
                    sections.add(range.section());
                }
            }
            boolean enumerated = hits.stream().anyMatch(hit -> hit.position() > 0);
            List<String> values = new ArrayList<>();
            for (int i = 0; i < hits.size(); i++) {
                NumberHit hit = hits.get(i);
                if (!values.contains(hit.digits())) {
                    values.add(hit.digits());
                }
                int nth = values.indexOf(hit.digits());
                ExtractedField field = field(label.key(), label.label(), hit.digits(), hit.raw(),
                        source(sections.get(i), hit.start(), hit.end(), hit.raw()))
                        .inGroup(enumerated && nth > 0 ? "weitere-" + (nth + 1) : "");
                FieldMerge.add(fields, hit.wrapped() ? field.withNote(NOTE_WRAPPED) : field);
            }
        }

        /** Kontonummern hinter „Vorschusskonto“ oder „Verwahrungskonto“: abgeleitet, weil die Stellenzahl zuordnet. */
        private void addAccountWords(List<Range> ranges, List<ExtractedField> fields) {
            for (Range range : ranges) {
                for (NumberHit hit : numbers(ACCOUNT_WORD, text, range.start(), range.end())) {
                    Optional<String> key = AccountNumbers.wordKey(hit);
                    if (key.isEmpty()) {
                        continue;
                    }
                    boolean object = key.get().equals(OBJECT_ACCOUNT);
                    String word = text.substring(hit.labelStart(), hit.labelEnd());
                    String note = object ? "achtstellige Nummer hinter „" + word + "“, als Objektkonto gelesen"
                            : "zehnstellige Nummer hinter „" + word + "“, als Buchungsstelle gelesen";
                    ExtractedField field = field(key.get(), object ? "Objektkonto" : "Buchungsstelle", hit.digits(),
                            hit.raw(),
                            source(range.section(), hit.start(), hit.end(), hit.raw()))
                            .withStatus(FieldStatus.DERIVED);
                    FieldMerge.add(fields, field.withNote(hit.wrapped() ? note + ", " + NOTE_WRAPPED : note));
                }
            }
        }

        private boolean addBooks(Range range, List<ExtractedField> fields) {
            int before = fields.size();
            addMatches(BOOK_ADVANCE_WORD, range, BOOK, "Buch", fields, m -> BOOK_ADVANCE);
            addMatches(BOOK_ADVANCE_ELLIPSIS, range, BOOK, "Buch", fields, m -> BOOK_ADVANCE);
            addMatches(BOOK_CUSTODY_WORD, range, BOOK, "Buch", fields, m -> BOOK_CUSTODY);
            addMatches(BOOK_CUSTODY_ELLIPSIS, range, BOOK, "Buch", fields, m -> BOOK_CUSTODY);
            return fields.size() > before;
        }

        /** Aus dem ersten Bereich, der die Angabe nennt: der Überschrift, sonst einem Satz mit dem Buch. */
        private void addSection(Pattern pattern, String key, String label, List<Range> ranges,
                                List<ExtractedField> fields) {
            for (Range range : ranges) {
                int before = fields.size();
                addMatches(pattern, range, key, label, fields, m -> m.group(1));
                if (fields.size() > before) {
                    return;
                }
            }
        }

        private void addBracketed(Pattern pattern, String key, String label, int digits, String word, Range range,
                                  List<ExtractedField> fields) {
            if (range.end() <= range.start()) {
                return;
            }
            Matcher m = pattern.matcher(text).region(range.start(), range.end());
            while (m.find()) {
                String raw = flat(m.group(1));
                Optional<String> value = IdentifierNormalizer.digits(raw).filter(v -> v.length() == digits);
                if (value.isPresent()) {
                    FieldMerge.add(fields, field(key, label, value.get(), raw,
                            source(range.section(), m.start(1), m.end(1), raw)).withStatus(FieldStatus.DERIVED)
                            .withNote("Nummer in Klammern hinter „" + word + "“"));
                }
            }
        }

        private void addMatches(Pattern pattern, Range range, String key, String label, List<ExtractedField> fields,
                                Function<Matcher, String> value) {
            if (range.end() <= range.start()) {
                return;
            }
            Matcher m = pattern.matcher(text).region(range.start(), range.end());
            while (m.find()) {
                FieldMerge.add(fields, field(key, label, value.apply(m), m.group(),
                        source(range.section(), m.start(), m.end(), m.group())));
            }
        }

        /** Die erste Stelle „durchlaufende Gelder“, die ihr Teilsatz nicht verneint. */
        private void addCategory(Matter matter, List<Span> spans, List<ExtractedField> fields) {
            Matcher category = PASS_THROUGH.matcher(text).region(matter.start(), matter.end());
            while (category.find()) {
                int[] sentence = sentenceAround(spans, category.start());
                Negations.Reach reach = Negations.at(text.substring(sentence[0], sentence[1]),
                        category.start() - sentence[0]);
                if (reach == Negations.Reach.SAME_CLAUSE) {
                    continue; // „keine durchlaufenden Gelder“ zählt nicht
                }
                ExtractedField field = field(ACCOUNT_CATEGORY, "Kategorie", CATEGORY_PASS_THROUGH, category.group(),
                        source(matter.heading(), category.start(), category.end(), flat(category.group())));
                FieldMerge.add(fields, reach == Negations.Reach.ELSEWHERE ? field.withNote(NOTE_OTHER_CLAUSE) : field);
                return;
            }
        }

        // --- Fristsätze ----------------------------------------------------------------------------------------

        /**
         * Frist-, Verlängerungs- und Ausnahmesätze eines Sachverhalts, je Satz eine Gruppe. Eine Geltungsdauer („gilt
         * bis zum …“) ist eine Angabe zum Dokument und kommt in {@code document}.
         */
        List<ExtractedField> deadlines(Matter matter, List<Span> spans, List<ExtractedField> document) {
            List<ExtractedField> fields = new ArrayList<>();
            int number = 0;
            int ruledParagraph = -1; // Absatz, dessen voriger Satz eine Frist, Verlängerung oder Ausnahme regelt
            for (Span span : spans) {
                String sentence = text.substring(span.start(), span.end());
                boolean validity = validity(sentence, span, matter, document);
                boolean extension = EXTENSION.matcher(sentence).find();
                boolean deadline = isDeadlineSentence(sentence);
                boolean decided = ApprovalWording.namesGrant(sentence) || ApprovalWording.namesRequest(sentence);
                // „Diese Ausnahme gilt bis zum …“ nennt nur die Geltung; die Ausnahme steht in einem anderen Satz
                boolean exception = EXCEPTION.matcher(sentence).find() && (decided || (!validity
                        && (hasDeadlineSignal(sentence) || ruledParagraph == span.paragraph())));
                if (!extension && !deadline && !exception) {
                    ruledParagraph = -1;
                    continue;
                }
                ruledParagraph = span.paragraph();
                String group = groupOf(++number);
                String flat = flat(sentence);
                SourceReference source = source(matter.heading(), span.start(), span.end(), flat);
                String note = note(sentence);
                if (deadline) {
                    fields.add(field(DEADLINE_STATEMENT, "Fristaussage", flat, sentence, source).inGroup(group)
                            .withNote(note));
                    Matcher endDate = DEADLINE_END_DATE.matcher(sentence);
                    if (endDate.find()) {
                        String raw = endDate.group(1);
                        IdentifierNormalizer.germanDate(raw).ifPresent(date -> fields.add(field(DEADLINE_END,
                                "Fristende (im Text)", date.toString(), raw, source(matter.heading(),
                                        span.start() + endDate.start(1), span.start() + endDate.end(1), raw))
                                .inGroup(group)));
                    }
                    reference(sentence).ifPresent(value -> fields.add(field(DEADLINE_REFERENCE, "Fristbezug", value,
                            sentence, source).inGroup(group)));
                }
                if (extension) {
                    fields.add(extension(sentence, flat, source, note).inGroup(group));
                }
                if (exception) {
                    fields.add(exception(sentence, flat, source, note).inGroup(group));
                }
            }
            return fields;
        }

        /** Liest die Geltungsdauer aus dem Satz; ob er eine nennt. */
        private boolean validity(String sentence, Span span, Matter matter, List<ExtractedField> document) {
            boolean found = false;
            Matcher date = VALID_UNTIL_DATE.matcher(sentence);
            while (date.find()) {
                found = true;
                if (Negations.at(sentence, date.start()) == Negations.Reach.SAME_CLAUSE) {
                    continue; // „gilt nicht bis zum …“ nennt kein Ende der Geltung
                }
                int group = date.group(1) != null ? 1 : 2;
                String raw = date.group(group);
                int start = span.start() + date.start(group);
                int end = span.start() + date.end(group);
                IdentifierNormalizer.germanDate(flat(raw)).ifPresent(day -> FieldMerge.add(document,
                        field(VALID_UNTIL, "Geltung bis", day.toString(), raw, source(matter.heading(), start, end,
                                flat(sentence)))));
            }
            Matcher year = VALID_UNTIL_YEAR.matcher(sentence);
            while (year.find()) {
                found = true;
                if (Negations.at(sentence, year.start()) == Negations.Reach.SAME_CLAUSE) {
                    continue;
                }
                String raw = year.group(1);
                FieldMerge.add(document, field(VALID_UNTIL, "Geltung bis", raw + "-12-31", raw,
                        source(matter.heading(), span.start() + year.start(1), span.start() + year.end(1),
                                flat(sentence))).withStatus(FieldStatus.DERIVED).withNote("Ende des Jahres " + raw));
            }
            return found;
        }

        // --- Felder --------------------------------------------------------------------------------------------

        /** Fundstelle im Originaltext für einen Bereich des Lesetexts. */
        private SourceReference source(String section, int start, int end, String excerpt) {
            return new SourceReference(section, 0, 0, layout.flow.origin(start), layout.flow.originEnd(end), excerpt);
        }
    }

    /**
     * Absätze im Bereich: getrennt an Leerzeilen und an Kontoangaben, die selbst übersprungen werden. Eine Kontoangabe
     * ist eine Zeile „Beschriftung: Wert“ oder eine Beschriftung allein mit ihrem Wert in der nächsten Zeile. Ein Satz
     * darf über Zeilenumbrüche laufen (PDF), nie aber über eine Kontoangabe hinweg.
     */
    private static List<int[]> paragraphs(String text, int from, int to) {
        List<int[]> paragraphs = new ArrayList<>();
        int start = -1;
        int last = -1;
        int offset = from;
        boolean valueExpected = false; // die Zeile davor trug nur eine Beschriftung
        while (offset <= to) {
            int newline = text.indexOf('\n', offset);
            int end = newline < 0 || newline > to ? to : newline;
            String line = text.substring(offset, end);
            boolean labelOnly = AccountNumbers.isLabelLine(line);
            // „Hinweis: Die Frist …“ ist keine Kontoangabe, sondern ein Satz
            boolean separator = line.isBlank() || labelOnly || (valueExpected && AccountNumbers.isNumberLine(line))
                    || (LABEL_LINE.matcher(line).find() && !line.strip().endsWith(".") && !isDeadlineSentence(line)
                    && !EXTENSION.matcher(line).find() && !EXCEPTION.matcher(line).find());
            valueExpected = labelOnly || (valueExpected && line.isBlank());
            if (separator) {
                if (start >= 0) {
                    paragraphs.add(new int[]{start, last});
                    start = -1;
                }
            } else {
                if (start < 0) {
                    start = offset;
                }
                last = end;
            }
            offset = end + 1;
        }
        if (start >= 0) {
            paragraphs.add(new int[]{start, last});
        }
        return paragraphs;
    }

    /** Fristsignal und Regelung (Modalverb, „zu“-Infinitiv oder Regelverb in der Gegenwart). */
    static boolean isDeadlineSentence(String sentence) {
        return hasDeadlineSignal(sentence) && (modal(sentence).isPresent() || ZU_INFINITIVE.matcher(sentence).find()
                || RULE_VERB.matcher(sentence).find());
    }

    private static boolean hasDeadlineSignal(String sentence) {
        return DEADLINE_SIGNAL.matcher(sentence).find();
    }

    private static Optional<GermanLexicon.Modal> modal(String sentence) {
        Matcher word = WORD.matcher(sentence);
        while (word.find()) {
            Optional<GermanLexicon.Modal> modal = GermanLexicon.modalOfForm(word.group());
            if (modal.isPresent()) {
                return modal;
            }
        }
        return Optional.empty();
    }

    /** Wo die Regelung des Satzes steht: am Modalverb, sonst am „zu“-Infinitiv oder Regelverb, sonst am Satzanfang. */
    private static int ruleAt(String sentence) {
        Matcher word = WORD.matcher(sentence);
        while (word.find()) {
            if (GermanLexicon.modalOfForm(word.group()).isPresent()) {
                return word.start();
            }
        }
        for (Pattern pattern : List.of(ZU_INFINITIVE, RULE_VERB)) {
            Matcher m = pattern.matcher(sentence);
            if (m.find()) {
                return m.start();
            }
        }
        return 0;
    }

    /**
     * Bemerkung zu einem Fristsatz: das Modalverb und, wie der Satz verneint. „verneint“ heißt, die Verneinung trifft
     * die Regelung („darf nicht“); bei „nicht …, sondern …“ gilt die Regelung hinter „sondern“.
     */
    private static String note(String sentence) {
        List<String> notes = new ArrayList<>();
        modal(sentence).ifPresent(modal -> notes.add("Modalverb " + modal.name().toLowerCase(Locale.ROOT)));
        if (Negations.contrast(sentence)) {
            notes.add(NOTE_CONTRAST);
        } else {
            switch (Negations.at(sentence, ruleAt(sentence))) {
                case SAME_CLAUSE -> notes.add("verneint");
                case ELSEWHERE -> notes.add(NOTE_OTHER_CLAUSE);
                case NONE -> {
                }
            }
        }
        return String.join(", ", notes);
    }

    /** Ob der Satz eine Verneinung enthält; was eine ist, entscheidet {@link Negations}. */
    static boolean negated(String sentence) {
        return Negations.any(sentence);
    }

    private static Optional<String> reference(String sentence) {
        boolean payment = PAYMENT_REFERENCE.matcher(sentence).find();
        boolean account = ACCOUNT_REFERENCE.matcher(sentence).find();
        if (payment == account) {
            return Optional.empty(); // keins oder beides: nicht eindeutig, die KI-Stufe soll es lesen
        }
        return Optional.of(payment ? REFERS_TO_PAYMENT : REFERS_TO_ACCOUNT);
    }

    /**
     * Verlängerung: genehmigt nur bei einem unverneinten Genehmigungswort, beantragt bei einem Antragswort. Ein
     * Antrag ist nie eine Genehmigung; ist beides oder nichts eindeutig, bleibt der Qualifier offen.
     */
    private static ExtractedField extension(String sentence, String flat, SourceReference source, String note) {
        boolean granted = ApprovalWording.namesGrant(sentence);
        boolean requested = ApprovalWording.namesRequest(sentence);
        boolean negated = negated(sentence);
        Qualifier qualifier = Qualifier.NONE;
        String extra = "";
        if (granted && negated) {
            extra = "Genehmigungswort verneint";
        } else if (granted && requested) {
            extra = "Antrag und Genehmigung im selben Satz, bitte prüfen";
        } else if (granted) {
            qualifier = Qualifier.GRANTED;
        } else if (requested) {
            qualifier = Qualifier.REQUESTED;
        }
        return field(DEADLINE_EXTENSION, "Verlängerung", flat, sentence, source).qualified(qualifier)
                .withNote(joined(note, extra));
    }

    /**
     * Ausnahme: genehmigt bei einem Genehmigungswort in einem Satz ohne Verneinung oder wenn das Dokument die
     * abweichende Frist selbst verbindlich setzt („abweichend von Nr. 6 … spätestens bis zum …“), beantragt bei einem
     * Antragswort. Verbindlich setzt nur ein Satz, der eine Frist regelt ({@link #isDeadlineSentence}); ein Bericht
     * („abweichend von der Regel wurden die Beträge bis zum … ausgeglichen“) setzt nichts, ebenso wenig ein
     * Möglichkeitswort („kann“, „darf“, „soll“). Bei „nicht innerhalb …, sondern spätestens bis zum …“ gilt die Frist
     * hinter „sondern“; verneint ist die Fristsetzung nur, wenn jede Fristangabe des Satzes in einem verneinten
     * Teilsatz steht. Ein Satz, der die Abweichung selbst verneint („nicht abweichend von Nr. 6, sondern nach der
     * allgemeinen Regel …“), setzt keine eigene Frist, siehe {@link #deviates}.
     */
    private static ExtractedField exception(String sentence, String flat, SourceReference source, String note) {
        boolean requested = ApprovalWording.namesRequest(sentence);
        Qualifier qualifier = Qualifier.NONE;
        String extra = "";
        if (ApprovalWording.namesGrant(sentence)) {
            if (negated(sentence)) {
                extra = "Satz mit Verneinung, Genehmigung bitte prüfen";
            } else if (requested) {
                extra = "Antrag und Genehmigung im selben Satz, bitte prüfen";
            } else {
                qualifier = Qualifier.GRANTED;
            }
        } else if (requested) {
            qualifier = Qualifier.REQUESTED;
        } else if (setsOwnDeadline(sentence)) {
            qualifier = Qualifier.GRANTED;
            extra = NOTE_OWN_DEADLINE;
        } else if (deviatesWithDeadline(sentence)) {
            extra = ApprovalWording.namesPossibility(sentence)
                    ? "Möglichkeitswort (kann, darf, soll) im Satz, bitte prüfen"
                    : setsDeadline(sentence) ? NOTE_DEVIATION_NEGATED : "abweichende Frist verneint, bitte prüfen";
        }
        return field(DEADLINE_EXCEPTION, "Ausnahme", flat, sentence, source).qualified(qualifier)
                .withNote(joined(note, extra));
    }

    /**
     * Ob das Dokument in diesem Satz die abweichende Frist selbst verbindlich setzt: Der Satz weicht ab und regelt
     * eine Frist, ohne Antrag und ohne Möglichkeitswort, und weder die Abweichung noch die Frist ist verneint. Die
     * Validierung liest KI-Angaben mit derselben Regel.
     */
    static boolean setsOwnDeadline(String sentence) {
        return deviatesWithDeadline(sentence) && deviates(sentence) && !ApprovalWording.namesRequest(sentence)
                && !ApprovalWording.namesPossibility(sentence) && setsDeadline(sentence);
    }

    /** Abweichungswort in einem Satz, der eine Frist regelt; ein Bericht („wurden … ausgeglichen“) zählt nicht. */
    private static boolean deviatesWithDeadline(String sentence) {
        return DEVIATION.matcher(sentence).find() && isDeadlineSentence(sentence);
    }

    /**
     * Ob der Satz wirklich abweicht: Ein Abweichungswort steht da, und keine Verneinung trifft es. „Nicht abweichend
     * von Nr. 6, sondern nach der allgemeinen Regel …“ und „Abweichend von Nr. 6 wird nicht verfahren; …“ weichen
     * nicht ab. Eine Verneinung hinter dem Abweichungswort trifft es nicht, wenn sie nur die bisherige Frist einer
     * Gegenüberstellung verneint („abweichend von Nr. 6 nicht innerhalb …, sondern spätestens bis zum …“).
     */
    private static boolean deviates(String sentence) {
        Matcher word = DEVIATION.matcher(sentence);
        while (word.find()) {
            if (Negations.at(sentence, word.start()) != Negations.Reach.SAME_CLAUSE
                    || (!Negations.before(sentence, word.start()) && contrastsDeadlines(sentence))) {
                return true;
            }
        }
        return false;
    }

    /** Gegenüberstellung zweier Fristen: Die eine ist verneint, hinter „sondern“ steht die andere. */
    private static boolean contrastsDeadlines(String sentence) {
        if (!Negations.contrast(sentence)) {
            return false;
        }
        Matcher signal = DEADLINE_SIGNAL.matcher(sentence);
        while (signal.find()) {
            if (Negations.at(sentence, signal.start()) == Negations.Reach.SAME_CLAUSE) {
                return true;
            }
        }
        return false;
    }

    /** Ob der Satz eine Frist nennt, die ihr Teilsatz nicht verneint. */
    private static boolean setsDeadline(String sentence) {
        Matcher signal = DEADLINE_SIGNAL.matcher(sentence);
        while (signal.find()) {
            if (Negations.at(sentence, signal.start()) != Negations.Reach.SAME_CLAUSE) {
                return true;
            }
        }
        return false;
    }

    private static String joined(String note, String extra) {
        return note.isEmpty() ? extra : extra.isEmpty() ? note : note + ", " + extra;
    }

    // --- Felder ------------------------------------------------------------------------------------------------

    private static ExtractedField field(String key, String label, String value, String raw, SourceReference source) {
        return new ExtractedField(key, label, value, raw.strip(), FieldStatus.EXPLICIT, ExtractionOrigin.REGEX,
                PROCESSOR, true, source, Qualifier.NONE, "", "");
    }

    private static Label line(String key, String label, String regex, Function<String, String> normalize) {
        return new Label(key, label, Pattern.compile("(?im)^\\s*" + regex + "\\b\\s*[:.]?\\s*" + LINE_VALUE),
                raw -> {
                    String value = normalize.apply(raw);
                    return value.isEmpty() ? Optional.empty() : Optional.of(value);
                });
    }

    /** Eine Beschriftung des Kopfs mit Wertgruppe 1 und Normalisierung; ohne normalisierten Wert kein Feld. */
    private record Label(String key, String label, Pattern pattern, Function<String, Optional<String>> normalize) {
    }

}
