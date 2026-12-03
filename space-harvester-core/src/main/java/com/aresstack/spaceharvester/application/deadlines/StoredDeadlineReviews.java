package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.assets.Assets;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.enrichment.EnrichmentStore;
import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.Processor;
import com.aresstack.spaceharvester.application.extraction.Qualifier;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Die dauerhafte Ablage der Fristprüfung (Paket 4c, ADR 0035 §6) im vorhandenen Core-Speicher
 * ({@link EnrichmentStore}), kein PostgreSQL: je Dokument ein Eintrag mit Benutzerangaben und Abschlüssen (ohne ETag)
 * und ein Eintrag mit dem fertigen Analyseergebnis (mit ETag). Schlüssel ist {@code fristpruefung:<Ablage>} und die
 * Kennung des Dokuments; die Einträge berühren keine Seite einer Wissensquelle.
 *
 * <p>Gespeichert wird als JSON-Baum mit Schema-Angabe, nie über gebundene Records: Unbekannte oder fehlende Angaben
 * machen eine Datei nicht unlesbar (#1737), ein unlesbarer Eintrag gilt als nicht vorhanden. Das Prüfergebnis selbst
 * wird nicht zurückgelesen, sondern aus Analyse, Angaben und Abschluss neu berechnet: Es ist deterministisch, und
 * Prüfergebnisse erzeugt nur der Evaluator (ArchUnit). Inhalte der Dokumente kommen nie ins Log.
 */
public final class StoredDeadlineReviews implements DeadlineReviewStore, DocumentAnalysisArchive,
        LegalSourceProfiles {

    /** Vorsatz der Quellen-ID im Schlüssel. */
    static final String KEY_PREFIX = "fristpruefung:";
    /** Eintrag mit Benutzerangaben und Abschlüssen. */
    static final String INPUTS = "deadline-inputs";
    /** Eintrag mit dem fertigen Analyseergebnis. */
    static final String ANALYSIS = "deadline-analysis";
    static final String INPUTS_SCHEMA = "deadline-inputs/v1";
    static final String ANALYSIS_SCHEMA = "deadline-analysis/v1";
    /** Vorsatz der Quellen-ID im Schlüssel eines Steckbriefs; nie die Seite der Rechtsquelle selbst. */
    static final String PROFILE_PREFIX = "fristpruefung-steckbrief:";
    /** Eintrag mit dem bestätigten Steckbrief einer Seite (Paket 4b2). */
    static final String PROFILE = "legal-source-profile";
    static final String PROFILE_SCHEMA = "legal-source-profile/v1";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final System.Logger LOG = System.getLogger(StoredDeadlineReviews.class.getName());

    private final EnrichmentStore store;
    private final Clock clock;
    private final Map<List<String>, DeadlineReview> reviews = new HashMap<>();

    public StoredDeadlineReviews(EnrichmentStore store, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    // --- Angaben und Abschlüsse -----------------------------------------------------------------------------------

    @Override
    public synchronized List<UserInput> inputs(String origin, String documentId) {
        return read(origin, documentId).inputs;
    }

    @Override
    public synchronized void save(UserInput input) {
        Objects.requireNonNull(input, "input");
        Inputs content = read(input.origin(), input.documentId());
        content.inputs.removeIf(i -> i.key().equals(input.key()));
        content.inputs.add(input);
        write(input.origin(), input.documentId(), content);
    }

    @Override
    public synchronized void remove(UserInput.Key key) {
        Inputs content = read(key.origin(), key.documentId());
        if (content.inputs.removeIf(i -> i.key().equals(key))) {
            write(key.origin(), key.documentId(), content);
        }
    }

    @Override
    public synchronized Optional<ExceptionCheckClosure> closure(String origin, String documentId, String matterKey) {
        return read(origin, documentId).closures.stream().filter(c -> c.matterId().equals(matterKey)).findFirst();
    }

    @Override
    public synchronized void save(ExceptionCheckClosure closure) {
        Objects.requireNonNull(closure, "closure");
        DocumentRef document = closure.document();
        Inputs content = read(document.origin(), document.id());
        content.closures.removeIf(c -> c.matterId().equals(closure.matterId()));
        content.closures.add(closure);
        write(document.origin(), document.id(), content);
    }

    @Override
    public synchronized void removeClosure(String origin, String documentId, String matterKey) {
        Inputs content = read(origin, documentId);
        if (content.closures.removeIf(c -> c.matterId().equals(matterKey))) {
            write(origin, documentId, content);
        }
    }

    @Override
    public synchronized Optional<DeadlineReview> review(DocumentRef document) {
        DeadlineReview review = reviews.get(List.of(document.origin(), document.id()));
        return review != null && review.document().equals(document) ? Optional.of(review) : Optional.empty();
    }

    @Override
    public synchronized void save(DeadlineReview review) {
        Objects.requireNonNull(review, "review");
        reviews.put(List.of(review.document().origin(), review.document().id()), review);
    }

    // --- Steckbriefe ------------------------------------------------------------------------------------------------

    @Override
    public synchronized Optional<LegalSourceProfile> profile(String sourceId, String pageId) {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(pageId, "pageId");
        for (Enrichment found : store.find(new PageKey(PROFILE_PREFIX + sourceId, pageId))) {
            if (!PROFILE.equals(found.processorId())) {
                continue;
            }
            try {
                JsonNode payload = JSON.readTree(found.payloadJson());
                if (!PROFILE_SCHEMA.equals(payload.path("schema").asString(""))) {
                    return Optional.empty();
                }
                return Optional.of(profile(sourceId, pageId, payload));
            } catch (JacksonException | IllegalArgumentException | DateTimeParseException e) {
                LOG.log(System.Logger.Level.DEBUG, "Gespeicherter Steckbrief aus {0} unlesbar ({1})", sourceId,
                        e.getClass().getName());
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized void save(LegalSourceProfile profile) {
        Objects.requireNonNull(profile, "profile");
        LegalSourceProfile.Facts facts = profile.facts();
        ObjectNode payload = JSON.createObjectNode();
        payload.put("schema", PROFILE_SCHEMA);
        payload.put("version", profile.version());
        payload.put("by", profile.confirmedBy());
        payload.put("at", profile.confirmedAt().toString());
        payload.put("kind", facts.kind().name());
        payload.put("issuer", facts.issuer());
        facts.date().ifPresent(date -> payload.put("date", date.toString()));
        payload.put("fileReference", facts.fileReference());
        facts.validFrom().ifPresent(date -> payload.put("validFrom", date.toString()));
        facts.validUntil().ifPresent(date -> payload.put("validUntil", date.toString()));
        ArrayNode identifiers = payload.putArray("identifiers");
        facts.identifiers().forEach(identifiers::add);
        persist(new PageKey(PROFILE_PREFIX + profile.sourceId(), profile.pageId()), PROFILE, PROFILE_SCHEMA, "",
                payload);
    }

    /** Liest einen Steckbrief; eine unbekannte Art gilt als unbekannt, ein unlesbares Datum als nicht angegeben. */
    private static LegalSourceProfile profile(String sourceId, String pageId, JsonNode payload) {
        LegalKnowledgeRepository.Kind kind;
        try {
            kind = LegalKnowledgeRepository.Kind.valueOf(payload.path("kind").asString(""));
        } catch (IllegalArgumentException e) {
            kind = LegalKnowledgeRepository.Kind.UNKNOWN;
        }
        List<String> identifiers = new ArrayList<>();
        payload.path("identifiers").forEach(node -> identifiers.add(node.asString("")));
        LegalSourceProfile.Facts facts = new LegalSourceProfile.Facts(kind, payload.path("issuer").asString(""),
                date(payload.path("date")), payload.path("fileReference").asString(""),
                date(payload.path("validFrom")), date(payload.path("validUntil")), identifiers);
        return new LegalSourceProfile(sourceId, pageId, payload.path("version").asString(""), facts,
                payload.path("by").asString(""), Instant.parse(payload.path("at").asString("")));
    }

    private static Optional<java.time.LocalDate> date(JsonNode node) {
        try {
            return node.isMissingNode() || node.isNull() ? Optional.empty()
                    : Optional.of(java.time.LocalDate.parse(node.asString("")));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    // --- Analyseergebnisse ----------------------------------------------------------------------------------------

    @Override
    public synchronized Optional<DocumentAnalysis> load(DocumentRef document) {
        Objects.requireNonNull(document, "document");
        for (Enrichment found : store.find(key(document.origin(), document.id()))) {
            if (!ANALYSIS.equals(found.processorId()) || !document.version().equals(found.revision())) {
                continue;
            }
            try {
                JsonNode payload = JSON.readTree(found.payloadJson());
                if (!ANALYSIS_SCHEMA.equals(payload.path("schema").asString(""))) {
                    return Optional.empty();
                }
                return Optional.of(analysis(document, payload));
            } catch (JacksonException | IllegalArgumentException e) {
                LOG.log(System.Logger.Level.DEBUG, "Gespeicherte Analyse aus {0} unlesbar ({1})", document.origin(),
                        e.getClass().getName());
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized void forgetOrigin(String origin) {
        Objects.requireNonNull(origin, "origin");
        for (PageKey key : store.pagesWith(KEY_PREFIX + origin, ANALYSIS)) {
            store.remove(key, ANALYSIS);
        }
    }

    @Override
    public synchronized void save(DocumentAnalysis analysis) {
        Objects.requireNonNull(analysis, "analysis");
        if (analysis.state() != AnalysisState.COMPLETED || analysis.sample()) {
            return;
        }
        DocumentRef document = analysis.document();
        ObjectNode payload = JSON.createObjectNode();
        payload.put("schema", ANALYSIS_SCHEMA);
        ArrayNode processors = payload.putArray("processors");
        analysis.processors().forEach(p -> processor(processors.addObject(), p));
        ArrayNode notes = payload.putArray("notes");
        for (AnalysisNote note : analysis.notes()) {
            ObjectNode node = notes.addObject();
            node.put("code", note.code().name());
            node.put("text", note.text());
            processor(node.putObject("processor"), note.processor());
        }
        ArrayNode sections = payload.putArray("sections");
        for (AnalysisSection section : analysis.sections()) {
            ObjectNode node = sections.addObject();
            node.put("matterId", section.matterId());
            node.put("matter", section.matter());
            node.put("title", section.title());
            ArrayNode fields = node.putArray("fields");
            section.fields().forEach(field -> field(fields.addObject(), field));
        }
        persist(key(document.origin(), document.id()), ANALYSIS, ANALYSIS_SCHEMA, document.version(), payload);
    }

    // --- Lesen und Schreiben --------------------------------------------------------------------------------------

    private static final class Inputs {
        private final List<UserInput> inputs = new ArrayList<>();
        private final List<ExceptionCheckClosure> closures = new ArrayList<>();
    }

    private Inputs read(String origin, String documentId) {
        Inputs content = new Inputs();
        for (Enrichment found : store.find(key(origin, documentId))) {
            if (!INPUTS.equals(found.processorId())) {
                continue;
            }
            try {
                JsonNode payload = JSON.readTree(found.payloadJson());
                if (!INPUTS_SCHEMA.equals(payload.path("schema").asString(""))) {
                    return content;
                }
                for (JsonNode node : payload.path("inputs")) {
                    input(origin, documentId, node).ifPresent(content.inputs::add);
                }
                for (JsonNode node : payload.path("closures")) {
                    closure(origin, documentId, node).ifPresent(content.closures::add);
                }
            } catch (JacksonException e) {
                LOG.log(System.Logger.Level.DEBUG, "Gespeicherte Angaben aus {0} unlesbar ({1})", origin,
                        e.getClass().getName());
            }
        }
        return content;
    }

    private void write(String origin, String documentId, Inputs content) {
        ObjectNode payload = JSON.createObjectNode();
        payload.put("schema", INPUTS_SCHEMA);
        ArrayNode inputs = payload.putArray("inputs");
        for (UserInput input : content.inputs) {
            ObjectNode node = inputs.addObject();
            node.put("matter", input.matterKey());
            node.put("field", input.field().name());
            node.put("value", input.value());
            node.put("version", input.documentVersion());
            node.put("by", input.enteredBy());
            node.put("at", input.enteredAt().toString());
        }
        ArrayNode closures = payload.putArray("closures");
        for (ExceptionCheckClosure closure : content.closures) {
            ObjectNode node = closures.addObject();
            node.put("matter", closure.matterId());
            node.put("by", closure.closedBy());
            node.put("at", closure.closedAt().toString());
            node.put("catalog", closure.catalogVersion());
            node.put("knowledge", closure.knowledgeGeneration());
            node.put("version", closure.document().version());
        }
        persist(key(origin, documentId), INPUTS, INPUTS_SCHEMA, "", payload);
    }

    private void persist(PageKey key, String processor, String schema, String revision, ObjectNode payload) {
        String json = JSON.writeValueAsString(payload);
        store.save(new Enrichment(key, processor, schema, Assets.sha256(json.getBytes(StandardCharsets.UTF_8)),
                revision, Enrichment.Status.OK, json, List.of(), null, clock.instant()));
        store.flush();
    }

    private static PageKey key(String origin, String documentId) {
        return new PageKey(KEY_PREFIX + origin, documentId);
    }

    private static Optional<UserInput> input(String origin, String documentId, JsonNode node) {
        try {
            return Optional.of(new UserInput(origin, documentId, node.path("matter").asString(""),
                    UserInput.Field.valueOf(node.path("field").asString("")), node.path("value").asString(""),
                    node.path("version").asString(""), node.path("by").asString(""),
                    Instant.parse(node.path("at").asString(""))));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return Optional.empty(); // eine unlesbare Angabe fällt weg, die übrigen bleiben
        }
    }

    private static Optional<ExceptionCheckClosure> closure(String origin, String documentId, JsonNode node) {
        try {
            return Optional.of(new ExceptionCheckClosure(node.path("by").asString(""),
                    Instant.parse(node.path("at").asString("")), node.path("catalog").asString(""),
                    node.path("knowledge").asString(""),
                    new DocumentRef(origin, documentId, node.path("version").asString("")),
                    node.path("matter").asString("")));
        } catch (IllegalArgumentException | NullPointerException | DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static DocumentAnalysis analysis(DocumentRef document, JsonNode payload) {
        List<Processor> processors = new ArrayList<>();
        payload.path("processors").forEach(node -> processors.add(processor(node)));
        List<AnalysisNote> notes = new ArrayList<>();
        for (JsonNode node : payload.path("notes")) {
            try {
                notes.add(new AnalysisNote(AnalysisNote.Code.valueOf(node.path("code").asString("")),
                        node.path("text").asString(""), processor(node.path("processor"))));
            } catch (IllegalArgumentException e) {
                // unbekannter Hinweis einer neueren Fassung: weglassen
            }
        }
        List<AnalysisSection> sections = new ArrayList<>();
        for (JsonNode node : payload.path("sections")) {
            List<ExtractedField> fields = new ArrayList<>();
            for (JsonNode field : node.path("fields")) {
                field(field).ifPresent(fields::add);
            }
            sections.add(new AnalysisSection(node.path("matterId").asString(""), node.path("matter").asString(""),
                    node.path("title").asString(""), fields));
        }
        return new DocumentAnalysis(document, AnalysisState.COMPLETED, sections, "", false, notes, processors);
    }

    private static void processor(ObjectNode node, Processor processor) {
        node.put("id", processor.id());
        node.put("version", processor.version());
    }

    private static Processor processor(JsonNode node) {
        return new Processor(node.path("id").asString(""), node.path("version").asString(""));
    }

    private static void field(ObjectNode node, ExtractedField field) {
        node.put("key", field.key());
        node.put("label", field.label());
        node.put("value", field.value());
        node.put("raw", field.rawValue());
        node.put("status", field.status().name());
        node.put("origin", field.origin().name());
        processor(node.putObject("processor"), field.processor());
        node.put("verified", field.verified());
        SourceReference source = field.source();
        ObjectNode src = node.putObject("source");
        src.put("section", source.section());
        src.put("page", source.page());
        src.put("paragraph", source.paragraph());
        src.put("start", source.start());
        src.put("end", source.end());
        src.put("excerpt", source.excerpt());
        node.put("qualifier", field.qualifier().name());
        node.put("group", field.group());
        node.put("note", field.note());
    }

    private static Optional<ExtractedField> field(JsonNode node) {
        try {
            JsonNode src = node.path("source");
            SourceReference source = src.isObject() ? new SourceReference(src.path("section").asString(""),
                    src.path("page").asInt(0), src.path("paragraph").asInt(0), src.path("start").asInt(-1),
                    src.path("end").asInt(-1), src.path("excerpt").asString("")) : SourceReference.NONE;
            return Optional.of(new ExtractedField(node.path("key").asString(""), node.path("label").asString(""),
                    node.path("value").asString(""), node.path("raw").asString(""),
                    FieldStatus.valueOf(node.path("status").asString("")),
                    ExtractionOrigin.valueOf(node.path("origin").asString("")), processor(node.path("processor")),
                    node.path("verified").asBoolean(false), source,
                    Qualifier.valueOf(node.path("qualifier").asString(Qualifier.NONE.name())),
                    node.path("group").asString(""), node.path("note").asString("")));
        } catch (IllegalArgumentException | NullPointerException e) {
            return Optional.empty(); // ein Feld unbekannter Art fällt weg, die übrigen bleiben
        }
    }
}
