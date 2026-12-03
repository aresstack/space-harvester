package com.aresstack.spaceharvester.application.passages;

import com.aresstack.spaceharvester.application.assets.DocumentKey;
import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentOutput;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentProcessor;
import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingPayload;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingProcessor;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Prozessor {@value #ID}: die Dokumentnavigation einer Seite (#181, ADR 0020) wie
 * {@code BuildDocumentNavigationUseCase} im Enterprise AI Client, Überschriften plus Themenabschnitte. Eingabe sind
 * die gespeicherten Embeddings je Absatz des Prozessors {@code embedding} ({@link EmbeddingProcessor#withPassages}) für
 * genau diesen Text, wie im Client die indexierten Passagen dieser Fassung; eingebettet wird hier nichts.
 *
 * <p>Ohne Modell, ohne Satzmodell, ohne Freigabe der Quelle, solange die Embeddings je Absatz für diesen Text fehlen
 * oder wenn sie gescheitert sind, bleiben die Überschriften (FA-01) mit Grund, wie die Rückfälle von
 * {@code BuildDocumentNavigationUseCase}. Fehlende Embeddings tragen eine Version, die sofort veraltet: Die nächste
 * Anreicherung oder der nächste Abruf versucht es wieder, ohne dass etwas an den KI-Dienst geht. Die übrigen Rückfälle,
 * auch gescheiterte Embeddings, gelten wie diese, bis Text, Modell oder Verfahren wechseln; eine später freigegebene Quelle reiht das
 * Freigabe-Ereignis der Konfiguration neu ein. Der Titel der Seite geht wie im Client in die Anweisung an das Chat-Modell ein.
 */
public final class NavigationProcessor implements EnrichmentProcessor {

    /** Kennung des Prozessors. */
    public static final String ID = "navigation";
    /** Version des Ergebnisformats. */
    static final String FORMAT = "1";

    private final DocumentNavigationBuilder builder;
    private final EmbeddingProcessor embedding;
    private final Function<PageKey, List<Enrichment>> stored;
    private final Function<DocumentKey, List<Enrichment>> documents;
    private final NavigationLabelModel labels;

    /**
     * @param embedding der Prozessor {@code embedding} oder {@code null} ohne Modell
     * @param stored    die gespeicherten Anreicherungen einer Seite, z. B. {@code EnrichmentStore::find}
     */
    public NavigationProcessor(DocumentNavigationBuilder builder, EmbeddingProcessor embedding,
                               Function<PageKey, List<Enrichment>> stored) {
        this(builder, embedding, stored, null);
    }

    /**
     * @param labels benennt Themenabschnitte über das Chat-Modell ({@code ChatSectionLabeler} im Client) oder
     *               {@code null}: Bezeichnungen aus der Analyse
     */
    public NavigationProcessor(DocumentNavigationBuilder builder, EmbeddingProcessor embedding,
                               Function<PageKey, List<Enrichment>> stored, NavigationLabelModel labels) {
        this(builder, embedding, stored, null, labels);
    }

    /**
     * @param documents die gespeicherten Anreicherungen eines Anhangs oder einer enthaltenen Datei, z. B.
     *                  {@code EnrichmentStore::find}, oder {@code null}: dann nur Seiten (ADR 0026, AP9a)
     */
    public NavigationProcessor(DocumentNavigationBuilder builder, EmbeddingProcessor embedding,
                               Function<PageKey, List<Enrichment>> stored,
                               Function<DocumentKey, List<Enrichment>> documents, NavigationLabelModel labels) {
        this.builder = Objects.requireNonNull(builder, "builder");
        this.embedding = embedding;
        this.stored = Objects.requireNonNull(stored, "stored");
        this.documents = documents;
        this.labels = labels;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String version() {
        return FORMAT + "+" + builder.fingerprint() + "+"
                + (embedding == null || !embedding.available() ? "no-model" : "embedding=" + embedding.version())
                // Ein anderes Chat-Modell benennt anders: die Navigation wird neu berechnet.
                + (labels != null && labels.available() ? "+labels=" + labels.version() : "");
    }

    /**
     * Mit Modell im Hintergrund wie {@code embedding}: Die Warteschlange rechnet eine Berechnung nach der anderen, die
     * Navigation einer Seite also nach ihren Embeddings.
     */
    @Override
    public boolean background() {
        return embedding != null && embedding.available() && embedding.background();
    }

    /**
     * Nur Seiten, für die es Embeddings je Absatz geben kann, warten im Hintergrund auf sie; alle anderen bekommen ihre
     * Überschriften sofort und belegen keinen Platz in der Warteschlange.
     */
    @Override
    public boolean background(PageKey key) {
        return background() && embedding.covers(key) && embedding.passages() && embedding.sentenceModel();
    }

    @Override
    public EnrichmentOutput process(PageText text) {
        throw new UnsupportedOperationException("Navigation braucht die Seite");
    }

    @Override
    public EnrichmentOutput process(PageSnapshot snapshot, PageText text) {
        return process(snapshot.key(), snapshot.metadata().title(), text);
    }

    @Override
    public EnrichmentOutput process(PageKey key, PageText text) {
        return process(key, null, text, stored.apply(key));
    }

    /**
     * Wie bei {@code passages}: Überschriften ohne Freigabe gelten nicht mehr, sobald die Quelle freigegeben ist, und
     * Themenabschnitte mit Modell nicht mehr, sobald die Seite ihre Freigabe verlor (ADR 0028).
     *
     * <p>Liest das Ergebnis nur, wenn die Freigabe zählt: bei einem Dokument mit verfügbarem Embedding-Modell.
     */
    @Override
    public boolean outdated(com.aresstack.spaceharvester.application.enrichment.EnrichmentStore.State stored,
                            java.util.function.Supplier<Enrichment> result) {
        return !stored.document().isPage() && embedding != null && embedding.available()
                && PassageProcessor.notApproved(result.get()) == embedding.covers(stored.key());
    }

    /** Auch Anhänge und enthaltene Dateien, wenn ihre gespeicherten Anreicherungen erreichbar sind. */
    @Override
    public boolean documents() {
        return documents != null;
    }

    /**
     * Ein Abschnitt eines Dokuments aus den Embeddings je Absatz desselben Abschnitts (gleicher Lesetext); ohne Titel,
     * denn der Anzeigename des Dokuments geht nie an das Chat-Modell.
     */
    @Override
    public EnrichmentOutput process(DocumentKey document, PageText text) {
        return process(document.page(), null, text, documents.apply(document));
    }

    private EnrichmentOutput process(PageKey key, String title, PageText text) {
        return process(key, title, text, stored.apply(key));
    }

    private EnrichmentOutput process(PageKey key, String title, PageText text, List<Enrichment> candidates) {
        String version = version();
        if (embedding == null || !embedding.available()) {
            return headings(text, NavigationPayload.REASON_NO_MODEL, version);
        }
        if (!embedding.covers(key)) {
            // Wie bei passages: gilt, bis Text, Modell oder Verfahren wechseln.
            return headings(text, NavigationPayload.REASON_NOT_APPROVED, version);
        }
        if (!embedding.passages()) {
            // Embeddings ohne Absätze: Es kommen keine, auf die sich das Warten lohnte.
            return headings(text, NavigationPayload.REASON_NOT_EMBEDDED, version);
        }
        if (!embedding.sentenceModel()) {
            // Wie im Client kein Clustern über Absätze aus dem Regel-Splitter; ein Satzmodell ändert die Version.
            return headings(text, NavigationPayload.REASON_NO_SENTENCE_MODEL, version);
        }
        Enrichment current = candidates.stream()
                .filter(e -> e.processorId().equals(embedding.id())
                        && e.freshness(text.inputSha256(), embedding.version()) == Enrichment.Freshness.CURRENT)
                .findFirst().orElse(null);
        if (current != null && current.status() == Enrichment.Status.FAILED) {
            // Ein gescheitertes Embedding bleibt bis zum Wechsel von Text oder Modell; sonst rechnete jeder Abruf neu.
            return headings(text, NavigationPayload.REASON_INDEXING_FAILED, version);
        }
        Enrichment vectors = current != null && current.status() == Enrichment.Status.OK ? current : null;
        if (vectors == null) {
            return headings(text, NavigationPayload.REASON_NOT_EMBEDDED, version + "+pending");
        }
        List<DocumentNavigationBuilder.Passage> passages = new ArrayList<>();
        for (EmbeddingPayload.Chunk chunk : EmbeddingPayload.parse(vectors.payloadJson()).chunks()) {
            passages.add(new DocumentNavigationBuilder.Passage(chunk.charStart(), chunk.charEnd(), chunk.vector()));
        }
        boolean[] incomplete = {false};
        // Benennen darf das Modell, was seine Quelle oder die Liste freigegebener Seiten freigibt (ADR 0028).
        boolean mayLabel = labels != null && (labels.mayLabel(key.sourceId()) || embedding.pageReleased(key));
        SectionLabeler labeler = !mayLabel || !labels.available() ? null
                : (named, texts) -> {
                    try {
                        NavigationLabelModel.Labels result = labels.labels(named, texts);
                        incomplete[0] = !result.complete();
                        return result.labels();
                    } catch (RuntimeException e) {
                        // Nie Text oder Antwort weitergeben: die Bezeichnungen der Analyse bleiben.
                        incomplete[0] = true;
                        throw e;
                    }
                };
        DocumentNavigationBuilder.Navigation navigation = builder.build(title, text, passages, labeler);
        if (incomplete[0]) {
            // Chat-Modell nicht erreichbar: Bezeichnungen der Analyse mit Grund, beim nächsten Lauf erneut.
            return new EnrichmentOutput(NavigationPayload.write(new DocumentNavigationBuilder.Navigation(
                    navigation.analysis(), NavigationPayload.REASON_MODEL_UNAVAILABLE, navigation.chapters())),
                    List.of(), version + "+pending");
        }
        return new EnrichmentOutput(NavigationPayload.write(navigation), List.of(), version);
    }

    private EnrichmentOutput headings(PageText text, String reason, String version) {
        return new EnrichmentOutput(NavigationPayload.write(builder.headingsOnly(text, reason)), List.of(), version);
    }
}
