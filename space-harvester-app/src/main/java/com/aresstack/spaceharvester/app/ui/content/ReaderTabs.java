package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.enterpriseai.ui.comic.control.ComposerToggleButton;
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

/**
 * Die Reiter der Leseansicht (Angelo 30.11.2026): mehrere Seiten offen wie die Reiter im Command Deck, derselbe
 * Reiter ({@link ClosableTab}, Kreuz und Mittelklick schließen) in einer Zeile unter dem Kopf, rechts davon „+“ für
 * einen neuen, leeren Reiter wie „Neue Verbindung“ im Command Deck.
 *
 * <p>Vorn steht immer genau ein Reiter; nur auf ihn beziehen sich Kopf, Stern, Baum, Bereichsanzeige und Chat, wie
 * bisher auf die eine geöffnete Seite. Die übrigen behalten im Hintergrund ihre geladene Seite
 * ({@link PageDetailPanel.TabState}); der Wechsel zeigt sie ohne neues Laden und steuert dabei alles mit, was beim
 * Öffnen einer Seite geschieht ({@link PageDetailPanel#restoreTab}).
 *
 * <p>Genau ein Reiter ist der wiederverwendbare (Angelo 02.12.2026); jeder andere ist angepinnt und zeigt das an
 * seiner Stecknadel ({@link ClosableTab#pinnable}). Ein gewöhnlicher Klick öffnet im wiederverwendbaren Reiter und
 * holt ihn dafür nach vorn, auch wenn gerade ein angepinnter vorn steht; gibt es keinen, weil er angepinnt wurde
 * oder geschlossen ist, öffnet der Klick einen neuen Reiter, der der neue wiederverwendbare wird
 * ({@link #takeOver}). Ein Reiter aus „In neuem Reiter öffnen“ (Kontextmenü im Baum, Mittelklick im Baum,
 * Chat-Werkzeug „In der Leseansicht öffnen“) ist angepinnt. „+“ öffnet einen leeren Reiter, der der wiederverwendbare
 * wird; der bisherige bleibt dann angepinnt stehen. Die Stecknadel löst einen Reiter; er wird der wiederverwendbare,
 * und ein bisher wiederverwendbarer, leerer Reiter verschwindet. Steht die Seite schon in einem anderen Reiter, kommt
 * dieser nach vorn.
 */
final class ReaderTabs {

    /** Beschriftung eines Reiters ohne Seite. */
    static final String EMPTY = "Neuer Reiter";
    /** So viele Zeichen des Titels stehen im Reiter, wie bei den Dokumentreitern des Command Deck. */
    static final int MAX_LABEL = TabStrip.MAX_LABEL;
    static final String CLOSE = "Reiter schließen (auch Mittelklick auf den Reiter)";
    static final String PIN = "Anpinnen: Der Reiter bleibt stehen, die nächste Seite öffnet in einem neuen Reiter";
    static final String UNPIN = "Angepinnt. Lösen: Der Reiter wird wiederverwendet";
    private final PageDetailPanel detail;
    /** Die Zeile selbst, dieselbe wie die der Suche. */
    private final TabStrip strip;
    private final ButtonGroup group = new ButtonGroup();
    private final List<Tab> tabs = new ArrayList<>();
    private Tab front;
    /** Der eine Reiter, in dem gewöhnliche Klicks öffnen; {@code null}: der nächste Klick öffnet einen neuen. */
    private Tab reusable;
    /** Gerade öffnet etwas in einem eigenen Reiter ({@link #openPinned}): Der darf nicht weitergeben. */
    private boolean openingPinned;
    /** Der vordere Reiter ist jetzt leer: Bereichsanzeige und Chat gelten wieder der Auswahl links. */
    private Runnable emptied = () -> { };
    /** Ein Reiter aus einem Link vergisst sein Elternteil: Der Schritt dorthin verschwindet aus dem Verlauf. */
    private java.util.function.BiConsumer<PageDetailPanel.Place, PageDetailPanel.Place> forgetStep = (from, to) -> { };

    /** Ein Reiter: im Hintergrund mit dem gemerkten Stand, vorn steht sein Stand in der Seitenansicht selbst. */
    private static final class Tab {
        final ClosableTab pill;
        PageDetailPanel.TabState parked;
        /**
         * Der Reiter, aus dessen Link dieser entstand ({@link #openFromLink}); „Zurück“ dorthin schließt diesen. Nur bis
         * zum ersten Umschalten (Angelo 02.12.2026: gegen Verklicken, nicht dauerhaft); danach {@code null}.
         */
        Tab opener;
        /** Wo der Ausgangsreiter beim Öffnen des Links stand: der Schritt im Verlauf, den „Zurück“ dann nimmt. */
        PageDetailPanel.Place openerPlace;

