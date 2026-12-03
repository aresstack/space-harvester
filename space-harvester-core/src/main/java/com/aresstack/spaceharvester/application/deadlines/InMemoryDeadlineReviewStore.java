package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** {@link DeadlineReviewStore} im Arbeitsspeicher; nach einem Neustart ist alles weg (dauerhaft: Paket 4c). */
public final class InMemoryDeadlineReviewStore implements DeadlineReviewStore {

    private final Map<UserInput.Key, UserInput> inputs = new LinkedHashMap<>();
    private final Map<List<String>, ExceptionCheckClosure> closures = new HashMap<>();
    private final Map<List<String>, DeadlineReview> reviews = new HashMap<>();

    @Override
    public synchronized List<UserInput> inputs(String origin, String documentId) {
        List<UserInput> found = new ArrayList<>();
        for (UserInput input : inputs.values()) {
            if (input.origin().equals(origin) && input.documentId().equals(documentId)) {
                found.add(input);
            }
        }
        return List.copyOf(found);
    }

    @Override
    public synchronized void save(UserInput input) {
        Objects.requireNonNull(input, "input");
        inputs.remove(input.key());
        inputs.put(input.key(), input);
    }

    @Override
    public synchronized void remove(UserInput.Key key) {
        inputs.remove(key);
    }

    @Override
    public synchronized Optional<ExceptionCheckClosure> closure(String origin, String documentId, String matterKey) {
        return Optional.ofNullable(closures.get(List.of(origin, documentId, matterKey)));
    }

    @Override
    public synchronized void save(ExceptionCheckClosure closure) {
        Objects.requireNonNull(closure, "closure");
        closures.put(List.of(closure.document().origin(), closure.document().id(), closure.matterId()), closure);
    }

    @Override
    public synchronized void removeClosure(String origin, String documentId, String matterKey) {
        closures.remove(List.of(origin, documentId, matterKey));
    }

    @Override
    public synchronized Optional<DeadlineReview> review(DocumentRef document) {
        DeadlineReview review = reviews.get(List.of(document.origin(), document.id()));
        return review != null && review.document().equals(document) ? Optional.of(review) : Optional.empty();
    }

    @Override
    public synchronized void save(DeadlineReview review) {
        Objects.requireNonNull(review, "review");
        reviews.put(List.of(review.document().origin(), review.document().id()), review);
    }
}
