package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.DocumentRef;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * Eine Angabe des Benutzers zur Fristprüfung (ADR 0035, Nachtrag Paket 4a, Befund A4): eigene Herkunft
 * ({@code ExtractionOrigin.USER}) neben Mustersuche, KI und Ableitung, getrennt vom Analyseergebnis abgelegt. Der
 * Schlüssel ist (Ablage, Dokument, Sachverhalt, Angabe) ohne ETag: Eine neue Analyse verwirft die Angabe nicht. Gehört
 * sie zu einer anderen Fassung des Dokuments ({@link #documentVersion()}), steht sie als „zu bestätigen“ und zählt
 * nicht, bis der Benutzer sie bestätigt. Das Entstehungsjahr wird nie aus dem Erlassdatum vorbelegt (ADR 0035 §6).
 *
 * @param origin          Ablage des Dokuments, etwa {@code eakte}
 * @param documentId      Kennung des Dokuments in der Ablage
 * @param matterKey       stabiler Sachverhalt ({@link MatterKeys}); leer für Angaben zum ganzen Dokument
 * @param field           welche Angabe
 * @param value           der Wert, geprüft je {@link Field}
 * @param documentVersion Fassung (ETag), zu der der Benutzer die Angabe gemacht oder bestätigt hat
 * @param enteredBy       wer sie gemacht hat
 * @param enteredAt       wann
 */
public record UserInput(String origin, String documentId, String matterKey, Field field, String value,
                        String documentVersion, String enteredBy, Instant enteredAt) {

    /** Frühestes Entstehungsjahr, das die App annimmt (Plausibilität der Eingabe, keine Fachregel). */
    public static final int FIRST_YEAR = 1949;
    /** Spätestes Entstehungsjahr, das die App annimmt. */
    public static final int LAST_YEAR = 2199;

    /** Einordnung: Das Dokument regelt einen Einzelfall. */
    public static final String SINGLE_CASE = "einzelfall";
    /** Einordnung: Das Dokument ist eine Rechtsquelle (Erlass, Rundschreiben, Genehmigung). */
    public static final String LEGAL_SOURCE = "rechtsquelle";

    /** Welche Angabe der Benutzer macht. */
    public enum Field {
        /** Entstehungsjahr des Geschäftsvorfalls, je Sachverhalt. */
        ORIGIN_YEAR("Entstehungsjahr"),
        /** Buch, in dem das Konto geführt wird ({@code vorschuss} oder {@code verwahrung}), je Sachverhalt. */
        BOOK("Buch"),
        /** Einordnung des Dokuments ({@link #SINGLE_CASE} oder {@link #LEGAL_SOURCE}), für das ganze Dokument. */
        CLASSIFICATION("Einordnung");

        private final String label;

        Field(String label) {
            this.label = label;
        }

        /** Name zur Anzeige. */
        public String label() {
            return label;
        }

        /** Ob die Angabe für das ganze Dokument gilt statt für einen Sachverhalt. */
        public boolean documentWide() {
            return this == CLASSIFICATION;
        }
    }

    private static final Set<String> BOOKS = Set.of(DeadlineFieldKeys.BOOK_ADVANCE, DeadlineFieldKeys.BOOK_CUSTODY);
    private static final Set<String> CLASSIFICATIONS = Set.of(SINGLE_CASE, LEGAL_SOURCE);

    public UserInput {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(documentId, "documentId");
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(enteredAt, "enteredAt");
        if (documentId.isBlank()) {
            throw new IllegalArgumentException("documentId ist leer");
        }
        if (enteredBy == null || enteredBy.isBlank()) {
            throw new IllegalArgumentException("Angabe ohne Benutzer");
        }
        matterKey = field.documentWide() || matterKey == null ? "" : matterKey;
        if (!field.documentWide() && matterKey.isEmpty()) {
            throw new IllegalArgumentException(field.label() + " gilt je Sachverhalt");
        }
        value = value == null ? "" : value.strip();
        documentVersion = documentVersion == null ? "" : documentVersion;
        switch (field) {
            case ORIGIN_YEAR -> year(value);
            case BOOK -> {
                if (!BOOKS.contains(value)) {
                    throw new IllegalArgumentException("Buch muss „vorschuss“ oder „verwahrung“ sein");
                }
            }
            case CLASSIFICATION -> {
                if (!CLASSIFICATIONS.contains(value)) {
                    throw new IllegalArgumentException("Einordnung muss „einzelfall“ oder „rechtsquelle“ sein");
                }
            }
        }
    }

    /** Eine Angabe zum Dokumentstand {@code document}. */
    public static UserInput of(DocumentRef document, String matterKey, Field field, String value, String enteredBy,
                               Instant enteredAt) {
        Objects.requireNonNull(document, "document");
        return new UserInput(document.origin(), document.id(), matterKey, field, value, document.version(), enteredBy,
                enteredAt);
    }

    /** Der Wert zur Anzeige: „Vorschuss“, „Einzelfall“ statt der gespeicherten Kennung; das Jahr unverändert. */
    public String shownValue() {
        return switch (field) {
            case ORIGIN_YEAR -> value;
            case BOOK -> DeadlineFieldKeys.BOOK_ADVANCE.equals(value) ? "Vorschuss" : "Verwahrung";
            case CLASSIFICATION -> SINGLE_CASE.equals(value) ? "Einzelfall" : "Rechtsquelle";
        };
    }

    /** Ob die Angabe zu genau dieser Fassung gemacht oder bestätigt wurde; sonst ist sie „zu bestätigen“. */
    public boolean confirmedFor(DocumentRef document) {
        return document.origin().equals(origin) && document.id().equals(documentId)
                && document.version().equals(documentVersion);
    }

    /** Das Entstehungsjahr als Zahl; nur für {@link Field#ORIGIN_YEAR}. */
    public int year() {
        if (field != Field.ORIGIN_YEAR) {
            throw new IllegalStateException("Keine Jahresangabe");
        }
        return year(value);
    }

    /** Schlüssel ohne Fassung: Eine neue Angabe gleichen Schlüssels ersetzt die alte. */
    public Key key() {
        return new Key(origin, documentId, matterKey, field);
    }

    /** Schlüssel einer Angabe. */
    public record Key(String origin, String documentId, String matterKey, Field field) {

        public Key {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(documentId, "documentId");
            Objects.requireNonNull(field, "field");
            matterKey = field.documentWide() || matterKey == null ? "" : matterKey;
        }
    }

    private static int year(String value) {
        int year;
        try {
            year = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Entstehungsjahr muss eine Jahreszahl sein", e);
        }
        if (year < FIRST_YEAR || year > LAST_YEAR) {
            throw new IllegalArgumentException("Entstehungsjahr außerhalb von " + FIRST_YEAR + " bis " + LAST_YEAR);
        }
        return year;
    }
}