        Tab(ClosableTab pill) {
            this.pill = pill;
        }
    }

    ReaderTabs(PageDetailPanel detail) {
        this.detail = Objects.requireNonNull(detail, "detail");
        strip = new TabStrip("Neuer Reiter", this::newTab);
        front = add();
        front.pill.setSelected(true);
        reusable = front;
        pins();
        detail.tabSwitch(this::select);
        detail.artifactSwitch(this::selectArtifact);
        detail.tabTakeOver(this::takeOver);
        detail.onTitle(this::titled);
    }

    JComponent component() {
        return strip.component();
    }

    /** Wer erfährt, dass der vordere Reiter leer ist (neuer Reiter, letzter geschlossen). */
    void onEmptied(Runnable listener) {
        emptied = Objects.requireNonNull(listener, "listener");
    }

    void onForgetStep(java.util.function.BiConsumer<PageDetailPanel.Place, PageDetailPanel.Place> listener) {
        forgetStep = Objects.requireNonNull(listener, "listener");
    }

    /**
     * „+“: ein neuer, leerer Reiter vorn; er ist der wiederverwendbare, die nächste geöffnete Seite erscheint darin.
     * Der bisher wiederverwendbare bleibt angepinnt stehen.
     */
    void newTab() {
        Tab tab = add();
        reusable = tab;
        pins();
        bringToFront(tab);
    }

    /**
     * Öffnet eine Seite in einem eigenen, angepinnten Reiter: Steht sie schon in einem, kommt dieser nach vorn und
     * wird angepinnt; sonst ein neuer Reiter vorn, in dem sie lädt. Ist der vordere Reiter leer, nimmt er sie auf.
     */
    void openInNewTab(String sourceId, String pageId) {
        if (detail.showsPage(sourceId, pageId) || select(sourceId, pageId)) {
            pinFront();
            return;
        }
        openPinned(() -> detail.load(sourceId, pageId, false));
    }

    /**
     * Ein Link in einer Seite oder Zusammenfassung auf eine andere Seite (Angelo 02.12.2026): wie „In neuem Reiter
     * öffnen“, der Ausgangsreiter bleibt stehen. Führt „Zurück“ aus dem neuen Reiter wieder zum Ausgangsreiter, schließt
     * sich der neue ({@link #select}), aber nur gleich nach dem Öffnen: Wurde seitdem umgeschaltet, ist es ein
     * gewöhnliches „Zurück“.
     */
    void openFromLink(String sourceId, String pageId) {
        Tab from = front;
        PageDetailPanel.Place fromPlace = detail.currentHistoryPlace().orElse(null);
        openInNewTab(sourceId, pageId);
        if (front != from && front != null && from != null && tabs.contains(from)) {
            front.opener = from;
            front.openerPlace = fromPlace;
        }
        markBack();
    }

    /**
     * Ein gewöhnlicher Klick auf ein Artefakt (ADR 0053 §2), wie ein Klick im Baum: Steht es schon in einem Reiter,
     * kommt dieser nach vorn; sonst öffnet es im wiederverwendbaren Reiter (ein angepinnter vorn bleibt stehen).
     */
    void openArtifact(String projectId, String artifactId) {
        if (detail.showsArtifact(projectId, artifactId) || selectArtifact(projectId, artifactId)) {
            return;
        }
        detail.showArtifact(projectId, artifactId);
    }

    /** „In neuem Reiter öffnen“ an einem Artefakt: wie bei einer Seite in einem eigenen, angepinnten Reiter. */
    void openArtifactInNewTab(String projectId, String artifactId) {
        if (detail.showsArtifact(projectId, artifactId) || selectArtifact(projectId, artifactId)) {
            pinFront();
            return;
        }
        openPinned(() -> detail.showArtifact(projectId, artifactId));
    }

    /** Steht das Artefakt in einem Reiter im Hintergrund, kommt er nach vorn. */
    private boolean selectArtifact(String projectId, String artifactId) {
        for (Tab tab : tabs) {
            PageDetailPanel.Place place = tab.parked == null ? null : tab.parked.where();
            if (tab != front && place != null && place.artifact() && place.pageId().equalsIgnoreCase(artifactId)
                    && java.util.Objects.equals(place.projectId(), projectId)) {
                bringToFront(tab);
                return true;
            }
        }
        return false;
    }

