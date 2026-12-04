package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.PlaceholderField;
import com.aresstack.spaceharvester.app.ui.controls.SideFoot;
import com.aresstack.spaceharvester.app.ui.controls.SideCards;
import com.aresstack.spaceharvester.app.ui.controls.SideHead;
import com.aresstack.spaceharvester.app.ui.controls.SideViews;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.app.ui.deck.editor.EditorIcons;
import com.aresstack.spaceharvester.app.ui.deck.visual.VisualIcons;
import java.awt.BorderLayout;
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
    private final SideCards cards;
    private boolean diagramShown;
    private final Map<String, PlaceholderField> filters = new LinkedHashMap<>();
    private final Map<String, Consumer<String>> filterActions = new LinkedHashMap<>();
    private final JPanel resourcesHolder = holder();
    private final JPanel callsHolder = holder();
    private final JPanel outlineHolder = holder();
    private final JPanel diagramHolder = holder();
    /** Mitte der Fußleiste: die Knöpfe der Diagramm-Ansicht, nur solange deren Reiter gezeigt ist. */
    private final JPanel footCenter = footCenter();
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
        this(home, callsTab, extras, List.of(), remembered, remember);
    }

    /** @param trailing weitere Reiter des Bereichs hinter der Gliederung (etwa seine Favoriten) */
    EditorSideBar(Home home, boolean callsTab, List<Extra> extras, List<Extra> trailing, String remembered,
                  Consumer<String> remember) {
        super(new BorderLayout());
        this.home = home.name();
        this.footWest = home.footWest();
        this.remember = remember;
        this.beforeDiagram = home.name();
        setOpaque(false);
        cards = new SideCards(home.name());
        // Der Reiter des Bereichs ist die Leiste selbst und bleibt in ihr.
        cards.card(new View(home.name(), home.icon(), home.tooltip(), true), home.head(), home.content());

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
        for (Extra extra : trailing) {
            editorTab(extra.name(), extra.icon(), extra.tooltip(), extra.placeholder(), extra.content(),
                    extra.filter());
        }
        // Den Reiter gibt es nur in der Diagramm-Ansicht; er bleibt deshalb in der Knopfleiste.
        cards.card(new View(DIAGRAM, VisualIcons.eye(),
                "Diagramm: Bearbeiten, Übersicht, Diagrammart, Mindmap-Tiefe, gewähltes Element", true),
                new SideHead(DIAGRAM, null), diagramHolder);
        cards.offer(name -> !DIAGRAM.equals(name) || diagramShown);
        cards.onShown(this::shownChanged);

        // Gemeinsame Fußleiste der Seitenleisten (feste Höhe, auf einer Linie mit der Lupenleiste). Die Reiter stehen
        // in der Knopfleiste auf dem Trenner.
        cards.foot(new SideFoot(footWest, footCenter, null));
        add(cards, BorderLayout.CENTER);
        setMinimumSize(new Dimension(150, 0));
        boolean known = cards.views().stream().anyMatch(view -> view.name().equals(remembered));
        tab = home.name();
        shownChanged();
        select(known && !DIAGRAM.equals(remembered) ? remembered : home.name());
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
        cards.card(new View(name, icon, tooltip, false), new SideHead(name, field), content);
    }

    /** Zeigt einen Reiter samt seiner Suche. */
    void select(String name) {
        cards.show(name);
    }

    /** Der gezeigte Reiter hat gewechselt: merken und die Knöpfe des Bereichs nur bei dessen Reiter zeigen. */
    private void shownChanged() {
        tab = cards.shown();
        if (!DIAGRAM.equals(tab)) {
            remember.accept(tab);
        }
        if (footWest != null) {
            // Die Knöpfe links in der Fußleiste gehören zum Reiter des Bereichs (etwa alles auf-/zuklappen).
            footWest.setVisible(home.equals(tab));
        }
        footCenter.setVisible(DIAGRAM.equals(tab) && footCenter.getComponentCount() > 0);
    }

    @Override
    public String kind() {
        return cards.kind();
    }

    @Override
    public List<View> views() {
        return cards.views();
    }

    @Override
    public boolean offered(String name) {
        return cards.offered(name);
    }

    @Override
    public String shown() {
        return cards.shown();
    }

    @Override
    public void show(String name) {
        cards.show(name);
    }

    @Override
    public JComponent area(String name) {
        JComponent area = cards.area(name);
        area.setBorder(getBorder());
        return area;
    }

    @Override
    public void standalone(String name, boolean standalone) {
        cards.standalone(name, standalone);
    }

    @Override
    public void onViews(Runnable changed) {
        cards.onViews(changed);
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
     * Kein Editor gezeigt, etwa weil ein Ordner gewählt ist und seine eigene, leere Seite zeigt (Angelo 04.12.2026):
     * Ressourcen, Callees/Caller und Gliederung des zuvor gezeigten Editors verschwinden mit ihm.
     */
    void clear() {
        shown = null;
        for (JPanel holder : List.of(resourcesHolder, callsHolder, outlineHolder)) {
            holder.removeAll();
            holder.revalidate();
            holder.repaint();
        }
        showDiagram(null, false);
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
        // Die Knöpfe der Diagramm-Ansicht (Diagrammarten) in die Fußleiste, statt oben im Reiter
        footCenter.removeAll();
        JComponent foot = side == null || shown == null ? null : shown.centerFoot();
        if (foot != null) {
            footCenter.add(foot, BorderLayout.CENTER);
        }
        footCenter.setVisible(DIAGRAM.equals(tab) && foot != null);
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
            cards.offersChanged();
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

    private static JPanel footCenter() {
        JPanel center = new JPanel(new BorderLayout());
        center.setOpaque(false);
        center.setVisible(false);
        return center;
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
