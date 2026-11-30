package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.enterpriseai.ui.comic.control.ComposerToggleButton;
import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.controls.ClosableTab;
import com.aresstack.spaceharvester.app.ui.deck.DeckBars;

import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import java.awt.FlowLayout;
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
 * <p>Geöffnet wird wie bisher im vorderen Reiter. Steht die Seite schon in einem anderen Reiter, kommt dieser nach
 * vorn. Einen weiteren Reiter öffnen „+“, „In neuem Reiter öffnen“ (Kontextmenü im Baum), der Mittelklick im Baum und
 * das Chat-Werkzeug „In der Leseansicht öffnen“.
 */
final class ReaderTabs {

    /** Beschriftung eines Reiters ohne Seite. */
    static final String EMPTY = "Neuer Reiter";
    /** So viele Zeichen des Titels stehen im Reiter, wie bei den Dokumentreitern des Command Deck. */
    static final int MAX_LABEL = 28;
    static final String CLOSE = "Reiter schließen (auch Mittelklick auf den Reiter)";
    /** Seitenabstand wie in den Kopfleisten des Command Deck. */
    private static final int SIDE = 12;
    /** Pixel je Raste des Mausrads beim Rollen der Reiterzeile, als Vielfaches der Schrittweite. */
    private static final int WHEEL_STEP = 24;

    private final PageDetailPanel detail;
    private final JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final javax.swing.JScrollPane scroller = Comic.scroll(row);
    private final ButtonGroup group = new ButtonGroup();
    private final ComposerToggleButton newTab;
    private final JPanel bar;
    private final List<Tab> tabs = new ArrayList<>();
    private Tab front;
    /** Der vordere Reiter ist jetzt leer: Bereichsanzeige und Chat gelten wieder der Auswahl links. */
    private Runnable emptied = () -> { };

    /** Ein Reiter: im Hintergrund mit dem gemerkten Stand, vorn steht sein Stand in der Seitenansicht selbst. */
    private static final class Tab {
        final ClosableTab pill;
        PageDetailPanel.TabState parked;

        Tab(ClosableTab pill) {
            this.pill = pill;
        }
    }

