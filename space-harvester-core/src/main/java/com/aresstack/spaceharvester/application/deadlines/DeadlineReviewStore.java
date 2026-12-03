package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;

import java.util.List;
import java.util.Optional;

/**
 * Speicher der Fristprüfung (Urteil Paket 4a, ADR 0035 §6): Benutzerangaben, Abschlüsse und das fertige Prüfergebnis.
 * Port im Core; 4a liefert die Ablage im Arbeitsspeicher ({@link InMemoryDeadlineReviewStore}), 4c die dauerhafte
 * dahinter. Angaben und Abschlüsse hängen am Dokument ohne Fassung, damit eine neue Fassung sie als „zu bestätigen“
 * bzw. „veraltet“ zeigen kann statt sie zu verlieren. Thread-sicher.
 */
public interface DeadlineReviewStore {

    /** Alle Angaben zu einem Dokument, jeder Fassung. */
    List<UserInput> inputs(String origin, String documentId);

    /** Legt die Angabe ab; eine gleichen Schlüssels wird ersetzt. */
    void save(UserInput input);

    /** Entfernt die Angabe, falls vorhanden. */
    void remove(UserInput.Key key);

    /** Der Abschluss der Ausnahmenprüfung zu einem Sachverhalt, gleich zu welcher Fassung. */
    Optional<ExceptionCheckClosure> closure(String origin, String documentId, String matterKey);

    /** Legt den Abschluss ab ({@link ExceptionCheckClosure#matterId()} ist die stabile Kennung); ersetzt den alten. */
    void save(ExceptionCheckClosure closure);

    /** Nimmt den Abschluss zurück. */
    void removeClosure(String origin, String documentId, String matterKey);

    /** Das zuletzt berechnete Prüfergebnis zu genau diesem Dokumentstand. */
    Optional<DeadlineReview> review(DocumentRef document);

    /** Legt das Prüfergebnis ab; ältere Fassungen desselben Dokuments fallen weg. */
    void save(DeadlineReview review);
}
