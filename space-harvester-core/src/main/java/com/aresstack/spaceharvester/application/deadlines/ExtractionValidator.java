package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.Processor;
import com.aresstack.spaceharvester.application.extraction.Qualifier;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import com.aresstack.spaceharvester.application.text.GroundedText;
import com.aresstack.spaceharvester.application.text.TextGrounding;
import com.aresstack.spaceharvester.application.text.TextSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.*;

/**
 * Validierung der KI-Angaben (ADR 0035, Abschnitt 3, Stufe 3): Jedes Zitat wird mit {@link TextGrounding} im Text
 * verankert, zuerst im Bereich seines Sachverhalts, dann im ganzen Dokument. Was nirgends eindeutig steht, wird
 * verworfen; was nur außerhalb seines Sachverhalts steht, bleibt unbestätigt mit Hinweis. Bestätigt wird außerdem nur,
 * wenn der Wert zum Zitat passt (Ziffern und Daten) und eine „genehmigt“-Angabe ein Genehmigungswort zitiert: Ein
 * Antrag ist nie eine Genehmigung.
 *
 * <p>Ein Zitat, das die Angabe verneint, bestätigt sie nicht (Ticket #1303 Punkt 2): „wird nicht verlängert“ ist
 * keine Verlängerung, „keine durchlaufenden Gelder“ keine Kategorie. Geprüft wird mit den Bausteinen der Regex-Stufe
 * ({@link Negations}, {@link IdentifierExtractor}), damit beide Stufen denselben Satz gleich lesen; die Angabe bleibt
 * mit Bemerkung stehen und ist unbestätigt.
 *
 * <p>Felder anderer Stufen bleiben unverändert. Zusammengeführt wird danach über {@code FieldMerge}.
 */
public final class ExtractionValidator implements ExtractionStage {

    public static final Processor PROCESSOR = new Processor("deadline-validation", "2");

    /** Angaben, die ein verneintes Zitat ins Gegenteil verkehrt; eine Fristaussage darf dagegen verneint sein. */
    private static final Set<String> NEGATABLE = Set.of(ACCOUNT_CATEGORY, DEADLINE_EXTENSION, DEADLINE_EXCEPTION);
    static final String NOTE_NEGATED = "Zitat verneint die Angabe";
    static final String NOTE_NEGATION = "Zitat enthält eine Verneinung, bitte prüfen";
    static final String NOTE_GRANT_NEGATION = "Zitat mit Verneinung, Genehmigung bitte prüfen";

    private final Function<AnalysisInput, List<DocumentPart>> parts;

    /** @param parts dieselben Sachverhalte wie für die KI-Stufe */
    public ExtractionValidator(Function<AnalysisInput, List<DocumentPart>> parts) {
        this.parts = Objects.requireNonNull(parts, "parts");
    }

    @Override
    public Processor processor() {
        return PROCESSOR;
    }

    @Override
    public DocumentAnalysis extract(AnalysisInput input, DocumentAnalysis previous) {
        String text = input.text();
        Map<String, DocumentPart> byMatter = parts.apply(input).stream()
                .collect(Collectors.toMap(DocumentPart::matterId, part -> part, (a, b) -> a));
        TextSpan whole = new TextSpan(0, text.length());
        int dropped = 0;
        List<AnalysisSection> sections = new ArrayList<>();
        for (AnalysisSection section : previous.sections()) {
            DocumentPart part = byMatter.get(section.matterId());
            TextSpan window = part == null ? whole : new TextSpan(part.start(), Math.min(part.end(), text.length()));
            List<ExtractedField> fields = new ArrayList<>();
            for (ExtractedField field : section.fields()) {
                if (field.origin() != ExtractionOrigin.AI || field.verified()) {
                    fields.add(field);
                    continue;
                }
                ExtractedField checked = check(text, field, window, whole);
                if (checked == null) {
                    dropped++;
                } else {
                    fields.add(checked);
                }
            }
            if (!fields.isEmpty()) {
                sections.add(new AnalysisSection(section.matterId(), section.matter(), section.title(), fields));
            }
        }
        List<AnalysisNote> notes = new ArrayList<>(previous.notes());
        if (dropped > 0) {
            notes.add(new AnalysisNote(AnalysisNote.Code.AI_PARTIAL, dropped == 1
                    ? "Eine KI-Angabe ohne Beleg im Text wurde verworfen."
                    : dropped + " KI-Angaben ohne Beleg im Text wurden verworfen.", PROCESSOR));
        }
        List<Processor> processors = new ArrayList<>(previous.processors());
        if (!processors.contains(PROCESSOR)) {
            processors.add(PROCESSOR);
        }
        return new DocumentAnalysis(previous.document(), previous.state(), sections, previous.failure(),
                previous.sample(), notes, processors);
    }

