package com.aresstack.spaceharvester.application.enrichment.embedding;

import com.aresstack.spaceharvester.application.assets.DocumentKey;
import com.aresstack.spaceharvester.application.enrichment.DocumentPosition;
import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentOutput;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentProcessor;
import com.aresstack.spaceharvester.application.enrichment.JsonText;
import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.enrichment.ProcessingNotAllowedException;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Embeddings als Anreicherung (ADR 0004): zerlegt die Textprojektion in Stücke, bettet sie über den
 * {@link EmbeddingProvider} ein und liefert
 * {@code {"model","dimensions","chunks":[{"charStart","charEnd","section","vector":[…]}]}}.
 *
 * <p>Zerlegung (#181, wie {@code KnowledgeChunker} im Enterprise AI Client): Abschnitte sind harte Grenzen. Innerhalb
 * eines Abschnitts werden Sätze bis zum Token-Budget der {@link TextSegmentation} gepackt (Standard 350 Tokens,
 * gezählt nach Wörtern und Symbolen); das nächste Stück
 * beginnt mit dem letzten Satz des vorigen. Ein Satz über dem Budget wird an Wortgrenzen geteilt. Eine Zeichengrenze
 * je Stück gibt es wie dort nur, wenn {@link #maxChunkChars} gesetzt ist (Schutz für Dienste mit Zeichengrenze;
 * {@code 0}, der Standard, schaltet sie ab). Eingebettet wird jedes Stück mit der Überschriftenkette seines
 * Abschnitts davor, wenn es nicht selbst mit der Überschrift beginnt; die Kette belegt wie {@code fitHeading} dort
 * höchstens das halbe Token-Budget, äußere Überschriften entfallen zuerst. {@code charStart}/{@code charEnd} bleiben
 * Stellen in der Textprojektion. Anders als dort entstehen die Stücke als Ausschnitte des Textes, damit Treffer auf
 * ihre Stelle zeigen.
 *
 * <p>Länge der Anfrage (#181, wie {@code RetrieveKnowledgeUseCase.MAX_QUERY_TOKENS} im Enterprise AI Client): Eine
 * Suchanfrage über dem Token-Budget der {@link TextSegmentation} (dieselbe Grenze wie für die eingebetteten Stücke,
 * {@code embedding-chunk-tokens}) wird vor dem Einbetten an einer Wortgrenze gekürzt, statt den Dienst mit einem Text
 * über dessen Tokengrenze scheitern zu lassen. Ins Log kommen nur die Tokenzahlen, nie die Anfrage.
 *
 * <p>Die Version enthält Modell und Dimension: Ein Modellwechsel macht genau diese Ergebnisse veraltet, wie eine neue
 * Prozessorversion. Wie jeder Prozessor sieht er nur die sichere Projektion, nie Makroinhalte oder Anhänge.
 */
public class EmbeddingProcessor implements EnrichmentProcessor {

    /** Version der Zerlegung und des Ergebnisformats; 2 seit der Zerlegung nach Sätzen und Token-Budget (#181). */
    static final String FORMAT = "2";
    /** Kürzung der Überschriftenkette wie {@code KnowledgeChunker.fitHeading} im Enterprise AI Client. */
    static final String HEADING = "heading:eac";

    private static final System.Logger LOG = System.getLogger(EmbeddingProcessor.class.getName());

    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9._@/:-]{1,100}");

    private final Supplier<EmbeddingProvider> provider;
    private final int maxChunkChars;
    private final TextSegmentation segmentation;
    private final Predicate<String> sources;
    /** Seiten der Liste freigegebener Seiten (ADR 0028), auch aus nicht freigegebenen Quellen. */
    private final Predicate<PageKey> pages;
    private final boolean remote;
    /** Absätze wie askai arch statt fester Stücke; {@code null}: Zerlegung nach Token-Budget. */
    private final PassageChunking passages;
    /** Satzvektoren, die {@code embedding} und {@code passages} teilen; alle abgeleiteten Prozessoren dieselben. */
    private final SentenceVectors sentenceVectors;

    /** Für alle Quellen, im aufrufenden Thread (Tests, eingebettete Modelle). */
    public EmbeddingProcessor(EmbeddingProvider provider, int maxChunkChars, TextSegmentation segmentation) {
        this(fixed(provider), maxChunkChars, segmentation, sourceId -> true, false);
    }

    /**
     * Für einen externen Dienst (ADR 0011): nur Seiten aus Quellen, deren Inhalte an ihn gehen dürfen, und im
     * Hintergrund von {@link com.aresstack.spaceharvester.application.enrichment.Enrichments}.
     *
     * @param mayProcessExternally ob Inhalte der Quelle an den Dienst gehen dürfen
     */
    public EmbeddingProcessor(EmbeddingProvider provider, int maxChunkChars, TextSegmentation segmentation,
                              Predicate<String> mayProcessExternally) {
        this(fixed(provider), maxChunkChars, segmentation, mayProcessExternally, true);
    }

    /**
     * Mit austauschbarem Modell (Konfiguration zur Laufzeit, ADR 0015): {@code provider} liefert das aktuelle Modell
     * oder {@code null}, solange keines eingestellt ist; dann bettet der Prozessor nichts ein ({@link #available()}).
     * Ein Wechsel ändert {@link #version()}: Die Vektoren des alten Modells gelten als veraltet und werden ohne neuen
     * Abruf der Seiten aus dem Cache neu berechnet, sobald die Suche sie braucht. Wer das Modell setzt, prüft es vorher
     * mit {@link #check(EmbeddingProvider)}.
     *
     * @param mayProcessExternally ob Inhalte der Quelle an den Dienst gehen dürfen; wird bei jeder Seite neu gefragt
     */
    public EmbeddingProcessor(Supplier<EmbeddingProvider> provider, int maxChunkChars, TextSegmentation segmentation,
                              Predicate<String> mayProcessExternally) {
        this(provider, maxChunkChars, segmentation, mayProcessExternally, true);
    }

    private EmbeddingProcessor(Supplier<EmbeddingProvider> provider, int maxChunkChars,
                               TextSegmentation segmentation, Predicate<String> sources, boolean remote) {
        this.segmentation = Objects.requireNonNull(segmentation, "segmentation");
        this.sources = Objects.requireNonNull(sources, "sources");
        this.pages = key -> false;
        this.remote = remote;
        this.provider = Objects.requireNonNull(provider, "provider");
        if (maxChunkChars != 0 && maxChunkChars < 100) {
            throw new IllegalArgumentException("maxChunkChars muss 0 (ohne Zeichengrenze) oder mindestens 100 sein");
        }
        this.maxChunkChars = maxChunkChars;
        this.passages = null;
        this.sentenceVectors = new SentenceVectors();
    }

    private EmbeddingProcessor(EmbeddingProcessor base, PassageChunking passages, Predicate<PageKey> pages) {
        this.segmentation = base.segmentation;
        this.sources = base.sources;
        this.pages = pages;
        this.remote = base.remote;
        this.provider = base.provider;
        this.maxChunkChars = base.maxChunkChars;
        this.passages = passages;
        this.sentenceVectors = base.sentenceVectors;
    }

    /**
     * Derselbe Prozessor, der wie {@code IndexKnowledgeUseCase.withPassages} im Enterprise AI Client je semantischem
     * Absatz ein eigenes Embedding bildet (#181, ADR 0020) statt Sätze bis zum Token-Budget zu packen. Die Sätze für die
     * Themengrenzen bettet dasselbe Modell ein; nur bei gesetzter Zeichengrenze wird ein Absatz darüber wie bisher geteilt.
     * Die Version nennt die Zerlegung: Vorhandene Embeddings veralten und werden aus dem Cache neu berechnet.
     */
    public EmbeddingProcessor withPassages(PassageChunking value) {
        return new EmbeddingProcessor(this, Objects.requireNonNull(value, "passages"), pages);
    }

    /**
     * Derselbe Prozessor, der zusätzlich die Seiten der Liste freigegebener Seiten einbettet (ADR 0028), auch wenn ihre
     * Quelle nicht freigegeben ist; die Liste wird bei jeder Seite neu gefragt.
     */
    public EmbeddingProcessor withPageReleases(Predicate<PageKey> released) {
        return new EmbeddingProcessor(this, passages, Objects.requireNonNull(released, "released"));
    }

    /** Ob die Stücke semantische Absätze sind ({@link #withPassages}). */
    public boolean passages() {
        return passages != null;
    }

    /** Ob die Absätze ({@link #passages}) Sätze aus einem Satzmodell bilden statt aus dem Regel-Splitter. */
    public boolean sentenceModel() {
        return passages != null && passages.sentenceModel();
    }

    private static Supplier<EmbeddingProvider> fixed(EmbeddingProvider provider) {
        check(Objects.requireNonNull(provider, "provider"));
        return () -> provider;
    }

    /**
     * Prüft Modellkennung und Dimension eines Modells, bevor es eingesetzt wird.
     *
     * @throws IllegalArgumentException wenn Kennung oder Dimension unbrauchbar sind
     */
    /** Das Modell dieses Augenblicks oder leer, wenn gerade keines eingestellt ist (ADR 0015). */
    public Optional<EmbeddingProvider> currentProvider() {
        return Optional.ofNullable(provider.get());
    }

    public static void check(EmbeddingProvider provider) {
        if (!MODEL_ID.matcher(provider.modelId()).matches()) {
            throw new IllegalArgumentException("Ungültige Modellkennung");
        }
        if (provider.dimensions() < 1 || provider.dimensions() > 4096) {
            throw new IllegalArgumentException("Dimension muss zwischen 1 und 4096 liegen");
        }
    }

    /** Ob gerade ein Modell eingestellt ist. */
    public boolean available() {
        return provider.get() != null;
    }

    /** Das aktuelle Modell. */
    private EmbeddingProvider provider() {
        EmbeddingProvider current = provider.get();
        if (current == null) {
            throw new EmbeddingUnavailableException("Kein Embedding-Modell eingestellt");
        }
        return current;
    }

    @Override
    public String id() {
        return "embedding";
    }

    /**
     * Ein Embedding veraltet nur mit Text oder Version. Ohne das Ergebnis beantwortet, denn es trägt alle Vektoren:
     * Die Suche fragt je Treffer nach dem Stand und läse sie sonst jedes Mal mit.
     */
    @Override
    public boolean outdated(com.aresstack.spaceharvester.application.enrichment.EnrichmentStore.State stored,
                            Supplier<Enrichment> result) {
        return false;
    }

    @Override
    public boolean appliesTo(PageKey key) {
        return covers(key);
    }

    /** Ob Inhalte dieser Quelle als Ganzes eingebettet werden; ohne Modell keine. */
    public boolean covers(String sourceId) {
        return available() && sources.test(sourceId);
    }

    /** Ob diese Seite eingebettet wird: ihre Quelle oder sie selbst ist freigegeben (ADR 0028); ohne Modell keine. */
    public boolean covers(PageKey key) {
        return available() && released(key);
    }

    /** Ob die Seite an den Dienst gehen darf, unabhängig vom Modell: Quelle freigegeben oder Seite auf der Liste. */
    public boolean released(PageKey key) {
        return sources.test(key.sourceId()) || pages.test(key);
    }

    /** Ob die Seite auf der Liste freigegebener Seiten steht (ADR 0028), gleich, ob ihre Quelle freigegeben ist. */
    public boolean pageReleased(PageKey key) {
        return pages.test(key);
    }

    @Override
    public boolean background() {
        return remote;
    }

    @Override
    public String version() {
        EmbeddingProvider current = provider.get();
        return current == null ? "off" : version(current);
    }

    private String version(EmbeddingProvider current) {
        return FORMAT + "+" + current.modelId() + "+" + current.dimensions() + "+" + maxChunkChars + "+"
                + segmentation.id() + "+" + HEADING + (passages == null ? "" : "+passages:" + passages.fingerprint());
    }

    /**
     * Prüft die Freigabe der Quelle erst hier, beim Rechnen: Eine Berechnung, die vor dem Entzug eingereiht wurde,
     * schickt danach nichts mehr an den Dienst (ADR 0015).
     *
     * @throws ProcessingNotAllowedException wenn Inhalte der Quelle nicht an den Dienst gehen dürfen
     */
    @Override
    public EnrichmentOutput process(PageKey key, PageText text) {
        if (!released(key)) {
            throw new ProcessingNotAllowedException("Seite nicht für den KI-Dienst freigegeben");
        }
        // Auch jede Anfrage danach prüft die Freigabe, unmittelbar bevor sie hinausgeht (ServiceRelease).
        return ServiceRelease.during(() -> released(key), () -> process(text));
    }

    /** Auch Anhänge und enthaltene Dateien (ADR 0026, AP9a), mit der Grenze je Dokument. */
    @Override
    public boolean documents() {
        return true;
    }

    /**
     * Ein Abschnitt eines Dokuments: an das Modell geht höchstens, was die Grenze je Dokument nach den Abschnitten davor
     * noch zulässt ({@link DocumentPosition#embeddingBudget()}). Eine Kürzung steht als {@code cut} im Ergebnis: Grenze,
     * Stelle des Abschnitts, eingebettete und gelesene Zeichen; Absätze und Navigation gelten ohne Grenze.
     *
     * @throws ProcessingNotAllowedException wenn Inhalte der Quelle nicht an den Dienst gehen dürfen
     */
    @Override
    public EnrichmentOutput process(DocumentKey document, PageText text, DocumentPosition position) {
        if (!released(document.page())) {
            throw new ProcessingNotAllowedException("Seite nicht für den KI-Dienst freigegeben");
        }
        return ServiceRelease.during(() -> released(document.page()), () -> process(text, position));
    }

    private EnrichmentOutput process(PageText text, DocumentPosition position) {
        long budget = position.embeddingBudget();
        int length = text.text().length();
        if (budget >= length) {
            return process(text);
        }
        int embedded = (int) budget;
        String cut = ",\"cut\":{\"maxChars\":" + position.embeddingMaxChars() + ",\"offset\":" + position.offset()
                + ",\"embeddedChars\":" + embedded + ",\"chars\":" + length + "}";
        String warning = "Grenze für das Embedding-Modell je Dokument erreicht: " + embedded + " von " + length
                + " Zeichen dieses Abschnitts eingebettet";
        return process(cut(text, embedded), cut, warning);
    }

    private static final Pattern EMBEDDED_CHARS = Pattern.compile("\"cut\":\\{[^}]*\"embeddedChars\":(\\d+)");

    /**
     * Ein Stand gilt nur, wenn er so viele Zeichen des Abschnitts eingebettet hat, wie die Grenze an dieser Stelle jetzt
     * zulässt: eine andere Grenze oder ein kürzerer Abschnitt davor rechnet ihn neu.
     */
    @Override
    public boolean current(Enrichment stored, PageText text, DocumentPosition position) {
        if (stored.document().isPage()) {
            return true;
        }
        int length = text.text().length();
        long expected = Math.min(position.embeddingBudget(), length);
        java.util.regex.Matcher cut = EMBEDDED_CHARS.matcher(stored.payloadJson());
        long recorded = cut.find() ? Long.parseLong(cut.group(1)) : length;
        return recorded == expected;
    }

    /** Der Anfang {@code [0, chars)} des Textes mit den Abschnitten darin, Stellen unverändert. */
    static PageText cut(PageText text, int chars) {
        List<PageText.Section> sections = new ArrayList<>();
        for (PageText.Section section : text.sections()) {
            if (section.start() < chars) {
                sections.add(new PageText.Section(section.heading(), section.level(), section.start(),
                        Math.min(section.end(), chars)));
            }
        }
        return new PageText(text.schema(), text.text().substring(0, chars), sections, text.sectionsFromText());
    }

    @Override
    public EnrichmentOutput process(PageText text) {
        return process(text, "", null);
    }

    private EnrichmentOutput process(PageText text, String cut, String cutWarning) {
        // Ein Modell für den ganzen Lauf, auch wenn es währenddessen gewechselt wird.
        EmbeddingProvider provider = provider();
        List<Chunk> chunks = passages == null ? chunks(text) : passageChunks(text, provider);
        List<String> warnings = new ArrayList<>();
        if (cutWarning != null) {
            warnings.add(cutWarning);
        }
        // Alle Abschnitte (docs/grenzen.md): Die Textlänge begrenzt allein embedding-max-chars, die Anfragegröße der
        // Adapter über seine Stapelgröße.
        List<float[]> vectors = chunks.isEmpty() ? List.of()
                : provider.embed(chunks.stream().map(chunk -> chunk.input(text.text())).toList());
        if (vectors.size() != chunks.size()) {
            throw new IllegalStateException("Modell lieferte " + vectors.size() + " statt " + chunks.size()
                    + " Vektoren");
        }
        StringBuilder json = new StringBuilder("{\"model\":").append(JsonText.quote(provider.modelId()))
                .append(",\"dimensions\":").append(provider.dimensions()).append(",\"chunks\":[");
        for (int i = 0; i < chunks.size(); i++) {
            Chunk chunk = chunks.get(i);
            json.append(i == 0 ? "" : ",")
                    .append("{\"charStart\":").append(chunk.start)
                    .append(",\"charEnd\":").append(chunk.end)
                    .append(",\"section\":").append(chunk.section == null ? "null" : JsonText.quote(chunk.section))
                    .append(",\"vector\":");
            vector(json, vectors.get(i), provider.dimensions());
            json.append('}');
        }
        // Mit der Version dieses Modells, nicht der bei Abschluss eingestellten.
        return new EnrichmentOutput(json.append("]").append(cut).append('}').toString(), warnings,
                version(provider));
    }

    /**
     * Das jetzt eingestellte Modell mit seiner Version, fest für einen ganzen Suchvorgang: Wechselt die Konfiguration
     * währenddessen das Modell (ADR 0015), passen Anfragevektor und gesuchte Vektoren trotzdem zusammen.
     *
     * @return leer, solange kein Modell eingestellt ist
     */
    public Optional<Generation> current() {
        EmbeddingProvider current = provider.get();
        return current == null ? Optional.empty() : Optional.of(new Generation(current, version(current)));
    }

    /** Ein Modell und die Version seiner Embeddings. */
    public final class Generation {

        private final EmbeddingProvider provider;
        private final String version;

        private Generation(EmbeddingProvider provider, String version) {
            this.provider = provider;
            this.version = version;
        }

        /** Version der Embeddings dieses Modells, wie {@link EmbeddingProcessor#version()}. */
        public String version() {
            return version;
        }

        /** Kennung des Modells, z. B. {@code e5-small-v2@2024-01}. */
        public String modelId() {
            return provider.modelId();
        }

        /**
         * Bettet Texte als Dokumente mit diesem Modell ein, in derselben Reihenfolge (semantische Absätze, #181).
         *
         * @throws EmbeddingUnavailableException wenn das Modell nicht erreichbar ist oder nicht je Text einen
         *                                       endlichen Vektor der Dimension liefert
         */
        public List<float[]> embed(List<String> texts) {
            // Angelo 30.11.2026: Jeder Satz geht nur einmal an den Dienst. embedding und passages zerlegen dieselbe
            // Seite gleich; was einer schon eingebettet hat, nimmt der andere aus SentenceVectors.
            String model = provider.modelId() + "#" + provider.dimensions();
            List<float[]> result = new ArrayList<>(texts.size());
            java.util.Set<String> missing = new java.util.LinkedHashSet<>();
            for (String text : texts) {
                float[] known = sentenceVectors.get(model, text);
                result.add(known);
                if (known == null) {
                    missing.add(text);
                }
            }
            if (missing.isEmpty()) {
                return result;
            }
            List<String> asked = List.copyOf(missing);
            List<float[]> vectors = provider.embed(asked);
            if (vectors == null || vectors.size() != asked.size()) {
                throw new EmbeddingUnavailableException("Modell lieferte nicht je Text einen Vektor");
            }
            java.util.Map<String, float[]> fetched = new java.util.HashMap<>();
            for (int i = 0; i < asked.size(); i++) {
                float[] vector = vectors.get(i);
                if (vector == null || vector.length != provider.dimensions()) {
                    throw wrongDimension(vector, provider);
                }
                for (float v : vector) {
                    if (!Float.isFinite(v)) {
                        throw new EmbeddingUnavailableException("Modell lieferte keinen endlichen Vektor");
                    }
                }
                fetched.put(asked.get(i), vector);
            }
            fetched.forEach((text, vector) -> sentenceVectors.put(model, text, vector));
            for (int i = 0; i < texts.size(); i++) {
                if (result.get(i) == null) {
                    result.set(i, fetched.get(texts.get(i)).clone());
                }
            }
            return result;
        }

        /**
         * Bettet eine Suchanfrage mit diesem Modell ein.
         *
         * @throws EmbeddingUnavailableException wenn das Modell nicht erreichbar ist oder einen unbrauchbaren Vektor
         *                                       liefert
         */
        public float[] embedQuery(String text) {
            return EmbeddingProcessor.this.embedQuery(provider, text);
        }
    }

    /**
     * Bettet eine Suchanfrage mit dem jetzt eingestellten Modell ein; für einen Vorgang, der auch Vektoren sucht,
     * {@link #current()} nehmen.
     *
     * @throws EmbeddingUnavailableException wenn das Modell nicht erreichbar ist oder einen unbrauchbaren Vektor liefert
     */
    public float[] embedQuery(String text) {
        return embedQuery(provider(), text);
    }

    /**
     * Die Vektorlänge des Modells passt nicht zur eingestellten Dimension: Die Meldung nennt beide Zahlen und wo man es
     * ändert (Angelo 01.12.2026: jede Seite scheiterte ohne Grund im Log). Nie Text.
     */
    private static EmbeddingUnavailableException wrongDimension(float[] vector, EmbeddingProvider provider) {
        return new EmbeddingUnavailableException(vector == null
                ? "Modell lieferte keinen Vektor"
                : "Modell lieferte Vektoren der Länge " + vector.length + ", eingestellt ist die Dimension "
                        + provider.dimensions() + " (Einstellungen › KI › Dimension)");
    }

    private float[] embedQuery(EmbeddingProvider provider, String text) {
        Objects.requireNonNull(text, "text");
        List<float[]> vectors = provider.embedQueries(List.of(shortened(text)));
        float[] vector = vectors == null || vectors.size() != 1 ? null : vectors.get(0);
        if (vector == null || vector.length != provider.dimensions()) {
            throw wrongDimension(vector, provider);
        }
        for (float v : vector) {
            if (!Float.isFinite(v)) {
                throw new EmbeddingUnavailableException("Modell lieferte keinen endlichen Vektor");
            }
        }
        return vector.clone();
    }

    /**
     * Die Anfrage, höchstens {@link TextSegmentation#maxTokens()} Token lang, an einer Wortgrenze gekürzt; wie
     * {@code RetrieveKnowledgeUseCase.shortened} im Enterprise AI Client.
     */
    String shortened(String query) {
        int limit = segmentation.maxTokens();
        int tokens = segmentation.tokens(query);
        if (tokens <= limit) {
            return query;
        }
        StringBuilder kept = new StringBuilder();
        int keptTokens = 0;
        for (String word : query.trim().split("\\s+")) {
            int wordTokens = segmentation.tokens(word);
            if (keptTokens + wordTokens > limit) {
                break;
            }
            if (kept.length() > 0) {
                kept.append(' ');
            }
            kept.append(word);
            keptTokens += wordTokens;
        }
        if (kept.length() == 0) {
            // ein einziges überlanges "Wort": höchstens ein Token je Zeichen
            String head = query.trim().substring(0, Math.min(query.trim().length(), limit));
            kept.append(head);
            keptTokens = segmentation.tokens(head);
        }
        // Nur Tokenzahlen, nie die Anfrage.
        LOG.log(System.Logger.Level.INFO, "Anfrage für die semantische Suche von {0} auf {1} Token gekürzt"
                + " (Tokengrenze des Embedding-Modells)", tokens, keptTokens);
        return kept.toString();
    }

    private static void vector(StringBuilder json, float[] vector, int dimensions) {
        if (vector == null || vector.length != dimensions) {
            throw new IllegalStateException("Vektor hat nicht die Dimension " + dimensions);
        }
        json.append('[');
        for (int k = 0; k < vector.length; k++) {
            if (!Float.isFinite(vector[k])) {
                throw new IllegalStateException("Vektor enthält keinen endlichen Wert");
            }
            json.append(k == 0 ? "" : ",").append(Float.toString(vector[k]));
        }
        json.append(']');
    }

    /** Je Absatz ein Stück, eingebettet ohne Vorspann wie im Client; zu lange Absätze wie bisher geteilt. */
    private List<Chunk> passageChunks(PageText text, EmbeddingProvider provider) {
        Generation generation = new Generation(provider, version(provider));
        List<Chunk> chunks = new ArrayList<>();
        for (PassageChunking.Piece piece : passages.passages(text, generation::embed)) {
            if (piece.end() <= piece.start()) {
                continue;
            }
            if (!charLimited() || piece.end() - piece.start() <= maxChunkChars) {
                chunks.add(new Chunk(piece.start(), piece.end(), "", piece.section()));
            } else {
                chunk(text.text(), new Span(piece.start(), piece.end(), piece.section() == null
                        || piece.section().isBlank() ? List.of() : List.of(piece.section().strip())), chunks);
            }
        }
        return chunks;
    }

    /** Stücke je Abschnitt, Sätze bis zum Budget gepackt, mit einem Satz Überlappung. */
    List<Chunk> chunks(PageText text) {
        List<Span> spans = new ArrayList<>();
        List<PageText.Section> open = new ArrayList<>();
        int previous = 0;
        for (PageText.Section section : text.sections()) {
            if (section.start() > previous) {
                spans.add(new Span(previous, section.start(), List.of()));
            }
            while (!open.isEmpty() && open.getLast().level() >= section.level()) {
                open.removeLast();
            }
            open.add(section);
            spans.add(new Span(section.start(), section.end(), open.stream().map(PageText.Section::heading)
                    .filter(heading -> heading != null && !heading.isBlank()).map(String::strip).toList()));
            previous = section.end();
        }
        if (previous < text.text().length()) {
            spans.add(new Span(previous, text.text().length(), List.of()));
        }
        List<Chunk> chunks = new ArrayList<>();
        for (Span span : spans) {
            chunk(text.text(), span, chunks);
        }
        return chunks;
    }

    private void chunk(String text, Span span, List<Chunk> chunks) {
        String section = span.headings().isEmpty() ? null : String.join(" > ", span.headings());
        String heading = section;
        String prefix = prefix(span.headings());
        // Beginnt das Stück mit der Überschrift selbst, stehen davor nur die übergeordneten Überschriften.
        String opening = prefix(span.headings().isEmpty() ? List.of()
                : span.headings().subList(0, span.headings().size() - 1));
        List<int[]> units = new ArrayList<>();
        for (int[] sentence : sentences(text, span.start(), span.end())) {
            units.addAll(fit(text, sentence, prefix));
        }
        List<int[]> previous = List.of();
        int next = 0;
        while (next < units.size()) {
            int overlap = Math.min(segmentation.overlapSentences(), previous.size());
            List<int[]> current = new ArrayList<>(previous.subList(previous.size() - overlap, previous.size()));
            current.add(units.get(next++));
            while (current.size() > 1 && !fits(text, prefix, current.getFirst()[0], current.getLast()[1])) {
                // Die Überlappung weicht, der neue Satz bleibt.
                current.removeFirst();
            }
            while (next < units.size() && fits(text, prefix, current.getFirst()[0], units.get(next)[1])) {
                current.add(units.get(next++));
            }
            int start = current.getFirst()[0];
            int end = current.getLast()[1];
            boolean headed = heading != null && start > span.start();
            chunks.add(new Chunk(start, end, headed ? prefix : opening, section));
            previous = current;
        }
    }

    /** Überschriftenkette als Vorspann, gekürzt wie {@link #fitHeading}; leer ohne Überschrift. */
    private String prefix(List<String> headings) {
        List<String> path = new ArrayList<>(fitHeading(headings));
        if (charLimited()) {
            // Schutz bei gesetzter Zeichengrenze: nach Zeichen höchstens ein Viertel des Stücks, gekürzt wie
            // fitHeading: äußere Überschriften zuerst, dann die innerste an einer Wortgrenze.
            int limit = maxChunkChars / 4;
            while (path.size() > 1 && String.join(" > ", path).length() > limit) {
                path.removeFirst();
            }
            if (path.size() == 1 && path.getFirst().length() > limit) {
                int cut = path.getFirst().lastIndexOf(' ', limit);
                path = cut > 0 ? List.of(path.getFirst().substring(0, cut)) : List.of();
            }
        }
        return path.isEmpty() ? "" : String.join(" > ", path) + "\n\n";
    }

    /**
     * Kopie von {@code KnowledgeChunker.fitHeading} im Enterprise AI Client: Begrenzt die Überschriftenzeile auf das
     * halbe Budget; zuerst entfallen äußere Überschriften, dann wird die innerste an Wortgrenzen gekürzt; passt nicht
     * einmal ihr erstes Wort, entfällt die Überschrift. So bleibt für den Text immer mindestens die Hälfte.
     */
    private List<String> fitHeading(List<String> headingPath) {
        int limit = segmentation.maxTokens() / 2;
        List<String> path = new ArrayList<>(headingPath);
        while (path.size() > 1 && segmentation.tokens(String.join(" > ", path)) > limit) {
            path.removeFirst();
        }
        if (path.size() == 1 && segmentation.tokens(path.getFirst()) > limit) {
            String[] words = path.getFirst().split("\\s+");
            if (segmentation.tokens(words[0]) > limit) {
                return List.of();
            }
            StringBuilder kept = new StringBuilder(words[0]);
            for (int i = 1; i < words.length; i++) {
                String longer = kept + " " + words[i];
                if (segmentation.tokens(longer) > limit) {
                    break;
                }
                kept.setLength(0);
                kept.append(longer);
            }
            path.set(0, kept.toString());
        }
        return path;
    }

    private boolean charLimited() {
        return maxChunkChars > 0;
    }

    /** Sätze als Stellen im Text, ohne Leerraum am Rand; Zeilen und Absätze sind eigene Grenzen. */
    private List<int[]> sentences(String text, int start, int end) {
        List<int[]> found = new ArrayList<>();
        int line = start;
        while (line < end) {
            int stop = text.indexOf('\n', line);
            stop = stop < 0 || stop >= end ? end : stop + 1;
            String block = text.substring(line, stop);
            int cursor = 0;
            for (String sentence : segmentation.sentences(block)) {
                int at = block.indexOf(sentence, cursor);
                if (at < 0) {
                    // Nicht wiedergefunden: die ganze Zeile als ein Satz.
                    found.add(new int[] {line, stop});
                    cursor = block.length();
                    break;
                }
                found.add(new int[] {line + at, line + at + sentence.length()});
                cursor = at + sentence.length();
            }
            line = stop;
        }
        return found;
    }

    /** Teilt einen Satz über dem Budget an Wortgrenzen; ein einzelnes zu langes Wort an der Zeichengrenze. */
    private List<int[]> fit(String text, int[] sentence, String prefix) {
        if (fits(text, prefix, sentence[0], sentence[1])) {
            return List.of(sentence);
        }
        List<int[]> pieces = new ArrayList<>();
        int start = sentence[0];
        while (start < sentence[1]) {
            int end = start;
            int cursor = start;
            while (cursor < sentence[1]) {
                int space = text.indexOf(' ', cursor);
                int wordEnd = space < 0 || space >= sentence[1] ? sentence[1] : space;
                if (!fits(text, prefix, start, wordEnd)) {
                    break;
                }
                end = wordEnd;
                cursor = wordEnd + 1;
            }
            if (end == start) {
                // Ein Wort allein ist zu lang: so viele Zeichen, wie Zeichen- und Token-Budget erlauben.
                end = longestFit(text, prefix, start, sentence[1]);
            }
            pieces.add(new int[] {start, end});
            start = end;
            while (start < sentence[1] && text.charAt(start) == ' ') {
                start++;
            }
        }
        return pieces;
    }

    /** Das späteste Ende ab {@code start + 1}, bei dem das Stück noch passt; mindestens ein Zeichen. */
    private int longestFit(String text, String prefix, int start, int limit) {
        int low = start + 1;
        int high = charLimited() ? Math.min(limit, start + Math.max(1, maxChunkChars - prefix.length())) : limit;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (fits(text, prefix, start, middle)) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }

    private boolean fits(String text, String prefix, int start, int end) {
        return (!charLimited() || prefix.length() + end - start <= maxChunkChars)
                && segmentation.tokens(prefix + text.substring(start, end)) <= segmentation.maxTokens();
    }

    /** Ein Abschnitt oder Text zwischen Abschnitten mit seiner Überschriftenkette, die äußere zuerst. */
    private record Span(int start, int end, List<String> headings) {
    }

    /**
     * Ein Stück: Stelle in der Textprojektion und die Überschriftenkette, die beim Einbetten davor steht.
     */
    record Chunk(int start, int end, String prefix, String section) {

        String input(String text) {
            return prefix + text.substring(start, end);
        }
    }
}
