package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.spaceharvester.app.ui.Comic;

import javax.swing.DropMode;
import javax.swing.JComponent;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellEditor;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeCellRenderer;
import javax.swing.tree.TreePath;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * Generischer Ordnerbaum mit Drag and Drop (ADR 0034, Paket 2c), Verhalten nach dem Favoritenbaum des Enterprise AI
 * Client: Ordner beliebig verschachtelt, Einträge und Ordner per Ziehen in einen Ordner, zwischen zwei Zeilen oder auf
 * die freie Fläche (oberste Ebene, ans Ende); ein Ordner nie in sich selbst. Eine Mehrfachauswahl (Strg/Umschalt) zieht
 * als Block in Baumreihenfolge. Ohne Maus: Kontextmenü „Verschieben nach …“. F2 benennt direkt im Baum um, ebenso ein
 * einfacher Klick auf den schon gewählten Namen (wie im Explorer, Angelo 30.11.2026); umbenennbar ist, was
 * {@link Shape#renamable} erlaubt. Entf entfernt, ein Ordner mit Inhalt nur nach „wirklich“-Rückfrage. Ein neuer Ordner
 * heißt zuerst „Neuer Ordner“ und steht sofort im Umbenennen, auch wenn die Ablage den Baum erst danach neu liefert.
 * Von außen gezogene Daten nimmt der Baum über {@link #acceptExternal} an.
 *
 * <p>Das Steuerelement kennt keine Ablage: den Baum liefert {@link #setRoots}, jede Änderung geht als Wunsch an
 * {@link Actions}; die Ablage meldet sich danach mit dem neuen Baum zurück. Auswahl und zugeklappte Ordner überstehen
 * das Neuaufbauen über die IDs. Darstellung über einen eigenen {@link TreeCellRenderer}, der als Wert den Eintrag
 * selbst bekommt ({@link #entryOf}).
 *
 * @param <T> Eintrag (Ordner oder Blatt), beschrieben durch {@link Shape}
 */
public final class FolderTree<T> {

    /** Wie das Steuerelement einen Eintrag liest. */
    public interface Shape<T> {
        String id(T entry);

        boolean isFolder(T entry);

        /** Kinder eines Ordners in Reihenfolge; für Blätter leer. */
        List<T> children(T entry);

        /** Anzeigename, auch Vorgabe beim Umbenennen. */
        String name(T entry);

        /** Ob der Eintrag im Baum umbenannt werden kann; Vorgabe: nur Ordner. */
        default boolean renamable(T entry) {
            return isFolder(entry);
        }
    }

    /** Wünsche an die Ablage; Aufrufe auf dem EDT. */
    public interface Actions {
        /** Neuer Ordner in {@code parentId} ({@code null} = oberste Ebene); die ID des neuen Ordners oder null. */
        String createFolder(String parentId, String name);

        /** Neuer Name eines umbenennbaren Eintrags ({@link Shape#renamable}); leer nur bei Blättern (Name zurücksetzen). */
        void rename(String id, String name);

        /** Eintrag oder Ordner samt Inhalt entfernen; die Rückfrage ist schon erfolgt. */
        void remove(String id);

        /**
         * {@code ids} als Block in Baumreihenfolge nach {@code targetFolderId} ({@code null} = oberste Ebene) an
         * Position {@code index}, gezählt vor dem Herausnehmen wie die Einfügemarke ({@code -1} = ans Ende);
         * {@code false} = abgelehnt.
         */
        boolean move(List<String> ids, String targetFolderId, int index);
    }

    /** Wohin ein Ablegen führt: Zielordner ({@code null} = oberste Ebene) und Position ({@code -1} = ans Ende). */
    public record Target(String folderId, int index) {
    }

    public static final String NEW_FOLDER = "Neuer Ordner";
    public static final String NEW_SUBFOLDER = "Neuer Unterordner";
    public static final String RENAME = "Umbenennen";
    public static final String REMOVE = "Entfernen";
    public static final String MOVE_TO = "Verschieben nach";
    public static final String TOP_LEVEL = "Oberste Ebene";

    private static final DataFlavor FLAVOR = new DataFlavor(List.class, "Ordnerbaum");
    /** Doppelklickzeit, wenn das System keine meldet (Vorgabe von Windows). */
    private static final int DEFAULT_DOUBLE_CLICK_MILLIS = 500;

    private final Shape<T> shape;
    private final Actions actions;
    private final DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode(null);
    private final Model model = new Model(rootNode);
    private final Tree tree = new Tree(model);
    private final Set<String> collapsed = new HashSet<>();
    private List<T> roots = List.of();
    private Predicate<T> filter;
    private boolean rebuilding;
    private List<T> dragged;
    /** Ob das laufende Ziehen über dem Baum gerade abgelegt werden darf (für die Einfügemarke). */
    private boolean dropAccepted;
    /** Ordner, der nach dem nächsten Neuaufbau ins Umbenennen geht (neu angelegt, die Ablage meldet sich später). */
    private String pendingEdit;
    /** Von außen gezogene Daten: Format und was das Ablegen damit tut; {@code null} = nur Ziehen im Baum. */
    private DataFlavor externalFlavor;
    private java.util.function.BiPredicate<Object, Target> externalDrop;
    /** Fragt „Ordner … wirklich entfernen?“ mit Ja/Nein; austauschbar für Tests ohne Bildschirm. */
    private BiPredicate<JComponent, String> confirm = (parent, question) ->
            com.aresstack.spaceharvester.app.ui.Dialogs.confirm(parent, REMOVE, question);

    public FolderTree(Shape<T> shape, Actions actions) {
        this.shape = Objects.requireNonNull(shape, "shape");
        this.actions = Objects.requireNonNull(actions, "actions");
        // Aussehen, Klicks (Doppelklick klappt) und Tooltip vom gemeinsamen Baum (NavigationTree).
        tree.setEditable(true);
        tree.setInvokesStopCellEditing(true);
        tree.setCellRenderer(new ComicTreeRenderer() {
            @Override
            public java.awt.Component getTreeCellRendererComponent(JTree owner, Object value, boolean selected,
                                                                   boolean expanded, boolean leaf, int row,
                                                                   boolean focus) {
                T entry = entryOf(value);
                return super.getTreeCellRendererComponent(owner, entry == null ? "" : shape.name(entry), selected,
                        expanded, entry != null && !shape.isFolder(entry), row, focus);
            }
        });
        tree.setDropMode(DropMode.ON_OR_INSERT);
        tree.setTransferHandler(new Transfer());
        setDragEnabled(true);
        tree.addTreeExpansionListener(new TreeExpansionListener() {
            @Override
            public void treeExpanded(TreeExpansionEvent event) {
                remember(event.getPath(), false);
            }

            @Override
            public void treeCollapsed(TreeExpansionEvent event) {
                remember(event.getPath(), true);
            }
        });
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                int row = tree.getRowForLocation(event.getX(), event.getY());
                if (row < 0) {
                    tree.clearSelection(); // freie Fläche: Ziel ist wieder die oberste Ebene
                } else if (SwingUtilities.isRightMouseButton(event) && !tree.isRowSelected(row)) {
                    tree.setSelectionRow(row);
                }
                popup(event);
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                popup(event); // Windows meldet das Kontextmenü beim Loslassen
            }
        });
        bind(KeyEvent.VK_DELETE, "folder-tree-remove", this::removeSelected);
        bind(KeyEvent.VK_F2, "folder-tree-rename", () -> edit(tree.getSelectionPath(), null));
    }

    /**
     * Nimmt von außen gezogene Daten im Format {@code flavor} an (etwa Knoten aus dem Quellenbaum); {@code drop} bekommt
     * die Daten und die Ablagestelle und meldet, ob es sie übernommen hat.
     */
    public void acceptExternal(DataFlavor flavor, java.util.function.BiPredicate<Object, Target> drop) {
        this.externalFlavor = Objects.requireNonNull(flavor, "flavor");
        this.externalDrop = Objects.requireNonNull(drop, "drop");
    }

    /** Für Tests ohne Bildschirm: ein Mausklick (Drücken, dann Klick) an der Stelle, ohne die Swing-Oberfläche. */
    void click(MouseEvent pressed, MouseEvent clicked) {
        tree.pressed(pressed);
        tree.clicked(clicked);
    }

    /** Für Tests: das Eingabefeld des Umbenennens. */
    javax.swing.text.JTextComponent editorField() {
        return tree.editor.field().orElse(null);
    }

    /** Ob gerade ein Eintrag im Baum umbenannt wird. */
    public boolean isEditing() {
        return tree.isEditing();
    }

    /** Startet das Umbenennen des Eintrags {@code id}, wenn er umbenennbar ist (Kontextmenü, Tests). */
    public void rename(String id) {
        DefaultMutableTreeNode node = find(rootNode, id);
        if (node != null) {
            edit(new TreePath(node.getPath()), null);
        }
    }

    /** Der Baum selbst; ein Rollbereich gehört zur Ansicht. */
    public NavigationTree component() {
        return tree;
    }

    public void setCellRenderer(TreeCellRenderer renderer) {
        tree.setCellRenderer(renderer);
    }

    /** Für Tests ohne Bildschirm: ersetzt die Ja/Nein-Rückfrage. */
    public void setConfirmation(BiPredicate<JComponent, String> confirmation) {
        this.confirm = Objects.requireNonNull(confirmation, "confirmation");
    }

    /** Der Baum unterhalb der Wurzel, wie die Ablage ihn liefert. */
    public void setRoots(List<T> values) {
        roots = values == null ? List.of() : List.copyOf(values);
        rebuild();
    }

    /**
     * Zeigt nur Einträge, die {@code accepted} annimmt, samt ihren Ordnern; {@code null} hebt den Filter auf. Solange
     * gefiltert wird, ist Ziehen aus, denn die Positionen entsprächen nicht dem Baum.
     */
    public void setFilter(Predicate<T> accepted) {
        filter = accepted;
        setDragEnabled(accepted == null);
        rebuild();
    }

    /** Der Eintrag eines Baumknotens, null für die Wurzel. */
    @SuppressWarnings("unchecked")
    public T entryOf(Object node) {
        return node instanceof DefaultMutableTreeNode tn && tn.getUserObject() != null ? (T) tn.getUserObject() : null;
    }

    /** Die ausgewählten Einträge in Baumreihenfolge. */
    public List<T> selection() {
        int[] rows = tree.getSelectionRows();
        if (rows == null) {
            return List.of();
        }
        int[] sorted = rows.clone();
        java.util.Arrays.sort(sorted);
        List<T> selected = new ArrayList<>();
        for (int row : sorted) {
            T entry = entryOf(tree.getPathForRow(row).getLastPathComponent());
            // Ein Kind eines ebenfalls gewählten Ordners zieht mit dem Ordner, nicht noch einmal einzeln.
            if (entry != null && selected.stream().noneMatch(parent -> contains(parent, shape.id(entry)))) {
                selected.add(entry);
            }
        }
        return selected;
    }

    /**
     * Wohin etwas Neues gehört (etwa ein neuer Stern): der gewählte Ordner, beim gewählten Eintrag dessen Ordner, ohne
     * Auswahl die oberste Ebene ({@code null}).
     */
    public String targetFolderId() {
        TreePath path = tree.getSelectionPath();
        if (path == null) {
            return null;
        }
        T entry = entryOf(path.getLastPathComponent());
        if (entry != null && shape.isFolder(entry)) {
            return shape.id(entry);
        }
        T parent = path.getParentPath() == null ? null : entryOf(path.getParentPath().getLastPathComponent());
        return parent == null ? null : shape.id(parent);
    }

    /** Wählt die Einträge mit diesen IDs und klappt ihre Ordner auf. */
    public void select(List<String> ids) {
        List<TreePath> paths = new ArrayList<>();
        for (String id : ids) {
            DefaultMutableTreeNode node = find(rootNode, id);
            if (node != null) {
                paths.add(new TreePath(node.getPath()));
            }
        }
        tree.setSelectionPaths(paths.toArray(TreePath[]::new));
        if (!paths.isEmpty()) {
            tree.scrollPathToVisible(paths.get(0));
        }
    }

    /** Legt in {@code parentId} einen Ordner „Neuer Ordner“ an und startet das Umbenennen (Knopf und Menü). */
    public void createFolder(String parentId) {
        if (parentId != null) {
            collapsed.remove(parentId); // der neue Ordner soll sichtbar sein
        }
        String id = actions.createFolder(parentId, NEW_FOLDER);
        if (id == null) {
            return;
        }
        DefaultMutableTreeNode node = find(rootNode, id);
        if (node != null) {
            select(List.of(id));
            edit(new TreePath(node.getPath()), null);
        } else {
            // Die Ablage meldet den neuen Baum erst später (auf dem EDT nachgereicht): dann umbenennen.
            pendingEdit = id;
        }
    }

    /** Neuer Ordner neben der Auswahl: im gewählten Ordner bzw. im Ordner des gewählten Eintrags. */
    public void createFolder() {
        createFolder(targetFolderId());
    }

    /** Entfernt die Auswahl; ist ein Ordner mit Inhalt dabei, erst nach „wirklich“-Rückfrage. */
    public void removeSelected() {
        List<T> selected = selection();
        if (selected.isEmpty()) {
            return;
        }
        List<T> filled = selected.stream().filter(e -> shape.isFolder(e) && !shape.children(e).isEmpty()).toList();
        if (!filled.isEmpty()) {
            String question = filled.size() == 1
                    ? "Ordner „" + shape.name(filled.get(0)) + "“ samt Inhalt wirklich entfernen?"
                    : filled.size() + " Ordner samt Inhalt wirklich entfernen?";
            if (!confirm.test(tree, question)) {
                return;
            }
        }
        selected.forEach(entry -> actions.remove(shape.id(entry)));
    }

    /** Verschiebt die Auswahl ohne Maus an das Ende von {@code folderId} ({@code null} = oberste Ebene). */
    public boolean moveSelectedTo(String folderId) {
        List<T> selected = selection();
        if (selected.isEmpty() || !allowed(selected, folderId)) {
            return false;
        }
        return move(selected, new Target(folderId, -1));
    }

    /** Weitere Einträge des Kontextmenüs eines einzelnen Ordners, die der Nutzer des Steuerelements beiträgt. */
    private java.util.function.BiConsumer<String, JPopupMenu> folderItems = (id, menu) -> { };

    /** Trägt weitere Einträge in das Kontextmenü eines einzelnen Ordners bei (ID des Ordners, Menü). */
    public void folderItems(java.util.function.BiConsumer<String, JPopupMenu> items) {
        this.folderItems = java.util.Objects.requireNonNull(items, "items");
    }

    /** Weitere Einträge des Kontextmenüs eines einzelnen Blatts. */
    private java.util.function.BiConsumer<String, JPopupMenu> leafItems = (id, menu) -> { };

    /** Trägt weitere Einträge in das Kontextmenü eines einzelnen Blatts bei (ID des Eintrags, Menü). */
    public void leafItems(java.util.function.BiConsumer<String, JPopupMenu> items) {
        this.leafItems = java.util.Objects.requireNonNull(items, "items");
    }

    /** Das Kontextmenü zur aktuellen Auswahl (für Tests ohne Mausereignis). */
    public JPopupMenu menu() {
        JPopupMenu menu = new JPopupMenu();
        List<T> selected = selection();
        if (selected.isEmpty()) {
            menu.add(item(NEW_FOLDER, () -> createFolder(null)));
            return menu;
        }
        T first = selected.get(0);
        if (selected.size() == 1 && shape.isFolder(first)) {
            menu.add(item(NEW_SUBFOLDER, () -> createFolder(shape.id(first))));
            menu.add(item(RENAME, () -> edit(tree.getSelectionPath(), null)));
            folderItems.accept(shape.id(first), menu);
        } else {
            menu.add(item(NEW_FOLDER, this::createFolder));
            if (selected.size() == 1 && shape.renamable(first)) {
                menu.add(item(RENAME, () -> edit(tree.getSelectionPath(), null)));
            }
            if (selected.size() == 1) {
                leafItems.accept(shape.id(first), menu);
            }
        }
        JMenu moveTo = new JMenu(MOVE_TO + " …");
        moveTo.add(item(TOP_LEVEL, () -> moveSelectedTo(null)));
        addFolders(moveTo, roots, selected, 1);
        menu.add(moveTo);
        menu.addSeparator();
        menu.add(item(REMOVE, this::removeSelected));
        return menu;
    }

    /**
     * Übersetzt eine Ablagestelle: auf einen Ordner = hinein, ans Ende; zwischen Zeilen = an diese Stelle; auf einen
     * Eintrag = hinter ihn in seinen Ordner; auf die freie Fläche = oberste Ebene. {@code null}, wenn ein gezogener
     * Ordner in sich selbst oder seinen Unterbaum fiele.
     */
    Target target(List<T> moved, T onEntry, T parentOfEntry, int indexOfEntry, int childIndex) {
        Target target;
        if (onEntry == null) {
            target = new Target(null, childIndex);
        } else if (shape.isFolder(onEntry)) {
            target = new Target(shape.id(onEntry), childIndex);
        } else {
            target = new Target(parentOfEntry == null ? null : shape.id(parentOfEntry), indexOfEntry + 1);
        }
        return allowed(moved, target.folderId()) ? target : null;
    }

    // ------------------------------------------------------------------ intern

    private boolean allowed(List<T> moved, String folderId) {
        return folderId == null || moved.stream().noneMatch(entry -> contains(entry, folderId));
    }

    /** Ob {@code entry} selbst oder einer seiner Nachfahren die ID trägt. */
    private boolean contains(T entry, String id) {
        if (shape.id(entry).equals(id)) {
            return true;
        }
        return shape.isFolder(entry) && shape.children(entry).stream().anyMatch(child -> contains(child, id));
    }

    private boolean move(List<T> moved, Target target) {
        List<String> ids = moved.stream().map(shape::id).toList();
        if (target.folderId() != null) {
            collapsed.remove(target.folderId()); // hineingezogen = sichtbar
        }
        boolean done = actions.move(ids, target.folderId(), target.index());
        if (done) {
            select(ids);
        }
        return done;
    }

    private void addFolders(JMenu menu, List<T> level, List<T> moved, int depth) {
        for (T entry : level) {
            if (shape.isFolder(entry) && allowed(moved, shape.id(entry))) {
                String id = shape.id(entry);
                menu.add(item("    ".repeat(depth - 1) + shape.name(entry), () -> moveSelectedTo(id)));
                addFolders(menu, shape.children(entry), moved, depth + 1);
            }
        }
    }

    private void rebuild() {
        List<String> selected = selection().stream().map(shape::id).toList();
        // Ein laufendes Umbenennen übersteht das Neuaufbauen samt getipptem Text (Angelo 30.11.2026: der neue Ordner
        // stand nie im Umbenennen, weil die Meldung der Ablage es sofort wieder abbrach).
        String editingId = null;
        String typed = null;
        if (tree.isEditing()) {
            T entry = entryOf(tree.getEditingPath().getLastPathComponent());
            editingId = entry == null ? null : shape.id(entry);
            Object value = tree.getCellEditor().getCellEditorValue();
            typed = value == null ? null : value.toString();
        }
        rebuilding = true;
        try {
            if (tree.isEditing()) {
                tree.cancelEditing();
            }
            rootNode.removeAllChildren();
            for (T entry : roots) {
                DefaultMutableTreeNode node = node(entry);
                if (node != null) {
                    rootNode.add(node);
                }
            }
            model.reload();
            expand(rootNode);
            select(selected);
        } finally {
            rebuilding = false;
        }
        if (pendingEdit != null && find(rootNode, pendingEdit) != null) {
            String id = pendingEdit;
            pendingEdit = null;
            select(List.of(id));
            edit(new TreePath(find(rootNode, id).getPath()), null);
        } else if (editingId != null && find(rootNode, editingId) != null) {
            select(List.of(editingId));
            edit(new TreePath(find(rootNode, editingId).getPath()), typed);
        }
    }

    /**
     * Startet das Umbenennen von {@code path}, wenn der Eintrag umbenennbar ist; mit {@code text} statt des Namens im
     * Feld (nach einem Neuaufbau). Der Text ist ganz markiert, Tippen ersetzt ihn.
     */
    private void edit(TreePath path, String text) {
        T entry = path == null ? null : entryOf(path.getLastPathComponent());
        if (entry == null || !shape.renamable(entry)) {
            return;
        }
        if (!tree.isPathSelected(path) || tree.getSelectionCount() != 1) {
            tree.setSelectionPath(path); // das Feld prüft die Auswahl
        }
        tree.scrollPathToVisible(path);
        tree.startEditingAtPath(path);
        if (tree.isEditing()) {
            tree.editor.field().ifPresent(field -> {
                if (text != null) {
                    field.setText(text);
                }
                field.selectAll();
                field.requestFocusInWindow();
            });
        }
    }

    /** Ein Knoten samt Kindern; null, wenn der Filter weder ihn noch ein Kind annimmt. */
    private DefaultMutableTreeNode node(T entry) {
        DefaultMutableTreeNode node = new DefaultMutableTreeNode(entry, shape.isFolder(entry));
        for (T child : shape.isFolder(entry) ? shape.children(entry) : List.<T>of()) {
            DefaultMutableTreeNode built = node(child);
            if (built != null) {
                node.add(built);
            }
        }
        boolean accepted = filter == null || filter.test(entry);
        return accepted || node.getChildCount() > 0 ? node : null;
    }

    private void expand(DefaultMutableTreeNode parent) {
        for (int index = 0; index < parent.getChildCount(); index++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) parent.getChildAt(index);
            T entry = entryOf(child);
            // Beim Filtern alles offen, sonst alle außer den zugeklappten, auch neue.
            if (child.getChildCount() > 0 && (filter != null || !collapsed.contains(shape.id(entry)))) {
                tree.expandPath(new TreePath(child.getPath()));
                expand(child);
            }
        }
    }

    private void remember(TreePath path, boolean collapse) {
        T entry = entryOf(path.getLastPathComponent());
        if (rebuilding || filter != null || entry == null) {
            return;
        }
        if (collapse) {
            collapsed.add(shape.id(entry));
        } else {
            collapsed.remove(shape.id(entry));
        }
    }

    private DefaultMutableTreeNode find(DefaultMutableTreeNode parent, String id) {
        for (int index = 0; index < parent.getChildCount(); index++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) parent.getChildAt(index);
            if (shape.id(entryOf(child)).equals(id)) {
                return child;
            }
            DefaultMutableTreeNode deeper = find(child, id);
            if (deeper != null) {
                return deeper;
            }
        }
        return null;
    }

    private void popup(MouseEvent event) {
        if (event.isPopupTrigger()) {
            menu().show(tree, event.getX(), event.getY());
        }
    }

    private void bind(int key, String name, Runnable action) {
        tree.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), name);
        tree.getActionMap().put(name, new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    /** Doppelklickzeit des Systems; ohne Angabe die übliche Vorgabe von Windows. */
    private static int doubleClickInterval() {
        Object value = java.awt.Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval");
        return value instanceof Integer millis && millis > 0 ? millis : DEFAULT_DOUBLE_CLICK_MILLIS;
    }

    private static JMenuItem item(String text, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> action.run());
        return item;
    }

    /** Ziehen gibt es nur mit Bildschirm ({@code JTree} wirft sonst, etwa in Tests ohne Anzeige). */
    private void setDragEnabled(boolean enabled) {
        if (!GraphicsEnvironment.isHeadless()) {
            tree.setDragEnabled(enabled);
        }
    }

    /** Umbenennen im Baum geht an die Ablage, statt den Knoten zu überschreiben; nur Ordner sind umbenennbar. */
    private final class Model extends DefaultTreeModel {
        Model(DefaultMutableTreeNode root) {
            super(root);
        }

        @Override
        public void valueForPathChanged(TreePath path, Object value) {
            T entry = entryOf(path.getLastPathComponent());
            String name = value == null ? "" : value.toString().trim();
            // Ein Ordner braucht einen Namen; ein leerer Name bei einem Blatt setzt ihn zurück (Originalname).
            if (entry == null || !shape.renamable(entry)) {
                return;
            }
            boolean allowed = !name.isEmpty() || !shape.isFolder(entry);
            if (allowed && !name.equals(shape.name(entry))) {
                actions.rename(shape.id(entry), name);
            }
        }
    }

    /** Das Umbenennen-Feld im Baum; startet nur ohne Ereignis (F2, Menü, Klick auf den gewählten Namen). */
    private final class Editor extends DefaultTreeCellEditor {
        Editor(JTree owner) {
            super(owner, new DefaultTreeCellRenderer());
        }

        @Override
        public boolean isCellEditable(java.util.EventObject event) {
            // Nie direkt per Mausereignis: Der Klick wählt bzw. öffnet; den Klick auf den schon gewählten Namen
            // übersetzt der Baum selbst verzögert (ein Doppelklick klappt dann nur).
            TreePath path = tree.getSelectionPath();
            T entry = path == null ? null : entryOf(path.getLastPathComponent());
            return event == null && entry != null && shape.renamable(entry) && super.isCellEditable(null);
        }

        java.util.Optional<javax.swing.text.JTextComponent> field() {
            return realEditor instanceof javax.swing.DefaultCellEditor cell
                    && cell.getComponent() instanceof javax.swing.text.JTextComponent text
                    ? java.util.Optional.of(text) : java.util.Optional.empty();
        }
    }

    /** Der Baum: füllt die Höhe (Ablegen und Rechtsklick auf der freien Fläche) und zeichnet eine deutliche Marke. */
    private final class Tree extends NavigationTree {
        private final Editor editor;
        /** Zeile, deren Name beim Drücken schon allein gewählt war: Ein Klick darauf benennt nach kurzer Pause um. */
        private TreePath armed;
        private final javax.swing.Timer renameDelay;

        Tree(DefaultTreeModel model) {
            super(model, "Ordnerbaum");
            editor = new Editor(this);
            setCellEditor(editor);
            renameDelay = new javax.swing.Timer(doubleClickInterval(), e -> renameArmed());
            renameDelay.setRepeats(false);
        }

        /**
         * Wie im Explorer: Ein einfacher Klick auf den Namen, der schon allein gewählt ist, startet nach der
         * Doppelklickzeit das Umbenennen; ein zweiter Klick (Doppelklick), Ziehen oder ein anderer Klick bricht ab.
         * Geprüft vor allen anderen Mauszuhörern, denn die Auswahl ändert sich schon beim Drücken.
         */
        @Override
        protected void processMouseEvent(MouseEvent event) {
            switch (event.getID()) {
                case MouseEvent.MOUSE_PRESSED -> pressed(event);
                case MouseEvent.MOUSE_CLICKED -> clicked(event);
                default -> {
                }
            }
            super.processMouseEvent(event);
        }

        void pressed(MouseEvent event) {
            renameDelay.stop();
            TreePath path = getPathForLocation(event.getX(), event.getY());
            T entry = path == null ? null : entryOf(path.getLastPathComponent());
            boolean plain = SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 1
                    && !event.isControlDown() && !event.isShiftDown() && !event.isMetaDown();
            armed = plain && entry != null && !isEditing() && getSelectionCount() == 1
                    && isPathSelected(path) && shape.renamable(entry) ? path : null;
        }

        void clicked(MouseEvent event) {
            TreePath path = getPathForLocation(event.getX(), event.getY());
            if (armed != null && event.getClickCount() == 1 && armed.equals(path)) {
                renameDelay.restart();
            } else {
                armed = null;
            }
        }

        @Override
        protected void processMouseMotionEvent(MouseEvent event) {
            if (event.getID() == MouseEvent.MOUSE_DRAGGED) {
                armed = null;
                renameDelay.stop();
            }
            super.processMouseMotionEvent(event);
        }

        private void renameArmed() {
            TreePath path = armed;
            armed = null;
            if (path != null && !isEditing() && getSelectionCount() == 1 && isPathSelected(path)
                    && !typingElsewhere()) {
                edit(path, null);
            }
        }

        /** Ob der Nutzer inzwischen in ein Eingabefeld außerhalb des Baums gewechselt ist (dann nicht umbenennen). */
        private boolean typingElsewhere() {
            java.awt.Component owner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            return owner instanceof javax.swing.text.JTextComponent text && text.isEditable()
                    && !SwingUtilities.isDescendingFrom(owner, this);
        }

        @Override
        public String convertValueToText(Object value, boolean selected, boolean expanded, boolean leaf, int row,
                                         boolean focus) {
            T entry = entryOf(value);
            return entry == null ? "" : shape.name(entry);
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return getParent() != null && getPreferredSize().height < getParent().getHeight();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            JTree.DropLocation location = getDropLocation();
            if (location == null || !dropAccepted) {
                return;
            }
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setColor(Comic.INK);
                Rectangle mark = mark(location);
                if (mark != null) {
                    g.fill(mark);
                }
            } finally {
                g.dispose();
            }
        }

        /** Einfügemarke: dicke Linie zwischen Zeilen; auf einem Ordner ein Rahmen um die Zeile. */
        private Rectangle mark(JTree.DropLocation location) {
            TreePath path = location.getPath();
            if (path == null) {
                Rectangle last = getRowCount() == 0 ? null : getRowBounds(getRowCount() - 1);
                return last == null ? new Rectangle(0, 0, getWidth(), 3)
                        : new Rectangle(0, last.y + last.height - 1, getWidth(), 3);
            }
            if (location.getChildIndex() < 0) {
                Rectangle row = getPathBounds(path);
                if (row == null) {
                    return null;
                }
                // Hinein: gelbe Fläche unter der Zeile wäre verdeckt; ein Unterstrich über die ganze Zeile genügt.
                return new Rectangle(row.x, row.y + row.height - 2, Math.max(row.width, getWidth() - row.x), 2);
            }
            DefaultMutableTreeNode parent = (DefaultMutableTreeNode) path.getLastPathComponent();
            int index = location.getChildIndex();
            Rectangle near;
            int y;
            if (index < parent.getChildCount()) {
                near = getPathBounds(path.pathByAddingChild(parent.getChildAt(index)));
                y = near == null ? -1 : near.y - 1;
            } else if (parent.getChildCount() > 0) {
                near = getPathBounds(path.pathByAddingChild(parent.getChildAt(parent.getChildCount() - 1)));
                y = near == null ? -1 : near.y + near.height - 1;
            } else {
                near = getPathBounds(path);
                y = near == null ? -1 : near.y + near.height - 1;
            }
            return near == null ? null : new Rectangle(near.x, y, getWidth() - near.x, 3);
        }
    }

    /** Zieht Ordner und Einträge über ihre IDs. */
    private final class Transfer extends TransferHandler {
        @Override
        public int getSourceActions(JComponent component) {
            return MOVE;
        }

        @Override
        protected Transferable createTransferable(JComponent component) {
            List<T> selection = selection();
            if (selection.isEmpty() || filter != null) {
                return null;
            }
            dragged = selection;
            return new Transferable() {
                @Override
                public DataFlavor[] getTransferDataFlavors() {
                    return new DataFlavor[]{FLAVOR};
                }

                @Override
                public boolean isDataFlavorSupported(DataFlavor flavor) {
                    return FLAVOR.equals(flavor);
                }

                @Override
                public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                    if (!isDataFlavorSupported(flavor)) {
                        throw new UnsupportedFlavorException(flavor);
                    }
                    return Collections.unmodifiableList(selection);
                }
            };
        }

        @Override
        public boolean canImport(TransferSupport support) {
            boolean ok = target(support) != null;
            if (ok && external(support) && (support.getSourceDropActions() & COPY) != 0) {
                support.setDropAction(COPY);
            }
            dropAccepted = ok;
            tree.repaint();
            return ok;
        }

        @Override
        public boolean importData(TransferSupport support) {
            Target target = target(support);
            if (target == null) {
                return false;
            }
            if (!external(support)) {
                return move(dragged, target);
            }
            try {
                if (target.folderId() != null) {
                    collapsed.remove(target.folderId()); // hineingezogen = sichtbar
                }
                return externalDrop.test(support.getTransferable().getTransferData(externalFlavor), target);
            } catch (UnsupportedFlavorException | java.io.IOException e) {
                return false;
            }
        }

        /** Ob von außen gezogen wird (nicht aus diesem Baum) und das Format angenommen wird. */
        private boolean external(TransferSupport support) {
            return dragged == null && externalFlavor != null && support.isDataFlavorSupported(externalFlavor);
        }

        @Override
        protected void exportDone(JComponent source, Transferable data, int action) {
            dragged = null;
            dropAccepted = false;
            tree.repaint();
        }

        private Target target(TransferSupport support) {
            if (filter != null || !support.isDrop()) {
                return null;
            }
            List<T> moved;
            if (dragged != null && support.isDataFlavorSupported(FLAVOR)) {
                moved = dragged;
            } else if (external(support)) {
                moved = List.of();
            } else {
                return null;
            }
            JTree.DropLocation location = (JTree.DropLocation) support.getDropLocation();
            TreePath path = location.getPath();
            if (path == null) {
                return new Target(null, -1); // unterhalb der letzten Zeile: oberste Ebene, ans Ende
            }
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
            T onEntry = entryOf(node);
            T parent = null;
            int index = -1;
            if (onEntry != null && !shape.isFolder(onEntry)) {
                DefaultMutableTreeNode parentNode = (DefaultMutableTreeNode) node.getParent();
                parent = entryOf(parentNode);
                index = parentNode.getIndex(node);
            }
            return FolderTree.this.target(moved, onEntry, parent, index, location.getChildIndex());
        }
    }
}
