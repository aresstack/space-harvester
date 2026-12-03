package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.deck.DocumentTexts;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.controls.BusyOverlay;
import com.aresstack.spaceharvester.application.recognition.TextRecognition;
import com.aresstack.spaceharvester.application.release.AiRelease;
import com.aresstack.spaceharvester.application.release.PageReleases;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.deck.editor.EditorSession;
import com.aresstack.enterpriseai.ui.comic.control.ComposerButton;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * Der Text-Reiter eines Dokuments mit Texterkennung (Angelo 03.12.2026: „dieser Textbereich sollte sich um die
 * Erkennung kümmern“). Über dem Text steht eine Zeile, sobald ein PDF Seiten ohne Textebene hat: welche Seiten nur Bild
 * sind und der Knopf „Texterkennung starten“. Während der Erkennung liegt die Sanduhr über dem Text (Esc bricht ab),
 * danach lädt der Text-Reiter neu und zeigt den erkannten Text, mit dem Hinweis, dass Lesefehler möglich sind. Erkannt
 * wird nur auf Klick und nur mit KI-Freigabe des Dokuments (ADR 0028); fehlt sie, heißt der Knopf „Freigeben und Text
 * erkennen“ und trägt das Dokument bei Klick in die Liste der freigegebenen Seiten ein.
 *
 * <p>Den erkannten Text liefert danach die Vorschau-Ablage ({@code DocumentPreviewStore}) jedem, der den Text des
 * Dokuments liest: Text-Reiter, Anhänge im Chat, Extraktion.</p>
 */
final class TextRecognitionPane extends JPanel {

    /** Herkunft der Freigabe, die „Freigeben und Text erkennen“ einträgt. */
    static final String RELEASE_ORIGIN = "texterkennung";
    static final String START = "Texterkennung starten";
    static final String RELEASE_AND_START = "Freigeben und Text erkennen";
    static final String AGAIN = "Neu erkennen";
    static final String NO_MODEL = "Kein Modell für die Texterkennung eingestellt (Einstellungen › KI-Dienst › Modelle, "
            + "Zeile „Texterkennung“).";

    /** Ein Hintergrund-Thread für alle Erkennungen; die Oberfläche bleibt frei. */
    private static final ExecutorService WORK = Executors.newCachedThreadPool(work -> {
        Thread thread = new Thread(work, "texterkennung");
        thread.setDaemon(true);
        return thread;
    });

    private final Path file;
    private final String name;
    private final String sourceId;
    private final String pageId;
    private final String sourceLabel;
    private final EditorSession session;
    private final JPanel bar = new JPanel(new BorderLayout(8, 0));
    private final JLabel message = Comic.muted(" ");
    private final ComposerButton action = Comic.button(START, "");
    private final BusyOverlay busy;
    private volatile boolean cancelled;
    private boolean running;
    private Runnable onAction = () -> { };
    private Runnable onRecognized = () -> { };

    /**
     * @param text        die Textansicht (der Editor über der Vorschau-Ablage)
     * @param file        die Datei, deren Text der Editor zeigt
     * @param name        Dateiname
     * @param sourceId    Ablage für die KI-Freigabe, z. B. {@code eakte}
     * @param pageId      Kennung des Dokuments in der Ablage (E-Akte: {@code DAV:href})
     * @param sourceLabel Name der Ablage in der Liste der Freigaben
     * @param session     die Editorsitzung des Text-Reiters; lädt nach der Erkennung neu
     */
    TextRecognitionPane(JComponent text, Path file, String name, String sourceId, String pageId, String sourceLabel,
                        EditorSession session) {
        super(new BorderLayout());
        this.file = file;
        this.name = name;
        this.sourceId = sourceId;
        this.pageId = pageId;
        this.sourceLabel = sourceLabel;
        this.session = session;
        setOpaque(false);
        busy = new BusyOverlay(text);
        busy.onCancel(() -> cancelled = true);
        bar.setOpaque(false);
        bar.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(action);
        bar.add(message, BorderLayout.CENTER);
        bar.add(buttons, BorderLayout.EAST);
        bar.setVisible(false);
        action.addActionListener(e -> onAction.run());
        add(bar, BorderLayout.NORTH);
        add(busy, BorderLayout.CENTER);
        if (TextRecognition.isPdf(name, null, null)) {
            check();
        }
    }

