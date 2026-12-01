package com.aresstack.spaceharvester.application.enrichment;

import com.aresstack.spaceharvester.application.query.PageCacheFill;
import com.aresstack.spaceharvester.application.query.PageTextIndexing;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import java.util.Objects;

/**
 * Legt eine nachgeladene Seite ab und berechnet danach ihre Anreicherungen ohne Netz, samt Volltextindex (#180).
 * KI-Anreicherungen (Embedding, Bildbeschreibung …) startet das Ablegen nie: Suche und Abruf legen Seiten nur in den
 * Cache, KI-Arbeit gibt es nur auf Klick (Angelo 01.12.2026). Scheitert die Anreicherung, bleibt die Seite trotzdem
 * abgelegt.
 */
public final class EnrichingCacheFill implements PageCacheFill {

    private static final System.Logger LOG = System.getLogger(EnrichingCacheFill.class.getName());

    private final PageCacheFill store;
    private final Enrichments enrichments;
    private final PageTextIndexing texts;
    private final java.util.function.Consumer<PageSnapshot> indexed;

    public EnrichingCacheFill(PageCacheFill store, Enrichments enrichments) {
        this(store, enrichments, null);
    }

    /** @param texts Volltextindex oder {@code null} */
    public EnrichingCacheFill(PageCacheFill store, Enrichments enrichments, PageTextIndexing texts) {
        this(store, enrichments, texts, snapshot -> { });
    }

    public EnrichingCacheFill(PageCacheFill store, Enrichments enrichments, PageTextIndexing texts,
                              java.util.function.Consumer<PageSnapshot> indexed) {
        this.indexed = Objects.requireNonNull(indexed, "indexed");
        this.store = Objects.requireNonNull(store, "store");
        this.enrichments = Objects.requireNonNull(enrichments, "enrichments");
        this.texts = texts;
    }

    @Override
    public String state(PageKey key) {
        return store.state(key);
    }

    @Override
    public boolean store(PageSnapshot snapshot, String expectedState) {
        return store.store(snapshot, expectedState) && enrich(snapshot);
    }

    @Override
    public boolean storeWaiting(PageSnapshot snapshot, String expectedState) {
        return store.storeWaiting(snapshot, expectedState) && enrich(snapshot);
    }

    /** Volltextindex und Anreicherungen ohne Netz der eben abgelegten Seite; meldet immer {@code true}. */
    private boolean enrich(PageSnapshot snapshot) {
        if (texts != null && texts.index(snapshot)) {
            texts.flush();
        }
        try {
            enrichments.refreshLocal(snapshot);
            enrichments.flush();
            indexed.accept(snapshot);
        } catch (RuntimeException e) {
            // Anreicherungen sind neu berechenbar; der nächste Abgleich holt sie nach.
            LOG.log(System.Logger.Level.WARNING, "Anreicherung der nachgeladenen Seite scheiterte ({0})",
                    e.getClass().getName());
        }
        return true;
    }
}
