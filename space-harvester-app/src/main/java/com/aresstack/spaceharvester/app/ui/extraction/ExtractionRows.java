package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.SourceReference;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * Wie ein Analyseergebnis in der Extraktionsansicht erscheint: Zeilen (Abschnittsüberschrift oder Feld), Wörter und
 * Farben je Stand. Ohne Swing-Zustand, damit es sich ohne Fenster prüfen lässt. Farben stehen immer mit ihrem Wort.
 */
public final class ExtractionRows {

    static final String NOT_FOUND_VALUE = "— nicht gefunden —";
    /** Vorsatz eines Hinweises in Ansicht und Chat. */
    static final String HINT = "Hinweis: ";

    private ExtractionRows() {
    }

    /** Eine Zeile der Tabelle: eine Überschrift ({@code field == null}) oder ein Feld. */
    record Row(String heading, ExtractedField field) {

        boolean isHeading() {
            return field == null;
        }
    }

    /** Je Abschnitt eine Überschrift, darunter seine Felder in Lieferreihenfolge; widersprüchliche bleiben getrennt. */
    static List<Row> rows(DocumentAnalysis analysis) {
        List<Row> rows = new ArrayList<>();
        if (analysis == null) {
            return rows;
        }
        for (AnalysisSection section : analysis.sections()) {
            rows.add(new Row(section.heading(), null));
            for (ExtractedField field : section.fields()) {
                rows.add(new Row(section.heading(), field));
            }
        }
        return rows;
    }

    /** Der Stand als Wort (UX: ausdrücklich, abgeleitet, nicht gefunden, Widerspruch). */
    static String word(FieldStatus status) {
        return switch (status) {
            case EXPLICIT -> "ausdrücklich";
            case DERIVED -> "abgeleitet";
            case NOT_FOUND -> "nicht gefunden";
            case CONFLICT -> "Widerspruch";
        };
    }

    /** Die Farbe zum Wort: grün, gelb, grau; Rot nur für Widerspruch. */
    static Color tone(FieldStatus status) {
        return switch (status) {
            case EXPLICIT -> Comic.STANDING_CURRENT;
            case DERIVED -> Comic.STANDING_UNCLEAR;
            case NOT_FOUND -> Comic.STANDING_OUTDATED;
            case CONFLICT -> Comic.RED;
        };
    }

    /** Feldname, mit Art der Aussage und Erläuterung in Klammern, etwa „Fristverlängerung (beantragt)“. */
    static String label(ExtractedField field) {
        List<String> extra = new ArrayList<>();
        switch (field.qualifier()) {
            case REQUESTED -> extra.add("beantragt");
            case GRANTED -> extra.add("genehmigt");
            default -> {
            }
        }
        if (!field.note().isEmpty()) {
            extra.add(field.note());
        }
        return extra.isEmpty() ? field.label() : field.label() + " (" + String.join(", ", extra) + ")";
    }

    /** Die eine Anzeige eines Datums in der Extraktion: Fristen, Abschluss, Steckbrief und Faktentabelle. */
    static final java.time.format.DateTimeFormatter DAY = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");
    /** Datumsfelder stehen normalisiert als ISO-Datum im Ergebnis ({@code 2026-03-15}). */
    private static final java.util.regex.Pattern ISO_DATE = java.util.regex.Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    /** Der Wert oder die ausdrückliche Leermeldung; ein ISO-Datum als TT.MM.JJJJ. */
    static String value(ExtractedField field) {
        if (field.value().isEmpty()) {
            return NOT_FOUND_VALUE;
        }
        if (ISO_DATE.matcher(field.value()).matches()) {
            try {
                return DAY.format(java.time.LocalDate.parse(field.value()));
            } catch (java.time.format.DateTimeParseException e) {
                return field.value();
            }
        }
        return field.value();
    }

    /** Die Fundstelle kurz: Abschnitt, Seite, Absatz, sonst der Anfang des Auszugs; leer ohne. */
    static String source(SourceReference source) {
        List<String> parts = new ArrayList<>();
        if (!source.section().isEmpty()) {
            parts.add(source.section());
        }
        if (source.page() > 0) {
            parts.add("S. " + source.page());
        }
        if (source.paragraph() > 0) {
            parts.add("Abs. " + source.paragraph());
        }
        if (parts.isEmpty() && !source.excerpt().isEmpty()) {
            parts.add("„" + shorten(source.excerpt(), 60) + "“");
        }
        return String.join(" · ", parts);
    }

