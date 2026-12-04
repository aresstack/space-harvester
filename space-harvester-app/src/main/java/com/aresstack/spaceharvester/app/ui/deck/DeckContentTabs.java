package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;
import com.aresstack.spaceharvester.app.ui.controls.ClosableTab;
import com.aresstack.spaceharvester.app.ui.controls.TabStrip;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import javax.swing.ButtonGroup;
import javax.swing.JComponent;

/**
 * Die Inhaltsreiter eines Bereichs des Command Deck mit Baum (ADR 0056 §4/§5), zuerst die Dokumentreiter der E-Akte:
 * eine Reiterzeile ({@link TabStrip} mit {@link ClosableTab}) über dem Inhalt, der Baum links bleibt. Es gelten Angelos
 * Reiterregeln vom 02.12.2026, wie in den Reitern der Leseansicht:
 * <ul>
 *   <li>Ein Klick im Baum öffnet im einen wiederverwendbaren Reiter ({@link #chosen}); gibt es keinen, weil er
 *       angepinnt oder geschlossen wurde, entsteht ein neuer, der der wiederverwendbare wird.</li>
 *   <li>Die Stecknadel oder „In neuem Reiter öffnen“ ({@link #openPinned}) machen einen Reiter, der stehen bleibt und
 *       nie überschrieben wird.</li>
 *   <li>Ein Knoten, der schon in einem Reiter steht, holt diesen nach vorn.</li>
 *   <li>„Zurück“ schließt einen per „In neuem Reiter öffnen“ geöffneten Reiter nur direkt nach dem Öffnen
 *       ({@link #back}); sobald ein anderer Reiter vorn war, nie mehr.</li>
 *   <li>Die Sicht (etwa „Vorschau | Text | Extraktion | Exporte“) gilt je Reiter.</li>
 * </ul>
 * Ein Reiter merkt sich nur Schlüssel, Titel und Sicht, nie den Inhalt (Angelo 03.12.2026: nicht alles im Speicher
 * halten). Kommt er nach vorn, zeigt der Besitzer ihn auf dem Weg, den der Baum schon nimmt ({@link Owner#reveal}).
 */
final class DeckContentTabs {

    static final String EMPTY = "Neuer Reiter";
    static final String CLOSE = "Reiter schließen (auch Mittelklick auf den Reiter)";
    static final String PIN = "Anpinnen: Der Reiter bleibt stehen, das nächste Dokument öffnet in einem neuen Reiter";
    static final String UNPIN = "Angepinnt. Lösen: Der Reiter wird wiederverwendet";
    static final String OPEN_IN_NEW_TAB = "In neuem Reiter öffnen";

    /** Was ein Reiter beim Nach-vorn-Kommen tun lässt. */
    interface Owner {

        /** Zeigt den Knoten {@code key} (etwa über den Baum) in der Sicht {@code view}; {@code view} kann leer sein. */
        void reveal(String key, String title, String view);

        /** Kein Inhalt mehr vorn (leerer Reiter oder keiner): die leere Seite. */
        void empty();

        /** Die gerade gewählte Sicht, um sie im Reiter zu merken. */
        String view();
    }

    /** Ein Reiter: Schlüssel, Titel, Sicht; kein Inhalt. */
    static final class Tab {
        final ClosableTab pill;
        String key;
        String title;
        String view;
        /** Der Reiter, aus dem „In neuem Reiter öffnen“ diesen machte; „Zurück“ schließt ihn nur, solange er steht. */
        Tab opener;

        private Tab(ClosableTab pill) {
            this.pill = pill;
        }

        boolean pinned() {
            return pill.isPinned();
        }
    }

    private final Owner owner;
    private final TabStrip strip;
    private final ButtonGroup group = new ButtonGroup();
    private final List<Tab> tabs = new ArrayList<>();
    private Tab front;
    /** Der eine Reiter, in dem gewöhnliche Klicks öffnen; {@code null}: der nächste Klick öffnet einen neuen. */
    private Tab reusable;

    DeckContentTabs(Owner owner) {
        this.owner = Objects.requireNonNull(owner, "owner");
        strip = new TabStrip(EMPTY, this::newTab);
    }

    /** Die Reiterzeile zum Einbauen über dem Inhalt. */
    JComponent component() {
        return strip.component();
    }

    /**
     * Ein Knoten wurde im Baum gewählt und wird schon gezeigt: Steht er in einem Reiter, kommt dieser nach vorn; sonst
     * zeigt ihn der wiederverwendbare Reiter. Ein angepinnter Reiter wird dabei nie überschrieben.
     */
    void chosen(String key, String title) {
        if (key == null) {
            return;
        }
        Tab existing = find(key);
        if (existing != null) {
            if (existing != front) {
                remember();
                if (front != null) {
                    front.opener = null;
                }
                select(existing);
                // Seine Sicht gilt wieder; der Knoten ist im Baum schon gewählt.
                owner.reveal(existing.key, title, existing.view);
            }
            label(existing, title);
            return;
        }
        remember();
        if (front != null) {
            front.opener = null;
        }
        Tab target = reusable != null ? reusable : add(false);
        target.key = key;
        target.view = owner.view();
        target.opener = null;
        label(target, title);
        select(target);
    }

    /**
     * „In neuem Reiter öffnen“: ein angepinnter Reiter vorn; steht der Knoten schon in einem Reiter, kommt dieser nach
     * vorn. „Zurück“ schließt den neuen Reiter, solange kein anderer vorn war.
     */
    void openPinned(String key, String title) {
        if (key == null) {
            return;
        }
        Tab existing = find(key);
        if (existing != null) {
            bringToFront(existing);
            return;
        }
        Tab from = front;
        remember();
        Tab tab = add(true);
        tab.key = key;
        tab.view = owner.view();
        tab.opener = from;
        label(tab, title);
        select(tab);
        owner.reveal(key, title, tab.view);
    }

