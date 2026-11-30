package com.aresstack.spaceharvester.app.podcast;

import com.aresstack.spaceharvester.application.jobs.JobCancelledException;
import com.aresstack.spaceharvester.application.jobs.JobContext;
import com.aresstack.spaceharvester.application.jobs.JobFailedException;
import com.aresstack.spaceharvester.application.podcast.Podcast;
import org.jcodec.api.FrameGrab;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;
import org.jcodec.containers.mp4.demuxer.MP4Demuxer;
import org.jcodec.scale.AWTUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * „Als WAV exportieren …“ und „Als Video exportieren …“ (Angelo 27.11.2026): alle Abschnitte hintereinander in einem
 * Format, das Video mit dem Bild jedes Abschnitts zur rechten Zeit. Die Abschnitte sind erfundene Töne.
 */
class PodcastExportTest {

    @TempDir
    Path dir;

    @Test
    void wavHoldsAllPartsInTheFormatOfTheFirst() throws Throwable {
        Podcast podcast = podcast(
                part(0, "Neue Ablage", tone("a.wav", 24000, 2.0), null),
                // Ein Abschnitt aus einem anderen Sprachmodell: andere Abtastrate, wird umgerechnet.
                part(1, "Kurzmeldungen", tone("b.wav", 16000, 1.5), null),
                part(2, "Ausblick", tone("c.wav", 24000, 1.0), null));
        Counting context = new Counting();
        Path target = dir.resolve("out/Podcast Test.wav");

        run(PodcastExport.task(podcast, target, PodcastExport.Format.WAV, null), context);

        AudioFileFormat written = AudioSystem.getAudioFileFormat(target.toFile());
        assertThat(written.getType()).isEqualTo(AudioFileFormat.Type.WAVE);
        AudioFormat format = written.getFormat();
        assertThat(format.getSampleRate()).isEqualTo(24000f);
        assertThat(format.getSampleSizeInBits()).isEqualTo(16);
        assertThat(format.getChannels()).isEqualTo(1);
        assertThat(written.getFrameLength() / 24000.0).isCloseTo(4.5, org.assertj.core.data.Offset.offset(0.01));
        assertThat(context.discovered.get()).isEqualTo(3);
        assertThat(context.processed.get()).isEqualTo(3);
        assertThat(leftovers(dir.resolve("out"))).isEmpty();
    }

    @Test
    void cancelledExportLeavesNoFile() throws Exception {
        Podcast podcast = podcast(part(0, "Eins", tone("a.wav", 24000, 0.5), null),
                part(1, "Zwei", tone("b.wav", 24000, 0.5), null));
        Path target = dir.resolve("Podcast.wav");
        Counting context = new Counting();
        context.cancelAfter = 1;

        assertThatThrownBy(() -> run(PodcastExport.task(podcast, target, PodcastExport.Format.WAV, null), context))
                .isInstanceOf(JobCancelledException.class);

        assertThat(Files.exists(target)).isFalse();
        assertThat(leftovers(dir)).isEmpty();
    }

    @Test
    void cancelAfterTheLastPartStillPublishesNothing() throws Exception {
        Podcast podcast = podcast(part(0, "Eins", tone("a.wav", 24000, 0.5), null));
        Path target = dir.resolve("Podcast.wav");
        Counting context = new Counting();
        // Der Abbruch kommt, nachdem der letzte Abschnitt kopiert ist: das Ziel darf trotzdem nicht entstehen.
        context.cancelWhenProcessed = 1;

        assertThatThrownBy(() -> run(PodcastExport.task(podcast, target, PodcastExport.Format.WAV, null), context))
                .isInstanceOf(JobCancelledException.class);

        assertThat(Files.exists(target)).isFalse();
        assertThat(leftovers(dir)).isEmpty();
    }

