package com.aresstack.spaceharvester.persistence.lucene;

import com.aresstack.spaceharvester.application.assets.DocumentKey;
import com.aresstack.spaceharvester.application.assets.PartId;
import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentStore;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddedChunks;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingIndex;
import com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddingPayload;
import com.aresstack.spaceharvester.application.facts.ArgumentCondition;
import com.aresstack.spaceharvester.application.facts.EnrichmentFacts;
import com.aresstack.spaceharvester.application.facts.FactStore;
import com.aresstack.spaceharvester.application.facts.MetadataFact;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSet;
import com.aresstack.spaceharvester.application.terms.TermIndex;
import com.aresstack.spaceharvester.application.terms.TermKind;
import com.aresstack.spaceharvester.application.terms.TermOccurrence;
import com.aresstack.spaceharvester.application.terms.TermOrigin;
import com.aresstack.spaceharvester.application.terms.TermPayload;
import com.aresstack.spaceharvester.application.terms.TermPosting;
import com.aresstack.spaceharvester.application.terms.TermText;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.KnnFloatVectorField;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FloatVectorValues;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.KnnVectorValues;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.ReaderUtil;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SegmentInfos;
import org.apache.lucene.index.StoredFields;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.FieldDoc;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.search.Scorer;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.search.Sort;
import org.apache.lucene.search.SortField;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TermRangeQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.Weight;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.store.LockObtainFailedException;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.BytesRef;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Ablage der Anreicherungen ({@link EnrichmentStore}, #29) in einem eigenen Lucene-Index neben dem Seiten-Index: ein
 * Dokument je Seite und Prozessor, alle Felder gespeichert, Schema {@value #VERSION} in den Commit-Daten. Payload und
 * Kopfdaten der Seiten bleiben davon unberührt.
 *
 * <p>Seit {@code enrichment-store/v2} liegt außerdem jedes Stück eines {@code embedding}-Ergebnisses als eigenes
 * Dokument mit {@link KnnFloatVectorField} im selben Index ({@link EmbeddingIndex}, ADR 0004, #89). Diese Dokumente
 * gehören zu ihrem Ergebnis: Sie werden mit ihm ersetzt und gelöscht, {@link #find} liefert sie nie. Ein Index im
 * Schema {@code enrichment-store/v1} wird beim Öffnen hochgestuft; v1 kannte keine Vektoren, also werden seine
 * {@code embedding}-Ergebnisse gelöscht und beim nächsten Lauf mit Vektoren neu berechnet, alle übrigen bleiben.
 *
 * <p>Seit {@code enrichment-store/v3} liegen außerdem die Fakten eines Ergebnisses ({@link FactStore}, #182) als eigene
 * Dokumente daneben, abgeleitet beim Speichern ({@link EnrichmentFacts}), mit Typ, Quelle und Argumenten indiziert. Wie
 * die Vektoren gehören sie zu ihrem Ergebnis, werden mit ihm ersetzt und gelöscht, und {@link #find} liefert sie nie.
 * Ein Index in v1 oder v2 wird beim Öffnen hochgestuft: Die Fakten werden aus den gespeicherten Ergebnissen abgeleitet,
 * ohne etwas neu zu berechnen; die Ergebnisse selbst und ihre Formate bleiben unverändert. Seit
 * {@code enrichment-store/v4} tragen auch {@code activities} und {@code relations} Fakten ({@code EVENT},
 * {@code RELATION}); ein Index in v3 wird beim Öffnen ebenso hochgestuft.
 * <p>Ebenso liegt jeder Begriff eines {@code terms}-Ergebnisses als eigenes, indexiertes Dokument im selben Index
 * ({@link TermIndex}, #119, ADR 0019): eines je Seite, Art und Suchwert, mit allen Fundstellen gepackt und den Feldern
 * zum Filtern (Quelle, Art, Suchwert, Wörter, Prozessorversion) und Sortieren. Auch sie werden mit ihrem Ergebnis
 * ersetzt und gelöscht; ein fehlgeschlagenes Ergebnis hinterlässt keine. Das Schema bleibt dafür gleich: Ein
 * Index ohne Begriffsdokumente hat nur noch keine {@code terms}-Ergebnisse, und die berechnet der nächste Lauf aus den
 * gecachten Seiten.
 *
 * <p>Ergebnisse lassen sich jederzeit neu berechnen. Darum wird nicht jedes {@link #save} einzeln dauerhaft gemacht,
 * sondern spätestens alle {@value #COMMIT_EVERY} Änderungen, bei {@link #flush()} und beim Schließen; Lesen sieht
 * jede Änderung sofort. Was ein Absturz verliert, fehlt danach und wird beim nächsten Lauf neu berechnet.
 */
public final class LuceneEnrichmentStore implements EnrichmentStore, EmbeddingIndex, TermIndex, FactStore,
        AutoCloseable {

    /** Schemaversion in den Commit-Daten. */
    public static final String VERSION = "enrichment-store/v4";

    /** Vorgängerschema ohne Vektoren und Fakten; wird beim Öffnen hochgestuft. */
    static final String VERSION_1 = "enrichment-store/v1";

    /** Vorgängerschema ohne Fakten; wird beim Öffnen hochgestuft. */
    static final String VERSION_2 = "enrichment-store/v2";

    /** Vorgängerschema ohne Fakten aus {@code activities} und {@code relations}; wird beim Öffnen hochgestuft. */
    static final String VERSION_3 = "enrichment-store/v3";

    /** Prozessor, dessen Ergebnisse Vektoren tragen ({@code EmbeddingProcessor#id()}). */
    static final String EMBEDDING = "embedding";

    static final int COMMIT_EVERY = 500;

    private static final String ID = "id";
    private static final String PAGE = "page";
    private static final String SOURCE_ID = "sourceId";
    private static final String PAGE_ID = "pageId";
    private static final String PROCESSOR_ID = "processorId";
    private static final String PROCESSOR_VERSION = "processorVersion";
    private static final String INPUT_SHA256 = "inputSha256";
    private static final String REVISION = "revision";
    private static final String STATUS = "status";
    private static final String PAYLOAD = "payloadJson";
    private static final String WARNING = "warning";
    private static final String ERROR_CODE = "errorCode";
    private static final String COMPUTED_AT = "computedAt";
    /**
     * Ergebnisse von Anhängen und enthaltenen Dateien (ADR 0026, Punkt 10): statt {@link #PAGE} die Seite unter
     * {@code documentPage}, damit {@link #find(PageKey)} nur die Seite selbst liefert; dazu Anhang ({@code page \0
     * attachmentId}), das Dokument ({@link DocumentKey#value()}) und getrennt gespeichert Anhang, Teil und Abschnitt.
     */
    private static final String DOCUMENT_PAGE = "documentPage";
    private static final String DOCUMENT_ATTACHMENT = "documentAttachment";
    private static final String DOCUMENT = "documentKey";
    private static final String DOCUMENT_PROCESSOR = "documentProcessor";
    private static final String ATTACHMENT_ID = "documentAttachmentId";
    private static final String LOCAL_ORIGINAL = "documentLocalOriginal";
    private static final String PART_ID = "documentPartId";
    private static final String SECTION = "documentSection";
    private static final String DOCUMENT_EXTRACTION = "documentExtraction";
    /** Vektoren eines Dokuments: nur {@link #nearestDocuments} findet sie, die Seitensuche nicht. */
    private static final String VECTOR_DOCUMENT = "vectorDocument";
    private static final String VECTOR_DOCUMENT_KEY = "vectorDocumentKey";
    private static final String VECTOR_DOCUMENT_ATTACHMENT = "vectorDocumentAttachment";
    /** Ergebnis ({@link #ID}), zu dem ein Vektordokument gehört. */
    private static final String VECTOR_OF = "vectorOf";
    /** Seite eines Vektordokuments; getrennt von {@link #PAGE}, damit {@link #find} nur Ergebnisse sieht. */
    private static final String VECTOR_PAGE = "vectorPage";
    /** Quelle und Prozessorversion eines Vektordokuments, indiziert für den Filter der Vektorsuche. */
    private static final String VECTOR_SOURCE = "vectorSource";
    private static final String VECTOR_VERSION = "vectorVersion";
    private static final String CHUNK = "chunk";
    private static final String CHAR_START = "charStart";
    private static final String CHAR_END = "charEnd";
    /** Ergebnis ({@link #ID}), zu dem ein Begriffsdokument gehört. */
    private static final String TERM_OF = "termOf";
    /** Seite eines Begriffsdokuments; getrennt von {@link #PAGE}, damit {@link #find} nur Ergebnisse sieht. */
    private static final String TERM_PAGE = "termPage";
    private static final String TERM_SOURCE = "termSource";
    private static final String TERM_KIND = "termKind";
    private static final String TERM_NORMALIZED = "termNormalized";
    private static final String TERM_WORD = "termWord";
    private static final String TERM_VERSION = "termVersion";
    /** {@link TermIndex#sortKey}, indexiert für Bereichsabfragen und als DocValues zum Sortieren. */
    private static final String TERM_SORT = "termSort";
    private static final String TERM = "term";
    /** Stand eines Eintrags ({@link #stamp}) als DocValues, damit Zählen keine gespeicherten Felder liest. */
    private static final String TERM_STAMP = "termStamp";
    /** Reihenfolge der Begriffseinträge: {@link TermIndex#sortKey}. */
    private static final Sort TERM_ORDER = new Sort(new SortField(TERM_SORT, SortField.Type.STRING));
    private static final String TERM_COUNT = "termCount";
    private static final String TERM_EXPANSION = "termExpansion";
    private static final String TERM_SECTION = "termSection";
    /** Fundstellen als Folge von Ganzzahlpaaren (Anfang, Ende), je vier Bytes. */
    private static final String TERM_OCCURRENCES = "termOccurrences";
    /**
     * Begriffe eines Anhangs oder einer enthaltenen Datei (ADR 0026, AP9b): Markierung, Dokument ({@link
     * DocumentKey#value()}) und Anhang ({@code page \0 attachmentId}) zum Entfernen; eigene Felder, damit
     * {@link #find(DocumentKey)} sie nie für Ergebnisse hält.
     */
    private static final String TERM_DOCUMENT = "termDocument";
    private static final String TERM_DOCUMENT_KEY = "termDocumentKey";
    private static final String TERM_DOCUMENT_ATTACHMENT = "termDocumentAttachment";
    /** Ergebnis ({@link #ID}), zu dem ein Faktendokument gehört. */
    private static final String FACT_OF = "factOf";
    private static final String FACT_DOCUMENT_KEY = "factDocumentKey";
    private static final String FACT_DOCUMENT_ATTACHMENT = "factDocumentAttachment";
    private static final String FACT_PROCESSOR = "factProcessor";
    /** Seite eines Faktendokuments; getrennt von {@link #PAGE}, damit {@link #find} nur Ergebnisse sieht. */
    private static final String FACT_PAGE = "factPage";
    private static final String FACT_SOURCE = "factSource";
    private static final String FACT_TYPE = "factType";
    /** Rolle und normalisierter Wert je Argument, getrennt durch {@link #SEPARATOR}. */
    private static final String FACT_ARGUMENT = "factArgument";
    private static final String FACT_ID = "factId";
    /** Reihenfolge innerhalb einer Seite: Prozessor und Position im Ergebnis. */
    private static final String FACT_ORDER = "factOrder";
    private static final String FACT = "fact";
    /**
     * Mehr Fakten je Seite liefert {@link #factsOf} nicht: so viele, wie alle faktentragenden Prozessoren zusammen
     * ablegen. Die Grenze gilt beim Schreiben je Prozessor ({@link EnrichmentFacts#MAX_PER_RESULT}), damit ein
     * großer Prozessor die übrigen nicht verdrängt.
     */
    private static final int MAX_FACTS_PER_PAGE = EnrichmentFacts.PROCESSORS.size() * EnrichmentFacts.MAX_PER_RESULT;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Trennzeichen in zusammengesetzten Schlüsseln; kommt in Quellen-, Seiten- und Prozessorkennungen nicht vor. */
    private static final char SEPARATOR = '\u0000';
    /** Mehr Prozessoren je Seite gibt es nicht. */
    private static final int MAX_PER_PAGE = 1_000;

    private final Path path;
    private final Directory directory;
    private final IndexWriter writer;
    private final SearcherManager searchers;
    private final com.aresstack.spaceharvester.application.terms.TermChanges termChanges =
            new com.aresstack.spaceharvester.application.terms.TermChanges();
    private int uncommitted;
    private volatile boolean closed;

    private LuceneEnrichmentStore(Path path, Directory directory, IndexWriter writer) throws IOException {
        this.path = path;
        this.directory = directory;
        this.writer = writer;
        this.searchers = new SearcherManager(writer, null);
    }

    /**
     * Öffnet die Ablage im Verzeichnis {@code path} und legt sie an, wenn es dort noch keinen Index gibt.
     *
     * @throws PageCacheException wenn der Index gesperrt, beschädigt oder in einem anderen Schema ist
     */
    public static LuceneEnrichmentStore open(Path path) {
        Objects.requireNonNull(path, "path");
        Path root = path.toAbsolutePath().normalize();
        Directory directory = null;
        IndexWriter writer = null;
        try {
            Files.createDirectories(root);
            directory = FSDirectory.open(root);
            boolean exists = DirectoryReader.indexExists(directory);
            if (exists) {
                String schema = SegmentInfos.readLatestCommit(directory).getUserData()
                        .get(PageCacheSchema.SCHEMA_KEY);
                if (!VERSION.equals(schema) && !VERSION_1.equals(schema) && !VERSION_2.equals(schema)
                        && !VERSION_3.equals(schema)) {
                    throw new PageCacheException("Anreicherungsablage " + root + " hat Schema "
                            + (schema == null ? "(unbekannt)" : schema) + ", erwartet " + VERSION
                            + "; Verzeichnis löschen (die Ergebnisse werden neu berechnet)");
                }
            }
            IndexWriterConfig config = new IndexWriterConfig(new StandardAnalyzer());
            config.setOpenMode(IndexWriterConfig.OpenMode.CREATE_OR_APPEND);
            config.setCommitOnClose(false);
            // Vektoren jeder Dimension, die das Modell liefert (docs/grenzen.md), statt höchstens 1024.
            config.setCodec(VectorCodec.create());
            writer = new IndexWriter(directory, config);
            String previous = exists ? SegmentInfos.readLatestCommit(directory).getUserData()
                    .get(PageCacheSchema.SCHEMA_KEY) : VERSION;
            boolean upgrade = !VERSION.equals(previous);
            if (VERSION_1.equals(previous)) {
                dropEmbeddingResults(directory, writer);
            }
            if (upgrade) {
                deriveFacts(writer);
            }
            writer.setLiveCommitData(Map.of(PageCacheSchema.SCHEMA_KEY, VERSION).entrySet());
            if (!exists || upgrade) {
                writer.commit();
            }
            return new LuceneEnrichmentStore(root, directory, writer);
        } catch (LockObtainFailedException e) {
            closeQuietly(writer, directory);
            throw new PageCacheException("Anreicherungsablage " + root + " ist von einem anderen Prozess geöffnet",
                    e);
        } catch (IOException e) {
            closeQuietly(writer, directory);
            throw new PageCacheException("Anreicherungsablage " + root + " kann nicht geöffnet werden (beschädigt "
                    + "oder unlesbar)", e);
        } catch (RuntimeException e) {
            closeQuietly(writer, directory);
            throw e;
        }
    }

    /** Verzeichnis des Index. */
    public Path path() {
        return path;
    }

    @Override
    public synchronized void save(Enrichment enrichment) {
        Objects.requireNonNull(enrichment, "enrichment");
        requireOpen();
        try {
            String id = id(enrichment);
            writer.deleteDocuments(new Term(VECTOR_OF, id), new Term(TERM_OF, id), new Term(FACT_OF, id));
            writer.updateDocument(new Term(ID, id), document(enrichment));
            writer.addDocuments(vectors(enrichment));
            writer.addDocuments(terms(enrichment));
            writer.addDocuments(facts(enrichment));
            changed();
            termChanges.fire(enrichment.key().sourceId(), enrichment.key().pageId());
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht geschrieben werden", e);
        }
    }

    /** Nur das eine Ergebnis über seine Kennung; die übrigen Ergebnisse der Seite bleiben ungelesen. */
    @Override
    public java.util.Optional<Enrichment> find(PageKey key, String processorId) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(processorId, "processorId");
        requireOpen();
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                TopDocs top = searcher.search(new TermQuery(new Term(ID, id(key, processorId))), 1);
                return top.scoreDocs.length == 0 ? java.util.Optional.empty()
                        : java.util.Optional.of(enrichment(searcher.storedFields().document(top.scoreDocs[0].doc)));
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    @Override
    public Optional<State> findState(PageKey key, String processorId) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(processorId, "processorId");
        return reading(searcher -> state(searcher, id(key, processorId)));
    }

    @Override
    public Optional<State> findState(DocumentKey document, int section, String processorId) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(processorId, "processorId");
        if (document.isPage()) {
            return section == 0 ? findState(document.page(), processorId) : Optional.empty();
        }
        return reading(searcher -> state(searcher, id(document, section, processorId)));
    }

    @Override
    public List<Enrichment> find(DocumentKey document, String processorId) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(processorId, "processorId");
        if (document.isPage()) {
            return find(document.page(), processorId).map(List::of).orElse(List.of());
        }
        return reading(searcher -> {
            ScoreDoc[] hits = LuceneHits.all(searcher, new TermQuery(new Term(DOCUMENT, document.value())));
            StoredFields stored = searcher.storedFields();
            List<Enrichment> found = new ArrayList<>();
            for (ScoreDoc hit : hits) {
                // Erst der Stand: Die Payload eines anderen Prozessors (etwa die Vektoren) bleibt ungelesen.
                if (processorId.equals(state(stored, hit.doc).processorId())) {
                    found.add(enrichment(stored.document(hit.doc)));
                }
            }
            found.sort(Comparator.comparingInt(Enrichment::section));
            return found;
        });
    }

    @Override
    public List<State> findStates(PageKey key) {
        Objects.requireNonNull(key, "key");
        return reading(searcher -> {
            TopDocs top = searcher.search(new TermQuery(new Term(PAGE, page(key))), MAX_PER_PAGE);
            List<State> found = states(searcher, top.scoreDocs);
            found.sort(Comparator.comparing(State::processorId));
            return found;
        });
    }

    @Override
    public List<State> findStates(DocumentKey document) {
        Objects.requireNonNull(document, "document");
        if (document.isPage()) {
            return findStates(document.page());
        }
        return reading(searcher -> {
            List<State> found = states(searcher, LuceneHits.all(searcher,
                    new TermQuery(new Term(DOCUMENT, document.value()))));
            found.sort(Comparator.comparingInt(State::section).thenComparing(State::processorId));
            return found;
        });
    }

    @Override
    public List<State> findDocumentStates(PageKey key) {
        Objects.requireNonNull(key, "key");
        return reading(searcher -> states(searcher, LuceneHits.all(searcher,
                new TermQuery(new Term(DOCUMENT_PAGE, page(key))))));
    }

    /** Über die Kennung des Anhangs, unter der {@link #removeDocument} ihn samt enthaltenen Dateien entfernt. */
    @Override
    public List<State> findStatesWithin(DocumentKey attachment) {
        Objects.requireNonNull(attachment, "attachment");
        return reading(searcher -> {
            List<State> found = states(searcher, LuceneHits.all(searcher,
                    new TermQuery(new Term(DOCUMENT_ATTACHMENT, attachment(attachment)))));
            found.removeIf(state -> !EnrichmentStore.within(attachment, state.document()));
            return found;
        });
    }

    @Override
    public List<Enrichment> find(DocumentKey document, int section) {
        Objects.requireNonNull(document, "document");
        if (document.isPage()) {
            return section == 0 ? find(document.page()) : List.of();
        }
        return reading(searcher -> {
            ScoreDoc[] hits = LuceneHits.all(searcher, new TermQuery(new Term(DOCUMENT, document.value())));
            StoredFields stored = searcher.storedFields();
            List<Enrichment> found = new ArrayList<>();
            for (ScoreDoc hit : hits) {
                // Erst der Stand: Die Payloads der anderen Abschnitte bleiben ungelesen.
                if (state(stored, hit.doc).section() == section) {
                    found.add(enrichment(stored.document(hit.doc)));
                }
            }
            found.sort(Comparator.comparing(Enrichment::processorId));
            return found;
        });
    }

    @Override
    public Optional<Enrichment> find(DocumentKey document, int section, String processorId) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(processorId, "processorId");
        if (document.isPage()) {
            return section == 0 ? find(document.page(), processorId) : Optional.empty();
        }
        return reading(searcher -> {
            TopDocs top = searcher.search(new TermQuery(new Term(ID, id(document, section, processorId))), 1);
            return top.scoreDocs.length == 0 ? Optional.<Enrichment>empty()
                    : Optional.of(enrichment(searcher.storedFields().document(top.scoreDocs[0].doc)));
        });
    }

    /** Die Stände der Treffer in ihrer Folge, je aus den Feldern vor der Payload. */
    private static List<State> states(IndexSearcher searcher, ScoreDoc[] hits) throws IOException {
        StoredFields stored = searcher.storedFields();
        List<State> found = new ArrayList<>(hits.length);
        for (ScoreDoc hit : hits) {
            found.add(state(stored, hit.doc));
        }
        return found;
    }

    @Override
    public Optional<EmbeddedChunk> bestChunk(PageKey key, String processorVersion, float[] query) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(processorVersion, "processorVersion");
        Objects.requireNonNull(query, "query");
        return reading(searcher -> {
            List<ScoredVector> vectors = scoredVectors(searcher, key, processorVersion, query, false);
            if (vectors.isEmpty()) {
                return Optional.empty();
            }
            // Maßgeblich bleibt das Ergebnis: Vektoren ohne ein erfolgreiches Ergebnis dieser Version zählen nicht.
            Optional<State> result = state(searcher, id(key, EMBEDDING))
                    .filter(state -> embedded(state, processorVersion));
            if (result.isEmpty()) {
                return Optional.empty();
            }
            Document chunk = searcher.storedFields().document(vectors.getFirst().doc());
            return Optional.of(chunk(result.get(), vectors.getFirst(), chunk));
        });
    }

    @Override
    public Optional<EmbeddedChunk> bestDocumentChunk(PageKey key, String processorVersion, float[] query,
                                                     java.util.function.Predicate<State> accepted) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(processorVersion, "processorVersion");
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(accepted, "accepted");
        return reading(searcher -> {
            StoredFields stored = searcher.storedFields();
            // Je Ergebnis einmal gefragt, ob es zählt; seine weiteren Stücke fallen dann ohne Nachlesen weg.
            Map<String, Optional<State>> results = new java.util.HashMap<>();
            for (ScoredVector vector : scoredVectors(searcher, key, processorVersion, query, true)) {
                Document chunk = stored.document(vector.doc());
                String id = id(documentKey(key, chunk), section(chunk), EMBEDDING);
                Optional<State> result = results.get(id);
                if (result == null) {
                    result = state(searcher, id).filter(state -> embedded(state, processorVersion))
                            .filter(accepted);
                    results.put(id, result);
                }
                if (result.isPresent()) {
                    return Optional.of(chunk(result.get(), vector, chunk));
                }
            }
            return Optional.empty();
        });
    }

    private static boolean embedded(State state, String processorVersion) {
        return state.status() == Enrichment.Status.OK && state.processorVersion().equals(processorVersion);
    }

    private static EmbeddedChunk chunk(State result, ScoredVector vector, Document chunk) {
        return new EmbeddedChunk(result, vector.similarity(), chunk.getField(CHAR_START).numericValue().intValue(),
                chunk.getField(CHAR_END).numericValue().intValue());
    }

    /** Ein gespeicherter Vektor mit seiner Ähnlichkeit zur Anfrage. */
    private record ScoredVector(double similarity, int doc) {
    }

    /**
     * Die gespeicherten Vektoren einer Seite ({@code documents}: ihrer Dokumente) in dieser Prozessorversion, der
     * ähnlichste zuerst, bei Gleichstand der früher gespeicherte. Verglichen wird jeder Vektor wie in
     * {@link EmbeddedChunks#similarity}, gelesen aus dem Vektorindex: Vorher las die Rangfolge je Treffer die Payload
     * jedes Embeddings der Seite und ihrer Anhänge und zerlegte alle Vektoren neu aus JSON.
     */
    private static List<ScoredVector> scoredVectors(IndexSearcher searcher, PageKey key, String processorVersion,
                                                    float[] query, boolean documents) throws IOException {
        BooleanQuery filter = new BooleanQuery.Builder()
                .add(new TermQuery(new Term(VECTOR_PAGE, page(key))), BooleanClause.Occur.FILTER)
                .add(new TermQuery(new Term(VECTOR_VERSION, processorVersion)), BooleanClause.Occur.FILTER)
                .add(new TermQuery(new Term(VECTOR_DOCUMENT, "1")),
                        documents ? BooleanClause.Occur.FILTER : BooleanClause.Occur.MUST_NOT).build();
        String field = vectorField(query.length);
        Weight weight = searcher.createWeight(searcher.rewrite(filter), ScoreMode.COMPLETE_NO_SCORES, 1f);
        List<ScoredVector> scored = new ArrayList<>();
        ScoredVector best = null;
        for (LeafReaderContext leaf : searcher.getIndexReader().leaves()) {
            FloatVectorValues values = leaf.reader().getFloatVectorValues(field);
            Scorer scorer = values == null ? null : weight.scorer(leaf);
            if (scorer == null) {
                continue;
            }
            Bits live = leaf.reader().getLiveDocs();
            KnnVectorValues.DocIndexIterator vectors = values.iterator();
            DocIdSetIterator docs = scorer.iterator();
            for (int doc = docs.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = docs.nextDoc()) {
                if (live != null && !live.get(doc)) {
                    continue;
                }
                if (vectors.docID() < doc) {
                    vectors.advance(doc);
                }
                if (vectors.docID() != doc) {
                    continue;
                }
                double similarity = EmbeddedChunks.similarity(values.vectorValue(vectors.index()), query);
                if (Double.isNaN(similarity)) {
                    continue;
                }
                ScoredVector vector = new ScoredVector(similarity, leaf.docBase + doc);
                if (documents) {
                    scored.add(vector);
                } else if (best == null || similarity > best.similarity()) {
                    // Die Seite selbst hat genau ein Ergebnis: nur ihr bestes Stück, das frühere bei Gleichstand.
                    best = vector;
                }
            }
        }
        if (!documents) {
            return best == null ? List.of() : List.of(best);
        }
        scored.sort(Comparator.comparingDouble(ScoredVector::similarity).reversed()
                .thenComparingInt(ScoredVector::doc));
        return scored;
    }

    private Optional<State> state(IndexSearcher searcher, String id) throws IOException {
        TopDocs top = searcher.search(new TermQuery(new Term(ID, id)), 1);
        return top.scoreDocs.length == 0 ? Optional.empty()
                : Optional.of(state(searcher.storedFields(), top.scoreDocs[0].doc));
    }

    /**
     * Der Stand eines Ergebnisses aus den Feldern vor seiner Payload; sie beginnt danach und bleibt ungelesen. Ein
     * Eintrag, der seinen Stand nicht vor der Payload führt, wird ganz gelesen.
     */
    private static State state(StoredFields stored, int doc) throws IOException {
        org.apache.lucene.document.DocumentStoredFieldVisitor head =
                new org.apache.lucene.document.DocumentStoredFieldVisitor() {
                    @Override
                    public Status needsField(org.apache.lucene.index.FieldInfo field) {
                        return PAYLOAD.equals(field.name) ? Status.STOP : Status.YES;
                    }
                };
        stored.document(doc, head);
        Document fields = head.getDocument();
        if (fields.get(STATUS) == null || fields.get(PROCESSOR_ID) == null || fields.get(INPUT_SHA256) == null
                || fields.get(PROCESSOR_VERSION) == null) {
            return State.of(enrichment(stored.document(doc)));
        }
        PageKey key = new PageKey(fields.get(SOURCE_ID), fields.get(PAGE_ID));
        return new State(key, fields.get(PROCESSOR_ID), fields.get(PROCESSOR_VERSION), fields.get(INPUT_SHA256),
                fields.get(REVISION), Enrichment.Status.valueOf(fields.get(STATUS)), documentKey(key, fields),
                section(fields), fields.get(DOCUMENT_EXTRACTION));
    }

    /** Eine Leseoperation auf dem aktuellen Stand des Index. */
    private <T> T reading(SearcherRead<T> read) {
        requireOpen();
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                return read.apply(searcher);
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    @FunctionalInterface
    private interface SearcherRead<T> {
        T apply(IndexSearcher searcher) throws IOException;
    }

    @Override
    public List<Enrichment> find(PageKey key) {
        Objects.requireNonNull(key, "key");
        requireOpen();
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                TopDocs top = searcher.search(new TermQuery(new Term(PAGE, page(key))), MAX_PER_PAGE);
                StoredFields stored = searcher.storedFields();
                List<Enrichment> found = new ArrayList<>(top.scoreDocs.length);
                for (ScoreDoc hit : top.scoreDocs) {
                    found.add(enrichment(stored.document(hit.doc)));
                }
                found.sort(Comparator.comparing(Enrichment::processorId));
                return found;
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    @Override
    public List<PageKey> pagesWith(String processorId) {
        return pagesWith(null, processorId);
    }

    @Override
    public List<PageKey> pagesWith(String sourceId, String processorId) {
        Objects.requireNonNull(processorId, "processorId");
        requireOpen();
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                // Alle Ergebnisse von Seiten (nur sie tragen PAGE), dann nach Prozessor gefiltert.
                org.apache.lucene.search.Query pages = sourceId == null
                        ? TermRangeQuery.newStringRange(PAGE, null, null, true, true)
                        : new org.apache.lucene.search.PrefixQuery(new org.apache.lucene.index.Term(PAGE,
                                sourceId + SEPARATOR));
                int count = searcher.count(pages);
                if (count == 0) {
                    return List.of();
                }
                TopDocs top = searcher.search(pages, count);
                StoredFields stored = searcher.storedFields();
                Set<String> fields = Set.of(SOURCE_ID, PAGE_ID, PROCESSOR_ID);
                java.util.LinkedHashSet<PageKey> found = new java.util.LinkedHashSet<>();
                for (ScoreDoc hit : top.scoreDocs) {
                    Document doc = stored.document(hit.doc, fields);
                    if (processorId.equals(doc.get(PROCESSOR_ID))) {
                        found.add(new PageKey(doc.get(SOURCE_ID), doc.get(PAGE_ID)));
                    }
                }
                return List.copyOf(found);
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    @Override
    public List<Enrichment> find(DocumentKey document) {
        Objects.requireNonNull(document, "document");
        if (document.isPage()) {
            return find(document.page());
        }
        requireOpen();
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                ScoreDoc[] hits = LuceneHits.all(searcher, new TermQuery(new Term(DOCUMENT, document.value())));
                StoredFields stored = searcher.storedFields();
                List<Enrichment> found = new ArrayList<>(hits.length);
                for (ScoreDoc hit : hits) {
                    found.add(enrichment(stored.document(hit.doc)));
                }
                found.sort(Comparator.comparingInt(Enrichment::section).thenComparing(Enrichment::processorId));
                return found;
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    @Override
    public List<Enrichment> findDocuments(PageKey key) {
        Objects.requireNonNull(key, "key");
        requireOpen();
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                ScoreDoc[] hits = LuceneHits.all(searcher, new TermQuery(new Term(DOCUMENT_PAGE, page(key))));
                StoredFields stored = searcher.storedFields();
                List<Enrichment> found = new ArrayList<>(hits.length);
                for (ScoreDoc hit : hits) {
                    found.add(enrichment(stored.document(hit.doc)));
                }
                return found;
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    @Override
    public synchronized void removeSection(DocumentKey document, int section) {
        Objects.requireNonNull(document, "document");
        if (document.isPage()) {
            throw new IllegalArgumentException("Seiten haben keine Abschnitte");
        }
        requireOpen();
        try {
            // Nur die Stände: Zum Entfernen genügt die Kennung, die Payloads des Dokuments bleiben ungelesen.
            for (State state : findStates(document)) {
                if (state.section() == section) {
                    String id = id(state.document(), state.section(), state.processorId());
                    writer.deleteDocuments(new Term(ID, id), new Term(VECTOR_OF, id), new Term(TERM_OF, id),
                            new Term(FACT_OF, id));
                }
            }
            changed();
            termChanges.fire(document.page().sourceId(), document.page().pageId());
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht geschrieben werden", e);
        }
    }

    @Override
    public synchronized void removeDocument(DocumentKey document) {
        Objects.requireNonNull(document, "document");
        requireOpen();
        try {
            if (document.isPage()) {
                // Nur die Ergebnisse der Seite selbst (ihre Vektoren, Begriffe und Fakten tragen die Kennung).
                for (String processorId : processorIds(document.page())) {
                    String id = id(document.page(), processorId);
                    writer.deleteDocuments(new Term(ID, id), new Term(VECTOR_OF, id), new Term(TERM_OF, id),
                            new Term(FACT_OF, id));
                }
            } else if (document.isEmbedded() || document.attachmentId().isEmpty() && !document.localOriginal()) {
                writer.deleteDocuments(new Term(DOCUMENT, document.value()),
                        new Term(VECTOR_DOCUMENT_KEY, document.value()), new Term(TERM_DOCUMENT_KEY, document.value()),
                        new Term(FACT_DOCUMENT_KEY, document.value()));
            } else {
                // Ein Anhang samt seinen enthaltenen Dateien.
                writer.deleteDocuments(new Term(DOCUMENT_ATTACHMENT, attachment(document)),
                        new Term(VECTOR_DOCUMENT_ATTACHMENT, attachment(document)),
                        new Term(TERM_DOCUMENT_ATTACHMENT, attachment(document)),
                        new Term(FACT_DOCUMENT_ATTACHMENT, attachment(document)));
            }
            changed();
            termChanges.fire(document.page().sourceId(), document.page().pageId());
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht geschrieben werden", e);
        }
    }

    private List<String> processorIds(PageKey key) {
        return findStates(key).stream().map(State::processorId).toList();
    }

    @Override
    public synchronized void removeAll(PageKey key) {
        Objects.requireNonNull(key, "key");
        requireOpen();
        try {
            writer.deleteDocuments(new Term(PAGE, page(key)), new Term(VECTOR_PAGE, page(key)),
                    new Term(TERM_PAGE, page(key)), new Term(FACT_PAGE, page(key)),
                    new Term(DOCUMENT_PAGE, page(key)));
            changed();
            termChanges.fire(key.sourceId(), key.pageId());
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht geschrieben werden", e);
        }
    }

    @Override
    public synchronized void remove(PageKey key, String processorId) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(processorId, "processorId");
        requireOpen();
        try {
            String id = id(key, processorId);
            writer.deleteDocuments(new Term(ID, id), new Term(VECTOR_OF, id), new Term(TERM_OF, id),
                    new Term(FACT_OF, id));
            // Bearbeitet der Prozessor die Seite nicht mehr, gilt das auch für ihre Dokumente samt Vektoren.
            writer.deleteDocuments(new BooleanQuery.Builder()
                    .add(new TermQuery(new Term(DOCUMENT_PAGE, page(key))), BooleanClause.Occur.FILTER)
                    .add(new TermQuery(new Term(DOCUMENT_PROCESSOR, processorId)), BooleanClause.Occur.FILTER).build());
            writer.deleteDocuments(new BooleanQuery.Builder()
                    .add(new TermQuery(new Term(FACT_PAGE, page(key))), BooleanClause.Occur.FILTER)
                    .add(new TermQuery(new Term(FACT_PROCESSOR, processorId)), BooleanClause.Occur.FILTER).build());
            if (TermPayload.PROCESSOR.equals(processorId)) {
                writer.deleteDocuments(new Term(TERM_PAGE, page(key)));
            }
            if (EMBEDDING.equals(processorId)) {
                writer.deleteDocuments(new BooleanQuery.Builder()
                        .add(new TermQuery(new Term(VECTOR_PAGE, page(key))), BooleanClause.Occur.FILTER)
                        .add(new TermQuery(new Term(VECTOR_DOCUMENT, "1")), BooleanClause.Occur.FILTER).build());
            }
            changed();
            termChanges.fire(key.sourceId(), key.pageId());
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht geschrieben werden", e);
        }
    }

    /** Entfernt alle Ergebnisse und Vektoren einer Quelle (#188), auch abgelegte Lese-Ansichten. */
    public synchronized void removeSource(String sourceId) {
        Objects.requireNonNull(sourceId, "sourceId");
        requireOpen();
        String prefix = sourceId + SEPARATOR;
        try {
            writer.deleteDocuments(new PrefixQuery(new Term(PAGE, prefix)), new PrefixQuery(new Term(VECTOR_PAGE,
                    prefix)), new PrefixQuery(new Term(TERM_PAGE, prefix)), new PrefixQuery(new Term(FACT_PAGE, prefix)),
                    new PrefixQuery(new Term(DOCUMENT_PAGE, prefix)));
            writer.commit();
            uncommitted = 0;
            searchers.maybeRefreshBlocking();
            termChanges.fire(sourceId, null);
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht geschrieben werden", e);
        }
    }

    @Override
    public List<ChunkHit> nearest(Set<String> sourceIds, String processorVersion, float[] query, int k) {
        return nearest(sourceIds, processorVersion, query, k, false, null);
    }

    @Override
    public List<ChunkHit> nearestDocuments(Set<String> sourceIds, String processorVersion, float[] query, int k) {
        return nearest(sourceIds, processorVersion, query, k, true, null);
    }

    @Override
    public List<ChunkHit> nearest(Set<String> sourceIds, String processorVersion, float[] query, int k,
                                  PageSet pages) {
        return nearest(sourceIds, processorVersion, query, k, false, pages);
    }

    @Override
    public List<ChunkHit> nearestDocuments(Set<String> sourceIds, String processorVersion, float[] query, int k,
                                           PageSet pages) {
        return nearest(sourceIds, processorVersion, query, k, true, pages);
    }

    private List<ChunkHit> nearest(Set<String> sourceIds, String processorVersion, float[] query, int k,
                                   boolean documents, PageSet within) {
        Objects.requireNonNull(sourceIds, "sourceIds");
        Objects.requireNonNull(processorVersion, "processorVersion");
        Objects.requireNonNull(query, "query");
        if (k < 1 || k > MAX_K) {
            throw new IllegalArgumentException("k muss zwischen 1 und " + MAX_K + " liegen");
        }
        requireOpen();
        float[] normalized = EmbeddingIndex.normalized(query);
        if (isZero(normalized) || sourceIds.isEmpty()
                || within != null && within.isEmpty()) {
            return List.of();
        }
        BooleanQuery.Builder filters = new BooleanQuery.Builder()
                .add(new TermInSetQuery(VECTOR_SOURCE, sourceIds.stream().map(BytesRef::new).toList()),
                        BooleanClause.Occur.FILTER)
                .add(new TermQuery(new Term(VECTOR_VERSION, processorVersion)), BooleanClause.Occur.FILTER)
                // Seiten und Dokumente getrennt: Stücke von Anhängen beziehen sich nicht auf den Seitentext (ADR 0026).
                .add(new TermQuery(new Term(VECTOR_DOCUMENT, "1")),
                        documents ? BooleanClause.Occur.FILTER : BooleanClause.Occur.MUST_NOT);
        if (within != null) {
            // Seite samt Unterseiten (ADR 0029): vor der Nachbarsuche, damit alle k aus der Menge kommen.
            List<BytesRef> pages = new ArrayList<>(within.size());
            within.asMap().forEach((sourceId, pageIds) -> pageIds.forEach(pageId ->
                    pages.add(new BytesRef(page(new PageKey(sourceId, pageId))))));
            filters.add(new TermInSetQuery(VECTOR_PAGE, pages), BooleanClause.Occur.FILTER);
        }
        BooleanQuery filter = filters.build();
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                TopDocs top = searcher.search(new KnnFloatVectorQuery(vectorField(query.length), normalized, k,
                        filter), k);
                StoredFields stored = searcher.storedFields();
                List<ChunkHit> hits = new ArrayList<>(top.scoreDocs.length);
                for (ScoreDoc hit : top.scoreDocs) {
                    Document doc = stored.document(hit.doc);
                    // DOT_PRODUCT liefert (1 + Kosinus) / 2.
                    double similarity = Math.max(-1, Math.min(1, 2.0 * hit.score - 1));
                    hits.add(new ChunkHit(new PageKey(doc.get(SOURCE_ID), doc.get(PAGE_ID)),
                            doc.getField(CHUNK).numericValue().intValue(),
                            doc.getField(CHAR_START).numericValue().intValue(),
                            doc.getField(CHAR_END).numericValue().intValue(), doc.get(INPUT_SHA256), similarity));
                }
                hits.sort(Comparator.comparingDouble(ChunkHit::similarity).reversed()
                        .thenComparing(hit -> hit.page().pageId()).thenComparing(hit -> hit.page().sourceId())
                        .thenComparingInt(ChunkHit::chunk));
                return hits;
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    @Override
    public Runnable subscribe(java.util.function.Consumer<Change> listener) {
        return termChanges.subscribe(listener);
    }

    @Override
    public List<TermPosting> postings(Filter filter, String from, boolean inclusive, int max) {
        Objects.requireNonNull(filter, "filter");
        if (max < 1 || max > MAX_BATCH) {
            throw new IllegalArgumentException("max muss zwischen 1 und " + MAX_BATCH + " liegen");
        }
        requireOpen();
        if (filter.sourceIds().isEmpty() || filter.pages() != null && filter.pages().isEmpty()
                || filter.anyOf() != null && filter.anyOf().isEmpty()) {
            return List.of();
        }
        org.apache.lucene.search.Query query = termQuery(filter, from, inclusive);
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                TopDocs top = searcher.search(query, max, TERM_ORDER, false);
                StoredFields stored = searcher.storedFields();
                List<TermPosting> postings = new ArrayList<>(top.scoreDocs.length);
                for (ScoreDoc hit : top.scoreDocs) {
                    postings.add(posting(stored.document(hit.doc)));
                }
                return postings;
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    /**
     * Schlüssel ohne gespeicherte Felder: Der Sortierwert kommt aus der Suche, der Stand aus {@link #TERM_STAMP}.
     * Nur Einträge aus der Zeit vor diesem Feld lesen noch ihr gespeichertes Dokument.
     */
    @Override
    public List<TermKey> keys(Filter filter, String from, int max) {
        Objects.requireNonNull(filter, "filter");
        if (max < 1 || max > MAX_KEY_BATCH) {
            throw new IllegalArgumentException("max muss zwischen 1 und " + MAX_KEY_BATCH + " liegen");
        }
        requireOpen();
        if (filter.sourceIds().isEmpty() || filter.pages() != null && filter.pages().isEmpty()
                || filter.anyOf() != null && filter.anyOf().isEmpty()) {
            return List.of();
        }
        org.apache.lucene.search.Query query = termQuery(filter, from, false);
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                TopDocs top = searcher.search(query, max, TERM_ORDER, false);
                return Arrays.asList(keys(searcher, top.scoreDocs));
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    /**
     * Alle Schlüssel auf einem Stand des Index in einem Durchgang: Je Segment läuft das Begriffsverzeichnis des
     * Sortierfelds, das schon nach {@link TermIndex#ORDER} geordnet ist, und die Segmente werden zusammengeführt. Weder
     * eine Bereichsabfrage je Stapel, die die Begriffe ab dem Schlüssel neu aufzählte, noch eine sortierte Suche je
     * Stapel, die alle Treffer erneut verglich (Angelo 01.12.2026: Synonymerkennung lastet die CPU nicht aus).
     */
    @Override
    public void eachKey(Filter filter, java.util.function.Consumer<TermKey> consumer) {
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(consumer, "consumer");
        requireOpen();
        if (filter.sourceIds().isEmpty() || filter.pages() != null && filter.pages().isEmpty()
                || filter.anyOf() != null && filter.anyOf().isEmpty()) {
            return;
        }
        org.apache.lucene.search.Query query = termQuery(filter, null, false);
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                Weight weight = searcher.createWeight(searcher.rewrite(query), ScoreMode.COMPLETE_NO_SCORES, 1f);
                org.apache.lucene.util.PriorityQueue<SegmentKeys> merge =
                        new org.apache.lucene.util.PriorityQueue<>(searcher.getIndexReader().leaves().size() + 1) {
                            @Override
                            protected boolean lessThan(SegmentKeys a, SegmentKeys b) {
                                return a.term.compareTo(b.term) < 0;
                            }
                        };
                for (LeafReaderContext leaf : searcher.getIndexReader().leaves()) {
                    SegmentKeys segment = SegmentKeys.open(leaf, weight);
                    if (segment != null && segment.next()) {
                        merge.add(segment);
                    }
                }
                while (merge.size() > 0) {
                    SegmentKeys top = merge.top();
                    consumer.accept(top.key());
                    if (top.next()) {
                        merge.updateTop();
                    } else {
                        merge.pop();
                    }
                }
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    /**
     * Die Schlüssel eines Segments in Sortierreihenfolge: das Begriffsverzeichnis von {@link #TERM_SORT}, nur Dokumente
     * der Auswahl, die nicht gelöscht sind. Den Stand liest es vorab in Dokumentreihenfolge aus {@link #TERM_STAMP},
     * weil Doc-Values nur vorwärts lesbar sind; jeder Stand wird je Segment einmal dekodiert.
     */
    private static final class SegmentKeys {

        private final org.apache.lucene.util.FixedBitSet matches;
        private final int[] stampOrds;
        private final String[] stamps;
        private final SortedDocValues stampValues;
        private final LeafReaderContext leaf;
        private final org.apache.lucene.index.TermsEnum terms;
        private org.apache.lucene.index.PostingsEnum postings;
        private StoredFields stored;
        private BytesRef term;
        private int doc = DocIdSetIterator.NO_MORE_DOCS;

        private SegmentKeys(LeafReaderContext leaf, org.apache.lucene.util.FixedBitSet matches, int[] stampOrds,
                            SortedDocValues stampValues, org.apache.lucene.index.TermsEnum terms) {
            this.leaf = leaf;
            this.matches = matches;
            this.stampOrds = stampOrds;
            this.stampValues = stampValues;
            this.stamps = stampValues == null ? new String[0]
                    : new String[Math.toIntExact(stampValues.getValueCount())];
            this.terms = terms;
        }

        static SegmentKeys open(LeafReaderContext leaf, Weight weight) throws IOException {
            Scorer scorer = weight.scorer(leaf);
            org.apache.lucene.index.Terms sortTerms = leaf.reader().terms(TERM_SORT);
            if (scorer == null || sortTerms == null) {
                return null;
            }
            int maxDoc = leaf.reader().maxDoc();
            org.apache.lucene.util.FixedBitSet matches = new org.apache.lucene.util.FixedBitSet(maxDoc);
            Bits live = leaf.reader().getLiveDocs();
            DocIdSetIterator docs = scorer.iterator();
            int count = 0;
            for (int doc = docs.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = docs.nextDoc()) {
                if (live == null || live.get(doc)) {
                    matches.set(doc);
                    count++;
                }
            }
            if (count == 0) {
                return null;
            }
            SortedDocValues stampValues = leaf.reader().getSortedDocValues(TERM_STAMP);
            int[] stampOrds = new int[maxDoc];
            Arrays.fill(stampOrds, -1);
            if (stampValues != null) {
                for (int doc = matches.nextSetBit(0); doc != DocIdSetIterator.NO_MORE_DOCS;
                     doc = doc + 1 < maxDoc ? matches.nextSetBit(doc + 1) : DocIdSetIterator.NO_MORE_DOCS) {
                    if (stampValues.advanceExact(doc)) {
                        stampOrds[doc] = stampValues.ordValue();
                    }
                }
            }
            return new SegmentKeys(leaf, matches, stampOrds, stampValues, sortTerms.iterator());
        }

        /** Weiter zum nächsten Schlüssel der Auswahl; {@code false} am Ende. */
        boolean next() throws IOException {
            while (true) {
                if (postings != null) {
                    for (doc = postings.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = postings.nextDoc()) {
                        if (matches.get(doc)) {
                            return true;
                        }
                    }
                }
                term = terms.next();
                if (term == null) {
                    return false;
                }
                postings = terms.postings(postings, org.apache.lucene.index.PostingsEnum.NONE);
            }
        }

        TermKey key() throws IOException {
            int ord = stampOrds[doc];
            if (ord < 0) {
                // Einträge aus der Zeit vor dem Stand-Feld lesen ihr gespeichertes Dokument.
                if (stored == null) {
                    stored = leaf.reader().storedFields();
                }
                return TermKey.of(posting(stored.document(doc)));
            }
            String stamp = stamps[ord];
            if (stamp == null) {
                stamp = stampValues.lookupOrd(ord).utf8ToString();
                stamps[ord] = stamp;
            }
            return LuceneEnrichmentStore.key(term.utf8ToString(), stamp);
        }
    }

    /**
     * Alle gewollten Einträge auf einem Stand, Segment für Segment in Dokumentreihenfolge: keine Sortierung, keine
     * Bereichsabfrage je Stapel, und gespeicherte Dokumente nur für Einträge, deren Schlüssel aus den Doc-Values
     * {@code wanted} erfüllt. In Dokumentreihenfolge liest Lucene die komprimierten Blöcke der gespeicherten Felder
     * nacheinander statt je Eintrag einen anderen (Synonymerkennung, Angelo 01.12.2026: Hintergrundarbeit lastet die
     * CPU nicht aus).
     */
    @Override
    public void eachPosting(Filter filter, java.util.function.Predicate<TermKey> wanted,
                            java.util.function.Consumer<TermPosting> consumer) {
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(wanted, "wanted");
        Objects.requireNonNull(consumer, "consumer");
        eachPosting(filter, null, wanted, consumer);
    }

    /** Sucht die Schlüssel im Sortierfeld selbst; gelesen werden nur ihre Dokumente. */
    @Override
    public void eachPosting(Filter filter, Set<String> sortKeys, java.util.function.Consumer<TermPosting> consumer) {
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(sortKeys, "sortKeys");
        Objects.requireNonNull(consumer, "consumer");
        if (!sortKeys.isEmpty()) {
            eachPosting(filter, new TermInSetQuery(TERM_SORT, sortKeys.stream().map(BytesRef::new).toList()),
                    key -> true, consumer);
        }
    }

    private void eachPosting(Filter filter, org.apache.lucene.search.Query within,
                             java.util.function.Predicate<TermKey> wanted,
                             java.util.function.Consumer<TermPosting> consumer) {
        requireOpen();
        if (filter.sourceIds().isEmpty() || filter.pages() != null && filter.pages().isEmpty()
                || filter.anyOf() != null && filter.anyOf().isEmpty()) {
            return;
        }
        org.apache.lucene.search.Query query = within == null ? termQuery(filter, null, false)
                : new BooleanQuery.Builder().add(termQuery(filter, null, false), BooleanClause.Occur.FILTER)
                .add(within, BooleanClause.Occur.FILTER).build();
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                Weight weight = searcher.createWeight(searcher.rewrite(query), ScoreMode.COMPLETE_NO_SCORES, 1f);
                for (LeafReaderContext leaf : searcher.getIndexReader().leaves()) {
                    Scorer scorer = weight.scorer(leaf);
                    if (scorer == null) {
                        continue;
                    }
                    Bits live = leaf.reader().getLiveDocs();
                    SortedDocValues sorts = leaf.reader().getSortedDocValues(TERM_SORT);
                    SortedDocValues stamps = leaf.reader().getSortedDocValues(TERM_STAMP);
                    StoredFields stored = leaf.reader().storedFields();
                    DocIdSetIterator docs = scorer.iterator();
                    for (int doc = docs.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = docs.nextDoc()) {
                        if (live != null && !live.get(doc)) {
                            continue;
                        }
                        // Einträge aus der Zeit vor dem Stand-Feld lesen ihr Dokument, um den Schlüssel zu kennen.
                        boolean known = sorts != null && stamps != null && sorts.advanceExact(doc)
                                && stamps.advanceExact(doc);
                        if (known && !wanted.test(key(sorts.lookupOrd(sorts.ordValue()).utf8ToString(),
                                stamps.lookupOrd(stamps.ordValue()).utf8ToString()))) {
                            continue;
                        }
                        TermPosting posting = posting(stored.document(doc));
                        if (known || wanted.test(TermKey.of(posting))) {
                            consumer.accept(posting);
                        }
                    }
                }
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    /** Schlüssel der Treffer einer nach {@link #TERM_ORDER} sortierten Suche, in Trefferreihenfolge. */
    private static TermKey[] keys(IndexSearcher searcher, ScoreDoc[] hits) throws IOException {
        // Doc-Values lassen sich je Segment nur vorwärts lesen: Stände in Dokumentreihenfolge holen.
        Integer[] byDoc = new Integer[hits.length];
        for (int i = 0; i < byDoc.length; i++) {
            byDoc[i] = i;
        }
        Arrays.sort(byDoc, Comparator.comparingInt(i -> hits[i].doc));
        List<LeafReaderContext> leaves = searcher.getIndexReader().leaves();
        StoredFields stored = null;
        TermKey[] keys = new TermKey[hits.length];
        int leaf = -1;
        SortedDocValues stamps = null;
        for (int i : byDoc) {
            int doc = hits[i].doc;
            int at = ReaderUtil.subIndex(doc, leaves);
            if (at != leaf) {
                leaf = at;
                stamps = leaves.get(at).reader().getSortedDocValues(TERM_STAMP);
            }
            if (stamps != null && stamps.advanceExact(doc - leaves.get(at).docBase)) {
                String sortKey = ((BytesRef) ((FieldDoc) hits[i]).fields[0]).utf8ToString();
                keys[i] = key(sortKey, stamps.lookupOrd(stamps.ordValue()).utf8ToString());
            } else {
                if (stored == null) {
                    stored = searcher.storedFields();
                }
                keys[i] = TermKey.of(posting(stored.document(doc)));
            }
        }
        return keys;
    }

    /** Revision, Eingabe-Hash und Extraktion eines Eintrags als ein Wert; je Seite gleich, also klein im Index. */
    private static String stamp(TermPosting posting) {
        return (posting.revision() == null ? "" : "r" + posting.revision()) + SEPARATOR + posting.inputSha256()
                + SEPARATOR + (posting.extraction() == null ? "" : "e" + posting.extraction())
                + SEPARATOR + (posting.document().localOriginal() ? "local" : "");
    }

    private static TermKey key(String sortKey, String stamp) {
        String[] parts = sortKey.split(String.valueOf(SEPARATOR), 5);
        String[] stand = stamp.split(String.valueOf(SEPARATOR), 4);
        boolean localOriginal = stand.length > 3 && "local".equals(stand[3]);
        return new TermKey(new PageKey(parts[2], parts[3]), TermKind.of(parts[1]), parts[0],
                stand[0].isEmpty() ? null : stand[0].substring(1), stand[1], parts.length > 4 && !localOriginal,
                stand[2].isEmpty() ? null : stand[2].substring(1), sortKey, localOriginal);
    }

    private static org.apache.lucene.search.Query termQuery(Filter filter, String from, boolean inclusive) {
        BooleanQuery.Builder query = new BooleanQuery.Builder()
                .add(new TermInSetQuery(TERM_SOURCE, filter.sourceIds().stream().map(BytesRef::new).toList()),
                        BooleanClause.Occur.FILTER)
                .add(new TermQuery(new Term(TERM_VERSION, filter.processorVersion())), BooleanClause.Occur.FILTER);
        if (filter.pages() != null) {
            // Seite samt Unterseiten (ADR 0029): Begriffe der Dokumente tragen die Seite, zu der sie gehören.
            List<BytesRef> pages = new ArrayList<>(filter.pages().size());
            filter.pages().asMap().forEach((sourceId, pageIds) -> pageIds.forEach(pageId ->
                    pages.add(new BytesRef(page(new PageKey(sourceId, pageId))))));
            query.add(new TermInSetQuery(TERM_PAGE, pages), BooleanClause.Occur.FILTER);
        }
        if (filter.origin() != TermOrigin.ALL) {
            query.add(new TermQuery(new Term(TERM_DOCUMENT, "1")), filter.origin() == TermOrigin.DOCUMENTS
                    ? BooleanClause.Occur.FILTER : BooleanClause.Occur.MUST_NOT);
        }
        if (filter.kind() != null) {
            query.add(new TermQuery(new Term(TERM_KIND, filter.kind().id())), BooleanClause.Occur.FILTER);
        }
        if (filter.normalized() != null) {
            query.add(new TermQuery(new Term(TERM_NORMALIZED, filter.normalized())), BooleanClause.Occur.FILTER);
        }
        if (filter.anyOf() != null) {
            query.add(new TermInSetQuery(TERM_NORMALIZED, filter.anyOf().stream().map(BytesRef::new).toList()),
                    BooleanClause.Occur.FILTER);
        }
        if (filter.startsWith() != null) {
            query.add(new PrefixQuery(new Term(TERM_NORMALIZED, filter.startsWith())), BooleanClause.Occur.FILTER);
        }
        if (filter.prefix() != null) {
            org.apache.lucene.search.Query prefix = new BooleanQuery.Builder()
                    .add(new PrefixQuery(new Term(TERM_NORMALIZED, filter.prefix())), BooleanClause.Occur.SHOULD)
                    .add(new PrefixQuery(new Term(TERM_WORD, filter.prefix())), BooleanClause.Occur.SHOULD)
                    .build();
            query.add(prefix, BooleanClause.Occur.FILTER);
        }
        if (from != null) {
            query.add(TermRangeQuery.newStringRange(TERM_SORT, from, null, inclusive, false),
                    BooleanClause.Occur.FILTER);
        } else {
            query.add(new MatchAllDocsQuery(), BooleanClause.Occur.FILTER);
        }
        return query.build();
    }

    @Override
    public List<MetadataFact> factsOf(PageKey key) {
        Objects.requireNonNull(key, "key");
        return searchFacts(new TermQuery(new Term(FACT_PAGE, page(key))), MAX_FACTS_PER_PAGE,
                new Sort(new SortField(FACT_ORDER, SortField.Type.STRING)));
    }

    @Override
    public List<MetadataFact> facts(FactStore.Query query, String after, int limit) {
        Objects.requireNonNull(query, "query");
        if (limit < 1 || limit > FactStore.MAX_LIMIT) {
            throw new IllegalArgumentException("limit muss zwischen 1 und " + FactStore.MAX_LIMIT + " liegen");
        }
        if (query.sourceIds().isEmpty()) {
            return List.of();
        }
        BooleanQuery.Builder filter = new BooleanQuery.Builder()
                .add(new TermInSetQuery(FACT_SOURCE, query.sourceIds().stream().map(BytesRef::new).toList()),
                        BooleanClause.Occur.FILTER);
        if (query.type() != null) {
            filter.add(new TermQuery(new Term(FACT_TYPE, query.type())), BooleanClause.Occur.FILTER);
        }
        for (ArgumentCondition condition : query.conditions()) {
            filter.add(new TermQuery(new Term(FACT_ARGUMENT, condition.role() + SEPARATOR + condition.value())),
                    BooleanClause.Occur.FILTER);
        }
        if (after != null) {
            filter.add(new TermRangeQuery(FACT_ID, new BytesRef(after), null, false, false),
                    BooleanClause.Occur.FILTER);
        }
        return searchFacts(filter.build(), limit, new Sort(new SortField(FACT_ID, SortField.Type.STRING)));
    }

    private List<MetadataFact> searchFacts(org.apache.lucene.search.Query query, int limit, Sort sort) {
        requireOpen();
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                TopDocs top = searcher.search(query, limit, sort);
                StoredFields stored = searcher.storedFields();
                List<MetadataFact> facts = new ArrayList<>(top.scoreDocs.length);
                for (ScoreDoc hit : top.scoreDocs) {
                    MetadataFact fact = fact(stored.document(hit.doc));
                    if (fact != null) {
                        facts.add(fact);
                    }
                }
                return facts;
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht gelesen werden", e);
        }
    }

    /** Macht alle bisherigen Änderungen dauerhaft. */
    @Override
    public synchronized void flush() {
        requireOpen();
        try {
            writer.commit();
            uncommitted = 0;
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht geschrieben werden", e);
        }
    }

    /** Macht die Änderungen dauerhaft, schließt die Ablage und gibt die Sperre frei. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        try {
            if (uncommitted > 0) {
                TragicWriters.commitOnClose(writer, "Anreicherungsablage");
            }
        } catch (IOException e) {
            throw new PageCacheException("Anreicherungsablage " + path + " kann nicht geschrieben werden", e);
        } finally {
            closed = true;
            try {
                searchers.close();
            } catch (IOException | org.apache.lucene.store.AlreadyClosedException ignored) {
                // Der Writer wird trotzdem geschlossen.
            }
            closeQuietly(writer, directory);
        }
    }

    private void changed() throws IOException {
        if (++uncommitted >= COMMIT_EVERY) {
            writer.commit();
            uncommitted = 0;
        }
        searchers.maybeRefreshBlocking();
    }

    private static String page(PageKey key) {
        return key.sourceId() + SEPARATOR + key.pageId();
    }

    private static String id(PageKey key, String processorId) {
        return page(key) + SEPARATOR + processorId;
    }

    /**
     * Kennung eines Ergebnisses: für die Seite wie bisher, für ein Dokument mit Dokument, Abschnitt und Prozessor (ein
     * führendes {@code \1} hält sie von jeder Seitenkennung fern).
     */
    private static String id(Enrichment enrichment) {
        if (!enrichment.ofDocument()) {
            return id(enrichment.key(), enrichment.processorId());
        }
        return id(enrichment.document(), enrichment.section(), enrichment.processorId());
    }

    private static String id(DocumentKey document, int section, String processorId) {
        return "\u0001" + document.value() + SEPARATOR + section + SEPARATOR + processorId;
    }

    private static String attachment(DocumentKey document) {
        return page(document.page()) + SEPARATOR + (document.localOriginal()
                ? String.valueOf(SEPARATOR) + SEPARATOR + "local-original" : document.attachmentId().orElse(""));
    }

    private static Document document(Enrichment enrichment) {
        Document doc = new Document();
        doc.add(new StringField(ID, id(enrichment), Field.Store.NO));
        if (enrichment.ofDocument()) {
            DocumentKey document = enrichment.document();
            doc.add(new StringField(DOCUMENT_PAGE, page(enrichment.key()), Field.Store.NO));
            doc.add(new StringField(DOCUMENT_ATTACHMENT, attachment(document), Field.Store.NO));
            doc.add(new StringField(DOCUMENT, document.value(), Field.Store.NO));
            doc.add(new StringField(DOCUMENT_PROCESSOR, enrichment.processorId(), Field.Store.NO));
            storeDocument(doc, enrichment);
        } else {
            doc.add(new StringField(PAGE, page(enrichment.key()), Field.Store.NO));
        }
        doc.add(new StoredField(SOURCE_ID, enrichment.key().sourceId()));
        doc.add(new StoredField(PAGE_ID, enrichment.key().pageId()));
        doc.add(new StoredField(PROCESSOR_ID, enrichment.processorId()));
        doc.add(new StoredField(PROCESSOR_VERSION, enrichment.processorVersion()));
        doc.add(new StoredField(INPUT_SHA256, enrichment.inputSha256()));
        storeIfPresent(doc, REVISION, enrichment.revision());
        doc.add(new StoredField(STATUS, enrichment.status().name()));
        doc.add(new StoredField(PAYLOAD, enrichment.payloadJson()));
        for (String warning : enrichment.warnings()) {
            doc.add(new StoredField(WARNING, warning));
        }
        storeIfPresent(doc, ERROR_CODE, enrichment.errorCode());
        doc.add(new StoredField(COMPUTED_AT, enrichment.computedAt().toString()));
        return doc;
    }

    /**
     * Ein Dokument je Stück eines gültigen {@code embedding}-Ergebnisses, normiert für {@code DOT_PRODUCT}. Ein
     * Ergebnis, das sich nicht lesen lässt, ein zu großer oder ein Nullvektor bekommt keinen Vektor; das Ergebnis selbst
     * bleibt gespeichert, die Suche findet das Stück nur nicht.
     */
    private static List<Document> vectors(Enrichment enrichment) {
        if (!EMBEDDING.equals(enrichment.processorId()) || enrichment.status() != Enrichment.Status.OK) {
            return List.of();
        }
        EmbeddingPayload payload;
        try {
            payload = EmbeddingPayload.parse(enrichment.payloadJson());
        } catch (IllegalArgumentException e) {
            return List.of();
        }
        if (payload.dimensions() < 1) {
            return List.of();
        }
        String id = id(enrichment);
        List<Document> docs = new ArrayList<>(payload.chunks().size());
        for (int i = 0; i < payload.chunks().size(); i++) {
            EmbeddingPayload.Chunk chunk = payload.chunks().get(i);
            float[] vector = EmbeddingIndex.normalized(chunk.vector());
            if (isZero(vector)) {
                continue;
            }
            Document doc = new Document();
            doc.add(new StringField(VECTOR_OF, id, Field.Store.NO));
            doc.add(new StringField(VECTOR_PAGE, page(enrichment.key()), Field.Store.NO));
            doc.add(new StringField(VECTOR_SOURCE, enrichment.key().sourceId(), Field.Store.NO));
            doc.add(new StringField(VECTOR_VERSION, enrichment.processorVersion(), Field.Store.NO));
            doc.add(new StoredField(SOURCE_ID, enrichment.key().sourceId()));
            doc.add(new StoredField(PAGE_ID, enrichment.key().pageId()));
            doc.add(new StoredField(INPUT_SHA256, enrichment.inputSha256()));
            doc.add(new StoredField(CHUNK, i));
            doc.add(new StoredField(CHAR_START, chunk.charStart()));
            doc.add(new StoredField(CHAR_END, chunk.charEnd()));
            if (enrichment.ofDocument()) {
                doc.add(new StringField(VECTOR_DOCUMENT, "1", Field.Store.NO));
                doc.add(new StringField(VECTOR_DOCUMENT_KEY, enrichment.document().value(), Field.Store.NO));
                doc.add(new StringField(VECTOR_DOCUMENT_ATTACHMENT, attachment(enrichment.document()),
                        Field.Store.NO));
                storeDocument(doc, enrichment);
            }
            doc.add(new KnnFloatVectorField(vectorField(vector.length), vector,
                    VectorSimilarityFunction.DOT_PRODUCT));
            docs.add(doc);
        }
        return docs;
    }

    /** Ein Dokument je Begriff eines gültigen {@code terms}-Ergebnisses ({@link TermPayload#postings}). */
    private static List<Document> terms(Enrichment enrichment) {
        List<TermPosting> postings = TermPayload.postings(enrichment);
        if (postings.isEmpty()) {
            return List.of();
        }
        String id = id(enrichment);
        List<Document> docs = new ArrayList<>(postings.size());
        for (TermPosting posting : postings) {
            Document doc = new Document();
            doc.add(new StringField(TERM_OF, id, Field.Store.NO));
            doc.add(new StringField(TERM_PAGE, page(enrichment.key()), Field.Store.NO));
            doc.add(new StringField(TERM_SOURCE, enrichment.key().sourceId(), Field.Store.NO));
            doc.add(new StringField(TERM_KIND, posting.kind().id(), Field.Store.YES));
            doc.add(new StringField(TERM_NORMALIZED, posting.normalized(), Field.Store.YES));
            for (String word : TermText.words(posting.normalized())) {
                doc.add(new StringField(TERM_WORD, word, Field.Store.NO));
            }
            doc.add(new StringField(TERM_VERSION, posting.processorVersion(), Field.Store.NO));
            doc.add(new StringField(TERM_SORT, posting.sortKey(), Field.Store.NO));
            doc.add(new SortedDocValuesField(TERM_SORT, new BytesRef(posting.sortKey())));
            doc.add(new SortedDocValuesField(TERM_STAMP, new BytesRef(stamp(posting))));
            doc.add(new StoredField(SOURCE_ID, enrichment.key().sourceId()));
            doc.add(new StoredField(PAGE_ID, enrichment.key().pageId()));
            doc.add(new StoredField(TERM, posting.term()));
            doc.add(new StoredField(TERM_COUNT, posting.count()));
            storeIfPresent(doc, TERM_EXPANSION, posting.expansion());
            storeIfPresent(doc, TERM_SECTION, posting.section());
            storeIfPresent(doc, REVISION, posting.revision());
            doc.add(new StoredField(INPUT_SHA256, posting.inputSha256()));
            doc.add(new StoredField(PROCESSOR_VERSION, posting.processorVersion()));
            ByteBuffer packed = ByteBuffer.allocate(posting.occurrences().size() * 8);
            for (TermOccurrence occurrence : posting.occurrences()) {
                packed.putInt(occurrence.start()).putInt(occurrence.end());
            }
            doc.add(new StoredField(TERM_OCCURRENCES, packed.array()));
            if (enrichment.ofDocument()) {
                if (!enrichment.document().localOriginal()) {
                    doc.add(new StringField(TERM_DOCUMENT, "1", Field.Store.NO));
                }
                doc.add(new StringField(TERM_DOCUMENT_KEY, enrichment.document().value(), Field.Store.NO));
                doc.add(new StringField(TERM_DOCUMENT_ATTACHMENT, attachment(enrichment.document()), Field.Store.NO));
                storeDocument(doc, enrichment);
            }
            docs.add(doc);
        }
        return docs;
    }

    /** Ein Dokument je Fakt des Ergebnisses ({@link EnrichmentFacts}); andere Prozessoren tragen keine. */
    private static List<Document> facts(Enrichment enrichment) {
        if (enrichment.ofDocument() && !enrichment.document().localOriginal()) {
            return List.of();
        }
        List<MetadataFact> facts = EnrichmentFacts.of(enrichment);
        if (facts.isEmpty()) {
            return List.of();
        }
        String id = id(enrichment);
        List<Document> docs = new ArrayList<>(facts.size());
        for (int i = 0; i < facts.size(); i++) {
            MetadataFact fact = facts.get(i);
            Document doc = new Document();
            doc.add(new StringField(FACT_OF, id, Field.Store.NO));
            doc.add(new StringField(FACT_PROCESSOR, enrichment.processorId(), Field.Store.NO));
            if (enrichment.document().localOriginal()) {
                doc.add(new StringField(FACT_DOCUMENT_KEY, enrichment.document().value(), Field.Store.NO));
                doc.add(new StringField(FACT_DOCUMENT_ATTACHMENT, attachment(enrichment.document()), Field.Store.NO));
            }
            doc.add(new StringField(FACT_PAGE, page(enrichment.key()), Field.Store.NO));
            doc.add(new StringField(FACT_SOURCE, enrichment.key().sourceId(), Field.Store.NO));
            doc.add(new StringField(FACT_TYPE, fact.type(), Field.Store.NO));
            for (MetadataFact.Argument argument : fact.arguments()) {
                doc.add(new StringField(FACT_ARGUMENT, argument.role() + SEPARATOR + argument.value(),
                        Field.Store.NO));
            }
            doc.add(new StringField(FACT_ID, fact.id(), Field.Store.NO));
            doc.add(new SortedDocValuesField(FACT_ID, new BytesRef(fact.id())));
            doc.add(new SortedDocValuesField(FACT_ORDER, new BytesRef(enrichment.processorId() + SEPARATOR
                    + String.format("%06d", i))));
            doc.add(new StoredField(FACT, factJson(fact)));
            docs.add(doc);
        }
        return docs;
    }

    private static TermPosting posting(Document doc) {
        PageKey key = new PageKey(doc.get(SOURCE_ID), doc.get(PAGE_ID));
        TermKind kind = TermKind.of(doc.get(TERM_KIND));
        String normalized = doc.get(TERM_NORMALIZED);
        BytesRef bytes = doc.getBinaryValue(TERM_OCCURRENCES);
        ByteBuffer packed = ByteBuffer.wrap(bytes.bytes, bytes.offset, bytes.length);
        List<TermOccurrence> occurrences = new ArrayList<>(bytes.length / 8);
        while (packed.remaining() >= 8) {
            occurrences.add(new TermOccurrence(packed.getInt(), packed.getInt()));
        }
        DocumentKey document = documentKey(key, doc);
        int section = section(doc);
        return new TermPosting(key, kind, doc.get(TERM), normalized, doc.getField(TERM_COUNT).numericValue()
                .intValue(), doc.get(TERM_EXPANSION), doc.get(TERM_SECTION), occurrences, doc.get(REVISION),
                doc.get(INPUT_SHA256), doc.get(PROCESSOR_VERSION),
                TermIndex.sortKey(normalized, kind, document, section), document, section,
                doc.get(DOCUMENT_EXTRACTION));
    }

    private static String factJson(MetadataFact fact) {
        ObjectNode node = JSON.createObjectNode();
        node.put("id", fact.id());
        node.put("sourceId", fact.page().sourceId());
        node.put("pageId", fact.page().pageId());
        node.put("type", fact.type());
        if (fact.role() != null) {
            node.put("role", fact.role());
        }
        node.put("payload", fact.payloadJson());
        ArrayNode arguments = node.putArray("arguments");
        for (MetadataFact.Argument argument : fact.arguments()) {
            arguments.addObject().put("role", argument.role()).put("ordinal", argument.ordinal())
                    .put("value", argument.value());
        }
        MetadataFact.Provenance provenance = fact.provenance();
        ObjectNode origin = node.putObject("provenance");
        origin.put("processorId", provenance.processorId());
        origin.put("processorVersion", provenance.processorVersion());
        origin.put("inputSha256", provenance.inputSha256());
        if (provenance.revision() != null) {
            origin.put("revision", provenance.revision());
        }
        origin.put("computedAt", provenance.computedAt().toString());
        if (provenance.localSection() != null) {
            origin.put("localSection", provenance.localSection());
            origin.put("localPartId", provenance.localPartId());
        }
        if (fact.anchor() != null) {
            ObjectNode anchor = node.putObject("anchor");
            if (fact.anchor().section() != null) {
                anchor.put("section", fact.anchor().section());
            }
            if (fact.anchor().charStart() != null) {
                anchor.put("charStart", fact.anchor().charStart());
            }
            if (fact.anchor().charEnd() != null) {
                anchor.put("charEnd", fact.anchor().charEnd());
            }
        }
        return node.toString();
    }

    /** Der Fakt oder {@code null}, wenn das Dokument sich nicht lesen lässt; er wird beim nächsten Lauf neu abgeleitet. */
    private static MetadataFact fact(Document doc) {
        try {
            JsonNode node = JSON.readTree(doc.get(FACT));
            List<MetadataFact.Argument> arguments = new ArrayList<>();
            for (JsonNode argument : node.path("arguments")) {
                arguments.add(new MetadataFact.Argument(argument.path("role").asString(),
                        argument.path("ordinal").asInt(), argument.path("value").asString()));
            }
            JsonNode origin = node.path("provenance");
            JsonNode anchor = node.get("anchor");
            return new MetadataFact(node.path("id").asString(), new PageKey(node.path("sourceId").asString(),
                    node.path("pageId").asString()), node.path("type").asString(),
                    node.hasNonNull("role") ? node.get("role").asString() : null, node.path("payload").asString(),
                    arguments, new MetadataFact.Provenance(origin.path("processorId").asString(),
                    origin.path("processorVersion").asString(), origin.path("inputSha256").asString(),
                    origin.hasNonNull("revision") ? origin.get("revision").asString() : null,
                    Instant.parse(origin.path("computedAt").asString()),
                    origin.hasNonNull("localPartId") ? origin.get("localPartId").asString() : null,
                    origin.hasNonNull("localSection") ? origin.get("localSection").asInt() : null),
                    anchor == null ? null : new MetadataFact.Anchor(
                            anchor.hasNonNull("section") ? anchor.get("section").asString() : null,
                            anchor.hasNonNull("charStart") ? anchor.get("charStart").asInt() : null,
                            anchor.hasNonNull("charEnd") ? anchor.get("charEnd").asInt() : null));
        } catch (JacksonException | IllegalArgumentException | NullPointerException | DateTimeParseException e) {
            return null;
        }
    }

    /** v1/v2/v3 → v4: Fakten aus den gespeicherten Ergebnissen ableiten, ohne etwas neu zu berechnen. */
    private static void deriveFacts(IndexWriter writer) throws IOException {
        // Nahezu-Echtzeit-Leser: sieht die Löschungen der v1-Stufe ohne Commit.
        try (DirectoryReader reader = DirectoryReader.open(writer)) {
            for (LeafReaderContext leaf : reader.leaves()) {
                Bits live = leaf.reader().getLiveDocs();
                StoredFields stored = leaf.reader().storedFields();
                for (int doc = 0; doc < leaf.reader().maxDoc(); doc++) {
                    if (live != null && !live.get(doc)) {
                        continue;
                    }
                    Document found = stored.document(doc);
                    String processorId = found.get(PROCESSOR_ID);
                    if (processorId == null || !EnrichmentFacts.derivesFrom(processorId)) {
                        continue;
                    }
                    Enrichment enrichment;
                    try {
                        enrichment = enrichment(found);
                    } catch (RuntimeException e) {
                        continue;
                    }
                    writer.deleteDocuments(new Term(FACT_OF, id(enrichment.key(), processorId)));
                    writer.addDocuments(facts(enrichment));
                }
            }
        }
    }

    /** Je Dimension ein eigenes Feld, weil Lucene je Feld nur eine Dimension zulässt. */
    private static String vectorField(int dimensions) {
        return "vector" + dimensions;
    }

    private static boolean isZero(float[] vector) {
        for (float v : vector) {
            if (v != 0) {
                return false;
            }
        }
        return true;
    }

    /** v1 → v2: {@code embedding}-Ergebnisse ohne Vektoren löschen, damit sie neu berechnet werden. */
    private static void dropEmbeddingResults(Directory directory, IndexWriter writer) throws IOException {
        try (DirectoryReader reader = DirectoryReader.open(directory)) {
            for (LeafReaderContext leaf : reader.leaves()) {
                Bits live = leaf.reader().getLiveDocs();
                StoredFields stored = leaf.reader().storedFields();
                for (int doc = 0; doc < leaf.reader().maxDoc(); doc++) {
                    if (live != null && !live.get(doc)) {
                        continue;
                    }
                    Document found = stored.document(doc);
                    if (EMBEDDING.equals(found.get(PROCESSOR_ID))) {
                        writer.deleteDocuments(new Term(ID, id(new PageKey(found.get(SOURCE_ID),
                                found.get(PAGE_ID)), EMBEDDING)));
                    }
                }
            }
        }
    }

    private static Enrichment enrichment(Document doc) {
        PageKey key = new PageKey(doc.get(SOURCE_ID), doc.get(PAGE_ID));
        return new Enrichment(key, doc.get(PROCESSOR_ID),
                doc.get(PROCESSOR_VERSION), doc.get(INPUT_SHA256), doc.get(REVISION),
                Enrichment.Status.valueOf(doc.get(STATUS)), doc.get(PAYLOAD), List.of(doc.getValues(WARNING)),
                doc.get(ERROR_CODE), Instant.parse(doc.get(COMPUTED_AT)), documentKey(key, doc), section(doc),
                doc.get(DOCUMENT_EXTRACTION));
    }

    /** Anhang, Teil und Abschnitt getrennt gespeichert (Schlüsselform, ADR 0026); nie aus einer Zeichenkette zerlegt. */
    private static void storeDocument(Document doc, Enrichment enrichment) {
        if (enrichment.document().localOriginal()) {
            doc.add(new StoredField(LOCAL_ORIGINAL, "true"));
        }
        enrichment.document().attachmentId().ifPresent(id -> doc.add(new StoredField(ATTACHMENT_ID, id)));
        enrichment.document().part().ifPresent(id -> doc.add(new StoredField(PART_ID, id.value())));
        doc.add(new StoredField(SECTION, enrichment.section()));
        storeIfPresent(doc, DOCUMENT_EXTRACTION, enrichment.extraction());
    }

    private static DocumentKey documentKey(PageKey page, Document doc) {
        String partId = doc.get(PART_ID);
        return new DocumentKey(page, Optional.ofNullable(doc.get(ATTACHMENT_ID)),
                Optional.ofNullable(partId).map(PartId::parse), "true".equals(doc.get(LOCAL_ORIGINAL)));
    }

    private static int section(Document doc) {
        var field = doc.getField(SECTION);
        return field == null ? 0 : field.numericValue().intValue();
    }

    private static void storeIfPresent(Document doc, String field, String value) {
        if (value != null) {
            doc.add(new StoredField(field, value));
        }
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("Anreicherungsablage ist geschlossen");
        }
    }

    private static void closeQuietly(IndexWriter writer, Directory directory) {
        try {
            if (writer != null) {
                writer.rollback();
            }
        } catch (IOException | RuntimeException ignored) {
            // Beim Aufräumen zählt der ursprüngliche Fehler; Ungesichertes wird neu berechnet.
        }
        try {
            if (directory != null) {
                directory.close();
            }
        } catch (IOException | RuntimeException ignored) {
            // wie oben
        }
    }
}