    /** Das geprüfte Feld oder {@code null}, wenn das Zitat nirgends eindeutig steht. */
    static ExtractedField check(String text, ExtractedField field, TextSpan window, TextSpan whole) {
        String quote = field.source().excerpt();
        boolean inside = true;
        TextGrounding.Result result = TextGrounding.ground(text, null, quote, window);
        if (!(result instanceof TextGrounding.Grounded) && !window.equals(whole)) {
            result = TextGrounding.ground(text, null, quote, whole);
            inside = false;
        }
        if (!(result instanceof TextGrounding.Grounded grounded)) {
            return null;
        }
        GroundedText found = grounded.text();
        SourceReference source = new SourceReference(field.source().section(), field.source().page(),
                field.source().paragraph(), found.span().start(), found.span().end(), found.text());
        List<String> problems = new ArrayList<>();
        if (!inside) {
            problems.add("Zitat steht außerhalb des Sachverhalts");
        }
        if (!valueMatchesQuote(field, found.text())) {
            problems.add("Wert steht so nicht im Zitat");
        }
        String read = FlowText.of(found.text()).text();
        boolean ownDeadline = field.key().equals(DEADLINE_EXCEPTION) && IdentifierExtractor.setsOwnDeadline(read);
        Optional<String> negation = ownDeadline ? Optional.empty() : negation(field, read);
        negation.ifPresent(problems::add);
        String remark = "";
        if (field.qualifier() == Qualifier.GRANTED) {
            if (ApprovalWording.namesGrant(read)) {
                if (negation.isEmpty() && IdentifierExtractor.negated(read)) {
                    problems.add(NOTE_GRANT_NEGATION);
                }
            } else if (ownDeadline) {
                remark = IdentifierExtractor.NOTE_OWN_DEADLINE;
            } else {
                problems.add(ApprovalWording.namesRequest(read)
                        ? "Zitat nennt nur einen Antrag, keine Genehmigung" : "Zitat nennt keine Genehmigung");
            }
        }
        List<String> remarks = new ArrayList<>(problems);
        if (!remark.isEmpty()) {
            remarks.add(remark);
        }
        String note = field.note();
        if (!remarks.isEmpty()) {
            String joined = String.join("; ", remarks);
            note = note.isEmpty() ? joined : note + "; " + joined;
        }
        return new ExtractedField(field.key(), field.label(), field.value(), field.rawValue(), field.status(),
                field.origin(), field.processor(), problems.isEmpty(), source, field.qualifier(), field.group(), note);
    }

    /**
     * Was das Zitat an der Angabe verneint; leer, wenn nichts. Verlängerung, Ausnahme und Kategorie werden wie in
     * der Regex-Stufe am Teilsatz ihres Begriffs geprüft und gelten, sobald der Begriff einmal unverneint dasteht.
     * Steht der Begriff nicht im Zitat, zählt jede Verneinung: Im Zweifel bleibt die Angabe unbestätigt. Setzt das
     * Dokument die abweichende Frist selbst, prüft der Aufrufer die Verneinung dort („nicht …, sondern bis zum …“).
     */
    static Optional<String> negation(ExtractedField field, String quote) {
        if (!NEGATABLE.contains(field.key())) {
            return Optional.empty();
        }
        Optional<Pattern> term = term(field);
        if (term.isPresent()) {
            Matcher place = term.get().matcher(quote);
            boolean named = false;
            while (place.find()) {
                if (Negations.at(quote, place.start()) != Negations.Reach.SAME_CLAUSE) {
                    return Optional.empty();
                }
                named = true;
            }
            if (named) {
                return Optional.of(NOTE_NEGATED);
            }
        }
        return IdentifierExtractor.negated(quote) ? Optional.of(NOTE_NEGATION) : Optional.empty();
    }

    /** Der Begriff, um den es bei der Angabe geht; leer bei einer Kategorie, für die die Regex-Stufe kein Muster hat. */
    private static Optional<Pattern> term(ExtractedField field) {
        return switch (field.key()) {
            case DEADLINE_EXTENSION -> Optional.of(IdentifierExtractor.EXTENSION);
            case DEADLINE_EXCEPTION -> Optional.of(IdentifierExtractor.EXCEPTION);
            case ACCOUNT_CATEGORY -> field.value().equals(CATEGORY_PASS_THROUGH)
                    ? Optional.of(IdentifierExtractor.PASS_THROUGH) : Optional.empty();
            default -> Optional.empty();
        };
    }

    /** Kennzeichen und Daten müssen im Zitat stehen; Freitext wird nicht verglichen. */
    private static boolean valueMatchesQuote(ExtractedField field, String quote) {
        return switch (field.key()) {
            case MANAGER_NUMBER, OBJECT_ACCOUNT, BOOKING_POINT, LEDGER_ACCOUNT, BUDGET_ITEM ->
                    quote.replaceAll("[^0-9]", "").contains(field.value());
            case DOCUMENT_DATE, VALID_FROM, VALID_UNTIL, DEADLINE_END -> quoteHasDate(quote, field.value());
            default -> true;
        };
    }

    private static boolean quoteHasDate(String quote, String iso) {
        return IdentifierNormalizer.datesIn(quote).stream().anyMatch(date -> date.toString().equals(iso));
    }
}
