package com.aresstack.spaceharvester.app.ui.deck.visual;

import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.deck.editor.EditorSessions;

/**
 * Knopf „Visuell“ (Auge) in der Werkzeugleiste jedes Editors im Command Deck, wie „👁 Visuell“ in MainframeMate:
 * nur bei Großrechner-Quelltext (JCL, COBOL, Natural, DDM) und Mermaid sichtbar; ein Klick tauscht den Text gegen die
 * Diagramm-Ansicht, ein zweiter holt den Text zurück.
 */
public final class VisualAction {

    static final String SHOW = "Visuell: interaktive Diagramm-Ansicht";
    static final String BACK = "Zurück zur Text-Ansicht";

    private final DocumentEditor editor;
    private final EditorSessions editors;
    private final IconButton button;
    private final IconButton options;
    /**
     * Umschalter „Text | Podcast“ an der Adresszeile (Angelo 30.11.2026), wie Lese- und Podcast-Ansicht der
     * Wissensquellen: in der Podcast-Stellung spielt der eine Play-Knopf den Podcast, sonst liest er vor.
     */
    private final com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle views =
            new com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle();
    static final String TEXT_VIEW = "Text-Ansicht";
    static final String PODCAST_VIEW = "Podcast-Ansicht";
    static final String OPTIONS = "Weitere Einstellungen des Diagramms (Mindmap-Tiefe, Neu zeichnen)";
    private DiagramView view;
    private boolean active;

    private VisualAction(DocumentEditor editor, EditorSessions editors) {
        this.editor = editor;
        this.editors = editors;
        views.segment(TEXT_VIEW, com.aresstack.spaceharvester.app.ui.content.PageTabIcons.reading())
                .segment(PODCAST_VIEW, com.aresstack.spaceharvester.app.ui.content.PageTabIcons.text());
        views.onSelect(this::viewChosen);
        editor.addViewTool(views);
        // Das Auge rechts daneben: Text oder Diagramm; in der Diagrammansicht zeigt es Textzeilen (zurück zum Text).
        this.button = new IconButton(VisualIcons.eye(), SHOW);
        button.addActionListener(e -> toggle());
        button.getAccessibleContext().setAccessibleName("Visuell");
        editor.addViewTool(button);
        // Pfeil neben dem Auge: selten gebrauchte Einstellungen der Diagramm-Ansicht, nur solange sie offen ist
        this.options = new IconButton(com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons.chevronDown(), OPTIONS);
        options.addActionListener(e -> {
            if (view != null) {
                view.showOptions(optionsButton());
            }
        });
        editor.addViewTool(options);
        options.getAccessibleContext().setAccessibleName("Weitere Einstellungen des Diagramms");
        refresh();
        editor.onLanguageChanged(this::refresh);
    }

    private static final java.util.concurrent.atomic.AtomicBoolean INSTALLED =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile EditorSessions installed;

    /**
     * Hängt den Knopf an jeden künftig gebauten Editor (beim Start des Command Deck). Der Haken wird nur einmal
     * angemeldet; ein späterer Aufruf ersetzt nur die offenen Dokumente, in denen Aufrufziele gesucht werden.
     */
    public static void install(EditorSessions editors) {
        installed = editors;
        if (INSTALLED.compareAndSet(false, true)) {
            DocumentEditor.onCreated(editor -> attach(editor, installed));
        }
    }

    private static volatile DiagramLabels labels;

    /**
     * Schließt die Diagramm-Ansicht an die App an (beim Start des Hauptfensters): die KI-Kurzbeschriftung
     * zusammengefasster Blöcke über den streamenden Chat-Port und die einstellbare Liste der Systemfunktionen
     * (Einstellungen › Diagramme), beide wie in MainframeMate.
     */
    public static void connect(java.util.function.Supplier<DiagramLabels.Target> target) {
        DiagramLabels next = new DiagramLabels(target);
        labels = next;
        com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter.blockLabelSummarizer(next);
        com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter.labelLayout(DiagramLabels::layout);
        SystemFunctionsStore store = SystemFunctionsStore.shared();
        com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter.systemFunctions(store::names);
    }

    /** Ob die KI-Beschreibung an Diagrammen mitschreiben kann (Schalter an und Modell eingerichtet). */
    static boolean aiAvailable() {
        DiagramLabels current = labels;
        return current != null && current.enabled();
    }

    /**
     * Meldet, solange der KI-Dienst für die Beschriftung nicht erreichbar ist ({@link DiagramLabels#onRetry}); liefert,
     * wie man sich abmeldet. Ohne angeschlossene Beschriftung geschieht nichts.
     */
    static Runnable onLabelRetry(java.util.function.Consumer<DiagramLabels.Retry> listener) {
        DiagramLabels current = labels;
        return current == null ? () -> { } : current.onRetry(listener);
    }

    /** Grund, warum die KI-Kurzbeschriftung zuletzt ausblieb, einmalig; {@code null} ohne Problem. */
    static String takeLabelProblem() {
        DiagramLabels current = labels;
        return current == null ? null : current.takeProblem();
    }

    /** Frage an den Chat des Bereichs: Frage, zitierter Ausschnitt und woher er stammt; {@code true} = gesendet. */
    public interface ChatQuestion {
        boolean ask(String question, String excerpt, String reference);
    }