    ReaderTabs(PageDetailPanel detail) {
        this.detail = Objects.requireNonNull(detail, "detail");
        row.setOpaque(false);
        newTab = new ComposerToggleButton(ComposerIcons.plus(12), null, "Neuer Reiter");
        newTab.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        newTab.getAccessibleContext().setAccessibleName("Neuer Reiter");
        newTab.addActionListener(e -> {
            newTab.setSelected(false);
            newTab();
        });
        scroller.setVerticalScrollBarPolicy(javax.swing.ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER);
        scroller.setHorizontalScrollBarPolicy(javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroller.setBorder(javax.swing.BorderFactory.createEmptyBorder());
        scroller.setOpaque(false);
        scroller.getViewport().setOpaque(false);
        // Mehr Reiter als Platz: die Zeile rollt waagerecht (Mausrad), ohne Leiste; „+“ steht immer rechts daneben.
        scroller.addMouseWheelListener(event -> {
            javax.swing.JScrollBar bar = scroller.getHorizontalScrollBar();
            bar.setValue(bar.getValue() + event.getWheelRotation() * bar.getUnitIncrement() * WHEEL_STEP);
        });
        JPanel line = new JPanel(new java.awt.BorderLayout(4, 0));
        line.setOpaque(false);
        line.add(scroller, java.awt.BorderLayout.CENTER);
        JPanel plus = new JPanel(new java.awt.GridBagLayout());
        plus.setOpaque(false);
        plus.add(newTab);
        line.add(plus, java.awt.BorderLayout.EAST);
        bar = strip(line);
        front = add();
        front.pill.setSelected(true);
        detail.tabSwitch(this::select);
        detail.onTitle(this::titled);
    }

    JComponent component() {
        return bar;
    }

    /**
     * Die Leiste der Reiter direkt unter dem Kopf der Leseansicht, so hoch wie die Kopfleisten ({@link DeckBars#HEAD_HEIGHT})
     * und mit derselben Linie darunter. Keine zweite Kopfleiste: Die Linie unter den Köpfen links, in der Mitte und
     * rechts läuft weiter auf einer Höhe durch (Angelo 27.11.2026).
     */
    private static JPanel strip(JComponent row) {
        JPanel strip = new JPanel(new java.awt.GridBagLayout()) {
            @Override
            public java.awt.Dimension getPreferredSize() {
                return new java.awt.Dimension(super.getPreferredSize().width, DeckBars.HEAD_HEIGHT);
            }

            @Override
            public java.awt.Dimension getMinimumSize() {
                return new java.awt.Dimension(0, DeckBars.HEAD_HEIGHT);
            }
        };
        strip.setOpaque(false);
        strip.setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createMatteBorder(0, 0, 1, 0, Comic.LINE),
                javax.swing.BorderFactory.createEmptyBorder(0, SIDE, 0, SIDE)));
        java.awt.GridBagConstraints fill = new java.awt.GridBagConstraints();
        fill.weightx = 1;
        fill.fill = java.awt.GridBagConstraints.HORIZONTAL;
        fill.anchor = java.awt.GridBagConstraints.WEST;
        strip.add(row, fill);
        return strip;
    }

    /** Wer erfährt, dass der vordere Reiter leer ist (neuer Reiter, letzter geschlossen). */
    void onEmptied(Runnable listener) {
        emptied = Objects.requireNonNull(listener, "listener");
    }

    /** „+“: ein neuer, leerer Reiter vorn; die nächste geöffnete Seite erscheint darin. */
    void newTab() {
        Tab tab = add();
        bringToFront(tab);
    }

    /**
     * Öffnet eine Seite in einem eigenen Reiter: Steht sie schon in einem, kommt dieser nach vorn; sonst ein neuer
     * Reiter vorn, in dem sie lädt. Ist der vordere Reiter leer, nimmt er sie auf.
     */
    void openInNewTab(String sourceId, String pageId) {
        if (detail.showsPage(sourceId, pageId) || select(sourceId, pageId)) {
            return;
        }
        freshTab();
        detail.load(sourceId, pageId, false);
    }

    /**
     * Ein leerer Reiter vorn für etwas Neues: der vordere, wenn er schon leer ist, sonst ein neuer. Hat ein Rechtsklick
     * im Baum die Mitte beim Auswählen geleert, bleibt die vorige Seite dabei in ihrem Reiter.
     */
    void freshTab() {
        if (detail.captureTab() != null) {
            newTab();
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
            }
        }
    }

    /** Steht die Seite in einem Reiter im Hintergrund, kommt er nach vorn ({@link PageDetailPanel.TabSwitch}). */
    boolean select(String sourceId, String pageId) {
        for (Tab tab : tabs) {
            if (tab != front && tab.parked != null && tab.parked.where() != null && tab.parked.where().page()
                    && tab.parked.where().sourceId().equals(sourceId) && tab.parked.where().pageId().equals(pageId)) {
                bringToFront(tab);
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
        pill.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        pill.addActionListener(e -> bringToFront(tab));
        pill.setComponentPopupMenu(menu(tab));
        group.add(pill);
        tabs.add(tab);
        row.add(pill);
        row.revalidate();
        row.repaint();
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
            return;
        }
        if (front != null) {
            front.parked = detail.captureTab();
        }
        front = tab;
        tab.pill.setSelected(true);
        reveal(tab);
        PageDetailPanel.TabState state = tab.parked;
        tab.parked = null;
        detail.restoreTab(state);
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
            emptied.run();
            return;
        }
        tabs.remove(index);
        group.remove(tab.pill);
        row.remove(tab.pill);
        tab.parked = null;
        row.revalidate();
        row.repaint();
        if (tab == front) {
            front = null;
            bringToFront(tabs.get(Math.min(index, tabs.size() - 1)));
        }
    }

    /** Rollt die Reiterzeile so, dass der Reiter ganz zu sehen ist. */
    private void reveal(Tab tab) {
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (tab.pill.getParent() == row) {
                row.scrollRectToVisible(tab.pill.getBounds());
            }
        });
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
        String full = title == null || title.isBlank() ? EMPTY : title.strip();
        String shown = full.length() > MAX_LABEL ? full.substring(0, MAX_LABEL - 1).strip() + "…" : full;
        if (!shown.equals(tab.pill.getText())) {
            tab.pill.setText(shown);
            tab.pill.getAccessibleContext().setAccessibleName(full);
            row.revalidate();
            row.repaint();
        }
        tab.pill.setToolTipText(full);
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

    ComposerToggleButton newTabButton() {
        return newTab;
    }
}
