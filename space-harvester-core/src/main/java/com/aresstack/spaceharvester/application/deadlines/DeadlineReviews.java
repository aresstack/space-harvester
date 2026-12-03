package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.observe.Listeners;
import com.aresstack.spaceharvester.application.observe.Subscription;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Die Fristprüfung hinter der Dokumentanalyse (ADR 0035, Nachtrag Paket 4a): berechnet das Prüfergebnis mit der Liste
 * „Was fehlt“ ({@link DeadlineReviewer}) am Ende jeder Analyse im selben Auftrag, nimmt Benutzerangaben und den
 * Abschluss entgegen und prüft danach sofort neu (das ist der Klick, kein Hintergrund). Ablage über den Port
 * {@link DeadlineReviewStore}; Änderungen gehen per Beobachter hinaus (ADR 0027), kein Polling.
 *
 * <p>Kein Aufruf auf dem Swing-Thread: Zustand und Suche des Rechtswissens blockieren.
 */
public final class DeadlineReviews {

    static final String NOT_COMPLETE = "Geht erst, wenn nichts mehr fehlt (noch %d offen).";
    static final String NO_MATTER = "Kein solcher Sachverhalt im Dokument";
    static final String NOT_ANALYZED = "Das Dokument ist noch nicht fertig analysiert";
    /** So viele Treffer aus den Rechtsquellen je Sachverhalt werden Kandidaten. */
    static final int LEGAL_HITS = 5;

    private final DeadlineReviewer reviewer;
    private final DeadlineReviewStore store;
    private final Function<DocumentRef, DocumentAnalysis> analyses;
    private final LegalKnowledgeRepository knowledge;
    private final Supplier<String> knowledgeGeneration;
    private final LegalSourceProfiles profiles;
    private final Clock clock;
    private final Listeners<Consumer<DocumentRef>> listeners = new Listeners<>("Fristprüfungen");
    private volatile Function<String, String> sourceNames = origin -> "";

    /**
     * @param reviewer            die eine Stelle, an der die Liste entsteht
     * @param store               Ablage für Angaben, Abschlüsse und Ergebnisse
     * @param analyses            das vorliegende Analyseergebnis je Dokumentstand
     * @param knowledge           die Rechtsquellen (Paket 4b1): Zustand und Suche je Sachverhalt; ohne markierte
     *                            Quellen {@link LegalKnowledgeRepository#NONE}
     * @param knowledgeGeneration Stand des Rechtswissens; ein Abschluss gilt nur für ihn
     * @param clock               Zeitpunkt eines Abschlusses oder einer Angabe
     */
    public DeadlineReviews(DeadlineReviewer reviewer, DeadlineReviewStore store,
                           Function<DocumentRef, DocumentAnalysis> analyses,
                           LegalKnowledgeRepository knowledge, Supplier<String> knowledgeGeneration,
                           Clock clock) {
        this(reviewer, store, analyses, knowledge, knowledgeGeneration, new InMemoryLegalSourceProfiles(), clock);
    }