    /**
     * Was nach einer erfolgreichen Erkennung zusätzlich geschieht, etwa die Vorschau mit der erkannten Kopie neu zeigen
     * (dann lässt sich auch dort Text markieren).
     */
    TextRecognitionPane onRecognized(Runnable action) {
        onRecognized = action == null ? () -> { } : action;
        return this;
    }

    /**
     * Die Datei für die Vorschau: Hat das PDF eine erkannte Kopie, eine temporäre Datei mit ihr (gleiches Bild,
     * dazu die unsichtbare Textebene zum Markieren), sonst {@code file} selbst. Die Kopie wird beim Beenden gelöscht.
     */
    static Path viewable(Path file, String name) {
        if (file == null || !TextRecognition.isPdf(name, null, null) || DocumentTexts.recognition().isEmpty()) {
            return file;
        }
        try {
            Optional<byte[]> copy = DocumentTexts.recognized(name, Files.readAllBytes(file));
            if (copy.isEmpty()) {
                return file;
            }
            Path temp = Files.createTempFile("erkannt-", ".pdf");
            temp.toFile().deleteOnExit();
            Files.write(temp, copy.get());
            return temp;
        } catch (java.io.IOException | RuntimeException e) {
            return file;
        }
    }

    /** Ob die Zeile über dem Text zu sehen ist (für Tests). */
    boolean barShown() {
        return bar.isVisible();
    }

    /** Der Text der Zeile (für Tests). */
    String messageText() {
        return message.getText();
    }

    /** Die Beschriftung des Knopfs (für Tests). */
    String actionText() {
        return action.getText();
    }

    /** Prüft im Hintergrund, ob das PDF Seiten ohne Text hat oder schon erkannt ist, und zeigt die Zeile danach. */
    void check() {
        WORK.execute(() -> {
            State state = state();
            SwingUtilities.invokeLater(() -> show(state));
        });
    }

    private record State(boolean visible, String message, boolean error, String action, boolean enabled,
                         Runnable onAction) {
        static final State HIDDEN = new State(false, " ", false, START, false, () -> { });
    }

    private State state() {
        Optional<TextRecognition> service = DocumentTexts.recognition();
        if (service.isEmpty() || !Files.isRegularFile(file)) {
            return State.HIDDEN;
        }
        TextRecognition recognition = service.get();
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (java.io.IOException e) {
            return State.HIDDEN;
        }
        Optional<Properties> info = recognition.info(bytes);
        if (info.isPresent()) {
            String model = info.get().getProperty("model", "");
            String pages = info.get().getProperty("pages", "");
            return new State(true, "Text aus der Texterkennung" + (model.isBlank() ? "" : " (" + model + ")")
                    + (pages.isBlank() ? "" : ", " + pagesLabel(pages)) + ". Lesefehler sind möglich, bitte am "
                    + "Original prüfen.", false, AGAIN, recognition.available(), () -> start(bytes, true));
        }
        List<Integer> pages;
        try {
            pages = TextRecognition.pagesWithoutText(bytes);
        } catch (TextRecognition.RecognitionException e) {
            return new State(true, e.getMessage(), true, START, false, () -> { });
        }
        if (pages.isEmpty()) {
            return State.HIDDEN;
        }
        String which = pagesLabel(pages.stream().map(String::valueOf).collect(Collectors.joining(",")))
                + (pages.size() == 1 ? " hat" : " haben") + " keine Textebene, der Text ist nur Bild.";
        if (!recognition.available()) {
            return new State(true, which + " " + NO_MODEL, false, START, false, () -> { });
        }
        boolean released = released();
        return new State(true, which, false, released ? START : RELEASE_AND_START, true,
                () -> start(bytes, false));
    }

