package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.event.ApplicationEvent;
import com.aresstack.spaceharvester.app.runtime.AppRuntime;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.ui.content.PodcastParallel;
import com.aresstack.spaceharvester.app.ui.deck.visual.VisualAction;
import com.aresstack.spaceharvester.application.jobs.JobListener;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.observe.Subscription;
import com.aresstack.spaceharvester.application.podcast.PagePodcasts;
import com.aresstack.spaceharvester.application.podcast.Podcast;

import java.util.Objects;
import java.util.Optional;

/**
 * Der Diagramm-Podcast am Space Harvester (Angelo 28.11.2026): dieselben Erklär-Podcasts wie bei den Seiten
 * ({@link Workspace}), mit den eingestellten Grenzen der Parallelität ({@link PodcastParallel}). Ohne laufenden Space
 * Harvester gibt es keinen Podcast.
 */
final class ProgramPodcastPort implements VisualAction.ProgramPodcasts {

    private final AppContext context;

    ProgramPodcastPort(AppContext context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    private Workspace workspace() {
        AppRuntime runtime = context.runtime();
        if (runtime == null) {
            throw new IllegalStateException("Der Space Harvester läuft nicht");
        }
        return runtime.workspace();
    }

    @Override
    public boolean available() {
        AppRuntime runtime = context.runtime();
        return runtime != null && runtime.workspace().pagePodcastsAvailable();
    }

    @Override
    public String key(String programId) {
        return workspace().programPodcastKey(programId);
    }

    @Override
    public Optional<Podcast> podcast(PagePodcasts.Program program) {
        return workspace().programPodcast(program);
    }

    @Override
    public JobStatus start(PagePodcasts.Program program) {
        return PodcastParallel.apply(workspace()).startProgramPodcast(program);
    }

    @Override
    public Optional<String> transcript(PagePodcasts.Program program) {
        return workspace().programPodcastTranscript(program);
    }

    @Override
    public Optional<PagePodcasts.Scene> scene(PagePodcasts.Program program, int topic) {
        return workspace().programPodcastScene(program, topic);
    }

    @Override
    public Subscription subscribe(String key, Runnable listener) {
        return workspace().subscribePagePodcast(key, listener);
    }

    @Override
    public Subscription subscribeJobs(JobListener listener) {
        return workspace().subscribeJobs(listener);
    }

    @Override
    public void publish(ApplicationEvent<?> event) {
        context.events().publish(event);
    }
}