    @Test
    void twoExportsToTheSameFileUseTheirOwnTemporaryFile() throws Exception {
        Path target = dir.resolve("Podcast.wav");
        java.util.List<Path> temporaries = new java.util.ArrayList<>();
        PodcastExport.replaceWhenDone(target, new Counting(), first -> {
            temporaries.add(first);
            PodcastExport.replaceWhenDone(target, new Counting(), second -> {
                temporaries.add(second);
                Files.writeString(second, "zwei");
            });
            Files.writeString(first, "eins");
        });
        assertThat(temporaries.get(0)).isNotEqualTo(temporaries.get(1));
        assertThat(Files.readString(target)).isEqualTo("eins");
        assertThat(leftovers(dir)).isEmpty();
    }

    @Test
    void unfinishedPodcastIsNotExported() throws Exception {
        Podcast podcast = podcast(part(0, "Eins", tone("a.wav", 24000, 0.5), null),
                new Podcast.Part(1, -1, "Zwei", null, null));

        assertThat(PodcastExport.exportable(podcast)).isFalse();
        assertThatThrownBy(() -> run(PodcastExport.task(podcast, dir.resolve("x.wav"), PodcastExport.Format.WAV,
                null), new Counting())).isInstanceOf(JobFailedException.class);
        assertThat(Files.exists(dir.resolve("x.wav"))).isFalse();
    }

    @Test
    void videoShowsThePictureOfEachPartWhileItPlays() throws Throwable {
        Podcast podcast = podcast(
                part(0, "Rot", tone("a.wav", 24000, 2.0), picture("rot.png", Color.RED)),
                part(1, "Ohne Bild", tone("b.wav", 16000, 1.5), null),
                part(2, "Blau", tone("c.wav", 24000, 1.0), picture("blau.png", Color.BLUE)));
        Path target = dir.resolve("Podcast.mp4");
        Counting context = new Counting();

        run(PodcastExport.task(podcast, target, PodcastExport.Format.VIDEO, new PodcastVideo.Options(160, 90, 4)),
                context);

        try (SeekableByteChannel channel = NIOUtils.readableChannel(target.toFile())) {
            MP4Demuxer demuxer = MP4Demuxer.createMP4Demuxer(channel);
            assertThat(demuxer.getVideoTracks()).hasSize(1);
            assertThat(demuxer.getAudioTracks()).hasSize(1);
            assertThat(demuxer.getVideoTracks().get(0).getMeta().getTotalFrames()).isEqualTo(18);
            assertThat(demuxer.getAudioTracks().get(0).getMeta().getTotalDuration())
                    .isCloseTo(4.5, org.assertj.core.data.Offset.offset(0.01));
        }
        assertThat(center(target, 1.0)).satisfies(color -> assertThat(isRed(color)).isTrue());
        assertThat(center(target, 2.75)).satisfies(color -> {
            assertThat(isRed(color)).isFalse();
            assertThat(isBlue(color)).isFalse();
        });
        assertThat(center(target, 4.0)).satisfies(color -> assertThat(isBlue(color)).isTrue());
        assertThat(context.processed.get()).isEqualTo(3);
    }

