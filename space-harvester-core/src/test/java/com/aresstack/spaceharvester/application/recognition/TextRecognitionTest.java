package com.aresstack.spaceharvester.application.recognition;

import com.aresstack.spaceharvester.application.extraction.DocumentContent;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TextRecognitionTest {

    /** Erfundener Inhalt; echte Akten gehören nie ins Repository. */
    private static final String ANSWER = "<doctag><text><loc_50><loc_50><loc_450><loc_80>Bescheid über die "
            + "Verlängerung</text><text><loc_50><loc_100><loc_450><loc_130>Aktenzeichen 4711-B</text></doctag>";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path directory;

    private final AtomicInteger reads = new AtomicInteger();
    private final List<byte[]> images = new ArrayList<>();

    private final TextRecognition.PageReader granite = new TextRecognition.PageReader() {
        @Override
        public String model() {
            return "ibm-granite/granite-docling-258M";
        }

        @Override
        public String read(byte[] png, BooleanSupplier cancelled) {
            reads.incrementAndGet();
            images.add(png);
            return ANSWER;
        }
    };

    @Test
    void onlyThePageWithoutTextIsRecognizedAndTheCopyIsKept() throws Exception {
        byte[] original = scanAndLetter();
        TextRecognition recognition = new TextRecognition(directory, () -> granite, CLOCK);
        List<int[]> progress = new ArrayList<>();

        assertThat(TextRecognition.pagesWithoutText(original)).containsExactly(1);
        TextRecognition.Result result = recognition.recognize(original,
                (done, total, page) -> progress.add(new int[] {done, total, page}), () -> false);

        assertThat(result.recognized()).containsExactly(1);
        assertThat(result.model()).isEqualTo("ibm-granite/granite-docling-258M");
        assertThat(result.signed()).isFalse();
        assertThat(reads).hasValue(1);
        assertThat(images.get(0)).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
        assertThat(progress).extracting(step -> step[2]).containsExactly(1, 0);
        try (PDDocument copy = Loader.loadPDF(result.pdf())) {
            assertThat(text(copy, 1)).contains("Bescheid über die Verlängerung").contains("Aktenzeichen 4711-B");
            assertThat(text(copy, 2)).contains("Schreiben mit Text").doesNotContain("Aktenzeichen");
        }
        assertThat(TextRecognition.pagesWithoutText(result.pdf())).isEmpty();
        assertThat(recognition.recognized(original)).hasValueSatisfying(copy -> assertThat(copy).isEqualTo(result.pdf()));
        assertThat(recognition.info(original)).hasValueSatisfying(info -> {
            assertThat(info.getProperty("model")).isEqualTo("ibm-granite/granite-docling-258M");
            assertThat(info.getProperty("pages")).isEqualTo("1");
            assertThat(info.getProperty("created")).isEqualTo("2026-12-03T12:00:00Z");
        });
    }

    @Test
    void readersGetTheRecognizedCopyMarked() throws Exception {
        byte[] original = scanAndLetter();
        TextRecognition recognition = new TextRecognition(directory, () -> granite, CLOCK);
        DocumentContent.Content read = new DocumentContent.Content("anhang.pdf", "application/pdf", original);

        assertThat(recognition.apply(read)).isSameAs(read);

        recognition.recognize(original, null, null);
        DocumentContent.Content recognized = recognition.apply(read);

        assertThat(recognized.recognized()).isTrue();
        assertThat(recognized.bytes()).isEqualTo(recognition.recognized(original).orElseThrow());
        DocumentContent.Content text = new DocumentContent.Content("notiz.txt", "text/plain", new byte[] {'a'});
        assertThat(recognition.apply(text)).isSameAs(text);

        recognition.forget(original);
        assertThat(recognition.apply(read)).isSameAs(read);
    }

    @Test
    void withoutModelNothingIsRecognized() throws Exception {
        TextRecognition recognition = new TextRecognition(directory, () -> null, CLOCK);

        assertThat(recognition.available()).isFalse();
        assertThatThrownBy(() -> recognition.recognize(scanAndLetter(), null, null))
                .isInstanceOf(TextRecognition.RecognitionException.class).hasMessageContaining("Texterkennung");
    }

    @Test
    void aDocumentWithTextOnEveryPageIsLeftAlone() throws Exception {
        TextRecognition recognition = new TextRecognition(directory, () -> granite, CLOCK);

        assertThatThrownBy(() -> recognition.recognize(letterOnly(), null, null))
                .isInstanceOf(TextRecognition.RecognitionException.class).hasMessageContaining("Textebene");
        assertThat(reads).hasValue(0);
    }

    @Test
    void anEncryptedPdfIsNotRecognized() throws Exception {
        byte[] encrypted;
        try (PDDocument document = Loader.loadPDF(scanAndLetter())) {
            StandardProtectionPolicy policy = new StandardProtectionPolicy("eigner", "leser", new AccessPermission());
            document.protect(policy);
            encrypted = save(document);
        }
        TextRecognition recognition = new TextRecognition(directory, () -> granite, CLOCK);

        assertThatThrownBy(() -> recognition.recognize(encrypted, null, null))
                .isInstanceOf(TextRecognition.RecognitionException.class);
        assertThat(reads).hasValue(0);
    }

    @Test
    void aCancelledRecognitionStoresNothing() throws Exception {
        byte[] original = scanAndLetter();
        TextRecognition recognition = new TextRecognition(directory, () -> granite, CLOCK);

        assertThatThrownBy(() -> recognition.recognize(original, null, () -> true))
                .isInstanceOf(CancellationException.class);
        assertThat(recognition.recognized(original)).isEmpty();
    }

    @Test
    void cancellingDuringTheLastPageStoresNothing() throws Exception {
        byte[] original = scanAndLetter();
        AtomicBoolean cancelled = new AtomicBoolean();
        TextRecognition.PageReader slow = new TextRecognition.PageReader() {
            @Override
            public String model() {
                return "ibm-granite/granite-docling-258M";
            }

            @Override
            public String read(byte[] png, BooleanSupplier stop) {
                cancelled.set(true); // Esc, während die Anfrage läuft; die Antwort kommt trotzdem
                return ANSWER;
            }
        };
        TextRecognition recognition = new TextRecognition(directory, () -> slow, CLOCK);

        assertThatThrownBy(() -> recognition.recognize(original, null, cancelled::get))
                .isInstanceOf(CancellationException.class);
        assertThat(recognition.recognized(original)).isEmpty();
    }

    @Test
    void aFailingModelNamesThePage() throws Exception {
        TextRecognition.PageReader broken = new TextRecognition.PageReader() {
            @Override
            public String model() {
                return "kaputt";
            }

            @Override
            public String read(byte[] png, BooleanSupplier cancelled) {
                throw new IllegalStateException("Antwort am Tokenlimit abgeschnitten");
            }
        };
        TextRecognition recognition = new TextRecognition(directory, () -> broken, CLOCK);

        assertThatThrownBy(() -> recognition.recognize(scanAndLetter(), null, null))
                .isInstanceOf(TextRecognition.RecognitionException.class)
                .hasMessageContaining("Seite 1").hasMessageContaining("Tokenlimit");
    }

    @Test
    void docTagsModelsGetTheirOwnPrompt() {
        assertThat(TextRecognition.prompt("ibm-granite/granite-docling-258M")).isEqualTo(TextRecognition.DOCTAGS_PROMPT);
        assertThat(TextRecognition.prompt("mistralai/Mistral-Small-3.2-24B-Instruct-2506"))
                .isEqualTo(TextRecognition.PLAIN_PROMPT);
        assertThat(TextRecognition.isPdf("brief.PDF", null, null)).isTrue();
        assertThat(TextRecognition.isPdf("x", "application/pdf", null)).isTrue();
        assertThat(TextRecognition.isPdf("x", null, "%PDF-1.7".getBytes())).isTrue();
        assertThat(TextRecognition.isPdf("x.txt", "text/plain", "Hallo".getBytes())).isFalse();
    }

    @Test
    void theOutputLimitLeavesRoomForThePageImage() throws IOException {
        // A4 bei 144 dpi wie gerendert: 1191 × 1684 Pixel.
        BufferedImage page = new BufferedImage(1191, 1684, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(page, "png", png);

        int limit = TextRecognition.outputLimit(8192, 8192, png.toByteArray());

        // granite-docling: 8192 Token Kontext; 8192 Token Antwort plus Bild lehnt der Dienst ab.
        assertThat(limit).isEqualTo(8192 - 43 * 61 - TextRecognition.PROMPT_RESERVE_TOKENS);
        assertThat(TextRecognition.outputLimit(8192, 0, png.toByteArray())).as("Kontext unbekannt").isEqualTo(8192);
        assertThat(TextRecognition.outputLimit(4096, 131072, png.toByteArray())).as("genug Platz").isEqualTo(4096);
        assertThat(TextRecognition.prompt("opendatalab/MinerU2.5-Pro-2604-1.2B")).isEqualTo("\nText Recognition:");
    }

    /** Seite 1 nur Bild (wie ein Scan), Seite 2 mit Text. */
    private static byte[] scanAndLetter() throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage scan = new PDPage(PDRectangle.A4);
            document.addPage(scan);
            BufferedImage image = new BufferedImage(200, 280, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 200, 280);
            g.setColor(Color.BLACK);
            g.fillRect(20, 20, 160, 8);
            g.dispose();
            PDImageXObject picture = LosslessFactory.createFromImage(document, image);
            try (PDPageContentStream stream = new PDPageContentStream(document, scan)) {
                stream.drawImage(picture, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }
            addLetter(document);
            return save(document);
        }
    }

    private static byte[] letterOnly() throws IOException {
        try (PDDocument document = new PDDocument()) {
            addLetter(document);
            return save(document);
        }
    }

    private static void addLetter(PDDocument document) throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
            stream.beginText();
            stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            stream.newLineAtOffset(72, 700);
            stream.showText("Schreiben mit Text");
            stream.endText();
        }
    }

    private static byte[] save(PDDocument document) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.save(out);
        return out.toByteArray();
    }

    private static String text(PDDocument document, int page) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        return stripper.getText(document);
    }
}