    private static volatile ChatQuestion chat;

    /** Schließt den Chat an (beim Start des Hauptfensters). */
    public static void chat(ChatQuestion question) {
        chat = question;
    }

    /** Fragt im Chat des Bereichs; {@code false}, wenn kein Chat da ist oder er gerade antwortet. */
    static boolean askInChat(String question, String excerpt, String reference) {
        ChatQuestion current = chat;
        return current != null && current.ask(question, excerpt, reference);
    }

    /**
     * Was der Diagramm-Podcast vom Space Harvester braucht (Angelo 28.11.2026); das Hauptfenster schließt es an. Alles
     * außer {@link #available()}, {@link #key} und {@link #publish} liest Dateien oder fragt den Core, nie auf dem EDT.
     */
    public interface ProgramPodcasts {

        /** Chat-Modell und Sprachausgabe eingerichtet. */
        boolean available();

        String key(String programId);

        java.util.Optional<com.aresstack.spaceharvester.application.podcast.Podcast> podcast(
                com.aresstack.spaceharvester.application.podcast.PagePodcasts.Program program);

        com.aresstack.spaceharvester.application.jobs.JobStatus start(
                com.aresstack.spaceharvester.application.podcast.PagePodcasts.Program program);

        java.util.Optional<String> transcript(
                com.aresstack.spaceharvester.application.podcast.PagePodcasts.Program program);

        java.util.Optional<com.aresstack.spaceharvester.application.podcast.PagePodcasts.Scene> scene(
                com.aresstack.spaceharvester.application.podcast.PagePodcasts.Program program, int topic);

        com.aresstack.spaceharvester.application.observe.Subscription subscribe(String key, Runnable listener);

        com.aresstack.spaceharvester.application.observe.Subscription subscribeJobs(
                com.aresstack.spaceharvester.application.jobs.JobListener listener);

        /** Meldet ein Ereignis der App (die Zeitleiste über der Suchleiste). */
        void publish(com.aresstack.spaceharvester.app.event.ApplicationEvent<?> event);
    }

    private static volatile ProgramPodcasts podcasts;

    /** Schließt den Diagramm-Podcast an (beim Start des Hauptfensters); {@code null} = kein Podcast. */
    public static void podcasts(ProgramPodcasts port) {
        podcasts = port;
    }

    static ProgramPodcasts podcasts() {
        return podcasts;
    }

    private static volatile java.util.function.Supplier<com.aresstack.spaceharvester.app.speech.ReadAloudBinding>
            speech = () -> null;

    /**
     * Schließt die Sprachausgabe der App an (dieselbe wie Lesebereich und Chat, damit immer nur eine Stimme spricht)
     * für das Vorlesen der Erklärung eines angeklickten Blocks.
     */
    public static void speech(
            java.util.function.Supplier<com.aresstack.spaceharvester.app.speech.ReadAloudBinding> bindings) {
        speech = bindings == null ? () -> null : bindings;
    }

    static com.aresstack.spaceharvester.app.speech.ReadAloudBinding speech() {
        return speech.get();
    }

    /** Hängt den Knopf an einen Editor (auch für Tests). */
    public static VisualAction attach(DocumentEditor editor, EditorSessions editors) {
        return new VisualAction(editor, editors);
    }

    private void refresh() {
        button.setVisible(active || DiagramView.applies(editor));
        options.setVisible(active);
        // Einen Podcast gibt es nur zum Programm, nicht zu Mermaid-Text.
        views.setVisible(button.isVisible() && !DiagramView.isMermaid(editor));
    }

    /** „Text | Podcast“: Podcast öffnet bei Bedarf das Diagramm und spielt dort; Text bleibt, wo man ist. */
    private void viewChosen(String chosen) {
        boolean podcast = PODCAST_VIEW.equals(chosen);
        if (podcast && !active) {
            toggle();
        }
        if (view != null && view.presenting() != podcast) {
            view.present(podcast);
        }
    }

    void toggle() {
        if (active) {
            active = false;
            button.marked(false);
            button.setIcon(VisualIcons.eye());
            views.show(TEXT_VIEW);
            button.setToolTipText(SHOW);
            editor.showText();
            if (view != null) {
                view.dispose();
            }
            refresh();
            return;
        }
        active = true;
        button.marked(true);
        button.setIcon(VisualIcons.text());
        button.setToolTipText(BACK);
        // Bei jedem Öffnen neu: Text und Sprache können sich seit dem letzten Mal geändert haben
        if (view != null) {
            view.dispose();
        }
        view = new DiagramView(editor, editors);
        view.onPresent(on -> views.show(on ? PODCAST_VIEW : TEXT_VIEW));
        view.onBack(() -> {
            if (active) {
                toggle();
            }
        });
        editor.showInCenter(view);
        refresh();
        view.generate();
    }

    // ---- für Tests -------------------------------------------------------------------------------------------------

    boolean active() {
        return active;
    }

    DiagramView view() {
        return view;
    }

    IconButton button() {
        return button;
    }

    /** Der Umschalter „Text | Podcast“ (für Tests). */
    com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle views() {
        return views;
    }

    IconButton optionsButton() {
        return options;
    }
}
