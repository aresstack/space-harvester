package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionEvidence;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Das Prüfergebnis zu einem Dokumentstand (ADR 0035, Nachtrag Paket 4a): Einordnung, was für das ganze Dokument fehlt,
 * und je Sachverhalt das {@link DeadlineAssessment} mit der Liste „Was fehlt“. Getrennt vom Analyseergebnis; erzeugt
 * nur von {@link DeadlineReviewer}.
 *
 * @param document            Dokument samt Version
 * @param classification      Einordnung (Einzelfall oder Rechtsquelle)
 * @param missing             was für das ganze Dokument fehlt (KI nicht gelaufen, Rechtsquellen leer …)
 * @param matters             je Sachverhalt das Ergebnis; leer bei einer Rechtsquelle oder ohne Analyse
 * @param catalogVersion      Version des Regelkatalogs
 * @param knowledgeGeneration Stand des Rechtswissens
 */
public record DeadlineReview(DocumentRef document, Classification classification, WhatIsMissing missing,
                             List<Matter> matters, String catalogVersion, String knowledgeGeneration) {

    public DeadlineReview {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(classification, "classification");
        missing = missing == null ? WhatIsMissing.NOTHING : missing;
        matters = List.copyOf(matters);
        catalogVersion = catalogVersion == null ? "" : catalogVersion;
        knowledgeGeneration = knowledgeGeneration == null ? "" : knowledgeGeneration;
    }

    /** Ohne Analyse: nichts zu prüfen. */
    public static DeadlineReview none(DocumentRef document) {
        return new DeadlineReview(document, new Classification(UserInput.SINGLE_CASE, false, ""),
                WhatIsMissing.NOTHING, List.of(), "", "");
    }

    /** Wie viele Einträge insgesamt offen sind (Dokument und alle Sachverhalte). */
    public int openCount() {
        return missing.open().size() + matters.stream().mapToInt(m -> m.missing().open().size()).sum();
    }

    /** Der Sachverhalt mit dieser stabilen Kennung. */
    public Optional<Matter> matter(String matterKey) {
        return matters.stream().filter(m -> m.matterKey().equals(matterKey)).findFirst();
    }

    /**
     * Einordnung des Dokuments.
     *
     * @param value    {@link UserInput#SINGLE_CASE} oder {@link UserInput#LEGAL_SOURCE}
     * @param fromUser ob der Benutzer sie gewählt hat; sonst die Einschätzung der App
     * @param reason   Grund der Einschätzung, für den Tooltip
     */
    public record Classification(String value, boolean fromUser, String reason) {

        public Classification {
            Objects.requireNonNull(value, "value");
            reason = reason == null ? "" : reason;
        }

        public boolean legalSource() {
            return UserInput.LEGAL_SOURCE.equals(value);
        }
    }

    /**
     * Ergebnis je Sachverhalt.
     *
     * @param matterKey    stabile Kennung ({@link MatterKeys})
     * @param matterId     Kennung der Zerlegung, mit der die Abschnitte der Analyse zusammengehören
     * @param heading      Anzeigename, etwa „Konto 1“
     * @param assessment   das Prüfergebnis; leer, wenn keine Grundregel bestimmbar ist
     * @param candidates   alle Ausnahmen, belegte und offene (D3)
     * @param missing      die Liste „Was fehlt“
     * @param closure      der gespeicherte Abschluss der Ausnahmenprüfung, auch wenn er veraltet ist
     * @param closureStale ob der Abschluss zu einem anderen Dokumentstand, Katalog oder Wissensstand gehört
     */
    public record Matter(String matterKey, String matterId, String heading, Optional<DeadlineAssessment> assessment,
                         List<ExceptionEvidence> candidates, WhatIsMissing missing,
                         Optional<ExceptionCheckClosure> closure, boolean closureStale) {

        public Matter {
            Objects.requireNonNull(matterKey, "matterKey");
            matterId = matterId == null ? "" : matterId;
            heading = heading == null ? "" : heading;
            assessment = assessment == null ? Optional.empty() : assessment;
            candidates = List.copyOf(candidates);
            missing = missing == null ? WhatIsMissing.NOTHING : missing;
            closure = closure == null ? Optional.empty() : closure;
        }

        /** Ob ein gültiger Abschluss vorliegt. */
        public boolean closed() {
            return closure.isPresent() && !closureStale;
        }
    }
}