    @Test
    void videoBurnsInTheSubtitlesBelowThePicture() throws Throwable {
        // Angelo 30.11.2026: „mit Untertiteln, wir zeigen hier immer die Untertitel unten an“.
        Podcast.Part spoken = new Podcast.Part(0, 0, "Rot", "Rot", tone("a.wav", 24000, 2.0), picture("rot.png",
                Color.RED), List.of(new Podcast.Line(false, "Was ist neu an der Startseite von Nordlicht?"),
                new Podcast.Line(true, "Die Kacheln sind übersichtlicher.")));
        Path with = dir.resolve("Mit.mp4");
        Path without = dir.resolve("Ohne.mp4");

        run(PodcastExport.task(podcast(spoken), with, PodcastExport.Format.VIDEO,
                new PodcastVideo.Options(320, 180, 4, true)), new Counting());
        run(PodcastExport.task(podcast(spoken), without, PodcastExport.Format.VIDEO,
                new PodcastVideo.Options(320, 180, 4, false)), new Counting());

        BufferedImage subtitled = frame(with, 0.4);
        BufferedImage plain = frame(without, 0.4);
        int band = PodcastVideo.Subtitles.band(new PodcastVideo.Options(320, 180, 4, true));
        assertThat(darkPixels(subtitled, 180 - band, 180)).as("Schrift im Band unten").isGreaterThan(30);
        assertThat(darkPixels(plain, 180 - band, 180)).as("ohne Untertitel kein Text unten").isZero();
        // Das Bild bleibt über dem Band zu sehen, nichts wird verdeckt.
        assertThat(isRed(new Color(subtitled.getRGB(160, (180 - band) / 2)))).isTrue();
        // Mit dem Ton wechselt der Satz: am Ende steht ein anderer als am Anfang.
        assertThat(differs(subtitled, frame(with, 1.9), 180 - band)).isTrue();
    }

    @Test
    void subtitlesFollowTheSentenceThatIsSpoken() {
        PodcastVideo.Subtitles subtitles = new PodcastVideo.Subtitles(new PodcastVideo.Options(1280, 720, 1, true));
        List<Podcast.Line> lines = List.of(new Podcast.Line(false, "Was ist neu?", 0),
                new Podcast.Line(true, "Die Startseite.", 2000));
        assertThat(subtitles.lines(lines, 500, 4000)).containsExactly("Was ist neu?");
        assertThat(subtitles.lines(lines, 3000, 4000)).containsExactly("Die Startseite.");
        assertThat(subtitles.lines(List.of(), 0, 4000)).isEmpty();
    }

    @Test
    void pdfSlidesShowEachPictureWithQuestionAndAnswerBelow() throws Throwable {
        // Angelo 30.11.2026: oben die Folie, unten der Text; die Stimmen als Frage und Antwort wie eine FAQ.
        Podcast.Picture red = picture("rot.png", Color.RED);
        Podcast podcast = podcast(
                new Podcast.Part(0, 0, "Startseite", "Startseite", null, red, List.of(
                        new Podcast.Line(false, "Was ist neu an der Startseite?"),
                        new Podcast.Line(true, "Die Kacheln sind übersichtlicher."))),
                new Podcast.Part(0, 1, "Startseite", "Glossar", null, red, List.of(
                        new Podcast.Line(false, "Und das Glossar?"),
                        new Podcast.Line(true, "Das erreicht man jetzt von jeder Seite."))),
                new Podcast.Part(1, 0, "Suche", "Suche", null, null, List.of(
                        new Podcast.Line(true, "Zum Schluss die Suche."))));
        assertThat(PodcastExport.exportable(podcast, PodcastExport.Format.PDF)).as("Folien brauchen keinen Ton")
                .isTrue();
        assertThat(PodcastExport.exportable(podcast, PodcastExport.Format.VIDEO)).isFalse();
        Path target = dir.resolve("Podcast.pdf");

        run(PodcastExport.task(podcast, target, PodcastExport.Format.PDF, new PodcastVideo.Options(320, 180, 1)),
                new Counting());

        try (org.apache.pdfbox.pdmodel.PDDocument pdf = org.apache.pdfbox.Loader.loadPDF(target.toFile())) {
            // Dasselbe Bild hintereinander ist eine Folie, wie das Video an ihm nicht wechselt.
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            String first = new org.apache.pdfbox.text.PDFTextStripper() {{
                setStartPage(1);
                setEndPage(1);
            }}.getText(pdf);
            assertThat(first).contains("Was ist neu an der Startseite?", "Die Kacheln sind übersichtlicher.",
                    "Und das Glossar?", "Das erreicht man jetzt von jeder Seite.");
            assertThat(first.indexOf("Und das Glossar?")).isGreaterThan(first.indexOf("Die Kacheln"));
        }
        assertThat(leftovers(dir)).isEmpty();
    }

