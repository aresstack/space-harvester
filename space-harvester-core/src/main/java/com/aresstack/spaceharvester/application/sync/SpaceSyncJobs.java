package com.aresstack.spaceharvester.application.sync;

import com.aresstack.spaceharvester.application.changelog.ChangeTrigger;
import com.aresstack.spaceharvester.application.export.SpaceProvisioning;
import com.aresstack.spaceharvester.application.jobs.JobAction;
import com.aresstack.spaceharvester.application.jobs.JobActionNotAllowedException;
import com.aresstack.spaceharvester.application.jobs.JobContext;
import com.aresstack.spaceharvester.application.jobs.JobEvent;
import com.aresstack.spaceharvester.application.jobs.JobFailedException;
import com.aresstack.spaceharvester.application.jobs.JobLifecycleState;
import com.aresstack.spaceharvester.application.jobs.JobState;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.jobs.JobTask;
import com.aresstack.spaceharvester.application.jobs.JobType;
import com.aresstack.spaceharvester.application.jobs.Jobs;
import com.aresstack.spaceharvester.application.jobs.PauseReason;
import com.aresstack.spaceharvester.application.jobs.UnknownJobException;
import com.aresstack.spaceharvester.application.snapshot.PageHeader;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.sources.ChangeEvent;
import com.aresstack.spaceharvester.application.sources.PageMetadataListing;
import com.aresstack.spaceharvester.application.sources.SourceQueries;
import com.aresstack.spaceharvester.application.sources.UnknownSourceException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Sync-Läufe als Aufträge ({@link JobType#SYNC}): starten, Status mit Delta, Abbruch. Je Space läuft höchstens ein
 * Abgleich; ein zweiter würde nur am Generationswechsel scheitern.
 *
 * <p>Ausgang eines Auftrags: {@link JobState#COMPLETED} nur mit bestätigter Generation. Kann keine bestätigt werden
 * (Inventur abgebrochen oder widersprüchlich), endet er als {@link JobState#FAILED} mit Code {@code SYNC_INCOMPLETE};
 * hat ein anderer Lauf zwischenzeitlich bestätigt, mit {@code SYNC_CONFLICT} und ohne Delta, weil sein Plan auf einer
 * überholten Generation beruht. Fehlt einer neuen Seite der Inhalt, weil ihr erster Abruf scheiterte, ist die
 * Generation bestätigt, aber unvollständig ({@link SyncBaseline#complete()}); scheitert der Abgleich einer bekannten
 * Seite, bleibt ihr alter Stand als veraltet. In beiden Fällen endet der Auftrag als {@link JobState#FAILED} mit
 * {@code SYNC_PARTIAL}, nie als erfolgreicher Abgleich. Das Delta ({@link SyncSummary}) steht sonst nach dem Lauf bereit. Ein Abbruch verwirft
 * alles Vorgemerkte.
 *
 * <p>Fehlen Cache-Speicher oder Inhaltsabruf (noch nicht angebunden), lehnt {@link #start} mit
 * {@link SyncUnavailableException} ab, statt einen Auftrag anzunehmen, der nur scheitern kann.
 *
 * <p>Als {@link SpaceProvisioning} liest derselbe Ablauf einen Space innerhalb eines Exportauftrags ein
 * ({@link #provision}), ohne eigenen Auftrag und mit derselben Folgearbeit nach dem Bestätigen.
 */
public class SpaceSyncJobs implements SpaceProvisioning {

    /**
     * Angabe eines Abgleichs: die Sammlung, mit der er zusammen gestartet wurde (Abgleich einer ganzen Quelle, Angelo
     * 22.11.2026). Die Auftragsliste zeigt eine Sammlung als aufklappbare Zeile über ihren Abgleichen je Space.
     */
    public static final String GROUP = "sync.group";

    static final String INCOMPLETE = "SYNC_INCOMPLETE";
    static final String CONFLICT = "SYNC_CONFLICT";
    static final String PARTIAL = JobLifecycleState.SYNC_PARTIAL;

    private static final System.Logger LOG = System.getLogger(SpaceSyncJobs.class.getName());
    private static final String COMPONENT = "SpaceSync";

    private final Jobs jobs;
    private final SourceQueries queries;
    private final SpaceSync sync;
    private final ChangeSync changeSync;
    private final EventSync eventSync;
    private final FailedPageRetry retry;
    private final SyncBaselineStore store;
    private final PlanApplier applier;
    private volatile NavigationMarks navigationMarks = NavigationMarks.NONE;
    private final List<SyncCommitted> afterCommit;
    private final Map<String, String> activeBySpace = new ConcurrentHashMap<>();
    private final Map<String, SyncSummary> summaries = new ConcurrentHashMap<>();
    /** Je Abgleich die Seiten, die sein letzter Lauf nicht laden oder prüfen konnte („Nur Fehler“, ADR 0025). */
    private final Map<String, Set<String>> failures = new ConcurrentHashMap<>();

    /**
     * @param store   Cache-Speicher oder {@code null}, solange keiner angebunden ist
     * @param fetcher Inhaltsabruf oder {@code null}, solange keiner angebunden ist
     */
    public SpaceSyncJobs(Jobs jobs, SourceQueries queries, SyncBaselineStore store, PageContentFetcher fetcher,
                         Clock clock) {
        this(jobs, queries, store, fetcher, clock, List.of());
    }

    /**
     * @param afterCommit Folgearbeit nach jeder bestätigten Generation, der Reihe nach; ihr Scheitern wird nur
     *                    protokolliert
     */
    public SpaceSyncJobs(Jobs jobs, SourceQueries queries, SyncBaselineStore store, PageContentFetcher fetcher,
                         Clock clock, List<SyncCommitted> afterCommit) {
        this(jobs, queries, store, fetcher, clock, afterCommit, SpaceSync.DEFAULT_WITHHELD_RETENTION);
    }

    /** @param withheldRetention Frist für gesperrte Seiten, siehe {@link SpaceSync} */
    public SpaceSyncJobs(Jobs jobs, SourceQueries queries, SyncBaselineStore store, PageContentFetcher fetcher,
                         Clock clock, List<SyncCommitted> afterCommit, Duration withheldRetention) {
        this(jobs, queries, store, fetcher, clock, afterCommit, SpaceSync.fixed(withheldRetention));
    }

    /**
     * Wie oben, mit einer Frist je Quelle, die jeder Lauf neu liest (Konfiguration zur Laufzeit, ADR 0015).
     *
     * @param withheldRetention Frist für gesperrte Seiten je Quellen-ID
     */
    public SpaceSyncJobs(Jobs jobs, SourceQueries queries, SyncBaselineStore store, PageContentFetcher fetcher,
                         Clock clock, List<SyncCommitted> afterCommit,
                         Function<String, Duration> withheldRetention) {
        this.afterCommit = List.copyOf(afterCommit);
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.sync = store == null || fetcher == null ? null : new SpaceSync(queries, store, clock,
                withheldRetention);
        this.store = store;
        this.changeSync = store == null || fetcher == null ? null : new ChangeSync(queries, store, clock,
                withheldRetention);
        this.eventSync = store == null || fetcher == null ? null : new EventSync(queries, store, clock);
        this.retry = store == null || fetcher == null ? null : new FailedPageRetry(queries, store, clock);
        this.applier = fetcher == null ? null : new PlanApplier(fetcher);
    }

    @Override
    public boolean available() {
        return sync != null;
    }

    /**
     * Was indexiert wird ({@link IndexMarks}): Seiten darunter laden Abgleich und Änderungssuche vollständig, in jeder
     * Betriebsart; ohne Cache-Speicher wirkungslos.
     */
    public void indexMarks(IndexMarks marks) {
        Objects.requireNonNull(marks, "marks");
        if (sync != null) {
            sync.indexMarks(marks);
        }
        if (changeSync != null) {
            changeSync.indexMarks(marks);
        }
    }

    /** Was ausgeschlossen ist ({@link Exclusions}): Abgleich und Änderungssuche laden es nie; löscht nichts. */
    public void exclusions(Exclusions exclusions) {
        Objects.requireNonNull(exclusions, "exclusions");
        if (sync != null) {
            sync.exclusions(exclusions);
        }
        if (changeSync != null) {
            changeSync.exclusions(exclusions);
        }
    }

    /** Erwerbsgrund „Navigation“ (ADR 0037, Punkt 3), für „Bereinigen“; ohne Cache-Speicher wirkungslos. */
    public void navigationMarks(NavigationMarks marks) {
        this.navigationMarks = Objects.requireNonNull(marks, "marks");
        if (sync != null) {
            sync.navigationMarks(marks);
        }
    }

    /**
     * Vorschau für „Bereinigen“ (ADR 0037, Punkt 3): eine Inventur des Space ohne zu schreiben, dann die Seiten ohne
     * Erwerbsgrund, getrennt nach bekannt ohne Grund und „Grund unbekannt“ (vor dem Merken der Gründe erworben). Fragt
     * die Quelle, also nie auf dem EDT. Ohne bestätigte Inventur gibt es keine Kandidaten und einen Grund dafür.
     *
     * @throws UnknownSourceException   wenn keine Quelle mit dieser ID konfiguriert ist
     * @throws SyncUnavailableException wenn Cache oder Inhaltsabruf nicht angebunden sind
     */
    public CleanupPreview cleanupPreview(String sourceId, String spaceKey) {
        if (queries.sources().stream().noneMatch(source -> source.id().equals(sourceId))) {
            throw new UnknownSourceException(sourceId);
        }
        if (!available()) {
            throw new SyncUnavailableException("Cache-Speicher oder Inhaltsabruf sind nicht angebunden");
        }
        SyncPlan plan = sync.cleanupPlan(sourceId, spaceKey, SyncListener.NONE);
        Optional<String> unconfirmable = plan.unconfirmable();
        if (unconfirmable.isPresent()) {
            return new CleanupPreview(sourceId, spaceKey, Set.of(), Set.of(), unconfirmable.get());
        }
        Set<String> without = sync.withoutReason(plan);
        Set<String> unknown = navigationMarks.unknown(sourceId, spaceKey, without);
        Set<String> known = new java.util.TreeSet<>(without);
        known.removeAll(unknown);
        return new CleanupPreview(sourceId, spaceKey, Set.copyOf(known), unknown, null);
    }

    /**
     * Ergebnis von {@link #cleanupPreview}.
     *
     * @param withoutReason Seiten, die nachweislich keinen Erwerbsgrund mehr haben
     * @param unknown       Seiten, deren Grund unbekannt ist; nur auf ausdrückliche Wahl bereinigen
     * @param problem       warum es keine Kandidaten gibt (Inventur nicht bestätigt), sonst {@code null}
     */
    public record CleanupPreview(String sourceId, String spaceKey, Set<String> withoutReason, Set<String> unknown,
                                 String problem) {
        public CleanupPreview {
            withoutReason = Set.copyOf(withoutReason);
            unknown = Set.copyOf(unknown);
        }
    }

    /**
     * „Bereinigen“ als Abgleichsauftrag: inventarisiert wie {@link SyncMode#CATALOG_ONLY} neu und entfernt von
     * {@code pageIds} genau die Seiten, die danach noch keinen Erwerbsgrund haben, über dieselbe Generation wie jeder
     * Abgleich. Originale in der Quelle bleiben unberührt.
     *
     * @throws UnknownSourceException      wie {@link #start(String, String, String)}
     * @throws SyncUnavailableException    wie {@link #start(String, String, String)}
     * @throws SyncAlreadyRunningException wie {@link #start(String, String, String)}
     */
    public synchronized JobStatus startCleanup(String sourceId, String spaceKey, String owner, Set<String> pageIds) {
        Objects.requireNonNull(pageIds, "pageIds");
        if (pageIds.stream().anyMatch(id -> id == null || id.isEmpty() || id.indexOf('\n') >= 0)) {
            throw new IllegalArgumentException("Ungültige Seiten-ID");
        }
        Set<String> ids = Set.copyOf(new java.util.TreeSet<>(pageIds));
        return submit(sourceId, spaceKey, owner, Map.of(MODE, SyncMode.CATALOG_ONLY.name(), RERUN, CLEANUP,
                CLEANUP_PAGES, String.join("\n", new java.util.TreeSet<>(ids)), ChangeTrigger.PARAMETER,
                ChangeTrigger.MANUAL.name()), cleanup(sourceId, spaceKey, ids));
    }

    private Run cleanup(String sourceId, String spaceKey, Set<String> pageIds) {
        return context -> {
            context.phase(COMPONENT, "Bereinigen");
            SpaceSync.SyncRun run = sync.cleanUp(sourceId, spaceKey, applier, listener(context), pageIds);
            if (run.confirmed() != null) {
                navigationMarks.forgetUnknown(sourceId, spaceKey, run.plan().purges());
            }
            return run;
        };
    }

    private static Set<String> cleanupPages(JobStatus status) {
        String pages = status.parameter(CLEANUP_PAGES);
        return pages == null || pages.isEmpty() ? Set.of() : Set.of(pages.split("\n"));
    }

    /**
     * Nach wie vielen Inhaltsabrufen nacheinander ohne Verbindung sich Abgleich und Einlesen selbst anhalten
     * ({@code jobs.retry.pause-after-failures}, ADR 0025); ohne Inhaltsabruf wirkungslos.
     */
    public void connectionLostAfter(int count) {
        if (applier != null) {
            applier.connectionLostAfter(count);
        }
    }

    /**
     * Liest den Space im laufenden Auftrag {@code context} ein, wie es ein Abgleich täte. Hat ein gleichzeitiger
     * Abgleich zuerst bestätigt, gilt dessen Generation.
     *
     * @throws UnknownSourceException   wenn keine Quelle mit dieser ID konfiguriert ist
     * @throws SyncUnavailableException wenn Cache oder Inhaltsabruf nicht angebunden sind
     */
    @Override
    public Provisioned provision(JobContext context, String sourceId, String spaceKey) {
        return provision(context, sourceId, spaceKey, header -> false);
    }

    /**
     * Wie {@link #provision(JobContext, String, String)}; {@code discovered} und {@code processed} zählen nur Seiten,
     * für die {@code counted} gilt, {@code written} und {@code failed} gar nicht (die gehören dem Export).
     */
    @Override
    public Provisioned provision(JobContext context, String sourceId, String spaceKey,
                                 Predicate<PageHeader> counted) {
        Objects.requireNonNull(counted, "counted");
        return provisionScoped(context, sourceId, spaceKey, headers -> counted);
    }

    /** Wie oben; die Zählregel entsteht aus der Inventur, etwa nur der Teilbaum einer Startseite. */
    @Override
    public Provisioned provisionScoped(JobContext context, String sourceId, String spaceKey,
                                       java.util.function.Function<List<PageHeader>, Predicate<PageHeader>> counting) {
        return provisionScoped(context, sourceId, spaceKey, counting, null);
    }

    /** Wie oben; Inhalte nur für die Seiten, die {@code loading} aus der Inventur bestimmt, der Rest nur im Katalog. */
    @Override
    public Provisioned provisionScoped(JobContext context, String sourceId, String spaceKey,
                                       java.util.function.Function<List<PageHeader>, Predicate<PageHeader>> counting,
                                       java.util.function.Function<List<PageHeader>, Predicate<PageHeader>> loading) {
        return provisionScoped(context, sourceId, spaceKey, counting, loading, false);
    }

    /** Wie oben; mit {@code reloadAll} auch unveränderte Seiten im Ladeumfang neu laden („Neu erzwingen“). */
    @Override
    public Provisioned provisionScoped(JobContext context, String sourceId, String spaceKey,
                                       java.util.function.Function<List<PageHeader>, Predicate<PageHeader>> counting,
                                       java.util.function.Function<List<PageHeader>, Predicate<PageHeader>> loading,
                                       boolean reloadAll) {
        Objects.requireNonNull(counting, "counting");
        if (queries.sources().stream().noneMatch(source -> source.id().equals(sourceId))) {
            throw new UnknownSourceException(sourceId);
        }
        if (!available()) {
            throw new SyncUnavailableException("Cache-Speicher oder Inhaltsabruf sind nicht angebunden");
        }
        SpaceSync.SyncRun run;
        try {
            context.phase(COMPONENT, "Inventur");
            run = sync.run(sourceId, spaceKey, applier, provisionListener(context, counting), SyncMode.FULL,
                    loading == null ? null : inventory -> {
                        List<PageHeader> listed = headers(inventory);
                        Predicate<PageHeader> load = loading.apply(listed);
                        Set<String> ids = new java.util.HashSet<>();
                        listed.stream().filter(load).forEach(header -> ids.add(header.key().pageId()));
                        return ids::contains;
                    }, reloadAll);
        } catch (SyncConflictException e) {
            return new Provisioned(true, true, List.of());
        }
        if (run.confirmed() == null) {
            LOG.log(System.Logger.Level.INFO, "Einlesen {0}/{1} für Auftrag {2}: keine Generation bestätigt ({3})",
                    sourceId, spaceKey, context.jobId(), run.notConfirmed());
            return Provisioned.NOT_CONFIRMED;
        }
        afterCommit(run, sourceId, spaceKey, context.owner());
        return new Provisioned(true, false, failedPages(run));
    }

    @Override
    public boolean catchesUp(String sourceId) {
        return available() && changeSync != null && changeSync.supported(sourceId);
    }

    /**
     * Die Änderungssuche wie beim Nachholen des Space ({@link #catchUp}), im laufenden Auftrag und in der Betriebsart
     * {@link SyncMode#SYNC_CACHE}, mit derselben Folgearbeit nach dem Bestätigen. Hat inzwischen ein anderer Lauf
     * bestätigt, gilt dessen Generation.
     *
     * @throws UnknownSourceException wenn keine Quelle mit dieser ID konfiguriert ist
     */
    @Override
    public Provisioned catchUp(JobContext context, String sourceId, String spaceKey) {
        if (queries.sources().stream().noneMatch(source -> source.id().equals(sourceId))) {
            throw new UnknownSourceException(sourceId);
        }
        if (!catchesUp(sourceId) || store.confirmed(sourceId, spaceKey).isEmpty()) {
            return Provisioned.NOT_CONFIRMED;
        }
        context.phase(COMPONENT, "Änderungssuche");
        SpaceSync.SyncRun run;
        try {
            run = changeSync.run(sourceId, spaceKey, null, applier, retryListener(context), SyncMode.SYNC_CACHE);
        } catch (SyncConflictException e) {
            return new Provisioned(true, true, List.of());
        }
        if (run.confirmed() == null) {
            LOG.log(System.Logger.Level.INFO, "Änderungssuche {0}/{1} für Auftrag {2}: keine Generation bestätigt "
                    + "({3})", sourceId, spaceKey, context.jobId(), run.notConfirmed());
            return Provisioned.NOT_CONFIRMED;
        }
        afterCommit(run, sourceId, spaceKey, context.owner());
        return new Provisioned(true, false, failedPages(run));
    }

    /**
     * Lädt genau diese Seiten im laufenden Auftrag nach, ohne Inventur ({@link FailedPageRetry}), mit derselben
     * Folgearbeit nach dem Bestätigen. Hat inzwischen ein anderer Lauf bestätigt, versucht es einmal auf dessen
     * Generation; scheitert auch das, bleiben alle Seiten ungeprüft.
     *
     * @throws UnknownSourceException   wenn keine Quelle mit dieser ID konfiguriert ist
     * @throws SyncUnavailableException wenn Cache oder Inhaltsabruf nicht angebunden sind
     */
    @Override
    public Retried retry(JobContext context, String sourceId, String spaceKey, Set<String> pageIds,
                         Predicate<PageHeader> allowed) {
        Objects.requireNonNull(pageIds, "pageIds");
        Objects.requireNonNull(allowed, "allowed");
        if (queries.sources().stream().noneMatch(source -> source.id().equals(sourceId))) {
            throw new UnknownSourceException(sourceId);
        }
        if (!available()) {
            throw new SyncUnavailableException("Cache-Speicher oder Inhaltsabruf sind nicht angebunden");
        }
        context.phase(COMPONENT, "Fehlgeschlagene Seiten abrufen");
        SyncListener listener = retryListener(context);
        java.util.Optional<FailedPageRetry.Result> result;
        try {
            result = retryOnce(sourceId, spaceKey, pageIds, allowed, listener);
        } catch (SyncConflictException first) {
            try {
                result = retryOnce(sourceId, spaceKey, pageIds, allowed, listener);
            } catch (SyncConflictException again) {
                return new Retried(true, List.of(), pageIds);
            }
        }
        if (result.isEmpty()) {
            return Retried.UNAVAILABLE;
        }
        if (result.get().run() != null) {
            afterCommit(result.get().run(), sourceId, spaceKey, context.owner());
        }
        return new Retried(true, result.get().failedPages(), result.get().unchecked(), result.get().dropped());
    }

    private java.util.Optional<FailedPageRetry.Result> retryOnce(String sourceId, String spaceKey, Set<String> pageIds,
                                                                 Predicate<PageHeader> allowed,
                                                                 SyncListener listener) {
        return retry.run(sourceId, spaceKey, pageIds, allowed, applier, listener);
    }

    /**
     * Startet einen Abgleich des Space, ohne auf ihn zu warten.
     *
     * @param owner auslösender Client oder {@code null} für den geplanten Hintergrundabgleich
     * @throws UnknownSourceException      wenn keine Quelle mit dieser ID konfiguriert ist
     * @throws SyncUnavailableException     wenn Cache oder Inhaltsabruf nicht angebunden sind
     * @throws SyncAlreadyRunningException  wenn für den Space bereits ein Abgleich wartet oder läuft
     * @throws com.aresstack.spaceharvester.application.jobs.JobCapacityExceededException wenn keine Aufträge mehr
     *                                      angenommen werden
     */
    public synchronized JobStatus start(String sourceId, String spaceKey, String owner) {
        return start(sourceId, spaceKey, owner, true);
    }

    /**
     * Wie {@link #start(String, String, String)}; ohne {@code loadUnknown} ein Abgleich ohne Erstbefüllung (ADR 0014):
     * Er prüft, aktualisiert und bereinigt nur, was Generation und Cache kennen, und lädt keine unbekannten Seiten. Der
     * Auftrag ist ein gewöhnlicher {@link JobType#SYNC}; nicht geladene Seiten machen ihn nicht {@code SYNC_PARTIAL},
     * die Generation führt sie aber als fehlend.
     */
    public synchronized JobStatus start(String sourceId, String spaceKey, String owner, boolean loadUnknown) {
        return start(sourceId, spaceKey, owner, SyncMode.loadingUnknown(loadUnknown));
    }

    /**
     * Wie {@link #start(String, String, String)}: eine Inventur in der Betriebsart {@code mode}, etwa
     * {@link SyncMode#CATALOG_ONLY} zum Initialisieren des Katalogs ohne Inhalte (ADR 0014).
     */
    public synchronized JobStatus start(String sourceId, String spaceKey, String owner, SyncMode mode) {
        return start(sourceId, spaceKey, owner, mode, ChangeTrigger.MANUAL);
    }

    /**
     * Wie {@link #start(String, String, String, SyncMode)}, mit dem Auslöser {@code trigger} am Auftrag (ADR 0030); er
     * übersteht Anhalten, Fortsetzen und Neustart.
     */
    public synchronized JobStatus start(String sourceId, String spaceKey, String owner, SyncMode mode,
                                        ChangeTrigger trigger) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(trigger, "trigger");
        return submit(sourceId, spaceKey, owner, Map.of(MODE, mode.name(), ChangeTrigger.PARAMETER, trigger.name()),
                inventory(sourceId, spaceKey, mode));
    }

    /** Wiederanlauf-Angabe: Betriebsart ({@link SyncMode}). */
    static final String MODE = JobLifecycleState.SYNC_MODE;
    /** Wiederanlauf-Angabe: {@code changes} für Nachholen ({@link #catchUp}), sonst Inventur. */
    static final String LISTING = "listing";
    /**
     * Wiederanlauf-Angabe: der Lauf ist „Nur Fehler neu versuchen“ ({@link #RETRY_FAILED}) oder „Neu erzwingen“
     * ({@link #FORCE_REFRESH}); fehlt für einen gewöhnlichen Abgleich.
     */
    static final String RERUN = "rerun";
    static final String RETRY_FAILED = "retry-failed";
    static final String FORCE_REFRESH = "force-refresh";
    /** „Bereinigen“ ({@link #startCleanup}); die Seiten stehen in {@link #CLEANUP_PAGES}, je Zeile eine. */
    static final String CLEANUP = "cleanup";
    static final String CLEANUP_PAGES = "cleanup-pages";
    /** Wiederanlauf-Angabe: Nachholen ab diesem Zeitpunkt (ISO-8601), fehlt für den Stand der letzten Generation. */
    static final String SINCE = "since";

    private Run inventory(String sourceId, String spaceKey, SyncMode mode) {
        return context -> {
            context.phase(COMPONENT, "Inventur");
            return sync.run(sourceId, spaceKey, applier, listener(context), mode);
        };
    }

    /**
     * Nachholen: die Änderungssuche der Quelle, sonst eine Inventur. Ohne bestätigte Generation und ohne {@code since}
     * legt die Änderungssuche nur einen Ausgangspunkt fest und bestätigt eine Generation ohne Inventur (REST,
     * {@code listing=changes}). Mit {@code inventoryFirst} läuft dann stattdessen eine Inventur: In der App galt der
     * Bestand sonst als inventarisiert, kannte aber nur zuvor geöffnete Seiten; Quelle und Space standen grün, Ordner
     * ohne Zeichen, die Suche in einem Ordner ohne Treffer (Angelo 04.12.2026, SharePoint).
     */
    private Run changes(String sourceId, String spaceKey, Instant since, SyncMode mode, boolean inventoryFirst) {
        return context -> {
            if (changeSync.supported(sourceId) && (!inventoryFirst || since != null
                    || store.confirmed(sourceId, spaceKey).isPresent())) {
                context.phase(COMPONENT, "Änderungssuche");
                return changeSync.run(sourceId, spaceKey, since, applier, listener(context), mode);
            }
            context.phase(COMPONENT, "Inventur");
            return sync.run(sourceId, spaceKey, applier, listener(context),
                    mode == SyncMode.FULL ? SyncMode.SYNC_CACHE : mode);
        };
    }

    /** Dieselbe Arbeit wie beim Start, aus den abgelegten Angaben ({@link JobStatus#parameters()}). */
    private Run work(JobStatus status) {
        String mode = status.parameter(MODE);
        SyncMode syncMode = mode == null ? SyncMode.SYNC_CACHE : SyncMode.valueOf(mode);
        if ("changes".equals(status.parameter(LISTING))) {
            String since = status.parameter(SINCE);
            return changes(status.sourceId(), status.partitionKey(), since == null ? null : Instant.parse(since),
                    syncMode, "true".equals(status.parameter(INVENTORY_FIRST)));
        }
        return inventory(status.sourceId(), status.partitionKey(), syncMode);
    }

    private interface Run {
        SpaceSync.SyncRun run(JobContext context);
    }

    private JobStatus submit(String sourceId, String spaceKey, String owner, Map<String, String> parameters,
                             Run work) {
        if (queries.sources().stream().noneMatch(source -> source.id().equals(sourceId))) {
            throw new UnknownSourceException(sourceId);
        }
        if (!available()) {
            throw new SyncUnavailableException("Cache-Speicher oder Inhaltsabruf sind nicht angebunden");
        }
        String space = sourceId + "/" + spaceKey;
        String running = activeBySpace.get(space);
        if (running != null && !finished(running)) {
            throw new SyncAlreadyRunningException(running);
        }
        JobStatus status = jobs.submit(JobType.SYNC, sourceId, spaceKey, null, owner, parameters,
                JobTask.blocking(context -> run(context, sourceId, spaceKey, work)));
        activeBySpace.put(space, status.id());
        return status;
    }

    /**
     * Startet das Nachholen verpasster Änderungen (ADR 0014), ohne auf es zu warten: Meldet die Quelle Änderungen
     * ({@link ChangeSync#supported}), eine Änderungssuche seit {@code since} und eine Papierkorbabfrage; sonst ein
     * Abgleich ohne Erstbefüllung. Ein gewöhnlicher {@link JobType#SYNC}; kein Vollabruf der Inhalte.
     *
     * @param since ab wann, oder {@code null} für den Stand der letzten bestätigten Generation
     * @throws UnknownSourceException      wie {@link #start(String, String, String)}
     * @throws SyncUnavailableException    wie {@link #start(String, String, String)}
     * @throws SyncAlreadyRunningException wie {@link #start(String, String, String)}
     */
    public synchronized JobStatus catchUp(String sourceId, String spaceKey, String owner, Instant since) {
        return catchUp(sourceId, spaceKey, owner, since, SyncMode.SYNC_CACHE);
    }

    /**
     * Wie {@link #catchUp(String, String, String, Instant)}, in der Betriebsart {@code mode}; ohne Änderungssuche der
     * Quelle eine Inventur in derselben Betriebsart, mit {@link SyncMode#FULL} höchstens {@link SyncMode#SYNC_CACHE}, weil
     * Nachholen nie den ganzen Space lädt.
     */
    public synchronized JobStatus catchUp(String sourceId, String spaceKey, String owner, Instant since,
                                          SyncMode mode) {
        return catchUp(sourceId, spaceKey, owner, since, mode, ChangeTrigger.MANUAL);
    }

    /** Wie {@link #catchUp(String, String, String, Instant, SyncMode)}, mit dem Auslöser {@code trigger} (ADR 0030). */
    public synchronized JobStatus catchUp(String sourceId, String spaceKey, String owner, Instant since,
                                          SyncMode mode, ChangeTrigger trigger) {
        return catchUp(sourceId, spaceKey, owner, since, mode, trigger, null);
    }

    /**
     * Wie {@link #catchUp(String, String, String, Instant, SyncMode, ChangeTrigger)}, als Teil der Sammlung
     * {@code group} ({@link #GROUP}): Abgleiche, die zusammen gestartet wurden, etwa alle Spaces einer Quelle. Die
     * Kennung bleibt beim Fortsetzen und Wiederholen erhalten.
     *
     * @param group Kennung der Sammlung, oder {@code null} für einen einzelnen Abgleich
     */
    public synchronized JobStatus catchUp(String sourceId, String spaceKey, String owner, Instant since,
                                          SyncMode mode, ChangeTrigger trigger, String group) {
        return catchUp(sourceId, spaceKey, owner, since, mode, trigger, group, false);
    }

    /** Wiederanlauf-Angabe: Nachholen ohne bestätigte Generation inventarisiert ({@link #changes}). */
    static final String INVENTORY_FIRST = "inventory-first";

    /**
     * Wie {@link #catchUp(String, String, String, Instant, SyncMode, ChangeTrigger, String)}; mit
     * {@code inventoryFirst} läuft für einen Space ohne bestätigte Generation (und ohne {@code since}) eine Inventur
     * statt nur den Ausgangspunkt der Änderungssuche zu setzen, damit der Bestand nicht als inventarisiert gilt, ohne
     * es zu sein (App, Angelo 04.12.2026).
     */
    public synchronized JobStatus catchUp(String sourceId, String spaceKey, String owner, Instant since,
                                          SyncMode mode, ChangeTrigger trigger, String group,
                                          boolean inventoryFirst) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(trigger, "trigger");
        Map<String, String> parameters = new java.util.TreeMap<>(Map.of(MODE, mode.name(), LISTING, "changes",
                ChangeTrigger.PARAMETER, trigger.name()));
        if (since != null) {
            parameters.put(SINCE, since.toString());
        }
        if (group != null && !group.isBlank()) {
            parameters.put(GROUP, group);
        }
        if (inventoryFirst) {
            parameters.put(INVENTORY_FIRST, "true");
        }
        return submit(sourceId, spaceKey, owner, parameters, changes(sourceId, spaceKey, since, mode,
                inventoryFirst));
    }

    /**
     * Wendet Änderungsereignisse der Quelle an ({@link EventSync}, ADR 0014): nur Kopfdaten in den Katalog, kein
     * Inhaltsabruf, kein Auftrag. Fragt die Seiten im Aufrufer bei der Quelle nach; geschrieben wird je Space nur, wenn
     * dort gerade kein Abgleich läuft.
     *
     * @return die Ereignisse, die jetzt nicht angewendet werden konnten, weil ihr Space gerade abgeglichen wird oder ein
     *         anderer Lauf zuerst bestätigt hat; der Aufrufer versucht sie später erneut
     * @throws UnknownSourceException   wenn keine Quelle mit dieser ID konfiguriert ist
     * @throws SyncUnavailableException wenn Cache oder Inhaltsabruf nicht angebunden sind
     */
    public List<ChangeEvent> applyEvents(String sourceId, List<ChangeEvent> events) {
        Objects.requireNonNull(events, "events");
        if (queries.sources().stream().noneMatch(source -> source.id().equals(sourceId))) {
            throw new UnknownSourceException(sourceId);
        }
        if (!available()) {
            throw new SyncUnavailableException("Cache-Speicher oder Inhaltsabruf sind nicht angebunden");
        }
        List<ChangeEvent> deferred = new ArrayList<>();
        List<ChangeEvent> now = new ArrayList<>();
        for (ChangeEvent event : events) {
            // Läuft im gemeldeten Space ein Abgleich, wartet das Ereignis ohne Anfrage an die Quelle.
            (event.spaceKey() != null && running(sourceId, event.spaceKey()) ? deferred : now).add(event);
        }
        for (EventSync.SpacePlan plan : eventSync.plan(sourceId, now)) {
            SpaceSync.SyncRun run;
            synchronized (this) {
                if (running(sourceId, plan.spaceKey())) {
                    deferred.addAll(plan.events());
                    continue;
                }
                try {
                    run = ChangeTrigger.EVENT.call(() -> eventSync.commit(plan, applier));
                } catch (SyncConflictException e) {
                    deferred.addAll(plan.events());
                    continue;
                }
            }
            afterCommit(run, sourceId, plan.spaceKey(), null);
        }
        return deferred;
    }

    /**
     * Vorschau eines Abgleichs in der Betriebsart {@code mode} ({@link SyncPreview}): Inventur und Einzelprüfungen
     * fehlender Seiten, aber kein Laden und kein Schreiben. Läuft im Aufrufer, nicht als Auftrag.
     *
     * @throws UnknownSourceException   wenn keine Quelle mit dieser ID konfiguriert ist
     * @throws SyncUnavailableException wenn Cache oder Inhaltsabruf nicht angebunden sind
     */
    public SyncPreview preview(String sourceId, String spaceKey, SyncMode mode) {
        Objects.requireNonNull(mode, "mode");
        if (queries.sources().stream().noneMatch(source -> source.id().equals(sourceId))) {
            throw new UnknownSourceException(sourceId);
        }
        if (!available()) {
            throw new SyncUnavailableException("Cache-Speicher oder Inhaltsabruf sind nicht angebunden");
        }
        return SyncPreview.of(sync.plan(sourceId, spaceKey, mode));
    }

    /**
     * Bestand des Space im Cache ({@link SpaceCatalog}), ohne Quellenzugriff; ohne Cache-Speicher
     * {@link SpaceCatalog.State#UNKNOWN}.
     */
    public SpaceCatalog catalog(String sourceId, String spaceKey) {
        if (store == null) {
            return SpaceCatalog.of(sourceId, spaceKey, (SpaceCatalog.Head) null, 0, 0);
        }
        return store.catalog(sourceId, spaceKey);
    }

    /** Alle Spaces mit bestätigter Generation ({@link SyncBaselineStore#confirmedSpaces()}). */
    public List<SyncBaselineStore.SpaceRef> confirmedSpaces() {
        return store == null ? List.of() : store.confirmedSpaces();
    }

    /**
     * Holt für jeden Space mit bestätigter Generation die verpassten Änderungen nach ({@link #catchUp}), etwa beim
     * Start (ADR 0014). Spaces, deren Quelle fehlt oder für die schon ein Abgleich läuft, werden übersprungen; ohne
     * Kapazität endet die Runde.
     *
     * @return die gestarteten Aufträge
     */
    public List<JobStatus> catchUpAll(String owner) {
        return catchUpAll(owner, SyncMode.SYNC_CACHE);
    }

    /** Wie {@link #catchUpAll(String)}, in der Betriebsart {@code mode}. */
    public List<JobStatus> catchUpAll(String owner, SyncMode mode) {
        Objects.requireNonNull(mode, "mode");
        return catchUpAll(owner, sourceId -> mode);
    }

    /**
     * Wie {@link #catchUpAll(String)}, mit einer Betriebsart je Quelle (Regeln je Quelle, ADR 0015).
     *
     * @param modeBySource Betriebsart je Quellen-ID oder {@code null}, wenn die Quelle nicht nachholen soll
     */
    public List<JobStatus> catchUpAll(String owner, Function<String, SyncMode> modeBySource) {
        return catchUpAll(owner, ChangeTrigger.STARTUP, modeBySource);
    }

    /** Wie {@link #catchUpAll(String, Function)}, mit dem Auslöser {@code trigger} an jedem Auftrag (ADR 0030). */
    public List<JobStatus> catchUpAll(String owner, ChangeTrigger trigger, Function<String, SyncMode> modeBySource) {
        Objects.requireNonNull(trigger, "trigger");
        Objects.requireNonNull(modeBySource, "modeBySource");
        if (!available()) {
            return List.of();
        }
        Set<String> sources = new HashSet<>();
        queries.sources().forEach(source -> sources.add(source.id()));
        List<JobStatus> started = new ArrayList<>();
        for (SyncBaselineStore.SpaceRef space : store.confirmedSpaces()) {
            SyncMode mode = sources.contains(space.sourceId()) ? modeBySource.apply(space.sourceId()) : null;
            if (mode == null) {
                continue;
            }
            try {
                started.add(catchUp(space.sourceId(), space.spaceKey(), owner, null, mode, trigger));
            } catch (SyncAlreadyRunningException e) {
                // läuft schon
            } catch (com.aresstack.spaceharvester.application.jobs.JobCapacityExceededException e) {
                break;
            }
        }
        return started;
    }

    /**
     * Status und, sobald der Lauf fertig ist, sein Delta; nur für den eigenen Auftrag.
     *
     * @throws UnknownJobException wenn es keinen Sync-Auftrag mit dieser ID für diesen Client gibt
     */
    public SyncJob status(String jobId, String owner) {
        return view(jobs.status(jobId, owner));
    }

    /**
     * Diagnoseereignisse des Abgleichs.
     *
     * @throws UnknownJobException wie {@link #status}
     */
    public List<JobEvent> events(String jobId, String owner) {
        view(jobs.status(jobId, owner));
        return jobs.events(jobId, owner);
    }

    /** @throws UnknownJobException wie {@link #status} */
    public SyncJob cancel(String jobId, String owner) {
        view(jobs.status(jobId, owner));
        return view(jobs.cancel(jobId, owner));
    }

    /**
     * Hält den eigenen Abgleich an ({@link Jobs#pause}, ADR 0025): er beendet seinen Schritt, geladene neue Seiten
     * bleiben, und {@link #resume} holt nur, was noch fehlt.
     *
     * @throws UnknownJobException wie {@link #status}
     */
    public SyncJob pause(String jobId, String owner) {
        view(jobs.status(jobId, owner));
        return view(jobs.pause(jobId, owner));
    }

    /**
     * Setzt den eigenen angehaltenen, gescheiterten oder abgebrochenen Abgleich im selben Auftrag fort
     * ({@link Jobs#resume}, ADR 0025).
     *
     * @throws UnknownJobException                                              wie {@link #status}
     * @throws SyncAlreadyRunningException                                      wenn für den Space inzwischen ein
     *                                                                          anderer Abgleich wartet oder läuft
     * @throws com.aresstack.spaceharvester.application.jobs.JobNotResumableException wie {@link Jobs#resume}
     */
    public synchronized SyncJob resume(String jobId, String owner) {
        JobStatus current = jobs.status(jobId, owner);
        view(current);
        String space = current.sourceId() + "/" + current.partitionKey();
        String running = activeBySpace.get(space);
        if (running != null && !running.equals(jobId) && !finished(running)) {
            throw new SyncAlreadyRunningException(running);
        }
        JobStatus resumed;
        if (jobs.resumable(jobId, owner) || !Jobs.resumableState(current.state())) {
            resumed = jobs.resume(jobId, owner);
        } else {
            // Nach einem Neustart: derselbe Eintrag mit derselben Arbeit aus den abgelegten Angaben.
            resumed = jobs.rerun(jobId, owner, JobTask.blocking(stored(current)::run));
        }
        activeBySpace.put(space, jobId);
        return view(resumed);
    }

    /**
     * „Nur Fehler neu versuchen“ (ADR 0025): Der eigene Abgleich, der seine Generation bestätigt, aber Seiten nicht
     * geladen hat ({@link #PARTIAL}), lädt im selben Eintrag genau diese Seiten nach, ohne Inventur
     * ({@link FailedPageRetry}). Welche Seiten das sind, weiß der letzte Lauf; nach einem Neustart sind es die
     * veralteten Seiten der bestätigten Generation und, wenn der Abgleich unbekannte Seiten lädt, die fehlenden.
     *
     * @throws UnknownJobException                                              wie {@link #status}
     * @throws JobActionNotAllowedException                                     wenn der Zustand es nicht anbietet
     * @throws SyncUnavailableException                                         wenn Cache oder Inhaltsabruf fehlen
     * @throws SyncAlreadyRunningException                                      wenn für den Space ein anderer
     *                                                                          Abgleich wartet oder läuft
     */
    public synchronized SyncJob retryFailed(String jobId, String owner) {
        JobStatus current = requireAction(jobId, owner, JobAction.RETRY_FAILED);
        Set<String> pageIds = failures.getOrDefault(jobId, unloaded(current));
        return rerun(current, owner, RETRY_FAILED, retryWork(current, pageIds));
    }

    /**
     * „Neu erzwingen“ (ADR 0025): Der eigene beendete Abgleich inventarisiert im selben Eintrag neu und lädt dabei alle
     * Seiten mit Stand im Cache neu, auch unveränderte ({@link SyncPlan#withContentReloaded}); ein vollständiger
     * Abgleich auch die übrigen. Bis der Lauf bestätigt, bleibt die bisherige Generation gültig.
     *
     * @throws UnknownJobException                                              wie {@link #status}
     * @throws JobActionNotAllowedException                                     wenn der Zustand es nicht anbietet
     * @throws SyncUnavailableException                                         wenn Cache oder Inhaltsabruf fehlen
     * @throws SyncAlreadyRunningException                                      wenn für den Space ein anderer
     *                                                                          Abgleich wartet oder läuft
     */
    public synchronized SyncJob forceRefresh(String jobId, String owner) {
        JobStatus current = requireAction(jobId, owner, JobAction.FORCE_REFRESH);
        return rerun(current, owner, FORCE_REFRESH, forceWork(current));
    }

    private Work retryWork(JobStatus status, Set<String> pageIds) {
        String sourceId = status.sourceId();
        String spaceKey = status.partitionKey();
        return context -> ChangeTrigger.RETRY.run(() -> retry(context, sourceId, spaceKey, pageIds));
    }

    private Work forceWork(JobStatus status) {
        SyncMode mode = inventoryMode(status);
        String sourceId = status.sourceId();
        String spaceKey = status.partitionKey();
        return context -> {
            context.phase(COMPONENT, "Inventur, alles neu laden");
            SpaceSync.SyncRun run = sync.run(sourceId, spaceKey, applier, listener(context), mode, null, true);
            finish(context, sourceId, spaceKey, run);
        };
    }

    /** Die Arbeit aus den abgelegten Angaben, auch „Nur Fehler“ und „Neu erzwingen“ ({@link #RERUN}). */
    private Work stored(JobStatus status) {
        String rerun = status.parameter(RERUN);
        if (RETRY_FAILED.equals(rerun)) {
            return retryWork(status, unloaded(status));
        }
        if (FORCE_REFRESH.equals(rerun)) {
            return forceWork(status);
        }
        if (CLEANUP.equals(rerun)) {
            Run cleanup = cleanup(status.sourceId(), status.partitionKey(), cleanupPages(status));
            return context -> run(context, status.sourceId(), status.partitionKey(), cleanup);
        }
        Run work = work(status);
        return context -> run(context, status.sourceId(), status.partitionKey(), work);
    }

    private JobStatus requireAction(String jobId, String owner, JobAction action) {
        JobStatus current = jobs.status(jobId, owner);
        view(current);
        if (!current.lifecycle().allows(action)) {
            throw new JobActionNotAllowedException(jobId, action, current.lifecycle());
        }
        if (!available()) {
            throw new SyncUnavailableException("Cache-Speicher oder Inhaltsabruf sind nicht angebunden");
        }
        String running = activeBySpace.get(current.sourceId() + "/" + current.partitionKey());
        if (running != null && !running.equals(jobId) && !finished(running)) {
            throw new SyncAlreadyRunningException(running);
        }
        return current;
    }

    private interface Work {
        void run(JobContext context);
    }

    private SyncJob rerun(JobStatus current, String owner, String operation, Work work) {
        Map<String, String> parameters = new java.util.HashMap<>(current.parameters());
        parameters.put(RERUN, operation);
        JobStatus rerun = jobs.rerun(current.id(), owner, parameters, JobTask.blocking(work::run));
        activeBySpace.put(current.sourceId() + "/" + current.partitionKey(), current.id());
        return view(rerun);
    }

    /** Die Betriebsart, in der dieser Abgleich inventarisiert, auch wenn er sonst nur Änderungen nachholt. */
    private static SyncMode inventoryMode(JobStatus status) {
        String mode = status.parameter(MODE);
        SyncMode syncMode = mode == null ? SyncMode.SYNC_CACHE : SyncMode.valueOf(mode);
        return "changes".equals(status.parameter(LISTING)) && syncMode == SyncMode.FULL ? SyncMode.SYNC_CACHE
                : syncMode;
    }

    /**
     * Nach einem Neustart: was die bestätigte Generation als nicht geladen führt, soweit der Abgleich es lädt; ein
     * vollständiges Nachholen über die Änderungssuche lädt auch unbekannte Seiten.
     */
    private Set<String> unloaded(JobStatus status) {
        String mode = status.parameter(MODE);
        boolean loadsUnknown = (mode == null ? SyncMode.SYNC_CACHE : SyncMode.valueOf(mode)).loadsUnknown();
        return store.confirmed(status.sourceId(), status.partitionKey()).map(baseline -> {
            Set<String> ids = new java.util.TreeSet<>(baseline.stalePageIds());
            if (loadsUnknown) {
                ids.addAll(baseline.missingPageIds());
            }
            return Set.copyOf(ids);
        }).orElse(Set.of());
    }

    /** Lädt im Abgleich {@code context} nur diese Seiten nach und zählt sie wie einen Abgleich. */
    private void retry(JobContext context, String sourceId, String spaceKey, Set<String> pageIds) {
        context.phase(COMPONENT, "Fehlgeschlagene Seiten abrufen");
        context.discovered(pageIds.size());
        java.util.Optional<FailedPageRetry.Result> result;
        try {
            result = retry.run(sourceId, spaceKey, pageIds, header -> true, applier, listener(context, pageIds));
        } catch (SyncConflictException e) {
            throw new JobFailedException(CONFLICT, "Ein anderer Abgleich hat inzwischen eine Generation bestätigt");
        }
        if (result.isEmpty()) {
            throw new JobFailedException(INCOMPLETE, "Keine bestätigte Generation; ein neuer Abgleich lädt alles");
        }
        FailedPageRetry.Result retried = result.get();
        // Nicht mehr geführte und nicht prüfbare Seiten sind abgearbeitet; nicht prüfbare zählen als gescheitert.
        context.processed(retried.dropped().size() + retried.unchecked().size());
        context.failed(retried.unchecked().size());
        Set<String> left = new java.util.TreeSet<>(retried.unchecked());
        retried.failedPages().forEach(header -> left.add(header.key().pageId()));
        failures.put(context.jobId(), Set.copyOf(left));
        if (retried.run() != null) {
            summaries.put(context.jobId(), retried.run().summary());
            afterCommit(retried.run(), sourceId, spaceKey, context.owner());
        }
        if (!left.isEmpty()) {
            throw new JobFailedException(PARTIAL, left.size() + " Seiten konnten erneut nicht abgeglichen werden; "
                    + "„Nur Fehler neu versuchen“ oder der nächste Lauf versucht es wieder");
        }
    }

    /**
     * Löscht einen eigenen beendeten Abgleich samt Delta und Diagnoseereignissen.
     *
     * @throws UnknownJobException wie {@link #status}
     * @throws com.aresstack.spaceharvester.application.jobs.JobStillRunningException wenn er noch wartet oder läuft
     */
    public void delete(String jobId, String owner) {
        view(jobs.status(jobId, owner));
        jobs.delete(jobId, owner);
        summaries.remove(jobId);
        failures.remove(jobId);
    }

    /**
     * Löscht alle eigenen beendeten Abgleiche samt Ereignissen; wartende und laufende bleiben.
     *
     * @return Anzahl gelöschter Abgleiche
     */
    public int deleteFinished(String owner) {
        int removed = jobs.deleteFinished(owner, JobType.SYNC);
        summaries.keySet().removeIf(this::expired);
        failures.keySet().removeIf(this::expired);
        return removed;
    }

    /**
     * Löscht ein Diagnoseereignis eines eigenen beendeten Abgleichs.
     *
     * @return {@code false}, wenn es das Ereignis nicht gibt
     * @throws UnknownJobException wie {@link #status}
     * @throws com.aresstack.spaceharvester.application.jobs.JobStillRunningException wenn er noch wartet oder läuft
     */
    public boolean deleteEvent(String jobId, long sequence, String owner) {
        view(jobs.status(jobId, owner));
        return jobs.deleteEvent(jobId, sequence, owner);
    }

    /**
     * Löscht die Diagnoseereignisse eines eigenen beendeten Abgleichs vor {@code before}.
     *
     * @return Anzahl gelöschter Ereignisse
     * @throws UnknownJobException wie {@link #status}
     * @throws com.aresstack.spaceharvester.application.jobs.JobStillRunningException wenn er noch wartet oder läuft
     */
    public int deleteEventsBefore(String jobId, Instant before, String owner) {
        view(jobs.status(jobId, owner));
        return jobs.deleteEventsBefore(jobId, before, owner);
    }

    /**
     * Ein Sync-Auftrag.
     *
     * @param status  Zustand und Zähler des Auftrags
     * @param summary Delta des Laufs, sobald er eines hat, sonst {@code null}
     */
    public record SyncJob(JobStatus status, SyncSummary summary) {
    }

    private SyncJob view(JobStatus status) {
        if (status.type() != JobType.SYNC) {
            throw new UnknownJobException(status.id());
        }
        if (status.state().terminal()) {
            summaries.keySet().removeIf(id -> !id.equals(status.id()) && expired(id));
        }
        return new SyncJob(status, summaries.get(status.id()));
    }

    private void run(JobContext context, String sourceId, String spaceKey, Run work) {
        SpaceSync.SyncRun run;
        try {
            run = work.run(context);
        } catch (SyncConflictException e) {
            throw new JobFailedException(CONFLICT, "Ein anderer Abgleich hat inzwischen eine Generation bestätigt");
        }
        finish(context, sourceId, spaceKey, run);
    }

    private void finish(JobContext context, String sourceId, String spaceKey, SpaceSync.SyncRun run) {
        // Auch geplante Läufe, deren Status nie gelesen wird, sollen keine Deltas abgelaufener Aufträge halten.
        summaries.keySet().removeIf(this::expired);
        failures.keySet().removeIf(this::expired);
        summaries.put(context.jobId(), run.summary());
        failures.put(context.jobId(), run.failedPageIds());
        if (run.confirmed() == null) {
            // Der Grund kann Seiten-IDs oder Meldungen der Quelle enthalten: nur ins Log, nicht in den Auftrag.
            LOG.log(System.Logger.Level.INFO, "Abgleich {0}/{1}: keine Generation bestätigt ({2})", sourceId,
                    spaceKey, run.notConfirmed());
            throw new JobFailedException(INCOMPLETE, notConfirmed(run), run.cause());
        }
        afterCommit(run, sourceId, spaceKey, context.owner());
        // Fehlende Seiten ohne Fehlschlag sind nur die bewusst nicht geladenen; jede andere fehlende ist fehlgeschlagen.
        if (!run.failedPageIds().isEmpty()) {
            throw new JobFailedException(PARTIAL, "Generation " + run.confirmed().generation()
                    + " bestätigt, aber " + run.failedPageIds().size() + " Seiten konnten nicht abgeglichen werden "
                    + "(davon " + run.confirmed().missingPageIds().size() + " ohne Stand im Cache); der nächste "
                    + "Lauf gleicht sie erneut ab");
        }
    }

    /**
     * Der echte Grund ohne Seiten-IDs: Änderungsliste nicht abrufbar samt Fehlerart und Meldung der Quelle (bei
     * entdeckenden Quellen nur die Fehlerart, {@code KnowledgeSourceHarvestSource#accessFailure}), Seitenliste
     * unvollständig oder widersprüchlich, oder eine fehlende Seite doch im Space.
     */
    static String notConfirmed(SpaceSync.SyncRun run) {
        Inventory inventory = run.plan().inventory();
        String reason;
        if (run.cause() instanceof com.aresstack.spaceharvester.application.sources.SourceAccessException access) {
            reason = "Änderungsliste der Quelle nicht abrufbar (" + access.reason() + "): " + access.getMessage();
        } else if (inventory.status() == Inventory.Status.INCOMPLETE) {
            reason = "Seitenliste der Quelle unvollständig" + accessReason(inventory.problem());
        } else if (inventory.status() == Inventory.Status.INCONSISTENT) {
            reason = "Seitenliste der Quelle widersprüchlich (Space änderte sich während der Listung)";
        } else {
            reason = "eine fehlende Seite ist laut Quelle doch im Space";
        }
        return "Keine Generation bestätigt: " + reason + "; der Cache bleibt unverändert, der nächste Lauf versucht "
                + "es erneut";
    }

    private static final java.util.regex.Pattern REASON = java.util.regex.Pattern.compile("\\(([A-Z_]+)\\)");

    /** Die Fehlerart aus „Listung abgebrochen (REASON): …“, sonst leer. */
    private static String accessReason(String problem) {
        java.util.regex.Matcher matcher = REASON.matcher(problem == null ? "" : problem);
        return matcher.find() ? " (" + matcher.group(1) + ")" : "";
    }

    /** Kopfdaten der gescheiterten Seiten aus der Inventur, auch für Seiten, die nie in den Cache kamen. */
    private static List<PageHeader> failedPages(SpaceSync.SyncRun run) {
        Inventory inventory = run.plan().inventory();
        return inventory.pages().stream()
                .filter(entry -> run.failedPageIds().contains(entry.page().pageId()))
                .map(entry -> new PageHeader(new PageKey(inventory.sourceId(), entry.page().pageId()), entry.page(),
                        entry.metadataHash(), entry.attributesHash(), inventory.finishedAt()))
                .toList();
    }

    private void afterCommit(SpaceSync.SyncRun run, String sourceId, String spaceKey, String owner) {
        for (SyncCommitted next : afterCommit) {
            try {
                next.committed(run, owner);
            } catch (RuntimeException e) {
                // Folgearbeit ist neu berechenbar und darf den bestätigten Abgleich nicht scheitern lassen.
                LOG.log(System.Logger.Level.WARNING, "Folgearbeit nach Abgleich {0}/{1} scheiterte ({2})", sourceId,
                        spaceKey, e.getClass().getName());
            }
        }
    }

    /** Fortschritt des Einlesens im Export: nur lesbare Seiten, nur gefunden und abgeglichen. */
    /** Kopfdaten aller Seiten der Inventur, wie sie Zähl- und Laderegeln eines Exports sehen. */
    private static List<PageHeader> headers(Inventory inventory) {
        return inventory.pages().stream()
                .map(entry -> new PageHeader(new PageKey(inventory.sourceId(), entry.page().pageId()), entry.page(),
                        entry.metadataHash(), entry.attributesHash(), inventory.finishedAt()))
                .toList();
    }

    @Override
    public Set<String> unloaded(String sourceId, String spaceKey) {
        return store.confirmed(sourceId, spaceKey).map(baseline -> {
            Set<String> ids = new java.util.HashSet<>(baseline.missingPageIds());
            ids.addAll(baseline.stalePageIds());
            return Set.copyOf(ids);
        }).orElse(Set.of());
    }

    private static SyncListener provisionListener(JobContext context,
                                                  java.util.function.Function<List<PageHeader>,
                                                          Predicate<PageHeader>> counting) {
        Set<String> visible = ConcurrentHashMap.newKeySet();
        return new SyncListener() {
            private int inventoried;

            @Override
            public void inventoryProgress(List<PageMetadataListing.Entry> entries) {
                inventoried += entries.size();
                context.phase(COMPONENT, "Inventur: " + inventoried + " Einträge gefunden");
            }

            @Override
            public void inventoried(Inventory inventory) {
                context.phase(COMPONENT, "Seiten abrufen");
                List<PageHeader> headers = headers(inventory);
                Predicate<PageHeader> counted = counting.apply(headers);
                for (PageHeader header : headers) {
                    if (counted.test(header)) {
                        visible.add(header.key().pageId());
                    }
                }
                context.discovered(visible.size());
            }

            @Override
            public void pageDone(PageChange change, boolean written, boolean failed) {
                if (visible.contains(change.pageId())) {
                    context.processed(1);
                }
            }

            @Override
            public void checkpoint() {
                context.checkpoint();
            }

            @Override
            public void connectionLost() {
                context.pause(PauseReason.CONNECTION_LOST);
            }
        };
    }

    /** Nachladen im Export: nur Abbruch und Verbindungsverlust; zählen tut der Export selbst. */
    private static SyncListener retryListener(JobContext context) {
        return new SyncListener() {

            @Override
            public void checkpoint() {
                context.checkpoint();
            }

            @Override
            public void connectionLost() {
                context.pause(PauseReason.CONNECTION_LOST);
            }
        };
    }

    private static SyncListener listener(JobContext context) {
        return listener(context, Set.of());
    }

    /**
     * Zählt je Seite einmal: gefunden ist, was die Inventur listet ({@code counted} schon vorher), erledigt jede Seite
     * des Plans. Eine Seite, die der Plan bearbeitet, die Inventur aber nicht listet – gelöscht, gesperrt, verschoben
     * ({@link PageChange.Kind#MISSING}) –, zählt beim Bearbeiten als gefunden. Vorher stand bei jedem Abgleich mit
     * Löschungen mehr erledigt als gefunden da, etwa 265/264 (Angelo 22.11.2026).
     */
    static SyncListener listener(JobContext context, Set<String> counted) {
        Set<String> found = ConcurrentHashMap.newKeySet();
        found.addAll(counted);
        Set<String> done = ConcurrentHashMap.newKeySet();
        return new SyncListener() {

            @Override
            public void inventoryProgress(List<PageMetadataListing.Entry> entries) {
                int fresh = 0;
                for (PageMetadataListing.Entry entry : entries) {
                    if (found.add(entry.page().pageId())) {
                        fresh++;
                    }
                }
                if (fresh > 0) {
                    context.discovered(fresh);
                }
            }

            @Override
            public void inventoried(int pages) {
                context.phase(COMPONENT, "Seiten abrufen");
                context.discovered(pages);
            }

            @Override
            public void inventoried(Inventory inventory) {
                context.phase(COMPONENT, "Seiten abrufen");
                int fresh = 0;
                for (PageMetadataListing.Entry entry : inventory.pages()) {
                    if (found.add(entry.page().pageId())) {
                        fresh++;
                    }
                }
                context.discovered(fresh);
            }

            @Override
            public void pageDone(PageChange change, boolean written, boolean failed) {
                if (!done.add(change.pageId())) {
                    return;
                }
                if (found.add(change.pageId())) {
                    context.discovered(1);
                }
                context.processed(1);
                if (written) {
                    context.written(1);
                }
                if (failed) {
                    context.failed(1);
                }
            }

            @Override
            public void checkpoint() {
                context.checkpoint();
            }

            @Override
            public void connectionLost() {
                context.pause(PauseReason.CONNECTION_LOST);
            }
        };
    }

    private boolean running(String sourceId, String spaceKey) {
        String running = activeBySpace.get(sourceId + "/" + spaceKey);
        return running != null && !finished(running);
    }

    private boolean finished(String jobId) {
        try {
            return jobs.status(jobId).state().terminal();
        } catch (UnknownJobException e) {
            return true;
        }
    }

    private boolean expired(String jobId) {
        try {
            jobs.status(jobId);
            return false;
        } catch (UnknownJobException e) {
            return true;
        }
    }
}
