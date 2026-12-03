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
 *
 * <p>Suchen sind Reiter derselben Zeile (ADR 0053 §4, vorher eine eigene Zeile der Suche): nie wiederverwendbar, nie
 * überschrieben, ohne Stecknadel; jede Suche, die der Benutzer startet, öffnet einen neuen Suchreiter vorn
 * ({@link #beforeSearch}). Einen leeren Suchreiter gibt es nicht. Ihr Stand ist der der einen Suchansicht, die die Mitte
 * zeigt, solange ein Suchreiter vorn steht; im Hintergrund behält ein Suchreiter ihn geparkt. Die Seite darunter bleibt
 * in der Seitenansicht stehen ({@link #beneath}); öffnet etwas eine Seite, kommt ihr Reiter wieder nach vorn.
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

    /** Beschriftung eines Suchreiters, solange seine Suche noch keinen Titel hat. */
    static final String SEARCHING = "Suche";
    /** Liest den Stand der Suchansicht, bevor ein anderer Reiter nach vorn kommt; {@code null}: noch keine Suche. */
    private java.util.function.Supplier<Object> searchPark = () -> null;
    /** Zeigt den Stand einer Suche in der Suchansicht; {@code null} leert sie. */
    private java.util.function.Consumer<Object> searchShow = state -> { };
    /** Meldet, ob jetzt ein Suchreiter vorn steht (die Mitte zeigt dann die Trefferliste). */
    private java.util.function.Consumer<Boolean> searchFront = front -> { };
    /** Der Seitenreiter, dessen Stand die Seitenansicht zeigt, solange ein Suchreiter vorn steht. */
    private Tab beneath;
    /**
     * Der Suchreiter, dessen Stand die Suchansicht gerade trägt: der vordere oder, solange eine Seite vorn steht, der
     * zuletzt vordere. Seine Suche läuft weiter wie früher die Suche im eigenen Bereich; geparkt ({@link Tab#found})
     * wird sie erst, wenn ein anderer Suchreiter nach vorn kommt.
     */
    private Tab live;

    /** Ein Reiter: im Hintergrund mit dem gemerkten Stand, vorn steht sein Stand in der Seitenansicht selbst. */
    private static final class Tab {
        final ClosableTab pill;
        /** Ein Suchreiter ({@link #found}) statt eines Seitenreiters ({@link #parked}). */
        final boolean search;
        PageDetailPanel.TabState parked;
        /** Der geparkte Stand der Suche eines Suchreiters im Hintergrund; vorn steht er in der Suchansicht. */
        Object found;
        /**
         * Der Reiter, aus dessen Link dieser entstand ({@link #openFromLink}); „Zurück“ dorthin schließt diesen. Nur bis
         * zum ersten Umschalten (Angelo 02.12.2026: gegen Verklicken, nicht dauerhaft); danach {@code null}.
         */
        Tab opener;
        /** Wo der Ausgangsreiter beim Öffnen des Links stand: der Schritt im Verlauf, den „Zurück“ dann nimmt. */
        PageDetailPanel.Place openerPlace;

        Tab(ClosableTab pill, boolean search) {
            this.pill = pill;
            this.search = search;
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
     * Die Suchansicht, deren Suchen als Reiter in dieser Zeile stehen (ADR 0053 §4): ihr Stand zum Parken und Zeigen,
     * wie bisher in der eigenen Reiterzeile der Suche.
     *
     * @param park  der Stand der gezeigten Suche, {@code null} ohne
     * @param show  zeigt einen geparkten Stand; {@code null} leert die Suchansicht
     * @param frontChanged ob jetzt ein Suchreiter vorn steht
     */
    @SuppressWarnings("unchecked")
    <S> SearchTabHost<S> searches(java.util.function.Supplier<S> park, java.util.function.Consumer<S> show,
                                  java.util.function.Consumer<Boolean> frontChanged) {
        searchPark = park::get;
        searchShow = state -> show.accept((S) state);
        searchFront = Objects.requireNonNull(frontChanged, "frontChanged");
        return new SearchTabHost<>() {
            @Override
            public void beforeSearch() {
                ReaderTabs.this.beforeSearch();
            }

            @Override
            public boolean select(java.util.function.Predicate<S> matches) {
                return selectSearch(state -> matches.test((S) state));
            }

            @Override
            public void showShown() {
                if (live != null && live != front && tabs.contains(live)) {
                    bringToFront(live);
                } else if (searchInFront()) {
                    // Schon vorn, aber vielleicht nicht zu sehen (etwa unter den Einstellungen): die Mitte zeigt sie.
                    searchFront.accept(true);
                }
            }

            @Override
            public void titled(String title) {
                if (front != null && front.search) {
                    label(front, title == null || title.isBlank() ? null : title);
                }
            }
        };
    }

    /** Ob gerade ein Suchreiter vorn steht. */
    boolean searchInFront() {
        return front != null && front.search;
    }

    /**
     * Vor einer Suche, die der Benutzer startet: Ein neuer Suchreiter kommt nach vorn, in dem sie läuft; was vorn stand
     * (eine Seite oder eine andere Suche), bleibt in seinem Reiter. Ein Suchreiter vorn, der noch keine Suche zeigt, nimmt
     * sie selbst auf.
     */
    void beforeSearch() {
        if (front != null && front.search && searchPark.get() == null) {
            searchFront.accept(true);
            return;
        }
        Tab tab = addSearch();
        bringToFront(tab);
    }

    /** Holt den Suchreiter nach vorn, dessen Stand {@code matches} erfüllt; der vordere zählt mit. */
    private boolean selectSearch(java.util.function.Predicate<Object> matches) {
        if (front != null && front.search) {
            Object current = searchPark.get();
            if (current != null && matches.test(current)) {
                return true;
            }
        }
        for (Tab tab : tabs) {
            Object state = tab == live ? searchPark.get() : tab.found;
            if (tab != front && tab.search && state != null && matches.test(state)) {
                bringToFront(tab);
                return true;
            }
        }
        return false;
    }

    /**
     * Holt den Suchreiter nach vorn, der zuletzt vorn stand. Bis Schritt 3b (ADR 0053) gibt es noch den Knopf „Suche“:
     * Ohne Suchreiter öffnet er einen, den die nächste Suche übernimmt ({@link #beforeSearch}).
     *
     * @return ob jetzt ein Suchreiter vorn steht
     */
    boolean showSearch() {
        if (searchInFront()) {
            return true;
        }
        if (live != null && tabs.contains(live)) {
            bringToFront(live);
            return true;
        }
        for (int i = tabs.size() - 1; i >= 0; i--) {
            if (tabs.get(i).search) {
                bringToFront(tabs.get(i));
                return true;
            }
        }
        bringToFront(addSearch());
        return true;
    }

    /**
     * Etwas öffnet eine Seite oder ein Artefakt, während ein Suchreiter vorn steht: Der Suchreiter bleibt mit seinem
     * Stand stehen, und der Seitenreiter darunter kommt nach vorn, ohne neu zu laden (die Seitenansicht zeigt ihn noch);
     * gibt es keinen, ein neuer, leerer.
     */
    void leaveSearch() {
        if (front == null || !front.search) {
            return;
        }
        Tab page = beneath != null && tabs.contains(beneath) ? beneath : null;
        beneath = null;
        if (page == null) {
            page = add();
            if (reusable == null) {
                reusable = page;
            }
            pins();
            detail.clearQuietly();
        }
        page.parked = null;
        front = page;
        page.pill.setSelected(true);
        reveal(page);
        markBack();
        searchFront.accept(false);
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

    /**
     * Schließt den Reiter, dessen Stand die Seitenansicht zeigt (etwa weil sein Artefakt gelöscht wurde): den vorderen,
     * oder bei einem Suchreiter vorn den Seitenreiter darunter; die Suche bleibt.
     */
    void closeFront() {
        Tab shown = front != null && front.search ? beneath : front;
        if (shown != null) {
            close(shown);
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
        if (front != null && front.search) {
            // Vorn steht eine Suche: Sie bleibt stehen, die Seite öffnet in einem Seitenreiter.
            leaveSearch();
            takeOver();
            return true;
        }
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
            if (!tab.search) {
                tab.pill.setPinned(tab != reusable);
            }
        }
    }

    /**
     * Ein leerer Reiter vorn für etwas Neues: der vordere, wenn er schon leer ist, sonst ein neuer. Hat ein Rechtsklick
     * im Baum die Mitte beim Auswählen geleert, bleibt die vorige Seite dabei in ihrem Reiter.
     */
    void freshTab() {
        if (front != null && front.search) {
            leaveSearch();
        }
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

    /** Ein neuer Suchreiter am Ende der Zeile: ohne Stecknadel, mit der Lupe. */
    private Tab addSearch() {
        Tab[] holder = new Tab[1];
        ClosableTab pill = new ClosableTab(com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons.magnifier(),
                SEARCHING, SEARCHING, CLOSE, () -> close(holder[0]));
        Tab tab = new Tab(pill, true);
        holder[0] = tab;
        pill.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        pill.addActionListener(e -> bringToFront(tab));
        pill.setComponentPopupMenu(menu(tab));
        group.add(pill);
        tabs.add(tab);
        strip.add(pill);
        return tab;
    }

    private Tab add() {
        Tab[] holder = new Tab[1];
        ClosableTab pill = new ClosableTab(null, EMPTY, EMPTY, CLOSE, () -> close(holder[0]));
        Tab tab = new Tab(pill, false);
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
        Tab leaving = front;
        if (leaving != null && !leaving.search) {
            leaving.parked = detail.captureTab();
            forgetOpener(leaving, leaving.parked);
        }
        front = tab;
        tab.pill.setSelected(true);
        reveal(tab);
        if (tab.search) {
            // Die Seitenansicht behält die Seite des verlassenen Seitenreiters; die Mitte zeigt die Suche.
            if (leaving != null && !leaving.search) {
                beneath = leaving;
            }
            if (tab != live) {
                // Ohne tragenden Suchreiter ist die Suchansicht leer (Schließen leert sie): nichts zu parken oder zu
                // leeren, wenn der neue Reiter noch keine Suche hat.
                boolean empty = live == null || !tabs.contains(live);
                if (!empty) {
                    live.found = searchPark.get();
                }
                live = tab;
                Object found = tab.found;
                tab.found = null;
                if (found != null || !empty) {
                    searchShow.accept(found);
                }
            }
            markBack();
            searchFront.accept(true);
            return;
        }
        if (leaving != null && leaving.search) {
            beneath = null;
        }
        // Erst die Mitte zurück auf die Seitenansicht, dann die Seite: sonst zählt der Verlauf ihren Besuch nicht.
        if (leaving != null && leaving.search) {
            searchFront.accept(false);
        }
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
        if (tab.search && tab == front) {
            // Der Suchreiter geht, die Seite darunter kommt nach vorn; ist er der letzte, ein leerer Seitenreiter
            // (einen leeren Suchreiter gibt es nicht).
            leaveSearch();
            index = tabs.indexOf(tab);
        }
        if (tab == live) {
            // Die Suchansicht trägt die Suche dieses Reiters: Sie geht mit.
            live = null;
            searchShow.accept(null);
        }
        if (tab == beneath) {
            // Die Seitenansicht zeigt den Stand dieses Reiters unter der Suche: Er geht mit.
            beneath = null;
            detail.clearQuietly();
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
        Tab page = front != null && front.search ? beneath : front;
        if (page != null) {
            label(page, title);
        }
    }

    private void label(Tab tab, String title) {
        strip.label(tab.pill, title, tab.search ? SEARCHING : EMPTY);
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
