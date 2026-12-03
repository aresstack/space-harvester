package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.spaceharvester.application.deadlines.LegalKnowledgeRepository;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing;
import com.aresstack.spaceharvester.application.deadlines.LegalSourceProfile;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Was der Prüfpfad außerhalb der Extraktionsansicht anstößt (ADR 0035, Paket 4d): Einstellungen öffnen und eine
 * Unterlage ablegen. Die App setzt es um; ohne Umsetzung fehlt die Aktion in der Zeile, statt ins Leere zu führen.
 * Aufrufe auf dem EDT.
 */
public interface ReviewActions {

    /** Keine Aktionen außerhalb der Ansicht. */
    ReviewActions NONE = new ReviewActions() {
    };

    /** Ob die KI-Freigabe geöffnet werden kann. */
    default boolean canRelease() {
        return false;
    }

    /** Öffnet die KI-Freigabe (ADR 0028), damit der Benutzer die Ablage des Dokuments freigibt. */
    default void release(DocumentRef document) {
    }

    /** Name der Quelle des Dokuments bei den KI-Freigaben, etwa „E-Akte“. */
    default String releaseTitle(DocumentRef document) {
        return document.origin();
    }

    /**
     * Ob sich das einrichten lässt, worauf der Eintrag zeigt.
     *
     * @param subject {@link WhatIsMissing.Entry#subject()} eines Eintrags mit {@link WhatIsMissing.Remedy#SETUP}
     */
    default boolean canSetUp(String subject) {
        return false;
    }

    /** Öffnet die Einstellung, die den Eintrag erledigt (Modell der Zeile „Fristen“ oder Rechtsquellen). */
    default void setUp(String subject) {
    }

    /**
     * Ob die App Rechtsquellen ablegen kann (Paket 4b2): Dann gibt es den Umschalter „Einzelfall | Rechtsquelle“, die
     * Seite mit dem Steckbrief und „Ablegen…“ in den Zeilen.
     */
    default boolean canFile() {
        return false;
    }

    /** Name der eingerichteten Rechtsquellen-Ablage (Ordner-Quelle mit Markierung); leer, solange es keine gibt. */
    default Optional<String> filingTarget() {
        return Optional.empty();
    }

    /**
     * Legt das Dokument mit seinem bestätigten Steckbrief als Rechtsquelle ab: kopiert es in den Ordner der Ablage und
     * liest genau diese Datei ein, mit diesem einen Klick. Kehrt sofort zurück; {@code done} bekommt auf dem EDT den
     * Satz für den Benutzer.
     */
    default void fileAsLegalSource(DocumentRef document, LegalSourceProfile.Facts facts, Consumer<String> done) {
    }

    /** Wie {@link #fileAsLegalSource}, für eine Datei, die der Benutzer wählt; den Steckbrief trägt er dabei ein. */
    default void fileFromDisk(Consumer<String> done) {
    }

    /**
     * Ob ein Eintrag zum Einrichten die Rechtsquellen meint (Zustand des Rechtswissens); sonst das Modell der Zeile
     * „Fristen“.
     */
    static boolean legalSources(String subject) {
        for (LegalKnowledgeRepository.State state : LegalKnowledgeRepository.State.values()) {
            if (state.name().equals(subject)) {
                return true;
            }
        }
        return false;
    }
}
