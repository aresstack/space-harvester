package com.aresstack.spaceharvester.application.query;

import com.aresstack.spaceharvester.application.access.AccessContext;
import com.aresstack.spaceharvester.application.acquisition.AcquisitionScheduler;
import com.aresstack.spaceharvester.application.observe.Coalescer;
import com.aresstack.spaceharvester.application.observe.Listeners;
import com.aresstack.spaceharvester.application.observe.Subscription;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.sources.PageMetadata;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Lädt die gefundenen Seiten einer Schlagwortsuche in den Cache (ADR 0013, wie {@code KnowledgePrefetchService} im
 * Enterprise AI Client): jede sichtbare Seite eines Stapels, deren Version nicht im Cache liegt, geht als Anfrage des
 * Vordergrunds an den {@link AcquisitionScheduler} und von dort an den Beschaffungs-Use-Case ({@link PageQueries#page},
 * mit den Rechten des Aufrufers); der legt sie ab, und Volltextindex und Anreicherungen folgen von selbst. Welche
 * Seiten das sind, wählt die Suche mit ihrer {@link CandidateSelectionStrategy} aus. Lädt der Hintergrund dieselbe
 * Seite gerade oder wartet sie dort, wird sie hochgestuft und nicht doppelt geladen (ADR 0016).
 *
 * <p>Technische Aufrufer (Desktop-App, Dienstkonto) warten höchstens {@code technicalWait}, Standard so lange wie
 * delegierte; mit {@link Duration#ZERO} kehrt die Suche sofort zurück, die Seiten laden im Hintergrund weiter, und
 * {@link #progress} zählt mit ({@link KeywordSearch.Progress}). Delegierte Benutzer laden nur während ihres Aufrufs:
 * ihre Anmeldung soll die Anfrage nicht überdauern, darum warten sie höchstens {@code wait}, und ihre noch wartenden
 * Abrufe entfallen danach; ein schon laufender Abruf endet regulär.
 */
public final class SearchHitPrefetch implements KeywordSearch.Prefetch, AutoCloseable {

    private static final System.Logger LOG = System.getLogger(SearchHitPrefetch.class.getName());

    /** So lange wartet die Suche höchstens auf die Seiten eines Stapels. */
    public static final Duration DEFAULT_WAIT = Duration.ofSeconds(5);

    private final Function<PageKey, Optional<PageMetadata>> cachedMetadata;
    private final Function<PageKey, Optional<String>> cachedVersion;
    private final AcquisitionScheduler scheduler;
    private final Duration wait;
    private final Duration technicalWait;
    private final AutoCloseable stop;
    /** Fortschritt der letzten Stapel, ältester zuerst verdrängt. */
    private final Map<String, Batch> batches = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Batch> eldest) {
            return size() > MAX_TRACKED;
        }
    };

    /** So viele Stapel behält {@link #progress}. */
    static final int MAX_TRACKED = 256;

    /** Steht für eine Seite, die der volle Planer nicht annahm: Ihr Abruf begann nie. */
    private static final CompletableFuture<Boolean> NOT_ADMITTED = new CompletableFuture<>();
    /** So viele Seiten merkt sich {@link #carried}: die der behaltenen Stapel. */
    static final int MAX_FETCHES = MAX_TRACKED * KeywordSearch.MAX_LIMIT;
    /** Je Seite die gezählte Fertigmeldung ihrer letzten Anfrage, älteste zuerst verdrängt. */
    private final Map<PageKey, CompletableFuture<Boolean>> fetches = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<PageKey, CompletableFuture<Boolean>> eldest) {
            return size() > MAX_FETCHES;
        }
    };

    /** Empfänger des Fortschritts je Stapel (ADR 0027), gefiltert nach Stapel-ID. */
    private final Listeners<Consumer<KeywordSearch.Progress>> listeners = new Listeners<>("Suchfortschritt");
    private final Coalescer<String, Object> notifier = new Coalescer<>("search-progress",
            (id, ignored) -> deliver(id));
    /** Hintergrundaufträge für Treffer, die nach der Rückkehr der Suche weiterladen (Fundstelle 13); sonst {@code null}. */
    private volatile com.aresstack.spaceharvester.application.background.SearchHitLoads loads;

    /**
     * @param cachedVersion Version der Seite im Cache, leer, wenn sie dort fehlt
     * @param load          lädt eine Seite mit den Rechten des Aufrufers in den Cache, kehrt danach zurück
     * @param background    begrenzter Hintergrund, etwa {@link #background(int, int)}; {@link #close()} beendet ihn
     */
    public SearchHitPrefetch(Function<PageKey, Optional<String>> cachedVersion,
                             BiConsumer<AccessContext, PageKey> load, ExecutorService background) {
        this(cachedVersion, load, background, DEFAULT_WAIT);
    }

    /** @param wait so lange wartet die Suche höchstens auf die Seiten eines Stapels */
    public SearchHitPrefetch(Function<PageKey, Optional<String>> cachedVersion,
                             BiConsumer<AccessContext, PageKey> load, ExecutorService background, Duration wait) {
        this(cachedVersion, load, background, wait, wait);
    }

    /**
     * @param wait          so lange wartet die Suche delegierter Benutzer höchstens auf die Seiten eines Stapels
     * @param technicalWait so lange wartet die Suche technischer Aufrufer; {@link Duration#ZERO}: gar nicht
     */
    public SearchHitPrefetch(Function<PageKey, Optional<String>> cachedVersion,
                             BiConsumer<AccessContext, PageKey> load, ExecutorService background, Duration wait,
                             Duration technicalWait) {
        this(cachedVersion, key -> Optional.empty(), load, background, wait, technicalWait);
    }

    /**
     * Mit eigenem Planer auf {@code background}: so viele Abrufe zugleich, wie der Hintergrund Threads hat, ohne
     * Hintergrundfüllung; {@link #close()} beendet beide.
     *
     * @param cachedMetadata Kopfdaten der Seite im Cache, leer, wenn sie dort fehlt; damit braucht ein geladener Fund
     *                       keine zweite Rückfrage bei der Quelle
     */
    public SearchHitPrefetch(Function<PageKey, Optional<String>> cachedVersion,
                             Function<PageKey, Optional<PageMetadata>> cachedMetadata,
                             BiConsumer<AccessContext, PageKey> load, ExecutorService background, Duration wait,
                             Duration technicalWait) {
        this(cachedVersion, cachedMetadata, new AcquisitionScheduler(load, limits(background),
                Objects.requireNonNull(background, "background")), wait, technicalWait, true, background);
    }

    /**
     * Über einen gemeinsamen Planer, den auch die Hintergrundfüllung nutzt (ADR 0016); {@link #close()} schließt ihn
     * nicht, das tut sein Eigentümer.
     */
    public SearchHitPrefetch(Function<PageKey, Optional<String>> cachedVersion,
                             Function<PageKey, Optional<PageMetadata>> cachedMetadata, AcquisitionScheduler scheduler,
                             Duration wait, Duration technicalWait) {
        this(cachedVersion, cachedMetadata, scheduler, wait, technicalWait, false, null);
    }

    private SearchHitPrefetch(Function<PageKey, Optional<String>> cachedVersion,
                              Function<PageKey, Optional<PageMetadata>> cachedMetadata, AcquisitionScheduler scheduler,
                              Duration wait, Duration technicalWait, boolean owned, ExecutorService background) {
        this.cachedMetadata = Objects.requireNonNull(cachedMetadata, "cachedMetadata");
        this.cachedVersion = Objects.requireNonNull(cachedVersion, "cachedVersion");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.wait = Objects.requireNonNull(wait, "wait");
        this.technicalWait = Objects.requireNonNull(technicalWait, "technicalWait");
        if (owned) {
            AutoCloseable executor = stopping(background);
            this.stop = () -> {
                try {
                    scheduler.close();
                } finally {
                    executor.close();
                }
            };
        } else {
            this.stop = () -> { };
        }
    }

    private SearchHitPrefetch() {
        this.cachedMetadata = key -> Optional.empty();
        this.cachedVersion = key -> Optional.empty();
        this.scheduler = null;
        this.wait = Duration.ZERO;
        this.technicalWait = Duration.ZERO;
        this.stop = () -> { };
    }

    /** Grenzen für einen eigenen Planer: so viele zugleich, wie {@code background} Threads hat, kein Hintergrund. */
    private static AcquisitionScheduler.Limits limits(ExecutorService background) {
        if (background instanceof ThreadPoolExecutor pool) {
            int parallel = Math.max(1, pool.getMaximumPoolSize());
            return new AcquisitionScheduler.Limits(parallel, 0, parallel,
                    Math.max(1, pool.getQueue().remainingCapacity() + parallel));
        }
        AcquisitionScheduler.Limits defaults = AcquisitionScheduler.Limits.DEFAULT;
        return new AcquisitionScheduler.Limits(defaults.foreground(), 0, defaults.perSource(), defaults.capacity());
    }

    /**
     * Führt Treffer, die nach der Rückkehr der Suche eines technischen Aufrufers weiterladen, als Hintergrundauftrag
     * „Suchtreffer laden“ (Fundstelle 13, Angelo 21.11.2026: nichts läuft unsichtbar). Die Abrufe bleiben dieselben,
     * mit Vorrang des Vordergrunds; der Auftrag zählt sie, Abbrechen dort zieht sie zurück. Die Übergabe kehrt sofort
     * zurück und hält die Suche nie auf.
     */
    public void hitLoads(com.aresstack.spaceharvester.application.background.SearchHitLoads loads) {
        this.loads = loads;
    }

    @Override
    public boolean current(KeywordSearch.Hit hit) {
        if (scheduler == null || hit.version() == null) {
            return false;
        }
        Optional<String> cached = cachedVersion.apply(new PageKey(hit.sourceId(), hit.pageId()));
        return cached.isPresent() && hit.version().equals(cached.get());
    }

    /**
     * Technische Aufrufer: Ihre Abrufe laden über die Rückkehr der Suche hinaus weiter; was daraus wurde, sagt die
     * gezählte Fertigmeldung der letzten Anfrage der Seite. Nicht angenommen (Planer voll) heißt: nie begonnen, also
     * wieder anfragen; unbekannt (verdrängt) zählt als beendet. Delegierte Benutzer: Ihre wartenden Abrufe entfielen
     * nach {@code wait}, der nächste Stapel fragt sie darum wie bisher wieder an.
     */
    @Override
    public Carried carried(AccessContext caller, KeywordSearch.Hit hit) {
        if (scheduler == null) {
            return Carried.LOADED;
        }
        if (caller.credential() != null) {
            return Carried.LOADING;
        }
        CompletableFuture<Boolean> fetch;
        synchronized (fetches) {
            fetch = fetches.get(new PageKey(hit.sourceId(), hit.pageId()));
        }
        if (fetch == null) {
            return Carried.LOADED;
        }
        if (fetch == NOT_ADMITTED || !fetch.isDone()) {
            return Carried.LOADING;
        }
        return fetch.isCompletedExceptionally() || !Boolean.TRUE.equals(fetch.getNow(false)) ? Carried.FAILED
                : Carried.LOADED;
    }

    /** Merkt die gezählte Fertigmeldung der letzten Anfrage einer Seite für {@link #carried}. */
    private void remember(PageKey key, CompletableFuture<Boolean> fetch) {
        synchronized (fetches) {
            fetches.put(key, fetch);
        }
    }

    @Override
    public CandidateSelectionStrategy.Capacity capacity() {
        return scheduler == null ? CandidateSelectionStrategy.Capacity.DEFAULT
                : new CandidateSelectionStrategy.Capacity(scheduler.limits().foreground(),
                        scheduler.foregroundBacklog());
    }

    @Override
    public Fill prefetch(AccessContext caller, List<KeywordSearch.Hit> hits) {
        if (scheduler == null) {
            return Fill.NONE;
        }
        Map<KeywordSearch.Hit, AcquisitionScheduler.Ticket> waiting = new LinkedHashMap<>();
        List<KeywordSearch.Hit> pending = new ArrayList<>();
        Set<PageKey> seen = new HashSet<>();
        for (KeywordSearch.Hit hit : hits) {
            PageKey key = new PageKey(hit.sourceId(), hit.pageId());
            if (!seen.add(key) || current(hit)) {
                continue;
            }
            try {
                // Eine Seite, die schon wartet oder lädt, teilt sich den Abruf; ein Stapel bricht nur seine Anfrage ab.
                waiting.put(hit, scheduler.request(caller, key, AcquisitionScheduler.Priority.FOREGROUND,
                        new AcquisitionScheduler.Mode(false, false,
                                com.aresstack.spaceharvester.application.changelog.ChangeTrigger.SEARCH)));
            } catch (RejectedExecutionException e) {
                pending.add(hit);
                remember(key, NOT_ADMITTED);
            }
        }
        Batch batch = new Batch(UUID.randomUUID().toString(), waiting.size() + pending.size(),
                List.copyOf(waiting.values()), this::changed);
        pending.forEach(hit -> batch.finished(false));
        // Gewartet wird auf die gezählte Fertigmeldung, nicht auf den Abruf: Sonst kehrte die Suche zurück, bevor der
        // Fortschritt den Abruf zählt, und ihr Fill wiche vom abgelegten Fortschritt ab.
        Map<AcquisitionScheduler.Ticket, CompletableFuture<Boolean>> counted = new HashMap<>();
        waiting.values().forEach(ticket -> counted.put(ticket, ticket.done().whenComplete((stored, failure) ->
                batch.finished(failure == null && Boolean.TRUE.equals(stored)))));
        waiting.forEach((hit, ticket) -> remember(new PageKey(hit.sourceId(), hit.pageId()), counted.get(ticket)));
        synchronized (batches) {
            batches.put(batch.id, batch);
        }
        boolean delegated = caller.credential() != null;
        long deadline = System.nanoTime() + (delegated ? wait : technicalWait).toNanos();
        int failed = 0;
        Map<PageKey, AcquisitionScheduler.Ticket> continuing = new LinkedHashMap<>();
        for (Map.Entry<KeywordSearch.Hit, AcquisitionScheduler.Ticket> entry : waiting.entrySet()) {
            AcquisitionScheduler.Ticket ticket = entry.getValue();
            CompletableFuture<Boolean> future = counted.get(ticket);
            try {
                if (!future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                    failed++;
                }
            } catch (TimeoutException e) {
                pending.add(entry.getKey());
                if (delegated) {
                    // Die Anmeldung des Benutzers bleibt in seinem Aufruf; ein laufender Abruf endet regulär.
                    ticket.cancel();
                } else {
                    continuing.put(new PageKey(entry.getKey().sourceId(), entry.getKey().pageId()), ticket);
                }
            } catch (CancellationException e) {
                // Ein delegierter Benutzer hat seinen Abruf beendet; die Seite fehlt noch.
                pending.add(entry.getKey());
            } catch (ExecutionException e) {
                if (e.getCause() instanceof CancellationException) {
                    // Die gezählte Meldung trägt den Abbruch als Ursache; die Seite fehlt noch.
                    pending.add(entry.getKey());
                } else {
                    failed++;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                pending.add(entry.getKey());
            }
        }
        handOver(caller, continuing, batch);
        return new Fill(pending, failed, batch.id, batch.snapshot());
    }

    /**
     * Fundstelle 13: Was nach der Rückkehr weiterlädt, wird ein sichtbarer Hintergrundauftrag. Scheitert das, laden die
     * Abrufe wie bisher weiter; die Suche scheitert daran nie.
     */
    private void handOver(AccessContext caller, Map<PageKey, AcquisitionScheduler.Ticket> continuing, Batch batch) {
        com.aresstack.spaceharvester.application.background.SearchHitLoads visible = loads;
        if (visible == null || continuing.isEmpty()) {
            return;
        }
        try {
            // Kehrt sofort zurück: Die Gruppe legt ein eigener Arbeiter an (Abnahme #1085).
            visible.offer(batch.id, caller, continuing);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.INFO, "Suchtreffer nicht als Auftrag geführt ({0})", e.getClass().getName());
        }
    }

    @Override
    public Optional<PageMetadata> cachedMetadata(PageKey key) {
        try {
            return cachedMetadata.apply(key);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    @Override
    public boolean cancel(String id) {
        Batch batch;
        synchronized (batches) {
            batch = batches.get(id);
        }
        if (batch == null) {
            return false;
        }
        com.aresstack.spaceharvester.application.background.SearchHitLoads visible = loads;
        if (visible != null) {
            // Erst der Auftrag, dann die Abrufe: Sonst zählte er die zurückgezogenen als gescheitert.
            try {
                visible.cancel(id);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.DEBUG, "Auftrag der Suchtreffer nicht abgebrochen ({0})",
                        e.getClass().getName());
            }
        }
        batch.cancel();
        return true;
    }

    @Override
    public Optional<KeywordSearch.Progress> progress(String id) {
        synchronized (batches) {
            Batch batch = batches.get(id);
            return batch == null ? Optional.empty() : Optional.of(batch.snapshot());
        }
    }

    @Override
    public Subscription subscribe(String id, Consumer<KeywordSearch.Progress> listener) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(listener, "listener");
        return listeners.add(listener, id::equals);
    }

    /** Merkt den Stapel zur Meldung vor; ohne Empfänger nichts. */
    private void changed(String id) {
        if (!listeners.isEmpty()) {
            notifier.mark(id);
        }
    }

    /** Auf dem Zustell-Thread: der jüngste Stand des Stapels an seine Empfänger; verdrängt, kommt nichts. */
    private void deliver(String id) {
        progress(id).ifPresent(progress -> listeners.deliver(id, listener -> listener.accept(progress)));
    }

    /** Wie weit die Seiten eines Stapels geladen sind; zählt jede Seite genau einmal. */
    private static final class Batch {

        private final String id;
        private final int total;
        /** Die Anfragen dieses Stapels; nur sie zieht {@link #cancel()} zurück. */
        private final List<AcquisitionScheduler.Ticket> own;
        /** Meldet eine Änderung (ADR 0027); nie unter der Sperre des Stapels gerufen. */
        private final Consumer<String> changed;
        private int loaded;
        private int failed;
        private boolean cancelled;

        private Batch(String id, int total, List<AcquisitionScheduler.Ticket> own, Consumer<String> changed) {
            this.id = id;
            this.total = total;
            this.own = own;
            this.changed = changed;
        }

        /** Wartendes entfällt; ein schon laufender Abruf endet regulär. */
        private void cancel() {
            synchronized (this) {
                cancelled = true;
            }
            own.forEach(AcquisitionScheduler.Ticket::cancel);
            changed.accept(id);
        }

        private void finished(boolean stored) {
            synchronized (this) {
                if (loaded + failed >= total) {
                    return;
                }
                if (stored) {
                    loaded++;
                } else {
                    failed++;
                }
            }
            changed.accept(id);
        }

        private synchronized KeywordSearch.Progress snapshot() {
            return new KeywordSearch.Progress(id, total, loaded, failed, cancelled);
        }
    }

    /** Lädt nichts, etwa ohne Cache. */
    public static SearchHitPrefetch disabled() {
        return new SearchHitPrefetch();
    }

    /**
     * Der Hintergrund: {@code parallel} Abrufe zugleich, höchstens {@code capacity} wartende; was nicht hineinpasst,
     * zählt als noch nicht geladen.
     */
    public static ExecutorService background(int parallel, int capacity) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(parallel, parallel, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(capacity),
                Thread.ofVirtual().name("search-fill-", 0).factory(), (task, pool) -> {
                    throw new RejectedExecutionException("Laden der Suchtreffer ausgelastet");
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    /**
     * Beendet einen Hintergrund ohne Unterbrechen laufender Abrufe: Wartendes entfällt, der laufende Abruf endet
     * regulär. Ein Unterbrechen mitten im Schreiben schlösse die Dateikanäle der Lucene-Indizes und machte ihre
     * Sperren ungültig.
     */
    public static AutoCloseable stopping(ExecutorService background) {
        return () -> {
            if (background instanceof ThreadPoolExecutor pool) {
                pool.getQueue().clear();
            }
            background.shutdown();
            // Kein Unterbrechen: der laufende Abruf hat eigene Fristen und endet von selbst.
            while (!background.awaitTermination(30, TimeUnit.SECONDS)) {
                LOG.log(System.Logger.Level.INFO, "Laden der Suchtreffer endet noch; warte auf den laufenden Abruf");
            }
        };
    }

    @Override
    public void close() throws Exception {
        try {
            stop.close();
        } finally {
            notifier.close();
        }
    }
}
