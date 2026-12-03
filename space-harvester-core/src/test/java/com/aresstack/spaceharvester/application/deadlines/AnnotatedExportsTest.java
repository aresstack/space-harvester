package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.ai.ModelRetry;
import com.aresstack.spaceharvester.application.assets.DocumentText;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentContent;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.Qualifier;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import com.aresstack.spaceharvester.application.jobs.InMemoryJobStore;
import com.aresstack.spaceharvester.application.jobs.JobLimits;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.jobs.JobTask;
import com.aresstack.spaceharvester.application.jobs.JobState;
import com.aresstack.spaceharvester.application.jobs.JobType;
import com.aresstack.spaceharvester.application.jobs.Jobs;
import com.aresstack.spaceharvester.application.passages.OpenNlpSentenceSegmenter;
import com.aresstack.spaceharvester.application.passages.SentenceSegmenter;
import com.aresstack.spaceharvester.application.stepmodel.StepModel;
import com.aresstack.spaceharvester.document.PdfAnnotator;
import com.aresstack.spaceharvester.source.KnowledgeTextSegmentation;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationHighlight;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationUnderline;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Der annotierte Export als Auftrag, mit erzeugten PDFs; alle Texte erfunden. */
class AnnotatedExportsTest {

    private static final SentenceSegmenter SENTENCES = OpenNlpSentenceSegmenter.german(
            SentenceSegmenter.splitter(KnowledgeTextSegmentation.defaults()));
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-03T11:00:00Z"), ZoneOffset.UTC);
    private static final List<String> DECREE = List.of(
            "Hafenamt Nordkai, Vermerk zur Kasse",
            "1. Verwahrungsbuch",
            "Bewirtschafternummer: 0314 0421",
            "Es handelt sich um durchlaufende Gelder der Werft.",
            "Fuer das Nachbarkonto fallen keine durchlaufenden Gelder an.");
    private static final List<String> LETTER = List.of("Einladung zum Hafenfest", "Beginn ist um zehn Uhr am Kai.");

    private final Jobs jobs = new Jobs(new InMemoryJobStore(), Runnable::run,
            new JobLimits(2, 5, Duration.ofHours(1)), Clock.systemUTC());
    private final PdfText texts = new PdfText();
    private final DeadlineAnalysisService analyses = new DeadlineAnalysisService(jobs, "tester", texts,
            new IdentifierExtractor(SENTENCES), new AiFactExtractor(new NoModel(), ModelRetry.Listener.LOG_ONLY, 1000,
                    IdentifierExtractor::parts, () -> 1),
            new ExtractionValidator(IdentifierExtractor::parts), (origin, id) -> false);
    private final AnnotatedExports exports = new AnnotatedExports(jobs, "tester", analyses, CLOCK);

    @TempDir
    Path root;

    private static byte[] pdf(List<String> lines) {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                float y = 760f;
                for (String line : lines) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f);
                    stream.newLineAtOffset(72f, y);
                    stream.showText(line);
                    stream.endText();
                    y -= 18f;
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static DocumentRef ref(String name) {
        return new DocumentRef("eakte", "/akte/" + name, "\"etag-1\"");
    }