    /**
     * „Zurück“ (Maustaste): Schließt den vorderen Reiter, wenn er gerade per „In neuem Reiter öffnen“ entstand, und
     * holt den Reiter davor nach vorn. Sonst {@code false}: Der Verlauf des Bereichs geht zurück.
     */
    boolean back() {
        if (front == null || front.opener == null || !tabs.contains(front.opener)) {
            return false;
        }
        Tab from = front.opener;
        Tab closing = front;
        closing.opener = null;
        removeTab(closing);
        bringToFront(from);
        return true;
    }

    /** Die Sicht vorn hat gewechselt: der vordere Reiter merkt sie. */
    void viewChanged(String view) {
        if (front != null) {
            front.view = view;
        }
    }

    private void newTab() {
        remember();
        if (front != null) {
            front.opener = null; // ein anderer Reiter kommt nach vorn: „Zurück“ schließt den bisherigen nicht mehr
        }
        if (reusable != null && reusable.key != null) {
            reusable.pill.setPinned(true); // der bisherige bleibt angepinnt stehen
        }
        Tab tab = reusable != null && reusable.key == null ? reusable : add(false);
        select(tab);
        owner.empty();
    }

    private Tab add(boolean pinned) {
        Tab[] holder = new Tab[1];
        ClosableTab pill = new ClosableTab(null, EMPTY, EMPTY, CLOSE, () -> close(holder[0]));
        Tab tab = new Tab(pill);
        holder[0] = tab;
        pill.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        pill.pinnable(PIN, UNPIN, () -> togglePin(tab));
        pill.setPinned(pinned);
        pill.addActionListener(event -> bringToFront(tab));
        group.add(pill);
        strip.add(pill);
        tabs.add(tab);
        if (!pinned) {
            reusable = tab;
        }
        return tab;
    }

    private void togglePin(Tab tab) {
        boolean pin = !tab.pinned();
        if (pin) {
            tab.pill.setPinned(true);
            if (reusable == tab) {
                reusable = null;
            }
            return;
        }
        boolean blankInFront = false;
        if (reusable != null && reusable != tab) {
            if (reusable.key == null) {
                blankInFront = reusable == front;
                removeTab(reusable);
            } else {
                reusable.pill.setPinned(true);
            }
        }
        tab.pill.setPinned(false);
        reusable = tab;
        if (blankInFront) {
            // Der leere Reiter vorn ist weg: der gelöste kommt nach vorn und zeigt seinen Inhalt.
            select(tab);
            if (tab.key == null) {
                owner.empty();
            } else {
                owner.reveal(tab.key, tab.title, tab.view);
            }
        }
    }

    /** Ein Klick auf einen Reiter: nach vorn, der Besitzer zeigt seinen Knoten in seiner Sicht. */
    void bringToFront(Tab tab) {
        if (tab == front) {
            tab.pill.setSelected(true);
            return;
        }
        remember();
        // Ein Wechsel nimmt dem Reiter vorn das Schließen mit „Zurück“ (nur gegen Verklicken, nicht dauerhaft).
        if (front != null) {
            front.opener = null;
        }
        select(tab);
        if (tab.key == null) {
            owner.empty();
        } else {
            owner.reveal(tab.key, tab.title, tab.view);
        }
    }

    /** Das Kreuz am Reiter (oder Mittelklick): stand er vorn, kommt der Nachbar nach vorn. */
    void close(Tab tab) {
        if (tab == null || !tabs.contains(tab)) {
            return;
        }
        int index = tabs.indexOf(tab);
        boolean wasFront = front == tab;
        removeTab(tab);
        if (!wasFront) {
            return;
        }
        front = null;
        if (tabs.isEmpty()) {
            owner.empty();
            return;
        }
        Tab next = tabs.get(Math.min(index, tabs.size() - 1));
        select(next);
        if (next.key == null) {
            owner.empty();
        } else {
            owner.reveal(next.key, next.title, next.view);
        }
    }

    private void removeTab(Tab tab) {
        tabs.remove(tab);
        group.remove(tab.pill);
        strip.remove(tab.pill);
        if (reusable == tab) {
            reusable = null;
        }
        if (front == tab) {
            front = null;
        }
        for (Tab each : tabs) {
            if (each.opener == tab) {
                each.opener = null;
            }
        }
    }

    /** Der Knoten {@code key} ist weg (gelöscht, Verbindung neu gelesen): sein Reiter schließt. */
    void forget(String key) {
        Tab tab = find(key);
        if (tab != null) {
            close(tab);
        }
    }

    private void remember() {
        if (front != null && front.key != null) {
            front.view = owner.view();
        }
    }

    private void select(Tab tab) {
        front = tab;
        tab.pill.setSelected(true);
        strip.reveal(tab.pill);
    }

    private void label(Tab tab, String title) {
        tab.title = title;
        strip.label(tab.pill, title, EMPTY);
    }

    private Tab find(String key) {
        for (Tab tab : tabs) {
            if (key.equals(tab.key)) {
                return tab;
            }
        }
        return null;
    }

    /** Der vordere Reiter; {@code null} ohne. */
    Tab front() {
        return front;
    }

    /** Der wiederverwendbare Reiter; {@code null}, wenn der nächste Klick einen neuen öffnet. */
    Tab reusable() {
        return reusable;
    }

    /** Alle Reiter von links nach rechts. */
    List<Tab> tabs() {
        return List.copyOf(tabs);
    }

    /** Für Tests: „+“. */
    void plus() {
        strip.plusButton().doClick();
    }
}
