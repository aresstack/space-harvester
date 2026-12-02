package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.runtime.AppRuntime;
import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.Problems;

import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Die Vorschau einer Seite unter einer Trefferliste, wie im Mail-Postfach (Angelo 28.11.2026): die Leseansicht der
 * angeklickten Seite; hat ihre Quelle keine (etwa eine Datei), ihr gespeicherter Lesetext ({@link TextReadingView}).
 * Keine eigene Titelzeile darüber (Angelo 30.11.2026): der Titel steht schon im markierten Treffer, die Überschrift
 * der Seite selbst zeigt die Leseansicht. Gezeigt wird der Stand aus dem Cache; nur wenn dort nichts liegt,
 * wird die Quelle gefragt, wie beim Öffnen der Seite. Gelesen wird im Hintergrund; ein neuer Klick überholt den
 * vorigen. Nur auf dem EDT.
 */
public final class PagePreview extends JPanel {

    public static final String EMPTY = "Ein Klick auf einen Treffer zeigt die Seite hier; ein Doppelklick öffnet sie.";
    static final String FAILED = "Vorschau nicht geladen: ";

    /** Liest die vorbereitete Leseansicht einer Seite; nie auf dem EDT. */
    interface Loader {
        ReadingPane.Prepared load(String sourceId, String pageId) throws Exception;
    }

    /** Führt Arbeit im Hintergrund aus und meldet das Ergebnis auf dem EDT; in Tests sofort. */
    interface Runner {
        <T> void run(Callable<T> work, Consumer<T> onSuccess, Consumer<Throwable> onFailure);
    }

    private final ReadingPane pane = new ReadingPane();
    private final Loader loader;
    Runner runner = Background::run;
    /** Zählt Anfragen; die Antwort einer überholten verfällt. */
    private int request;
    private String shown;

    public PagePreview(Supplier<AppRuntime> runtime) {
        this(loader(Objects.requireNonNull(runtime, "runtime")));
    }

    PagePreview(Loader loader) {
        super(new BorderLayout());
        this.loader = Objects.requireNonNull(loader, "loader");
        setOpaque(false);
        // Die Seite beginnt direkt am Trenner über der Vorschau.
        pane.compact();
        add(pane, BorderLayout.CENTER);
        clear();
    }

    private static Loader loader(Supplier<AppRuntime> runtime) {
        return (sourceId, pageId) -> {
            AppRuntime current = runtime.get();
            if (current == null) {
                throw new IllegalStateException("Die Laufzeit ist nicht gestartet");
            }
            var view = current.workspace().cachedReadingView(sourceId, pageId)
                    .orElseGet(() -> current.workspace().readingView(sourceId, pageId, false));
            if (view.status() == com.aresstack.spaceharvester.application.reading.ReadingView.Status.UNSUPPORTED) {
                // Angelo 02.12.2026: Dateien und andere Quellen ohne Leseansicht zeigen ihren gespeicherten Lesetext.
                var text = current.workspace().cachedPage(sourceId, pageId)
                        .map(page -> current.workspace().pageText(page.snapshot())).orElse(null);
                var readable = TextReadingView.of(view, text);
                if (readable != null) {
                    view = readable;
                }
            }
            return PageDetailPanel.prepare(current, view);
        };
    }

    /** Zeigt die Seite; dieselbe Seite noch einmal lädt nicht neu. */
    public void show(String sourceId, String pageId) {
        String key = sourceId + "\u0000" + pageId;
        if (key.equals(shown)) {
            return;
        }
        shown = key;
        int mine = ++request;
        pane.loading();
        runner.run(() -> loader.load(sourceId, pageId), prepared -> {
            if (mine == request) {
                pane.show(prepared);
            }
        }, failure -> {
            if (mine == request) {
                shown = null;
                pane.clear(FAILED + Problems.describe(failure).title());
            }
        });
    }

    /** Leert die Vorschau, etwa vor einer neuen Suche. */
    public void clear() {
        request++;
        shown = null;
        pane.clear(EMPTY);
    }

    /** Für Tests: Quelle und Seite der gezeigten Seite, getrennt durch {@code \u0000}; leer gibt {@code null}. */
    public String shownKey() {
        return shown;
    }

    ReadingPane pane() {
        return pane;
    }
}
