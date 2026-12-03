package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.ExtractedField;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/**
 * Der Wert einer Angabe zur Anzeige. Die Extraktion speichert Kennungen und normalisierte Werte
 * ({@code verwahrung}, {@code durchlaufende-gelder}, {@code 2026-03-15}); Menschen lesen überall dasselbe Wort dafür:
 * in der Extraktionsansicht, im annotierten Export und in den Sätzen der Fristprüfung.
 */
public final class ShownValues {

    /** Die eine Anzeige eines Datums in der Extraktion. */
    public static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    static final String ADVANCE = "Vorschuss";
    static final String CUSTODY = "Verwahrung";
    /** Datumsfelder stehen normalisiert als ISO-Datum im Ergebnis. */
    private static final Pattern ISO_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private ShownValues() {
    }

    /** Der Wert des Felds zur Anzeige; leer bleibt leer. */
    public static String of(ExtractedField field) {
        return of(field.key(), field.value());
    }

    /** Der Wert {@code value} des Felds mit dem Schlüssel {@code key} zur Anzeige. */
    public static String of(String key, String value) {
        if (DeadlineFieldKeys.BOOK.equals(key)) {
            return book(value);
        }
        if (DeadlineFieldKeys.ACCOUNT_CATEGORY.equals(key)) {
            return PublicDeadlineRules.categoryName(value);
        }
        if (ISO_DATE.matcher(value).matches()) {
            try {
                return DAY.format(LocalDate.parse(value));
            } catch (DateTimeParseException e) {
                return value;
            }
        }
        return value;
    }

    /** Das Buch eines Kontos: „Vorschuss“ oder „Verwahrung“; ein unbekannter Wert bleibt, wie er ist. */
    public static String book(String value) {
        if (DeadlineFieldKeys.BOOK_ADVANCE.equals(value)) {
            return ADVANCE;
        }
        return DeadlineFieldKeys.BOOK_CUSTODY.equals(value) ? CUSTODY : value;
    }
}
