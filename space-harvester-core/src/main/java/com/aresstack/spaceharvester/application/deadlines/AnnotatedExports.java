package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentContent;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.jobs.JobCancelledException;
import com.aresstack.spaceharvester.application.jobs.JobContext;
import com.aresstack.spaceharvester.application.jobs.JobFailedException;
import com.aresstack.spaceharvester.application.jobs.JobState;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.jobs.JobTask;
import com.aresstack.spaceharvester.application.jobs.JobType;
import com.aresstack.spaceharvester.application.jobs.Jobs;
import com.aresstack.spaceharvester.application.observe.Listeners;
import com.aresstack.spaceharvester.application.observe.Subscription;
import com.aresstack.spaceharvester.document.DocxAnnotator;
import com.aresstack.spaceharvester.document.ExportDocumentNode;
import com.aresstack.spaceharvester.document.PdfAnnotator;
import com.aresstack.spaceharvester.document.PdfExportWriter;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Der annotierte Export (Angelo, 03.12.2026): ein Auftrag, der Dokumente erst analysiert und dann je Dokument eine
 * Kopie mit Kommentaren, Textmarker und Analyse schreibt, für ein einzelnes Dokument oder für alle Dokumente einer
 * Mappe samt den Anlagen ihrer E-Mails. Annotiert werden PDFs ({@link PdfAnnotator}) und Word-Dokumente im Format
 * {@code .docx} ({@link DocxAnnotator}); ein altes {@code .doc} wird als nicht unterstützt gemeldet. Der Knopf der
 * Extraktion und der Rechtsklick auf eine Mappe starten denselben Auftrag; er läuft im Auftragssystem
 * ({@link JobType#DOCUMENT_ANALYSIS}), lässt sich abbrechen und blockiert die Oberfläche nie.
 *
 * <p>Jeder Lauf schreibt in einen eigenen Ordner und steht in {@link #runs()}; jede Änderung geht an die Beobachter
 * (ADR 0027), damit die Oberfläche dort, wo der Export bestellt wurde, zeigt, dass er läuft oder fertig ist. Läufe
 * früherer Sitzungen liest {@link #restore} aus ihren Ordnern. Die Analyse selbst macht
 * {@link DeadlineAnalysisService}; ein Ergebnis, das für genau diesen Dokumentstand schon vorliegt, wird genommen und
 * nicht neu gerechnet. Das Original wird nie verändert.</p>
 */
public final class AnnotatedExports {

    /** Anhang am Dateinamen der annotierten Kopie. */
    public static final String SUFFIX = " (annotiert)";
    /** Die Zusammenfassung eines Laufs über eine Mappe; ohne Umlaut, damit jedes Dateisystem den Namen nimmt. */
    public static final String OVERVIEW = "Zusammenfassung.pdf";
    static final String CANCELLED = "Abgebrochen";
    static final String NOTHING_FOUND = "Die Analyse hat in diesem Dokument nichts gefunden.";
    /** Hinweis zu einem alten Word-Dokument (Wortlaut: UX-Manager, 03.12.2026). */
    static final String OLD_WORD = "Altes Word-Format (.doc). Bitte als .docx speichern.";
    static final String UNKNOWN_FORMAT = "Weder PDF noch Word-Dokument.";
    /** Zeile der Übersicht, wenn die Mappe nichts enthält, was der Export prüft. */
    static final String NOTHING_THERE = "In der Mappe liegt kein PDF und kein Word-Dokument.";

    private static final DateTimeFormatter FOLDER_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss", Locale.ROOT);
    private static final DateTimeFormatter SHOWN_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.ROOT);
    private static final byte[] PDF_MAGIC = {'%', 'P', 'D', 'F'};
    private static final System.Logger LOG = System.getLogger(AnnotatedExports.class.getName());

    /** Stand eines Laufs. */
    public enum State {
        RUNNING, DONE, CANCELLED, FAILED
    }

    /** Was aus einem Dokument geworden ist. */
    public enum Outcome {
        /** Die annotierte Kopie liegt vor. */
        ANNOTATED,
        /** Analysiert, aber nichts gefunden: bei einer Mappe ohne Kopie, bei einem einzelnen Dokument mit Kopie. */
        NOTHING_FOUND,
        /** Das Dokument hat keinen Text; ein PDF braucht erst die Texterkennung. */
        NO_TEXT,
        /** Das Dokument ist geschützt und wird nicht verändert. */
        PROTECTED,
        /** Ein altes Word-Dokument ({@code .doc}): gemeldet, nicht annotiert. */
        UNSUPPORTED,
        /** Nicht lesbar oder die Analyse ist fehlgeschlagen. */
        FAILED
    }

    /**
     * Ein Dokument eines Laufs.
     *
     * @param path     Ort unter der bestellten Mappe für die Anzeige, etwa {@code Unterordner/Vermerk.pdf}
     * @param outcome  was daraus geworden ist
     * @param file     die annotierte Kopie; {@code null} ohne
     * @param facts    Angaben im Dokument, {@code -1} unbekannt (Lauf einer früheren Sitzung)
     * @param keywords hervorgehobene Schlagwort-Stellen, {@code -1} unbekannt
     * @param reason   Satz für den Benutzer, wenn es keine Kopie gibt oder nichts gefunden wurde; sonst leer
     */
    public record Entry(String path, Outcome outcome, Path file, int facts, int keywords, String reason) {
    }

    /**
     * Ein Lauf, wie die Oberfläche ihn zeigt; unveränderlicher Schnappschuss.
     *
     * @param id      Kennung für {@link #cancel}
     * @param title   was bestellt wurde: Name des Dokuments oder der Mappe
     * @param folder  Ordner mit den Ergebnissen
     * @param single  ob genau ein Dokument bestellt wurde (sonst eine Mappe)
     * @param started Beginn
     * @param state   Stand
     * @param entries die Dokumente in der Reihenfolge, in der sie fertig wurden
     * @param message Grund bei {@link State#FAILED} oder {@link State#CANCELLED}, sonst leer
     */
    public record Run(String id, String title, Path folder, boolean single, Instant started, State state,
                      List<Entry> entries, String message) {

        public Run {
            entries = List.copyOf(entries);
        }

        /** Wie viele Dokumente dieses Ergebnis haben. */
        public int count(Outcome outcome) {
            return (int) entries.stream().filter(entry -> entry.outcome() == outcome).count();
        }

        /** Die Übersicht des Laufs; leer, wenn es keine gibt. */
        public Optional<Path> overview() {
            Path overview = folder.resolve(OVERVIEW);
            return Files.isRegularFile(overview) ? Optional.of(overview) : Optional.empty();
        }

        /** Die annotierten Kopien. */
        public List<Path> files() {
            return entries.stream().map(Entry::file).filter(Objects::nonNull).toList();
        }
    }

    /** Liefert die Dokumente eines Laufs; die App liest sie aus der E-Akte. Läuft im Auftrag, nie auf dem Swing-Thread. */
    public interface Documents {

        /** Ruft {@code visitor} für jedes Dokument, im selben Thread; kehrt zurück, wenn alle geliefert sind. */
        void walk(Visitor visitor) throws Exception;
    }

    /** Nimmt die Dokumente eines Laufs entgegen. */
    public interface Visitor {

        /**
         * Ein Dokument mit seinem Inhalt: ein PDF oder ein Word-Dokument.
         *
         * @param path Ort unter der bestellten Mappe, Teile mit {@code /} getrennt; der letzte ist der Dateiname
         */
        void document(DocumentRef document, String path, DocumentContent.Content content);

        /** Ein Dokument oder eine Mappe ließ sich nicht lesen. */
        void failed(String path, String reason);

        /** An sicheren Stellen rufen, damit ein Abbruch greift. */
        void checkpoint();
    }

    private final Jobs jobs;
    private final String owner;
    private final DeadlineAnalysisService analyses;
    private final Clock clock;
    private static final PdfAnnotator PDF_ANNOTATOR = new PdfAnnotator();
    private static final DocxAnnotator WORD_ANNOTATOR = new DocxAnnotator();
    private final List<Live> runs = new ArrayList<>();
    private final Listeners<Consumer<Run>> listeners = new Listeners<>("Annotierte Exporte");

    public AnnotatedExports(Jobs jobs, String owner, DeadlineAnalysisService analyses, Clock clock) {
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.owner = Objects.requireNonNull(owner, "owner");
        this.analyses = Objects.requireNonNull(analyses, "analyses");
        this.clock = Objects.requireNonNull(clock, "clock");
        // Auch ein Abbruch aus der Auftragsliste beendet den Lauf (ADR 0027: gemeldet, nicht abgefragt).
        jobs.subscribe(owner, this::jobChanged);
    }

    /** Die Läufe, der jüngste zuerst. */
    public List<Run> runs() {
        synchronized (runs) {
            return runs.stream().map(Live::snapshot)
                    .sorted(Comparator.comparing(Run::started).reversed()).toList();
        }
    }

    /** Meldet jeden geänderten Lauf, aus dem Thread des Auftrags. */
    public Subscription observe(Consumer<Run> changed) {
        return listeners.add(changed);
    }

    /**
     * Ein Ordner unter {@code root}, den noch kein Lauf hat und den es noch nicht gibt: Zeit und Titel, bei gleichem
     * Namen mit Nummer. So schreiben zwei Läufe, die in derselben Sekunde mit demselben Titel bestellt werden, nie in
     * denselben Ordner. Nur unter der Sperre von {@link #runs} rufen; vergeben ist der Ordner, sobald sein Lauf dort
     * steht.
     */
    private Path freeFolder(Path root, String title) {
        String name = FOLDER_TIME.format(LocalDateTime.ofInstant(clock.instant(), ZoneId.systemDefault())) + " "
                + safe(title);
        Path folder = root.resolve(name);
        for (int number = 2; known(folder) || Files.exists(folder); number++) {
            folder = root.resolve(name + " (" + number + ")");
        }
        return folder;
    }

    /**
     * Startet einen Lauf als Auftrag und kehrt sofort zurück.
     *
     * @param origin    Ablage der Dokumente, etwa {@code eakte}
     * @param title     Name des Dokuments oder der Mappe
     * @param root      Ordner aller Exporte; der Lauf bekommt darin seinen eigenen ({@link Run#folder()})
     * @param single    ob genau ein Dokument bestellt ist: Dann entsteht auch ohne Fund eine Kopie mit Analyseseite
     *                  und keine Übersicht
     * @param documents liefert die Dokumente
     */
    public Run start(String origin, String title, Path root, boolean single, Documents documents) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(documents, "documents");
        Live live;
        synchronized (runs) {
            live = new Live(UUID.randomUUID().toString(), title, freeFolder(root, title), single, clock.instant());
            runs.add(live);
        }
        publish(live);
        try {
            JobStatus job = jobs.submitInteractive(JobType.DOCUMENT_ANALYSIS, origin, null, null, owner,
                    Map.of(DeadlineAnalysisService.TITLE_PARAMETER, title),
                    JobTask.blocking(context -> execute(context, live, documents)));
            live.jobId = job.id();
        } catch (RuntimeException e) {
            live.finish(State.FAILED, "Auftrag nicht angenommen (" + e.getClass().getSimpleName() + ")");
            publish(live);
            throw e;
        }
        return live.snapshot();
    }

    /** Bricht einen laufenden Lauf ab; fertige Kopien bleiben. Ohne laufenden Lauf wirkungslos. */
    public void cancel(String runId) {
        Live live = find(runId);
        String jobId = live == null ? null : live.jobId;
        if (jobId != null && live.state() == State.RUNNING) {
            jobChanged(jobs.cancel(jobId, owner));
        }
    }

    /**
     * Ein Auftrag, der abgebrochen wird, solange er noch wartet, läuft nie an: {@link #execute} beendet seinen Lauf
     * dann nicht. Der Lauf endet deshalb hier, gleich ob der Abbruch von {@link #cancel} oder aus der Auftragsliste
     * kam. Ein Lauf, den {@link #execute} schon beendet hat, bleibt, wie er ist.
     */
    private void jobChanged(JobStatus status) {
        if (status.state() != JobState.CANCELLED) {
            return;
        }
        Live live;
        synchronized (runs) {
            live = runs.stream().filter(run -> status.id().equals(run.jobId)).findFirst().orElse(null);
        }
        if (live != null && live.endIfRunning(State.CANCELLED, CANCELLED)) {
            publish(live);
        }
    }

    /**
     * Liest die Läufe früherer Sitzungen aus ihren Ordnern unter {@code root}: je Ordner ein fertiger Lauf mit seinen
     * annotierten Kopien. Zahlen kennt nur die Übersicht im Ordner. Schon bekannte Ordner bleiben, wie sie sind.
     */
    public void restore(Path root) {
        if (root == null || !Files.isDirectory(root)) {
            return;
        }
        List<Live> found = new ArrayList<>();
        try (Stream<Path> folders = Files.list(root)) {
            for (Path folder : folders.filter(Files::isDirectory).toList()) {
                if (known(folder)) {
                    continue;
                }
                Live live = restored(folder);
                if (live != null) {
                    found.add(live);
                }
            }
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "Frühere Exporte nicht lesbar ({0})", e.getClass().getName());
            return;
        }
        List<Live> added = new ArrayList<>();
        synchronized (runs) {
            // Noch einmal unter der Sperre prüfen: Ein zweites Einlesen oder ein neuer Lauf kann den Ordner
            // inzwischen eingetragen haben.
            for (Live live : found) {
                if (!known(live.folder)) {
                    runs.add(live);
                    added.add(live);
                }
            }
        }
        added.forEach(this::publish);
    }

    private boolean known(Path folder) {
        synchronized (runs) {
            return runs.stream().anyMatch(run -> run.folder.equals(folder));
        }
    }

    private static Live restored(Path folder) throws IOException {
        String name = folder.getFileName().toString();
        Instant started = Files.getLastModifiedTime(folder).toInstant();
        String title = name;
        int timeLength = FOLDER_TIME.format(LocalDateTime.MIN.withYear(2000)).length();
        if (name.length() > timeLength) {
            try {
                started = LocalDateTime.parse(name.substring(0, timeLength), FOLDER_TIME)
                        .atZone(ZoneId.systemDefault()).toInstant();
                title = name.substring(timeLength).strip();
            } catch (DateTimeParseException e) {
                // ein Ordner, den nicht der Export angelegt hat: mit seinem Namen und seiner Änderungszeit zeigen
            }
        }
        List<Path> copies;
        try (Stream<Path> files = Files.walk(folder)) {
            copies = files.filter(Files::isRegularFile)
                    .filter(file -> Format.writes(file.getFileName().toString()))
                    .filter(file -> !file.equals(folder.resolve(OVERVIEW))).sorted().toList();
        }
        boolean overview = Files.isRegularFile(folder.resolve(OVERVIEW));
        if (copies.isEmpty() && !overview) {
            return null;
        }
        Live live = new Live(folder.toString(), title, folder, !overview, started);
        for (Path copy : copies) {
            live.add(new Entry(folder.relativize(copy).toString().replace('\\', '/'), Outcome.ANNOTATED, copy, -1, -1,
                    ""));
        }
        live.finish(State.DONE, "");
        return live;
    }

    private Live find(String runId) {
        synchronized (runs) {
            return runs.stream().filter(run -> run.id.equals(runId)).findFirst().orElse(null);
        }
    }

    private void publish(Live live) {
        Run run = live.snapshot();
        listeners.deliver(run, listener -> listener.accept(run));
    }

    /** Der Auftrag. Blockiert. */
    void execute(JobContext context, Live live, Documents documents) throws Exception {
        try {
            Files.createDirectories(live.folder);
            documents.walk(new Visitor() {
                @Override
                public void document(DocumentRef document, String path, DocumentContent.Content content) {
                    context.checkpoint();
                    context.discovered(1);
                    Entry entry = one(context, live, document, path, content);
                    if (entry.outcome() == Outcome.FAILED) {
                        context.failed(1);
                    } else {
                        context.processed(1);
                        if (entry.file() != null) {
                            context.written(1);
                        }
                    }
                    live.add(entry);
                    publish(live);
                }

                @Override
                public void failed(String path, String reason) {
                    context.discovered(1);
                    context.failed(1);
                    live.add(new Entry(path, Outcome.FAILED, null, 0, 0, reason));
                    publish(live);
                }

                @Override
                public void checkpoint() {
                    context.checkpoint();
                }
            });
            context.checkpoint();
            if (!live.single) {
                context.phase("overview", "Zusammenfassung schreiben");
                writeOverview(live);
            }
            if (live.count(Outcome.FAILED) > 0) {
                context.incomplete();
            }
            live.finish(State.DONE, "");
        } catch (CancellationException | JobCancelledException e) {
            live.finish(State.CANCELLED, CANCELLED);
            throw e;
        } catch (Exception e) {
            String reason = reason(e);
            live.finish(State.FAILED, reason);
            if (e instanceof JobFailedException) {
                throw e;
            }
            throw new JobFailedException("EXPORT_FAILED", "Annotierter Export fehlgeschlagen (" + reason + ")", e);
        } finally {
            publish(live);
        }
    }

    /** Ein Format, das der Export annotiert: prüfen und annotieren mit dem Werkzeug des Formats. */
    private enum Format {
        PDF(".pdf") {
            @Override
            Optional<PdfAnnotator.Result> refusal(byte[] bytes) throws IOException {
                return PdfAnnotator.refusal(bytes);
            }

            @Override
            PdfAnnotator.Result annotate(byte[] bytes, PdfAnnotator.Request request) throws IOException {
                return PDF_ANNOTATOR.annotate(bytes, request);
            }
        },
        WORD(".docx") {
            @Override
            Optional<PdfAnnotator.Result> refusal(byte[] bytes) throws IOException {
                return DocxAnnotator.refusal(bytes);
            }

            @Override
            PdfAnnotator.Result annotate(byte[] bytes, PdfAnnotator.Request request) throws IOException {
                return WORD_ANNOTATOR.annotate(bytes, request);
            }
        };

        /** Endung der annotierten Kopie. */
        private final String extension;

        Format(String extension) {
            this.extension = extension;
        }

        /** Ob eine Datei dieses Namens eine Kopie des Exports sein kann. */
        static boolean writes(String name) {
            String lower = name.toLowerCase(Locale.ROOT);
            return Stream.of(values()).anyMatch(format -> lower.endsWith(format.extension));
        }

        /** Leer, wenn sich das Dokument annotieren lässt; sonst das Ergebnis mit dem Grund. */
        abstract Optional<PdfAnnotator.Result> refusal(byte[] bytes) throws IOException;

        abstract PdfAnnotator.Result annotate(byte[] bytes, PdfAnnotator.Request request) throws IOException;
    }

    /**
     * Ein Dokument: am Inhalt erkennen, was es ist, dann prüfen, analysieren, annotieren, schreiben. Ein altes
     * Word-Dokument ({@code .doc}) wird gemeldet und nicht übergangen. Wirft nur bei Abbruch.
     */
    private Entry one(JobContext context, Live live, DocumentRef document, String path,
                      DocumentContent.Content given) {
        try {
            // Texterkennung (Angelo 03.12.2026): Gibt es zum PDF eine erkannte Kopie aus dem Text-Reiter, wird sie
            // annotiert; die Analyse liest denselben Stand, so passen Text und Fundstellen zusammen.
            DocumentContent.Content content = analyses.recognized(given);
            byte[] bytes = content.bytes();
            if (isPdf(bytes)) {
                return annotated(context, live, document, path, content, Format.PDF);
            }
            return switch (DocxAnnotator.kind(bytes)) {
                // Auch ein verschlüsseltes Word-Dokument geht an das Werkzeug: Es sagt, warum es nichts ändert.
                case DOCX, PROTECTED -> annotated(context, live, document, path, content, Format.WORD);
                case OLD_WORD -> new Entry(path, Outcome.UNSUPPORTED, null, 0, 0, OLD_WORD);
                case OTHER -> new Entry(path, Outcome.FAILED, null, 0, 0, UNKNOWN_FORMAT);
            };
        } catch (CancellationException | JobCancelledException e) {
            throw e;
        } catch (JobFailedException e) {
            return new Entry(path, Outcome.FAILED, null, 0, 0, e.getMessage());
        } catch (IOException | RuntimeException e) {
            return new Entry(path, Outcome.FAILED, null, 0, 0, reason(e));
        }
    }

    private Entry annotated(JobContext context, Live live, DocumentRef document, String path,
                            DocumentContent.Content content, Format format) throws IOException {
        byte[] bytes = content.bytes();
        context.phase("annotate", "Dokument prüfen");
        Optional<PdfAnnotator.Result> refusal = format.refusal(bytes);
        if (refusal.isPresent()) {
            return refused(path, refusal.get());
        }
        DeadlineAnalysisService.Analyzed analyzed = analyses.analyzeWithin(context, document, content);
        DocumentAnalysis analysis = analyzed.analysis();
        context.checkpoint();
        context.phase("annotate", "Dokument annotieren");
        // Die offenen Punkte der Analyseseite sind die Liste „Was fehlt“ der Fristprüfung, frisch geprüft wie beim
        // Öffnen der Extraktionsansicht (Rechtsquellen oder Angaben können sich seit der Analyse geändert haben).
        DeadlineReview review = analyses.reviews().review(analysis.document());
        PdfAnnotator.Result result = format.annotate(bytes,
                AnnotationPlan.of(content.title(), analysis, analyzed.text(), review));
        if (!result.annotated()) {
            return refused(path, result);
        }
        int facts = result.placed() + result.unplaced();
        int keywords = result.keywords() + result.negated();
        if (facts + keywords == 0 && !live.single) {
            return new Entry(path, Outcome.NOTHING_FOUND, null, 0, 0, NOTHING_FOUND);
        }
        Path target = target(live.folder, path, format.extension);
        Files.createDirectories(target.getParent());
        Path part = Files.createTempFile(target.getParent(), ".annotiert", ".teil");
        try {
            Files.write(part, result.pdf());
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
        // Ein einzeln bestelltes Dokument ohne Fund bekommt seine Kopie mit der Analyse, heißt aber nicht annotiert.
        return facts + keywords == 0 ? new Entry(path, Outcome.NOTHING_FOUND, target, 0, 0, NOTHING_FOUND)
                : new Entry(path, Outcome.ANNOTATED, target, facts, keywords, "");
    }

    private static Entry refused(String path, PdfAnnotator.Result result) {
        Outcome outcome = result.outcome() == PdfAnnotator.Outcome.NO_TEXT ? Outcome.NO_TEXT : Outcome.PROTECTED;
        return new Entry(path, outcome, null, 0, 0, result.reason());
    }

    private static boolean isPdf(byte[] bytes) {
        if (bytes.length < PDF_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < PDF_MAGIC.length; i++) {
            if (bytes[i] != PDF_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Die Datei der Kopie unter {@code folder}: derselbe Ort wie in der Mappe, der Name mit {@link #SUFFIX} und der
     * Endung des Formats.
     */
    static Path target(Path folder, String path, String extension) {
        String[] parts = path.split("/");
        Path directory = folder;
        for (int i = 0; i < parts.length - 1; i++) {
            if (!parts[i].isBlank()) {
                directory = directory.resolve(safe(parts[i]));
            }
        }
        String name = safe(parts[parts.length - 1]);
        String base = name.toLowerCase(Locale.ROOT).endsWith(extension)
                ? name.substring(0, name.length() - extension.length()) : name;
        Path target = directory.resolve(base + SUFFIX + extension);
        for (int number = 2; Files.exists(target); number++) {
            target = directory.resolve(base + SUFFIX + " " + number + extension);
        }
        return target;
    }

    /** Ein Dateiname ohne Pfadteile und Zeichen, die Windows nicht nimmt. */
    static String safe(String name) {
        String safe = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
        while (safe.endsWith(".")) {
            safe = safe.substring(0, safe.length() - 1).strip();
        }
        return safe.isEmpty() ? "Dokument" : safe;
    }

    /** Die Übersicht des Laufs als PDF: was annotiert wurde, wo nichts zu finden war und was nicht ging. */
    private void writeOverview(Live live) throws IOException {
        Run run = live.snapshot();
        Path target = run.folder().resolve(OVERVIEW);
        Path part = Files.createTempFile(run.folder(), ".zusammenfassung", ".teil");
        try {
            try (OutputStream out = Files.newOutputStream(part)) {
                new PdfExportWriter().write(new ExportDocumentNode("Annotierter Export: " + run.title(),
                        overview(run), List.of()), out);
            }
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    /** Der Text der Übersicht in Markdown. */
    static String overview(Run run) {
        StringBuilder text = new StringBuilder();
        text.append(PdfAnnotator.NOTICE).append("\n\n");
        text.append("Stand: ").append(SHOWN_TIME.format(LocalDateTime.ofInstant(run.started(),
                ZoneId.systemDefault()))).append(" · ").append(run.entries().size())
                .append(run.entries().size() == 1 ? " Dokument geprüft" : " Dokumente geprüft").append("\n\n");
        text.append("- Annotiert: ").append(run.count(Outcome.ANNOTATED)).append('\n');
        text.append("- Ohne Fund: ").append(run.count(Outcome.NOTHING_FOUND)).append('\n');
        text.append("- Ohne Text (erst Texterkennung): ").append(run.count(Outcome.NO_TEXT)).append('\n');
        text.append("- Geschützt: ").append(run.count(Outcome.PROTECTED)).append('\n');
        text.append("- Nicht unterstützt: ").append(run.count(Outcome.UNSUPPORTED)).append('\n');
        text.append("- Fehlgeschlagen: ").append(run.count(Outcome.FAILED)).append("\n\n");
        if (run.entries().isEmpty()) {
            text.append(NOTHING_THERE).append('\n');
            return text.toString();
        }
        text.append("| Dokument | Ergebnis | Angaben | Schlagworte | Hinweis |\n| --- | --- | --- | --- | --- |\n");
        for (Entry entry : run.entries()) {
            text.append("| ").append(cell(entry.path())).append(" | ").append(word(entry.outcome())).append(" | ")
                    .append(entry.outcome() == Outcome.ANNOTATED ? String.valueOf(entry.facts()) : "").append(" | ")
                    .append(entry.outcome() == Outcome.ANNOTATED ? String.valueOf(entry.keywords()) : "")
                    .append(" | ").append(cell(entry.reason())).append(" |\n");
        }
        return text.toString();
    }

    /** Das Ergebnis eines Dokuments als Wort, wie Übersicht und Oberfläche es schreiben. */
    public static String word(Outcome outcome) {
        return switch (outcome) {
            case ANNOTATED -> "annotiert";
            case NOTHING_FOUND -> "ohne Fund";
            case NO_TEXT -> "ohne Text";
            case PROTECTED -> "geschützt";
            case UNSUPPORTED -> "nicht unterstützt";
            case FAILED -> "fehlgeschlagen";
        };
    }

    private static String cell(String text) {
        return text == null ? "" : text.replace("\\", "\\\\").replace("|", "\\|").replaceAll("\\s+", " ")
                .replaceAll("([*_`\\[\\]<>#])", "\\\\$1");
    }

    private static String reason(Exception e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }

    /** Ein Lauf, solange er sich ändert. */
    static final class Live {

        private final String id;
        private final String title;
        private final Path folder;
        private final boolean single;
        private final Instant started;
        private final List<Entry> entries = new ArrayList<>();
        private State state = State.RUNNING;
        private String message = "";
        private volatile String jobId;

        Live(String id, String title, Path folder, boolean single, Instant started) {
            this.id = id;
            this.title = title == null || title.isBlank() ? "Dokument" : title.strip();
            this.folder = Objects.requireNonNull(folder, "folder");
            this.single = single;
            this.started = started;
        }

        synchronized void add(Entry entry) {
            entries.add(entry);
        }

        synchronized void finish(State end, String reason) {
            state = end;
            message = reason == null ? "" : reason;
        }

        /** Beendet den Lauf nur, wenn er noch läuft; ob das so war. */
        synchronized boolean endIfRunning(State end, String reason) {
            if (state != State.RUNNING) {
                return false;
            }
            finish(end, reason);
            return true;
        }

        synchronized State state() {
            return state;
        }

        synchronized int count(Outcome outcome) {
            return (int) entries.stream().filter(entry -> entry.outcome() == outcome).count();
        }

        synchronized Run snapshot() {
            return new Run(id, title, folder, single, started, state, entries, message);
        }
    }
}
