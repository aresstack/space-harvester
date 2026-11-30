package com.aresstack.spaceharvester.app.podcast;

import com.aresstack.spaceharvester.application.jobs.JobContext;
import com.aresstack.spaceharvester.application.jobs.JobFailedException;
import com.aresstack.spaceharvester.application.podcast.Podcast;
import com.aresstack.spaceharvester.document.PdfSlidesWriter;
import com.aresstack.spaceharvester.document.PptxExportWriter;

import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Der Podcast als Folien (Angelo 30.11.2026): als PDF oben die Folie, darunter der gesprochene Text, wie beim Umwandeln
 * eines Videos ({@link PdfSlidesWriter}); als PowerPoint die Folie und der Text in den Notizen ({@link PptxExportWriter}).
 * Eine Folie ist das Bild, das auch das Video zeigt ({@link PodcastVideo#frame}), ohne Untertitel; Abschnitte mit
 * demselben Bild hintereinander teilen sich eine Folie, wie das Video an ihnen nicht wechselt.
 *
 * <p>Den Wechsel der beiden Stimmen zeigt der Text als Frage und Antwort, wie eine FAQ (Angelo 30.11.2026: „genauso mit
 * Frage-Antwort auf die Folien packen“): Der Co-Host fragt nach (Rolle in {@code PodcastPlan}), seine Beiträge
 * stehen fett; die Antwort des Gastgebers steht darunter.</p>
 */
public final class PodcastSlides {

    private PodcastSlides() {
    }

    /** Ob der Podcast Text hat, aus dem Folien entstehen; das Audio braucht es dafür nicht. */
    public static boolean exportable(Podcast podcast) {
        return podcast != null && !podcast.parts().isEmpty() && podcast.parts().stream()
                .anyMatch(part -> part.lines().stream().anyMatch(line -> !line.text().isEmpty()));
    }

    /** Schreibt den Podcast als PDF-Folien ({@code pdf}) oder als PowerPoint nach {@code target}. */
    public static void write(Podcast podcast, Path target, boolean pdf, PodcastVideo.Options options,
                             JobContext context) throws Exception {
        Objects.requireNonNull(options, "options");
        if (!exportable(podcast)) {
            throw new JobFailedException("PODCAST_INCOMPLETE", "Der Podcast hat noch keinen Text; bitte warten, bis "
                    + "er geschrieben ist, und dann erneut exportieren.");
        }
        context.phase(PodcastExport.COMPONENT, pdf ? "PDF-Folien schreiben" : "PowerPoint schreiben");
        List<List<Podcast.Part>> groups = groups(podcast.parts());
        context.discovered(groups.size());
        PodcastVideo.Options still = new PodcastVideo.Options(options.width(), options.height(), 1, false);
        List<PptxExportWriter.Slide> slides = new ArrayList<>();
        for (List<Podcast.Part> group : groups) {
            context.checkpoint();
            slides.add(slide(group, still));
            context.processed(1);
            context.written(1);
        }
        PodcastExport.replaceWhenDone(target, context, temporary -> {
            try (OutputStream out = Files.newOutputStream(temporary)) {
                if (pdf) {
                    new PdfSlidesWriter().write(slides, out);
                } else {
                    new PptxExportWriter().write(slides, out);
                }
            }
        });
    }

    /** Die Abschnitte in Sendereihenfolge, je Folie eine Gruppe: ein neues Bild (ohne Bild ein neuer Titel) beginnt eine. */
    static List<List<Podcast.Part>> groups(List<Podcast.Part> parts) {
        List<List<Podcast.Part>> groups = new ArrayList<>();
        List<Podcast.Part> current = null;
        for (Podcast.Part part : parts) {
            Podcast.Part previous = current == null ? null : current.get(current.size() - 1);
            boolean same = previous != null && Objects.equals(previous.picture(), part.picture())
                    && (part.picture() != null || Objects.equals(PodcastVideo.title(previous),
                    PodcastVideo.title(part)));
            if (!same) {
                current = new ArrayList<>();
                groups.add(current);
            }
            current.add(part);
        }
        return groups;
    }

    /** Eine Folie: das Bild des ersten Abschnitts, sein Titel und die Beiträge aller Abschnitte als Frage und Antwort. */
    static PptxExportWriter.Slide slide(List<Podcast.Part> group, PodcastVideo.Options options) throws IOException {
        Podcast.Part first = group.get(0);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(PodcastVideo.frame(first, options), "png", png);
        List<PptxExportWriter.Paragraph> paragraphs = paragraphs(group);
        StringBuilder notes = new StringBuilder();
        for (PptxExportWriter.Paragraph paragraph : paragraphs) {
            if (notes.length() > 0) {
                notes.append("\n\n");
            }
            notes.append(paragraph.text());
        }
        return new PptxExportWriter.Slide(png.toByteArray(), PodcastVideo.title(first), notes.toString(), paragraphs);
    }

    /** Die Beiträge der Abschnitte: Fragen des Co-Hosts hervorgehoben, Antworten des Gastgebers normal. */
    static List<PptxExportWriter.Paragraph> paragraphs(List<Podcast.Part> group) {
        List<PptxExportWriter.Paragraph> paragraphs = new ArrayList<>();
        for (Podcast.Part part : group) {
            for (Podcast.Line line : part.lines()) {
                if (!line.text().isEmpty()) {
                    paragraphs.add(new PptxExportWriter.Paragraph(line.text(), !line.host()));
                }
            }
        }
        return paragraphs;
    }
}
