package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.spaceharvester.application.deadlines.DeadlineReview;
import com.aresstack.spaceharvester.application.deadlines.DeadlineReviews;
import com.aresstack.spaceharvester.application.deadlines.UserInput;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.observe.Subscription;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Der Zugang der Extraktionsansicht zur Fristprüfung des Core (ADR 0035, Paket 4d): liest das Prüfergebnis mit der Liste
 * „Was fehlt“ und gibt Angaben und den Abschluss des Benutzers weiter. Die Ansicht hat keine Fachlogik; alles entsteht
 * in {@link DeadlineReviews}. Jeder Aufruf kann blockieren: nie auf dem EDT.
 */
public interface ReviewAccess {

    /** Keine Fristprüfung angeschlossen: kein Prüfpfad, nur die Faktentabelle. */
    ReviewAccess NONE = new ReviewAccess() {
        @Override
        public boolean connected() {
            return false;
        }

        @Override
        public DeadlineReview review(DocumentRef document) {
            return DeadlineReview.none(document);
        }

        @Override
        public DeadlineReview enter(DocumentRef document, String matterKey, UserInput.Field field, String value) {
            throw new IllegalStateException("Keine Fristprüfung angeschlossen");
        }

        @Override
        public DeadlineReview close(DocumentRef document, String matterKey) {
            throw new IllegalStateException("Keine Fristprüfung angeschlossen");
        }

        @Override
        public DeadlineReview remove(DocumentRef document, String matterKey, UserInput.Field field) {
            throw new IllegalStateException("Keine Fristprüfung angeschlossen");
        }

        @Override
        public DeadlineReview reopen(DocumentRef document, String matterKey) {
            throw new IllegalStateException("Keine Fristprüfung angeschlossen");
        }

        @Override
        public Subscription observe(Consumer<DocumentRef> changed) {
            return Subscription.NONE;
        }
    };

    /** Ob eine Fristprüfung angeschlossen ist. */
    default boolean connected() {
        return true;
    }

    /** Das Prüfergebnis zum Dokumentstand, beim Öffnen frisch geprüft. */
    DeadlineReview review(DocumentRef document);

    /** Nimmt eine Angabe an und prüft sofort neu. */
    DeadlineReview enter(DocumentRef document, String matterKey, UserInput.Field field, String value);

    /** Nimmt eine Angabe zurück, damit der Benutzer sie neu eingeben kann, und prüft sofort neu. */
    default DeadlineReview remove(DocumentRef document, String matterKey, UserInput.Field field) {
        throw new UnsupportedOperationException("Angaben zurücknehmen geht hier nicht");
    }

    /** Schließt die Ausnahmenprüfung eines Sachverhalts ab (ausdrückliche Bestätigung) und prüft sofort neu. */
    DeadlineReview close(DocumentRef document, String matterKey);

    /** Nimmt den Abschluss zurück und prüft sofort neu. */
    DeadlineReview reopen(DocumentRef document, String matterKey);

    /** Meldet jede Änderung eines Prüfergebnisses, auf einem beliebigen Thread. */
    Subscription observe(Consumer<DocumentRef> changed);

    /**
     * Der Zugang zur Fristprüfung des Core.
     *
     * @param reviews die Fristprüfung
     * @param user    wer Angaben macht und abschließt (Anmeldename)
     */
    static ReviewAccess of(DeadlineReviews reviews, Supplier<String> user) {
        Objects.requireNonNull(reviews, "reviews");
        Objects.requireNonNull(user, "user");
        return new ReviewAccess() {
            @Override
            public DeadlineReview review(DocumentRef document) {
                return reviews.review(document);
            }

            @Override
            public DeadlineReview enter(DocumentRef document, String matterKey, UserInput.Field field, String value) {
                return reviews.enter(document, matterKey, field, value, user.get());
            }

            @Override
            public DeadlineReview remove(DocumentRef document, String matterKey, UserInput.Field field) {
                return reviews.remove(document, matterKey, field);
            }

            @Override
            public DeadlineReview close(DocumentRef document, String matterKey) {
                return reviews.close(document, matterKey, user.get());
            }

            @Override
            public DeadlineReview reopen(DocumentRef document, String matterKey) {
                return reviews.reopen(document, matterKey);
            }

            @Override
            public Subscription observe(Consumer<DocumentRef> changed) {
                return reviews.observe(changed);
            }
        };
    }
}