    private void show(State state) {
        if (running) {
            return;
        }
        bar.setVisible(state.visible());
        message.setText(state.message());
        message.setForeground(state.error() ? Comic.RED : Comic.muted(" ").getForeground());
        action.setText(state.action());
        action.setEnabled(state.enabled());
        action.setToolTipText(tooltip(state.action()));
        onAction = state.onAction();
        revalidate();
        repaint();
    }

    private static String tooltip(String action) {
        return switch (action) {
            case RELEASE_AND_START -> "Gibt das Dokument für die KI frei (Einstellungen › Freigaben) und schickt jede "
                    + "Seite ohne Text als Bild an das Modell der Zeile „Texterkennung“";
            case AGAIN -> "Verwirft den erkannten Text und erkennt die Seiten ohne Text noch einmal";
            default -> "Schickt jede Seite ohne Text als Bild an das Modell der Zeile „Texterkennung“; der erkannte "
                    + "Text liegt danach unsichtbar über dem Bild";
        };
    }

    /** Seiten als Text: „Seite 2“ oder „Seiten 1, 3, 4“. */
    static String pagesLabel(String pages) {
        String[] parts = pages.split(",");
        return (parts.length == 1 ? "Seite " : "Seiten ") + String.join(", ", parts);
    }

    private boolean released() {
        Optional<AiRelease> release = DocumentTexts.release();
        return release.isPresent() && release.get().mayProcess(sourceId, pageId);
    }

    private void start(byte[] bytes, boolean again) {
        Optional<TextRecognition> service = DocumentTexts.recognition();
        if (service.isEmpty() || running) {
            return;
        }
        TextRecognition recognition = service.get();
        running = true;
        cancelled = false;
        action.setEnabled(false);
        message.setForeground(Comic.muted(" ").getForeground());
        message.setText("Texterkennung läuft …");
        busy.setText("Texterkennung …");
        busy.setBusy(true);
        WORK.execute(() -> {
            String failure = null;
            try {
                if (!released()) {
                    release();
                }
                if (again) {
                    recognition.forget(bytes);
                }
                recognition.recognize(bytes, (done, total, page) -> SwingUtilities.invokeLater(() -> {
                    if (page > 0) {
                        busy.setText("Seite " + page + " wird erkannt (" + (done + 1) + " von " + total + ") …");
                    }
                }), () -> cancelled || !released());
            } catch (CancellationException e) {
                // Vor jeder Seite neu geprüft: Wer die KI-Freigabe zurücknimmt, stoppt die Erkennung (ADR 0028).
                failure = cancelled || released() ? "Texterkennung abgebrochen."
                        : "KI-Freigabe zurückgenommen, Texterkennung abgebrochen.";
            } catch (TextRecognition.RecognitionException e) {
                failure = e.getMessage();
            } catch (RuntimeException e) {
                failure = "Texterkennung gescheitert (" + e.getClass().getSimpleName() + ").";
            }
            String shown = failure;
            SwingUtilities.invokeLater(() -> finished(shown));
        });
    }

    private void release() {
        AiRelease release = DocumentTexts.release().orElseThrow(() ->
                new IllegalStateException("Keine KI-Freigabe angeschlossen"));
        release.pages().add(List.of(new PageReleases.Entry(new PageKey(sourceId, pageId), sourceLabel, null,
                RELEASE_ORIGIN, Instant.now())));
    }

    private void finished(String failure) {
        running = false;
        busy.setBusy(false);
        if (failure != null) {
            bar.setVisible(true);
            message.setText(failure);
            message.setForeground(Comic.RED);
            action.setEnabled(true);
            return;
        }
        session.load();
        check();
        onRecognized.run();
    }
}
