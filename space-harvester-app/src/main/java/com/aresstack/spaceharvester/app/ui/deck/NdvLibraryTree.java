package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.controls.NavigationTree;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTreeIcons;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTreeRenderer;
import com.aresstack.spaceharvester.deck.ndv.NdvObject;
import com.aresstack.spaceharvester.deck.ndv.NdvTypeGroups;

import javax.swing.Icon;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Die NDV-Bibliotheken als ein Baum wie die Wissensquellen (Angelo 30.11.2026, Ticket #1829): jede Bibliothek ist ein
 * Ordner, ihre Objekte hängen direkt darunter – als Liste oder, wie der Natural Navigator von NaturalONE und
 * {@code populateGroupedTree} in MainframeMate, nach Art gruppiert (Gruppen in fester Reihenfolge mit Anzahl, leere
 * fehlen, aufgeklappte bleiben gemerkt). Aussehen und Bedienung kommen vom gemeinsamen {@link NavigationTree}.
 *
 * <p>Objekte stehen nur unter der geöffneten Bibliothek: Aufklappen einer anderen öffnet diese (der Browser lädt ihre
 * Objekte), die vorige klappt zu.
 */
final class NdvLibraryTree extends NavigationTree {

    /** Knoten einer Bibliothek. */
    record Library(String name) {
        @Override
        public String toString() {
            return name;
        }
    }

    /** Knoten einer Gruppe nach Art. */
    record Group(int typeId, String text) {
        @Override
        public String toString() {
            return text;
        }
    }

    private final DefaultTreeModel model;
    private final DefaultMutableTreeNode root;
    /** Aufgeklappte Gruppen; {@code null} = alle. */
    private Set<Integer> expanded;
    private boolean rebuilding;
    private boolean details;
    /** Die Bibliothek, deren Objekte unter ihr hängen; {@code null} = keine. */
    private String open;

    NdvLibraryTree(Set<Integer> expanded, Consumer<Set<Integer>> save) {
        // Bibliotheken sind Ordner, auch bevor ihre Objekte geladen sind: der Griff zeigt, dass man aufklappen kann.
        super(new DefaultTreeModel(new DefaultMutableTreeNode(), true), "Bibliotheken");
        this.model = (DefaultTreeModel) getModel();
        this.root = (DefaultMutableTreeNode) model.getRoot();
        this.expanded = expanded == null ? null : new HashSet<>(expanded);
        setCellRenderer(new Rows());
        addTreeExpansionListener(new TreeExpansionListener() {
            @Override
            public void treeExpanded(TreeExpansionEvent event) {
                if (!rebuilding && item(event.getPath()) instanceof Group group) {
                    if (NdvLibraryTree.this.expanded != null) {
                        NdvLibraryTree.this.expanded.add(group.typeId());
                    }
                    save.accept(NdvLibraryTree.this.expanded);
                }
            }

            @Override
            public void treeCollapsed(TreeExpansionEvent event) {
                if (!rebuilding && item(event.getPath()) instanceof Group group) {
                    if (NdvLibraryTree.this.expanded == null) {
                        NdvLibraryTree.this.expanded = new HashSet<>(NdvTypeGroups.ORDER);
                    }
                    NdvLibraryTree.this.expanded.remove(group.typeId());
                    save.accept(NdvLibraryTree.this.expanded);
                }
            }
        });
    }

    /** Wie die Zeile in MainframeMate: Name, mit Details auch Modus, Benutzer, Datum, Größe, DBID, FNR. */
    static String label(NdvObject object, boolean details) {
        if (!details) {
            return object.displayName();
        }
        StringBuilder sb = new StringBuilder(object.displayName());
        if (!object.details().mode().isEmpty()) {
            sb.append("  [").append(object.details().mode()).append("]");
        }
        if (!object.user().isEmpty()) {
            sb.append("  (").append(object.user()).append(")");
        }
        if (!object.changed().isEmpty()) {
            sb.append("  ").append(object.changed());
        }
        if (object.sourceSize() > 0) {
            sb.append("  ").append(object.sourceSize()).append("B");
        }
        if (object.location().databaseId() > 0) {
            sb.append("  DBID:").append(object.location().databaseId());
        }
        if (object.location().fileNumber() > 0) {
            sb.append("  FNR:").append(object.location().fileNumber());
        }
        return sb.toString();
    }

    static Comparator<NdvObject> byName() {
        return Comparator.comparing(NdvObject::displayName, String.CASE_INSENSITIVE_ORDER);
    }

    void details(boolean value) {
        details = value;
        // Die Zeilen werden breiter oder schmaler: neu vermessen, nicht nur neu zeichnen.
        List<Object> selected = selectedItems();
        model.nodeStructureChanged(root);
        restore(selected);
    }

    /** Die Bibliotheken der obersten Ebene; die geöffnete behält ihre Objekte, Auswahl und Aufklappen bleiben. */
    void libraries(List<String> names) {
        List<Object> selected = selectedItems();
        DefaultMutableTreeNode before = libraryNode(open);
        List<DefaultMutableTreeNode> children = new ArrayList<>();
        if (before != null) {
            while (before.getChildCount() > 0) {
                children.add((DefaultMutableTreeNode) before.getChildAt(0));
                before.remove(0);
            }
        }
        root.removeAllChildren();
        for (String name : names) {
            DefaultMutableTreeNode node = new DefaultMutableTreeNode(new Library(name), true);
            if (name.equals(open)) {
                children.forEach(node::add);
            }
            root.add(node);
        }
        model.reload();
        restore(selected);
    }

    /**
     * „Alle Gruppen aufklappen“: nur die Gruppen der geöffneten Bibliothek; andere Bibliotheken bleiben zu (ein
     * {@code expandAll} würde jede öffnen und laden).
     */
    void expandGroups() {
        DefaultMutableTreeNode node = libraryNode(open);
        if (node == null) {
            return;
        }
        expandPath(new TreePath(node.getPath()));
        for (int index = 0; index < node.getChildCount(); index++) {
            expandPath(new TreePath(((DefaultMutableTreeNode) node.getChildAt(index)).getPath()));
        }
    }

    /**
     * Ob der Baum gerade selbst auf- und zuklappt (Neuaufbau nach Filter oder Bibliothekswechsel); das ist keine
     * Bitte des Menschen, eine Bibliothek zu öffnen.
     */
    boolean rebuilding() {
        return rebuilding;
    }

    /** Hängt die sichtbaren Objekte unter {@code library}, als Liste oder nach Art; die übrigen Bibliotheken leeren. */
    void objects(String library, List<NdvObject> visible, boolean grouped) {
        List<Object> selected = selectedItems();
        open = library;
        for (int index = 0; index < root.getChildCount(); index++) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) root.getChildAt(index);
            if (node.getChildCount() > 0 && !((Library) node.getUserObject()).name().equals(library)) {
                node.removeAllChildren();
                model.nodeStructureChanged(node);
            }
        }
        DefaultMutableTreeNode node = libraryNode(library);
        if (node == null) {
            return; // vom Filter ausgeblendet
        }
        node.removeAllChildren();
        if (grouped) {
            Map<Integer, List<NdvObject>> groups = new LinkedHashMap<>();
            NdvTypeGroups.ORDER.forEach(id -> groups.put(id, new ArrayList<>()));
            for (NdvObject object : visible) {
                groups.computeIfAbsent(object.type().id(), id -> new ArrayList<>()).add(object);
            }
            groups.forEach((typeId, members) -> {
                if (!members.isEmpty()) {
                    DefaultMutableTreeNode group = new DefaultMutableTreeNode(
                            new Group(typeId, NdvTypeGroups.groupName(typeId) + " (" + members.size() + ")"), true);
                    members.forEach(member -> group.add(new DefaultMutableTreeNode(member, false)));
                    node.add(group);
                }
            });
        } else {
            visible.forEach(object -> node.add(new DefaultMutableTreeNode(object, false)));
        }
        model.nodeStructureChanged(node);
        restore(selected);
    }

    /** Keine Bibliothek mehr geöffnet: alle Objekte weg, alles zu. */
    void close() {
        objects(null, List.of(), false);
    }

    /** Klappt die geöffnete Bibliothek und die gemerkten Gruppen auf und wählt wieder, was gewählt war. */
    private void restore(List<Object> selected) {
        rebuilding = true;
        try {
            DefaultMutableTreeNode node = libraryNode(open);
            if (node != null && node.getChildCount() > 0) {
                expandPath(new TreePath(node.getPath()));
                for (int index = 0; index < node.getChildCount(); index++) {
                    DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(index);
                    if (child.getUserObject() instanceof Group group) {
                        TreePath path = new TreePath(child.getPath());
                        if (expanded == null || expanded.contains(group.typeId())) {
                            expandPath(path);
                        } else {
                            collapsePath(path);
                        }
                    }
                }
            }
            List<TreePath> paths = new ArrayList<>();
            for (Object item : selected) {
                DefaultMutableTreeNode found = find(item);
                if (found != null) {
                    paths.add(new TreePath(found.getPath()));
                }
            }
            if (!paths.isEmpty()) {
                setSelectionPaths(paths.toArray(TreePath[]::new));
            }
        } finally {
            rebuilding = false;
        }
    }

    /** Die gewählten Objekte; eine gewählte Gruppe zählt mit allen ihren Objekten. */
    List<NdvObject> selectedObjects() {
        List<NdvObject> result = new ArrayList<>();
        TreePath[] paths = getSelectionPaths();
        if (paths == null) {
            return result;
        }
        for (TreePath path : paths) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
            if (node.getUserObject() instanceof NdvObject object) {
                add(result, object);
            } else if (node.getUserObject() instanceof Group) {
                for (int i = 0; i < node.getChildCount(); i++) {
                    add(result, (NdvObject) ((DefaultMutableTreeNode) node.getChildAt(i)).getUserObject());
                }
            }
        }
        return result;
    }

    private static void add(List<NdvObject> result, NdvObject object) {
        if (!result.contains(object)) {
            result.add(object);
        }
    }

    /** Die gewählten Bibliotheken (Zeilen der obersten Ebene). */
    List<String> selectedLibraries() {
        List<String> result = new ArrayList<>();
        for (Object item : selectedItems()) {
            if (item instanceof Library lib) {
                result.add(lib.name());
            }
        }
        return result;
    }

    /** Das Objekt der zuletzt gewählten Zeile, sonst {@code null}. */
    NdvObject leadObject() {
        return item(getLeadSelectionPath()) instanceof NdvObject object ? object : null;
    }

    void select(NdvObject wanted) {
        DefaultMutableTreeNode node = find(wanted);
        if (node != null) {
            reveal(new TreePath(node.getPath()));
        }
    }

    void selectLibrary(String name) {
        DefaultMutableTreeNode node = libraryNode(name);
        if (node == null) {
            clearSelection();
        } else if (!isPathSelected(new TreePath(node.getPath()))) {
            reveal(new TreePath(node.getPath()));
        }
    }

    /** Wählt alle Objekte der geöffneten Bibliothek. */
    void selectAllObjects() {
        List<TreePath> paths = new ArrayList<>();
        DefaultMutableTreeNode node = libraryNode(open);
        if (node != null) {
            java.util.Enumeration<javax.swing.tree.TreeNode> all = node.depthFirstEnumeration();
            while (all.hasMoreElements()) {
                DefaultMutableTreeNode child = (DefaultMutableTreeNode) all.nextElement();
                if (child.getUserObject() instanceof NdvObject) {
                    paths.add(new TreePath(child.getPath()));
                }
            }
        }
        setSelectionPaths(paths.toArray(TreePath[]::new));
    }

    /** Die Bibliotheken wie gezeigt (für Tests). */
    List<String> libraries() {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < root.getChildCount(); i++) {
            result.add(((DefaultMutableTreeNode) root.getChildAt(i)).getUserObject().toString());
        }
        return result;
    }

    /** Die Kinder der geöffneten Bibliothek wie gezeigt: Objekte oder Gruppen (für Tests). */
    List<String> children() {
        List<String> result = new ArrayList<>();
        DefaultMutableTreeNode node = libraryNode(open);
        for (int i = 0; node != null && i < node.getChildCount(); i++) {
            Object item = ((DefaultMutableTreeNode) node.getChildAt(i)).getUserObject();
            result.add(item instanceof NdvObject object ? object.displayName() : item.toString());
        }
        return result;
    }

    /** Der Pfad zur Zeile einer Bibliothek, {@code null}, wenn der Filter sie ausblendet. */
    TreePath libraryPath(String name) {
        DefaultMutableTreeNode node = libraryNode(name);
        return node == null ? null : new TreePath(node.getPath());
    }

    /** Gruppenzeilen unter der geöffneten Bibliothek (für Tests). */
    List<String> groups() {
        List<String> result = new ArrayList<>();
        DefaultMutableTreeNode node = libraryNode(open);
        for (int i = 0; node != null && i < node.getChildCount(); i++) {
            if (((DefaultMutableTreeNode) node.getChildAt(i)).getUserObject() instanceof Group group) {
                result.add(group.text());
            }
        }
        return result;
    }

    boolean expanded(int typeId) {
        DefaultMutableTreeNode node = libraryNode(open);
        for (int i = 0; node != null && i < node.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
            if (child.getUserObject() instanceof Group group && group.typeId() == typeId) {
                return isExpanded(new TreePath(child.getPath()));
            }
        }
        return false;
    }

    /** Ob die Bibliothek aufgeklappt ist und ihre Objekte zeigt (für Tests). */
    boolean libraryExpanded(String name) {
        DefaultMutableTreeNode node = libraryNode(name);
        return node != null && isExpanded(new TreePath(node.getPath()));
    }

    /** Der Eintrag eines Pfads: {@link Library}, {@link Group} oder {@link NdvObject}; {@code null} ohne. */
    static Object item(TreePath path) {
        return path == null ? null : itemOf(path.getLastPathComponent());
    }

    /** Das Objekt im Knoten {@code node} (Bibliothek, Gruppe, NDV-Objekt). */
    static Object itemOf(Object node) {
        return node instanceof DefaultMutableTreeNode treeNode ? treeNode.getUserObject() : null;
    }

    private List<Object> selectedItems() {
        List<Object> result = new ArrayList<>();
        TreePath[] paths = getSelectionPaths();
        if (paths != null) {
            for (TreePath path : paths) {
                Object item = item(path);
                if (item instanceof Library || item instanceof NdvObject) {
                    result.add(item);
                }
            }
        }
        return result;
    }

    private DefaultMutableTreeNode libraryNode(String name) {
        if (name == null) {
            return null;
        }
        for (int i = 0; i < root.getChildCount(); i++) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) root.getChildAt(i);
            if (((Library) node.getUserObject()).name().equals(name)) {
                return node;
            }
        }
        return null;
    }

    private DefaultMutableTreeNode find(Object item) {
        java.util.Enumeration<javax.swing.tree.TreeNode> all = root.depthFirstEnumeration();
        while (all.hasMoreElements()) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) all.nextElement();
            if (node != root && item.equals(node.getUserObject())) {
                return node;
            }
        }
        return null;
    }

    /** Bibliothek und Gruppe als Ordner, Objekte als Seite; mit Details die Angaben des Servers hinter dem Namen. */
    private final class Rows extends NavigationTreeRenderer {
        @Override
        protected String text(Object item) {
            return item instanceof NdvObject object ? label(object, details) : null;
        }

        /** Objekte mit dem Symbol ihrer Art, auch ohne Gruppierung; Bibliotheken und Gruppen als Ordner. */
        @Override
        protected Icon icon(Object item, boolean leaf, boolean expanded) {
            return item instanceof NdvObject object ? NdvTypeIcons.of(object.type().id()) : NavigationTreeIcons.FOLDER;
        }

        /** Die Art steht nicht in der Zeile, sondern als Legende über dem Symbol, etwa „Subprogram (NSN)“. */
        @Override
        protected String iconTip(Object item) {
            return item instanceof NdvObject object ? object.type().label() : null;
        }
    }
}
