package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.ai.ModelRetry;
import com.aresstack.spaceharvester.application.assets.DocumentText;
import com.aresstack.spaceharvester.application.extraction.DocumentContent;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.jobs.InMemoryJobStore;
import com.aresstack.spaceharvester.application.jobs.JobLimits;
import com.aresstack.spaceharvester.application.jobs.JobState;
import com.aresstack.spaceharvester.application.jobs.JobType;
import com.aresstack.spaceharvester.application.jobs.Jobs;
import com.aresstack.spaceharvester.application.passages.OpenNlpSentenceSegmenter;
import com.aresstack.spaceharvester.application.passages.SentenceSegmenter;
import com.aresstack.spaceharvester.application.stepmodel.StepModel;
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
        Path folder = exports.folderFor(root, "Mappe: Kasse");

        AnnotatedExports.Run started = exports.start("eakte", "Mappe: Kasse", folder, false, visitor -> {
            deliver(visitor, "Vermerk Nordkai.pdf", pdf(DECREE));
            deliver(visitor, "Post/Rundschreiben.eml/Einladung.pdf", pdf(LETTER));
            deliver(visitor, "Post/Scan.pdf", pdf(List.of()));
            visitor.failed("Post/Defekt.eml", "E-Mail nicht lesbar");
        });

        AnnotatedExports.Run run = exports.runs().get(0);
        assertThat(run.id()).isEqualTo(started.id());
        assertThat(run.state()).isEqualTo(AnnotatedExports.State.DONE);
        assertThat(run.folder().getFileName().toString()).isEqualTo("2026-12-03 11.00.00 Mappe_ Kasse");
        assertThat(run.entries()).extracting(AnnotatedExports.Entry::outcome).containsExactly(
                AnnotatedExports.Outcome.ANNOTATED, AnnotatedExports.Outcome.NOTHING_FOUND,
                AnnotatedExports.Outcome.NO_TEXT, AnnotatedExports.Outcome.FAILED);
        AnnotatedExports.Entry annotated = run.entries().get(0);
        assertThat(annotated.file()).isEqualTo(folder.resolve("Vermerk Nordkai (annotiert).pdf")).exists();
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
                    .contains("Schlagwort: durchlaufende Gelder", "Schlagwort: durchlaufende Gelder – hier verneint");
            assertThat(document.getNumberOfPages()).as("Original und Analyseseite").isEqualTo(2);
        }
        assertThat(run.overview()).isPresent();
        assertThat(text(run.overview().get())).contains("Annotierter Export: Mappe: Kasse")
                .contains("Vermerk Nordkai.pdf").contains("nichts gefunden").contains("ohne Text")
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
        Path folder = exports.folderFor(root, "Einladung.pdf");

        exports.start("eakte", "Einladung.pdf", folder, true,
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
        assertThat(texts.extractions.get()).isEqualTo(1);

        exports.start("eakte", "Vermerk Nordkai.pdf", exports.folderFor(root, "Vermerk"), true,
                visitor -> deliver(visitor, "Vermerk Nordkai.pdf", decree));

        assertThat(texts.extractions.get()).as("das vorhandene Ergebnis genügt").isEqualTo(1);
        assertThat(exports.runs().get(0).entries()).singleElement()
                .satisfies(entry -> assertThat(entry.facts()).isPositive());
    }

    @Test
    void aFailingStoreEndsTheRunWithItsReasonAndKeepsWhatIsDone() {
        exports.start("eakte", "Mappe", exports.folderFor(root, "Mappe"), false, visitor -> {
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
    void earlierRunsComeBackFromTheirFolders() {
        Path folder = exports.folderFor(root, "Mappe Kasse");
        exports.start("eakte", "Mappe Kasse", folder, false, visitor -> {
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
}