    private static void deliver(AnnotatedExports.Visitor visitor, String path, byte[] bytes) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        visitor.document(ref(path), path, new DocumentContent.Content(name, "application/pdf", bytes));
    }

    private static String text(Path pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(document).replaceAll("\\s+", " ");
        }
    }

    @Test
    void aFolderRunAnnotatesWhatHasFindingsAndListsTheRestInTheOverview() throws IOException {
        List<AnnotatedExports.Run> seen = new CopyOnWriteArrayList<>();
        exports.observe(seen::add);

        AnnotatedExports.Run started = exports.start("eakte", "Mappe: Kasse", root, false, visitor -> {
            deliver(visitor, "Vermerk Nordkai.pdf", pdf(DECREE));
            deliver(visitor, "Post/Rundschreiben.eml/Einladung.pdf", pdf(LETTER));
            deliver(visitor, "Post/Scan.pdf", pdf(List.of()));
            visitor.failed("Post/Defekt.eml", "E-Mail nicht lesbar");
        });

        AnnotatedExports.Run run = exports.runs().get(0);
        assertThat(run.id()).isEqualTo(started.id());
        assertThat(run.state()).isEqualTo(AnnotatedExports.State.DONE);
        assertThat(run.folder().getFileName().toString()).isEqualTo("2026-12-03 11-00-00 Mappe_ Kasse");
        assertThat(run.entries()).extracting(AnnotatedExports.Entry::outcome).containsExactly(
                AnnotatedExports.Outcome.ANNOTATED, AnnotatedExports.Outcome.NOTHING_FOUND,
                AnnotatedExports.Outcome.NO_TEXT, AnnotatedExports.Outcome.FAILED);
        AnnotatedExports.Entry annotated = run.entries().get(0);
        assertThat(annotated.file()).isEqualTo(run.folder().resolve("Vermerk Nordkai (annotiert).pdf")).exists();
        assertThat(annotated.facts()).isPositive();
        assertThat(annotated.keywords()).as("eine Stelle, eine verneinte, das Buch").isGreaterThanOrEqualTo(3);
        assertThat(run.entries().get(2).reason()).contains("Texterkennung");
        try (PDDocument document = Loader.loadPDF(annotated.file().toFile())) {
            List<PDAnnotation> marks = document.getPage(0).getAnnotations();
            assertThat(marks).filteredOn(PDAnnotationUnderline.class::isInstance)
                    .extracting(PDAnnotation::getContents)
                    .anySatisfy(comment -> assertThat(comment).contains("Bewirtschafternummer").contains("03140421"));
            assertThat(marks).filteredOn(PDAnnotationHighlight.class::isInstance)
                    .extracting(PDAnnotation::getContents)
                    .contains("Schlagwort: durchlaufende Gelder", "Schlagwort: durchlaufende Gelder (hier verneint)");
            assertThat(document.getNumberOfPages()).as("Original und Analyseseite").isEqualTo(2);
        }
        assertThat(run.overview()).isPresent();
        assertThat(text(run.overview().get())).contains("Annotierter Export: Mappe: Kasse")
                .contains("Vermerk Nordkai.pdf").contains("ohne Fund").contains("ohne Text")
                .contains("E-Mail nicht lesbar");
        assertThat(seen).as("jede Änderung geht an die Beobachter").hasSizeGreaterThanOrEqualTo(5);
        assertThat(seen.get(0).state()).isEqualTo(AnnotatedExports.State.RUNNING);
        assertThat(jobs.listAll(JobType.DOCUMENT_ANALYSIS)).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(JobState.COMPLETED);
            assertThat(job.sourceId()).isEqualTo("eakte");
        });
    }

    @Test
    void aSingleDocumentAlwaysGetsItsCopyAndNoOverview() throws IOException {
        exports.start("eakte", "Einladung.pdf", root, true,
                visitor -> deliver(visitor, "Einladung.pdf", pdf(LETTER)));

        AnnotatedExports.Run run = exports.runs().get(0);
        assertThat(run.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.outcome()).as("Kopie ja, aber ehrlich benannt")
                    .isEqualTo(AnnotatedExports.Outcome.NOTHING_FOUND);
            assertThat(entry.reason()).isEqualTo(AnnotatedExports.NOTHING_FOUND);
            assertThat(entry.file()).exists();
        });
        assertThat(run.overview()).isEmpty();
        assertThat(text(run.files().get(0))).contains("Analyse").contains("Einladung.pdf");
    }

    @Test
    void anAnalysisThatIsAlreadyThereIsNotRunAgain() {
        byte[] decree = pdf(DECREE);
        DocumentRef document = ref("Vermerk Nordkai.pdf");
        analyses.content(new DocumentContent() {
            @Override
            public boolean supports(DocumentRef ref) {
                return true;
            }

            @Override
            public Content read(DocumentRef ref) {
                return new Content("Vermerk Nordkai.pdf", "application/pdf", decree);
            }
        });
        analyses.startAnalysis(document);
        var before = analyses.result(document);

        exports.start("eakte", "Vermerk Nordkai.pdf", root, true,
                visitor -> deliver(visitor, "Vermerk Nordkai.pdf", decree));

        assertThat(analyses.result(document)).as("das vorhandene Ergebnis genügt").isSameAs(before);
        assertThat(exports.runs().get(0).entries()).singleElement()
                .satisfies(entry -> assertThat(entry.facts()).isPositive());
    }

    @Test
    void aFailingStoreEndsTheRunWithItsReasonAndKeepsWhatIsDone() {
        exports.start("eakte", "Mappe", root, false, visitor -> {
            deliver(visitor, "Vermerk Nordkai.pdf", pdf(DECREE));
            throw new IOException("Keine angemeldete Verbindung zur E-Akte");
        });

        AnnotatedExports.Run run = exports.runs().get(0);
        assertThat(run.state()).isEqualTo(AnnotatedExports.State.FAILED);
        assertThat(run.message()).contains("Keine angemeldete Verbindung");
        assertThat(run.files()).singleElement().satisfies(file -> assertThat(file).exists());
        assertThat(jobs.listAll(JobType.DOCUMENT_ANALYSIS).get(0).state()).isEqualTo(JobState.FAILED);
    }

    @Test
    void twoRunsOfTheSameSecondWithTheSameTitleGetTheirOwnFolders() {
        AnnotatedExports.Run first = exports.start("eakte", "Mappe Kasse", root, false,
                visitor -> deliver(visitor, "Vermerk Nordkai.pdf", pdf(DECREE)));
        AnnotatedExports.Run second = exports.start("eakte", "Mappe Kasse", root, false,
                visitor -> deliver(visitor, "Vermerk Nordkai.pdf", pdf(DECREE)));

        assertThat(first.folder().getFileName().toString()).isEqualTo("2026-12-03 11-00-00 Mappe Kasse");
        assertThat(second.folder().getFileName().toString()).isEqualTo("2026-12-03 11-00-00 Mappe Kasse (2)");
        assertThat(exports.runs()).allSatisfy(run -> {
            assertThat(run.overview()).isPresent();
            assertThat(run.files()).singleElement().satisfies(file -> assertThat(file).exists());
        });
    }

    @Test
    void aRunCancelledWhileItsJobStillWaitsEndsAsCancelled() {
        // Ein Platz, und der ist belegt: Der Auftrag des Exports wartet und läuft nie an.
        Jobs busy = new Jobs(new InMemoryJobStore(), command -> { }, new JobLimits(1, 5, Duration.ofHours(1)),
                Clock.systemUTC());
        busy.submitInteractive(JobType.DOCUMENT_ANALYSIS, "eakte", null, null, "tester", Map.of(),
                JobTask.blocking(context -> { }));
        AnnotatedExports waiting = new AnnotatedExports(busy, "tester", analyses, CLOCK);
        List<AnnotatedExports.Run> seen = new CopyOnWriteArrayList<>();
        waiting.observe(seen::add);
        AnnotatedExports.Run started = waiting.start("eakte", "Mappe", root, false, visitor -> { });
        assertThat(busy.listAll(JobType.DOCUMENT_ANALYSIS)).extracting(JobStatus::state)
                .contains(JobState.QUEUED);

        waiting.cancel(started.id());

        assertThat(waiting.runs()).singleElement().satisfies(run -> {
            assertThat(run.state()).isEqualTo(AnnotatedExports.State.CANCELLED);
            assertThat(run.message()).isEqualTo(AnnotatedExports.CANCELLED);
        });
        assertThat(seen.get(seen.size() - 1).state()).isEqualTo(AnnotatedExports.State.CANCELLED);
    }


    @Test
    void thePlanSaysWhichOfSeveralEqualPlacesAFieldMeans() {
        String read = "Eine Frist bis 31.12.2026 wurde nicht gewaehrt.\nEs gilt die Frist bis 31.12.2026 fuer das Konto.";
        int second = read.lastIndexOf("Frist bis");
        DocumentRef document = ref("Vermerk.pdf");
        DocumentAnalysis analysis = DocumentAnalysis.completed(document, List.of(new AnalysisSection("Fristen", List.of(
                field("Fristende", new SourceReference("", 0, 0, second, second + 20, "Frist bis 31.12.2026")),
                field("Stichtag", new SourceReference("", 0, 0, "Frist bis 31.12.2026")),
                field("Aussteller", new SourceReference("", 0, 0, 5, 10, "Frist"))))));

        List<PdfAnnotator.Fact> facts = AnnotationPlan.of("Vermerk.pdf", analysis, read, DeadlineReview.none(analysis.document())).facts();

        assertThat(facts).extracting(PdfAnnotator.Fact::occurrence).containsExactly(
                new PdfAnnotator.Occurrence(2, 2), PdfAnnotator.Occurrence.UNKNOWN, new PdfAnnotator.Occurrence(1, 2));
        assertThat(AnnotationPlan.of("Vermerk.pdf", analysis, "", DeadlineReview.none(analysis.document())).facts())
                .as("ohne den Text der Analyse ist keine Stelle bekannt")
                .allSatisfy(fact -> assertThat(fact.occurrence()).isEqualTo(PdfAnnotator.Occurrence.UNKNOWN));
    }

    private static ExtractedField field(String label, SourceReference source) {
        return new ExtractedField(label.toLowerCase(Locale.ROOT), label, "31.12.2026", "", FieldStatus.EXPLICIT,
                ExtractionOrigin.REGEX, null, true, source, Qualifier.NONE, "", "");
    }

    @Test
    void earlierRunsComeBackFromTheirFolders() {
        exports.start("eakte", "Mappe Kasse", root, false, visitor -> {
            deliver(visitor, "Vermerk Nordkai.pdf", pdf(DECREE));
            deliver(visitor, "Post/Vermerk Suedkai.pdf", pdf(DECREE));
        });
        AnnotatedExports later = new AnnotatedExports(jobs, "tester", analyses, CLOCK);

        later.restore(root);
        later.restore(root);

        assertThat(later.runs()).singleElement().satisfies(run -> {
            assertThat(run.title()).isEqualTo("Mappe Kasse");
            assertThat(run.state()).isEqualTo(AnnotatedExports.State.DONE);
            assertThat(run.started()).isEqualTo(CLOCK.instant().atZone(ZoneOffset.UTC).toLocalDateTime()
                    .atZone(java.time.ZoneId.systemDefault()).toInstant());
            assertThat(run.single()).isFalse();
            assertThat(run.entries()).extracting(AnnotatedExports.Entry::path).containsExactly(
                    "Post/Vermerk Suedkai (annotiert).pdf", "Vermerk Nordkai (annotiert).pdf");
            assertThat(run.overview()).isPresent();
        });
    }

    @Test
    void keywordsAreFoundEverywhereAndANegatedSentenceSaysSo() {
        String page = "Es handelt sich um durchlaufende Gelder der Werft. Fuer das Nachbarkonto fallen keine "
                + "durchlaufenden Gelder an. Gebucht wird im Vorschussbuch.";

        List<DeadlineKeywords.Keyword> found = DeadlineKeywords.find(page);

        assertThat(found).extracting(DeadlineKeywords.Keyword::term).containsExactly(
                DeadlineKeywords.PASS_THROUGH, DeadlineKeywords.PASS_THROUGH, DeadlineKeywords.BOOK_ADVANCE);
        assertThat(found).extracting(DeadlineKeywords.Keyword::negated).containsExactly(false, true, false);
        assertThat(page.substring(found.get(1).start(), found.get(1).end())).isEqualTo("durchlaufenden Gelder");
    }

    @Test
    void theCopyKeepsItsPlaceAndNeverOverwrites() throws IOException {
        Path first = AnnotatedExports.target(root, "Post/Mail: Januar.eml/Anlage?.PDF");
        Files.createDirectories(first.getParent());
        Files.writeString(first, "x");

        Path second = AnnotatedExports.target(root, "Post/Mail: Januar.eml/Anlage?.PDF");

        assertThat(root.relativize(first).toString().replace('\\', '/'))
                .isEqualTo("Post/Mail_ Januar.eml/Anlage_ (annotiert).pdf");
        assertThat(second.getFileName().toString()).isEqualTo("Anlage_ (annotiert) 2.pdf");
    }

    /** Liest den Text eines PDF wie die Textextraktion der App und zählt die Aufrufe. */
    private static final class PdfText implements DocumentText {

        final AtomicInteger extractions = new AtomicInteger();

        @Override
        public String id() {
            return "pdf";
        }

        @Override
        public String version() {
            return "1";
        }

        @Override
        public Optional<String> detect(byte[] content) {
            return Optional.of("application/pdf");
        }

        @Override
        public Extracted extract(String title, String mediaType, byte[] content) {
            extractions.incrementAndGet();
            try (PDDocument document = Loader.loadPDF(content)) {
                return new Extracted(new PDFTextStripper().getText(document), false);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** Kein Modell: Die KI-Stufe läuft in diesen Tests nie (das Dokument ist nicht freigegeben). */
    private static final class NoModel implements StepModel {

        @Override
        public String version() {
            return "none";
        }

        @Override
        public boolean available() {
            return false;
        }

        @Override
        public String complete(String instructions, String input) {
            throw new IllegalStateException("Die KI darf hier nicht gerufen werden");
        }
    }

    @Test
    void theOpenPointsAreTheEntriesOfWhatIsMissing() {
        com.aresstack.spaceharvester.application.extraction.DocumentRef ref =
                new com.aresstack.spaceharvester.application.extraction.DocumentRef("eakte", "/erfunden.pdf", "e1");
        WhatIsMissing.Entry year = WhatIsMissing.Entry.open(WhatIsMissing.Kind.INFORMATION_MISSING,
                DeadlineReviewer.ORIGIN_YEAR_MISSING, null, WhatIsMissing.Remedy.INPUT, "ORIGIN_YEAR");
        WhatIsMissing.Entry legal = WhatIsMissing.Entry.open(WhatIsMissing.Kind.LEGAL_SOURCES_EMPTY,
                DeadlineReviewer.KNOWLEDGE_NOT_CONFIGURED, null, WhatIsMissing.Remedy.SETUP, "NOT_CONFIGURED");
        DeadlineReview review = new DeadlineReview(ref, new DeadlineReview.Classification(UserInput.SINGLE_CASE,
                false, ""), new WhatIsMissing(List.of(legal), List.of()), List.of(new DeadlineReview.Matter("kz:1",
                "sachverhalt-1", "Konto 1", java.util.Optional.empty(), List.of(),
                new WhatIsMissing(List.of(year), List.of()), java.util.Optional.empty(), false)), "c", "g");
        assertThat(AnnotationPlan.open(review)).containsExactly(DeadlineReviewer.KNOWLEDGE_NOT_CONFIGURED,
                "Konto 1: " + DeadlineReviewer.ORIGIN_YEAR_MISSING);
    }
}