    /** Schließt den vorderen Reiter (etwa weil sein Artefakt gelöscht wurde). */
    void closeFront() {
        if (front != null) {
            close(front);
        }
    }

    /** Rot hinterlegt ist der Zurück-Knopf genau, solange „Zurück“ den vorderen Reiter schließt (Angelo 02.12.2026). */
    private void markBack() {
        detail.backClosesTab(front != null && front.opener != null);
    }

    /** Öffnet mit {@code open} etwas in einem eigenen Reiter vorn ({@link #freshTab}) und pinnt ihn an. */
    void openPinned(Runnable open) {
        freshTab();
        // Erst öffnen, dann anpinnen; der neue Reiter gibt das Öffnen nicht an den wiederverwendbaren weiter.
        openingPinned = true;
        try {
            open.run();
        } finally {
            openingPinned = false;
        }
        pinFront();
    }

    private void pinFront() {
        if (front != null && front == reusable) {
            reusable = null;
            pins();
        }
    }

    /**
     * Vor dem Öffnen von etwas anderem im vorderen Reiter ({@link PageDetailPanel}): Ist er angepinnt, behält er seinen
     * Stand im Hintergrund, und der wiederverwendbare Reiter kommt nach vorn, ohne seinen alten Stand erst zu zeigen;
     * fehlt er, ist es ein neuer. Ein angepinnter, leerer Reiter wird selbst der wiederverwendbare.
     *
     * @return ob jetzt ein anderer Reiter vorn steht
     */
    boolean takeOver() {
        if (front == null || front == reusable || openingPinned) {
            return false;
        }
        PageDetailPanel.TabState state = detail.captureTab();
        if (state == null) {
            // Eine Auswahl links hat die Mitte geleert: Das Gezeigte gehört trotzdem dem angepinnten Reiter.
            state = detail.takeCleared();
        }
        if (state == null || state.where() == null) {
            reusable = front;
            pins();
            return false;
        }
        front.parked = state;
        forgetOpener(front, state);
        label(front, state.where().title());
        Tab target = reusable;
        if (target == null) {
            target = add();
            reusable = target;
        }
        target.parked = null;
        front = target;
        target.pill.setSelected(true);
        reveal(target);
        pins();
        markBack();
        return true;
    }

    /**
     * Der Reiter verliert den Fokus (Angelo 02.12.2026): Stammt er aus einem Link, vergisst er sein Elternteil, und der
     * Schritt dorthin verschwindet aus dem Verlauf; „Zurück“ schließt ihn danach nicht mehr und führt nicht dorthin.
     */
    private void forgetOpener(Tab tab, PageDetailPanel.TabState state) {
        if (tab.opener == null) {
            return;
        }
        PageDetailPanel.Place parent = tab.openerPlace;
        tab.opener = null;
        tab.openerPlace = null;
        if (parent != null && state != null && state.where() != null) {
            forgetStep.accept(parent, state.where());
        }
    }

    /**
     * Die Stecknadel eines Reiters: Der wiederverwendbare wird angepinnt; ein angepinnter wird der wiederverwendbare,
     * und ein bisher wiederverwendbarer, leerer Reiter verschwindet (es gibt genau einen).
     */
    private void togglePin(Tab tab) {
        if (tab == reusable) {
            reusable = null;
        } else {
            Tab before = reusable;
            reusable = tab;
            if (before != null && empty(before) && tabs.size() > 1) {
                close(before);
            }
        }
        pins();
    }

    private boolean empty(Tab tab) {
        PageDetailPanel.TabState state = tab == front ? detail.captureTab() : tab.parked;
        return state == null || state.where() == null;
    }

    /** Jede Stecknadel zeigt: angepinnt ist jeder Reiter außer dem wiederverwendbaren. */
    private void pins() {
        for (Tab tab : tabs) {
            tab.pill.setPinned(tab != reusable);
        }
    }

    /**
     * Ein leerer Reiter vorn für etwas Neues: der vordere, wenn er schon leer ist, sonst ein neuer. Hat ein Rechtsklick
     * im Baum die Mitte beim Auswählen geleert, bleibt die vorige Seite dabei in ihrem Reiter.
     */
    void freshTab() {
        if (detail.captureTab() != null) {
            bringToFront(add());
        } else {
            // Ein Rechtsklick im Baum hat die Mitte beim Auswählen geleert: Die vorige Seite bleibt in ihrem Reiter.
            PageDetailPanel.TabState cleared = detail.takeCleared();
            if (cleared != null) {
                Tab kept = front;
                kept.parked = cleared;
                label(kept, cleared.where().title());
                Tab tab = add();
                front = tab;
                tab.pill.setSelected(true);
                reveal(tab);
                pins();
            }
        }
    }

