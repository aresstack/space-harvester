package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.runtime.AppRuntime;
import com.aresstack.spaceharvester.app.runtime.LegalSourceFiling;
import com.aresstack.spaceharvester.app.ui.extraction.ProfileForm;
import com.aresstack.spaceharvester.app.ui.extraction.ReviewActions;
import com.aresstack.spaceharvester.application.deadlines.LegalSourceProfile;
import com.aresstack.spaceharvester.application.extraction.DocumentContent;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;

import javax.swing.JFileChooser;
import java.awt.Component;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Was der Prüfpfad der E-Akte in der App anstößt (ADR 0035, Pakete 4d und 4b2): die KI-Freigabe in den Einstellungen,
 * das Einrichten von Modell oder Rechtsquellen und das Ablegen als Rechtsquelle. Abgelegt wird nur auf einen Klick:
 * eine Kopie in den Ordner der markierten Ordner-Quelle, genau diese Datei wird eingelesen, der Steckbrief bestätigt.
 * Aufrufe auf dem EDT; Lesen und Schreiben im Hintergrund.
 */
final class AppReviewActions implements ReviewActions {

    static final String LOAD_TITLE = "Rechtsquelle einlesen";
    static final String FILED = "Abgelegt in „%s“ als „%s“. Der Steckbrief ist bestätigt; die Quelle liest die Datei "
            + "jetzt ein.";
    static final String NOT_READY = "Es gibt keine Rechtsquellen-Ablage oder der Core läuft nicht.";
    static final String FAILED = "Ablegen gescheitert: %s";
    static final String CHOOSE_FILE = "Unterlage als Rechtsquelle ablegen";
    static final String PROFILE_TITLE = "Steckbrief der Unterlage";
    static final String PROFILE_ACTION = ProfileForm.FILE_AS_LEGAL_SOURCE;

    private final AppContext context;
    private final Consumer<AppContext.Section> show;
    private final Supplier<SettingsView> settings;
    private final Supplier<DocumentContent> documents;
    private final Supplier<String> user;

    /**
     * @param documents die Ablage, aus der Dokumente gelesen werden (die E-Akte)
     * @param user      der Anmeldename, unter dem ein Steckbrief bestätigt wird
     */
    AppReviewActions(AppContext context, Consumer<AppContext.Section> show, Supplier<SettingsView> settings,
                     Supplier<DocumentContent> documents, Supplier<String> user) {
        this.context = Objects.requireNonNull(context, "context");
        this.show = Objects.requireNonNull(show, "show");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.user = Objects.requireNonNull(user, "user");
    }

    // Freigabe einer Ablage, nie eines einzelnen Dokuments: das Häkchen der Quelle in den KI-Einstellungen
    // (Architekt 03.12.2026, ADR 0028/0035). Gesetzt wird nichts; neu analysiert wird per Klick.
    @Override
    public boolean canRelease() {
        // Das Häkchen „E-Akte“ steht immer bei den Freigaben (AiSettingsPanel.renderReleased).
        return true;
    }

    @Override
    public String releaseTitle(DocumentRef document) {
        return AiSettingsPanel.EAKTE_RELEASE.equals(document.origin()) ? AiSettingsPanel.EAKTE_TITLE
                : document.origin();
    }

    @Override
    public void release(DocumentRef document) {
        show.accept(AppContext.Section.SETTINGS);
        settings.get().select(SettingsView.AI);
        javax.swing.SwingUtilities.invokeLater(() -> settings.get().aiPanel().showRelease(document.origin()));
    }

    @Override
    public boolean canSetUp(String subject) {
        return true;
    }

    // „Modell einrichten“ führt zu den Modellen (Zeile „Fristen“), „Rechtsquellen-Ablage einrichten“ zu den
    // Wissensquellen.
    @Override
    public void setUp(String subject) {
        if (ReviewActions.legalSources(subject)) {
            show.accept(AppContext.Section.SOURCES);
        } else {
            show.accept(AppContext.Section.SETTINGS);
            settings.get().select(SettingsView.MODELS);
        }
    }

    @Override
    public boolean canFile() {
        return true;
    }

    @Override
    public Optional<String> filingTarget() {
        return LegalSourceFiling.target(context.settings()).map(LegalSourceFiling.Target::title);
    }

    @Override
    public void fileAsLegalSource(DocumentRef document, LegalSourceProfile.Facts facts, Consumer<String> done) {
        file(() -> {
            DocumentContent.Content read = documents.get().read(document);
            return new Original(read.title(), read.bytes());
        }, facts, done);
    }

    @Override
    public void fileFromDisk(Consumer<String> done) {
        Component parent = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(CHOOSE_FILE);
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION || chooser.getSelectedFile() == null) {
            return;
        }
        Path chosen = chooser.getSelectedFile().toPath();
        ProfileForm form = new ProfileForm(LegalSourceProfile.Facts.EMPTY);
        // Wie im Prüfpfad: gesperrt, solange Pflichtangaben fehlen; der Tooltip nennt, was fehlt.
        if (!Dialogs.formOverlay(parent, PROFILE_TITLE, form, PROFILE_ACTION, accept -> form.guard(accept))) {
            return;
        }
        Optional<LegalSourceProfile.Facts> facts = form.facts();
        if (facts.isEmpty()) {
            done.accept(FAILED.formatted(form.problem()));
            return;
        }
        file(() -> new Original(chosen.getFileName().toString(), Files.readAllBytes(chosen)), facts.get(), done);
    }

    private record Original(String name, byte[] bytes) {
    }

    @FunctionalInterface
    private interface Reading {
        Original read() throws Exception;
    }

    /** Kopiert, liest genau diese Datei ein und bestätigt den Steckbrief; ein Klick, im Hintergrund. */
    private void file(Reading original, LegalSourceProfile.Facts facts, Consumer<String> done) {
        Optional<LegalSourceFiling.Target> target = LegalSourceFiling.target(context.settings());
        AppRuntime runtime = context.runtime();
        if (target.isEmpty() || runtime == null) {
            done.accept(NOT_READY);
            return;
        }
        String by = user.get();
        Background.run(() -> {
            Original read = original.read();
            LegalSourceFiling.Filed filed = LegalSourceFiling.file(target.get(), read.name(), read.bytes());
            runtime.workspace().loadPages(target.get().sourceId(), List.of(filed.pageId()), LOAD_TITLE);
            // Der Steckbrief gilt für genau diese Fassung (wie die Suche sie meldet); eine geänderte Datei ist wieder
            // ein offener Kandidat, bis er neu bestätigt ist.
            String version = runtime.workspace().liveMetadata(target.get().sourceId(), filed.pageId()).entry()
                    .page().version();
            runtime.workspace().documentAnalyses().reviews().confirmProfile(
                    facts.confirm(target.get().sourceId(), filed.pageId(), version, by, Instant.now()));
            return FILED.formatted(target.get().title(), filed.file().getFileName());
        }, done, failure -> done.accept(FAILED.formatted(reason(failure))));
    }

    private static String reason(Throwable failure) {
        String text = failure.getMessage();
        return text == null || text.isBlank() ? failure.getClass().getSimpleName() : text;
    }
}
