package com.aresstack.spaceharvester.app.ui.controls;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Die Zeile der Pillen über der Chat-Eingabe (Angelo 01.12.2026): Anhänge dürfen die volle Breite nutzen, solange
 * Platz ist; kommen weitere dazu, teilen sie sich den Platz, ihr Text wird mit „…“ gekürzt (der Tooltip zeigt den
 * ganzen Namen). Erst wenn auch die gekürzten Pillen nicht mehr nebeneinander passen, bricht die Zeile um. Nie
 * überlagern sich zwei Pillen, und keine ragt über den Rand.
 *
 * <p>Schrumpfen dürfen nur Komponenten, die mit {@link #shrinkable(JComponent)} markiert sind (die Anhänge); alle
 * anderen (Vorschläge) behalten ihre Breite. Die Wunschhöhe zählt die umbrochenen Zeilen mit; die Breite kommt vom
 * Behälter oder, solange er noch keine hat, vom nächsten Vorfahren mit Breite (wie {@link WrapLayout}).
 */
public final class PillRowLayout implements LayoutManager {

    /** So schmal darf eine Anhang-Pille höchstens werden: Symbol, „…“ und ✕ bleiben zu sehen. */
    public static final int SHRUNK_WIDTH = 96;

    private static final String SHRINK = "PillRowLayout.shrink";
    private static final String REQUESTED = "PillRowLayout.requested";

    private final int hgap;
    private final int vgap;

    public PillRowLayout(int hgap, int vgap) {
        this.hgap = hgap;
        this.vgap = vgap;
    }

    /** Markiert eine Pille, deren Text bei Platzmangel gekürzt werden darf. */
    public static <T extends JComponent> T shrinkable(T component) {
        component.putClientProperty(SHRINK, Boolean.TRUE);
        return component;
    }

    @Override
    public void addLayoutComponent(String name, Component comp) {
    }

    @Override
    public void removeLayoutComponent(Component comp) {
    }

    @Override
    public Dimension preferredLayoutSize(Container target) {
        synchronized (target.getTreeLock()) {
            Insets insets = target.getInsets();
            int inner = availableWidth(target) - insets.left - insets.right - 2 * hgap;
            int width = 0;
            int height = 0;
            for (Row row : rows(target, inner)) {
                width = Math.max(width, row.width());
                height += (height > 0 ? vgap : 0) + row.height;
            }
            return new Dimension(width + insets.left + insets.right + 2 * hgap,
                    height + insets.top + insets.bottom + 2 * vgap);
        }
    }

    /** Schmal genug, dass der Behälter nie eine Pille über den Rand drückt. */
    @Override
    public Dimension minimumLayoutSize(Container target) {
        synchronized (target.getTreeLock()) {
            Insets insets = target.getInsets();
            int width = 0;
            for (Component component : target.getComponents()) {
                if (component.isVisible()) {
                    width = Math.max(width, minWidth(component));
                }
            }
            Dimension preferred = preferredLayoutSize(target);
            return new Dimension(width + insets.left + insets.right + 2 * hgap, preferred.height);
        }
    }

    @Override
    public void layoutContainer(Container target) {
        synchronized (target.getTreeLock()) {
            Insets insets = target.getInsets();
            int inner = Math.max(0, target.getWidth() - insets.left - insets.right - 2 * hgap);
            int y = insets.top + vgap;
            for (Row row : rows(target, inner)) {
                int x = insets.left + hgap;
                for (int i = 0; i < row.items.size(); i++) {
                    Component component = row.items.get(i);
                    int w = row.widths.get(i);
                    int h = component.getPreferredSize().height;
                    component.setBounds(x, y + (row.height - h) / 2, w, h);
                    x += w + hgap;
                }
                y += row.height + vgap;
            }
        }
        // Wie WrapLayout: reicht die zugeteilte Höhe nicht für die umbrochenen Zeilen, einmal je Größe neu auslegen.
        if (target.getWidth() > 0 && preferredLayoutSize(target).height > target.getHeight()
                && target instanceof JComponent component) {
            String size = target.getWidth() + "x" + target.getHeight();
            if (!size.equals(component.getClientProperty(REQUESTED))) {
                component.putClientProperty(REQUESTED, size);
                SwingUtilities.invokeLater(() -> {
                    target.revalidate();
                    target.repaint();
                });
            }
        }
    }

    /** Die Zeilen bei {@code inner} Pixeln Breite, mit der Breite jeder Pille. */
    List<Row> rows(Container target, int inner) {
        List<Row> rows = new ArrayList<>();
        Row row = new Row();
        int used = 0;
        for (Component component : target.getComponents()) {
            if (!component.isVisible()) {
                continue;
            }
            int need = minWidth(component) + (row.items.isEmpty() ? 0 : hgap);
            if (!row.items.isEmpty() && used + need > inner) {
                rows.add(row.fit(inner, hgap));
                row = new Row();
                used = 0;
                need = minWidth(component);
            }
            row.items.add(component);
            row.height = Math.max(row.height, component.getPreferredSize().height);
            used += need;
        }
        if (!row.items.isEmpty()) {
            rows.add(row.fit(inner, hgap));
        }
        return rows;
    }

    private static boolean shrinks(Component component) {
        return component instanceof JComponent c && Boolean.TRUE.equals(c.getClientProperty(SHRINK));
    }

    private static int minWidth(Component component) {
        int preferred = component.getPreferredSize().width;
        return shrinks(component) ? Math.min(preferred, SHRUNK_WIDTH) : preferred;
    }

    private static int availableWidth(Container target) {
        Container current = target;
        while (current != null && current.getWidth() <= 0) {
            current = current.getParent();
        }
        return current == null ? Integer.MAX_VALUE / 2 : current.getWidth();
    }

    /** Eine Zeile: ihre Pillen, deren Breiten und die Höhe der höchsten. */
    static final class Row {
        final List<Component> items = new ArrayList<>();
        final List<Integer> widths = new ArrayList<>();
        int height;
        int gap;

        int width() {
            int sum = 0;
            for (int w : widths) {
                sum += w;
            }
            return sum + Math.max(0, widths.size() - 1) * gap;
        }

        /**
         * Feste Pillen behalten ihre Breite; den Rest teilen sich die schrumpfbaren gerecht: Wer weniger braucht, als
         * auf ihn käme, bekommt nur das, der Überschuss geht an die übrigen. Keine wird breiter als die Zeile.
         */
        Row fit(int inner, int gap) {
            this.gap = gap;
            Map<Component, Integer> chosen = new HashMap<>();
            int free = inner - gap * (items.size() - 1);
            List<Component> shrinking = new ArrayList<>();
            for (Component component : items) {
                if (shrinks(component)) {
                    shrinking.add(component);
                } else {
                    int w = Math.min(component.getPreferredSize().width, Math.max(0, inner));
                    chosen.put(component, w);
                    free -= w;
                }
            }
            shrinking.sort(Comparator.comparingInt(component -> component.getPreferredSize().width));
            int left = shrinking.size();
            // Sobald eine Pille mehr braucht als ihr Anteil, bekommen sie und alle breiteren denselben Anteil.
            int level = -1;
            for (Component component : shrinking) {
                int share = level >= 0 ? level : free / left;
                if (component.getPreferredSize().width > share) {
                    level = share;
                }
                int preferred = component.getPreferredSize().width;
                int w = Math.min(preferred, Math.max(share, Math.min(preferred, SHRUNK_WIDTH)));
                w = Math.min(w, Math.max(0, inner));
                chosen.put(component, w);
                free -= w;
                left--;
            }
            for (Component component : items) {
                widths.add(chosen.get(component));
            }
            return this;
        }
    }
}
