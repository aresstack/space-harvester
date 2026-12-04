package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.ui.AppContext;
import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.application.podcast.PagePodcasts;

import java.awt.BorderLayout;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Die Podcast-Ansicht eines Artefakts (ADR 0053 §3), aus {@link PageDetailPanel} herausgelöst, damit Leseansicht und
 * die Artefakt-Reiter der anderen Perspektiven dieselbe nutzen (ADR 0056 Schritt 4): Ein Dokument ist sein eigenes
 * Schriftstück, ein Buch nutzt den Podcast seines Ordners (derselbe Schlüssel wie im Bereich). Eine Grafik hat keine.
 */
final class ArtifactPodcast {

    private final AppContext context;
    private final WritingPodcastView view;
    private final JPanel foot = new JPanel(new BorderLayout());
    /** Zu welchem Stand (Projekt, Kennung, Revision, Titel) die Ansicht gebaut ist; {@code null} leer. */
    private String shownFor;

    ArtifactPodcast(AppContext context) {
        this.context = Objects.requireNonNull(context, "context");
        view = new WritingPodcastView(
                () -> WritingPodcastView.source(context.runtime() == null ? null : context.runtime().workspace()),
                book -> context.runtime() == null ? List.of() : context.runtime().workspace().bookPodcastParts(book),
                new SourceUpdatesView.Runner() {
                    @Override
                    public <T> void run(java.util.concurrent.Callable<T> work, Consumer<T> onSuccess,
                                        Consumer<Throwable> onFailure) {
                        Background.run(work, onSuccess, onFailure);
                    }
                });
        view.podcast().events(context.events()::publish);
        foot.setOpaque(false);
        foot.add(Comic.row(view.podcast().transcriptCopy()), BorderLayout.WEST);
        foot.add(view.podcast().footTools(), BorderLayout.EAST);
    }

    /** Die Ansicht selbst. */
    WritingPodcastView view() {
        return view;
    }

    /** Ihre Leiste: Abschrift kopieren links, Steuerung des Podcasts rechts. */
    JComponent foot() {
        return foot;
    }

    /** Ob ein Artefakt einen Podcast haben kann: Dokumente und Bücher, keine Grafiken. */
    static boolean speakable(ChatArtifact artifact) {
        return artifact != null && artifact.kind() != ChatArtifact.Kind.GRAPHIC;
    }

    /**
     * Baut die Ansicht für {@code artifact} aus dem Projekt {@code projectId}, wenn sie noch zu einem anderen Stand
     * gehört. Das Schriftstück zu lesen geht im Hintergrund.
     */
    void show(String projectId, ChatArtifact artifact) {
        // Der Titel zählt mit: Umbenennen behält die Revision, der Podcast nennt aber den neuen Titel.
        String wanted = artifact == null ? null
                : projectId + '\n' + artifact.id() + '\n' + artifact.revision() + '\n' + artifact.title();
        if (Objects.equals(wanted, shownFor)) {
            return;
        }
        shownFor = wanted;
        if (!speakable(artifact)) {
            view.show(null);
            return;
        }
        Background.run(() -> writing(projectId, artifact), book -> {
            if (Objects.equals(wanted, shownFor)) {
                view.show(book);
            }
        }, failure -> {
            if (Objects.equals(wanted, shownFor)) {
                view.show(null);
            }
        });
    }

    /** Der Podcast endet sofort, wenn ein anderer Inhalt nach vorn kommt (wie bei der Seite). */
    void leave() {
        if (shownFor != null) {
            shownFor = null;
            view.show(null);
        }
    }

    /**
     * Das Schriftstück des Artefakts für den Podcast: immer sein jetziger Text, auch beim Buch, das im Reiter bearbeitet
     * sein kann; ein Buch behält den Schlüssel seines Ordners. Liest Dateien, nie auf dem EDT.
     */
    private PagePodcasts.Book writing(String projectId, ChatArtifact artifact) {
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            String folder = context.bookArtifacts().folderOf(projectId, artifact.id());
            if (folder != null) {
                String name = context.favorites().folder(folder)
                        .map(com.aresstack.spaceharvester.app.ui.Favorites.Folder::name).orElse(artifact.title());
                return new PagePodcasts.Book(folder, name, artifact.document().markdown());
            }
        }
        return PagePodcasts.Book.document(projectId, artifact.id(), artifact.title(), artifact.document().markdown());
    }
}
