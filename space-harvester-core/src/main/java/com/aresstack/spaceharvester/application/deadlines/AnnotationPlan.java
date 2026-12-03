package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.document.PdfAnnotator;

import java.util.ArrayList;
import java.util.List;

/**
 * Übersetzt ein Analyseergebnis in das, was der annotierte Export ins PDF schreibt ({@link PdfAnnotator}): jede
 * gefundene Angabe mit ihrer Fundstelle als Kommentar an der Textstelle, alles Offene als Liste für die Analyseseite
 * (nicht Gefundenes, Widersprüche, unbestätigte Angaben der KI) und die Prüfhinweise des Ergebnisses. Die Worte für
 * den Stand sind die der Extraktionsansicht: ausdrücklich, abgeleitet, nicht gefunden, Widerspruch.
 */
public final class AnnotationPlan {

    static final String EXPLICIT = "ausdrücklich";
    static final String DERIVED = "abgeleitet";
    static final String CONFLICT = "Widerspruch";
    static final String NOT_FOUND = "nicht gefunden";
    static final String REQUESTED = "beantragt";
    static final String GRANTED = "genehmigt";
    static final String CONFLICT_OPEN = "widersprüchliche Angaben, bitte prüfen";
    static final String UNVERIFIED_OPEN = "von der KI genannt, Fundstelle nicht bestätigt";
    static final String FAILED_HINT = "Die Analyse ist fehlgeschlagen: ";

    private AnnotationPlan() {
    }

    /** Der Plan für das Dokument {@code title}; Schlagworte sucht {@link DeadlineKeywords} je Seite. */
    public static PdfAnnotator.Request of(String title, DocumentAnalysis analysis) {
        List<PdfAnnotator.Fact> facts = new ArrayList<>();
        List<String> open = new ArrayList<>();
        List<String> hints = new ArrayList<>();
        for (AnalysisSection section : analysis.sections()) {
            for (ExtractedField field : section.fields()) {
                String label = label(section, field);
                if (field.status() == FieldStatus.NOT_FOUND) {
                    open.add(label + ": " + NOT_FOUND);
                    continue;
                }
                facts.add(new PdfAnnotator.Fact(label, field.value(), word(field.status()), field.source().excerpt(),
                        tone(field.status()), field.note()));
                if (field.status() == FieldStatus.CONFLICT) {
                    open.add(valued(label, field) + " (" + CONFLICT_OPEN + ")");
                } else if (field.origin() == ExtractionOrigin.AI && !field.verified()) {
                    open.add(valued(label, field) + " (" + UNVERIFIED_OPEN + ")");
                }
            }
        }
        for (AnalysisNote note : analysis.notes()) {
            if (!note.text().isBlank()) {
                hints.add(note.text());
            }
        }
        if (analysis.state() == AnalysisState.FAILED && !analysis.failure().isBlank()) {
            hints.add(FAILED_HINT + analysis.failure());
        }
        return new PdfAnnotator.Request(title, facts, AnnotationPlan::keywords, open, hints);
    }

    /** Wie viele Angaben der Plan aus dem Ergebnis nimmt (alles außer „nicht gefunden“). */
    public static int facts(DocumentAnalysis analysis) {
        return (int) analysis.sections().stream().flatMap(section -> section.fields().stream())
                .filter(field -> field.status() != FieldStatus.NOT_FOUND).count();
    }

    private static List<PdfAnnotator.Hit> keywords(String pageText) {
        List<PdfAnnotator.Hit> hits = new ArrayList<>();
        for (DeadlineKeywords.Keyword keyword : DeadlineKeywords.find(pageText)) {
            hits.add(new PdfAnnotator.Hit(keyword.start(), keyword.end(), keyword.term(), keyword.negated()));
        }
        return hits;
    }

    /** Feldname mit Sachverhalt davor und Art der Aussage dahinter, etwa „Konto 1, Fristverlängerung (beantragt)“. */
    private static String label(AnalysisSection section, ExtractedField field) {
        String label = section.matter().isEmpty() ? field.label() : section.matter() + ", " + field.label();
        return switch (field.qualifier()) {
            case REQUESTED -> label + " (" + REQUESTED + ")";
            case GRANTED -> label + " (" + GRANTED + ")";
            case NONE -> label;
        };
    }

    private static String valued(String label, ExtractedField field) {
        return field.value().isEmpty() ? label : label + ": " + field.value();
    }

    private static String word(FieldStatus status) {
        return switch (status) {
            case EXPLICIT -> EXPLICIT;
            case DERIVED -> DERIVED;
            case CONFLICT -> CONFLICT;
            case NOT_FOUND -> NOT_FOUND;
        };
    }

    private static PdfAnnotator.Tone tone(FieldStatus status) {
        return switch (status) {
            case DERIVED -> PdfAnnotator.Tone.DERIVED;
            case CONFLICT -> PdfAnnotator.Tone.CONFLICT;
            case EXPLICIT, NOT_FOUND -> PdfAnnotator.Tone.EXPLICIT;
        };
    }
}
