package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.spaceharvester.app.ui.Comic;
import java.awt.BorderLayout;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;

/**
 * Die Favoriten eines Bereichs als Liste (Angelo 28.11.2026: überall eine Favoriten-Perle): je Eintrag sein Name und
 * was ein Klick öffnet. Der Besitzer gibt die Einträge vor ({@link #show}); gemerkt und entfernt wird dort, wo der
 * Bereich es schon tut (Stern an der Adresszeile). Ohne Einträge sagt die Liste, wie man einen merkt.
 */
public final class FavoritesList extends JPanel {

    /**
     * Ein Favorit.
     *
     * @param label was die Liste zeigt
     * @param tip   Tooltip, etwa der ganze Pfad; {@code null} ohne
     * @param open  was ein Klick öffnet
     */
    public record Entry(String label, String tip, Runnable open) {
    }

    private final DefaultListModel<Entry> model = new DefaultListModel<>();
    private final JList<Entry> list = new JList<>(model);
    private final JLabel empty;
    private List<Entry> all = List.of();
    private String needle = "";

    /** @param emptyHint steht da, solange es keinen Favoriten gibt (wie man einen merkt) */
    public FavoritesList(String emptyHint) {
        super(new BorderLayout());
        setOpaque(false);
        empty = Comic.muted(emptyHint);
        empty.setHorizontalAlignment(SwingConstants.CENTER);
        list.setOpaque(false);
        list.setFont(Comic.regular(13f));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setSelectionBackground(Comic.YELLOW);
        list.setSelectionForeground(Comic.INK);
        list.getAccessibleContext().setAccessibleName("Favoriten");
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> owner, Object value, int index, boolean selected,
                                                          boolean focus) {
                super.getListCellRendererComponent(owner, value, index, selected, focus);
                if (value instanceof Entry entry) {
                    setText(entry.label());
                    setToolTipText(entry.tip());
                }
                if (!selected) {
                    setOpaque(false);
                }
                return this;
            }
        });
        list.addListSelectionListener(event -> {
            Entry chosen = list.getSelectedValue();
            if (!event.getValueIsAdjusting() && chosen != null) {
                // Die Wahl bleibt nicht stehen: Derselbe Favorit lässt sich gleich wieder öffnen.
                list.clearSelection();
                chosen.open().run();
            }
        });
        add(empty, BorderLayout.NORTH);
        add(Comic.scroll(list), BorderLayout.CENTER);
        fill();
    }

    /** Zeigt diese Favoriten. */
    public void show(List<Entry> entries) {
        all = List.copyOf(entries);
        fill();
    }

    /** Zeigt nur Favoriten, deren Name {@code text} enthält (ohne Groß/klein); leer zeigt alle. */
    public void filter(String text) {
        needle = text == null ? "" : text.strip().toLowerCase(Locale.GERMANY);
        fill();
    }

    /** Die gezeigten Namen (für Tests). */
    public List<String> labels() {
        List<String> labels = new ArrayList<>();
        for (int index = 0; index < model.size(); index++) {
            labels.add(model.get(index).label());
        }
        return labels;
    }

    /** Öffnet den gezeigten Favoriten an Platz {@code index}, wie ein Klick. */
    public void open(int index) {
        list.setSelectedIndex(index);
    }

    private void fill() {
        model.clear();
        for (Entry entry : all) {
            if (needle.isEmpty() || entry.label().toLowerCase(Locale.GERMANY).contains(needle)) {
                model.addElement(entry);
            }
        }
        empty.setVisible(all.isEmpty());
    }
}
