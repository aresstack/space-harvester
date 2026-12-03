package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;

import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Stabile Kennung eines Sachverhalts für Benutzerangaben und Abschluss (Urteil Paket 4a): aus den normalisierten
 * Kennzeichen ({@link IdentifierNormalizer#digits}), nie aus der Position im Text. Die Kennung der Abschnitte
 * ({@link AnalysisSection#matterId()}) zählt die Sachverhalte heute der Reihe nach ({@code sachverhalt-1} …); sie
 * änderte sich, sobald die Zerlegung einen Sachverhalt mehr oder weniger findet. Darum hängt hier nichts an ihr, solange
 * Kennzeichen belegt sind.
 *
 * <p>Vorrang: Bewirtschafternummer mit Objektkonto, sonst Buchungsstelle, sonst Haushaltsstelle. Ohne belegtes
 * Kennzeichen bleibt nur die Kennung der Zerlegung ({@code pos:} davor), damit sichtbar ist, dass sie nicht stabil ist.
 */
public final class MatterKeys {

    /** Vorsatz einer Kennung aus Kennzeichen. */
    public static final String FROM_IDENTIFIERS = "kz:";
    /** Vorsatz einer Kennung aus der Position (ohne belegtes Kennzeichen). */
    public static final String FROM_POSITION = "pos:";
    /** Kennung, wenn das ganze Dokument ein Sachverhalt ist und kein Kennzeichen belegt ist. */
    public static final String WHOLE_DOCUMENT = FROM_POSITION + "dokument";

    private MatterKeys() {
    }

    /**
     * Die Kennung eines Sachverhalts aus allen seinen Feldern.
     *
     * @param matterId Kennung der Zerlegung; leer, wenn das Dokument nur einen Sachverhalt hat
     * @param fields   die Felder aller Abschnitte dieses Sachverhalts
     */
    public static String of(String matterId, List<ExtractedField> fields) {
        String manager = digits(fields, DeadlineFieldKeys.MANAGER_NUMBER);
        String object = digits(fields, DeadlineFieldKeys.OBJECT_ACCOUNT);
        if (!manager.isEmpty() && !object.isEmpty()) {
            return FROM_IDENTIFIERS + manager + "/" + object;
        }
        for (String key : List.of(DeadlineFieldKeys.BOOKING_POINT, DeadlineFieldKeys.BUDGET_ITEM)) {
            String value = digits(fields, key);
            if (!value.isEmpty()) {
                return FROM_IDENTIFIERS + value;
            }
        }
        return matterId == null || matterId.isEmpty() ? WHOLE_DOCUMENT : FROM_POSITION + matterId;
    }

    /** Ob die Kennung aus Kennzeichen stammt und eine neue Zerlegung übersteht. */
    public static boolean stable(String matterKey) {
        return matterKey.startsWith(FROM_IDENTIFIERS);
    }

    /** Alle belegten (geprüften) normalisierten Werte eines Schlüssels, sortiert und mit „+“ verbunden; leer ohne. */
    private static String digits(List<ExtractedField> fields, String key) {
        TreeSet<String> values = new TreeSet<>();
        for (ExtractedField field : fields) {
            if (field.key().equals(key) && field.verified() && (field.status() == FieldStatus.EXPLICIT
                    || field.status() == FieldStatus.DERIVED)) {
                Optional<String> digits = IdentifierNormalizer.digits(field.value());
                digits.ifPresent(values::add);
            }
        }
        return String.join("+", values);
    }
}
