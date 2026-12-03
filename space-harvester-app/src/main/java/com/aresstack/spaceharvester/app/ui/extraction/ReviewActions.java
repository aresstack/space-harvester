package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.spaceharvester.application.deadlines.LegalKnowledgeRepository;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;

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

    /** Ob eine Unterlage abgelegt werden kann. */
    default boolean canFile() {
        return false;
    }

    /** Legt eine Unterlage zu diesem Eintrag ab (Auswahl aus der E-Akte oder einer Datei). */
    default void file(DocumentRef document, WhatIsMissing.Entry entry) {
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
