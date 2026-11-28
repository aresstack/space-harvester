package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.PlaceholderField;
import com.aresstack.spaceharvester.app.ui.controls.SideFoot;
import com.aresstack.spaceharvester.app.ui.controls.SideHead;
import com.aresstack.spaceharvester.app.ui.controls.SideViews;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.app.ui.deck.editor.EditorIcons;
import com.aresstack.spaceharvester.app.ui.deck.visual.VisualIcons;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * Die Seitenleiste eines Bereichs mit Code-Viewer (NDV, FTP; Angelo 24.11.2026): oben die eine Suche des Reiters
 * ({@link SideHead}), darunter der Reiter, unten die gemeinsame Fußleiste ({@link SideFoot}). Erster Reiter ist der
 * des Bereichs (Bibliotheken, Datasets); dann Ressourcen, Callees/Caller und Gliederung des gezeigten Editors
 * ({@link DocumentEditor#detachSidePanels()}), dazwischen eigene Reiter des Bereichs. In der Diagramm-Ansicht
 * („Visuell“) kommt der Reiter „Diagramm“ mit deren Werkzeugen dazu; nichts steht rechts neben dem Quelltext oder
 * dem Diagramm.
 *
 * <p>Die Reiter stehen als Symbole in der Knopfleiste auf dem Trenner der Leiste und lassen sich als Kugeln
 * herausziehen ({@link SideViews}, Angelo 28.11.2026): Ein herausgezogener Reiter steht mit Kopf und Inhalt in
 * seinem eigenen Bereich, die Leiste zeigt dann den Reiter des Bereichs.
 */
final class EditorSideBar extends JPanel implements SideViews {

    static final String RESOURCES = "Ressourcen";
    static final String CALLS = "Callees/Caller";
    static final String OUTLINE = "Gliederung";
    /** Nur in der Diagramm-Ansicht: deren Werkzeuge; danach zurück zum vorigen Reiter. */
    static final String DIAGRAM = "Diagramm";

    /** Der Reiter des Bereichs: fertiger Kopf (Überschrift, Filter, Knöpfe), Inhalt, Knöpfe links in der Fußleiste. */
    record Home(String name, Icon icon, String tooltip, JComponent head, JComponent content, JComponent footWest) {
    }

    /** Ein weiterer Reiter des Bereichs zwischen Callees/Caller und Gliederung, mit eigenem Filter. */
    record Extra(String name, Icon icon, String tooltip, String placeholder, JComponent content,
                 Consumer<String> filter) {
    }

    private final String home;
    private final JComponent footWest;
    private final CardLayout cards = new CardLayout();
    private final JPanel stage = new JPanel(cards);
    private final CardLayout headCards = new CardLayout();
    private final JPanel heads = new JPanel(headCards);
    private final Map<String, View> tabs = new LinkedHashMap<>();
    private final Map<String, JComponent> headOf = new LinkedHashMap<>();
    private final Map<String, JComponent> contentOf = new LinkedHashMap<>();
    /** Die eigenen Bereiche herausgezogener Reiter; es gibt einen erst, wenn sein Reiter zum ersten Mal Kugel wird. */
    private final Map<String, JPanel> areas = new LinkedHashMap<>();
    private final java.util.Set<String> out = new java.util.HashSet<>();
    private boolean diagramShown;
    private Runnable viewsChanged = () -> { };
    private final Map<String, PlaceholderField> filters = new LinkedHashMap<>();
    private final Map<String, Consumer<String>> filterActions = new LinkedHashMap<>();
    private final JPanel resourcesHolder = holder();
    private final JPanel callsHolder = holder();
    private final JPanel outlineHolder = holder();
    private final JPanel diagramHolder = holder();
    private final Map<DocumentEditor, JComponent> diagramOf = new java.util.WeakHashMap<>();
    private final Consumer<String> remember;
    private DocumentEditor shown;
    private String tab;
    private String beforeDiagram;

    /**
     * @param remembered der zuletzt gewählte Reiter (Diagramm zählt nicht); unbekannt: der Reiter des Bereichs
     * @param remember   merkt den gewählten Reiter
     */
    EditorSideBar(Home home, List<Extra> extras, String remembered, Consumer<String> remember) {
        this(home, true, extras, remembered, remember);
    }

    /**
     * @param callsTab ob der Reiter Callees/Caller des Editors erscheint; NDV zeigt Aufrufe und Aufrufer in einem
     *                 eigenen Reiter aus dem Graphen der Bibliothek und braucht ihn nicht doppelt (Angelo 28.11.2026)
     */
    EditorSideBar(Home home, boolean callsTab, List<Extra> extras, String remembered, Consumer<String> remember) {
        super(new BorderLayout(0, 6));
        this.home = home.name();
        this.footWest = home.footWest();
        this.remember = remember;
        this.beforeDiagram = home.name();
        setOpaque(false);
        heads.setOpaque(false);
        stage.setOpaque(false);

        heads.add(home.head(), home.name());
        stage.add(home.content(), home.name());
        // Der Reiter des Bereichs ist die Leiste selbst und bleibt in ihr.
        tabs.put(home.name(), new View(home.name(), home.icon(), home.tooltip(), true));

        editorTab(RESOURCES, Glyph.TABLE, "Ressourcen: Daten, Data Areas, Datasets des geöffneten Quelltexts",
                "Ressourcen filtern", resourcesHolder, text -> withShown(editor -> editor.filterResources(text)));
        if (callsTab) {
            editorTab(CALLS, EditorIcons.relations(), "Callees/Caller: was der Quelltext aufruft und wer ihn aufruft",
                    "Callees/Caller filtern (Ausdruck)", callsHolder,
                    text -> withShown(editor -> editor.filterCalls(text)));
        }
        for (Extra extra : extras) {
            editorTab(extra.name(), extra.icon(), extra.tooltip(), extra.placeholder(), extra.content(),
                    extra.filter());
        }
        editorTab(OUTLINE, EditorIcons.outline(), "Gliederung des geöffneten Quelltexts", "Gliederung filtern",
                outlineHolder, text -> withShown(editor -> editor.filterOutline(text)));
        heads.add(new SideHead(DIAGRAM, null), DIAGRAM);
        stage.add(diagramHolder, DIAGRAM);
        // Den Reiter gibt es nur in der Diagramm-Ansicht; er bleibt deshalb in der Knopfleiste.
        tabs.put(DIAGRAM, new View(DIAGRAM, VisualIcons.eye(),
                "Diagramm: Bearbeiten, Übersicht, Diagrammart, Mindmap-Tiefe, gewähltes Element", true));

        // Gemeinsame Fußleiste der Seitenleisten (feste Höhe, auf einer Linie mit der Lupenleiste). Die Reiter stehen
        // in der Knopfleiste auf dem Trenner.
        JComponent footer = new SideFoot(footWest, null, null);
        add(heads, BorderLayout.NORTH);
        add(stage, BorderLayout.CENTER);
        add(footer, BorderLayout.SOUTH);
        setMinimumSize(new Dimension(150, 0));
        select(remembered != null && tabs.containsKey(remembered) && !DIAGRAM.equals(remembered)
                ? remembered : home.name());
    }

    private void editorTab(String name, Icon icon, String tooltip, String placeholder, JComponent content,
                           Consumer<String> action) {
        PlaceholderField field = new PlaceholderField(10, placeholder);
        Comic.style(field);
        field.getAccessibleContext().setAccessibleName(name + " filtern");
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter(name);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter(name);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyFilter(name);
            }
        });
        filters.put(name, field);
        filterActions.put(name, action);
        JComponent head = new SideHead(name, field);
        headOf.put(name, head);
        contentOf.put(name, content);
        heads.add(head, name);
        stage.add(content, name);
        tabs.put(name, new View(name, icon, tooltip, false));
    }

    /** Zeigt einen Reiter samt seiner Suche. */
    void select(String name) {
        if (!tabs.containsKey(name) || out.contains(name)) {
            return;
        }
        boolean other = !name.equals(tab);
        tab = name;
        if (!DIAGRAM.equals(name)) {
            remember.accept(name);
        }
        cards.show(stage, name);
        headCards.show(heads, name);
        if (footWest != null) {
            // Die Knöpfe links in der Fußleiste gehören zum Reiter des Bereichs (etwa alles auf-/zuklappen).
            footWest.setVisible(home.equals(name));
        }
        if (other) {
            viewsChanged.run();
        }
    }

    @Override
    public String kind() {
        return home;
    }

    @Override
    public List<View> views() {
        return List.copyOf(tabs.values());
    }

    @Override
    public boolean offered(String name) {
        return !DIAGRAM.equals(name) || diagramShown;
    }

    @Override
    public String shown() {
        return tab;
    }

    @Override
    public void show(String name) {
        select(name);
    }

    @Override
    public JComponent area(String name) {
        return areas.computeIfAbsent(name, key -> {
            JPanel area = new JPanel(new BorderLayout(0, 6));
            area.setOpaque(false);
            area.setBorder(getBorder());
            return area;
        });
    }

    @Override
    public void standalone(String name, boolean standalone) {
        View view = tabs.get(name);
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
            if (name.equals(tab)) {
                select(home);
            }
        } else {
            out.remove(name);
            area.remove(head);
            area.remove(content);
            heads.add(head, name);
            stage.add(content, name);
            // Die Karten zeigen weiter den gewählten Reiter, nicht den eben zurückgekehrten.
            cards.show(stage, tab);
            headCards.show(heads, tab);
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

    String tab() {
        return tab;
    }

    PlaceholderField filter(String name) {
        return filters.get(name);
    }

    /** Legt Ressourcen, Callees/Caller (falls als Reiter da) und Gliederung von {@code editor} in die Seitenleiste. */
    void show(DocumentEditor editor) {
        shown = editor;
        DocumentEditor.SidePanels panels = editor.detachSidePanels();
        place(resourcesHolder, panels.resources());
        place(callsHolder, panels.calls());
        place(outlineHolder, panels.outline());
        applyFilter(RESOURCES);
        applyFilter(CALLS);
        applyFilter(OUTLINE);
        showDiagram(diagramOf.get(editor), false);
    }

    /**
     * Verdrahtet einen neuen Editor: seine Seitenteile kommen hierher, seine Diagramm-Werkzeuge als Reiter
     * „Diagramm“, solange er die Diagramm-Ansicht zeigt.
     */
    void attach(DocumentEditor editor) {
        editor.detachSidePanels();
        editor.onCenterSide(side -> diagramSide(editor, side));
    }

    private void diagramSide(DocumentEditor editor, JComponent side) {
        if (side == null) {
            diagramOf.remove(editor);
        } else {
            diagramOf.put(editor, side);
        }
        if (editor == shown) {
            showDiagram(side, true);
        }
    }

    private void showDiagram(JComponent side, boolean select) {
        boolean before = diagramShown;
        diagramShown = side != null;
        if (side == null) {
            diagramHolder.removeAll();
            if (DIAGRAM.equals(tab)) {
                select(beforeDiagram);
                if (DIAGRAM.equals(tab)) {
                    // Der Reiter von vorher steht inzwischen als Kugel für sich: Die Leiste zeigt den des Bereichs.
                    select(home);
                }
            }
        } else {
            place(diagramHolder, side);
            if (select && !DIAGRAM.equals(tab)) {
                beforeDiagram = tab;
                select(DIAGRAM);
            }
        }
        revalidate();
        repaint();
        if (before != diagramShown) {
            viewsChanged.run();
        }
    }

    private void applyFilter(String name) {
        Consumer<String> action = filterActions.get(name);
        if (action != null) {
            action.accept(filters.get(name).getText());
        }
    }

    private void withShown(Consumer<DocumentEditor> action) {
        if (shown != null) {
            action.accept(shown);
        }
    }

    private static JPanel holder() {
        JPanel holder = new JPanel(new BorderLayout());
        holder.setOpaque(false);
        return holder;
    }

    private static void place(JPanel holder, JComponent panel) {
        if (holder.getComponentCount() == 1 && holder.getComponent(0) == panel) {
            return;
        }
        holder.removeAll();
        holder.add(panel, BorderLayout.CENTER);
        holder.revalidate();
        holder.repaint();
    }
}
