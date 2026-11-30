package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.ui.content.WordSearch;
import com.aresstack.spaceharvester.app.ui.controls.InfoPopup;

import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Die Trefferliste der Wortsuche (Angelo 27.11.2026): statt Seiten die Wörter im Bereich der Suche mit Worttyp, Zahl der
 * Seiten und Fundstellen, darunter lädt die Liste beim Scrollen endlos nach. Ein Klick auf ein Wort zeigt seine Seiten wie die Pillen im Reiter
 * „Begriffe“; ein Klick auf eine Seite öffnet sie. Nur auf dem EDT.
 */
final class WordHitsPanel extends JPanel {

    static final String NO_WORDS = "Keine Wörter gefunden";
    static final String PREVIEW_CLICK = "; ein Klick zeigt die Seite in der Vorschau.";

    /** Führt Arbeit im Hintergrund aus und meldet das Ergebnis auf dem EDT; in Tests sofort. */
    interface Runner {
        <T> void run(java.util.concurrent.Callable<T> work, Consumer<T> onSuccess, Consumer<Throwable> onFailure);
    }

    final WordsModel model = new WordsModel();
    private final JTable table = Comic.table(new JTable(model));
    private final javax.swing.JScrollPane scroll = Comic.scroll(table);
    /** Ob weitere Wörter folgen und gerade keins geladen wird; die Liste lädt endlos nach (Angelo 30.11.2026). */
    private boolean more;
    private final InfoPopup popup = new InfoPopup();
    /** Der drehende Kreis über der Liste, solange die ersten Wörter einer Suche geladen werden. */
    final com.aresstack.spaceharvester.app.ui.controls.BusyOverlay busy =
            new com.aresstack.spaceharvester.app.ui.controls.BusyOverlay(scroll);
    static final String SEARCHING = "Wörter werden gesucht …";
    private final Consumer<WordSearch.Place> onOpen;
    /** Ob eine Vorschau offen ist und was eine Seite dort zeigt; ohne Vorschau öffnet ein Klick die Seite ganz. */
    private java.util.function.BooleanSupplier previewing = () -> false;
    private Consumer<WordSearch.Place> onPreview = place -> { };
    private java.util.function.BiConsumer<WordSearch.Word, Pager<WordSearch.Excerpt>> onExcerpts = (word, pager) -> { };
    private final Consumer<String> onStatus;
    private final Consumer<Throwable> onProblem;
    Runner runner = Background::run;
    private WordSearch search;
    private Pager<WordSearch.Word> pager;
    private final Set<String> seen = new HashSet<>();
    /** Zählt Suchen; Antworten einer überholten verfallen. */
    private int request;

