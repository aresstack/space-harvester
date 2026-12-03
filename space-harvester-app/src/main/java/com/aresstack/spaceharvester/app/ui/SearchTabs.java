package com.aresstack.spaceharvester.app.ui;

import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;
import com.aresstack.spaceharvester.app.ui.controls.ClosableTab;
import com.aresstack.spaceharvester.app.ui.controls.TabStrip;

import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Die Reiter der Suche (Angelo 02.12.2026): Jede Suche öffnet sich in einem eigenen Reiter, damit ihre Treffer erhalten
 * bleiben und nicht bei der nächsten Suche verloren gehen. Dieselbe Reiterzeile wie in der Leseansicht
 * ({@link TabStrip}, {@link ClosableTab}: Kreuz und Mittelklick schließen, Kontextmenü „Schließen“ und „Andere
 * schließen“, „+“ öffnet einen leeren Reiter). Eine Stecknadel gibt es hier nicht: Einen wiederverwendbaren Reiter, den
 * die nächste Suche überschreibt, soll es bei der Suche gerade nicht geben.
 *
 * <p>Vorn steht immer genau ein Reiter; sein Stand ist der der Suchansicht selbst. Die übrigen behalten ihren Stand im
 * Hintergrund ({@code park}); der Wechsel zeigt ihn ohne neues Suchen ({@code show}).
 *
 * @param <S> der gemerkte Stand eines Reiters
 */
final class SearchTabs<S> {

    /** Beschriftung eines Reiters ohne Suche. */
    static final String EMPTY = "Neue Suche";
    static final String CLOSE = "Reiter schließen (auch Mittelklick auf den Reiter)";

    private final TabStrip strip;
    private final ButtonGroup group = new ButtonGroup();
    private final List<Tab<S>> tabs = new ArrayList<>();
    /** Liest den Stand der Ansicht, bevor ein anderer Reiter nach vorn kommt; {@code null}: der Reiter ist leer. */
    private final Supplier<S> park;
    /** Zeigt einen gemerkten Stand; {@code null} leert die Ansicht für einen leeren Reiter. */
    private final Consumer<S> show;
    private Tab<S> front;
    /** Meldet jeden Wechsel des vorderen Reiters (etwa an den Chat, der die Trefferliste mitnimmt). */
    private Runnable switched = () -> { };

    private static final class Tab<S> {
        final ClosableTab pill;
        S parked;

        Tab(ClosableTab pill) {
            this.pill = pill;
        }
    }

    SearchTabs(Supplier<S> park, Consumer<S> show) {
        this.park = Objects.requireNonNull(park, "park");
        this.show = Objects.requireNonNull(show, "show");
        strip = new TabStrip("Neue Suche in eigenem Reiter", this::newTab);
        front = add();
        front.pill.setSelected(true);
    }

    JComponent component() {
        return strip.component();
    }

    void onSwitched(Runnable listener) {
        switched = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Vor einer neuen Suche: Zeigt der vordere Reiter schon eine Suche, bleibt sie in ihrem Reiter stehen, und ein
     * neuer, leerer Reiter kommt nach vorn, in dem die neue Suche läuft. Ein leerer Reiter nimmt sie selbst auf.
     */
    void beforeSearch() {
        if (park.get() != null) {
            bringToFront(add());
        }
    }

    /** „+“: ein neuer, leerer Reiter vorn; die nächste Suche läuft darin. */
    void newTab() {
        Tab<S> tab = front != null && park.get() == null ? front : add();
        bringToFront(tab);
    }

    /**
     * Holt den Reiter nach vorn, dessen Stand {@code matches} erfüllt (etwa dieselbe Suche aus dem Verlauf).
     *
     * @return ob es ihn gibt; der vordere zählt mit
     */
    boolean select(Predicate<S> matches) {
        if (front != null) {
            S current = park.get();
            if (current != null && matches.test(current)) {
                return true;
            }
        }
        for (Tab<S> tab : tabs) {
            if (tab != front && tab.parked != null && matches.test(tab.parked)) {
                bringToFront(tab);
                return true;
            }
        }
        return false;
    }

    /** Der vordere Reiter trägt den Titel seiner Suche. */
    void titled(String title) {
        if (front != null) {
            strip.label(front.pill, title, EMPTY);
        }
    }

    private Tab<S> add() {
        @SuppressWarnings("unchecked")
        Tab<S>[] holder = new Tab[1];
        ClosableTab pill = new ClosableTab(null, EMPTY, EMPTY, CLOSE, () -> close(holder[0]));
        Tab<S> tab = new Tab<>(pill);
        holder[0] = tab;
        pill.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        pill.addActionListener(e -> bringToFront(tab));
        pill.setComponentPopupMenu(menu(tab));
        group.add(pill);
        tabs.add(tab);
        strip.add(pill);
        return tab;
    }

    /** Wie das Kontextmenü eines Reiters der Leseansicht: Schließen, Andere schließen. */
    private JPopupMenu menu(Tab<S> tab) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem close = new JMenuItem("Schließen");
        close.addActionListener(e -> close(tab));
        JMenuItem others = new JMenuItem("Andere schließen");
        others.addActionListener(e -> closeOthers(tab));
        menu.add(close);
        menu.add(others);
        return menu;
    }

    /** Stellt {@code tab} nach vorn: der bisherige behält seinen Stand, der neue zeigt seinen ohne neues Suchen. */
    private void bringToFront(Tab<S> tab) {
        if (tab == front) {
            tab.pill.setSelected(true);
            return;
        }
        if (front != null) {
            front.parked = park.get();
        }
        front = tab;
        tab.pill.setSelected(true);
        strip.reveal(tab.pill);
        S state = tab.parked;
        tab.parked = null;
        show.accept(state);
        if (state == null) {
            strip.label(tab.pill, null, EMPTY);
        }
        switched.run();
    }

    /** Schließt einen Reiter; der letzte bleibt als leerer Reiter stehen. */
    private void close(Tab<S> tab) {
        int index = tabs.indexOf(tab);
        if (index < 0) {
            return;
        }
        if (tabs.size() == 1) {
            tab.parked = null;
            show.accept(null);
            strip.label(tab.pill, null, EMPTY);
            switched.run();
            return;
        }
        tabs.remove(index);
        group.remove(tab.pill);
        strip.remove(tab.pill);
        tab.parked = null;
        if (tab == front) {
            front = null;
            bringToFront(tabs.get(Math.min(index, tabs.size() - 1)));
        }
    }

    private void closeOthers(Tab<S> keep) {
        for (Tab<S> tab : List.copyOf(tabs)) {
            if (tab != keep) {
                close(tab);
            }
        }
        bringToFront(keep);
    }

    // ---- für Tests

    int count() {
        return tabs.size();
    }

    int frontIndex() {
        return tabs.indexOf(front);
    }

    List<String> labels() {
        return tabs.stream().map(tab -> tab.pill.getText()).toList();
    }

    void select(int index) {
        tabs.get(index).pill.doClick();
    }

    void close(int index) {
        close(tabs.get(index));
    }

    ClosableTab pill(int index) {
        return tabs.get(index).pill;
    }

    TabStrip strip() {
        return strip;
    }
}