    /** Steht die Seite in einem Reiter im Hintergrund, kommt er nach vorn ({@link PageDetailPanel.TabSwitch}). */
    boolean select(String sourceId, String pageId) {
        for (Tab tab : tabs) {
            if (tab != front && tab.parked != null && tab.parked.where() != null && tab.parked.where().page()
                    && tab.parked.where().sourceId().equals(sourceId) && tab.parked.where().pageId().equals(pageId)) {
                Tab left = front;
                boolean back = left != null && left.opener == tab && detail.historyNavigating();
                if (back) {
                    // Der besondere erste Schritt: Er schließt den Reiter, das Elternteil bleibt im Verlauf.
                    left.opener = null;
                    left.openerPlace = null;
                }
                bringToFront(tab);
                if (back) {
                    // „Zurück“ aus einem Reiter, den ein Link geöffnet hat, in seinen Ausgangsreiter: Er schließt sich.
                    close(left);
                }
                return true;
            }
        }
        return false;
    }

    private Tab add() {
        Tab[] holder = new Tab[1];
        ClosableTab pill = new ClosableTab(null, EMPTY, EMPTY, CLOSE, () -> close(holder[0]));
        Tab tab = new Tab(pill);
        holder[0] = tab;
        pill.pinnable(PIN, UNPIN, () -> togglePin(tab));
        pill.setPinned(true);
        pill.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        pill.addActionListener(e -> bringToFront(tab));
        pill.setComponentPopupMenu(menu(tab));
        group.add(pill);
        tabs.add(tab);
        strip.add(pill);
        return tab;
    }

    /** Wie das Kontextmenü eines Dokumentreiters im Command Deck: Schließen, Andere schließen. */
    private JPopupMenu menu(Tab tab) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem close = new JMenuItem("Schließen");
        close.addActionListener(e -> close(tab));
        JMenuItem others = new JMenuItem("Andere schließen");
        others.addActionListener(e -> closeOthers(tab));
        menu.add(close);
        menu.add(others);
        return menu;
    }

    /** Stellt {@code tab} nach vorn: der bisherige behält seinen Stand, der neue zeigt seinen ohne neues Laden. */
    private void bringToFront(Tab tab) {
        if (tab == front) {
            tab.pill.setSelected(true);
            markBack();
            return;
        }
        if (front != null) {
            front.parked = detail.captureTab();
            forgetOpener(front, front.parked);
        }
        front = tab;
        tab.pill.setSelected(true);
        reveal(tab);
        PageDetailPanel.TabState state = tab.parked;
        tab.parked = null;
        detail.restoreTab(state);
        markBack();
        if (state == null || state.where() == null) {
            label(tab, null);
            emptied.run();
        }
    }

    /** Schließt einen Reiter; der letzte bleibt als leerer Reiter stehen. */
    void close(Tab tab) {
        int index = tabs.indexOf(tab);
        if (index < 0) {
            return;
        }
        if (tabs.size() == 1) {
            tab.parked = null;
            detail.clearQuietly();
            label(tab, null);
            reusable = tab;
            pins();
            emptied.run();
            return;
        }
        if (tab == reusable) {
            reusable = null;
        }
        for (Tab each : tabs) {
            if (each.opener == tab) {
                each.opener = null;
                each.openerPlace = null;
            }
        }
        tabs.remove(index);
        group.remove(tab.pill);
        strip.remove(tab.pill);
        tab.parked = null;
        if (tab == front) {
            front = null;
            bringToFront(tabs.get(Math.min(index, tabs.size() - 1)));
        }
        markBack();
    }

    /** Rollt die Reiterzeile so, dass der Reiter ganz zu sehen ist. */
    private void reveal(Tab tab) {
        strip.reveal(tab.pill);
    }

    private void closeOthers(Tab keep) {
        for (Tab tab : List.copyOf(tabs)) {
            if (tab != keep) {
                close(tab);
            }
        }
        bringToFront(keep);
    }

    /** Der Titel im Kopf hat sich geändert: der vordere Reiter trägt ihn. */
    private void titled(String title) {
        if (front != null) {
            label(front, title);
        }
    }

    private void label(Tab tab, String title) {
        strip.label(tab.pill, title, EMPTY);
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

    int reusableIndex() {
        return tabs.indexOf(reusable);
    }

    ClosableTab pill(int index) {
        return tabs.get(index).pill;
    }

    ComposerToggleButton newTabButton() {
        return strip.plusButton();
    }
}
