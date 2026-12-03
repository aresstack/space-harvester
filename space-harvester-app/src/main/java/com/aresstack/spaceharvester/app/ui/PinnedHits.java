package com.aresstack.spaceharvester.app.ui;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.Icon;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Cursor;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Abgesetzter Bereich über den Suchtreffern (Angelo, 23.11.2026): oben eine kleine Überschrift („Seite zur Adresse“,
 * „Vorgang zum Schlüssel“, „Seite zur Nummer“), darunter je Seite eine Zeile mit Titel und Ort. Ein Klick wählt die Zeile gelb und zeigt die
 * Seite im Baum, ein Doppelklick öffnet sie, wie bei den Treffern darunter. Ohne Seiten ausgeblendet. Nur auf dem EDT.
 *
 * <p>Rechts in jeder Zeile der Favoritenstern der Trefferliste (Angelo, 30.11.2026): Symbol, Klick und Rechtsklick
 * liefert die Suche, also dasselbe Verhalten wie dort. Links daneben ein Knopf, der mit einem Klick öffnet, was der
 * Doppelklick öffnet.
 */
final class PinnedHits extends JPanel {

    static final String ADDRESS = "Seite zur Adresse";
    /** Titeltreffer stehen seit 03.12.2026 fett vorn in der Trefferliste, nicht mehr hier (Angelo). */
    static final String TITLES = "Titeltreffer";
    static final String TICKET = "Vorgang zum Schlüssel";
    static final String PAGE_ID = "Seite zur Nummer";
    /** Derselbe Tooltip wie am Öffnen-Knopf des Änderungsprotokolls. */
    static final String OPEN_TIP = "Seite öffnen";

    private final JLabel caption = Comic.muted(" ");
    private final List<JPanel> rows = new ArrayList<>();
    private final List<JLabel> stars = new ArrayList<>();
    private final List<javax.swing.JButton> openers = new ArrayList<>();
    private List<SearchView.Hit> hits = List.of();
    private int selected = -1;
    private Consumer<SearchView.Hit> onSelect = hit -> { };
    private Consumer<SearchView.Hit> onOpen = hit -> { };
    private Function<SearchView.Hit, Icon> starIcon = hit -> null;
    private Consumer<SearchView.Hit> onStar = hit -> { };
    private Function<SearchView.Hit, JPopupMenu> starMenu = hit -> null;

    PinnedHits() {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setOpaque(true);
        setBackground(Comic.SURFACE);
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Comic.LINE, 1, true),
                BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        caption.setFont(Comic.semiBold(12f));
        caption.setAlignmentX(Component.LEFT_ALIGNMENT);
        setVisible(false);
    }

    void onSelect(Consumer<SearchView.Hit> listener) {
        onSelect = Objects.requireNonNull(listener, "listener");
    }

    void onOpen(Consumer<SearchView.Hit> listener) {
        onOpen = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Der Stern der Trefferliste: {@code icon} zeichnet ihn, {@code toggle} ist der Linksklick, {@code menu} das
     * Rechtsklick-Menü.
     */
    void star(Function<SearchView.Hit, Icon> icon, Consumer<SearchView.Hit> toggle,
              Function<SearchView.Hit, JPopupMenu> menu) {
        starIcon = Objects.requireNonNull(icon, "icon");
        onStar = Objects.requireNonNull(toggle, "toggle");
        starMenu = Objects.requireNonNull(menu, "menu");
        refreshStars();
    }

    /** Zeichnet die Sterne neu, etwa nachdem sich die Favoriten geändert haben. */
    void refreshStars() {
        for (int i = 0; i < stars.size(); i++) {
            stars.get(i).setIcon(starIcon.apply(hits.get(i)));
        }
    }

    void clear() {
        show(TITLES, List.of());
    }

    /** Zeigt {@code pages} unter {@code title}; leer blendet den Bereich aus. */
    void show(String title, List<SearchView.Hit> pages) {
        hits = List.copyOf(pages);
        selected = -1;
        removeAll();
        rows.clear();
        caption.setText(title);
        add(caption);
        stars.clear();
        openers.clear();
        for (int i = 0; i < hits.size(); i++) {
            SearchView.Hit hit = hits.get(i);
            int index = i;
            JLabel label = new JLabel(hit.title() + (hit.spaceKey() == null || hit.spaceKey().isBlank() ? ""
                    : "  ·  " + hit.spaceKey()));
            label.setFont(Comic.semiBold(14f));
            label.setForeground(Comic.INK);
            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.setBackground(Comic.YELLOW);
            row.setOpaque(false);
            row.setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.add(label, BorderLayout.CENTER);
            row.add(actions(hit, index), BorderLayout.EAST);
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
            com.aresstack.spaceharvester.app.ui.controls.Cursors.set(row, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            row.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    select(index);
                    if (e.getClickCount() == 2) {
                        onOpen.accept(hits.get(index));
                    }
                }
            });
            rows.add(row);
            add(row);
        }
        setVisible(!hits.isEmpty());
        revalidate();
        repaint();
    }

    /** Rechts in der Zeile: der Öffnen-Knopf, daneben der Stern. */
    private JPanel actions(SearchView.Hit hit, int index) {
        com.aresstack.spaceharvester.app.ui.controls.FlatIconButton open =
                new com.aresstack.spaceharvester.app.ui.controls.FlatIconButton(Glyph.EXPORT, OPEN_TIP);
        open.addActionListener(e -> {
            select(index);
            onOpen.accept(hit);
        });
        JLabel star = new JLabel(starIcon.apply(hit));
        star.setToolTipText(GroupMenu.STAR_TIP);
        star.setBackground(Comic.SURFACE);
        com.aresstack.spaceharvester.app.ui.controls.Cursors.set(star, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        star.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showStarMenu(hit, e);
                } else if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) {
                    onStar.accept(hit);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showStarMenu(hit, e);
                }
            }
        });
        stars.add(star);
        openers.add(open);
        JPanel actions = new JPanel();
        actions.setLayout(new BoxLayout(actions, BoxLayout.X_AXIS));
        actions.setOpaque(false);
        actions.add(open);
        actions.add(javax.swing.Box.createHorizontalStrut(4));
        actions.add(star);
        return actions;
    }

    private void showStarMenu(SearchView.Hit hit, MouseEvent e) {
        JPopupMenu menu = starMenu.apply(hit);
        if (menu != null) {
            menu.show(e.getComponent(), e.getX(), e.getY());
        }
    }

    /** Wählt die Zeile {@code index} gelb und meldet ihre Seite. */
    void select(int index) {
        mark(index);
        onSelect.accept(hits.get(index));
    }

    void clearSelection() {
        mark(-1);
    }

    private void mark(int index) {
        selected = index;
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).setOpaque(i == index);
            stars.get(i).setBackground(i == index ? Comic.YELLOW : Comic.SURFACE);
            rows.get(i).repaint();
        }
    }

    // ---- für Tests

    List<SearchView.Hit> hits() {
        return hits;
    }

    String caption() {
        return caption.getText();
    }

    int selectedIndex() {
        return selected;
    }

    JLabel starAt(int index) {
        return stars.get(index);
    }

    javax.swing.JButton openerAt(int index) {
        return openers.get(index);
    }
}