    /** Herkunft und Prüfung für den Tooltip des Stands. */
    static String origin(ExtractedField field) {
        String origin = switch (field.origin()) {
            case REGEX -> "Muster im Text";
            case AI -> "KI";
            case DERIVED -> "abgeleitet aus anderen Angaben";
            case USER -> "Angabe von dir";
        };
        return "Herkunft: " + origin + (field.verified() ? " · Fundstelle geprüft" : " · unbestätigt");
    }

    /** Der Stand des Dokuments für die Statuszeile, mit Zählern bei fertiger Analyse. */
    static String status(DocumentAnalysis analysis) {
        if (analysis == null) {
            return "Kein Dokument ausgewählt";
        }
        return switch (analysis.state()) {
            case NOT_ANALYZED -> "Noch nicht analysiert";
            case IN_PROGRESS -> "Analyse läuft …";
            case FAILED -> "Analyse fehlgeschlagen" + (analysis.failure().isEmpty() ? "" : ": " + analysis.failure());
            case COMPLETED -> (analysis.fieldCount() == 0 ? "Analysiert: keine Informationen gefunden"
                    : "Analysiert: " + analysis.fieldCount() + " Informationen, davon "
                    + conflicts(analysis.count(FieldStatus.CONFLICT))) + hintCount(notes(analysis).size());
        };
    }

    /**
     * Die Hinweise zum ganzen Ergebnis als Sätze: was nicht gelaufen ist (KI nicht freigegeben, kein Modell), was
     * verworfen oder gekürzt wurde. Ohne sie hielte man das Ergebnis für vollständig. Leer ohne Hinweise.
     */
    static List<String> notes(DocumentAnalysis analysis) {
        return notes(analysis, java.util.Set.of());
    }

    /** Wie {@link #notes(DocumentAnalysis)}, ohne die Hinweise dieser Codes (der Prüfpfad zeigt sie als Eintrag). */
    static List<String> notes(DocumentAnalysis analysis, java.util.Set<AnalysisNote.Code> without) {
        if (analysis == null) {
            return List.of();
        }
        return analysis.notes().stream().filter(note -> !without.contains(note.code())).map(ExtractionRows::note)
                .distinct().toList();
    }

    /** Der Text des Hinweises; fehlt er, ein Satz zum Code. */
    static String note(AnalysisNote note) {
        if (!note.text().isBlank()) {
            return note.text();
        }
        return switch (note.code()) {
            case TEXT_TRUNCATED -> "Der Dokumenttext wurde gekürzt; nicht alles wurde gelesen.";
            case TEXT_RECOGNIZED -> "Der Text stammt aus der Texterkennung; bitte am Original prüfen.";
            case AI_UNAVAILABLE -> "Die KI war nicht verfügbar; nur die Mustersuche ist gelaufen.";
            case AI_PARTIAL -> "Die KI lieferte nur einen Teil.";
            case AI_NOT_RELEASED -> "Das Dokument ist nicht für die KI freigegeben; nur die Mustersuche ist gelaufen.";
            // Neue Codes ohne Text bleiben übersetzbar und sichtbar
            default -> "Die Analyse ist unvollständig.";
        };
    }

    /**
     * Das Ergebnis als Text für den Chat: Stand und Hinweise, dann je Abschnitt die Felder mit Wert, Stand und Fundstelle, so wie
     * die Tabelle sie zeigt.
     */
    public static String text(DocumentAnalysis analysis) {
        StringBuilder text = new StringBuilder(status(analysis));
        if (analysis != null) {
            // Hinweise zum ganzen Ergebnis (abgeschnitten, ohne KI …): ohne sie hielte der Chat es für vollständig.
            for (String note : notes(analysis)) {
                text.append('\n').append(HINT).append(note);
            }
        }
        for (Row row : rows(analysis)) {
            if (row.isHeading()) {
                text.append("\n\n").append(row.heading()).append(':');
                continue;
            }
            ExtractedField field = row.field();
            String where = source(field.source());
            text.append("\n- ").append(label(field)).append(": ").append(value(field)).append(" [")
                    .append(word(field.status())).append(where.isEmpty() ? "" : " · " + where).append(']');
        }
        return text.toString();
    }

    private static String hintCount(int count) {
        return count == 0 ? "" : " · " + count + (count == 1 ? " Hinweis" : " Hinweise");
    }

    private static String conflicts(long count) {
        return count + (count == 1 ? " Widerspruch" : " Widersprüche");
    }

    private static String shorten(String text, int max) {
        String flat = text.replaceAll("\\s+", " ");
        return flat.length() <= max ? flat : flat.substring(0, max - 1) + "…";
    }
}
