package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.assets.DocumentText;
import com.aresstack.spaceharvester.application.assets.DocumentTextException;
import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysisProvider;
import com.aresstack.spaceharvester.application.extraction.DocumentContent;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.Processor;
import com.aresstack.spaceharvester.application.extraction.FieldMerge;
import com.aresstack.spaceharvester.application.extraction.InMemoryDocumentAnalyses;
import com.aresstack.spaceharvester.application.jobs.JobCancelledException;
import com.aresstack.spaceharvester.application.jobs.JobContext;
import com.aresstack.spaceharvester.application.jobs.JobFailedException;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.jobs.JobTask;
import com.aresstack.spaceharvester.application.jobs.JobType;
import com.aresstack.spaceharvester.application.jobs.Jobs;
import com.aresstack.spaceharvester.application.observe.Subscription;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.UnaryOperator;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Die Dokumentanalyse der Fristen-Fachlogik (ADR 0035, Abschnitte 2–4) hinter {@link DocumentAnalysisProvider}: liest
 * den Dokumentstand über {@link DocumentContent}, den Text über die vorhandene Extraktion ({@link DocumentText}) und
 * führt die drei Stufen als ein Auftrag {@link JobType#DOCUMENT_ANALYSIS} aus:
 * <ol>
 *   <li>Regex ({@link IdentifierExtractor}); das Ergebnis ist sofort sichtbar,</li>
 *   <li>KI ({@link AiFactExtractor}), nur wenn das Dokument freigegeben ist ({@code AiRelease.mayProcess(origin, id)},
 *       unmittelbar vor dem Senden geprüft) und ein Modell eingestellt ist, sonst Hinweis
 *       {@link AnalysisNote.Code#AI_NOT_RELEASED} bzw. {@link AnalysisNote.Code#AI_UNAVAILABLE},</li>
 *   <li>Validierung ({@link ExtractionValidator}) der KI-Angaben.</li>
 * </ol>
 * Ergebnisse liegen im Speicher ({@link InMemoryDocumentAnalyses}), fertige zusätzlich dauerhaft
 * ({@link DocumentAnalysisArchive}, Paket 4c), und gehen per Beobachter hinaus (ADR 0027).
 * Ein Fehler der KI macht das Ergebnis nur teilweise; scheitert das Lesen, bleibt das bisherige Ergebnis mit Grund.
 * Die Stufen wenden keine Regeln an. Hinter ihnen prüft {@link DeadlineReviews} im selben Auftrag je Sachverhalt mit
 * {@link DeadlineRuleEvaluator} und legt das Prüfergebnis samt Liste „Was fehlt“ ab (ADR 0035, Nachtrag Paket 4a).
 */
public final class DeadlineAnalysisService implements DocumentAnalysisProvider {

    /** Angabe im Auftrag: Kennung des Dokuments. */
    public static final String DOCUMENT_PARAMETER = "document.id";
    /** Angabe im Auftrag: Version (ETag) des Dokuments. */
    public static final String VERSION_PARAMETER = "document.version";
    /** Angabe im Auftrag: Titel, nur zur Anzeige in der Auftragsliste. */
    public static final String TITLE_PARAMETER = "document.title";

    static final String RECOGNIZED_NOTE = "Der Text stammt aus der Texterkennung, nicht aus dem Dokument selbst. "
            + "Lesefehler sind möglich, bitte Kennzeichen und Daten am Original prüfen.";
    static final String AFTER_RESTART = "Nach dem Neustart nicht fortgesetzt; fertige Ergebnisse bleiben gespeichert";
    static final String OUTDATED = "Gespeichertes Ergebnis einer früheren Version (%s); bitte neu analysieren.";
    private static final System.Logger LOG = System.getLogger(DeadlineAnalysisService.class.getName());

    private final Jobs jobs;
    private final String owner;
    private final DocumentText texts;
    private final ExtractionStage regex;
    private final ExtractionStage ai;
    private final ExtractionStage validator;
    private final BiPredicate<String, String> mayProcess;
    private final InMemoryDocumentAnalyses results = new InMemoryDocumentAnalyses();
    private final DeadlineReviews reviews;
    private final DocumentAnalysisArchive archive;
    private final Set<DocumentRef> running = ConcurrentHashMap.newKeySet();
    private volatile DocumentContent content = DocumentContent.NONE;
    private volatile UnaryOperator<DocumentContent.Content> recognition = UnaryOperator.identity();

    /**
     * @param jobs       das Auftragssystem
     * @param owner      Auftraggeber der Analyseaufträge
     * @param texts      die vorhandene Textextraktion
     * @param regex      Stufe 1, produktiv {@link IdentifierExtractor}
     * @param ai         Stufe 2, produktiv {@link AiFactExtractor} mit der Modellzeile „Fristen“
     * @param validator  Stufe 3, produktiv {@link ExtractionValidator}
     * @param mayProcess KI-Freigabe je (Ablage, Kennung), produktiv {@code AiRelease::mayProcess}
     */
    public DeadlineAnalysisService(Jobs jobs, String owner, DocumentText texts, ExtractionStage regex,
                                   ExtractionStage ai, ExtractionStage validator,
                                   BiPredicate<String, String> mayProcess) {
        this(jobs, owner, texts, regex, ai, validator, mayProcess,
                new DeadlineRuleEvaluator(new PublicDeadlineRules()), new InMemoryDeadlineReviewStore(),
                LegalKnowledgeRepository.NONE, () -> "", Clock.systemDefaultZone(), DocumentAnalysisArchive.NONE);
    }

    /**
     * @param evaluator           die Regelauswertung je Sachverhalt hinter den drei Stufen
     * @param store               Ablage für Benutzerangaben, Abschlüsse und Prüfergebnisse
     * @param knowledge           die Rechtsquellen: Zustand und Suche
     * @param knowledgeGeneration Stand des Rechtswissens
     * @param clock               Zeitpunkt von Angaben und Abschlüssen
     * @param archive             dauerhafte Ablage fertiger Ergebnisse (Paket 4c)
     */
    public DeadlineAnalysisService(Jobs jobs, String owner, DocumentText texts, ExtractionStage regex,
                                   ExtractionStage ai, ExtractionStage validator,
                                   BiPredicate<String, String> mayProcess, DeadlineRuleEvaluator evaluator,
                                   DeadlineReviewStore store, LegalKnowledgeRepository knowledge,
                                   Supplier<String> knowledgeGeneration, Clock clock,
                                   DocumentAnalysisArchive archive) {
        this(jobs, owner, texts, regex, ai, validator, mayProcess, evaluator, store, knowledge, knowledgeGeneration,
                clock, archive, new InMemoryLegalSourceProfiles());
    }

    /** Wie oben, mit der Ablage der bestätigten Steckbriefe (Paket 4b2, dauerhaft mit 4c). */
    public DeadlineAnalysisService(Jobs jobs, String owner, DocumentText texts, ExtractionStage regex,
                                   ExtractionStage ai, ExtractionStage validator,
                                   BiPredicate<String, String> mayProcess, DeadlineRuleEvaluator evaluator,
                                   DeadlineReviewStore store, LegalKnowledgeRepository knowledge,
                                   Supplier<String> knowledgeGeneration, Clock clock,
                                   DocumentAnalysisArchive archive, LegalSourceProfiles profiles) {
        this.archive = Objects.requireNonNull(archive, "archive");
        this.reviews = new DeadlineReviews(new DeadlineReviewer(evaluator), store, document -> result(document), knowledge,
                knowledgeGeneration, profiles, clock);
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.owner = Objects.requireNonNull(owner, "owner");
        this.texts = Objects.requireNonNull(texts, "texts");
        this.regex = Objects.requireNonNull(regex, "regex");
        this.ai = Objects.requireNonNull(ai, "ai");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.mayProcess = Objects.requireNonNull(mayProcess, "mayProcess");
        for (JobStatus left : jobs.listAll(JobType.DOCUMENT_ANALYSIS)) {
            try {
                jobs.retire(left.id(), left.owner(), AFTER_RESTART);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.DEBUG, "Analyse nach dem Neustart nicht abgeschlossen ({0})",
                        e.getClass().getName());
            }
        }
    }

    /**
     * Schließt die Texterkennung an ({@code TextRecognition::apply}): Hat ein PDF eine erkannte Kopie, liest die Analyse
     * deren Text und vermerkt das ({@link AnalysisNote.Code#TEXT_RECOGNIZED}). {@code null}: unverändert.
     */
    public void recognition(UnaryOperator<DocumentContent.Content> recognition) {
        this.recognition = recognition == null ? UnaryOperator.identity() : recognition;
    }

    /**
     * Der Stand, den die Analyse liest: die erkannte Kopie, falls es eine gibt, sonst {@code read}. Wer neben der
     * Analyse dieselben Bytes braucht (annotierter Export), holt sie hier, damit Text und Fundstellen zusammenpassen.
     */
    public DocumentContent.Content recognized(DocumentContent.Content read) {
        return read == null ? null : recognition.apply(read);
    }

    /** Schließt die Ablage an, aus der Dokumente gelesen werden (die App: E-Akte); {@code null} trennt sie. */
    public void content(DocumentContent content) {
        this.content = content == null ? DocumentContent.NONE : content;
        DocumentContent connected = this.content;
        reviews.sourceNames(connected::name);
    }

    /**
     * Die KI-Freigabe der Ablage ist entzogen: Ihre Analyseergebnisse samt KI-Anteil fallen weg, ebenso die daraus
     * geprüften Ergebnisse (Angelo 13.11.2026: Entfernen löscht die Ergebnisse). Neu analysiert wird nur per Klick.
     */
    public void withdraw(String origin) {
        List<DocumentRef> forgotten;
        synchronized (releaseLock) {
            forgotten = results.forgetOrigin(origin);
            archive.forgetOrigin(origin);
        }
        for (DocumentRef document : forgotten) {
            reviews.refresh(DocumentAnalysis.notAnalyzed(document));
        }
    }

    /**
     * Hält Entzug und Ablage eines fertigen Ergebnisses auseinander: Eine KI-Antwort, die erst nach dem Entzug
     * eintrifft, darf die gelöschten Ergebnisse nicht wiederherstellen.
     */
    private final Object releaseLock = new Object();

    private static final String NOT_RELEASED_NOTE =
            "Das Dokument ist nicht für die KI freigegeben; nur die Mustersuche ist gelaufen.";

    @Override
    public DocumentAnalysis result(DocumentRef document) {
        DocumentAnalysis known = results.result(document);
        if (known.state() != AnalysisState.NOT_ANALYZED) {
            return known;
        }
        // Paket 4c: ein gespeichertes Ergebnis nach dem Neustart, veraltete Stufen als veraltet gekennzeichnet.
        // Nur, wenn inzwischen kein Lauf begonnen hat: Das Laden kann sich mit dem Start einer Analyse überschneiden.
        return archive.load(document).flatMap(this::restored).map(results::recordIfAbsent).orElse(known);
    }

    /**
     * Ein gespeichertes Ergebnis, wie es wieder gezeigt wird: Angaben der KI nur, solange das Dokument freigegeben ist
     * (ADR 0028), sonst gar nicht; eine Stufe in anderer Version als heute macht es veraltet.
     */
    private Optional<DocumentAnalysis> restored(DocumentAnalysis stored) {
        DocumentRef document = stored.document();
        boolean aiFields = stored.sections().stream().flatMap(s -> s.fields().stream())
                .anyMatch(f -> f.origin() == ExtractionOrigin.AI);
        if (aiFields && !mayProcess.test(document.origin(), document.id())) {
            return Optional.empty();
        }
        List<String> changed = new ArrayList<>();
        for (Processor before : stored.processors()) {
            for (ExtractionStage stage : List.of(regex, ai, validator)) {
                Processor now = stage.processor();
                if (now.id().equals(before.id()) && !now.version().equals(before.version())) {
                    changed.add(before.toString());
                }
            }
        }
        if (changed.isEmpty()) {
            return Optional.of(stored);
        }
        return Optional.of(withState(stored, AnalysisState.COMPLETED, List.of(new AnalysisNote(
                AnalysisNote.Code.OUTDATED, OUTDATED.formatted(String.join(", ", changed))))));
    }

    @Override
    public boolean canAnalyze(DocumentRef document) {
        return content.supports(document);
    }

    @Override
    public Subscription observe(Consumer<DocumentRef> changed) {
        return results.observe(changed);
    }

    @Override
    public void startAnalysis(DocumentRef document) {
        Objects.requireNonNull(document, "document");
        DocumentContent source = content;
        if (!source.supports(document)) {
            throw new UnsupportedOperationException("Für „" + document.origin() + "“ ist keine Ablage angeschlossen");
        }
        if (!running.add(document)) {
            return; // läuft schon; das Ergebnis kommt über den Beobachter
        }
        try {
            // Ein neuer Lauf ersetzt das bisherige Ergebnis ganz, auch Angaben, deren Freigabe inzwischen fehlt.
            results.replace(DocumentAnalysis.inProgress(document));
            jobs.submitInteractive(JobType.DOCUMENT_ANALYSIS, document.origin(), null, null, owner,
                    Map.of(DOCUMENT_PARAMETER, document.id(), VERSION_PARAMETER, document.version()),
                    JobTask.blocking(context -> {
                        try {
                            analyze(context, source, document);
                        } finally {
                            running.remove(document);
                        }
                    }));
        } catch (RuntimeException e) {
            running.remove(document);
            results.record(DocumentAnalysis.failed(document, "Analyse nicht angenommen: " + e.getMessage()));
            throw e;
        }
    }

    /** Der Auftrag. Blockiert. */
    void analyze(JobContext context, DocumentContent source, DocumentRef document) throws Exception {
        context.discovered(1);
        try {
            DocumentContent.Content read = fetch(context, source, document);
            run(context, text(context, document, read), read.recognized());
            context.processed(1);
            context.written(1);
        } catch (CancellationException | JobCancelledException e) {
            results.record(DocumentAnalysis.failed(document, "Abgebrochen"));
            throw e;
        } catch (JobFailedException e) {
            results.record(DocumentAnalysis.failed(document, e.getMessage()));
            context.failed(1);
            throw e;
        } catch (RuntimeException e) {
            results.record(DocumentAnalysis.failed(document, "Analyse gescheitert (" + reason(e) + ")"));
            context.failed(1);
            throw new JobFailedException("ANALYSIS_FAILED", "Analyse gescheitert (" + reason(e) + ")", e);
        }
    }

    /**
     * Ein Ergebnis samt dem Text, den die Analyse gelesen hat; auf ihn beziehen sich die Zeichenbereiche der
     * Fundstellen ({@code SourceReference.start()}).
     */
    record Analyzed(DocumentAnalysis analysis, String text) {
    }

    /**
     * Analysiert einen schon gelesenen Dokumentstand innerhalb eines fremden Auftrags, etwa des annotierten Exports
     * über eine ganze Mappe ({@link AnnotatedExports}): dieselben drei Stufen, dasselbe Ergebnis für die
     * Extraktionsansicht, aber kein eigener Auftrag und keine Zähler; die führt der Auftrag, der ruft. Ein fertiges
     * Ergebnis genau dieses Standes wird genommen und nicht neu gerechnet; dann wird nur der Text gelesen. Blockiert.
     *
     * @return das Ergebnis mit Stand {@link AnalysisState#COMPLETED} und der gelesene Text
     * @throws JobFailedException    wenn kein Text lesbar ist oder die Analyse scheitert; das Ergebnis trägt den Grund
     * @throws JobCancelledException wenn der Auftrag abgebrochen wird
     */
    Analyzed analyzeWithin(JobContext context, DocumentRef document, DocumentContent.Content given) {
        Objects.requireNonNull(document, "document");
        DocumentContent.Content read = recognized(Objects.requireNonNull(given, "read"));
        DocumentAnalysis known = result(document);
        if (known.state() == AnalysisState.COMPLETED) {
            return new Analyzed(known, text(context, document, read).text());
        }
        results.replace(DocumentAnalysis.inProgress(document));
        try {
            AnalysisInput input = text(context, document, read);
            return new Analyzed(run(context, input, read.recognized()), input.text());
        } catch (CancellationException | JobCancelledException e) {
            results.record(DocumentAnalysis.failed(document, "Abgebrochen"));
            throw e;
        } catch (JobFailedException e) {
            results.record(DocumentAnalysis.failed(document, e.getMessage()));
            throw e;
        } catch (RuntimeException e) {
            results.record(DocumentAnalysis.failed(document, "Analyse gescheitert (" + reason(e) + ")"));
            throw new JobFailedException("ANALYSIS_FAILED", "Analyse gescheitert (" + reason(e) + ")", e);
        }
    }

    /** Die drei Stufen auf einem gelesenen Text; legt Teilergebnis und Ergebnis ab und liefert das Ergebnis. */
    private DocumentAnalysis run(JobContext context, AnalysisInput input, boolean recognized) {
        DocumentRef document = input.document();
        context.checkpoint();
        DocumentAnalysis facts = regex.extract(input, DocumentAnalysis.notAnalyzed(document));
        // Teilergebnis sofort: Die Regex-Stufe ist schnell, die KI kann dauern.
        List<AnalysisNote> readNotes = recognized
                ? List.of(new AnalysisNote(AnalysisNote.Code.TEXT_RECOGNIZED, RECOGNIZED_NOTE)) : List.of();
        results.record(withState(facts, AnalysisState.IN_PROGRESS, readNotes));
        context.checkpoint();
        List<AnalysisNote> notes = new ArrayList<>(readNotes);
        DocumentAnalysis patternsOnly = facts;
        boolean askedAi = false;
        if (!mayProcess.test(document.origin(), document.id())) {
            notes.add(new AnalysisNote(AnalysisNote.Code.AI_NOT_RELEASED,
                    NOT_RELEASED_NOTE,
                    ai.processor()));
        } else if (!ai.available(input)) {
            notes.add(new AnalysisNote(AnalysisNote.Code.AI_UNAVAILABLE,
                    "Kein Modell für „Fristen“ eingestellt; nur die Mustersuche ist gelaufen.", ai.processor()));
        } else {
            context.phase("deadline-ai", "KI liest die Sachverhalte");
            askedAi = true;
            DocumentAnalysis answered = ai.extract(input, DocumentAnalysis.notAnalyzed(document));
            context.checkpoint();
            if (answered.state() == AnalysisState.FAILED) {
                notes.addAll(answered.notes());
                notes.add(new AnalysisNote(AnalysisNote.Code.AI_UNAVAILABLE,
                        "Die KI lieferte nichts (" + answered.failure() + "); nur die Mustersuche ist gelaufen.",
                        ai.processor()));
            } else {
                DocumentAnalysis checked = validator.extract(input, answered);
                facts = FieldMerge.merge(facts, checked);
            }
        }
        DocumentAnalysis completed;
        synchronized (releaseLock) {
            if (askedAi && !mayProcess.test(document.origin(), document.id())) {
                // Die Freigabe wurde entzogen, während die KI las: ihr Anteil fällt weg, die Mustersuche bleibt.
                facts = patternsOnly;
                notes.clear();
                notes.addAll(readNotes);
                notes.add(new AnalysisNote(AnalysisNote.Code.AI_NOT_RELEASED,
                        NOT_RELEASED_NOTE,
                        ai.processor()));
            }
            completed = results.record(withState(facts, AnalysisState.COMPLETED, notes));
            // Paket 4c: unter derselben Sperre wie der Entzug, damit nichts Entzogenes gespeichert bleibt.
            archive.save(completed);
        }
        context.checkpoint();
        // ADR 0035, Nachtrag Paket 4a: je Sachverhalt die Regelauswertung, im selben Auftrag.
        context.phase("deadline-rules", "Regeln prüfen");
        try {
            reviews.refresh(completed);
        } catch (RuntimeException e) {
            // Ein Fehler der Prüfung entwertet die Extraktion nicht: Die Analyse bleibt abgeschlossen.
            LOG.log(System.Logger.Level.WARNING, "Regelprüfung gescheitert ({0}, {1})", document.origin(),
                    e.getClass().getSimpleName());
        }
        return completed;
    }

    /** Die Fristprüfung: Prüfergebnis, Liste „Was fehlt“, Benutzerangaben und Abschluss. */
    public DeadlineReviews reviews() {
        return reviews;
    }

    private DocumentContent.Content fetch(JobContext context, DocumentContent source, DocumentRef document) {
        context.phase("document", "Dokument lesen");
        try {
            DocumentContent.Content read = recognition.apply(source.read(document));
            context.checkpoint();
            return read;
        } catch (CancellationException | JobCancelledException e) {
            throw e;
        } catch (Exception e) {
            throw new JobFailedException("DOCUMENT_UNREADABLE", "Dokument nicht lesbar (" + reason(e) + ")", e);
        }
    }

    private AnalysisInput text(JobContext context, DocumentRef document, DocumentContent.Content read) {
        context.phase("text", "Text lesen");
        String mediaType = read.mediaType().isBlank()
                ? texts.detect(read.title(), read.bytes()).orElse("") : read.mediaType();
        DocumentText.Extracted text;
        try {
            text = texts.extract(read.title(), mediaType, read.bytes());
        } catch (DocumentTextException e) {
            throw new JobFailedException("TEXT_" + e.reason(), "Kein Text lesbar (" + e.reason() + ")", e);
        }
        return new AnalysisInput(document, read.title(), mediaType, text.text(), text.truncated());
    }

    private static DocumentAnalysis withState(DocumentAnalysis analysis, AnalysisState state,
                                              List<AnalysisNote> extra) {
        List<AnalysisNote> notes = new ArrayList<>(analysis.notes());
        notes.addAll(extra);
        return new DocumentAnalysis(analysis.document(), state, analysis.sections(), "", false, notes,
                analysis.processors());
    }

    private static String reason(Exception e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }
}