    /** @param profiles die bestätigten Steckbriefe der Rechtsquellen (Paket 4b2) */
    public DeadlineReviews(DeadlineReviewer reviewer, DeadlineReviewStore store,
                           Function<DocumentRef, DocumentAnalysis> analyses,
                           LegalKnowledgeRepository knowledge, Supplier<String> knowledgeGeneration,
                           LegalSourceProfiles profiles, Clock clock) {
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.reviewer = Objects.requireNonNull(reviewer, "reviewer");
        this.store = Objects.requireNonNull(store, "store");
        this.analyses = Objects.requireNonNull(analyses, "analyses");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.knowledgeGeneration = Objects.requireNonNull(knowledgeGeneration, "knowledgeGeneration");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Nennt den Namen einer Ablage zur Anzeige ({@link DocumentRef#origin()} → etwa „E-Akte“, leer wenn unbekannt).
     * Der Satz zur fehlenden KI-Freigabe nennt ihn, denn freigegeben wird die ganze Ablage; {@code null} trennt.
     */
    public void sourceNames(Function<String, String> names) {
        this.sourceNames = names == null ? origin -> "" : names;
    }

    /**
     * Prüft ein Analyseergebnis, legt das Prüfergebnis ab und meldet es. Ein nicht abgeschlossenes Ergebnis ergibt
     * ein leeres Prüfergebnis. Blockiert kurz.
     */
    public DeadlineReview refresh(DocumentAnalysis analysis) {
        Objects.requireNonNull(analysis, "analysis");
        DocumentRef document = analysis.document();
        LegalKnowledgeRepository.State state = knowledge.state();
        DeadlineReview review = reviewer.review(analysis, store.inputs(document.origin(), document.id()),
                matterKey -> store.closure(document.origin(), document.id(), matterKey),
                state == null ? LegalKnowledgeRepository.State.NOT_CONFIGURED : state, generation(),
                query -> knowledge.find(query, LEGAL_HITS),
                hit -> profiles.profile(hit.sourceId(), hit.documentId()).filter(p -> p.describes(hit)),
                sourceNames.apply(document.origin()));
        // Nur Änderungen melden: Ein Beobachter, der nach der Meldung liest, löst sonst die nächste Meldung aus.
        boolean changed = !store.review(document).filter(review::equals).isPresent();
        store.save(review);
        if (changed) {
            listeners.deliver(document, listener -> listener.accept(document));
        }
        return review;
    }

    /**
     * Das Prüfergebnis zum Dokumentstand, beim Öffnen frisch geprüft (Rechtsquellen oder Katalog können sich
     * geändert haben); ohne fertige Analyse leer, nie ein früheres Ergebnis (es passte nicht mehr zu Analyse und
     * Angaben).
     */
    public DeadlineReview review(DocumentRef document) {
        Objects.requireNonNull(document, "document");
        DocumentAnalysis analysis = analyses.apply(document);
        if (analysis == null || analysis.state() != AnalysisState.COMPLETED) {
            return DeadlineReview.none(document);
        }
        return refresh(analysis);
    }

    /**
     * Nimmt eine Angabe des Benutzers zu diesem Dokumentstand an (auch: eine „zu bestätigen“ stehende bestätigen) und
     * prüft sofort neu.
     *
     * @throws IllegalArgumentException bei ungültigem Wert
     */
    public DeadlineReview enter(DocumentRef document, String matterKey, UserInput.Field field, String value,
                                String user) {
        store.save(UserInput.of(document, matterKey, field, value, user, clock.instant()));
        return review(document);
    }

    /** Nimmt eine Angabe zurück und prüft sofort neu. */
    public DeadlineReview remove(DocumentRef document, String matterKey, UserInput.Field field) {
        store.remove(new UserInput.Key(document.origin(), document.id(), matterKey, field));
        return review(document);
    }

    /**
     * Abschluss der Ausnahmenprüfung durch ausdrückliche Bestätigung des Benutzers (ADR 0035, O2): geht nur, wenn für
     * das Dokument und den Sachverhalt nichts mehr fehlt. Gilt nur für diesen Dokumentstand, Katalog und Wissensstand.
     *
     * @throws IllegalStateException wenn noch etwas fehlt oder das Dokument nicht fertig analysiert ist
     */
    public DeadlineReview close(DocumentRef document, String matterKey, String user) {
        DeadlineReview review = review(document);
        DocumentAnalysis analysis = analyses.apply(document);
        if (analysis == null || analysis.state() != AnalysisState.COMPLETED) {
            throw new IllegalStateException(NOT_ANALYZED);
        }
        DeadlineReview.Matter matter = review.matter(matterKey)
                .orElseThrow(() -> new IllegalArgumentException(NO_MATTER));
        int open = review.missing().open().size() + matter.missing().open().size();
        if (open > 0) {
            throw new IllegalStateException(NOT_COMPLETE.formatted(open));
        }
        store.save(new ExceptionCheckClosure(user, clock.instant(), reviewer.catalogVersion(), generation(), document,
                matterKey));
        return refresh(analysis);
    }

    /**
     * Der Vorschlag für den Steckbrief eines Dokuments aus seiner Extraktion (Paket 4b2); ohne fertige Analyse leer.
     */
    public LegalSourceProfile.Facts draftProfile(DocumentRef document) {
        DocumentAnalysis analysis = analyses.apply(document);
        return analysis == null || analysis.state() != AnalysisState.COMPLETED ? LegalSourceProfile.Facts.EMPTY
                : LegalSourceProfile.draft(analysis);
    }

    /** Der bestätigte Steckbrief einer Seite in einer Rechtsquelle, sonst leer. */
    public Optional<LegalSourceProfile> profile(String sourceId, String pageId) {
        return profiles.profile(sourceId, pageId);
    }

    /**
     * Legt einen vom Benutzer bestätigten Steckbrief ab. Neu geprüft wird beim nächsten Öffnen oder Klick, nie still im
     * Hintergrund (UX 6).
     */
    public void confirmProfile(LegalSourceProfile profile) {
        profiles.save(profile);
    }

    /** Nimmt den Abschluss zurück (nach Rückfrage in der Oberfläche) und prüft sofort neu. */
    public DeadlineReview reopen(DocumentRef document, String matterKey) {
        store.removeClosure(document.origin(), document.id(), matterKey);
        return review(document);
    }

    /** Meldet jede Änderung eines Prüfergebnisses, auf einem beliebigen Thread. */
    public Subscription observe(Consumer<DocumentRef> changed) {
        return listeners.add(changed);
    }

    private String generation() {
        String generation = knowledgeGeneration.get();
        return generation == null ? "" : generation;
    }
}
