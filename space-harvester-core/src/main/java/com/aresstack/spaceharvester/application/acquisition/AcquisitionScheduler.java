package com.aresstack.spaceharvester.application.acquisition;

import com.aresstack.spaceharvester.application.access.AccessContext;
import com.aresstack.spaceharvester.application.changelog.ChangeTrigger;
import com.aresstack.spaceharvester.application.jobs.RetrySettings;
import com.aresstack.spaceharvester.application.network.NetworkState;
import com.aresstack.spaceharvester.application.observe.Coalescer;
import com.aresstack.spaceharvester.application.observe.Listeners;
import com.aresstack.spaceharvester.application.observe.Subscription;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.sources.SourceAccessException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Eine Warteschlange für alle Beschaffungen von Seiteninhalten (ADR 0016, Punkt 5 und 6): den Vordergrund (Funde einer
 * Suche, {@code SearchHitPrefetch}) und den Hintergrund ({@link BackgroundFill}). Beide gehen durch denselben
 * Beschaffungsweg {@code load}, in Harvester und Server {@code PageQueries.page}: Version prüfen, laden, ablegen, dann
 * Volltextindex und Anreicherungen samt Embeddings. Es gibt keinen zweiten Ladeweg.
 *
 * <p>Regeln ({@link Limits}):
 *
 * <ul>
 *   <li><b>Vorrang des Vordergrunds.</b> Er hat eigene {@link Limits#foreground()} Plätze, die der Hintergrund nie
 *       belegt. Solange eine Seite im Vordergrund wartet oder lädt, beginnt der Hintergrund keine neue Seite; ebenso,
 *       solange jemand {@link #pauseBackground()} hält (eine Aktion des Benutzers), und bis {@code resumeDelay}
 *       (Standard {@link #DEFAULT_RESUME_DELAY}) nach der letzten Aktion des Vordergrunds (Anfrage, Ende eines Abrufs,
 *       Freigabe einer Pause) vergangen ist. Danach läuft er von selbst weiter.</li>
 *   <li><b>Je Quelle begrenzt.</b> Je Quelle laden höchstens {@link Limits#perSource()} Seiten zugleich, der
 *       Hintergrund davon höchstens {@code perSource − 1} (mindestens eine): ein Platz je Quelle bleibt dem Vordergrund
 *       reserviert. Insgesamt lädt der Hintergrund höchstens {@link Limits#background()} Seiten zugleich.</li>
 *   <li><b>Hochstufen statt doppelt laden.</b> Je Seite ({@link PageKey}) gibt es höchstens einen Eintrag. Fragt der
 *       Vordergrund eine Seite an, die im Hintergrund wartet, rückt sie in den Vordergrund; lädt sie schon, wartet er
 *       auf denselben Abruf.</li>
 *   <li><b>Kooperativ anhalten.</b> Sichere Punkte sind die Grenzen zwischen zwei Seiten: Der Hintergrund hält an,
 *       indem er keine neue beginnt. Ein laufender Abruf wird nie unterbrochen, auch nicht beim Schließen; ein
 *       Interrupt mitten im Schreiben schlösse die Dateikanäle der Lucene-Indizes (wie {@code Enrichments.stop}).</li>
 *   <li><b>Keine Benutzeranmeldung im Hintergrund.</b> Hintergrundanfragen sind technische Aktionen des Programms;
 *       ein Aufrufer mit durchgereichter Anmeldung ({@link AccessContext#credential()}) wird abgelehnt. Wartet eine
 *       Seite für beide, lädt sie mit dem technischen Aufrufer; bricht ein delegierter Benutzer ab, fällt seine
 *       Anmeldung aus dem Eintrag.</li>
 *   <li><b>Seitenweise fortsetzen statt scheitern</b> (Angelo 26.11.2026, WLAN: „einzelne Pakete neu anfordern und
 *       fortsetzen, nicht von vorne anfangen“). Scheitert der Abruf einer Seite vorübergehend (Quelle nicht erreichbar,
 *       Zeitüberschreitung, Drosselung), fordert der Planer genau diese Seite nach der Wartezeit des Wiederanlaufs
 *       ({@link RetrySettings#resumeDelay}, {@code jobs.retry.*}) bis zu {@link RetrySettings#maxAttempts()} Mal neu an;
 *       ihre Anfragen bleiben offen, fertige Seiten bleiben, wie sie sind. Liegt es am Netz ({@link NetworkState}) und
 *       wartet der Vordergrund auf die Seite, wartet sie ohne Versuch zu verbrauchen, bis das Netz zurück ist; die
 *       Statuszeile zeigt dann „bitte Internetverbindung prüfen“. Den Hintergrund lässt ein Netzfehler weiter enden:
 *       Seine Füllung wartet selbst auf das Netz ({@code BackgroundFill}). Erst danach gilt eine Seite als nicht
 *       geladen. Das ist die eine Stelle für alle Seitenabrufe; sie zählt nicht zu den Wiederholungen des REST-Clients
 *       einer Quelle, die nur einzelne HTTP-Anfragen wiederholen.</li>
 * </ul>
 *
 * <p>Protokolliert nie Seiten-IDs, nur Quellen und Zähler.
 */
public final class AcquisitionScheduler implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(AcquisitionScheduler.class.getName());

    /** So lange nach der letzten Aktion des Vordergrunds bleibt der Hintergrund still. */
    public static final Duration DEFAULT_RESUME_DELAY = Duration.ofSeconds(5);

    /** Ohne Wiederholung: eine gescheiterte Seite gilt sofort als nicht geladen. */
    private static final RetrySettings NO_RETRY = new RetrySettings(0, Duration.ZERO, Duration.ZERO, 1);

    /** Wer eine Seite braucht. */
    public enum Priority {
        /** Eine Aktion des Benutzers, etwa die Funde einer Suche. */
        FOREGROUND,
        /** Füllen in Leerlaufzeit, eine technische Aktion des Programms. */
        BACKGROUND
    }

    /**
     * Grenzen des Planers.
     *
     * @param foreground Seiten, die der Vordergrund höchstens zugleich lädt (reserviert), mindestens 1
     * @param background Seiten, die der Hintergrund höchstens zugleich lädt; 0 schaltet ihn ab
     * @param perSource  Seiten je Quelle höchstens zugleich, beide Wege zusammen, mindestens 1
     * @param capacity   wartende Seiten je Weg höchstens; darüber lehnt {@link #request} ab
     */
    public record Limits(int foreground, int background, int perSource, int capacity) {

        /** Vier im Vordergrund (wie bisher die Suche), zwei im Hintergrund, vier je Quelle, 200 wartende. */
        public static final Limits DEFAULT = new Limits(4, 2, 4, 200);

        public Limits {
            if (foreground < 1 || perSource < 1 || capacity < 1 || background < 0) {
                throw new IllegalArgumentException("Grenzen der Beschaffung: Vordergrund, je Quelle und Warteschlange "
                        + "mindestens 1, Hintergrund mindestens 0");
            }
        }

        /** Wie diese, mit {@code background} Plätzen im Hintergrund. */
        public Limits withBackground(int value) {
            return new Limits(foreground, value, perSource, capacity);
        }

        /** So viele Hintergrundabrufe laufen je Quelle höchstens. */
        int backgroundPerSource() {
            return Math.max(1, perSource - 1);
        }
    }

    /**
     * Stand des Planers, nur Zähler.
     *
     * @param promoted wie oft eine Seite aus dem Hintergrund hochgestuft wurde, seit dem Start
     */
    public record Status(int foregroundQueued, int foregroundRunning, int backgroundQueued, int backgroundRunning,
                         long promoted, AcquisitionStatus.Pause pause) {
    }

    /** Empfänger des Stands (ADR 0027), angemeldet mit {@link #subscribe}. */
    @FunctionalInterface
    public interface Listener {

        /**
         * Der jüngste Stand nach einer Änderung von Warteschlangen, laufenden Abrufen oder Pause, höchstens alle
         * {@link Coalescer#INTERVAL}; auf dem Zustell-Thread des Core, nie auf dem EDT.
         */
        void changed(Status status);
    }

    /**
     * Der Beschaffungsweg einer Seite.
     */
    @FunctionalInterface
    public interface Load {

        /**
         * Lädt eine Seite mit den Rechten von {@code caller} in den Cache und kehrt danach zurück; eine Ausnahme heißt
         * „nicht geladen“.
         *
         * @param background ob der Hintergrund die Seite braucht: Dann zählt nur, was jetzt bei der Quelle geprüft und
         *                   abgelegt ist, nie ein Rückfall auf den alten Cache-Stand, wenn die Quelle nicht antwortet
         */
        void load(AccessContext caller, PageKey key, boolean background);
    }

    private final Load load;
    /** Wiederholungen vorübergehend gescheiterter Seiten; ohne {@link #retry(Supplier)} keine. */
    private volatile Supplier<RetrySettings> retry = () -> NO_RETRY;
    /** Der Netzzustand; ohne {@link #network(NetworkState)} wartet keine Seite auf das Netz. */
    private volatile NetworkState network;
    /** Seiten, die auf ihren nächsten Versuch oder das Netz warten; unter {@link #lock}. */
    private final Set<Entry> resting = new LinkedHashSet<>();
    private final java.util.function.BiPredicate<String, ChangeTrigger> allowed;
    /** Seiten, die ein Auslöser nicht laden darf, etwa Ausgeschlossenes für automatische Auslöser. */
    private volatile java.util.function.BiPredicate<PageKey, ChangeTrigger> withheld = (key, trigger) -> false;
    private volatile Limits limits;
    private final long resumeDelayNanos;
    /** Letzte Aktion des Vordergrunds ({@link System#nanoTime()}), anfangs lange her. */
    private long lastForeground;
    private boolean wakeScheduled;
    private final Executor executor;
    private final ExecutorService owned;
    /**
     * Sperre des Planers; eine {@link java.util.concurrent.locks.ReentrantLock}, kein {@code synchronized}: Wer wartet
     * ({@link #quiesce}, {@link #close}), gibt auf einem virtuellen Thread seinen Träger frei (Architekt 22.11.2026).
     */
    private final java.util.concurrent.locks.ReentrantLock lock = new java.util.concurrent.locks.ReentrantLock();
    /** Ein Abruf endete ({@link #finish}). */
    private final java.util.concurrent.locks.Condition finished = lock.newCondition();
    private final Map<PageKey, Entry> entries = new HashMap<>();
    private final LinkedHashSet<Entry> foregroundQueue = new LinkedHashSet<>();
    private final LinkedHashSet<Entry> backgroundQueue = new LinkedHashSet<>();
    private final Map<String, int[]> runningPerSource = new HashMap<>();
    private int foregroundRunning;
    private int backgroundRunning;
    /** Davon Nachladen ({@link Mode#deferred()}) im Vordergrund. */
    private int deferredRunning;
    private int pauses;
    private long promoted;
    private boolean closed;
    private final Listeners<Listener> listeners = new Listeners<>("Beschaffungsplaner");
    private final Coalescer<String, Object> notifier = new Coalescer<>("acquisition", (key, ignored) -> deliver());
    private static final String STATUS = "status";

    /**
     * Lädt auf eigenen virtuellen Threads.
     *
     * @param load lädt eine Seite mit den Rechten des Aufrufers in den Cache und kehrt danach zurück; eine Ausnahme heißt
     *             „nicht geladen“
     */
    public AcquisitionScheduler(BiConsumer<AccessContext, PageKey> load, Limits limits) {
        this(load, limits, null);
    }

    /**
     * @param executor führt die Abrufe aus; der Planer übergibt nur, wofür ein Platz frei ist, und schließt ihn nicht.
     *                 {@code null}: eigene virtuelle Threads
     */
    public AcquisitionScheduler(BiConsumer<AccessContext, PageKey> load, Limits limits, Executor executor) {
        this(load, limits, executor, DEFAULT_RESUME_DELAY);
    }

    /** @param resumeDelay so lange nach der letzten Aktion des Vordergrunds bleibt der Hintergrund still */
    public AcquisitionScheduler(BiConsumer<AccessContext, PageKey> load, Limits limits, Executor executor,
                                Duration resumeDelay) {
        this(adapt(load), limits, executor, resumeDelay);
    }

    /**
     * Mit einem Beschaffungsweg, der weiß, ob der Hintergrund die Seite braucht ({@link Load}).
     *
     * @param executor    {@code null}: eigene virtuelle Threads
     * @param resumeDelay so lange nach der letzten Aktion des Vordergrunds bleibt der Hintergrund still
     */
    public AcquisitionScheduler(Load load, Limits limits, Executor executor, Duration resumeDelay) {
        this(load, limits, executor, resumeDelay, (source, trigger) -> true);
    }

    /**
     * Hält Seiten zurück, die ein Auslöser nicht laden darf (Ausschließen, Angelo 26.11.2026): Die Anfrage verfällt wie
     * eine nicht erlaubte; ohne Aufruf wird nichts zurückgehalten.
     */
    public void withhold(java.util.function.BiPredicate<PageKey, ChangeTrigger> withheld) {
        this.withheld = Objects.requireNonNull(withheld, "withheld");
    }

    /**
     * Wiederholt vorübergehend gescheiterte Seiten nach {@code jobs.retry.*} (Angelo 26.11.2026): Anzahl
     * {@link RetrySettings#maxAttempts()}, Wartezeit {@link RetrySettings#resumeDelay(int)}; zur Laufzeit gelesen.
     */
    public void retry(Supplier<RetrySettings> settings) {
        this.retry = Objects.requireNonNull(settings, "settings");
    }

    /**
     * Hängt den Netzzustand an: Scheitert eine Seite, auf die der Vordergrund wartet, am Netz, wartet sie, bis es zurück
     * ist, statt zu scheitern; jede geladene Seite meldet das Netz als erreichbar.
     */
    public void network(NetworkState value) {
        this.network = value;
    }

    public AcquisitionScheduler(Load load, Limits limits, Executor executor, Duration resumeDelay,
                                java.util.function.BiPredicate<String, ChangeTrigger> allowed) {
        this.allowed = Objects.requireNonNull(allowed, "allowed");
        this.load = Objects.requireNonNull(load, "load");
        this.limits = Objects.requireNonNull(limits, "limits");
        if (resumeDelay == null || resumeDelay.isNegative()) {
            throw new IllegalArgumentException("resumeDelay darf nicht negativ sein");
        }
        this.resumeDelayNanos = resumeDelay.toNanos();
        this.lastForeground = System.nanoTime() - resumeDelayNanos;
        if (executor == null) {
            this.owned = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("acquisition-", 0).factory());
            this.executor = owned;
        } else {
            this.owned = null;
            this.executor = executor;
        }
    }

    private static Load adapt(BiConsumer<AccessContext, PageKey> load) {
        Objects.requireNonNull(load, "load");
        return (caller, key, background) -> load.accept(caller, key);
    }

    public Limits limits() {
        return limits;
    }

    /**
     * Ändert die Parallelität des Hintergrunds zur Laufzeit (ADR 0015); laufende Abrufe enden regulär, neue folgen
     * der neuen Grenze.
     */
    public void backgroundParallelism(int background) {
        lock.lock();
        try {
            limits = limits.withBackground(background);
        } finally {
            lock.unlock();
        }
        dispatch();
    }

    /**
     * Fordert eine Seite an. Wartet oder lädt sie schon, teilt sich die Anfrage den Eintrag (ein Abruf); eine Anfrage
     * des Vordergrunds stuft eine im Hintergrund wartende Seite hoch.
     *
     * @throws RejectedExecutionException wenn die Warteschlange dieses Wegs voll oder der Planer geschlossen ist
     * @throws IllegalArgumentException   bei einer Hintergrundanfrage mit durchgereichter Benutzeranmeldung
     */
    public Ticket request(AccessContext caller, PageKey key, Priority priority) {
        return request(caller, key, priority, Mode.NORMAL);
    }

    /**
     * Wie eine Anfrage lädt ({@link #request(AccessContext, PageKey, Priority, Mode)}).
     *
     * @param refresh  der Abruf lädt streng wie für den Hintergrund ({@link Load}), unabhängig vom Platz (Codex-Befund
     *                 #1080): Eine als veraltet gemeldete Seite kommt dann nie aus dem Cache-Zeitfenster, auch nicht für
     *                 einen Benutzer mit eigener Anmeldung oder bei abgeschaltetem Hintergrund
     * @param deferred eine Anfrage des Vordergrunds, die nachlädt statt zu suchen (Abnahme #1080): Seiten einer Suche
     *                 gehen vor, und solche Abrufe belegen höchstens einen Platz des Vordergrunds zugleich
     * @param trigger  der Anlass im Änderungsprotokoll (ADR 0030) für den Abruf, oder {@code null} für den des Wegs
     */
    public record Mode(boolean refresh, boolean deferred, ChangeTrigger trigger) {

        /** Eine gewöhnliche Anfrage. */
        public static final Mode NORMAL = new Mode(false, false, null);
    }

    /**
     * Wie {@link #request(AccessContext, PageKey, Priority)}, auf eine bestimmte Art ({@link Mode}). Strenger Abruf und
     * Anlass gelten für den nächsten Start des Eintrags; ein schon laufender Abruf bleibt, wie er ist.
     */
    public Ticket request(AccessContext caller, PageKey key, Priority priority, Mode mode) {
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(mode, "mode");
        if (priority == Priority.BACKGROUND && caller.credential() != null) {
            throw new IllegalArgumentException("Der Hintergrund lädt nie mit der Anmeldung eines Benutzers");
        }
        Ticket ticket;
        lock.lock();
        try {
            if (closed) {
                throw new RejectedExecutionException("Beschaffung beendet");
            }
            Entry entry = entries.get(key);
            if (entry == null) {
                LinkedHashSet<Entry> queue = queue(priority);
                if (queue.size() >= limits.capacity()) {
                    throw new RejectedExecutionException("Beschaffung ausgelastet");
                }
                entry = new Entry(key, priority);
                entries.put(key, entry);
                queue.add(entry);
            } else if (priority == Priority.FOREGROUND && entry.resting) {
                // Ein neuer Wunsch des Vordergrunds wartet nicht auf die Wartezeit: dieselbe Seite, gleich ein Versuch.
                wake(entry);
                foregroundQueue.add(entry);
                entry.queued = Priority.FOREGROUND;
            } else if (priority == Priority.FOREGROUND && !entry.running && !entry.resting
                    && entry.queued == Priority.BACKGROUND) {
                // Hochstufen: dieselbe Seite, kein zweiter Abruf.
                backgroundQueue.remove(entry);
                foregroundQueue.add(entry);
                entry.queued = Priority.FOREGROUND;
                promoted++;
            }
            ticket = new Ticket(entry, priority, priority == Priority.FOREGROUND && mode.deferred(), mode,
                    priority == Priority.BACKGROUND ? caller : null);
            if (priority == Priority.FOREGROUND) {
                lastForeground = System.nanoTime();
                entry.foreground.put(ticket, caller);
            } else {
                entry.background.add(ticket);
            }
        } finally {
            lock.unlock();
        }
        dispatch();
        return ticket;
    }

    /** Ob gerade etwas im Vordergrund wartet oder lädt. */
    public boolean foregroundBusy() {
        lock.lock();
        try {
            return foregroundRunning > 0 || !foregroundQueue.isEmpty();
        } finally {
            lock.unlock();
        }
    }

    /** Ob die Seite gerade wartet, lädt oder auf ihren nächsten Versuch wartet; nach dem Ende ihres Abrufs nicht mehr. */
    public boolean holds(PageKey key) {
        Objects.requireNonNull(key, "key");
        lock.lock();
        try {
            return entries.containsKey(key);
        } finally {
            lock.unlock();
        }
    }

    /** Lage des Vordergrunds: Parallelität und was dort wartet. */
    public int foregroundBacklog() {
        lock.lock();
        try {
            return foregroundQueue.size();
        } finally {
            lock.unlock();
        }
    }

    public Status status() {
        lock.lock();
        try {
            return new Status(foregroundQueue.size(), foregroundRunning, backgroundQueue.size(), backgroundRunning,
                    promoted, pause());
        } finally {
            lock.unlock();
        }
    }

    /**
     * Meldet einen Empfänger für den Stand an (ADR 0027), statt {@link #status()} in Abständen zu lesen. Endet die
     * Wartezeit nach dem Vordergrund ({@link AcquisitionStatus.Pause#COOLDOWN}), kommt auch das als Meldung. Erst
     * anmelden, dann {@link #status()} lesen.
     */
    public Subscription subscribe(Listener listener) {
        Subscription subscription = listeners.add(Objects.requireNonNull(listener, "listener"));
        // Läuft die Wartezeit schon, hat sie ohne Empfänger niemand vorgemerkt: ihr Ende sonst nie gemeldet.
        long cooldown;
        lock.lock();
        try {
            cooldown = remainingCooldown();
        } finally {
            lock.unlock();
        }
        if (cooldown >= 0) {
            notifier.markLater(STATUS, Set.of(), Duration.ofNanos(cooldown).plusMillis(1));
        }
        return subscription;
    }

    /** Restzeit der Wartezeit nach dem Vordergrund in Nanosekunden; {@code -1} außerhalb. Unter {@link #lock}. */
    private long remainingCooldown() {
        return pause() == AcquisitionStatus.Pause.COOLDOWN
                ? Math.max(0, lastForeground + resumeDelayNanos - System.nanoTime()) : -1;
    }

    /** Merkt den Stand zur Meldung vor; ohne Empfänger nichts. Nie unter einer Sperre, die eine Meldung braucht. */
    private void changed() {
        if (!listeners.isEmpty()) {
            notifier.mark(STATUS);
        }
    }

    /** Auf dem Zustell-Thread: der jüngste Stand; während der Wartezeit nach dem Vordergrund auch ihr Ende. */
    private void deliver() {
        Status status;
        long cooldown;
        lock.lock();
        try {
            status = new Status(foregroundQueue.size(), foregroundRunning, backgroundQueue.size(), backgroundRunning,
                    promoted, pause());
            cooldown = remainingCooldown();
        } finally {
            lock.unlock();
        }
        listeners.deliver(null, listener -> listener.changed(status));
        if (cooldown >= 0) {
            notifier.markLater(STATUS, Set.of(), Duration.ofNanos(cooldown).plusMillis(1));
        }
    }

    /** Warum der Hintergrund gerade keine neue Seite beginnt; {@code NONE}, wenn er darf. Unter {@link #lock}. */
    private AcquisitionStatus.Pause pause() {
        if (closed) {
            return AcquisitionStatus.Pause.CLOSED;
        }
        if (foregroundRunning > 0 || !foregroundQueue.isEmpty() || foregroundSharing()) {
            return AcquisitionStatus.Pause.FOREGROUND;
        }
        if (pauses > 0) {
            return AcquisitionStatus.Pause.USER_ACTION;
        }
        if (System.nanoTime() - lastForeground < resumeDelayNanos) {
            return AcquisitionStatus.Pause.COOLDOWN;
        }
        return AcquisitionStatus.Pause.NONE;
    }

    /**
     * Hält den Hintergrund an, bis die Rückgabe geschlossen wird, etwa während einer Aktion des Benutzers: Laufende
     * Abrufe enden regulär, neue beginnen erst danach. Mehrfach haltbar.
     */
    public AutoCloseable pauseBackground() {
        lock.lock();
        try {
            pauses++;
        } finally {
            lock.unlock();
        }
        changed();
        boolean[] released = {false};
        return () -> {
            lock.lock();
            try {
                if (released[0]) {
                    return;
                }
                released[0] = true;
                pauses--;
                lastForeground = System.nanoTime();
            } finally {
                lock.unlock();
            }
            dispatch();
        };
    }

    /**
     * Für „Daten bereinigen“: hält den Hintergrund an, verwirft wartende Hintergrund-Abrufe der Quelle (ihre Anfragen
     * gelten als abgebrochen; Seiten, auf die der Vordergrund wartet, bleiben) und wartet höchstens {@code timeout},
     * bis kein Abruf der Quelle mehr läuft. Laufende Abrufe enden regulär. Die Rückgabe gibt den Hintergrund frei.
     *
     * @return wie {@link #pauseBackground()}
     */
    public AutoCloseable quiesce(String sourceId, Duration timeout) throws InterruptedException {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(timeout, "timeout");
        AutoCloseable pause = pauseBackground();
        List<Ticket> dropped = new ArrayList<>();
        lock.lock();
        try {
            for (Iterator<Entry> it = backgroundQueue.iterator(); it.hasNext(); ) {
                Entry entry = it.next();
                if (entry.key.sourceId().equals(sourceId) && entry.foreground.isEmpty()) {
                    it.remove();
                    entries.remove(entry.key, entry);
                    dropped.addAll(entry.tickets());
                }
            }
            // Ebenso, was auf einen nächsten Versuch wartet.
            for (Iterator<Entry> it = resting.iterator(); it.hasNext(); ) {
                Entry entry = it.next();
                if (entry.key.sourceId().equals(sourceId) && entry.foreground.isEmpty()) {
                    it.remove();
                    entry.resting = false;
                    entries.remove(entry.key, entry);
                    dropped.addAll(entry.tickets());
                }
            }
        } finally {
            lock.unlock();
        }
        dropped.forEach(ticket -> ticket.done.cancel(false));
        changed();
        try {
            lock.lock();
            try {
                long deadline = System.nanoTime() + timeout.toNanos();
                while (runningPerSource.containsKey(sourceId)) {
                    long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                    if (left <= 0) {
                        LOG.log(System.Logger.Level.WARNING, "Abrufe der Quelle {0} laufen nach {1} s noch",
                                sourceId, timeout.toSeconds());
                        break;
                    }
                    finished.await(left, TimeUnit.MILLISECONDS);
                }
            } finally {
                lock.unlock();
            }
        } catch (InterruptedException e) {
            try {
                pause.close();
            } catch (Exception ignored) {
                // pauseBackground wirft nicht
            }
            throw e;
        }
        return pause;
    }

    /** Ob der Vordergrund auf einen Abruf wartet, der auf einem Platz des Hintergrunds läuft. Unter {@link #lock}. */
    private boolean foregroundSharing() {
        for (Entry entry : entries.values()) {
            if (entry.running && entry.slot == Priority.BACKGROUND && !entry.foreground.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private LinkedHashSet<Entry> queue(Priority priority) {
        return priority == Priority.FOREGROUND ? foregroundQueue : backgroundQueue;
    }

    private int running(String sourceId, boolean background) {
        int[] counts = runningPerSource.get(sourceId);
        return counts == null ? 0 : background ? counts[1] : counts[0] + counts[1];
    }

    private void count(Entry entry, int delta) {
        int[] counts = runningPerSource.computeIfAbsent(entry.key.sourceId(), id -> new int[2]);
        counts[entry.slot == Priority.FOREGROUND ? 0 : 1] += delta;
        if (counts[0] == 0 && counts[1] == 0) {
            runningPerSource.remove(entry.key.sourceId());
        }
        if (entry.deferredSlot) {
            deferredRunning += delta;
        }
        if (entry.slot == Priority.FOREGROUND) {
            foregroundRunning += delta;
        } else {
            backgroundRunning += delta;
        }
    }

    /** Startet, wofür ein Platz frei ist: zuerst der Vordergrund, der Hintergrund nur, wenn dort nichts ansteht. */
    private void dispatch() {
        List<Entry> start = new ArrayList<>();
        lock.lock();
        try {
            if (closed) {
                return;
            }
            boolean searchWaiting = false;
            for (Iterator<Entry> it = foregroundQueue.iterator();
                 it.hasNext() && foregroundRunning < limits.foreground(); ) {
                Entry entry = it.next();
                if (entry.deferred()) {
                    continue;
                }
                if (running(entry.key.sourceId(), false) < limits.perSource()) {
                    it.remove();
                    begin(entry, Priority.FOREGROUND);
                    start.add(entry);
                } else {
                    searchWaiting = true;
                }
            }
            // Nachladen (Abnahme #1080): erst, wenn keine Seite einer Suche mehr wartet, und auf höchstens einem Platz.
            if (deferredRunning == 0 && !searchWaiting && foregroundRunning < limits.foreground()) {
                for (Iterator<Entry> it = foregroundQueue.iterator(); it.hasNext(); ) {
                    Entry entry = it.next();
                    if (!entry.deferred()) {
                        // Nicht gestartet, weil die Plätze voll sind: Die Suche geht vor.
                        break;
                    }
                    if (running(entry.key.sourceId(), false) < limits.perSource()) {
                        it.remove();
                        begin(entry, Priority.FOREGROUND);
                        start.add(entry);
                        break;
                    }
                }
            }
            AcquisitionStatus.Pause pause = pause();
            if (pause == AcquisitionStatus.Pause.COOLDOWN && !backgroundQueue.isEmpty() && !wakeScheduled) {
                // Weiter, sobald die Wartezeit nach der letzten Aktion des Vordergrunds um ist.
                wakeScheduled = true;
                long remaining = Math.max(0, lastForeground + resumeDelayNanos - System.nanoTime());
                Thread.ofVirtual().name("acquisition-resume").start(() -> {
                    try {
                        Thread.sleep(Duration.ofNanos(remaining).plusMillis(1));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    lock.lock();
                    try {
                        wakeScheduled = false;
                    } finally {
                        lock.unlock();
                    }
                    dispatch();
                });
            }
            if (pause == AcquisitionStatus.Pause.NONE) {
                for (Iterator<Entry> it = backgroundQueue.iterator();
                     it.hasNext() && backgroundRunning < limits.background(); ) {
                    Entry entry = it.next();
                    String sourceId = entry.key.sourceId();
                    if (running(sourceId, false) < limits.perSource()
                            && running(sourceId, true) < limits.backgroundPerSource()) {
                        it.remove();
                        begin(entry, Priority.BACKGROUND);
                        start.add(entry);
                    }
                }
            }
        } finally {
            lock.unlock();
        }
        for (Entry entry : start) {
            try {
                executor.execute(() -> run(entry));
            } catch (RejectedExecutionException e) {
                finish(entry, false, null);
            }
        }
        // Jede Änderung von Warteschlange, Platz oder Pause endet hier: Anfrage, Ende, Rückzug, Freigabe, Wartezeit.
        changed();
    }

    private void begin(Entry entry, Priority slot) {
        entry.running = true;
        entry.slot = slot;
        entry.deferredSlot = slot == Priority.FOREGROUND && entry.deferred();
        count(entry, 1);
    }

    private record Start(AccessContext caller, boolean strict, ChangeTrigger trigger) {
    }

    /** Recheck each request rather than the shared entry's original trigger. */
    private Start authorizedStart(Entry entry) {
        lock.lock();
        try {
            String source = entry.key.sourceId();
            List<Ticket> permitted = entry.tickets().stream()
                    .filter(ticket -> allowed.test(source, ticket.mode.trigger())
                            && !withheld.test(entry.key, ticket.mode.trigger())).toList();
            if (permitted.isEmpty()) {
                // Detach the denied entry before releasing the lock so a new explicit request can start independently.
                entries.remove(entry.key, entry);
                return null;
            }
            List<Ticket> background = permitted.stream().filter(ticket -> ticket.priority == Priority.BACKGROUND)
                    .toList();
            AccessContext caller = background.isEmpty()
                    ? entry.foreground.get(permitted.getFirst()) : background.getFirst().technicalCaller;
            boolean strict = !background.isEmpty() || permitted.stream().anyMatch(ticket -> ticket.mode.refresh());
            ChangeTrigger trigger = permitted.stream().map(ticket -> ticket.mode.trigger())
                    .filter(Objects::nonNull).findFirst().orElse(null);
            return new Start(caller, strict, trigger);
        } finally {
            lock.unlock();
        }
    }

    private void run(Entry entry) {
        boolean stored = false;
        RuntimeException failure = null;
        boolean again = false;
        try {
            Start start = authorizedStart(entry);
            if (start == null) {
                return;
            }
            Runnable call = () -> load.load(start.caller(), entry.key, start.strict());
            if (start.trigger() != null) {
                start.trigger().run(call);
            } else {
                call.run();
            }
            stored = true;
            NetworkState net = network;
            if (net != null) {
                net.succeeded();
            }
        } catch (RuntimeException e) {
            failure = e;
            again = again(entry, e);
            // Ohne Seiten-ID.
            LOG.log(System.Logger.Level.INFO, "Beschaffung einer Seite in {0} gescheitert ({1}){2}",
                    entry.key.sourceId(), describe(e), again ? "; sie wird erneut angefordert" : "");
        } finally {
            if (!again) {
                finish(entry, stored, failure);
            }
        }
    }

    /** Art und Grund eines Fehlschlags fürs Log, ohne Seiten-ID: etwa {@code SourceAccessException UNAVAILABLE}. */
    private static String describe(Throwable failure) {
        SourceAccessException access = access(failure);
        return failure.getClass().getName() + (access == null ? "" : " " + access.reason());
    }

    private static SourceAccessException access(Throwable failure) {
        Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Throwable current = failure; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof SourceAccessException access) {
                return access;
            }
        }
        return null;
    }

    /** Ob ein Fehlschlag vorübergehend ist: Netz, Quelle nicht erreichbar oder Zeit abgelaufen, Drosselung. */
    static boolean transientFailure(Throwable failure) {
        if (NetworkState.networkFailure(failure)) {
            return true;
        }
        SourceAccessException access = access(failure);
        return access != null && (access.reason() == SourceAccessException.Reason.UNAVAILABLE
                || access.reason() == SourceAccessException.Reason.RATE_LIMITED);
    }

    /**
     * Legt eine vorübergehend gescheiterte Seite zurück, statt sie scheitern zu lassen: Ihre Anfragen bleiben offen, der
     * Platz wird frei. Am Netz und vom Vordergrund gebraucht wartet sie auf das Netz, ohne Versuch zu verbrauchen; sonst
     * folgt nach der Wartezeit des Wiederanlaufs der nächste Versuch, solange welche übrig sind.
     *
     * @return ob die Seite erneut angefordert wird; sonst endet ihr Abruf als gescheitert
     */
    private boolean again(Entry entry, RuntimeException failure) {
        if (!transientFailure(failure)) {
            return false;
        }
        NetworkState net = network;
        RetrySettings settings;
        try {
            settings = retry.get();
        } catch (RuntimeException e) {
            settings = NO_RETRY;
        }
        boolean offline;
        Duration delay = null;
        lock.lock();
        try {
            if (closed || entries.get(entry.key) != entry || entry.tickets().isEmpty()) {
                return false;
            }
            // Nur wer selbst nicht auf das Netz wartet, meldet es: die Füllung des Hintergrunds tut das selbst.
            offline = net != null && !entry.foreground.isEmpty() && NetworkState.networkFailure(failure);
            if (!offline) {
                if (entry.retries >= settings.maxAttempts()) {
                    return false;
                }
                delay = settings.resumeDelay(entry.retries);
                entry.retries++;
            }
            if (entry.slot == Priority.FOREGROUND || !entry.foreground.isEmpty()) {
                lastForeground = System.nanoTime();
            }
            count(entry, -1);
            entry.running = false;
            entry.resting = true;
            resting.add(entry);
            finished.signalAll();
        } finally {
            lock.unlock();
        }
        if (offline) {
            net.failed(failure);
            net.permit().whenComplete((ignored, cancelled) -> requeue(entry));
        } else {
            CompletableFuture.delayedExecutor(delay.toMillis(), TimeUnit.MILLISECONDS).execute(() -> requeue(entry));
        }
        dispatch();
        return true;
    }

    /** Unter {@link #lock}: holt eine zurückgelegte Seite aus der Ruhe, ohne sie einzureihen. */
    private void wake(Entry entry) {
        entry.resting = false;
        resting.remove(entry);
    }

    /** Der nächste Versuch einer zurückgelegten Seite: wieder in die Warteschlange ihres jetzigen Bedarfs. */
    private void requeue(Entry entry) {
        lock.lock();
        try {
            if (!entry.resting) {
                // Schon wieder eingereiht (neuer Wunsch des Vordergrunds) oder beendet.
                return;
            }
            wake(entry);
            if (closed || entries.get(entry.key) != entry) {
                return;
            }
            if (entry.tickets().isEmpty()) {
                entries.remove(entry.key, entry);
                return;
            }
            entry.queued = entry.foreground.isEmpty() ? Priority.BACKGROUND : Priority.FOREGROUND;
            queue(entry.queued).add(entry);
        } finally {
            lock.unlock();
        }
        dispatch();
    }

    private void finish(Entry entry, boolean stored, RuntimeException failure) {
        List<Ticket> tickets;
        lock.lock();
        try {
            entries.remove(entry.key, entry);
            if (entry.slot == Priority.FOREGROUND || !entry.foreground.isEmpty()) {
                lastForeground = System.nanoTime();
            }
            count(entry, -1);
            tickets = entry.tickets();
            entry.foreground.clear();
            entry.background.clear();
            finished.signalAll();
        } finally {
            lock.unlock();
        }
        tickets.forEach(ticket -> {
            // Erst die Ursache, dann das Ergebnis: wer {@code false} sieht, findet auch den Grund (Anmeldung, Netz).
            ticket.failure = failure;
            ticket.done.complete(stored);
        });
        dispatch();
    }

    /**
     * Beendet den Planer: Wartendes entfällt (seine Anfragen gelten als abgebrochen), laufende Abrufe enden regulär und
     * ohne Unterbrechung; wartet auf sie.
     */
    @Override
    public void close() throws InterruptedException {
        List<Ticket> dropped = new ArrayList<>();
        lock.lock();
        try {
            if (!closed) {
                closed = true;
                for (Entry entry : List.copyOf(foregroundQueue)) {
                    dropped.addAll(entry.tickets());
                    entries.remove(entry.key, entry);
                }
                for (Entry entry : List.copyOf(backgroundQueue)) {
                    dropped.addAll(entry.tickets());
                    entries.remove(entry.key, entry);
                }
                for (Entry entry : List.copyOf(resting)) {
                    dropped.addAll(entry.tickets());
                    entries.remove(entry.key, entry);
                    entry.resting = false;
                }
                foregroundQueue.clear();
                backgroundQueue.clear();
                resting.clear();
            }
        } finally {
            lock.unlock();
        }
        dropped.forEach(ticket -> ticket.done.cancel(false));
        lock.lock();
        try {
            while (foregroundRunning + backgroundRunning > 0) {
                finished.await(30, TimeUnit.SECONDS);
                if (foregroundRunning + backgroundRunning > 0) {
                    LOG.log(System.Logger.Level.INFO, "Beschaffung endet noch; warte auf {0} laufende Abrufe",
                            foregroundRunning + backgroundRunning);
                }
            }
        } finally {
            lock.unlock();
        }
        if (owned != null) {
            // Kein Unterbrechen: es läuft nichts mehr.
            owned.shutdown();
        }
        notifier.close();
    }

    /** Eine Seite und wer sie braucht. */
    private static final class Entry {

        private final PageKey key;
        /** Wo die Seite wartet; nach dem Start ohne Bedeutung. */
        private Priority queued;
        private boolean running;
        /** Wartet auf ihren nächsten Versuch oder das Netz ({@link #resting}). */
        private boolean resting;
        /** Verbrauchte Wiederholungen nach vorübergehenden Fehlschlägen. */
        private int retries;
        /** Auf welchem Platz sie lädt. */
        private Priority slot;
        /** Ob der laufende Abruf einen Platz für Nachladen belegt ({@link Mode#deferred()}). */
        private boolean deferredSlot;
        private final Map<Ticket, AccessContext> foreground = new LinkedHashMap<>();
        private final List<Ticket> background = new ArrayList<>();

        private Entry(PageKey key, Priority queued) {
            this.key = key;
            this.queued = queued;
        }

        /** Ob nur Nachladen im Vordergrund die Seite braucht ({@link Mode#deferred()}). Unter {@link #lock}. */
        private boolean deferred() {
            if (foreground.isEmpty()) {
                return false;
            }
            for (Ticket ticket : foreground.keySet()) {
                if (!ticket.deferred) {
                    return false;
                }
            }
            return true;
        }

        private List<Ticket> tickets() {
            List<Ticket> all = new ArrayList<>(foreground.keySet());
            all.addAll(background);
            return all;
        }
    }

    /**
     * Eine Anfrage: {@link #done()} wird {@code true}, wenn die Seite im Cache liegt, {@code false}, wenn sie sich
     * nicht laden ließ, und ist abgebrochen nach {@link #cancel()} oder {@link #close()}.
     */
    public final class Ticket {

        private final Entry entry;
        private final Priority priority;
        private final CompletableFuture<Boolean> done = new CompletableFuture<>();
        private volatile RuntimeException failure;

        private final boolean deferred;
        private final Mode mode;
        private final AccessContext technicalCaller;

        private Ticket(Entry entry, Priority priority, boolean deferred, Mode mode, AccessContext technicalCaller) {
            this.entry = entry;
            this.priority = priority;
            this.deferred = deferred;
            this.mode = mode;
            this.technicalCaller = technicalCaller;
        }

        public CompletableFuture<Boolean> done() {
            return done;
        }

        /** Warum sich die Seite nicht laden ließ ({@link #done()} {@code false}), etwa fehlende Anmeldung; sonst leer. */
        public java.util.Optional<RuntimeException> failure() {
            return java.util.Optional.ofNullable(failure);
        }

        public Priority priority() {
            return priority;
        }

        /**
         * Zieht die Anfrage zurück. Wartet die Seite noch und braucht sie sonst niemand, entfällt ihr Abruf; braucht sie
         * nur noch der Hintergrund, rückt sie dorthin zurück, mit dem technischen Aufrufer. Ein laufender Abruf endet
         * regulär.
         *
         * @return {@code false}, wenn die Anfrage schon beendet war
         */
        public boolean cancel() {
            return cancel(false);
        }

        /**
         * Wie {@link #cancel()}, aber nur, solange der Abruf der Seite noch nicht läuft; ein laufender bleibt angefragt
         * und meldet sein Ende.
         *
         * @return {@code false}, wenn die Anfrage schon beendet war oder ihr Abruf läuft
         */
        public boolean cancelIfWaiting() {
            return cancel(true);
        }

        private boolean cancel(boolean onlyWaiting) {
            boolean demoted = false;
            lock.lock();
            try {
                if (done.isDone() || onlyWaiting && entry.running) {
                    return false;
                }
                if (priority == Priority.FOREGROUND) {
                    entry.foreground.remove(this);
                } else {
                    entry.background.remove(this);
                }
                if (!entry.running && entries.get(entry.key) == entry) {
                    if (entry.foreground.isEmpty() && entry.background.isEmpty()) {
                        queue(entry.queued).remove(entry);
                        entries.remove(entry.key, entry);
                        // Wartete sie auf ihren nächsten Versuch, entfällt er.
                        wake(entry);
                    } else if (!entry.resting && entry.foreground.isEmpty() && entry.queued == Priority.FOREGROUND) {
                        foregroundQueue.remove(entry);
                        backgroundQueue.add(entry);
                        entry.queued = Priority.BACKGROUND;
                        demoted = true;
                    }
                }
            } finally {
                lock.unlock();
            }
            boolean cancelled = done.cancel(false);
            if (demoted || cancelled) {
                dispatch();
            }
            return cancelled;
        }
    }
}
