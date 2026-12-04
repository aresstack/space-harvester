package com.aresstack.spaceharvester.application.recognition;

import com.aresstack.spaceharvester.application.extraction.DocumentContent;
import com.aresstack.spaceharvester.document.PdfTextLayer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Texterkennung für PDFs ohne Textebene (gescannte Briefe, als Bild verschickte Anhänge). Angelo 03.12.2026: Die
 * Erkennung sitzt im Textbereich; alle anderen (Extraktion, annotierter Export, Anhänge im Chat) holen ihren Text von
 * dort und erkennen nie selbst.
 *
 * <p>Ablauf je Dokument: Seiten ohne Text finden (PDFBox), jede als PNG rendern, vom Modell der Zeile
 * „Texterkennung“ lesen lassen ({@link PageReader}), die Antwort als Blöcke lesen ({@link DocTags}) und in eine Kopie
 * des PDFs als unsichtbare Textebene schreiben ({@link PdfTextLayer}). Seiten mit Text bleiben unberührt. Das Original
 * ändert sich nie; die Kopie liegt je SHA-256 des Originals im Verzeichnis dieser Ablage, so dass derselbe Stand immer
 * denselben Text liefert und Fundstellen (Extraktion, Export) zusammenpassen.</p>
 *
 * <p>Nur auf Klick des Benutzers und nur für Dokumente mit KI-Freigabe (ADR 0028); das prüft der Aufrufer. Verschlüsselte
 * PDFs werden nicht erkannt. Bei signierten trägt die Kopie die Signatur des Originals nicht mehr ({@link
 * Result#signed()}).</p>
 */
public final class TextRecognition {

    /** Version des Verfahrens; steht in den Angaben jeder Kopie. */
    public static final String VERSION = "1";
    /**
     * Auflösung der gerenderten Seiten: 144 dpi, wie die Seitenbilder von Docling ({@code images_scale = 2.0} auf
     * 72 dpi), für die Granite-Docling trainiert ist.
     */
    public static final float RENDER_DPI = 144f;
    /** Endung der Kopien in der Ablage. */
    static final String PDF = ".pdf";
    /** Endung der Angaben zu einer Kopie (Modell, Zeitpunkt, erkannte Seiten). */
    static final String INFO = ".properties";

    private final Path directory;
    private final Supplier<PageReader> reader;
    private final Clock clock;

    /**
     * @param directory Verzeichnis der erkannten Kopien
     * @param reader    das Modell der Zeile „Texterkennung“; liefert {@code null}, solange keines eingestellt ist
     */
    public TextRecognition(Path directory, Supplier<PageReader> reader, Clock clock) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.reader = Objects.requireNonNull(reader, "reader");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Liest eine gerenderte Seite und liefert die Antwort des Modells (DocTags oder reinen Text). */
    public interface PageReader {

        /** Kennung des Modells, für die Angaben der Kopie. */
        String model();

        /**
         * @param png       die Seite als PNG
         * @param cancelled bricht Wiederholungen ab
         * @return die Antwort, vollständig (nie gekürzt; am Tokenlimit abgeschnitten ist ein Fehler)
         */
        String read(byte[] png, BooleanSupplier cancelled);
    }

    /** Fortschritt einer Erkennung. */
    @FunctionalInterface
    public interface Progress {

        /**
         * @param done  erkannte Seiten
         * @param total zu erkennende Seiten
         * @param page  Seitennummer (ab 1), die als Nächstes gelesen wird; 0 am Ende
         */
        void pages(int done, int total, int page);

        Progress NONE = (done, total, page) -> { };
    }

    /**
     * Ergebnis einer Erkennung.
     *
     * @param pdf        die Kopie mit Textebene
     * @param recognized Seitennummern (ab 1), die erkannt wurden
     * @param model      Modell der Erkennung
     * @param signed     ob das Original signiert war (die Kopie trägt die Signatur nicht)
     */
    public record Result(byte[] pdf, List<Integer> recognized, String model, boolean signed) {

        public Result {
            Objects.requireNonNull(pdf, "pdf");
            recognized = List.copyOf(recognized);
            model = model == null ? "" : model;
        }
    }

    /** Warum eine Erkennung nicht möglich ist; die Meldung ist für den Benutzer. */
    public static final class RecognitionException extends Exception {

        public RecognitionException(String message) {
            super(message);
        }

        public RecognitionException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Befehl der DocTags-Modelle (Granite-Docling, SmolDocling), wie auf ihren Modellkarten. */
    public static final String DOCTAGS_PROMPT = "Convert this page to docling.";
    /** Befehl an jedes andere Modell mit Bildeingabe: wörtlich abschreiben, nichts erklären. */
    public static final String PLAIN_PROMPT = "Gib den gesamten Text dieser Seite wörtlich wieder, Zeile für Zeile, "
            + "in der Lesereihenfolge. Nur den Text, keine Erklärung, keine Auszeichnung. Ohne Text: leere Antwort.";

    /**
     * Befehl der MinerU-Modelle für Text (mineru-vl-utils, {@code DEFAULT_PROMPTS["[default]"]}); deren Client schickt
     * ihn auch für eine ganze Seite als einen Block ({@code content_extract}).
     */
    public static final String MINERU_PROMPT = "\nText Recognition:";

    /**
     * Der Befehl für {@code model}: DocTags-Modelle (Granite-Docling) und MinerU verstehen nur ihren festen Befehl,
     * DocTags-Modelle liefern dazu Positionen; jedes andere Modell schreibt den Text ab (dann ohne Positionen, {@link
     * DocTags}).
     */
    public static String prompt(String model) {
        String name = model == null ? "" : model.toLowerCase(Locale.ROOT);
        if (name.contains("docling")) {
            return DOCTAGS_PROMPT;
        }
        return name.contains("mineru") ? MINERU_PROMPT : PLAIN_PROMPT;
    }

    /**
     * Pixel je Bild-Token, höchstens: Qwen2-VL (Grundlage von MinerU) fasst 28 × 28 Pixel zu einem Token zusammen,
     * Granite-Docling (Idefics3) 64 Token je Kachel von 512 × 512 Pixeln, also weniger. Mit diesem Wert ist die
     * Schätzung des Seitenbilds für beide eher zu hoch als zu niedrig.
     */
    static final int PIXELS_PER_IMAGE_TOKEN_EDGE = 28;
    /** Token für Befehl, Rollen und Steuerzeichen der Vorlage neben dem Bild. */
    static final int PROMPT_RESERVE_TOKENS = 256;

    /**
     * Das Ausgabelimit einer Seite: das eingestellte, höchstens so viel, wie nach dem Seitenbild im Kontext des Modells
     * bleibt. Sonst lehnt ein Dienst die Anfrage ab (granite-docling-258M: 8192 Token Kontext, eingestellt waren 8192
     * Token Antwort). Ohne bekannte Kontextlänge ({@code context <= 0}) das eingestellte.
     */
    public static int outputLimit(int configured, int context, byte[] png) {
        if (context <= 0) {
            return configured;
        }
        int[] size = pngSize(png);
        long imageTokens = (long) ceil(size[0], PIXELS_PER_IMAGE_TOKEN_EDGE)
                * ceil(size[1], PIXELS_PER_IMAGE_TOKEN_EDGE);
        long room = context - imageTokens - PROMPT_RESERVE_TOKENS;
        return room > 0 ? (int) Math.min(configured, room) : configured;
    }

    private static int ceil(int value, int step) {
        return (value + step - 1) / step;
    }

    /** Breite und Höhe aus dem Kopf eines PNG (IHDR); 0/0, wenn es keines ist. */
    static int[] pngSize(byte[] png) {
        if (png == null || png.length < 24 || png[12] != 'I' || png[13] != 'H' || png[14] != 'D' || png[15] != 'R') {
            return new int[] {0, 0};
        }
        return new int[] {java.nio.ByteBuffer.wrap(png, 16, 4).getInt(), java.nio.ByteBuffer.wrap(png, 20, 4).getInt()};
    }

    /** Ob ein Modell für die Texterkennung eingestellt ist. */
    public boolean available() {
        return reader.get() != null;
    }

    /** Ob die Bytes ein PDF sind (nach Medientyp, Name oder Kennung am Anfang). */
    public static boolean isPdf(String name, String mediaType, byte[] bytes) {
        if (mediaType != null && mediaType.toLowerCase(Locale.ROOT).startsWith("application/pdf")) {
            return true;
        }
        if (name != null && name.toLowerCase(Locale.ROOT).endsWith(PDF)) {
            return true;
        }
        return bytes != null && bytes.length >= 5 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D'
                && bytes[3] == 'F' && bytes[4] == '-';
    }

    /**
     * Die Seiten (ab 1) ohne Textebene: Seiten, deren Text ohne Leerraum leer ist. Seiten mit etwas Text bleiben, weil
     * eine zweite Textebene den Text doppelt lieferte.
     *
     * @throws RecognitionException wenn das PDF nicht lesbar oder verschlüsselt ist
     */
    public static List<Integer> pagesWithoutText(byte[] pdf) throws RecognitionException {
        try (PDDocument document = load(pdf)) {
            return pagesWithoutText(document);
        } catch (IOException e) {
            throw new RecognitionException("PDF nicht lesbar (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    private static List<Integer> pagesWithoutText(PDDocument document) throws IOException {
        List<Integer> pages = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper();
        for (int page = 1; page <= document.getNumberOfPages(); page++) {
            stripper.setStartPage(page);
            stripper.setEndPage(page);
            if (stripper.getText(document).isBlank()) {
                pages.add(page);
            }
        }
        return pages;
    }

    /** Die erkannte Kopie zu diesen Original-Bytes, falls es eine gibt. */
    public Optional<byte[]> recognized(byte[] original) {
        if (original == null || original.length == 0) {
            return Optional.empty();
        }
        Path copy = directory.resolve(sha256(original) + PDF);
        if (!Files.isRegularFile(copy)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readAllBytes(copy));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** Die Angaben zur erkannten Kopie dieser Original-Bytes (Modell, Zeitpunkt, Seiten), falls es eine gibt. */
    public Optional<Properties> info(byte[] original) {
        if (original == null || original.length == 0) {
            return Optional.empty();
        }
        Path file = directory.resolve(sha256(original) + INFO);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        Properties info = new Properties();
        try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            info.load(in);
            return Optional.of(info);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * Der Port für alle, die Dokumente lesen (Extraktion, Export): Gibt es zu einem PDF eine erkannte Kopie, kommen
     * deren Bytes mit dem Kennzeichen {@link DocumentContent.Content#recognized()}; sonst bleibt der Inhalt, wie er ist.
     */
    public DocumentContent.Content apply(DocumentContent.Content content) {
        if (content == null || content.recognized()
                || !isPdf(content.title(), content.mediaType(), content.bytes())) {
            return content;
        }
        return recognized(content.bytes())
                .map(copy -> new DocumentContent.Content(content.title(), content.mediaType(), copy, true))
                .orElse(content);
    }

    /**
     * Erkennt die Seiten ohne Text und legt die Kopie ab. Blockiert; läuft im Hintergrund des Aufrufers.
     *
     * @throws RecognitionException ohne Modell, bei unlesbarem oder verschlüsseltem PDF, ohne Seiten ohne Text oder
     *                              wenn das Modell scheitert
     * @throws CancellationException wenn {@code cancelled} gesetzt wurde; geprüft vor und nach jeder Seite, abgelegt
     *                               wird dann nichts
     */
    public Result recognize(byte[] original, Progress progress, BooleanSupplier cancelled)
            throws RecognitionException {
        Objects.requireNonNull(original, "original");
        Progress report = progress == null ? Progress.NONE : progress;
        BooleanSupplier stop = cancelled == null ? () -> false : cancelled;
        PageReader model = reader.get();
        if (model == null) {
            throw new RecognitionException("Kein Modell für die Texterkennung eingestellt (Einstellungen › "
                    + "KI-Dienst › Modelle, Zeile „Texterkennung“).");
        }
        try (PDDocument document = load(original)) {
            List<Integer> pages = pagesWithoutText(document);
            if (pages.isEmpty()) {
                throw new RecognitionException("Alle Seiten haben schon eine Textebene; nichts zu erkennen.");
            }
            boolean signed = !document.getSignatureDictionaries().isEmpty();
            PDFRenderer renderer = new PDFRenderer(document);
            for (int i = 0; i < pages.size(); i++) {
                if (stop.getAsBoolean()) {
                    throw new CancellationException("Texterkennung abgebrochen");
                }
                int page = pages.get(i);
                report.pages(i, pages.size(), page);
                byte[] png = png(renderer.renderImageWithDPI(page - 1, RENDER_DPI, ImageType.RGB));
                String answer;
                try {
                    answer = model.read(png, stop);
                } catch (CancellationException e) {
                    throw e;
                } catch (RuntimeException e) {
                    throw new RecognitionException("Seite " + page + ": Das Modell „" + model.model()
                            + "“ lieferte keinen Text (" + reason(e) + ").", e);
                }
                if (stop.getAsBoolean()) {
                    // Abbruch während der letzten Anfrage: nichts ablegen, auch wenn die Antwort noch kam.
                    throw new CancellationException("Texterkennung abgebrochen");
                }
                PdfTextLayer.write(document, page - 1, DocTags.parse(answer));
            }
            report.pages(pages.size(), pages.size(), 0);
            ByteArrayOutputStream out = new ByteArrayOutputStream(original.length);
            document.save(out);
            Result result = new Result(out.toByteArray(), pages, model.model(), signed);
            store(original, result);
            return result;
        } catch (IOException e) {
            throw new RecognitionException("PDF nicht lesbar oder nicht schreibbar (" + e.getClass().getSimpleName()
                    + ")", e);
        }
    }

    /** Löscht die erkannte Kopie dieser Original-Bytes („neu erkennen“). */
    public void forget(byte[] original) {
        String key = sha256(original);
        try {
            Files.deleteIfExists(directory.resolve(key + PDF));
            Files.deleteIfExists(directory.resolve(key + INFO));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void store(byte[] original, Result result) throws IOException {
        Files.createDirectories(directory);
        String key = sha256(original);
        write(directory.resolve(key + PDF), result.pdf());
        Properties info = new Properties();
        info.setProperty("model", result.model());
        info.setProperty("version", VERSION);
        info.setProperty("created", clock.instant().toString());
        info.setProperty("pages", String.join(",", result.recognized().stream().map(String::valueOf).toList()));
        info.setProperty("signed", String.valueOf(result.signed()));
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        try (var writer = new java.io.OutputStreamWriter(text, StandardCharsets.UTF_8)) {
            info.store(writer, null);
        }
        write(directory.resolve(key + INFO), text.toByteArray());
    }

    private static void write(Path target, byte[] bytes) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), "erkennung", ".tmp");
        try {
            Files.write(temp, bytes);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static PDDocument load(byte[] pdf) throws IOException, RecognitionException {
        PDDocument document = Loader.loadPDF(pdf);
        if (document.isEncrypted()) {
            document.close();
            throw new RecognitionException("Das PDF ist verschlüsselt; es wird nicht erkannt.");
        }
        return document;
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) {
            throw new IOException("Kein PNG-Schreiber");
        }
        return out.toByteArray();
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String reason(RuntimeException e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