    @Test
    void powerPointPutsQuestionAndAnswerIntoTheNotes() throws Throwable {
        Podcast podcast = podcast(new Podcast.Part(0, 0, "Startseite", "Startseite", null,
                picture("rot.png", Color.RED), List.of(new Podcast.Line(false, "Was ist neu?"),
                new Podcast.Line(true, "Die Startseite."))));
        Path target = dir.resolve("Podcast.pptx");

        run(PodcastExport.task(podcast, target, PodcastExport.Format.PPTX, new PodcastVideo.Options(320, 180, 1)),
                new Counting());

        try (org.apache.poi.xslf.usermodel.XMLSlideShow show = new org.apache.poi.xslf.usermodel.XMLSlideShow(
                Files.newInputStream(target))) {
            assertThat(show.getSlides()).hasSize(1);
            org.apache.poi.xslf.usermodel.XSLFNotes notes = show.getNotesSlide(show.getSlides().get(0));
            List<String> bold = new java.util.ArrayList<>();
            List<String> regular = new java.util.ArrayList<>();
            for (org.apache.poi.xslf.usermodel.XSLFTextShape shape : notes.getPlaceholders()) {
                if (shape.getTextType() != org.apache.poi.sl.usermodel.Placeholder.BODY) {
                    continue;
                }
                for (org.apache.poi.xslf.usermodel.XSLFTextParagraph paragraph : shape.getTextParagraphs()) {
                    for (org.apache.poi.xslf.usermodel.XSLFTextRun run : paragraph.getTextRuns()) {
                        if (!run.getRawText().isBlank()) {
                            (run.isBold() ? bold : regular).add(run.getRawText());
                        }
                    }
                }
            }
            assertThat(bold).containsExactly("Was ist neu?");
            assertThat(regular).containsExactly("Die Startseite.");
        }
    }

    @Test
    void videoSizeIsEvenForTheEncoder() {
        PodcastVideo.Options options = new PodcastVideo.Options(1281, 721, 1);
        assertThat(options.width()).isEqualTo(1280);
        assertThat(options.height()).isEqualTo(720);
    }

    @Test
    void formatComesFromTheParameter() {
        assertThat(PodcastExport.Format.parse("VIDEO")).isEqualTo(PodcastExport.Format.VIDEO);
        assertThat(PodcastExport.Format.parse(null)).isEqualTo(PodcastExport.Format.WAV);
        assertThat(PodcastExport.Format.VIDEO.extension()).isEqualTo("mp4");
        assertThat(PodcastExport.Format.parse("PPTX")).isEqualTo(PodcastExport.Format.PPTX);
        assertThat(PodcastExport.Format.PDF.extension()).isEqualTo("pdf");
    }

    // --- Hilfen -------------------------------------------------------------------------------------------------

    /** Führt den Auftrag aus wie {@code Jobs}, mit seiner eigenen Ausnahme statt der Hülle. */
    private static void run(com.aresstack.spaceharvester.application.jobs.JobTask task, JobContext context)
            throws Throwable {
        try {
            task.start(context).toCompletableFuture().join();
        } catch (java.util.concurrent.CompletionException e) {
            throw e.getCause();
        }
    }

