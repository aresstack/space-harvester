package com.aresstack.spaceharvester.app.ui.controls;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Eine Seitenleiste aus Reitern ({@link SideViews}): je Reiter ein Kopf (Überschrift, Filter) über seinem Inhalt,
 * gezeigt wird immer einer. Die Reiter stehen als Symbole in der Knopfleiste auf dem Trenner der Leiste; als Kugel
 * herausgezogen steht ein Reiter mit Kopf und Inhalt in seinem eigenen Bereich. Der erste Reiter ist die Leiste selbst
 * und bleibt in ihr. Unten steht, was der Besitzer als Fußleiste mitgibt ({@link #foot}).
 */
public final class SideCards extends JPanel implements SideViews {

    private static final int GAP = 6;

    private final String kind;
    private final CardLayout cards = new CardLayout();
    private final JPanel stage = new JPanel(cards);
    private final CardLayout headCards = new ShownCardLayout();
    private final JPanel heads = new JPanel(headCards);
    private final Map<String, View> views = new LinkedHashMap<>();
    private final Map<String, JComponent> headOf = new LinkedHashMap<>();
    private final Map<String, JComponent> contentOf = new LinkedHashMap<>();
    /** Die eigenen Bereiche herausgezogener Reiter; es gibt einen erst, wenn sein Reiter zum ersten Mal Kugel wird. */
    private final Map<String, JPanel> areas = new LinkedHashMap<>();
    private final Set<String> out = new HashSet<>();
    private Predicate<String> offered = name -> true;
    private Runnable viewsChanged = () -> { };
    private Runnable shownChanged = () -> { };
    private java.util.function.Consumer<String> needed = name -> { };
    private String home;
    private String shown;

    /** @param kind die Art der Leiste ({@link SideViews#kind}) */
    public SideCards(String kind) {
        super(new BorderLayout(0, GAP));
        this.kind = kind;
        setOpaque(false);
        heads.setOpaque(false);
        stage.setOpaque(false);
        add(heads, BorderLayout.NORTH);
        add(stage, BorderLayout.CENTER);
    }

    /** Ein weiterer Reiter; der erste ist der der Leiste selbst. */
    public SideCards card(View view, JComponent head, JComponent content) {
        String name = view.name();
        if (home == null) {
            home = name;
            shown = name;
        }
        views.put(name, view);
        headOf.put(name, head);
        contentOf.put(name, content);
        heads.add(head, name);
        stage.add(content, name);
        return this;
    }

    /** Die Fußleiste der Leiste. */
    public SideCards foot(JComponent foot) {
        add(foot, BorderLayout.SOUTH);
        return this;
    }

    /** Welche Reiter es gerade gibt; nach einer Änderung {@link #offersChanged()} rufen. */
    public void offer(Predicate<String> rule) {
        offered = rule;
    }

    /** Ein Reiter kam dazu oder entfiel ({@link #offer}). */
    public void offersChanged() {
        viewsChanged.run();
    }

    /** Meldet jeden Wechsel des gezeigten Reiters, auch den durch den Besitzer selbst. */
    public void onShown(Runnable listener) {
        shownChanged = listener;
    }

    /**
     * Meldet, wenn der Inhalt eines Reiters gebraucht wird: Er wird in der Leiste gezeigt oder steht als Kugel für
     * sich (etwa um eine Liste erst dann zu laden).
     */
    public void onNeeded(java.util.function.Consumer<String> listener) {
        needed = listener;
    }

    /** Der Reiter der Leiste selbst. */
    public String home() {
        return home;
    }

    @Override
    public String kind() {
        return kind;
    }

    @Override
    public List<View> views() {
        return List.copyOf(views.values());
    }

    @Override
    public boolean offered(String name) {
        return offered.test(name);
    }

    @Override
    public String shown() {
        return shown;
    }

    @Override
    public void show(String name) {
        if (!views.containsKey(name) || out.contains(name)) {
            return;
        }
        boolean other = !name.equals(shown);
        shown = name;
        cards.show(stage, name);
        headCards.show(heads, name);
        heads.revalidate();
        needed.accept(name);
        shownChanged.run();
        if (other) {
            viewsChanged.run();
        }
    }

    @Override
    public JComponent area(String name) {
        return areas.computeIfAbsent(name, key -> {
            JPanel area = new JPanel(new BorderLayout(0, GAP));
            area.setOpaque(false);
            area.setBorder(getBorder());
            return area;
        });
    }

    @Override
    public void standalone(String name, boolean standalone) {
        View view = views.get(name);
        if (view == null || view.fixed() || out.contains(name) == standalone) {
            return;
        }
        JComponent head = headOf.get(name);
        JComponent content = contentOf.get(name);
        JComponent area = area(name);
        if (standalone) {
            out.add(name);
            heads.remove(head);
            stage.remove(content);
            head.setVisible(true);
            content.setVisible(true);
            area.add(head, BorderLayout.NORTH);
            area.add(content, BorderLayout.CENTER);
            needed.accept(name);
            if (name.equals(shown)) {
                show(home);
            }
        } else {
            out.remove(name);
            area.remove(head);
            area.remove(content);
            heads.add(head, name);
            stage.add(content, name);
            // Die Karten zeigen weiter den gewählten Reiter, nicht den eben zurückgekehrten.
            cards.show(stage, shown);
            headCards.show(heads, shown);
        }
        for (JComponent changed : new JComponent[] {heads, stage, area}) {
            changed.revalidate();
            changed.repaint();
        }
    }

    @Override
    public void onViews(Runnable changed) {
        viewsChanged = changed == null ? () -> { } : changed;
    }

    /**
     * Die Köpfe sind so hoch wie der gezeigte. Ein {@link CardLayout} misst den höchsten aller Köpfe: Unter einem Kopf
     * ohne Filterfeld (etwa „Diagramm“) blieb so die Höhe des Filterfelds der anderen Reiter leer stehen (Angelo
     * 30.11.2026: „oben ganz viel Luft“).
     */
    private static final class ShownCardLayout extends CardLayout {

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            synchronized (parent.getTreeLock()) {
                Insets insets = parent.getInsets();
                Dimension size = new Dimension();
                for (Component each : parent.getComponents()) {
                    if (each.isVisible()) {
                        size = each.getPreferredSize();
                        break;
                    }
                }
                return new Dimension(size.width + insets.left + insets.right + 2 * getHgap(),
                        size.height + insets.top + insets.bottom + 2 * getVgap());
            }
        }
    }
}