    /**
     * @param onOpen    öffnet eine Seite
     * @param onStatus  der Stand für die Statuszeile
     * @param onProblem ein Fehler beim Lesen
     */
    WordHitsPanel(Consumer<WordSearch.Place> onOpen, Consumer<String> onStatus, Consumer<Throwable> onProblem) {
        super(new BorderLayout(0, 6));
        this.onOpen = Objects.requireNonNull(onOpen, "onOpen");
        this.onStatus = Objects.requireNonNull(onStatus, "onStatus");
        this.onProblem = Objects.requireNonNull(onProblem, "onProblem");
        setOpaque(false);
        table.setAutoCreateRowSorter(false);
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                if (row >= 0 && javax.swing.SwingUtilities.isLeftMouseButton(e)) {
                    places(model.rows.get(row), e, e.getClickCount() >= 2);
                }
            }
        });
        // Wort und Ausschreibung breit, die Zahlen schmal; die Breiten folgen der Schrift, nicht festen Pixeln.
        int digits = table.getFontMetrics(table.getFont()).stringWidth(WordsModel.COLUMNS.get(3)) + 24;
        for (int column : new int[] {2, 3}) {
            table.getColumnModel().getColumn(column).setPreferredWidth(digits);
            table.getColumnModel().getColumn(column).setMaxWidth(digits * 2);
        }
        table.getColumnModel().getColumn(1).setPreferredWidth(digits);
        // Endloses Scrollen: Kommt das Ende der Liste in Sicht, folgen die nächsten Wörter.
        com.aresstack.spaceharvester.app.ui.controls.ScrollEnd.watch(scroll, () -> 4 * table.getRowHeight(), () -> {
            if (scroll.isShowing()) {
                scrolledToEnd();
            }
        });
        busy.setText(SEARCHING);
        add(busy, BorderLayout.CENTER);
    }

    /** Sucht die Wörter neu; die Liste beginnt leer. */
    void search(WordSearch search, Set<WordSearch.Kind> kinds, List<String> queries) {
        this.search = Objects.requireNonNull(search, "search");
        this.pager = search.words(kinds, queries);
        seen.clear();
        model.set(List.of());
        popup.setVisible(false);
        request++;
        onStatus.accept(SEARCHING);
        busy.setBusy(true);
        loadMore();
    }

    /** Leert die Liste, etwa ohne Bereich. */
    void clear() {
        request++;
        search = null;
        pager = null;
        seen.clear();
        model.set(List.of());
        more = false;
        popup.setVisible(false);
        busy.setBusy(false);
    }

    private void loadMore() {
        Pager<WordSearch.Word> current = pager;
        if (current == null) {
            return;
        }
        int mine = request;
        more = false;
        runner.run(() -> {
            List<WordSearch.Word> next = current.next(WordSearch.step());
            return new Batch(next, current.hasMore());
        }, batch -> {
            if (mine != request) {
                return;
            }
            busy.setBusy(false);
            List<WordSearch.Word> rows = new ArrayList<>(model.rows);
            for (WordSearch.Word word : batch.words()) {
                if (seen.add(word.key())) {
                    rows.add(word);
                }
            }
            model.set(rows);
            more = batch.more();
            onStatus.accept(status(rows.size(), batch.more()));
            // Steht das Ende der Liste schon in Sicht (wenige Wörter), folgen die nächsten gleich.
            if (more) {
                javax.swing.SwingUtilities.invokeLater(() -> {
                    if (scroll.isShowing() && com.aresstack.spaceharvester.app.ui.controls.ScrollEnd.near(scroll,
                            4 * table.getRowHeight())) {
                        scrolledToEnd();
                    }
                });
            }
        }, failure -> {
            if (mine == request) {
                busy.setBusy(false);
                more = true;
                onProblem.accept(failure);
            }
        });
    }

    /** Lädt die nächsten Wörter, als wäre ans Ende gescrollt; paketweit für Tests. */
    void scrolledToEnd() {
        if (more) {
            loadMore();
        }
    }

    /** Für Tests: ob beim Scrollen ans Ende weitere Wörter folgen. */
    boolean moreAvailable() {
        return more;
    }

    private record Batch(List<WordSearch.Word> words, boolean more) {
    }

    /** „12 Wörter“, „120 Wörter, weitere folgen“ bzw. „Keine Wörter gefunden“. */
    static String status(int count, boolean more) {
        if (count == 0 && !more) {
            return NO_WORDS;
        }
        return Texts.count(count, "Wort", "Wörter") + (more ? ", weitere folgen" : "");
    }

    /**
     * Mit offener Vorschau (Angelo 28.11.2026) zeigt ein Klick auf ein Wort dort die Textausschnitte aller seiner
     * Fundstellen, ein Doppelklick öffnet seine erste Seite ganz; die Liste der Seiten erscheint dann nur, wenn es
     * mehrere sind, und ihr Klick zeigt die Seite in der Vorschau.
     */
    void onPreview(java.util.function.BooleanSupplier previewing, Consumer<WordSearch.Place> onPreview,
                   java.util.function.BiConsumer<WordSearch.Word, Pager<WordSearch.Excerpt>> onExcerpts) {
        this.previewing = Objects.requireNonNull(previewing, "previewing");
        this.onPreview = Objects.requireNonNull(onPreview, "onPreview");
        this.onExcerpts = Objects.requireNonNull(onExcerpts, "onExcerpts");
    }

    /** Schließt die Liste der Seiten eines Worts. */
    void hidePlaces() {
        popup.setVisible(false);
    }

    private void places(WordSearch.Word word, MouseEvent at, boolean open) {
        WordSearch current = search;
        if (current == null) {
            return;
        }
        int mine = request;
        runner.run(() -> current.places(word), places -> {
            if (mine != request) {
                return;
            }
            boolean preview = previewing.getAsBoolean();
            // Der Doppelklick öffnet wie in der Seitensuche die Seite ganz, hier die erste des Worts.
            if (open && !places.isEmpty()) {
                popup.setVisible(false);
                onOpen.accept(places.get(0));
                return;
            }
            if (preview && !places.isEmpty()) {
                popup.setVisible(false);
                onExcerpts.accept(word, current.excerpts(word));
                if (places.size() == 1) {
                    return;
                }
            }
            popup.clearLinks();
            popup.text((word.verb() != null ? "Aussagen mit „" : "Fundstellen von „") + word.text() + "“",
                    places.isEmpty() ? "Keine sichtbare Fundstelle."
                            : Texts.count(places.size(), "Seite", "Seiten") + (preview ? PREVIEW_CLICK
                            : "; ein Klick öffnet die Seite."));
            for (WordSearch.Place place : places) {
                popup.link(place.title() + " · " + Texts.count(place.count(), word.verb() != null ? "Aussage"
                        : "Fundstelle", word.verb() != null ? "Aussagen" : "Fundstellen"), () -> {
                    if (preview) {
                        onPreview.accept(place);
                        return;
                    }
                    popup.setVisible(false);
                    onOpen.accept(place);
                });
            }
            if (table.isShowing()) {
                popup.showAt(table, at.getX(), at.getY());
            }
        }, failure -> {
            if (mine == request) {
                onProblem.accept(failure);
            }
        });
    }

    /** Die Spalten: Wort, Worttyp, Seiten, Fundstellen, Ausschreibung bzw. Schreibweisen. */
    static final class WordsModel extends AbstractTableModel {

        static final List<String> COLUMNS = List.of("Wort", "Worttyp", "Seiten", "Fundstellen",
                "Ausschreibung / Schreibweisen");
        final List<WordSearch.Word> rows = new ArrayList<>();

        void set(List<WordSearch.Word> words) {
            rows.clear();
            rows.addAll(words);
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.size();
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS.get(column);
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == 2 || column == 3 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int row, int column) {
            WordSearch.Word word = rows.get(row);
            return switch (column) {
                case 0 -> word.text();
                case 1 -> word.kind().one();
                case 2 -> word.pages();
                case 3 -> word.count();
                default -> word.detail();
            };
        }
    }
}