    private static List<Path> leftovers(Path directory) throws Exception {
        try (java.util.stream.Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".part")).toList();
        }
    }

    private static Color center(Path video, double second) throws Exception {
        try (SeekableByteChannel channel = NIOUtils.readableChannel(video.toFile())) {
            FrameGrab grab = FrameGrab.createFrameGrab(channel);
            grab.seekToSecondPrecise(second);
            BufferedImage frame = AWTUtil.toBufferedImage(grab.getNativeFrame());
            return new Color(frame.getRGB(frame.getWidth() / 2, frame.getHeight() / 2));
        }
    }

    private static BufferedImage frame(Path video, double second) throws Exception {
        try (SeekableByteChannel channel = NIOUtils.readableChannel(video.toFile())) {
            FrameGrab grab = FrameGrab.createFrameGrab(channel);
            grab.seekToSecondPrecise(second);
            return AWTUtil.toBufferedImage(grab.getNativeFrame());
        }
    }

    /** Wie viele dunkle Pixel (Schrift) zwischen den Zeilen {@code from} und {@code to} stehen. */
    private static int darkPixels(BufferedImage image, int from, int to) {
        int dark = 0;
        for (int y = Math.max(0, from); y < Math.min(image.getHeight(), to); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                Color color = new Color(image.getRGB(x, y));
                if (color.getRed() + color.getGreen() + color.getBlue() < 200) {
                    dark++;
                }
            }
        }
        return dark;
    }

    /** Ob sich zwei Bilder ab der Zeile {@code from} deutlich unterscheiden. */
    private static boolean differs(BufferedImage a, BufferedImage b, int from) {
        int different = 0;
        for (int y = from; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                Color ca = new Color(a.getRGB(x, y));
                Color cb = new Color(b.getRGB(x, y));
                if (Math.abs(ca.getRed() - cb.getRed()) + Math.abs(ca.getGreen() - cb.getGreen())
                        + Math.abs(ca.getBlue() - cb.getBlue()) > 150) {
                    different++;
                }
            }
        }
        return different > 30;
    }

    private static boolean isRed(Color color) {
        return color.getRed() > 180 && color.getGreen() < 80 && color.getBlue() < 80;
    }

    private static boolean isBlue(Color color) {
        return color.getBlue() > 180 && color.getRed() < 80 && color.getGreen() < 80;
    }

    private static Podcast podcast(Podcast.Part... parts) {
        return new Podcast("test", "Erfundene Folge", List.of(parts), false);
    }

    private static Podcast.Part part(int topic, String title, Path audio, Podcast.Picture picture) {
        return new Podcast.Part(topic, 0, title, title, audio, picture);
    }

    private Podcast.Picture picture(String name, Color color) throws Exception {
        BufferedImage image = new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, 320, 180);
        g.dispose();
        Path file = dir.resolve(name);
        ImageIO.write(image, "png", file.toFile());
        return new Podcast.Picture(file, "image/png", "");
    }

    private Path tone(String name, int rate, double seconds) throws Exception {
        int frames = (int) Math.round(rate * seconds);
        ByteBuffer pcm = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) {
            pcm.putShort((short) (4000 * Math.sin(2 * Math.PI * 440 * i / rate)));
        }
        AudioFormat format = new AudioFormat(rate, 16, 1, true, false);
        Path file = dir.resolve(name);
        try (AudioInputStream in = new AudioInputStream(new ByteArrayInputStream(pcm.array()), format, frames)) {
            AudioSystem.write(in, AudioFileFormat.Type.WAVE, file.toFile());
        }
        return file;
    }

    static final class Counting implements JobContext {
        final AtomicLong discovered = new AtomicLong();
        final AtomicLong processed = new AtomicLong();
        final AtomicInteger checkpoints = new AtomicInteger();
        int cancelAfter = -1;
        long cancelWhenProcessed = -1;

        @Override
        public String jobId() {
            return "podcast-export";
        }

        @Override
        public void checkpoint() {
            if (cancelAfter >= 0 && checkpoints.incrementAndGet() > cancelAfter
                    || cancelWhenProcessed >= 0 && processed.get() >= cancelWhenProcessed) {
                throw new JobCancelledException(jobId());
            }
        }

        @Override
        public boolean cancelRequested() {
            return false;
        }

        @Override
        public void discovered(long pages) {
            discovered.addAndGet(pages);
        }

        @Override
        public void processed(long pages) {
            processed.addAndGet(pages);
        }

        @Override
        public void written(long pages) {
        }

        @Override
        public void failed(long pages) {
        }
    }
}
