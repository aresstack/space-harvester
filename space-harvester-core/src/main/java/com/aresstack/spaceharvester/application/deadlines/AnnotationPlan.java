package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import com.aresstack.spaceharvester.document.PassageLocator;
import com.aresstack.spaceharvester.document.PdfAnnotator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Übersetzt ein Analyseergebnis in das, was der annotierte Export ins Dokument schreibt ({@link PdfAnnotator}): jede
 * gefundene Angabe mit ihrer Fundstelle als Kommentar an der Textstelle, die offenen Punkte für die Analyseseite und
 * die Prüfhinweise des Ergebnisses. Die offenen Punkte leitet der Plan nicht selbst ab: Sie sind die Liste „Was fehlt“
 * des Prüfergebnisses ({@link WhatIsMissing}, ADR 0035, Nachtrag Paket 4a), mit denselben Sätzen wie in der
 * Extraktionsansicht. Die Worte für den Stand einer Angabe sind die der Ansicht: ausdrücklich, abgeleitet, nicht
 * gefunden, Widerspruch.
 */
public final class AnnotationPlan {

    static final String EXPLICIT = "ausdrücklich";
    static final String DERIVED = "abgeleitet";
    static final String CONFLICT = "Widerspruch";
    static final String NOT_FOUND = "nicht gefunden";
    static final String REQUESTED = "beantragt";
    static final String GRANTED = "genehmigt";
    static final String FAILED_HINT = "Die Analyse ist fehlgeschlagen: ";
    /** Trennt den Namen eines Sachverhalts vom Satz seines offenen Punkts, etwa „Konto 1: …“. */
    static final String MATTER_JOIN = ": ";

    private AnnotationPlan() {
    }

    /**
     * Der Plan für das Dokument {@code title}; Schlagworte sucht {@link DeadlineKeywords} je Seite.
     *
     * @param text   der Text, den die Analyse gelesen hat. Aus ihm und dem Zeichenbereich einer Fundstelle ergibt
     *               sich, die wievielte Stelle eines mehrfach vorkommenden Auszugs gemeint ist; leer: unbekannt, die
     *               Angabe wird dann nur an einer eindeutigen Stelle platziert
     * @param review das Prüfergebnis zu diesem Analyseergebnis; seine offenen Einträge sind die offenen Punkte, erst
     *               die des Dokuments, dann je Sachverhalt mit dessen Namen davor
     */
    public static PdfAnnotator.Request of(String title, DocumentAnalysis analysis, String text,
                                          DeadlineReview review) {
        Objects.requireNonNull(review, "review");
        Map<String, List<int[]>> spots = new HashMap<>();
        List<PdfAnnotator.Fact> facts = new ArrayList<>();
        for (AnalysisSection section : analysis.sections()) {
            for (ExtractedField field : section.fields()) {
                if (field.status() == FieldStatus.NOT_FOUND) {
                    continue;
                }
                facts.add(new PdfAnnotator.Fact(label(section, field), ShownValues.of(field), word(field.status()),
                        field.source().excerpt(), tone(field.status()), field.note(),
                        occurrence(text, field.source(), spots)));
            }
        }
        List<String> open = new ArrayList<>();
        // Ein Hinweis, der schon als offener Punkt des Dokuments dasteht, erscheint nicht noch einmal.
        Set<String> told = new HashSet<>();
        for (WhatIsMissing.Entry entry : review.missing().open()) {
            open.add(entry.sentence());
            told.add(entry.subject());
        }
        for (DeadlineReview.Matter matter : review.matters()) {
            for (WhatIsMissing.Entry entry : matter.missing().open()) {
                open.add(matter.heading().isEmpty() ? entry.sentence()
                        : matter.heading() + MATTER_JOIN + entry.sentence());
            }
        }
        List<String> hints = new ArrayList<>();
        for (AnalysisNote note : analysis.notes()) {
            boolean alreadyOpen = DeadlineReviewer.listed(note) && told.contains(note.code().name());
            if (!note.text().isBlank() && !alreadyOpen) {
                hints.add(note.text());
            }
        }
        if (analysis.state() == AnalysisState.FAILED && !analysis.failure().isBlank()) {
            hints.add(FAILED_HINT + analysis.failure());
        }
        return new PdfAnnotator.Request(title, facts, AnnotationPlan::keywords, open, hints);
    }

    /** Die wievielte Stelle ihres Auszugs die Fundstelle im Text der Analyse ist. */
    private static PdfAnnotator.Occurrence occurrence(String text, SourceReference source,
                                                      Map<String, List<int[]>> spots) {
        if (text == null || text.isEmpty() || !source.hasRange() || source.excerpt().isEmpty()) {
            return PdfAnnotator.Occurrence.UNKNOWN;
        }
        List<int[]> all = spots.computeIfAbsent(source.excerpt(), excerpt -> PassageLocator.locateAll(text, excerpt));
        for (int index = 0; index < all.size(); index++) {
            int[] spot = all.get(index);
            if (spot[0] < source.end() && source.start() < spot[1]) {
                return new PdfAnnotator.Occurrence(index + 1, all.size());
            }
        }
        return PdfAnnotator.Occurrence.UNKNOWN;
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
