package com.aresstack.spaceharvester.app.ui.deck.visual;

import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.content.PodcastControl;
import com.aresstack.spaceharvester.application.jobs.JobListener;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.observe.Subscription;
import com.aresstack.spaceharvester.application.podcast.PagePodcasts;
import com.aresstack.spaceharvester.application.podcast.Podcast;

import javax.swing.JComponent;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Der Podcast zu den Diagrammen eines Programms (Angelo 28.11.2026: „ein Podcast, der die Schritte wirklich durchgeht,
 * 1, 2, 3, sie schön markiert … und das Diagramm scrollt auch von alleine“): dieselbe Steuerung wie der Podcast der
 * Seiten ({@link PodcastControl}: runder Knopf, Zeitleiste über der Suchleiste, Untertitel, zwei Stimmen, Ablage),
 * nur dass bei jedem Themenwechsel die {@link DiagramTools} die geplante Ansicht zeigen und die besprochenen Schritte
 * markieren; der Seitenbereich zeigt dabei die Erklärung des Schritts wie nach einem Klick.
 *
 * <p>Das Programm (Schritte, Mindmap, Querverweise) wird erst gelesen, wenn Play gedrückt ist: Vorher geht nichts an
 * die KI und nichts läuft im Hintergrund. Alles auf dem EDT, außer was {@link Programs} ausdrücklich liest.
 */
final class DiagramPodcast {

    private static final System.Logger LOG = System.getLogger(DiagramPodcast.class.getName());

    /** Liest das Programm für den Podcast; blockiert (KI-Beschriftung, Querverweise), nie auf dem EDT. */
    interface Programs {
        PagePodcasts.Program read();
    }

    /**
     * Wofür der Podcast entsteht: ein Programm, das erst beim Start gelesen wird. Vorher kennt der Podcast nur den
     * Schlüssel; der Stand eines früheren Laufs zeigt sich nach dem ersten Play.
     */
    static final class Subject {
        private final String id;
        private final Programs programs;
        private volatile PagePodcasts.Program program;

        Subject(String id, Programs programs) {
            this.id = Objects.requireNonNull(id, "id");
            this.programs = Objects.requireNonNull(programs, "programs");
        }

        String id() {
            return id;
        }

        /** Das gelesene Programm, leer vor dem ersten Start. */
        Optional<PagePodcasts.Program> program() {
            return Optional.ofNullable(program);
        }

        /** Liest das Programm (neu, der Text kann sich geändert haben); nie auf dem EDT. */
        PagePodcasts.Program read() {
            PagePodcasts.Program read = programs.read();
            program = read;
            return read;
        }
    }

    private final DiagramTools tools;
    private final PodcastControl<Subject> control;
    private Subject subject;

    DiagramPodcast(DiagramTools tools, Supplier<VisualAction.ProgramPodcasts> ports) {
        this.tools = Objects.requireNonNull(tools, "tools");
        this.control = PodcastControl.inBackground(() -> source(ports.get()), PodcastControl.Labels.PROGRAM);
        VisualAction.ProgramPodcasts port = ports.get();
        if (port != null) {
            control.events(port::publish);
        }
        control.followTopic(this::topic);
    }

    /** Der runde Knopf der Podcast-Ansicht. */
    JComponent orb() {
        return control.orb();
    }

    /** „Transkript kopieren“ neben dem Knopf. */
    JComponent transcriptCopy() {
        return control.transcriptCopy();
    }

    /** „Untertitel“ und „Minimieren | Aufklappen“, solange die Zeitleiste steht. */
    JComponent footTools() {
        return control.footTools();
    }

    /** Die Podcast-Ansicht zeigt dieses Programm; {@code null} beendet die Wiedergabe. */
    void show(Subject next) {
        subject = next;
        control.summary(next);
    }

    /** Zählt die Szenen-Anfragen; nur die jüngste wird gezeigt (auf dem EDT). */
    private int sceneRequest;

    /** Das Thema wechselt: Ansicht zeigen, dann Schritte oder Knoten markieren. */
    private void topic(int topic) {
        Subject current = subject;
        VisualAction.ProgramPodcasts port = VisualAction.podcasts();
        if (topic < 0 || current == null || port == null || current.program().isEmpty()) {
            return;
        }
        PagePodcasts.Program program = current.program().get();
        int request = ++sceneRequest;
        Background.run(() -> port.scene(program, topic), scene -> {
            // eine überholte Antwort (inzwischen weitergesprungen) darf die Ansicht nicht zurückdrehen
            if (subject == current && request == sceneRequest) {
                scene.ifPresent(this::stage);
            }
        }, failure -> LOG.log(System.Logger.Level.INFO, "Podcast-Szene nicht gelesen ({0})",
                failure.getClass().getName()));
    }

    /** Zeigt eine Szene: erst die Ansicht, sobald sie gezeichnet ist die Markierung. */
    void stage(PagePodcasts.Scene scene) {
        String view = scene.view() != null ? scene.view()
                : !scene.steps().isEmpty() ? tools.stepView() : tools.view();
        Runnable mark = () -> {
            if (!scene.steps().isEmpty()) {
                tools.markSteps(scene.steps());
            } else if (!scene.marks().isEmpty()) {
                tools.markNodes(scene.marks());
            } else {
                tools.fit();
            }
        };
        if (!tools.showView(view, mark)) {
            mark.run();
        }
    }

    /** Die Wiedergabe endet, die Ansicht geht zu. */
    void close() {
        show(null);
    }

    private static PodcastControl.Source<Subject> source(VisualAction.ProgramPodcasts port) {
        if (port == null) {
            return PodcastControl.Source.none();
        }
        return new PodcastControl.Source<>() {
            @Override
            public boolean available() {
                return port.available();
            }

            @Override
            public String key(Subject subject) {
                return port.key(subject.id());
            }

            @Override
            public Optional<Podcast> podcast(Subject subject) {
                // Vor dem ersten Start ist das Programm nicht gelesen: nichts geht ungefragt an die KI.
                return subject.program().flatMap(port::podcast);
            }

            @Override
            public JobStatus start(Subject subject) {
                return port.start(subject.read());
            }

            @Override
            public Optional<String> transcript(Subject subject) {
                return subject.program().flatMap(port::transcript);
            }

            @Override
            public List<Integer> focus(Subject subject, int topic) {
                return subject.program().flatMap(program -> port.scene(program, topic))
                        .map(PagePodcasts.Scene::steps).orElse(List.of());
            }

            @Override
            public Subscription subscribe(String key, Runnable listener) {
                return port.subscribe(key, listener);
            }

            @Override
            public Subscription subscribeJobs(JobListener listener) {
                return port.subscribeJobs(listener);
            }
        };
    }
}
