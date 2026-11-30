package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.controls.NavigationTree;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTreeIcons;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTreeRenderer;
import com.aresstack.spaceharvester.deck.files.FileEntry;
import com.aresstack.spaceharvester.deck.files.FileSource;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;

/**
 * Der Dateibaum: derselbe Baum wie die Wissensquellen ({@link NavigationTree}), Ordner als Ordner, Dateien mit dem
 * Symbol ihrer Art. Er zeigt, was der Browser schon gelesen hat, und liest selbst nichts vom Dateisystem; Aufklappen
 * eines noch nicht gelesenen Ordners und ein Klick öffnen über den Browser.
 */
final class FileNavigationTree extends NavigationTree {
    private final DefaultMutableTreeNode root;
    private final DefaultTreeModel model;
    private final Map<String, DefaultMutableTreeNode> nodes = new HashMap<>();
    private final Set<String> loaded = new HashSet<>();
    private final Consumer<FileEntry> open;
    private boolean updating;

    FileNavigationTree(Consumer<FileEntry> open) {
        super(new DefaultTreeModel(new DefaultMutableTreeNode()), "Dateiexplorer");
        this.model = (DefaultTreeModel) getModel();
        this.root = (DefaultMutableTreeNode) model.getRoot();
        this.open = open;
        setCellRenderer(new NavigationTreeRenderer() {
            @Override
            protected String text(Object item) {
                return item instanceof FileEntry entry ? entry.name() : null;
            }

            @Override
            protected javax.swing.Icon icon(Object item, boolean leaf, boolean expanded) {
                if (item instanceof FileEntry entry) {
                    return entry.directory() ? NavigationTreeIcons.FOLDER : FilesIcons.forName(entry.name());
                }
                return null;
            }

            @Override
            protected String tip(Object item) {
                return item instanceof FileEntry entry ? entry.location() : null;
            }
        });
        onExpand(path -> {
            FileEntry entry = entry(path);
            if (!updating && entry != null && entry.directory() && !loaded.contains(entry.location())) {
                open.accept(entry);
            }
        });
        onActivate(path -> open(entry(path)));
    }

    private void open(FileEntry entry) {
        if (entry != null) {
            open.accept(entry);
        }
    }

    TreePath pathFor(String location) {
        var node = nodes.get(location);
        return node != null && node.getRoot() == root ? new TreePath(node.getPath()) : null;
    }

    private static FileEntry entry(TreePath path) {
        if (path == null) {
            return null;
        }
        Object item = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
        return item instanceof FileEntry file ? file : null;
    }

    void showFolder(FileSource source, String folder, List<FileEntry> entries) {
        updating = true;
        try {
            var parent = ensureFolder(source, folder);
            var expanded = getExpandedDescendants(new TreePath(root.getPath()));
            List<TreePath> previous = expanded == null ? List.of() : java.util.Collections.list(expanded);
            parent.removeAllChildren();
            for (FileEntry entry : entries) {
                var child = nodes.computeIfAbsent(entry.location(), ignored -> node(entry));
                child.setUserObject(entry);
                parent.add(child);
            }
            loaded.add(folder);
            model.nodeStructureChanged(parent);
            expandPath(new TreePath(root.getPath()));
            for (TreePath path : previous) {
                var last = (DefaultMutableTreeNode) path.getLastPathComponent();
                if (last.getRoot() == root) {
                    expandPath(new TreePath(last.getPath()));
                }
            }
            var path = new TreePath(parent.getPath());
            makeVisible(path);
            expandPath(path);
        } finally {
            updating = false;
        }
    }

    private DefaultMutableTreeNode ensureFolder(FileSource source, String folder) {
        ArrayDeque<String> ancestors = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        String current = folder;
        while (current != null && seen.add(current)) {
            var existing = nodes.get(current);
            if (existing != null && existing.getRoot() == root) {
                break;
            }
            ancestors.push(current);
            current = source.parent(current).orElse(null);
        }
        var parent = current == null ? root : nodes.getOrDefault(current, root);
        while (!ancestors.isEmpty()) {
            String next = ancestors.pop();
            var child = nodes.computeIfAbsent(next, key -> node(new FileEntry(
                    FilesWorkspace.folderName(key), key, true, 0, null)));
            if (parent.getChildCount() == 1 && ((DefaultMutableTreeNode) parent.getFirstChild()).getUserObject() instanceof String) {
                parent.removeAllChildren();
            }
            parent.add(child);
            model.nodeStructureChanged(parent);
            parent = child;
        }
        return parent;
    }

    private static DefaultMutableTreeNode node(FileEntry entry) {
        var node = new DefaultMutableTreeNode(entry, entry.directory());
        if (entry.directory()) {
            node.add(new DefaultMutableTreeNode("Aufklappen zum Laden", false));
        }
        return node;
    }
}
