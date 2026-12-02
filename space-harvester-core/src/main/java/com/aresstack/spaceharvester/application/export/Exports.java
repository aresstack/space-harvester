package com.aresstack.spaceharvester.application.export;

import com.aresstack.spaceharvester.application.convert.ConversionInput;
import com.aresstack.spaceharvester.application.convert.ConversionLimitExceededException;
import com.aresstack.spaceharvester.application.convert.ConvertiblePage;
import com.aresstack.spaceharvester.application.convert.ExportAssetManifest;
import com.aresstack.spaceharvester.application.convert.ExportConverter;
import com.aresstack.spaceharvester.application.convert.ExportConverters;
import com.aresstack.spaceharvester.application.convert.SpaceNames;
import com.aresstack.spaceharvester.application.holdings.HoldingState;
import com.aresstack.spaceharvester.application.holdings.Holdings;
import com.aresstack.spaceharvester.application.holdings.HoldingsCatalog;
import com.aresstack.spaceharvester.application.jobs.JobCancelledException;
import com.aresstack.spaceharvester.application.jobs.JobContext;
import com.aresstack.spaceharvester.application.jobs.JobEvent;
import com.aresstack.spaceharvester.application.jobs.JobFailedException;
import com.aresstack.spaceharvester.application.jobs.JobNotResumableException;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.jobs.JobTask;
import com.aresstack.spaceharvester.application.jobs.JobType;
import com.aresstack.spaceharvester.application.jobs.Jobs;
import com.aresstack.spaceharvester.application.jobs.UnknownJobException;
import com.aresstack.spaceharvester.application.query.CacheGeneration;
import com.aresstack.spaceharvester.application.query.CacheGenerationChangedException;
import com.aresstack.spaceharvester.application.query.CacheState;
import com.aresstack.spaceharvester.application.query.CacheUnavailableException;
import com.aresstack.spaceharvester.application.query.CachedPage;
import com.aresstack.spaceharvester.application.query.ListedPage;
import com.aresstack.spaceharvester.application.query.PageCacheReader;
import com.aresstack.spaceharvester.application.reading.ReadingViewStore;
import com.aresstack.spaceharvester.application.snapshot.PageHeader;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import com.aresstack.spaceharvester.application.sources.UnknownSourceException;
import com.aresstack.spaceharvester.application.sync.SyncUnavailableException;
import com.aresstack.spaceharvester.application.tree.PageTree;
import com.aresstack.spaceharvester.application.tree.PageTreeBuilder;
import com.aresstack.spaceharvester.application.tree.SiblingPosition;
import com.aresstack.spaceharvester.application.tree.TreeEntry;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Startet Exporte eines Space als Auftrag und findet ihre Artefakte. Der Export liest die Seitenliste
 * einer Generation stapelweise, lädt je Seite den Snapshot und schreibt ihn sofort weiter; im Speicher bleiben nur IDs
 * für den Baum.
 *
 * <p>Der Cache ist dabei keine Voraussetzung (ADR 0010): Liegt für den Space keine bestätigte Generation vor oder
 * verlangt der Auftrag Aktualität ({@link ExportRequest#refresh()}), liest der Export den Space zuerst selbst ein
 * ({@link SpaceProvisioning}), im selben Auftrag und auf demselben Ausführungsplatz. Eine vorhandene bestätigte
 * Generation wird sonst wiederverwendet. Raw-First bleibt: exportiert wird immer, was die bestätigte Generation im
 * Cache hält, mit Originalpayload, Revision und Hashes.
 *
 * <p>Jede Anmeldeart nutzt denselben Ablauf; der Export enthält genau die Seiten, die der Auftraggeber lesen darf
 * ({@link ExportRequest#visible()}). Nicht lesbare Seiten erscheinen weder im Artefakt noch im Manifest, in Warnungen
 * oder Zählern. Ein Artefakt ist nur {@code complete}, wenn es aus einer bestätigten Generation stammt und keine
 * lesbare Seite fehlt oder beim Einlesen scheiterte. Ein abgebrochener oder gescheiterter Export veröffentlicht nichts.
 *
 * <p>Mit Startseite ({@link ExportRequest#rootPageId()}) exportiert derselbe Auftrag nur diese Seite und ihre
 * Unterseiten, nach den Elternbeziehungen der Generation im Cache, mit {@link ExportRequest#depth()} nur bis zu dieser
 * Ebene unter ihr ({@code 0}: die Seite allein, wie „Seite exportieren“ im Enterprise AI Client); Daten, Formate, Rechteprüfung und Ergebnis sind
 * dieselben wie beim ganzen Space, die Startseite ist die Wurzel des Baums. Gibt es die Startseite im Space nicht oder
 * darf der Auftraggeber sie nicht lesen, scheitert der Auftrag ({@code ROOT_NOT_FOUND}), ohne zu sagen, welcher Fall
 * vorliegt. Eingelesen wird bei Bedarf trotzdem der ganze Space; die Zähler „gefunden“ und „beschafft“ des Einlesens
 * gelten dann für ihn.
 *
 * <p>Eine Ausgabe aus dem Bestand ({@link ExportRequest#holdingsOnly()}, ADR 0029) liest nur den Seiten-Cache, nie
 * die Quelle, in der aktuellen Generation des Space, wie sie ist: gespeicherte Seiten des Umfangs, veraltete im
 * gespeicherten Stand; nur aus dem Katalog bekannte Seiten fehlen und stehen mit ihrer Zahl in den Warnungen. Ein
 * Teilbaum-Export mit Beschaffung liest ebenfalls nur den Cache, wenn laut Bestand alle Seiten seines Teilbaums
 * gespeichert und aktuell sind.
 *
 * <p>Angefragte Formate (#30) entstehen ganz am Ende aus denselben Seiten: nach dem Raw-First-Artefakt liest jeder
 * {@link ExportConverter} die exportierten Seiten noch einmal einzeln aus dem Cache, in Baumreihenfolge, und prüft
 * dabei, dass jede unverändert ist. Quelldaten und Cache bleiben unberührt.
 *
 * <p>Artefakte leben so lange wie ihr Auftrag ({@code space-harvester.jobs.retention}): {@link #purge()} entfernt
 * beim Start und vor jedem neuen Export Artefakte ohne Auftrag sowie Reste von Läufen, die nie fertig wurden.
 */
public class Exports {

    /** Seiten je Lesestapel. */
    public static final int BATCH_SIZE = 100;
    private volatile java.util.function.BiConsumer<String, String> published = (exportId, owner) -> {
    };

    private static final System.Logger LOG = System.getLogger(Exports.class.getName());
    private static final String COMPONENT = "Exports";

    private final Jobs jobs;
    private final PageCacheReader cache;
    private final ExportArtifactWriter writer;
    private final ExportConverters converters;
    private final SpaceProvisioning provisioning;
    private final HoldingsCatalog holdings;
    private final Clock clock;
    private volatile ImportedAssets collected;
    private volatile ReadingViewStore views;
    private volatile LocalExportSnapshots localExports;
    private volatile com.aresstack.spaceharvester.application.enrichment.PageTextProjector fileTexts =
            snapshot -> Optional.empty();

    public void fileTexts(com.aresstack.spaceharvester.application.enrichment.PageTextProjector fileTexts) {
        this.fileTexts = Objects.requireNonNull(fileTexts, "fileTexts");
    }

    private Optional<String> projectFile(ConvertiblePage page) {
        if (!"file".equals(page.snapshot().payload().nativeFormat())) {
            return Optional.empty();
        }
        try {
            return fileTexts.project(page.snapshot())
                    .map(com.aresstack.spaceharvester.application.enrichment.PageText::text);
        } catch (com.aresstack.spaceharvester.application.assets.DocumentTextException unavailable) {
            return Optional.empty();
        }
    }


    public void localExports(LocalExportSnapshots localExports) {
        this.localExports = Objects.requireNonNull(localExports, "localExports");
    }

    public Exports(Jobs jobs, PageCacheReader cache, ExportArtifactWriter writer, Clock clock) {
        this(jobs, cache, writer, ExportConverters.none(), clock);
    }

    public Exports(Jobs jobs, PageCacheReader cache, ExportArtifactWriter writer, ExportConverters converters,
                   Clock clock) {
        this(jobs, cache, writer, converters, SpaceProvisioning.unavailable(), clock);
    }

    /** @param provisioning liest fehlende oder veraltete Spaces im Exportauftrag ein */
    public Exports(Jobs jobs, PageCacheReader cache, ExportArtifactWriter writer, ExportConverters converters,
                   SpaceProvisioning provisioning, Clock clock) {
        this(jobs, cache, writer, converters, provisioning, HoldingsCatalog.EMPTY, clock);
    }

    /**
     * @param holdings Rohstand des Bestands (ADR 0029): Danach entscheidet ein Teilbaum-Export, ob er die Quelle
     *                 braucht, und eine Ausgabe aus dem Bestand zählt ihre veralteten Seiten
     */
    public Exports(Jobs jobs, PageCacheReader cache, ExportArtifactWriter writer, ExportConverters converters,
                   SpaceProvisioning provisioning, HoldingsCatalog holdings, Clock clock) {
        this.provisioning = Objects.requireNonNull(provisioning, "provisioning");
        this.holdings = Objects.requireNonNull(holdings, "holdings");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.writer = Objects.requireNonNull(writer, "writer");
        this.converters = Objects.requireNonNull(converters, "converters");
        this.clock = Objects.requireNonNull(clock, "clock");
        purgeQuietly();
    }

    /**
     * Bilder, Anhänge und Lese-Ansichten je Seite im Bestand, wie {@link ExportAssetCollection#imported} sie liest: Ihr
     * Stand gehört zum Fingerabdruck einer Ausgabe aus dem Bestand ({@link #startFromHoldings}), damit später
     * beschaffte Dateien eine neue Ausgabe auslösen. {@code null} ohne.
     */
    public void imported(ImportedAssets collected, ReadingViewStore views) {
        this.collected = collected;
        this.views = views;
    }

    /**
     * Das Standardformat eines Exports (Angelo, 17.10.): JSON. REST und Desktop-App fordern es an, wenn niemand ein
     * Format wählt; Markdown, DOCX und PDF sind zusätzlich wählbar. Das Raw-First-Artefakt entsteht immer.
     */
    public static final String DEFAULT_FORMAT = "json";

    /** Verfügbare Formate über das Raw-First-Artefakt hinaus. */
    public List<String> formats() {
        return converters.formats().stream().sorted().toList();
    }

    /**
     * Wie {@link #start(String, String, String, String, List)}, aber nur bis {@code depth} Ebenen unter der Startseite.
     *
     * @param depth {@code 0} für die Startseite allein ohne Unterseiten, {@code null} für alle Ebenen; nur mit
     *              Startseite
     * @throws IllegalArgumentException bei negativer Tiefe oder Tiefe ohne Startseite
     */
    public JobStatus start(String sourceId, String spaceKey, String rootPageId, Integer depth, String owner,
                           List<String> formats) {
        return start(ExportRequest.of(sourceId, spaceKey, owner, formats).withRoot(rootPageId).withDepth(depth));
    }

    /**
     * Nimmt einen Export an, ohne auf ihn zu warten; die Job-ID ist zugleich die Export-ID.
     *
     * @param owner auslösender Client; nur er sieht Auftrag und Artefakt
     * @throws com.aresstack.spaceharvester.application.jobs.JobCapacityExceededException wenn zu viele Aufträge offen
     *                                                                                   sind
     */
    public JobStatus start(String sourceId, String spaceKey, String owner) {
        return start(sourceId, spaceKey, owner, List.of());
    }

    /**
     * Wie {@link #start(String, String, String)}, zusätzlich mit abgeleiteten Dateien in den angefragten Formaten.
     *
     * @param formats Formate aus {@link #formats()}; leer für nur das Raw-First-Artefakt
     * @throws com.aresstack.spaceharvester.application.sources.InvalidQueryException bei einem unbekannten Format,
     *                                                                                 bevor ein Auftrag entsteht
     */
    public JobStatus start(String sourceId, String spaceKey, String owner, List<String> formats) {
        return start(ExportRequest.of(sourceId, spaceKey, owner, formats));
    }

    /**
     * Wie {@link #start(String, String, String, List)}, aber nur für eine Seite und ihre Unterseiten.
     *
     * @param rootPageId Startseite im Space oder {@code null} für den ganzen Space
     * @throws com.aresstack.spaceharvester.application.sources.InvalidQueryException bei einem unbekannten Format,
     *                                                                                 bevor ein Auftrag entsteht
     */
    public JobStatus start(String sourceId, String spaceKey, String rootPageId, String owner, List<String> formats) {
        return start(ExportRequest.of(sourceId, spaceKey, owner, formats).withRoot(rootPageId));
    }

    /**
     * Nimmt einen Export an, ohne auf ihn zu warten; die Job-ID ist zugleich die Export-ID.
     *
     * @throws com.aresstack.spaceharvester.application.sources.InvalidQueryException bei einem unbekannten Format,
     *                                                                                 bevor ein Auftrag entsteht
     * @throws com.aresstack.spaceharvester.application.jobs.JobCapacityExceededException wenn zu viele Aufträge offen
     *                                                                                   sind
     */
    public JobStatus start(ExportRequest request) {
        Objects.requireNonNull(request, "request");
        return start(request, null);
    }

    /**
     * Startet eine Ausgabe aus dem Bestand oder gibt eine fertige zurück (ADR 0029): Das Artefakt eines beendeten
     * Auftrags desselben Auftraggebers wird wiederverwendet, wenn Quelle, Space, Startseite, Tiefe und Formate gleich
     * sind und die Seiten im Bestand denselben Stand haben wie bei seinem Start (Kopfdaten-Version, gespeicherte
     * Version, Elternseite, gesperrt oder veraltet, Titel, Labels und Attribute, gespeicherter Inhalt, dazu Bilder,
     * Anhänge und Lese-Ansicht im Bestand) und der Auftraggeber dieselben Seiten lesen darf. Gilt seine Freigabe nicht
     * mehr ({@link ExportRequest#authorized()}) oder ist der Bestand nicht lesbar, wird nichts wiederverwendet. Sonst wie
     * {@link #start(ExportRequest)}.
     *
     * @throws IllegalArgumentException wenn {@code request} keine Ausgabe aus dem Bestand ist
     * @throws com.aresstack.spaceharvester.application.sources.InvalidQueryException bei einem unbekannten Format
     */
    public JobStatus startFromHoldings(ExportRequest request) {
        Objects.requireNonNull(request, "request");
        if (!request.holdingsOnly()) {
            throw new IllegalArgumentException("Nur eine Ausgabe aus dem Bestand wird wiederverwendet");
        }
        converters.select(request.formats());
        String state = holdingsState(request);
        // Nur bei weiter gültiger Freigabe; sonst läuft der Auftrag und scheitert dort mit ACCESS_REVOKED.
        if (state != null && request.authorized().getAsBoolean()) {
            for (JobStatus job : jobs.list(request.owner(), JobType.EXPORT)) {
                if (job.state() == com.aresstack.spaceharvester.application.jobs.JobState.COMPLETED
                        && state.equals(job.parameter(HOLDINGS_STATE)) && sameOutput(job, request)
                        && writer.find(job.id()).isPresent()) {
                    return job;
                }
            }
        }
        return start(request, state);
    }

    /** Ob ein beendeter Auftrag dieselbe Ausgabe aus dem Bestand ist: gleicher Umfang, gleiche Formate. */
    private static boolean sameOutput(JobStatus job, ExportRequest request) {
        if (!job.sourceId().equals(request.sourceId()) || !request.spaceKey().equals(job.partitionKey())) {
            return false;
        }
        ExportRequest previous = request(job);
        return previous.holdingsOnly() && Objects.equals(previous.rootPageId(), request.rootPageId())
                && Objects.equals(previous.depth(), request.depth())
                && Set.copyOf(previous.formats()).equals(Set.copyOf(request.formats()));
    }

    /**
     * Fingerabdruck des Stands der Seiten einer Ausgabe aus dem Bestand: je Seite des Umfangs Elternseite, ob und in
     * welcher Version ihr Inhalt gespeichert ist, die Version der Kopfdaten und ob sie veraltet ist, dazu gesperrte
     * Seiten; außerdem die Hashes von Kopfdaten und Attributen, der gespeicherte Inhalt, ob der Auftraggeber die
     * Seite lesen darf und was zur gespeicherten Version an Bildern, Anhängen und Lese-Ansicht im Bestand liegt.
     * {@code null}, wenn der Bestand den Space nicht kennt oder nicht lesbar ist; dann wird nichts wiederverwendet.
     */
    private String holdingsState(ExportRequest request) {
        Optional<HoldingsCatalog.Stock> found = holdings.stock(request.sourceId(), request.spaceKey());
        if (found.isEmpty()) {
            return null;
        }
        HoldingsCatalog.Stock stock = found.get();
        Map<String, String> parents = new HashMap<>();
        stock.pages().forEach(page -> parents.put(page.pageId(), page.parentPageId()));
        stock.locked().forEach(page -> parents.putIfAbsent(page.pageId(), page.parentPageId()));
        Set<String> scope = request.rootPageId() == null ? parents.keySet()
                : subtreeOf(parents, request.rootPageId(), request.depth());
        java.util.TreeMap<String, String> entries = Holdings.catalogState(stock, scope);
        // Dazu je Seite, wie der Lauf sie liest: Kopfdaten (Titel, Labels, Attribute), gespeicherter Inhalt und ob der
        // Auftraggeber sie lesen darf. Ändert sich eins davon, entsteht die Ausgabe neu.
        Optional<CacheGeneration> generation = cache.currentGeneration(request.sourceId(), request.spaceKey());
        if (generation.isEmpty()) {
            return null;
        }
        String after = null;
        List<ListedPage> batch;
        try {
            do {
                batch = cache.pages(request.sourceId(), request.spaceKey(), generation.get().id(), after,
                        BATCH_SIZE);
                for (ListedPage listed : batch) {
                    after = listed.pageId();
                    if (scope.contains(listed.pageId())) {
                        PageHeader header = listed.header();
                        entries.merge(listed.pageId(), "\u0000" + header.metadataHash() + "\u0000"
                                + header.attributesHash() + "\u0000" + listed.rawSha256() + "\u0000"
                                + request.visible().test(header) + collected(header), String::concat);
                    }
                }
            } while (batch.size() == BATCH_SIZE);
        } catch (NotReusable e) {
            return null;
        }
        return Holdings.digest(entries);
    }

    /**
     * Was eine Ausgabe aus dem Bestand zur gespeicherten Version der Seite an Bildern, Anhängen und Lese-Ansicht
     * findet, als Text für den Fingerabdruck: Vollständigkeit und je Eintrag Verweis, Status und Inhalts-Hash.
     */
    private String collected(PageHeader header) {
        ImportedAssets directory = collected;
        ReadingViewStore stored = views;
        String version = header.metadata().version();
        StringBuilder state = new StringBuilder();
        try {
            appendCollected(state, header, version, directory, stored);
        } catch (RuntimeException e) {
            // Ohne lesbaren Bestand kein verlässlicher Fingerabdruck: dann nichts wiederverwenden.
            LOG.log(System.Logger.Level.WARNING, "Bestand für eine Ausgabe aus dem Bestand nicht lesbar ({0})",
                    e.getClass().getName());
            throw new NotReusable();
        }
        return state.toString();
    }

    /** Ein Fingerabdruck ist nicht verlässlich bestimmbar; {@link #holdingsState} liefert dann {@code null}. */
    private static final class NotReusable extends RuntimeException {

        NotReusable() {
            super(null, null, false, false);
        }
    }

    private static void appendCollected(StringBuilder state, PageHeader header, String version,
                                        ImportedAssets directory, ReadingViewStore stored) {
        if (directory != null && version != null) {
            directory.find(header.key(), version).ifPresent(manifest -> {
                state.append("\u0000assets\u0001").append(manifest.imagesComplete()).append('\u0001')
                        .append(manifest.documentsComplete());
                for (ExportAssetManifest.Entry entry : manifest.assets()) {
                    state.append('\u0001').append(entry.reference()).append('\u0002').append(entry.attachmentId())
                            .append('\u0002').append(entry.status()).append('\u0002').append(entry.sha256());
                }
            });
        }
        if (stored != null) {
            stored.find(header.key()).filter(view -> Objects.equals(view.version(), version)).ifPresent(view ->
                    state.append("\u0000view\u0001").append(view.rawSha256()).append('\u0001')
                            .append(view.renderedAt()));
        }
    }

    /** @param holdingsState Fingerabdruck des Stands einer Ausgabe aus dem Bestand oder {@code null} */
    private JobStatus start(ExportRequest request, String holdingsState) {
        List<ExportConverter> selected = converters.select(request.formats());
        purgeQuietly();
        writer.requireCapacity();
        java.util.function.Consumer<JobStatus> announce = submitted;
        Map<String, String> parameters = parameters(request);
        if (holdingsState != null) {
            parameters.put(HOLDINGS_STATE, holdingsState);
        }
        if (announce == null) {
            return jobs.submit(JobType.EXPORT, request.sourceId(), request.spaceKey(), request.rootPageId(),
                    request.owner(), parameters, new ExportTask(request, selected));
        }
        parameters.put(FOLLOW_UPS, ANNOUNCED);
        // Die Folgeaufträge entstehen, bevor der Export starten kann: sonst könnte ein schneller Export schon
        // veröffentlichen, ehe es sie gibt.
        return jobs.submit(JobType.EXPORT, request.sourceId(), request.spaceKey(), request.rootPageId(),
                request.owner(), parameters, new ExportTask(request, selected), announce);
    }

    /**
     * Angabe am Export: seine Folgeaufträge (Bilder, Anhänge) wurden schon beim Start angelegt ({@link #onSubmitted});
     * fehlen sie beim Veröffentlichen, hat der Benutzer sie gelöscht und will nur den Text.
     */
    public static final String FOLLOW_UPS = "follow-ups";
    /** Wert von {@link #FOLLOW_UPS}. */
    public static final String ANNOUNCED = "announced";

    private volatile java.util.function.Consumer<JobStatus> submitted;

    /**
     * Folgeaufträge schon beim Start eines Exports anlegen, etwa Bilder und Anhänge im Zustand „Wartet auf Text“
     * (Angelo 11.11.2026); sie starten, sobald der Datenbestand veröffentlicht ist ({@link #onPublished}). Ein Fehler
     * darin lässt den Export nie scheitern.
     *
     * @param listener bekommt den eben angenommenen Export
     */
    public void onSubmitted(java.util.function.Consumer<JobStatus> listener) {
        this.submitted = Objects.requireNonNull(listener, "listener");
    }

    /** Wiederanlauf-Angabe: Ebenen unter der Startseite ({@link ExportRequest#depth()}). */
    static final String DEPTH = "depth";
    /** Wiederanlauf-Angabe: vorher gegen die Quelle abgleichen ({@link ExportRequest#refresh()}). */
    static final String REFRESH = "refresh";
    /** Wiederanlauf-Angabe: abgeleitete Formate, durch Komma getrennt ({@link ExportRequest#formats()}). */
    static final String FORMATS = "formats";
    /** Angabe am Auftrag: Ausgabe aus dem Bestand ({@link ExportRequest#holdingsOnly()}), nur der Cache. */
    public static final String HOLDINGS = com.aresstack.spaceharvester.application.jobs.JobLifecycleState.HOLDINGS;
    /** Angabe an einer Ausgabe aus dem Bestand: Fingerabdruck des Stands ihrer Seiten beim Start. */
    static final String HOLDINGS_STATE = "holdings-state";

    /** Was ein Wiederanlauf braucht, um denselben Umfang zu bearbeiten ({@link JobStatus#parameters()}). */
    static Map<String, String> parameters(ExportRequest request) {
        Map<String, String> parameters = new java.util.TreeMap<>();
        if (request.depth() != null) {
            parameters.put(DEPTH, request.depth().toString());
        }
        if (request.refresh()) {
            parameters.put(REFRESH, "true");
        }
        if (!request.formats().isEmpty()) {
            parameters.put(FORMATS, String.join(",", request.formats()));
        }
        if (request.holdingsOnly()) {
            parameters.put(HOLDINGS, "true");
        }
        return parameters;
    }

    /**
     * Derselbe Auftrag wie beim Start, aus den abgelegten Angaben; Lese- und Exportprüfung wie bei
     * {@link ExportRequest#of}, bis {@code access} sie erneuert.
     */
    static ExportRequest request(JobStatus status) {
        String formats = status.parameter(FORMATS);
        String depth = status.parameter(DEPTH);
        return ExportRequest.of(status.sourceId(), status.partitionKey(), status.owner(),
                        formats == null || formats.isBlank() ? List.of() : List.of(formats.split(",")))
                .withRefresh(Boolean.parseBoolean(status.parameter(REFRESH)))
                .withHoldingsOnly(Boolean.parseBoolean(status.parameter(HOLDINGS)))
                .withRoot(status.rootPageId())
                .withDepth(status.rootPageId() == null || depth == null ? null : Integer.valueOf(depth));
    }

    /** Die Arbeit eines Exports; trägt ihren Auftrag, damit Fortsetzen den Zugang des Aufrufers erneuern kann. */
    private final class ExportTask implements JobTask {

        private final ExportRequest request;
        private final List<ExportConverter> selected;
        /** Nur „Nur Fehler neu versuchen“: die Seiten, die nachzuladen sind; sonst {@code null}. */
        private final Set<String> retry;
        /** Nur „Neu erzwingen“: auch unveränderte Seiten neu laden. */
        private final boolean reloadAll;
        /** Bilder- und Anhängeaufträge, die gerade anhalten; der Lauf ersetzt das Artefakt erst, wenn sie stehen. */
        private final List<String> stopping;

        ExportTask(ExportRequest request, List<ExportConverter> selected) {
            this(request, selected, null, false, List.of());
        }

        ExportTask(ExportRequest request, List<ExportConverter> selected, Set<String> retry, boolean reloadAll,
                   List<String> stopping) {
            this.request = request;
            this.selected = selected;
            this.retry = retry == null ? null : Set.copyOf(retry);
            this.reloadAll = reloadAll;
            this.stopping = List.copyOf(stopping);
        }

        @Override
        public java.util.concurrent.CompletionStage<Void> start(JobContext context) {
            return JobTask.blocking(running -> {
                awaitStopped(running, request.owner(), stopping);
                export(running, request, selected, retry, reloadAll);
            }).start(context);
        }
    }

    /**
     * „Neu erzwingen“ für den eigenen beendeten Export im selben Eintrag (ADR 0025): liest den ganzen Umfang neu von
     * der Quelle, auch unveränderte Seiten, in eine neue Generation, die den bisherigen Stand erst nach dem Lauf
     * ersetzt; jede Seite behält ihren bisherigen Stand, bis ihre neue Fassung da ist. Danach ersetzt das neue
     * Artefakt das bisherige; scheitert oder endet der Lauf vorher, bleibt alles Bisherige.
     *
     * @param access erneuert Lese- und Exportprüfung mit dem aktuellen Zugang des Aufrufers
     * @throws com.aresstack.spaceharvester.application.jobs.UnknownJobException      wenn es keinen eigenen Export mit
     *                                                                               dieser ID gibt
     * @throws JobNotResumableException wenn der Export noch wartet oder läuft; laufende Bilder- und Anhängeaufträge
     *                                  hält der Aufruf an und setzt sie danach fort
     * @throws ExportStorageFullException                                             wenn die Exportablage voll ist
     */
    public JobStatus forceRefresh(String exportId, String owner,
                                  java.util.function.UnaryOperator<ExportRequest> access) {
        Objects.requireNonNull(access, "access");
        JobStatus status = jobs.status(exportId, owner);
        if (status.type() != JobType.EXPORT) {
            throw new UnknownJobException(exportId);
        }
        if (Boolean.parseBoolean(status.parameter(HOLDINGS))) {
            throw new JobNotResumableException(exportId, "eine Ausgabe aus dem Bestand liest die Quelle nicht");
        }
        if (!status.state().terminal()) {
            throw new JobNotResumableException(exportId, "der Export wartet oder läuft noch");
        }
        purgeQuietly();
        writer.requireCapacity();
        ExportRequest request = access.apply(request(status)).withRefresh(true);
        // Erst prüfen, ob der Lauf angenommen wird: sonst hielten Bilder und Anhänge umsonst an.
        jobs.requireRerunnable(exportId, owner);
        return jobs.rerun(exportId, owner, new ExportTask(request, converters.select(request.formats()), null,
                true, pauseFollowUps(exportId, owner)));
    }

    /**
     * Hält die laufenden Bilder- und Anhängeaufträge dieses Exports an, damit ↻ und ⟲ immer gehen (ADR 0025): Das
     * Artefakt wird ersetzt, und ein laufender Auftrag liest es gerade. Nach dem Lauf laufen sie im selben Eintrag neu
     * ({@link #onPublished}); was sie schon abgelegt haben, kommt dann aus dem Speicher. Wartende bleiben, wie sie
     * sind, und starten beim Veröffentlichen.
     *
     * @return die angehaltenen Aufträge; der Lauf wartet, bis sie stehen
     */
    private List<String> pauseFollowUps(String exportId, String owner) {
        List<String> stopping = new ArrayList<>();
        for (JobType type : List.of(JobType.ASSETS, JobType.ATTACHMENTS)) {
            for (JobStatus job : jobs.list(owner, type)) {
                if (exportId.equals(job.parameter(ExportAssetCollection.EXPORT_ID)) && !job.state().terminal()
                        && job.stage() != com.aresstack.spaceharvester.application.jobs.JobStage.AWAITING) {
                    try {
                        jobs.pause(job.id(), owner);
                        stopping.add(job.id());
                    } catch (UnknownJobException e) {
                        // gerade gelöscht: hält nichts auf
                    }
                }
            }
        }
        return stopping;
    }

    /** Wartet, bis die angehaltenen Folgeaufträge stehen; ein Abbruch des Exports greift dabei jederzeit. */
    private void awaitStopped(JobContext context, String owner, List<String> stopping) {
        if (stopping.isEmpty()) {
            return;
        }
        context.phase(COMPONENT, "Bilder und Anhänge anhalten");
        for (String jobId : stopping) {
            while (true) {
                context.checkpoint();
                try {
                    // Auch eine nach der Anhaltefrist abgekoppelte Arbeit muss geendet haben, sonst liest sie noch.
                    jobs.awaitSettled(jobId, owner, STOP_CHECK);
                    break;
                } catch (java.util.concurrent.TimeoutException e) {
                    // weiter warten und auf Abbruch prüfen
                } catch (UnknownJobException e) {
                    break;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new JobCancelledException(context.jobId());
                }
            }
        }
    }

    /** Wie lange {@link #awaitStopped} am Stück wartet, bevor es wieder auf einen Abbruch prüft. */
    private static final java.time.Duration STOP_CHECK = java.time.Duration.ofMillis(500);

    /**
     * „Nur Fehler neu versuchen“ für den eigenen Export im selben Eintrag (ADR 0025): lädt nur die Seiten nach, die
     * beim letzten Lauf scheiterten ({@link ExportArtifactWriter#retryPages}), ohne neue Inventur, und ersetzt danach
     * das Artefakt; scheitert der Lauf, bleibt das bisherige. Lesbarkeit und Umfang werden für jede Seite an ihren
     * frischen Kopfdaten neu geprüft. Ohne bestätigte Generation liest der Lauf wie beim Fortsetzen ein.
     *
     * @param access erneuert Lese- und Exportprüfung mit dem aktuellen Zugang des Aufrufers
     * @throws com.aresstack.spaceharvester.application.jobs.UnknownJobException      wenn es keinen eigenen Export mit
     *                                                                               dieser ID gibt
     * @throws JobNotResumableException wenn der Export noch läuft oder nicht fertig ist; laufende Bilder- und
     *                                  Anhängeaufträge hält der Aufruf an und setzt sie danach fort
     * @throws ExportStorageFullException                                             wenn die Exportablage voll ist
     */
    public JobStatus retryFailed(String exportId, String owner,
                                 java.util.function.UnaryOperator<ExportRequest> access) {
        Objects.requireNonNull(access, "access");
        JobStatus status = jobs.status(exportId, owner);
        if (status.type() != JobType.EXPORT) {
            throw new UnknownJobException(exportId);
        }
        if (status.state() != com.aresstack.spaceharvester.application.jobs.JobState.COMPLETED) {
            throw new JobNotResumableException(exportId, status.state().terminal()
                    ? "der Export ist nicht fertig geworden; Fortsetzen holt den Rest"
                    : "der Export wartet oder läuft noch");
        }
        purgeQuietly();
        writer.requireCapacity();
        Set<String> pageIds = writer.retryPages(exportId).orElse(Set.of());
        ExportRequest request = access.apply(request(status));
        jobs.requireRerunnable(exportId, owner);
        return jobs.rerun(exportId, owner, new ExportTask(request, converters.select(request.formats()), pageIds,
                false, pauseFollowUps(exportId, owner)));
    }

    /**
     * Setzt den eigenen angehaltenen, gescheiterten oder abgebrochenen Export im selben Auftrag fort
     * ({@link Jobs#resume}, ADR 0025): das Einlesen holt nur, was noch fehlt, und das Artefakt entsteht neu. Nach einem
     * Neustart läuft derselbe Eintrag mit denselben Angaben (Startseite, Tiefe, Formate, Aktualität) neu
     * ({@link Jobs#rerun}).
     *
     * @throws com.aresstack.spaceharvester.application.jobs.UnknownJobException      wenn es keinen eigenen Export mit
     *                                                                               dieser ID gibt
     * @throws com.aresstack.spaceharvester.application.jobs.JobNotResumableException wie {@link Jobs#resume}
     * @throws ExportStorageFullException                                             wenn die Exportablage voll ist
     */
    public JobStatus resume(String exportId, String owner) {
        return resume(exportId, owner, java.util.function.UnaryOperator.identity());
    }

    /**
     * Wie {@link #resume(String, String)}; {@code access} erneuert vorher Lese- und Exportprüfung des Auftrags mit dem
     * aktuellen Zugang des Aufrufers (etwa einem neuen Token), statt den vom Start weiterzuverwenden.
     */
    public JobStatus resume(String exportId, String owner, java.util.function.UnaryOperator<ExportRequest> access) {
        Objects.requireNonNull(access, "access");
        JobStatus status = jobs.status(exportId, owner);
        if (status.type() != JobType.EXPORT) {
            throw new com.aresstack.spaceharvester.application.jobs.UnknownJobException(exportId);
        }
        purgeQuietly();
        writer.requireCapacity();
        if (!jobs.resumable(exportId, owner)) {
            if (!Jobs.resumableState(status.state())) {
                throw new JobNotResumableException(exportId, status.state().terminal() ? "der Export ist fertig"
                        : "der Export wartet oder läuft noch");
            }
            // Nach einem Neustart: derselbe Eintrag mit derselben Arbeit aus den abgelegten Angaben.
            ExportRequest request = access.apply(request(status));
            return jobs.rerun(exportId, owner, new ExportTask(request, converters.select(request.formats())));
        }
        // Ein angehaltenes Nachladen oder Neu-Erzwingen setzt als solches fort, nicht als gewöhnlicher Lauf.
        return jobs.resume(exportId, owner, task -> task instanceof ExportTask export
                ? new ExportTask(access.apply(export.request), export.selected, export.retry, export.reloadAll,
                        export.stopping)
                : task);
    }

    /**
     * Das veröffentlichte Artefakt des eigenen Exports oder leer, solange es keines gibt.
     *
     * @throws com.aresstack.spaceharvester.application.jobs.UnknownJobException wenn es keinen Export mit dieser ID für
     *                                                                           diesen Client gibt
     */
    public Optional<ExportArtifact> artifact(String exportId, String owner) {
        JobStatus status = jobs.status(exportId, owner);
        if (status.type() != JobType.EXPORT) {
            return Optional.empty();
        }
        return writer.find(exportId);
    }

    /**
     * Die Seiten-IDs des veröffentlichten Artefakts des eigenen Exports, damit vor jeder Auslieferung die Leserechte
     * je Seite geprüft werden können.
     *
     * @return leer, solange es kein Artefakt gibt
     * @throws com.aresstack.spaceharvester.application.jobs.UnknownJobException wenn es keinen Export mit dieser ID für
     *                                                                           diesen Client gibt
     */
    public Optional<List<String>> pageIds(String exportId, String owner) {
        if (jobs.status(exportId, owner).type() != JobType.EXPORT) {
            return Optional.empty();
        }
        return writer.pageIds(exportId);
    }

    /**
     * Eine Datei des veröffentlichten Artefakts des eigenen Exports.
     *
     * @return leer, solange es kein Artefakt oder keine Datei dieses Namens gibt
     * @throws com.aresstack.spaceharvester.application.jobs.UnknownJobException wenn es keinen Export mit dieser ID für
     *                                                                           diesen Client gibt
     */
    public Optional<InputStream> artifactFile(String exportId, String owner, String name) {
        if (jobs.status(exportId, owner).type() != JobType.EXPORT) {
            return Optional.empty();
        }
        return writer.open(exportId, name);
    }

    /**
     * Entfernt veröffentlichte Artefakte, deren Auftrag nicht mehr existiert (nach Ablauf der Aufbewahrung oder
     * Verlust der Job-Ablage), und Artefakte im Entstehen, deren Auftrag nicht mehr läuft (Abbruch des Dienstes). Ein
     * Artefakt eines laufenden oder wartenden Exports bleibt immer.
     *
     * @return Anzahl entfernter Artefakte
     */
    public int purge() {
        jobs.purgeExpired();
        int removed = 0;
        for (String exportId : writer.published()) {
            if (!exportJob(exportId)) {
                writer.delete(exportId);
                removed++;
            }
        }
        for (String exportId : writer.unpublished()) {
            if (!running(exportId)) {
                writer.discard(exportId);
                removed++;
            }
        }
        return removed;
    }

    /** Aufräumen darf keinen Export verhindern; was liegen bleibt, entfernt der nächste Lauf. */
    private void purgeQuietly() {
        try {
            purge();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Alte Exportartefakte nicht vollständig entfernt: {0}",
                    e.getClass().getSimpleName());
        }
    }

    private boolean exportJob(String exportId) {
        try {
            return jobs.status(exportId).type() == JobType.EXPORT;
        } catch (UnknownJobException e) {
            return false;
        }
    }

    private boolean running(String exportId) {
        try {
            JobStatus status = jobs.status(exportId);
            return status.type() == JobType.EXPORT && !status.state().terminal();
        } catch (UnknownJobException e) {
            return false;
        }
    }

    private void export(JobContext context, ExportRequest request, List<ExportConverter> selected,
                        Set<String> retry, boolean reloadAll) {
        try {
            requireAuthorized(request);
            // Eine Ausgabe aus dem Bestand liest nie die Quelle, auch nicht bei „Nur Fehler neu versuchen“.
            Prepared prepared = request.holdingsOnly() ? fromHoldings(context, request)
                    : retry != null ? prepareRetry(context, request, retry)
                    : prepare(context, request, reloadAll);
            exportGeneration(context, request, prepared, selected);
        } catch (UnknownSourceException e) {
            throw new JobFailedException("UNKNOWN_SOURCE", "Die Quelle " + request.sourceId()
                    + " ist nicht konfiguriert", e);
        } catch (SyncUnavailableException e) {
            throw new JobFailedException("PROVISIONING_UNAVAILABLE", "Der Space kann nicht von der Quelle "
                    + "eingelesen werden, weil Cache-Speicher oder Inhaltsabruf nicht angebunden sind", e);
        } catch (CacheUnavailableException e) {
            throw new JobFailedException("CACHE_UNAVAILABLE", "Der Seitencache ist nicht lesbar", e);
        } catch (CacheGenerationChangedException e) {
            throw new JobFailedException("GENERATION_CHANGED",
                    "Die Cache-Generation wurde während des Exports ersetzt; bitte neu starten", e);
        } catch (ExportStorageFullException e) {
            throw new JobFailedException("EXPORT_STORAGE_FULL", e.getMessage(), e);
        }
    }

    /**
     * Die Freigabe des Auftraggebers muss über den ganzen Auftrag gelten; ein abgelaufenes oder entzogenes Recht wird
     * nie durch das Erntekonto ersetzt, der Export scheitert dann ohne Artefakt.
     */
    private static void requireAuthorized(ExportRequest request) {
        if (!request.authorized().getAsBoolean()) {
            throw new JobFailedException("ACCESS_REVOKED", "Die Freigabe für den Export dieses Space gilt nicht mehr "
                    + "(Recht entzogen oder Anmeldung abgelaufen); es entstand kein Export");
        }
    }

    /**
     * Bestand für den Export: wiederverwendet oder im Auftrag eingelesen.
     *
     * @param unrefreshed Seiten, deren Abruf beim Einlesen scheiterte; nur intern, nach außen zählen nur lesbare
     */
    /**
     * @param counted   ob das Einlesen die lesbaren Seiten schon als gefunden und beschafft gezählt hat
     * @param unchecked nur beim Nachladen: zuvor gescheiterte Seiten, deren Kopfdaten die Quelle nicht lieferte; sie
     *                  waren für den Auftraggeber schon lesbar und zählen weiter als gescheitert
     */
    private record Prepared(Instant startedAt, CacheGeneration generation, List<PageHeader> unrefreshed,
                            List<String> warnings, boolean counted, Set<String> unchecked, Set<String> dropped) {

        Prepared(Instant startedAt, CacheGeneration generation, List<PageHeader> unrefreshed, List<String> warnings,
                 boolean counted) {
            this(startedAt, generation, unrefreshed, warnings, counted, Set.of(), Set.of());
        }
    }

    /**
     * Bestand für „Nur Fehler neu versuchen“: lädt nur die Seiten nach, ohne Inventur, auf der bestätigten Generation
     * ({@link SpaceProvisioning#retry}); geht das nicht (kein Einlesen angebunden, keine bestätigte Generation), wie
     * {@link #prepare}.
     */
    private Prepared prepareRetry(JobContext context, ExportRequest request, Set<String> pageIds) {
        if (!provisioning.available() || cache.currentGeneration(request.sourceId(), request.spaceKey()).isEmpty()) {
            return prepare(context, request);
        }
        Instant startedAt = clock.instant();
        context.phase(COMPONENT, "Fehlgeschlagene Seiten nachladen");
        // Nur Seiten, die der Auftraggeber im letzten Ergebnis schon als gescheitert sah: die Zahl verrät nichts Neues.
        context.record(JobEvent.Draft.info(COMPONENT, pageIds.size() + " gescheiterte Seiten werden gezielt "
                + "nachgeladen, ohne neue Inventur"));
        SpaceProvisioning.Retried retried = provisioning.retry(new ProvisioningContext(context), request.sourceId(),
                request.spaceKey(), pageIds, request.visible());
        context.checkpoint();
        if (!retried.done()) {
            return prepare(context, request);
        }
        CacheGeneration generation = cache.currentGeneration(request.sourceId(), request.spaceKey())
                .orElseThrow(() -> new JobFailedException("SYNC_INCOMPLETE", "Nach dem Nachladen liegt für Space "
                        + request.spaceKey() + " der Quelle " + request.sourceId() + " keine Generation vor"));
        return new Prepared(startedAt, generation, retried.failedPages(), List.of(), false, retried.unchecked(),
                retried.dropped());
    }

    /**
     * Sorgt für eine Generation, aus der exportiert wird: eine vorhandene bestätigte, wenn keine Aktualität verlangt
     * ist, sonst eine im Auftrag neu eingelesene. Scheitert das Einlesen ohne bestätigte Generation, gibt es nur dann
     * einen (unvollständigen) Export aus dem bisherigen Bestand, wenn keine Aktualität verlangt war.
     */
    private Prepared prepare(JobContext context, ExportRequest request) {
        return prepare(context, request, false);
    }

    /** @param reloadAll „Neu erzwingen“: auch unveränderte Seiten neu laden */
    private Prepared prepare(JobContext context, ExportRequest request, boolean reloadAll) {
        context.phase(COMPONENT, "Bestand prüfen");
        Instant startedAt = clock.instant();
        String sourceId = request.sourceId();
        String spaceKey = request.spaceKey();
        Optional<CacheGeneration> current = cache.currentGeneration(sourceId, spaceKey);
        // Fehlen der Generation Inhalte (nur katalogisiert oder veraltet, etwa nach einem Teilbaum-Export), ist sie
        // nicht CONFIRMED, und der Export liest neu ein; geladene Seiten bleiben dabei liegen (ADR 0025). Ein Teilbaum
        // braucht nur seine eigenen Seiten (ADR 0029).
        boolean reusable = current.filter(generation -> generation.state() == CacheState.CONFIRMED).isPresent();
        if (reusable && !request.refresh()) {
            context.record(JobEvent.Draft.info(COMPONENT, "Bestätigte Generation " + current.get().id()
                    + " wird wiederverwendet"));
            return new Prepared(startedAt, current.get(), List.of(), List.of(), false);
        }
        if (current.isPresent() && !request.refresh() && held(request)) {
            context.record(JobEvent.Draft.info(COMPONENT, "Alle Seiten des Teilbaums sind gespeichert und aktuell; "
                    + "Generation " + current.get().id() + " wird ohne Einlesen gelesen"));
            return new Prepared(startedAt, current.get(), List.of(), List.of(), false);
        }
        if (!provisioning.available()) {
            if (current.isEmpty() || request.refresh()) {
                throw new SyncUnavailableException("kein Einlesen");
            }
            return new Prepared(startedAt, current.get(), List.of(), List.of(), false);
        }
        if (request.refresh() && !reloadAll && request.rootPageId() != null && current.isPresent()) {
            Optional<Prepared> caughtUp = catchUpSubtree(context, request, startedAt);
            if (caughtUp.isPresent()) {
                return caughtUp.get();
            }
        }
        List<String> warnings = new ArrayList<>();
        context.phase(COMPONENT, "Einlesen");
        String what = request.rootPageId() == null ? "der Space wird" : "der Teilbaum wird";
        context.record(JobEvent.Draft.info(COMPONENT, (current.isEmpty() ? "Kein Bestand im Cache; "
                : reloadAll ? "Neu erzwingen; "
                : request.refresh() ? "Aktueller Stand verlangt; "
                : "Bestand nicht bestätigt (" + current.get().state() + "); ") + what + " von der Quelle eingelesen"));
        // Mit Startseite lädt das Einlesen nur deren Teilbaum; der übrige Space kommt nur mit Kopfdaten in den Katalog.
        SpaceProvisioning.Provisioned provisioned = provisioning.provisionScoped(
                new ProvisioningContext(context), sourceId, spaceKey, headers -> counted(request, headers),
                request.rootPageId() == null ? null : headers -> inSubtree(request, headers), reloadAll);
        context.checkpoint();
        if (!provisioned.confirmed()) {
            if (current.isEmpty() || request.refresh()) {
                throw new JobFailedException("SYNC_INCOMPLETE", "Space " + spaceKey + " der Quelle " + sourceId
                        + " ließ sich nicht vollständig einlesen (Inventur abgebrochen oder widersprüchlich); "
                        + "es entstand kein Export");
            }
            warnings.add("Neues Einlesen ohne bestätigte Generation; exportiert wird der bisherige Bestand");
        }
        if (provisioned.superseded()) {
            warnings.add("Ein gleichzeitiger Abgleich hat zuerst bestätigt; exportiert wird dessen Generation");
        }
        CacheGeneration generation = cache.currentGeneration(sourceId, spaceKey).orElseThrow(() ->
                new JobFailedException("SYNC_INCOMPLETE", "Nach dem Einlesen liegt für Space " + spaceKey
                        + " der Quelle " + sourceId + " keine Generation vor"));
        return new Prepared(startedAt, generation, provisioned.failedPages(), warnings, true);
    }

    /**
     * „Änderungen nachholen“ ab einer Seite ohne Inventur des ganzen Space (Angelo 02.12.2026: bei wenigen Seiten stand
     * der Export lange ohne Zähler auf „Läuft“ und Bilder und Anhänge auf „Wartet auf Text“, weil vorher alle Seiten
     * des Space mit Kopfdaten gelistet wurden). Erst die Änderungssuche seit der bestätigten Generation
     * ({@link SpaceProvisioning#catchUp}), dann lädt der Auftrag gezielt die Seiten des Teilbaums nach, die danach nicht
     * gespeichert und aktuell sind ({@link SpaceProvisioning#retry}), etwa neue oder veraltete.
     *
     * @return leer, wenn das nicht geht (keine Änderungssuche, keine bestätigte Generation, Teilbaum laut Bestand
     *         unbekannt, Nachladen nicht möglich); dann liest der Export wie bisher ein
     */
    private Optional<Prepared> catchUpSubtree(JobContext context, ExportRequest request, Instant startedAt) {
        String sourceId = request.sourceId();
        String spaceKey = request.spaceKey();
        if (!provisioning.catchesUp(sourceId)) {
            return Optional.empty();
        }
        context.phase(COMPONENT, "Änderungssuche");
        SpaceProvisioning.Provisioned caught = provisioning.catchUp(new ProvisioningContext(context), sourceId,
                spaceKey);
        context.checkpoint();
        if (!caught.confirmed()) {
            return Optional.empty();
        }
        Optional<Set<String>> unheld = unheld(request);
        if (unheld.isEmpty()) {
            return Optional.empty();
        }
        List<PageHeader> failed = new ArrayList<>(caught.failedPages());
        Set<String> unchecked = Set.of();
        Set<String> dropped = Set.of();
        if (!unheld.get().isEmpty()) {
            context.phase(COMPONENT, "Seiten des Teilbaums laden");
            SpaceProvisioning.Retried loaded = provisioning.retry(new ProvisioningContext(context), sourceId,
                    spaceKey, unheld.get(), request.visible());
            context.checkpoint();
            if (!loaded.done()) {
                return Optional.empty();
            }
            // Was das gezielte Laden erneut versucht hat, zählt nach seinem Ausgang, nicht nach der Änderungssuche.
            Set<String> retried = unheld.get();
            failed.removeIf(header -> retried.contains(header.key().pageId()));
            failed.addAll(loaded.failedPages());
            unchecked = loaded.unchecked();
            dropped = loaded.dropped();
        }
        Optional<CacheGeneration> generation = cache.currentGeneration(sourceId, spaceKey);
        if (generation.isEmpty()) {
            return Optional.empty();
        }
        context.record(JobEvent.Draft.info(COMPONENT, "Aktueller Stand verlangt; Änderungen seit dem letzten Stand "
                + "nachgeholt, der Teilbaum wird ohne Inventur des ganzen Space gelesen"));
        return Optional.of(new Prepared(startedAt, generation.get(), failed, List.of(), false, unchecked, dropped));
    }

    /**
     * Bestand für eine Ausgabe aus dem Bestand (ADR 0029): die aktuelle Generation des Space, wie sie ist, ohne
     * Einlesen und ohne Zugriff auf die Quelle.
     */
    private Prepared fromHoldings(JobContext context, ExportRequest request) {
        context.phase(COMPONENT, "Bestand prüfen");
        Instant startedAt = clock.instant();
        CacheGeneration generation = cache.currentGeneration(request.sourceId(), request.spaceKey())
                .orElseThrow(() -> new JobFailedException("NO_HOLDINGS", "Für Space " + request.spaceKey()
                        + " der Quelle " + request.sourceId() + " liegt nichts im Bestand; es entstand keine "
                        + "Ausgabe"));
        context.record(JobEvent.Draft.info(COMPONENT, "Ausgabe aus dem Bestand: Generation " + generation.id()
                + " wird gelesen, die Quelle nicht"));
        return new Prepared(startedAt, generation, List.of(), List.of(), false);
    }

    private void exportGeneration(JobContext context, ExportRequest request, Prepared prepared,
                                  List<ExportConverter> selected) {
        String sourceId = request.sourceId();
        String spaceKey = request.spaceKey();
        Instant startedAt = prepared.startedAt();
        CacheGeneration generation = prepared.generation();
        ExportScope scope = new ExportScope(sourceId, spaceKey, generation, request.rootPageId());
        // Nur bei einer Startseite: sie und ihre Unterseiten, lesbar oder nicht; was nicht lesbar ist, fällt unten weg.
        Set<String> subtree = request.rootPageId() == null ? null : subtree(context, request, prepared);
        List<TreeEntry> entries = new ArrayList<>();
        List<PageFailure> failures = new ArrayList<>();
        Map<String, ListedPage> exported = new HashMap<>();
        List<String> localWarnings = new ArrayList<>();
        Set<String> incompleteLocal = new HashSet<>();
        Map<String, Long> positions = new HashMap<>();
        Set<String> hidden = new HashSet<>();
        // Nur lesbare gescheiterte Seiten zählen, auch solche, die nie in den Cache kamen und deshalb in keiner
        // Seitenliste stehen.
        List<PageHeader> failedVisible = prepared.unrefreshed().stream()
                .filter(header -> subtree == null || subtree.contains(header.key().pageId()))
                .filter(request.visible()).toList();
        Set<String> failedIds = new HashSet<>();
        failedVisible.forEach(header -> failedIds.add(header.key().pageId()));
        // Zuvor gescheitert und jetzt nicht nachprüfbar: bleiben „nicht abgerufen“ wie Seiten, deren Abruf scheiterte.
        Set<String> unfetched = new java.util.TreeSet<>(failedIds);
        unfetched.addAll(prepared.unchecked());
        failedIds.addAll(prepared.unchecked());
        // Nur bei einer Ausgabe aus dem Bestand: Seiten des Umfangs, die nur der Katalog kennt, und die Zustände des
        // Bestands, um veraltete Seiten zu zählen.
        int notHeld = 0;
        int outdated = 0;
        Map<String, HoldingState> states = request.holdingsOnly() ? states(request) : Map.of();
        context.phase(COMPONENT, "Seiten exportieren");
        // Ein schon veröffentlichtes Artefakt (Nachladen) bleibt sichtbar, bis das neue fertig ist.
        boolean replacing = writer.find(context.jobId()).isPresent();
        try (ExportArtifactWriter.Session session = replacing ? writer.replace(context.jobId(), scope)
                : writer.begin(context.jobId(), scope)) {
            String after = null;
            List<ListedPage> batch;
            do {
                context.checkpoint();
                batch = cache.pages(sourceId, spaceKey, generation.id(), after, BATCH_SIZE);
                for (ListedPage listed : batch) {
                    context.checkpoint();
                    if (after != null && listed.pageId().compareTo(after) <= 0) {
                        throw new JobFailedException("INCONSISTENT_READ", "Seitenliste des Cache ist nicht "
                                + "aufsteigend sortiert (Seite " + listed.pageId() + ")");
                    }
                    after = listed.pageId();
                    if (subtree != null && !subtree.contains(listed.pageId())) {
                        // Außerhalb des Teilbaums: gehört nicht zu diesem Export.
                        continue;
                    }
                    if (prepared.dropped().contains(listed.pageId())) {
                        // Beim Nachladen nicht mehr in der Quelle, nicht mehr lesbar oder verschoben: der alte Stand
                        // im Cache gehört nicht mehr ins Ergebnis, wird aber weder genannt noch gezählt.
                        hidden.add(listed.pageId());
                        continue;
                    }
                    if (!request.visible().test(listed.header())) {
                        // Nicht lesbar: gehört nicht zur Sicht des Auftraggebers. Weder Artefakt, Manifest, Warnung
                        // noch Zähler verraten, dass es die Seite gibt.
                        hidden.add(listed.pageId());
                        continue;
                    }
                    if (request.holdingsOnly() && listed.rawSha256() == null) {
                        // Nur aus dem Katalog bekannt: gehört zum Umfang, liegt aber nicht im Bestand. Die Ausgabe
                        // nennt nur die Zahl und lädt nichts nach.
                        notHeld++;
                        context.discovered(1);
                        context.processed(1);
                        continue;
                    }
                    if (!prepared.counted()) {
                        context.discovered(1);
                    }
                    failedIds.remove(listed.pageId());
                    PageFailure failure = exportPage(session, listed, generation, positions, exported,
                            request.holdingsOnly(), localWarnings, incompleteLocal);
                    if (!prepared.counted()) {
                        context.processed(1);
                    }
                    if (failure == null) {
                        // Die Startseite ist die Wurzel des Teilbaums; ihre Elternseite gehört nicht zum Export.
                        entries.add(new TreeEntry(listed.pageId(), listed.pageId().equals(request.rootPageId())
                                ? null : listed.parentPageId(), positions.get(listed.pageId()),
                                listed.header().metadata().title()));
                        if (states.get(listed.pageId()) == HoldingState.OUTDATED) {
                            outdated++;
                        }
                        context.written(1);
                    } else {
                        failures.add(failure);
                        context.failed(1);
                    }
                }
            } while (batch.size() == BATCH_SIZE);
            // Ungeprüfte Seiten ohne Lesezugriff verrät weder Zähler noch Warnung (sie kommen etwa vom gezielten Laden
            // eines Teilbaums nach dem Bestand, ohne frische Kopfdaten).
            failedIds.removeAll(hidden);
            unfetched.removeAll(hidden);
            int unrefreshed = unfetched.size();
            // Lesbar, aber ohne Stand im Cache: fehlt im Export und zählt als gescheitert.
            if (!prepared.counted()) {
                // Versucht, aber nicht abgelegt (Nachladen): gefunden und bearbeitet, als gescheitert gezählt.
                context.discovered(failedIds.size());
                context.processed(failedIds.size());
            }
            context.failed(failedIds.size());
            context.checkpoint();
            PageTree tree = startFirst(PageTreeBuilder.build(entries), request.rootPageId());
            List<String> warnings = new ArrayList<>(prepared.warnings());
            warnings.addAll(localWarnings);
            if (unrefreshed > 0) {
                warnings.add(unrefreshed + " Seiten ließen sich beim Einlesen nicht abrufen; sie fehlen oder sind auf "
                        + "altem Stand");
            }
            if (notHeld > 0) {
                warnings.add(notHeld + " Seiten des Umfangs liegen nicht im Bestand, nur ihre Kopfdaten im Katalog; "
                        + "sie fehlen in der Ausgabe");
            }
            if (outdated > 0) {
                warnings.add(outdated + " Seiten stehen im gespeicherten, älteren Stand in der Ausgabe; die Quelle "
                        + "hat eine neuere Version (veraltet)");
            }
            for (PageTree.Anomaly anomaly : tree.anomalies()) {
                ListedPage page = exported.get(anomaly.pageId());
                if (anomaly.kind() == PageTree.Kind.MISSING_PARENT && page != null
                        && hidden.contains(page.parentPageId())) {
                    // Die Elternseite ist nur nicht lesbar; das ist kein Mangel des Exports.
                    continue;
                }
                warnings.add("Seite " + anomaly.pageId() + " ist im Baum Wurzel: " + switch (anomaly.kind()) {
                    case MISSING_PARENT -> "Elternseite fehlt im Export";
                    case CYCLE -> "Zyklus in der Elternbeziehung aufgebrochen";
                });
            }
            boolean covered = covers(request, generation, subtree);
            if (!covered) {
                warnings.add("Cache-Generation " + generation.id() + " ist " + generation.state()
                        + "; das Artefakt ist kein bestätigter vollständiger Stand");
            }
            convert(context, session, scope, tree, exported, selected);
            requireAuthorized(request);
            // Auch je Seite: Wer eine exportierte Seite inzwischen nicht mehr lesen darf, bekommt kein Artefakt.
            if (exported.values().stream().anyMatch(page -> !request.visible().test(page.header()))) {
                throw new JobFailedException("ACCESS_REVOKED", "Die Freigabe für einzelne Seiten dieses Exports gilt "
                        + "nicht mehr; es entstand kein Export");
            }
            context.phase(COMPONENT, "Ablegen");
            for (String warning : warnings) {
                context.record(JobEvent.Draft.warning(JobEvent.Category.STORAGE, COMPONENT, "EXPORT_WARNING",
                        warning));
            }
            if (!failures.isEmpty()) {
                context.record(JobEvent.Draft.warning(JobEvent.Category.STORAGE, COMPONENT, failures.get(0).code(),
                        failures.size() + " Seiten fehlen im Export, etwa Seite " + failures.get(0).pageId() + ": "
                                + failures.get(0).message()));
            }
            // Vollständig heißt: alle für den Auftraggeber lesbaren Seiten aus einer bestätigten Generation, im
            // aktuellen Stand (eine Ausgabe aus dem Bestand mit veralteten Seiten ist es nicht).
            boolean complete = covered && failures.isEmpty() && unrefreshed == 0 && notHeld == 0 && outdated == 0
                    && incompleteLocal.isEmpty();
            if (!complete) {
                context.incomplete();
            }
            session.publish(tree, new ExportSummary(context.jobId(), scope, startedAt, clock.instant(),
                    entries.size(), failures, warnings, complete, List.copyOf(unfetched)));
            afterPublish(context);
        }
    }

    /**
     * Die Startseite und alle ihre Unterseiten in der Generation, nach den Elternbeziehungen des Cache und denselben
     * Regeln wie der Baum des Exports ({@link PageTreeBuilder}). Liest dafür die Seitenliste einmal vorab; im Speicher
     * bleiben nur IDs. Seiten, die beim Einlesen scheiterten und nie in den Cache kamen, hängen über ihre Kopfdaten
     * im Baum, damit sie richtig zählen.
     *
     * @throws JobFailedException {@code ROOT_NOT_FOUND}, wenn die Startseite im Space fehlt oder nicht lesbar ist;
     *                            beides mit derselben Meldung, die keine Seiten-ID nennt
     */
    /**
     * Ob die Generation alles Nötige für diesen Export mit aktuellem Inhalt führt: bestätigt, oder bei einer Startseite
     * nur außerhalb ihres Teilbaums mit Lücken. Ein Teilbaum-Export lädt nur seinen Teilbaum und lässt den übrigen
     * Space nur katalogisiert; das macht ihn nicht unvollständig.
     */
    private boolean covers(ExportRequest request, CacheGeneration generation, Set<String> subtree) {
        if (generation.state() == CacheState.CONFIRMED) {
            return true;
        }
        if (subtree == null) {
            return false;
        }
        // Ohne bestätigte Generation gibt es keine Lückenliste; dann entscheidet der Bestand.
        Set<String> gaps = provisioning.unloaded(request.sourceId(), request.spaceKey());
        return !gaps.isEmpty() && java.util.Collections.disjoint(subtree, gaps) || held(request);
    }

    /**
     * Ob laut Bestand alle Seiten des Teilbaums gespeichert und aktuell sind (ADR 0029), nach derselben Regel wie die
     * Zustände der Bestandsübersicht ({@link Holdings#state}). Nur nach einer Inventur des Space: sonst kennt der
     * Katalog den Teilbaum vielleicht nicht ganz. Ohne Startseite immer {@code false}; der ganze Space braucht
     * weiter eine bestätigte Generation.
     */
    private boolean held(ExportRequest request) {
        return unheld(request).map(Set::isEmpty).orElse(false);
    }

    /**
     * Die Seiten des Teilbaums, die laut Bestand nicht gespeichert und aktuell sind ({@link #held}); leer, wenn es
     * keine Startseite gibt oder der Bestand den Teilbaum nicht kennt.
     */
    private Optional<Set<String>> unheld(ExportRequest request) {
        if (request.rootPageId() == null) {
            return Optional.empty();
        }
        Optional<HoldingsCatalog.Stock> found = holdings.stock(request.sourceId(), request.spaceKey());
        if (found.isEmpty() || found.get().generation().syncedAt() == null) {
            return Optional.empty();
        }
        HoldingsCatalog.Stock stock = found.get();
        Map<String, String> parents = new HashMap<>();
        Map<String, HoldingsCatalog.CatalogPage> pages = new HashMap<>();
        for (HoldingsCatalog.CatalogPage page : stock.pages()) {
            if (!page.loaded() && page.version() == null && page.parentPageId() == null
                    && !page.pageId().equals(request.rootPageId())) {
                // Eine fehlende Seite ohne Kopfdaten: Wo sie hängt, weiß der Bestand nicht; sie könnte im Teilbaum
                // liegen, also kennt er ihn nicht sicher.
                return Optional.empty();
            }
            parents.put(page.pageId(), page.parentPageId());
            pages.put(page.pageId(), page);
        }
        Set<String> subtree = subtreeOf(parents, request.rootPageId(), request.depth());
        if (subtree.isEmpty()) {
            return Optional.empty();
        }
        Set<String> unheld = new java.util.TreeSet<>();
        for (String pageId : subtree) {
            if (Holdings.state(pages.get(pageId), stock.stale()) != HoldingState.LOCAL) {
                unheld.add(pageId);
            }
        }
        return Optional.of(unheld);
    }

    /** Zustände der Seiten des Space laut Bestand, um veraltete zu zählen; leer, wenn ihn der Bestand nicht kennt. */
    private Map<String, HoldingState> states(ExportRequest request) {
        Optional<HoldingsCatalog.Stock> found = holdings.stock(request.sourceId(), request.spaceKey());
        if (found.isEmpty()) {
            return Map.of();
        }
        Map<String, HoldingState> states = new HashMap<>();
        for (HoldingsCatalog.CatalogPage page : found.get().pages()) {
            states.put(page.pageId(), Holdings.state(page, found.get().stale()));
        }
        return states;
    }

    /**
     * Was beim Einlesen zählt: lesbare Seiten, mit Startseite nur ihr Teilbaum laut Inventur. Sonst stünde bei einem
     * Teilbaum-Export der ganze Space als „Seiten (Inventur)“ da, und „Exportiert“ sähe unvollständig aus, obwohl
     * nichts fehlt.
     */
    private static java.util.function.Predicate<PageHeader> counted(ExportRequest request, List<PageHeader> headers) {
        if (request.rootPageId() == null) {
            return request.visible();
        }
        return inSubtree(request, headers).and(request.visible());
    }

    /** Die Startseite und ihre Unterseiten bis zur Tiefe des Auftrags laut Inventur, lesbar oder nicht. */
    private static java.util.function.Predicate<PageHeader> inSubtree(ExportRequest request, List<PageHeader> headers) {
        Map<String, String> parents = new HashMap<>();
        headers.forEach(header -> parents.put(header.key().pageId(), header.metadata().parentPageId()));
        Set<String> subtree = subtreeOf(parents, request.rootPageId(), request.depth());
        return header -> subtree.contains(header.key().pageId());
    }

    /** Die Startseite und ihre Unterseiten bis {@code depth} (ohne: alle) nach den Elternverweisen. */
    private static Set<String> subtreeOf(Map<String, String> parents, String rootPageId, Integer depth) {
        List<TreeEntry> entries = new ArrayList<>(parents.size());
        // Die Startseite wird Wurzel, damit ein Zyklus über ihr den Teilbaum nicht zerschneidet.
        parents.forEach((pageId, parent) -> entries.add(new TreeEntry(pageId,
                pageId.equals(rootPageId) ? null : parent)));
        PageTree tree = PageTreeBuilder.build(entries);
        Set<String> subtree = new HashSet<>();
        for (PageTree.Node node : tree.roots()) {
            if (node.pageId().equals(rootPageId)) {
                // Ebene 0 ist die Startseite; mit Tiefe kommen nur die Ebenen bis dahin mit (0: Einzelseite).
                walk(new PageTree(List.of(node), List.of(), 0, 0), (pageId, level) -> {
                    if (depth == null || level <= depth) {
                        subtree.add(pageId);
                    }
                });
            }
        }
        return subtree;
    }

    private Set<String> subtree(JobContext context, ExportRequest request, Prepared prepared) {
        context.phase(COMPONENT, "Teilbaum bestimmen");
        String rootPageId = request.rootPageId();
        Map<String, String> parents = new HashMap<>();
        ListedPage root = null;
        String after = null;
        List<ListedPage> batch;
        do {
            context.checkpoint();
            batch = cache.pages(request.sourceId(), request.spaceKey(), prepared.generation().id(), after, BATCH_SIZE);
            for (ListedPage listed : batch) {
                parents.put(listed.pageId(), listed.parentPageId());
                if (listed.pageId().equals(rootPageId)) {
                    root = listed;
                }
                after = listed.pageId();
            }
        } while (batch.size() == BATCH_SIZE);
        if (root == null || !request.visible().test(root.header())) {
            throw new JobFailedException("ROOT_NOT_FOUND", "Die Startseite des Exports gibt es in Space "
                    + request.spaceKey() + " der Quelle " + request.sourceId() + " nicht, oder sie ist nicht "
                    + "lesbar; es entstand kein Export");
        }
        context.rootTitle(root.header().metadata().title());
        for (PageHeader failed : prepared.unrefreshed()) {
            parents.putIfAbsent(failed.key().pageId(), failed.metadata().parentPageId());
        }
        return subtreeOf(parents, rootPageId, request.depth());
    }

    /**
     * Folgearbeit, sobald ein Datenbestand veröffentlicht ist, etwa das Beschaffen der Bilder als eigener Auftrag; der
     * Export wartet nicht darauf, und ein Fehler darin lässt ihn nie scheitern.
     *
     * @param listener bekommt Export-ID und Auftraggeber
     */
    public void onPublished(java.util.function.BiConsumer<String, String> listener) {
        this.published = Objects.requireNonNull(listener, "listener");
    }

    private void afterPublish(JobContext context) {
        try {
            published.accept(context.jobId(), context.owner());
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Folgearbeit nach Export {0} nicht eingeplant ({1})",
                    context.jobId(), e.getClass().getSimpleName());
        }
    }

    /** @return {@code null}, wenn die Seite geschrieben wurde, sonst warum nicht */
    private PageFailure exportPage(ExportArtifactWriter.Session session, ListedPage listed,
                                          CacheGeneration generation, Map<String, Long> positions,
                                          Map<String, ListedPage> exported, boolean holdingsOnly,
                                          List<String> warnings, Set<String> incompleteLocal) {
        if (listed.rawSha256() == null) {
            return new PageFailure(listed.pageId(), "PAYLOAD_MISSING",
                    "Für Seite " + listed.pageId() + " liegt noch keine Payload im Cache");
        }
        Optional<CachedPage> cached = cache.page(listed.header().key());
        if (cached.isEmpty()) {
            return new PageFailure(listed.pageId(), "PAYLOAD_MISSING",
                    "Seite " + listed.pageId() + " ist nicht mehr im Cache");
        }
        CachedPage page = cached.get();
        if (!page.generation().id().equals(generation.id())
                || !page.snapshot().payload().rawSha256().equals(listed.rawSha256())) {
            return new PageFailure(listed.pageId(), "CHANGED_DURING_EXPORT",
                    "Seite " + listed.pageId() + " wurde während des Exports im Cache geändert");
        }
        PageSnapshot snapshot = page.snapshot();
        if (com.aresstack.spaceharvester.application.snapshot.LocalOriginalReference.recognizes(snapshot.payload())) {
            LocalExportSnapshots local = localExports;
            if (local == null) {
                return new PageFailure(listed.pageId(), "LOCAL_EXPORT_UNAVAILABLE",
                        "Lokaler Dateiexport ist nicht eingerichtet");
            }
            LocalExportSnapshots.Result portable = local.prepare(snapshot, holdingsOnly);
            snapshot = portable.snapshot();
            if (portable.warning() != null) {
                warnings.add("Datei " + listed.pageId() + ": " + portable.warning());
            }
            if (portable.incomplete()) {
                incompleteLocal.add(listed.pageId());
            }
        }
        session.page(listed.header(), snapshot);
        // Track the exported bytes, not the hash of the cache reference.
        exported.put(listed.pageId(), ListedPage.of(listed.header(), snapshot));
        // Reihenfolge unter den Geschwistern wie in Confluence; gehört zu keinem Hash.
        Long position = SiblingPosition.of(page.snapshot().payload());
        if (position != null) {
            positions.put(listed.pageId(), position);
        }
        return null;
    }

    /** Erzeugt die angefragten Formate aus den exportierten Seiten; scheitert eines, scheitert der Export. */
    private void convert(JobContext context, ExportArtifactWriter.Session session, ExportScope scope, PageTree tree,
                         Map<String, ListedPage> exported, List<ExportConverter> selected) {
        if (selected.isEmpty()) {
            return;
        }
        String inputSha256 = inputSha256(tree, exported, scope.rootPageId());
        ConversionInput input = new CachedConversionInput(context, session, scope, tree, exported);
        for (ExportConverter converter : selected) {
            context.checkpoint();
            context.phase(COMPONENT, "Konvertieren (" + converter.format() + ")");
            Conversion conversion = new Conversion(converter.format(), converter.version(), converter.mediaType(),
                    converter.fileName(), inputSha256, Map.of());
            try {
                session.converted(conversion, out -> converter.convert(input,
                        new LimitedOutputStream(out, converter.fileName(), converters.maxBytes())));
            } catch (JobFailedException | JobCancelledException | CacheUnavailableException
                     | CacheGenerationChangedException | ExportStorageFullException e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                    if (cause instanceof ExportStorageFullException full) {
                        throw full;
                    }
                }
                ConversionLimitExceededException tooLarge = limitExceeded(e);
                if (tooLarge != null) {
                    throw new JobFailedException("CONVERSION_TOO_LARGE", tooLarge.getMessage(), e);
                }
                throw new JobFailedException("CONVERSION_FAILED",
                        "Format " + converter.format() + " ließ sich nicht erzeugen", e);
            }
        }
    }

    /** Die Grenze kann ein Converter in eine eigene Ausnahme gehüllt haben. */
    private static ConversionLimitExceededException limitExceeded(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConversionLimitExceededException limit) {
                return limit;
            }
        }
        return null;
    }

    /**
     * Die Startseite als erste Wurzel (#186): Converter beginnen mit ihr als Kapitel 1. Weitere Wurzeln entstehen nur
     * unter einer nicht lesbaren oder gescheiterten Seite und folgen in ihrer Reihenfolge.
     */
    private static PageTree startFirst(PageTree tree, String rootPageId) {
        if (rootPageId == null || tree.roots().isEmpty() || tree.roots().get(0).pageId().equals(rootPageId)) {
            return tree;
        }
        List<PageTree.Node> roots = new ArrayList<>(tree.roots());
        for (int i = 0; i < roots.size(); i++) {
            if (roots.get(i).pageId().equals(rootPageId)) {
                roots.add(0, roots.remove(i));
                return new PageTree(roots, tree.anomalies(), tree.nodeCount(), tree.depth());
            }
        }
        return tree;
    }

    /**
     * {@link Conversion#INPUT_HASH_VERSION} über die exportierten Seiten, ohne den Cache erneut zu lesen. Mit
     * Startseite kommt sie als letzte Zeile dazu, weil die Formate dann mit ihr als Kapitel 1 beginnen; für den ganzen
     * Space bleibt der Hash unverändert.
     */
    private static String inputSha256(PageTree tree, Map<String, ListedPage> exported, String rootPageId) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 nicht verfügbar", e);
        }
        walk(tree, (pageId, depth) -> {
            ListedPage listed = exported.get(pageId);
            digest.update((depth + "\t" + pageId + "\t" + listed.header().metadataHash() + "\t" + listed.rawSha256()
                    + "\n").getBytes(StandardCharsets.UTF_8));
        });
        if (rootPageId != null) {
            digest.update(("root\t" + rootPageId + "\n").getBytes(StandardCharsets.UTF_8));
        }
        return "sha256:" + HexFormat.of().formatHex(digest.digest());
    }

    /** Besucht den Baum in Tiefensuche ohne Rekursion; auch sehr tiefe Bäume sprengen keinen Stack. */
    private static void walk(PageTree tree, PositionVisitor visitor) {
        Deque<Position> stack = new ArrayDeque<>();
        for (int i = tree.roots().size() - 1; i >= 0; i--) {
            stack.push(new Position(tree.roots().get(i), 0));
        }
        while (!stack.isEmpty()) {
            Position position = stack.pop();
            visitor.visit(position.node().pageId(), position.depth());
            List<PageTree.Node> children = position.node().children();
            for (int i = children.size() - 1; i >= 0; i--) {
                stack.push(new Position(children.get(i), position.depth() + 1));
            }
        }
    }

    private record Position(PageTree.Node node, int depth) {
    }

    @FunctionalInterface
    private interface PositionVisitor {
        void visit(String pageId, int depth);
    }

    /**
     * Liest die exportierten Seiten einzeln aus dem Cache. Hat der Cache eine Seite seit dem Schreiben geändert, etwa
     * weil ein Abgleich sie gerade neu geladen hat, kommt sie so aus dem Artefakt, wie sie geschrieben wurde: Formate
     * und Datenbestand zeigen dieselbe Fassung, und der Export scheitert nicht an einer einzelnen Seite.
     */
    private final class CachedConversionInput implements ConversionInput {

        private final JobContext context;
        private final ExportArtifactWriter.Session session;
        private final ExportScope scope;
        private final PageTree tree;
        private final Map<String, ListedPage> exported;

        CachedConversionInput(JobContext context, ExportArtifactWriter.Session session, ExportScope scope,
                              PageTree tree, Map<String, ListedPage> exported) {
            this.context = context;
            this.session = session;
            this.scope = scope;
            this.tree = tree;
            this.exported = exported;
        }

        @Override
        public String sourceId() {
            return scope.sourceId();
        }

        @Override
        public String spaceKey() {
            return scope.spaceKey();
        }

        @Override
        public String rootPageId() {
            return scope.rootPageId();
        }

        /** Aus der ersten Seite in Baumreihenfolge; eine Seite genügt, alle tragen denselben Space. */
        @Override
        public String spaceName() {
            if (tree.roots().isEmpty()) {
                return scope.spaceKey();
            }
            return cache.page(exported.get(tree.roots().get(0).pageId()).header().key())
                    .flatMap(page -> SpaceNames.of(page.snapshot(), scope.spaceKey())).orElse(scope.spaceKey());
        }

        @Override
        public PageTree tree() {
            return tree;
        }

        @Override
        public List<PageHeader> headers() {
            List<PageHeader> headers = new ArrayList<>(exported.size());
            walk(tree, (pageId, depth) -> headers.add(exported.get(pageId).header()));
            return headers;
        }

        @Override
        public Optional<String> fileText(ConvertiblePage page) {
            return projectFile(page);
        }

        @Override
        public void forEachPage(Consumer<ConvertiblePage> action) {
            walk(tree, (pageId, depth) -> {
                context.checkpoint();
                ListedPage listed = exported.get(pageId);
                Optional<CachedPage> unchanged = cache.page(listed.header().key())
                        .filter(cached -> cached.generation().id().equals(scope.generation().id()))
                        .filter(cached -> cached.snapshot().payload().rawSha256().equals(listed.rawSha256()))
                        .filter(cached -> cached.header().metadataHash().equals(listed.header().metadataHash()));
                if (unchanged.isPresent()) {
                    action.accept(new ConvertiblePage(unchanged.get().header(), unchanged.get().snapshot(), depth));
                    return;
                }
                PageSnapshot written = session.written(listed.header().key())
                        .filter(snapshot -> snapshot.payload().rawSha256().equals(listed.rawSha256()))
                        .orElseThrow(() -> new JobFailedException("CHANGED_DURING_EXPORT",
                                "Seite " + pageId + " wurde während der Konvertierung im Cache geändert"));
                action.accept(new ConvertiblePage(listed.header(), written, depth));
            });
        }
    }

    /**
     * Sicht des Einlesens auf den Exportauftrag: Abbruch, Laufzeitgrenze, Phasen und die Zähler „gefunden“
     * ({@code discovered}) und „beschafft“ ({@code processed}) greifen. Das Einlesen zählt dabei nur Seiten, die der
     * Auftraggeber lesen darf ({@link SpaceProvisioning#provision(JobContext, String, String, java.util.function.Predicate)}).
     * „Geschrieben“ und „gescheitert“ gehören dem Export, damit keine Seite doppelt zählt.
     */
    private static final class ProvisioningContext implements JobContext {

        private final JobContext context;

        ProvisioningContext(JobContext context) {
            this.context = context;
        }

        @Override
        public String jobId() {
            return context.jobId();
        }

        @Override
        public void checkpoint() {
            context.checkpoint();
        }

        @Override
        public AutoCloseable whenStopRequested(Runnable listener) {
            return context.whenStopRequested(listener);
        }

        @Override
        public boolean cancelRequested() {
            return context.cancelRequested();
        }

        @Override
        public void discovered(long pages) {
            context.discovered(pages);
        }

        @Override
        public void processed(long pages) {
            context.processed(pages);
        }

        @Override
        public void written(long pages) {
        }

        @Override
        public void failed(long pages) {
        }

        /** Phasen nennen keine Seiten und dürfen durch; Meldungen des Einlesens nicht. */
        @Override
        public void phase(String component, String phase) {
            context.phase(component, phase);
        }

        @Override
        public void pause(com.aresstack.spaceharvester.application.jobs.PauseReason reason) {
            context.pause(reason);
        }
    }

    /** Bricht ab, sobald mehr als erlaubt geschrieben würde; nichts wird abgeschnitten. */
    private static final class LimitedOutputStream extends FilterOutputStream {

        private final String fileName;
        private final long maxBytes;
        private long written;

        LimitedOutputStream(OutputStream out, String fileName, long maxBytes) {
            super(out);
            this.fileName = fileName;
            this.maxBytes = maxBytes;
        }

        @Override
        public void write(int b) throws IOException {
            reserve(1);
            out.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            reserve(len);
            out.write(b, off, len);
        }

        private void reserve(int len) throws ConversionLimitExceededException {
            if (maxBytes > 0 && written + len > maxBytes) {
                throw new ConversionLimitExceededException(fileName, maxBytes);
            }
            written += len;
        }

        @Override
        public void close() throws IOException {
            // Den Strom schließt der Writer.
            flush();
        }
    }
}
