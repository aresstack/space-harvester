package com.aresstack.spaceharvester.application.extraction;

import java.util.Objects;

/**
 * Ein Prüfhinweis zur Extraktion als Ganzes, etwa zur Unvollständigkeit. Macht ein Ergebnis ohne KI als
 * regelbasierten Teilbefund erkennbar. Fehlende einzelne Informationen sind Felder mit {@link FieldStatus#NOT_FOUND},
 * keine Hinweise; Zustände des Rechtswissens gehören nicht hierher, sondern zur Fristprüfung.
 *
 * @param code      fester Code
 * @param text      Erläuterung für Menschen
 * @param processor Stufe, die den Hinweis erzeugt hat; mit ihr wird er ersetzt ({@link FieldMerge}).
 *                  {@link Processor#UNKNOWN} ohne
 */
public record AnalysisNote(Code code, String text, Processor processor) {

    public enum Code {
        /** Der Dokumenttext war abgeschnitten. */
        TEXT_TRUNCATED,
        /** Der Text stammt aus der Texterkennung (Kopie mit Textebene), nicht aus dem Dokument selbst. */
        TEXT_RECOGNIZED,
        /** Die KI war nicht erreichbar; nur deterministische Extraktion. */
        AI_UNAVAILABLE,
        /** Die KI lieferte nur einen Teil. */
        AI_PARTIAL,
        /** Das Dokument ist nicht für die KI freigegeben (ADR 0028); nur deterministische Extraktion. */
        AI_NOT_RELEASED,
        /**
         * Gespeichertes Ergebnis einer früheren Version einer Stufe (ADR 0035 §6, Paket 4c); es wird als veraltet
         * gezeigt, nie still weitergeführt.
         */
        OUTDATED
    }

    public AnalysisNote {
        Objects.requireNonNull(code, "code");
        text = text == null ? "" : text;
        processor = processor == null ? Processor.UNKNOWN : processor;
    }

    /** Hinweis ohne erzeugende Stufe. */
    public AnalysisNote(Code code, String text) {
        this(code, text, Processor.UNKNOWN);
    }
}
