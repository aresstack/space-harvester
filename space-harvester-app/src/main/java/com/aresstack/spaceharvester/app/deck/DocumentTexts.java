package com.aresstack.spaceharvester.app.deck;

import com.aresstack.spaceharvester.application.assets.DocumentText;
import com.aresstack.spaceharvester.application.assets.ExtractionLimits;
import com.aresstack.spaceharvester.application.recognition.TextRecognition;
import com.aresstack.spaceharvester.application.release.AiRelease;
import com.aresstack.spaceharvester.source.TikaDocumentText;

import java.util.Objects;
import java.util.Optional;

/**
 * Der Tika-Adapter für Vorschauen außerhalb der Quellen (Dateien und E-Akte im Deck, Dateianhänge im Chat, Dokumente
 * im Chat-Browser), mit denselben Grenzen wie die Quellen ({@code space-harvester.assets.extraction.*}). Die App setzt
 * die Grenzen bei jedem Start der Laufzeit; bis dahin gelten die Vorgaben. Früher hatte die Vorschau eigene feste
 * 50 MB und Tika-Vorgaben (Angelo 26.11.2026: keine Magic Numbers).
 */
public final class DocumentTexts {

    private static volatile Current current = new Current(ExtractionLimits.DEFAULTS, TikaDocumentText.shared());

    private record Current(ExtractionLimits limits, DocumentText text) {
    }

    private DocumentTexts() {
    }

    /** Übernimmt die eingestellten Grenzen; dieselben Grenzen noch einmal ändern nichts. */
    public static void limits(ExtractionLimits limits) {
        Objects.requireNonNull(limits, "limits");
        if (!limits.equals(current.limits())) {
            current = new Current(limits, new TikaDocumentText(limits));
        }
    }

    /** Die eingestellten Grenzen. */
    public static ExtractionLimits limits() {
        return current.limits();
    }

    /** Der Adapter mit den eingestellten Grenzen. */
    public static DocumentText text() {
        return current.text();
    }

    private static volatile TextRecognition recognition;
    private static volatile AiRelease release;

    /**
     * Schließt die Texterkennung an (bei jedem Start der Laufzeit); {@code null} trennt sie. Der Text-Reiter liest dann
     * zu einem PDF ohne Textebene die erkannte Kopie, und „Texterkennung starten“ erkennt mit der Zeile
     * „Texterkennung“ (Angelo 03.12.2026: die Erkennung sitzt im Textbereich).
     */
    public static void recognition(TextRecognition recognition, AiRelease release) {
        DocumentTexts.recognition = recognition;
        DocumentTexts.release = release;
    }

    /** Die angeschlossene Texterkennung, falls es eine Laufzeit gibt. */
    public static Optional<TextRecognition> recognition() {
        return Optional.ofNullable(recognition);
    }

    /** Die KI-Freigabe der Laufzeit (ADR 0028), falls es eine gibt. */
    public static Optional<AiRelease> release() {
        return Optional.ofNullable(release);
    }

    /** Die erkannte Kopie zu einem PDF, falls es eine gibt; sonst leer. */
    public static Optional<byte[]> recognized(String name, byte[] bytes) {
        TextRecognition current = recognition;
        if (current == null || !TextRecognition.isPdf(name, null, bytes)) {
            return Optional.empty();
        }
        return current.recognized(bytes);
    }
}
