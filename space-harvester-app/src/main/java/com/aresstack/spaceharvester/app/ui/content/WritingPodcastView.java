package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.controls.ScrollColumn;
import com.aresstack.spaceharvester.app.ui.markdown.CachingMermaidImageRenderer;
import com.aresstack.spaceharvester.app.ui.markdown.DesktopLinkOpener;
import com.aresstack.spaceharvester.app.ui.markdown.MarkdownMessageView;
import com.aresstack.spaceharvester.app.ui.markdown.MarkdownTheme;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.podcast.PagePodcasts;
import com.aresstack.spaceharvester.application.podcast.Podcast;
import com.aresstack.spaceharvester.application.observe.Subscription;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Die Podcast-Ansicht eines Schriftstücks (ADR 0053 §3): der Text in den Teilen, die der Podcast erzählt, das laufende
 * Thema gelb und nie Erzähltes grau, mit dem einen Play-Knopf. Bereich (Buch eines Ordners) und Artefakt-Reiter
 * (Dokument) nutzen dieselbe Podcast-Quelle ({@link #source}) und dieselbe Darstellung in Teilen ({@link #renderParts}).
 */
final class WritingPodcastView extends JPanel {

    /** Die Texte am Knopf für ein Dokument; ohne Chat-Modell oder Sprachausgabe bleibt der Knopf weg. */
    static final PodcastControl.Labels DOCUMENT = new PodcastControl.Labels(
            "Dieses Dokument als Podcast erklären lassen", "Podcast: erst ein Dokument öffnen", "document", true);
    static final String EMPTY = "Dieses Dokument hat noch keinen Text.";

    private final Function<PagePodcasts.Book, List<PagePodcasts.Span>> parts;
    private final JPanel body = new JPanel();
    private final ScrollColumn column = new ScrollColumn(new BorderLayout());
    private final JScrollPane scroll;
    private final SummaryReport report;
    private final PodcastControl<PagePodcasts.Book> podcast;
    private PagePodcasts.Book shown;

    /**
     * @param source die Podcast-Quelle der Schriftstücke ({@link #source}); {@code null} ohne Laufzeit
     * @param parts  die Teile, wie der Podcast sie erzählt ({@link Workspace#bookPodcastParts})
     */
    WritingPodcastView(Supplier<PodcastControl.Source<PagePodcasts.Book>> source,
                       Function<PagePodcasts.Book, List<PagePodcasts.Span>> parts, SourceUpdatesView.Runner runner) {
        super(new BorderLayout());
        this.parts = Objects.requireNonNull(parts, "parts");
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(6, 2, 2, 2));
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(12, 24, 24, 24));
        column.setOpaque(false);
        column.add(body, BorderLayout.NORTH);
        scroll = (JScrollPane) Comic.scroll(column);
        report = new SummaryReport(body, NO_HOST).explained(true);
        podcast = new PodcastControl<>(() -> Objects.requireNonNullElse(source.get(),
                PodcastControl.Source.<PagePodcasts.Book>none()), runner, DOCUMENT);
        podcast.follow(this::follow);
        podcast.cover(report::cover);
        add(new ReportLayer(scroll, podcast.orb(), scroll), BorderLayout.CENTER);
    }

    /** Zeigt das Schriftstück in seinen Teilen und stellt den Knopf auf seinen Podcast; {@code null} leert. */
    void show(PagePodcasts.Book book) {
        shown = book;
        body.removeAll();
        report.clear();
        if (book == null || book.markdown().isBlank()) {
            if (book != null) {
                SummaryReport.add(body, Comic.wrapped(EMPTY, Comic.MUTED, 13.5f));
            }
        } else {
            renderParts(body, report, MarkdownTheme.forSurface(scroll.getViewport().getBackground()), book.markdown(),
                    parts.apply(book), "writing.part.");
        }
        body.revalidate();
        body.repaint();
        podcast.summary(book);
    }

    /** Das gezeigte Schriftstück, {@code null} ohne. */
    PagePodcasts.Book shown() {
        return shown;
    }

    PodcastControl<PagePodcasts.Book> podcast() {
        return podcast;
    }

    /** Für Tests: die Spalte mit den Teilen. */
    JPanel body() {
        return body;
    }

    /** Folgt dem Podcast: rollt zum ersten Teil, von dem er erzählt, und hinterlegt ihn gelb. */
    private void follow(List<Integer> statements) {
        JComponent first = report.follow(statements);
        if (first != null) {
            column.validate();
            javax.swing.JViewport port = scroll.getViewport();
            java.awt.Rectangle at = SwingUtilities.convertRectangle(first.getParent(), first.getBounds(), column);
            int y = Math.max(0, Math.min(at.y - port.getExtentSize().height / 5,
                    column.getHeight() - port.getExtentSize().height));
            port.setViewPosition(new java.awt.Point(port.getViewPosition().x, y));
        }
    }

    /**
     * Zeigt {@code markdown} in den Teilen {@code spans}, wie der Podcast sie erzählt, jeden Teil in derselben
     * Markdown-Darstellung wie die Antworten im Chat; {@code report} markiert sie wie die Themen des Überblicks (Teil n
     * ist Stelle n). Ohne Teile ein Teil für alles.
     */
    static void renderParts(JPanel column, SummaryReport report, MarkdownTheme theme, String markdown,
                            List<PagePodcasts.Span> spans, String name) {
        if (spans == null || spans.isEmpty()) {
            spans = List.of(new PagePodcasts.Span(0, markdown.length()));
        }
        for (int i = 0; i < spans.size(); i++) {
            // Lückenlos: Leerraum vor dem ersten und zwischen den Teilen gehört zum Teil davor bzw. danach.
            int start = i == 0 ? 0 : Math.min(markdown.length(), spans.get(i).start());
            int end = i == spans.size() - 1 ? markdown.length() : Math.min(markdown.length(), spans.get(i + 1).start());
            MarkdownMessageView part = markdownView(theme);
            part.setMarkdown(markdown.substring(start, Math.max(start, end)));
            part.setName(name + (i + 1));
            WidthFitted fitted = new WidthFitted(part);
            SummaryReport.add(column, fitted);
            report.topicPart(i + 1, fitted);
        }
        report.markFollowed();
    }

    /** Die Markdown-Darstellung der Chat-Antworten. */
    static MarkdownMessageView markdownView(MarkdownTheme theme) {
        return new MarkdownMessageView(theme, DesktopLinkOpener.systemDefault(), CachingMermaidImageRenderer.forChat());
    }

    /**
     * Die Podcast-Quelle der Schriftstücke: Buch eines Ordners und Dokument eines Projekts über denselben Ablauf im
     * Core ({@link PagePodcasts}); ohne Laufzeit keine.
     */
    static PodcastControl.Source<PagePodcasts.Book> source(Workspace workspace) {
        if (workspace == null) {
            return PodcastControl.Source.none();
        }
        return new PodcastControl.Source<>() {
            @Override
            public boolean available() {
                return workspace.pagePodcastsAvailable();
            }

            @Override
            public String key(PagePodcasts.Book book) {
                return workspace.bookPodcastKey(book);
            }

            @Override
            public Optional<Podcast> podcast(PagePodcasts.Book book) {
                return workspace.bookPodcast(book);
            }

            @Override
            public JobStatus start(PagePodcasts.Book book) {
                return PodcastParallel.apply(workspace).startBookPodcast(book);
            }

            @Override
            public Subscription subscribe(String key, Runnable listener) {
                return workspace.subscribePagePodcast(key, listener);
            }

            @Override
            public Optional<String> transcript(PagePodcasts.Book book) {
                return workspace.bookPodcastTranscript(book);
            }

            @Override
            public List<Integer> focus(PagePodcasts.Book book, int topic) {
                return workspace.bookPodcastFocus(book, topic);
            }

            @Override
            public Subscription subscribeJobs(com.aresstack.spaceharvester.application.jobs.JobListener listener) {
                return workspace.subscribeJobs(listener);
            }
        };
    }

    /**
     * Gibt der Markdown-Darstellung die Höhe für die Breite der Spalte (wie die Sprechblasen im Chat); die Spalte unten
     * fragt nur die bevorzugte Größe, ohne Breite wäre ein umbrochener Absatz abgeschnitten.
     */
    static final class WidthFitted extends JPanel {
        private final MarkdownMessageView view;

        WidthFitted(MarkdownMessageView view) {
            super(new BorderLayout());
            this.view = view;
            setOpaque(false);
            add(view, BorderLayout.CENTER);
        }

        MarkdownMessageView view() {
            return view;
        }

        @Override
        public java.awt.Dimension getPreferredSize() {
            int width = getWidth() > 0 ? getWidth() : getParent() != null ? getParent().getWidth() : 0;
            if (width <= 0) {
                return super.getPreferredSize();
            }
            return new java.awt.Dimension(width, view.preferredHeightForWidth(width));
        }

        @Override
        public java.awt.Dimension getMaximumSize() {
            return new java.awt.Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    /** Ein Schriftstück hat keine Seiten und Spaces wie ein Überblick: Der Bericht markiert nur seine Teile. */
    private static final SummaryReport.Host NO_HOST = new SummaryReport.Host() {
        @Override
        public int pages(String spaceKey) {
            return 0;
        }

        @Override
        public String counts(String spaceKey) {
            return "";
        }

        @Override
        public Collection<String> spaces() {
            return List.of();
        }

        @Override
        public String title(com.aresstack.spaceharvester.application.changelog.SummaryPage page) {
            return null;
        }

        @Override
        public Runnable opener(com.aresstack.spaceharvester.application.changelog.SummaryPage page) {
            return null;
        }

        @Override
        public void openSpace(String spaceKey) {
        }

        @Override
        public String staleNote(com.aresstack.spaceharvester.application.changelog.UpdateSummary summary) {
            return null;
        }

        @Override
        public String when(Instant at) {
            return "";
        }
    };
}
