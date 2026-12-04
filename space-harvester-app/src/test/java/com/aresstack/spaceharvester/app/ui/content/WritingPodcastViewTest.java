package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.application.jobs.JobListener;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.observe.Subscription;
import com.aresstack.spaceharvester.application.podcast.PagePodcasts;
import com.aresstack.spaceharvester.application.podcast.Podcast;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Die Podcast-Ansicht eines Schriftstücks (ADR 0053 §3) mit Ersatz-Quelle: der Text in den Teilen, die der Podcast
 * erzählt, und der Knopf auf dem Podcast des gezeigten Schriftstücks.
 */
class WritingPodcastViewTest {

    /** Eine Quelle ohne Laufzeit: merkt sich, wofür die Ansicht fragt. */
    private static final class FakeSource implements PodcastControl.Source<PagePodcasts.Book> {
        final List<String> asked = new ArrayList<>();

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public String key(PagePodcasts.Book book) {
            return book.area() + ":" + book.id();
        }

        @Override
        public Optional<Podcast> podcast(PagePodcasts.Book book) {
            asked.add(key(book));
            return Optional.empty();
        }

        @Override
        public JobStatus start(PagePodcasts.Book book) {
            throw new IllegalStateException("nicht in diesem Test");
        }

        @Override
        public Subscription subscribe(String key, Runnable listener) {
            return Subscription.NONE;
        }

        @Override
        public Subscription subscribeJobs(JobListener listener) {
            return Subscription.NONE;
        }
    }

    @Test
    void aDocumentIsShownInTheToldPartsAndTheButtonStandsOnItsPodcast() throws Exception {
        String markdown = "# Flyer\n\nAm Samstag.\n\n## Programm\n\nGrillen.\n\n## Anfahrt\n\nBus 7.";
        PagePodcasts.Book flyer = PagePodcasts.Book.document("garten", "D1", "Flyer", markdown);
        int programm = markdown.indexOf("## Programm");
        int anfahrt = markdown.indexOf("## Anfahrt");
        FakeSource source = new FakeSource();
        WritingPodcastView[] view = new WritingPodcastView[1];
        SwingUtilities.invokeAndWait(() -> {
            view[0] = new WritingPodcastView(() -> source, book -> List.of(new PagePodcasts.Span(0, programm),
                    new PagePodcasts.Span(programm, anfahrt), new PagePodcasts.Span(anfahrt, markdown.length())),
                    new SourceUpdatesViewTest.SyncRunner());
            view[0].show(flyer);
        });
        assertThat(view[0].shown()).isEqualTo(flyer);
        List<String> names = new ArrayList<>();
        for (java.awt.Component part : view[0].body().getComponents()) {
            if (part instanceof WritingPodcastView.WidthFitted fitted) {
                names.add(fitted.view().getName());
            }
        }
        assertThat(names).containsExactly("writing.part.1", "writing.part.2", "writing.part.3");
        assertThat(view[0].podcast().shown()).isEqualTo(flyer);
        assertThat(view[0].podcast().orb().isEnabled()).as("Play-Knopf bereit").isTrue();
        assertThat(source.asked).contains("artifact:garten/D1");

        // Leer: kein Schriftstück, kein Podcast.
        SwingUtilities.invokeAndWait(() -> view[0].show(null));
        assertThat(view[0].podcast().shown()).isNull();
        assertThat(view[0].body().getComponentCount()).isZero();
    }

    @Test
    void anEmptyDocumentSaysSo() throws Exception {
        WritingPodcastView[] view = new WritingPodcastView[1];
        SwingUtilities.invokeAndWait(() -> {
            view[0] = new WritingPodcastView(FakeSource::new, book -> List.of(), new SourceUpdatesViewTest.SyncRunner());
            view[0].show(PagePodcasts.Book.document("garten", "D2", "Leer", " "));
        });
        assertThat(view[0].body().getComponentCount()).isEqualTo(1);
    }
}
