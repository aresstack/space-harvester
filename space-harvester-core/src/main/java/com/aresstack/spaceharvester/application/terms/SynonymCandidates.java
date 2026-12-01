package com.aresstack.spaceharvester.application.terms;

import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingIndex;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingProvider;
import com.aresstack.spaceharvester.application.jobs.JobCancelledException;
import com.aresstack.spaceharvester.application.jobs.JobContext;
import com.aresstack.spaceharvester.application.jobs.JobFailedException;
import com.aresstack.spaceharvester.application.snapshot.PageHeader;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSet;
import com.aresstack.spaceharvester.application.sources.HarvestSource;
import com.aresstack.spaceharvester.application.sources.SourceCatalog;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kandidatengewinnung der Synonymerkennung (#336), Stufen A und B: Aus dem Begriffsindex eines Umfangs
 * ({@link SynonymScope}) entstehen Paare, die eine Prüfung lohnen, mit kurzen Fundstellen als Kontext. Ohne KI-Dienst;
 * Spring-, REST- und Swing-frei.
 *
 * <p>Stufe A, deterministisch:
 * <ul>
 *   <li>{@link SynonymCandidate.Reason#SPELLING}: gleicher Wortlaut bis auf Bindestrich, Leerraum, Umlautschreibung
 *       und ß. Flexionsformen ({@code Beleg}, {@code Belege}) sind keine Kandidaten.</li>
 *   <li>{@link SynonymCandidate.Reason#PHRASE}: ein Text sagt es („X, auch bezeichnet als Y“, „X, auch Y genannt“,
 *       „gleichbedeutend mit“, „synonym zu“, „auch bekannt als“, „(auch: Y)“); beide Seiten müssen Begriffe des
 *       Index sein. Geprüft werden die Texte, aus denen ohnehin Fundstellen gelesen werden.</li>
 *   <li>{@link SynonymCandidate.Reason#ACRONYM_SIBLINGS}: zwei bestätigte Ausschreibungen derselben Abkürzung.</li>
 *   <li>{@link SynonymCandidate.Reason#CONFIRMED_ELSEWHERE}: in einem anderen Geltungsbereich bestätigt, beide Begriffe
 *       kommen auch hier vor.</li>
 * </ul>
 * Stufe B, nur mit Embedding-Modell und nur für Begriffe mit Fundstellen aus freigegebenen Quellen: Je Begriff geht
 * ein kurzer Kontext (Begriff und Fundstellen) an das Modell; ähnliche Kontexte werden Kandidaten. Kein paarweiser
 * Vollvergleich: Zufallshyperebenen (LSH) sortieren die Vektoren in Eimer, verglichen wird nur innerhalb eines Eimers,
 * je Begriff bleiben die {@value #NEIGHBOURS} ähnlichsten. Ein solches Paar wird ohne Chat-Prüfung direkt ein
 * Synonymvorschlag (Angelo: nur das Embedding-Modell); die Chat-Prüfung (Stufe C) ist zuschaltbar.
 *
 * <p>Budget ({@link SynonymBudget}): höchstens {@code maxTerms} Begriffe, die mit den meisten Seiten zuerst, je
 * Begriff höchstens {@value #MAX_CONTEXTS} Fundstellen von verschiedenen Seiten; höchstens {@code maxEmbeddedTerms}
 * gehen an das Embedding-Modell. Ins Log kommen nur Anzahlen, nie Begriffe oder Text.
 */
public class SynonymCandidates {

    /** Fundstellen je Begriff, von verschiedenen Seiten. */
    static final int MAX_CONTEXTS = 4;
    /** Diese Arten sammelt ein Lauf, in dieser Reihenfolge: Ein Begriff beider Arten zählt als der ersten. */
    private static final List<TermKind> GATHERED_KINDS = List.of(TermKind.NOUN, TermKind.IDENTIFIER);
    /** Zeichen Kontext vor und nach einer Fundstelle. */
    static final int SNIPPET_CHARS = 120;
    /** So viele Seitentexte hält das Sammeln höchstens zugleich. */
    static final int TEXT_CACHE = 64;
    /** Größere Gruppen gleicher Faltung sind keine Schreibvarianten, sondern Rauschen. */
    static final int MAX_SPELLING_GROUP = 6;
    /** Zeichen des Kontexts je Begriff an das Embedding-Modell. */
    static final int MAX_CONTEXT_CHARS = 400;
    static final int EMBED_BATCH = 64;
    /** Unter dieser Kosinusähnlichkeit ist nichts ein Kandidat. */
    static final double MIN_SIMILARITY = 0.80;
    /** Je Begriff bleiben so viele Nachbarn. */
    static final int NEIGHBOURS = 3;
    static final int LSH_TABLES = 6;
    static final int LSH_BITS = 10;
    /** Ein Eimer mit mehr Vektoren wird nur bis hierher verglichen. */
    static final int MAX_BUCKET = 200;
    /** Höchstens so viele Wörter hat ein Begriff neben einer Formulierung. */
    static final int MAX_PHRASE_WORDS = 6;

    private static final System.Logger LOG = System.getLogger(SynonymCandidates.class.getName());
    private static final Pattern TOKEN = Pattern.compile("\\S+");
    private static final Pattern TRAILING = Pattern.compile("[\\s.,;:)!?»\"']+$");
    private static final Pattern LEADING = Pattern.compile("^[\\s(«\"']+");
    private static final Pattern SEPARATOR_BEFORE = Pattern.compile("[\\s,(:;–-]+$");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    /** Formulierungen; {@code b} benennt den zweiten Begriff, sonst steht er direkt dahinter. */
    private static final List<Pattern> PHRASES = List.of(
            Pattern.compile("(?iu)[,(]?\\s*auch\\s+bezeichnet\\s+als\\s+"),
            Pattern.compile("(?iu)[,(]?\\s*auch\\s+bekannt\\s+als\\s+"),
            Pattern.compile("(?iu)[,(]?\\s*gleichbedeutend\\s+mit\\s+"),
            Pattern.compile("(?iu)[,(]?\\s*synonym\\s+(?:zu|für|mit)\\s+"),
            Pattern.compile("(?iu)[,(]?\\s*auch\\s+(?<b>[\\p{L}\\p{N}][\\p{L}\\p{N} \\-]{1,79}?)\\s+genannt\\b"),
            Pattern.compile("(?iu)\\s*\\(\\s*auch\\s*:?\\s+(?<b>[^)]{2,80}?)\\s*\\)"));

    private final SourceCatalog catalog;
    private final TermIndex index;
    private final Function<PageKey, Optional<PageHeader>> headers;
    private final Function<PageKey, Optional<PageText>> texts;
    private final TermRelations relations;
    private final Supplier<Optional<EmbeddingProvider>> embeddings;
    private final Predicate<String> released;
    private final String processorVersion;
    /** Ob eine Seite auf der Liste freigegebener Seiten steht (ADR 0028); ohne Liste keine. */
    private volatile Predicate<PageKey> pageReleases = key -> false;
    /**
     * Die bestätigten Fachbegriffe des Glossars (normalisiert) für einen Umfang (K3); ohne Glossar keine. Nur gefragt,
     * wenn {@link SynonymBudget#glossaryTermsOnly()} an ist.
     */
    private volatile Function<SynonymScope, Set<String>> glossaryTerms = scope -> Set.of();
    /** Schon berechnete Vektoren je Modell und Eingabe (SY2); ohne Datenverzeichnis nur im Speicher. */
    private volatile SynonymVectorCache vectors = SynonymVectorCache.inMemory();
    /**
     * Je Seite, welche ihrer Einträge keine Fundstellen haben, für den zuletzt gelesenen Stand: Ein Lauf liest nur die
     * gespeicherten Einträge von Seiten, die neu sind oder deren Text sich geändert hat, und die der gewählten
     * Begriffe.
     */
    private final Map<PageKey, PageEntries> pageEntries = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * @param texts      aktueller projizierter Text einer Seite im Cache
     * @param embeddings das Embedding-Modell der wirksamen Konfiguration oder leer
     * @param released   ob Text dieser Quelle an den KI-Dienst gehen darf ({@code external-processing-sources})
     */
    public SynonymCandidates(SourceCatalog catalog, TermIndex index, Function<PageKey, Optional<PageHeader>> headers,
                             Function<PageKey, Optional<PageText>> texts, TermRelations relations,
                             Supplier<Optional<EmbeddingProvider>> embeddings, Predicate<String> released,
                             String processorVersion) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.index = Objects.requireNonNull(index, "index");
        this.headers = Objects.requireNonNull(headers, "headers");
        this.texts = Objects.requireNonNull(texts, "texts");
        this.relations = Objects.requireNonNull(relations, "relations");
        this.embeddings = Objects.requireNonNull(embeddings, "embeddings");
        this.released = Objects.requireNonNull(released, "released");
        this.processorVersion = Objects.requireNonNull(processorVersion, "processorVersion");
    }

    /**
     * Schließt die Liste freigegebener Seiten an (ADR 0028): Fundstellen einer Seite darauf gehen auch aus einer nicht
     * freigegebenen Quelle in die semantische Vorauswahl.
     */
    public void pageReleases(Predicate<PageKey> released) {
        this.pageReleases = Objects.requireNonNull(released, "released");
    }

    /**
     * Schließt das Glossar an (K3): Mit {@link SynonymBudget#glossaryTermsOnly()} zählen nur Paare, von denen
     * mindestens ein Begriff ein bestätigter Fachbegriff ist; diese Begriffe gehen beim Budget vor.
     */
    public void glossaryTerms(Function<SynonymScope, Set<String>> terms) {
        this.glossaryTerms = Objects.requireNonNull(terms, "terms");
    }

    /** Schließt den dauerhaften Vektor-Cache an (SY2). */
    public void vectors(SynonymVectorCache cache) {
        this.vectors = Objects.requireNonNull(cache, "cache");
    }

    /** Der angeschlossene Vektor-Cache, auch für den Stand je Quelle. */
    public SynonymVectorCache vectors() {
        return vectors;
    }

    /** Ob die Fundstelle an den KI-Dienst darf: ihre Quelle oder ihre Seite ist freigegeben. */
    private boolean released(RelationEvidence evidence) {
        return released.test(evidence.sourceId())
                || evidence.pageId() != null && pageReleases.test(new PageKey(evidence.sourceId(), evidence.pageId()));
    }

    /**
     * Ergebnis eines Durchgangs.
     *
     * @param candidates    die Kandidaten, je Paar einer, Regelgründe vor Ähnlichkeit
     * @param terms         betrachtete Begriffe nach dem Budget
     * @param embedded      Begriffe, die an das Embedding-Modell gingen
     * @param embeddingUsed ob Stufe B lief; {@code false} ohne Modell, ohne Budget oder nach einem Fehler des Dienstes
     * @param complete      ob jeder einbettbare Begriff einen Vektor hat; {@code false}, wenn das Budget für neue
     *                      Vektoren Begriffe übrig ließ (SY2) oder der Dienst scheiterte
     */
    public record Collected(List<SynonymCandidate> candidates, int terms, int embedded, boolean embeddingUsed,
                            boolean complete) {

        public Collected {
            candidates = List.copyOf(candidates);
        }

        public Collected(List<SynonymCandidate> candidates, int terms, int embedded, boolean embeddingUsed) {
            this(candidates, terms, embedded, embeddingUsed, true);
        }
    }

    /**
     * Stand einer Quelle für den automatischen Lauf (SY1): Fingerabdruck über die Einträge ihrer Seiten im
     * Begriffsindex (Schlüssel und Eingabe-Hash), die Freigabe der Quelle und die Kennung des Embedding-Modells (SY2),
     * damit ein Modellwechsel einen Lauf auslöst. Gleicher Stand heißt, ein Lauf fände nichts Neues. Nur Hashes und
     * Kennungen, keine Begriffe.
     */
    public String state(String sourceId) {
        return state(sourceId, false);
    }

    /**
     * Wie {@link #state(String)}; mit {@code glossaryTermsOnly} zählen auch die bestätigten Fachbegriffe der Quelle,
     * damit ein neu bestätigter Fachbegriff den nächsten automatischen Lauf auslöst (K3).
     */
    public String state(String sourceId, boolean glossaryTermsOnly) {
        java.security.MessageDigest digest;
        try {
            digest = java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 fehlt", e);
        }
        digest.update((released.test(sourceId) + "|" + embeddingModel().orElse("-") + "|").getBytes(
                java.nio.charset.StandardCharsets.UTF_8));
        if (glossaryTermsOnly) {
            digest.update(("glossary|" + String.join("\u0001", new java.util.TreeSet<>(
                    glossaryTerms.apply(SynonymScope.source(sourceId)))) + "|").getBytes(
                    java.nio.charset.StandardCharsets.UTF_8));
        }
        TermIndex.Filter filter = new TermIndex.Filter(Set.of(sourceId), null, null, null, processorVersion);
        // Nur Schlüssel und Eingabe-Hash, in einem Durchgang: keine ganzen Einträge, kein Weiterlesen je Stapel über
        // eine Bereichsabfrage (Angelo 01.12.2026). Derselbe Wert wie aus den Einträgen selbst.
        index.eachKey(filter, key -> digest.update((key.sortKey() + '\u0001' + key.inputSha256() + '\u0002')
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    /** Kennung des eingestellten Embedding-Modells oder leer ohne Modell. */
    public Optional<String> embeddingModel() {
        try {
            return embeddings.get().map(EmbeddingProvider::modelId);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static String sha256(String text) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 fehlt", e);
        }
    }

    /** Ob ein Embedding-Modell eingestellt ist (Stufe B); ohne bleiben nur die Regeln. */
    public boolean embeddingAvailable() {
        try {
            return embeddings.get().isPresent();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Sammelt die Kandidaten eines Umfangs.
     *
     * @param context Auftrag für Abbruch und Fortschritt oder {@code null}
     */
    public Collected collect(SynonymScope scope, SynonymBudget budget, JobContext context) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(budget, "budget");
        Run run = new Run(scope, budget, context);
        run.gather();
        List<Term> selected = run.select();
        run.hydrate(selected);
        run.spelling(selected);
        run.loadContexts(selected);
        run.acronymSiblings();
        run.confirmedElsewhere();
        boolean embedded = run.embed(selected);
        List<SynonymCandidate> candidates = run.merged();
        LOG.log(System.Logger.Level.INFO, "Synonymkandidaten: {0} Begriffe betrachtet, {1} eingebettet, {2} Kandidaten",
                selected.size(), run.embedded, candidates.size());
        return new Collected(candidates, selected.size(), run.embedded, embedded, run.complete);
    }

    /** Faltung für Schreibvarianten: Umlaute und ß ausgeschrieben, nur Buchstaben und Ziffern. */
    static String fold(String normalized) {
        StringBuilder out = new StringBuilder(normalized.length());
        for (char c : Normalizer.normalize(normalized, Normalizer.Form.NFC).toCharArray()) {
            switch (c) {
                case 'ä' -> out.append("ae");
                case 'ö' -> out.append("oe");
                case 'ü' -> out.append("ue");
                case 'ß' -> out.append("ss");
                default -> {
                    if (Character.isLetterOrDigit(c)) {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    /** Ein Begriff des Umfangs während des Laufs. */
    static final class Term {

        final String normalized;
        /** Wortlaut des ersten Eintrags; erst nach der Auswahl gelesen ({@code Run#hydrate}). */
        String term;
        final TermKind kind;
        int pages;
        /** Die ersten Einträge nach Schlüssel, bis zur Auswahl ohne Inhalt. */
        final List<Held> first = new ArrayList<>();
        final List<Sample> samples = new ArrayList<>();
        List<SynonymCandidate.Context> contexts;
        float[] vector;

        Term(String normalized, String term, TermKind kind) {
            this.normalized = normalized;
            this.term = term;
            this.kind = kind;
        }
    }

    /** Eine Fundstelle, noch ohne Text. */
    record Sample(PageKey page, TermOccurrence occurrence, String inputSha256) {
    }

    private record Neighbour(int index, double similarity) {
    }

    /**
     * Ein Eintrag, wie das Sammeln ihn behält: sein Schlüssel und, sobald gelesen, Wortlaut und erste Fundstelle.
     * Aus dem Schlüsselverzeichnis kommt er ohne Inhalt; gelesen werden nur die Einträge gewählter Begriffe.
     */
    static final class Held {

        final String sortKey;
        String term;
        Sample sample;

        Held(String sortKey) {
            this.sortKey = sortKey;
        }

        void read(TermPosting posting) {
            term = posting.term();
            sample = new Sample(posting.page(), posting.occurrences().get(0), posting.inputSha256());
        }
    }

    /**
     * Ein Begriff einer Art während eines Durchgangs in beliebiger Reihenfolge: wie viele Seiten und die
     * {@value #MAX_CONTEXTS} Einträge mit den kleinsten Schlüsseln ({@link TermIndex#ORDER}), aufsteigend. Das sind
     * dieselben, die ein Lesen in Schlüsselreihenfolge zuerst träfe.
     */
    static final class Gathered {

        int pages;
        int held;
        final Held[] first = new Held[MAX_CONTEXTS];

        /**
         * Zählt einen Eintrag und behält ihn, wenn er unter den kleinsten ist.
         *
         * @param ascending ob die Einträge aufsteigend nach Schlüssel kommen; dann braucht es keinen Vergleich
         * @return der behaltene Eintrag oder {@code null}
         */
        Held add(String sortKey, boolean ascending) {
            pages++;
            if (held == MAX_CONTEXTS && (ascending
                    || TermIndex.ORDER.compare(sortKey, first[held - 1].sortKey) >= 0)) {
                return null;
            }
            int at = held == MAX_CONTEXTS ? held - 1 : held++;
            while (!ascending && at > 0 && TermIndex.ORDER.compare(sortKey, first[at - 1].sortKey) < 0) {
                first[at] = first[at - 1];
                at--;
            }
            first[at] = new Held(sortKey);
            return first[at];
        }
    }

    /**
     * Welche Einträge einer Seite keine Fundstellen haben (der Prozessor {@code terms} schreibt höchstens
     * {@code TermProcessor.MAX_OCCURRENCES} je Seite), für einen Stand ihres Texts. Nur das steht nicht im
     * Schlüsselverzeichnis; für Seiten mit bekanntem Stand liest ein Lauf darum keine gespeicherten Einträge.
     *
     * @param inputSha256 Stand des Texts, aus dem die Einträge stammen
     * @param empty       Art und Suchwert ({@link TermIndex#groupKey}) der Einträge ohne Fundstellen
     */
    record PageEntries(String inputSha256, Set<String> empty) {
    }

    /** Ein Durchgang mit seinem Zustand. */
    private final class Run {

        private final SynonymScope scope;
        private final SynonymBudget budget;
        private final JobContext context;
        private final Set<String> sourceIds;
        private final Map<String, Term> terms = new HashMap<>();
        private final Map<String, SynonymCandidate> found = new LinkedHashMap<>();
        private final Set<PageKey> scanned = new HashSet<>();
        private final Map<PageKey, Optional<PageText>> current = new LinkedHashMap<>(TEXT_CACHE, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<PageKey, Optional<PageText>> eldest) {
                return size() > TEXT_CACHE;
            }
        };
        int embedded;
        boolean complete = true;

        Run(SynonymScope scope, SynonymBudget budget, JobContext context) {
            this.scope = scope;
            this.budget = budget;
            this.context = context;
            this.sourceIds = scope.global()
                    ? catalog.globalSearchSources().stream().map(HarvestSource::id).collect(java.util.stream.Collectors.toSet())
                    : catalog.find(scope.sourceId()).map(source -> Set.of(source.id())).orElse(Set.of());
        }

        private void checkpoint() {
            if (context != null) {
                context.checkpoint();
            }
        }

        /**
         * Erster Durchgang durch den Index: je Begriff Seitenzahl und die ersten {@value #MAX_CONTEXTS} Einträge, noch
         * ohne Text und ohne Inhalt. Gelesen wird das Schlüsselverzeichnis ({@link TermIndex#eachKey}); Einträge
         * veralteter oder nicht erfasster Seiten scheiden am Schlüssel aus. Gespeicherte Einträge liest der Lauf nur
         * für Seiten ohne bekannten Stand ({@link #pageEntries}), denn nur dort steht, welche Einträge keine
         * Fundstellen haben und darum nicht zählen. Ergebnis wie beim Lesen aller Einträge in Schlüsselreihenfolge: Hauptwörter vor
         * Bezeichnern, je Begriff die Einträge mit den kleinsten Schlüsseln.
         */
        void gather() {
            if (sourceIds.isEmpty()) {
                return;
            }
            // Kopfdaten einmal je Seite und Lauf: Ein Begriff kommt auf vielen Seiten vor, eine Seite trägt viele.
            Map<PageKey, Optional<PageHeader>> pageHeaders = new HashMap<>();
            Predicate<TermIndex.TermKey> current = key -> {
                Optional<PageHeader> header = pageHeaders.computeIfAbsent(key.page(), headers);
                return header.isPresent() && Objects.equals(key.revision(), header.get().revision())
                        && scope.covers(key.page().sourceId(), header.get().metadata().partitionKey());
            };
            Map<TermKind, Map<String, Gathered>> kinds = new java.util.EnumMap<>(TermKind.class);
            GATHERED_KINDS.forEach(kind -> kinds.put(kind, new HashMap<>()));
            Set<PageKey> seen = new HashSet<>();
            Set<PageKey> unknown = new HashSet<>();
            Map<PageKey, Optional<PageEntries>> known = new HashMap<>();
            int[] read = {0};
            checkpoint();
            index.eachKey(new TermIndex.Filter(sourceIds, null, null, null, processorVersion), key -> {
                if (++read[0] % TermIndex.MAX_BATCH == 0) {
                    checkpoint();
                }
                Map<String, Gathered> kind = kinds.get(key.kind());
                if (kind == null) {
                    return;
                }
                seen.add(key.page());
                if (!current.test(key)) {
                    return;
                }
                if (unknown.contains(key.page())) {
                    return;
                }
                // Je Seite einmal je Lauf am ersten Schlüssel entschieden: Ein paralleler Lauf kann den gemerkten
                // Stand unterdessen füllen, und eine Seite zählt nie teils über Schlüssel, teils über ihre Einträge.
                PageEntries entries = known.computeIfAbsent(key.page(), page -> Optional.ofNullable(
                        pageEntries.get(page)).filter(held -> held.inputSha256().equals(key.inputSha256())))
                        .orElse(null);
                if (entries == null) {
                    unknown.add(key.page());
                } else if (!entries.inputSha256().equals(key.inputSha256())) {
                    return;
                } else if (!entries.empty().contains(key.groupKey())) {
                    // Das Schlüsselverzeichnis kommt in Schlüsselreihenfolge.
                    kind.computeIfAbsent(key.normalized(), normalized -> new Gathered())
                            .add(key.sortKey(), true);
                }
            });
            // Seiten, die es in diesen Quellen nicht mehr gibt, braucht niemand mehr.
            pageEntries.keySet().removeIf(page -> sourceIds.contains(page.sourceId()) && !seen.contains(page));
            if (!unknown.isEmpty()) {
                readPages(unknown, current, kinds);
            }
            for (TermKind kind : GATHERED_KINDS) {
                for (Map.Entry<String, Gathered> entry : kinds.get(kind).entrySet()) {
                    Gathered gathered = entry.getValue();
                    Term term = terms.computeIfAbsent(entry.getKey(), normalized -> new Term(normalized, null, kind));
                    term.pages += gathered.pages;
                    for (int i = 0; i < gathered.held && term.first.size() < MAX_CONTEXTS; i++) {
                        term.first.add(gathered.first[i]);
                    }
                }
            }
        }

        /**
         * Liest die gespeicherten Einträge von Seiten ohne bekannten Stand und merkt sich ihre Einträge ohne
         * Fundstellen.
         */
        private void readPages(Set<PageKey> pages, Predicate<TermIndex.TermKey> current,
                               Map<TermKind, Map<String, Gathered>> kinds) {
            Map<PageKey, PageEntries> found = new HashMap<>();
            Set<PageKey> mixed = new HashSet<>();
            int[] read = {0};
            index.eachPosting(new TermIndex.Filter(sourceIds, null, null, null, processorVersion, null,
                    TermOrigin.PAGES, PageSet.ofKeys(pages)), key -> kinds.containsKey(key.kind())
                    && pages.contains(key.page()) && current.test(key), posting -> {
                if (++read[0] % TermIndex.MAX_BATCH == 0) {
                    checkpoint();
                }
                PageEntries entries = found.computeIfAbsent(posting.page(),
                        page -> new PageEntries(posting.inputSha256(), new HashSet<>()));
                if (!entries.inputSha256().equals(posting.inputSha256())) {
                    mixed.add(posting.page());
                }
                if (posting.occurrences().isEmpty()) {
                    entries.empty().add(TermIndex.groupKey(posting.normalized(), posting.kind()));
                    return;
                }
                Held held = kinds.get(posting.kind()).computeIfAbsent(posting.normalized(),
                        normalized -> new Gathered()).add(posting.sortKey(), false);
                if (held != null) {
                    held.read(posting);
                }
            });
            // Ein Stand, der sich während des Lesens änderte, wird beim nächsten Lauf neu gelesen.
            found.forEach((page, entries) -> {
                if (!mixed.contains(page)) {
                    pageEntries.put(page, new PageEntries(entries.inputSha256(), Set.copyOf(entries.empty())));
                }
            });
        }

        /**
         * Liest für die gewählten Begriffe die Einträge, die bisher nur als Schlüssel bekannt sind: Wortlaut und erste
         * Fundstelle. Höchstens {@value #MAX_CONTEXTS} je Begriff statt aller Einträge der Quelle.
         */
        void hydrate(List<Term> selected) {
            Map<String, Held> missing = new HashMap<>();
            for (Term term : selected) {
                for (Held held : term.first) {
                    if (held.sample == null) {
                        missing.put(held.sortKey, held);
                    }
                }
            }
            if (!missing.isEmpty()) {
                checkpoint();
                index.eachPosting(new TermIndex.Filter(sourceIds, null, null, null, processorVersion),
                        missing.keySet(), posting -> {
                            Held held = missing.get(posting.sortKey());
                            if (held != null && !posting.occurrences().isEmpty()) {
                                held.read(posting);
                            }
                        });
            }
            for (Term term : selected) {
                for (Held held : term.first) {
                    // Ein Eintrag, den es seit dem Sammeln nicht mehr gibt, fehlt bis zum nächsten Lauf.
                    if (held.sample != null) {
                        if (term.term == null) {
                            term.term = held.term;
                        }
                        term.samples.add(held.sample);
                    }
                }
                if (term.term == null) {
                    term.term = term.normalized;
                }
            }
        }

        /**
         * Die Begriffe mit den meisten Seiten zuerst, bis zum Budget; alle anderen kennt der Lauf danach nicht mehr,
         * damit auch Formulierungen, Akronym-Geschwister und anderswo Bestätigtes nur gewählte Begriffe paaren.
         */
        List<Term> select() {
            List<Term> ranked = new ArrayList<>(terms.values());
            ranked.sort(Comparator.comparingInt((Term term) -> -term.pages).thenComparing(term -> term.normalized));
            if (ranked.size() <= budget.maxTerms()) {
                return ranked;
            }
            List<Term> chosen = new ArrayList<>(ranked);
            if (budget.glossaryTermsOnly()) {
                // K3: Fachbegriffe gehen beim Budget vor, die übrigen bleiben als mögliche Synonyme dahinter.
                Set<String> technical = glossary();
                chosen.sort(Comparator.comparing((Term term) -> !technical.contains(term.normalized)));
            }
            Set<String> keep = new HashSet<>();
            chosen.subList(0, budget.maxTerms()).forEach(term -> keep.add(term.normalized));
            terms.keySet().retainAll(keep);
            // Die Reihenfolge bleibt die nach Seiten: Sie legt die Ausrichtung jedes Paars fest und damit den
            // Fingerabdruck des Urteils-Cache; das Häkchen „nur Fachbegriffe“ darf sie nicht drehen.
            List<Term> selected = new ArrayList<>(ranked);
            selected.removeIf(term -> !keep.contains(term.normalized));
            return selected;
        }

        void spelling(List<Term> selected) {
            Map<String, List<Term>> groups = new LinkedHashMap<>();
            for (Term term : selected) {
                groups.computeIfAbsent(fold(term.normalized), key -> new ArrayList<>()).add(term);
            }
            for (List<Term> group : groups.values()) {
                if (group.size() < 2 || group.size() > MAX_SPELLING_GROUP) {
                    continue;
                }
                for (int i = 0; i < group.size(); i++) {
                    for (int j = i + 1; j < group.size(); j++) {
                        add(group.get(i), group.get(j), SynonymCandidate.Reason.SPELLING, 0);
                    }
                }
            }
        }

        /** Liest die Fundstellen der gewählten Begriffe und prüft dabei jeden Text einmal auf Formulierungen. */
        void loadContexts(List<Term> selected) {
            int done = 0;
            for (Term term : selected) {
                if (done++ % 100 == 0) {
                    checkpoint();
                }
                contexts(term);
            }
            // Kandidaten der Regeln bekommen ihre Fundstellen jetzt, damit sie Belege und Kontext haben.
            for (SynonymCandidate candidate : new ArrayList<>(found.values())) {
                if (candidate.fromContext().isEmpty() || candidate.toContext().isEmpty()) {
                    Term from = terms.get(TermText.normalize(candidate.fromTerm()));
                    Term to = terms.get(TermText.normalize(candidate.toTerm()));
                    if (from != null && to != null) {
                        found.put(candidate.pairKey(), new SynonymCandidate(candidate.fromTerm(), candidate.toTerm(),
                                candidate.reason(), contexts(from), contexts(to), candidate.similarity()));
                    }
                }
            }
        }

        List<SynonymCandidate.Context> contexts(Term term) {
            if (term.contexts != null) {
                return term.contexts;
            }
            List<SynonymCandidate.Context> contexts = new ArrayList<>();
            for (Sample sample : term.samples) {
                Optional<PageText> text = text(sample.page()).filter(page -> page.inputSha256()
                        .equals(sample.inputSha256()));
                if (text.isEmpty() || sample.occurrence().end() > text.get().text().length()) {
                    continue;
                }
                contexts.add(context(contexts.size() + 1, text.get().text(), sample.page(), sample.occurrence(),
                        sample.inputSha256()));
            }
            term.contexts = List.copyOf(contexts);
            return term.contexts;
        }

        private SynonymCandidate.Context context(int id, String text, PageKey page, TermOccurrence occurrence,
                                                 String inputSha256) {
            TermQueries.Snippet snippet = TermQueries.snippet(text, occurrence, SNIPPET_CHARS);
            return new SynonymCandidate.Context(id, snippet.before() + "[[" + snippet.match() + "]]"
                    + snippet.after(), new RelationEvidence(page.sourceId(), page.pageId(), occurrence.start(),
                    occurrence.end(), inputSha256));
        }

        private Optional<PageText> text(PageKey key) {
            Optional<PageText> text = current.get(key);
            if (text == null) {
                try {
                    text = texts.apply(key);
                } catch (RuntimeException e) {
                    text = Optional.empty();
                }
                current.put(key, text);
            }
            if (text.isPresent() && scanned.add(key)) {
                phrases(key, text.get());
            }
            return text;
        }

        /** Formulierungen im Text einer Seite, beide Seiten müssen Begriffe des Umfangs sein. */
        private void phrases(PageKey page, PageText text) {
            String body = text.text();
            for (Pattern pattern : PHRASES) {
                Matcher matcher = pattern.matcher(body);
                while (matcher.find()) {
                    Span before = before(body, matcher.start());
                    if (before == null) {
                        continue;
                    }
                    Span after;
                    if (pattern.pattern().contains("<b>")) {
                        String named = matcher.group("b").strip();
                        Term term = terms.get(TermText.normalize(named));
                        after = term == null ? null : new Span(matcher.start("b"), matcher.start("b")
                                + named.length(), term);
                    } else {
                        after = after(body, matcher.end());
                    }
                    if (after == null || after.term == before.term) {
                        continue;
                    }
                    List<SynonymCandidate.Context> from = List.of(context(1, body, page,
                            new TermOccurrence(before.start, before.end), text.inputSha256()));
                    List<SynonymCandidate.Context> to = List.of(context(1, body, page,
                            new TermOccurrence(after.start, after.end), text.inputSha256()));
                    String key = pairKey(before.term, after.term);
                    if (!found.containsKey(key)) {
                        found.put(key, new SynonymCandidate(before.term.term, after.term.term,
                                SynonymCandidate.Reason.PHRASE, from, to, 0));
                    }
                }
            }
        }

        private record Span(int start, int end, Term term) {
        }

        /** Der längste bekannte Begriff, der direkt vor {@code position} endet. */
        private Span before(String body, int position) {
            int from = Math.max(0, position - 160);
            String window = body.substring(from, position);
            Matcher separator = SEPARATOR_BEFORE.matcher(window);
            int end = separator.find() ? separator.start() : window.length();
            window = window.substring(0, end);
            List<int[]> tokens = new ArrayList<>();
            Matcher token = TOKEN.matcher(window);
            while (token.find()) {
                tokens.add(new int[]{token.start(), token.end()});
            }
            for (int n = Math.min(MAX_PHRASE_WORDS, tokens.size()); n >= 1; n--) {
                int start = tokens.get(tokens.size() - n)[0];
                String candidate = window.substring(start);
                Matcher leading = LEADING.matcher(candidate);
                int skip = leading.find() ? leading.end() : 0;
                candidate = candidate.substring(skip);
                Term term = candidate.isEmpty() ? null : terms.get(TermText.normalize(candidate));
                if (term != null) {
                    return new Span(from + start + skip, from + end, term);
                }
            }
            return null;
        }

        /** Der längste bekannte Begriff, der bei {@code position} beginnt. */
        private Span after(String body, int position) {
            int to = Math.min(body.length(), position + 160);
            String window = body.substring(position, to);
            List<int[]> tokens = new ArrayList<>();
            Matcher token = TOKEN.matcher(window);
            while (token.find() && tokens.size() < MAX_PHRASE_WORDS) {
                tokens.add(new int[]{token.start(), token.end()});
            }
            for (int n = tokens.size(); n >= 1; n--) {
                String candidate = window.substring(0, tokens.get(n - 1)[1]);
                Matcher trailing = TRAILING.matcher(candidate);
                if (trailing.find()) {
                    candidate = candidate.substring(0, trailing.start());
                }
                Term term = candidate.isEmpty() ? null : terms.get(TermText.normalize(candidate));
                if (term != null) {
                    return new Span(position, position + candidate.length(), term);
                }
            }
            return null;
        }

        /** Zwei bestätigte Ausschreibungen derselben Abkürzung, deren Geltungsbereich diesen Umfang berührt. */
        void acronymSiblings() {
            Map<String, List<TermRelation>> byAcronym = new LinkedHashMap<>();
            for (TermRelation relation : relations.stored()) {
                if (relation.type() == RelationType.ABBREVIATION && relation.status() == ReviewStatus.CONFIRMED
                        && touches(relation.scope())) {
                    byAcronym.computeIfAbsent(TermText.normalize(relation.fromTerm()), key -> new ArrayList<>())
                            .add(relation);
                }
            }
            for (List<TermRelation> expansions : byAcronym.values()) {
                for (int i = 0; i < expansions.size(); i++) {
                    for (int j = i + 1; j < expansions.size(); j++) {
                        TermRelation a = expansions.get(i);
                        TermRelation b = expansions.get(j);
                        if (TermText.normalize(a.toTerm()).equals(TermText.normalize(b.toTerm()))) {
                            continue;
                        }
                        String key = pairKey(a.toTerm(), b.toTerm());
                        if (!found.containsKey(key)) {
                            found.put(key, new SynonymCandidate(a.toTerm(), b.toTerm(),
                                    SynonymCandidate.Reason.ACRONYM_SIBLINGS, contextsOf(a.toTerm(), a.evidence()),
                                    contextsOf(b.toTerm(), b.evidence()), 0));
                        }
                    }
                }
            }
        }

        /** Fundstellen eines Begriffs: aus dem Index, sonst aus den Belegen einer Beziehung. */
        private List<SynonymCandidate.Context> contextsOf(String term, List<RelationEvidence> evidence) {
            Term known = terms.get(TermText.normalize(term));
            if (known != null) {
                List<SynonymCandidate.Context> contexts = contexts(known);
                if (!contexts.isEmpty()) {
                    return contexts;
                }
            }
            List<SynonymCandidate.Context> contexts = new ArrayList<>();
            for (RelationEvidence e : evidence) {
                if (contexts.size() >= MAX_CONTEXTS || !sourceIds.contains(e.sourceId())) {
                    continue;
                }
                PageKey page = new PageKey(e.sourceId(), e.pageId());
                Optional<PageHeader> header = headers.apply(page);
                if (header.isEmpty() || !scope.covers(e.sourceId(), header.get().metadata().partitionKey())) {
                    continue;
                }
                Optional<PageText> text = text(page).filter(t -> t.inputSha256().equals(e.inputSha256()));
                if (text.isEmpty() || e.end() > text.get().text().length()) {
                    continue;
                }
                contexts.add(context(contexts.size() + 1, text.get().text(), page,
                        new TermOccurrence(e.start(), e.end()), e.inputSha256()));
            }
            return contexts;
        }

        /** Ob eine Beziehung dieses Geltungsbereichs in diesem Umfang gilt. */
        private boolean touches(RelationScope relationScope) {
            if (relationScope.global()) {
                return true;
            }
            if (scope.global()) {
                return sourceIds.contains(relationScope.sourceId());
            }
            return relationScope.sourceId().equals(scope.sourceId())
                    && (relationScope.spaceKey() == null || scope.spaceKey() == null
                    || relationScope.spaceKey().equals(scope.spaceKey()));
        }

        /** Bestätigte Synonyme und Varianten eines anderen Geltungsbereichs, deren Begriffe auch hier vorkommen. */
        void confirmedElsewhere() {
            RelationScope own = scope.relationScope();
            for (TermRelation relation : relations.stored()) {
                if (relation.status() != ReviewStatus.CONFIRMED || relation.scope().global()
                        || relation.scope().equals(own)
                        || relation.type() != RelationType.SYNONYM && relation.type() != RelationType.VARIANT) {
                    continue;
                }
                Term from = terms.get(TermText.normalize(relation.fromTerm()));
                Term to = terms.get(TermText.normalize(relation.toTerm()));
                if (from != null && to != null) {
                    add(from, to, SynonymCandidate.Reason.CONFIRMED_ELSEWHERE, 0);
                }
            }
        }

        /** Stufe B: Kontexte freigegebener Quellen einbetten und Nachbarn über Zufallshyperebenen finden. */
        boolean embed(List<Term> selected) {
            if (budget.maxEmbeddedTerms() == 0) {
                return false;
            }
            Optional<EmbeddingProvider> provider;
            try {
                provider = embeddings.get();
            } catch (RuntimeException e) {
                provider = Optional.empty();
            }
            if (provider.isEmpty()) {
                return false;
            }
            // SY2: Begriffe mit Vektor im Cache zählen nicht gegen das Budget, das gilt nur für neue Vektoren.
            String modelId = provider.get().modelId();
            int dimensions = provider.get().dimensions();
            SynonymVectorCache cache = vectors;
            List<Term> embeddable = new ArrayList<>();
            List<Term> fresh = new ArrayList<>();
            List<String> inputs = new ArrayList<>();
            List<String> hashes = new ArrayList<>();
            List<String> used = new ArrayList<>();
            for (Term term : selected) {
                String input = embeddingInput(term);
                if (input == null) {
                    continue;
                }
                String hash = sha256(input);
                used.add(hash);
                Optional<float[]> cached = cache.find(modelId, hash).filter(vector -> vector.length == dimensions);
                if (cached.isPresent()) {
                    term.vector = cached.get();
                    embeddable.add(term);
                } else if (fresh.size() < budget.maxEmbeddedTerms()) {
                    embeddable.add(term);
                    fresh.add(term);
                    inputs.add(input);
                    hashes.add(hash);
                } else {
                    complete = false;
                }
            }
            if (embeddable.size() < 2) {
                return false;
            }
            Map<String, SynonymVectorCache.Entry> computed = new HashMap<>();
            try {
                for (int from = 0; from < inputs.size(); from += EMBED_BATCH) {
                    checkpoint();
                    List<String> batch = inputs.subList(from, Math.min(inputs.size(), from + EMBED_BATCH));
                    List<float[]> vectors = provider.get().embed(batch);
                    if (vectors.size() != batch.size()) {
                        throw new IllegalStateException("Antwort passt nicht zur Anfrage");
                    }
                    for (int i = 0; i < batch.size(); i++) {
                        float[] vector = vectors.get(i);
                        if (vector.length != dimensions) {
                            throw new IllegalStateException("Vektorlänge passt nicht zum Modell");
                        }
                        Term term = fresh.get(from + i);
                        term.vector = EmbeddingIndex.normalized(vector);
                        computed.put(hashes.get(from + i), new SynonymVectorCache.Entry(term.vector,
                                releasedPages(term)));
                    }
                }
            } catch (JobCancelledException | JobFailedException e) {
                // Abbruch oder Frist des Auftrags: kein Dienstfehler, der Lauf endet; Fertiges bleibt im Cache.
                cache.putAll(modelId, computed);
                throw e;
            } catch (RuntimeException e) {
                // Nur der Typ ins Log; die übrigen Stufen bleiben nutzbar.
                LOG.log(System.Logger.Level.WARNING, "Semantische Vorauswahl der Synonyme übersprungen ({0})",
                        e.getClass().getName());
                cache.putAll(modelId, computed);
                embeddable.forEach(term -> term.vector = null);
                complete = false;
                return false;
            }
            cache.putAll(modelId, computed);
            // SY2: Nach einem vollständigen Lauf über eine ganze Quelle fallen ihre ungenutzten Vektoren weg.
            if (complete && !scope.global() && scope.spaceKey() == null) {
                cache.retainSource(scope.sourceId(), modelId, Set.copyOf(used));
            }
            embedded = embeddable.size();
            neighbours(embeddable, dimensions, modelId);
            return true;
        }

        /** Die Seiten der freigegebenen Fundstellen, aus denen die Eingabe eines Begriffs stammt. */
        private Set<PageKey> releasedPages(Term term) {
            Set<PageKey> pages = new HashSet<>();
            for (SynonymCandidate.Context context : contexts(term)) {
                if (released(context.evidence()) && context.evidence().pageId() != null) {
                    pages.add(new PageKey(context.evidence().sourceId(), context.evidence().pageId()));
                }
            }
            return pages;
        }

        /** Begriff und Fundstellen aus freigegebenen Quellen oder Seiten oder {@code null} ohne solche. */
        private String embeddingInput(Term term) {
            StringBuilder input = new StringBuilder(term.term).append(": ");
            boolean any = false;
            for (SynonymCandidate.Context context : contexts(term)) {
                if (!released(context.evidence())) {
                    continue;
                }
                if (any) {
                    input.append(" … ");
                }
                input.append(WHITESPACE.matcher(context.text().replace("[[", "").replace("]]", ""))
                        .replaceAll(" ").strip());
                any = true;
                if (input.length() >= MAX_CONTEXT_CHARS) {
                    break;
                }
            }
            if (!any) {
                return null;
            }
            return input.length() > MAX_CONTEXT_CHARS ? input.substring(0, MAX_CONTEXT_CHARS) : input.toString();
        }

        private void neighbours(List<Term> embeddable, int dimensions, String modelId) {
            Random random = new Random(modelId.hashCode() * 31L + dimensions);
            List<List<Neighbour>> nearest = new ArrayList<>();
            for (int i = 0; i < embeddable.size(); i++) {
                nearest.add(new ArrayList<>());
            }
            Set<Long> compared = new HashSet<>();
            for (int table = 0; table < LSH_TABLES; table++) {
                checkpoint();
                float[][] planes = new float[LSH_BITS][dimensions];
                for (float[] plane : planes) {
                    for (int d = 0; d < dimensions; d++) {
                        plane[d] = (float) random.nextGaussian();
                    }
                }
                Map<Integer, List<Integer>> buckets = new HashMap<>();
                for (int i = 0; i < embeddable.size(); i++) {
                    int signature = 0;
                    for (int bit = 0; bit < LSH_BITS; bit++) {
                        if (dot(planes[bit], embeddable.get(i).vector) >= 0) {
                            signature |= 1 << bit;
                        }
                    }
                    buckets.computeIfAbsent(signature, key -> new ArrayList<>()).add(i);
                }
                for (List<Integer> bucket : buckets.values()) {
                    int size = Math.min(bucket.size(), MAX_BUCKET);
                    for (int a = 0; a < size; a++) {
                        for (int b = a + 1; b < size; b++) {
                            int i = bucket.get(a);
                            int j = bucket.get(b);
                            if (!compared.add((long) Math.min(i, j) << 32 | Math.max(i, j))) {
                                continue;
                            }
                            double similarity = dot(embeddable.get(i).vector, embeddable.get(j).vector);
                            if (similarity >= MIN_SIMILARITY) {
                                nearest.get(i).add(new Neighbour(j, similarity));
                                nearest.get(j).add(new Neighbour(i, similarity));
                            }
                        }
                    }
                }
            }
            for (int i = 0; i < embeddable.size(); i++) {
                List<Neighbour> list = nearest.get(i);
                list.sort(Comparator.comparingDouble((Neighbour n) -> -n.similarity()).thenComparingInt(Neighbour::index));
                for (Neighbour neighbour : list.subList(0, Math.min(NEIGHBOURS, list.size()))) {
                    add(embeddable.get(i), embeddable.get(neighbour.index()), SynonymCandidate.Reason.EMBEDDING,
                            neighbour.similarity());
                }
            }
        }

        private void add(Term from, Term to, SynonymCandidate.Reason reason, double similarity) {
            String key = pairKey(from, to);
            SynonymCandidate existing = found.get(key);
            if (existing == null) {
                found.put(key, new SynonymCandidate(from.term, to.term, reason,
                        from.contexts == null ? List.of() : from.contexts,
                        to.contexts == null ? List.of() : to.contexts, similarity));
            } else if (existing.similarity() == 0 && similarity > 0) {
                found.put(key, new SynonymCandidate(existing.fromTerm(), existing.toTerm(), existing.reason(),
                        existing.fromContext(), existing.toContext(), similarity));
            }
        }

        private static String pairKey(Term a, Term b) {
            return a.normalized.compareTo(b.normalized) <= 0 ? a.normalized + '\u0000' + b.normalized
                    : b.normalized + '\u0000' + a.normalized;
        }

        private static String pairKey(String a, String b) {
            String from = TermText.normalize(a);
            String to = TermText.normalize(b);
            return from.compareTo(to) <= 0 ? from + '\u0000' + to : to + '\u0000' + from;
        }

        /** Regelgründe zuerst, dann Ähnlichkeit absteigend; Kandidaten ohne Fundstellen entfallen. */
        /** Die bestätigten Fachbegriffe des Umfangs, einmal je Lauf gelesen. */
        private Set<String> glossary;

        Set<String> glossary() {
            if (glossary == null) {
                glossary = Set.copyOf(glossaryTerms.apply(scope));
            }
            return glossary;
        }

        List<SynonymCandidate> merged() {
            List<SynonymCandidate> list = new ArrayList<>();
            Set<String> technical = budget.glossaryTermsOnly() ? glossary() : null;
            for (SynonymCandidate candidate : found.values()) {
                if (candidate.fromContext().isEmpty() || candidate.toContext().isEmpty()) {
                    continue;
                }
                if (technical != null && !technical.contains(TermText.normalize(candidate.fromTerm()))
                        && !technical.contains(TermText.normalize(candidate.toTerm()))) {
                    continue;
                }
                list.add(candidate);
            }
            list.sort(Comparator.comparingInt((SynonymCandidate c) -> c.reason().ordinal())
                    .thenComparingDouble(c -> -c.similarity()).thenComparing(SynonymCandidate::pairKey));
            return list;
        }

        private static double dot(float[] a, float[] b) {
            double sum = 0;
            for (int i = 0; i < a.length; i++) {
                sum += (double) a[i] * b[i];
            }
            return sum;
        }
    }
}
