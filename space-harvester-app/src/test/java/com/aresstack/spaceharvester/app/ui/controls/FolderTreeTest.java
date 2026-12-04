package com.aresstack.spaceharvester.app.ui.controls;

import org.junit.jupiter.api.Test;

import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class FolderTreeTest {

    /** Testeintrag: Ordner mit Kindern oder Blatt. */
    record Entry(String id, String name, boolean folder, List<Entry> children) {
        static Entry leaf(String id) {
            return new Entry(id, "Seite " + id, false, List.of());
        }

        static Entry folder(String id, Entry... children) {
            return new Entry(id, "Ordner " + id, true, List.of(children));
        }
    }

    static final FolderTree.Shape<Entry> SHAPE = new FolderTree.Shape<>() {
        @Override
        public String id(Entry entry) {
            return entry.id();
        }

        @Override
        public boolean isFolder(Entry entry) {
            return entry.folder();
        }

        @Override
        public List<Entry> children(Entry entry) {
            return entry.children();
        }

        @Override
        public String name(Entry entry) {
            return entry.name();
        }
    };

    /** Merkt sich die Wünsche an die Ablage. */
    static class Recorder implements FolderTree.Actions {
        final List<String> calls = new ArrayList<>();

        @Override
        public String createFolder(String parentId, String name) {
            calls.add("create " + parentId + " " + name);
            return null;
        }

        @Override
        public void rename(String id, String name) {
            calls.add("rename " + id + " " + name);
        }

        @Override
        public void remove(String id) {
            calls.add("remove " + id);
        }

        @Override
        public boolean move(List<String> ids, String targetFolderId, int index) {
            calls.add("move " + ids + " " + targetFolderId + " " + index);
            return true;
        }
    }

    private static <V> V onEdt(Supplier<V> work) throws Exception {
        Object[] result = new Object[1];
        SwingUtilities.invokeAndWait(() -> result[0] = work.get());
        @SuppressWarnings("unchecked")
        V value = (V) result[0];
        return value;
    }

    private static final Entry B = Entry.folder("b", Entry.leaf("b1"));
    private static final Entry A = Entry.folder("a", Entry.leaf("a1"), B);
    private static final Entry X = Entry.leaf("x");

    private static FolderTree<Entry> tree(Recorder recorder) {
        FolderTree<Entry> tree = new FolderTree<>(SHAPE, recorder);
        tree.setRoots(List.of(A, X));
        return tree;
    }

    @Test
    void dropTargetsFollowTheInsertMarkAndNeverPutAFolderIntoItself() throws Exception {
        Recorder recorder = new Recorder();
        FolderTree<Entry> tree = onEdt(() -> tree(recorder));
        // Auf einen Ordner: hinein an die Stelle der Marke.
        assertThat(tree.target(List.of(X), A, null, -1, 1)).isEqualTo(new FolderTree.Target("a", 1));
        // Auf einen Eintrag: hinter ihn in seinen Ordner.
        assertThat(tree.target(List.of(X), Entry.leaf("a1"), A, 0, -1)).isEqualTo(new FolderTree.Target("a", 1));
        // Freie Fläche bzw. oberste Ebene.
        assertThat(tree.target(List.of(B), null, null, -1, 0)).isEqualTo(new FolderTree.Target(null, 0));
        // Ordner in sich selbst oder seinen Unterbaum: abgelehnt.
        assertThat(tree.target(List.of(A), A, null, -1, 0)).isNull();
        assertThat(tree.target(List.of(A), B, null, -1, 0)).isNull();
    }

    /**
     * Angelo 04.12.2026: Einträge lassen sich zusätzlich in einem fremden Format hinausziehen (Artefakte in den Chat);
     * das Verschieben im Baum bleibt, und ohne passenden Eintrag fehlt das Format.
     */
    @Test
    void draggedEntriesAlsoCarryTheExportFormat() throws Exception {
        java.awt.datatransfer.DataFlavor chat = new java.awt.datatransfer.DataFlavor(String.class, "Chat");
        Recorder recorder = new Recorder();
        FolderTree<Entry> tree = onEdt(() -> {
            FolderTree<Entry> built = tree(recorder);
            built.exportAlso(chat, entries -> {
                List<String> leaves = entries.stream().filter(entry -> !entry.folder()).map(Entry::id).toList();
                return leaves.isEmpty() ? null : String.join(",", leaves);
            });
            return built;
        });
        java.awt.datatransfer.Transferable leaf = onEdt(() -> exported(tree, List.of("x")));
        assertThat(leaf.isDataFlavorSupported(chat)).isTrue();
        assertThat(leaf.getTransferData(chat)).isEqualTo("x");
        java.awt.datatransfer.Transferable folder = onEdt(() -> exported(tree, List.of("a")));
        assertThat(folder.isDataFlavorSupported(chat)).as("Ordner allein: kein Chat-Format").isFalse();
        assertThat(folder.getTransferDataFlavors()).hasSize(1);
    }

    private static java.awt.datatransfer.Transferable exported(FolderTree<Entry> tree, List<String> ids) {
        tree.select(ids);
        java.awt.datatransfer.Clipboard clipboard = new java.awt.datatransfer.Clipboard("test");
        tree.component().getTransferHandler().exportToClipboard(tree.component(), clipboard,
                javax.swing.TransferHandler.COPY);
        return clipboard.getContents(null);
    }

    @Test
    void selectionMovesAsBlockWithoutMouseAndOffersOnlyAllowedFolders() throws Exception {
        Recorder recorder = new Recorder();
        FolderTree<Entry> tree = onEdt(() -> tree(recorder));
        JPopupMenu menu = onEdt(() -> {
            tree.select(List.of("x", "a"));
            return tree.menu();
        });
        assertThat(onEdt(() -> tree.selection().stream().map(Entry::id).toList())).containsExactly("a", "x");
        JMenu moveTo = (JMenu) java.util.Arrays.stream(menu.getComponents())
                .filter(c -> c instanceof JMenu m && m.getText().startsWith(FolderTree.MOVE_TO)).findFirst()
                .orElseThrow();
        // Ordner a ist gewählt: weder a noch sein Unterordner b dürfen Ziel sein.
        assertThat(java.util.Arrays.stream(moveTo.getMenuComponents()).map(c -> ((JMenuItem) c).getText()).toList())
                .containsExactly(FolderTree.TOP_LEVEL);

        onEdt(() -> {
            tree.select(List.of("x"));
            return tree.moveSelectedTo("b");
        });
        assertThat(recorder.calls).containsExactly("move [x] b -1");
    }

    @Test
    void aSingleFolderGetsTheItemsTheOwnerContributes() throws Exception {
        Recorder recorder = new Recorder();
        FolderTree<Entry> tree = onEdt(() -> tree(recorder));
        List<String> asked = new ArrayList<>();
        JPopupMenu menu = onEdt(() -> {
            tree.folderItems((id, popup) -> {
                asked.add(id);
                popup.add(new JMenuItem("Korb füllen …"));
            });
            tree.select(List.of("a"));
            return tree.menu();
        });
        assertThat(asked).containsExactly("a");
        assertThat(java.util.Arrays.stream(menu.getComponents()).filter(c -> c instanceof JMenuItem)
                .map(c -> ((JMenuItem) c).getText()).toList()).contains("Korb füllen …");

        JPopupMenu leaf = onEdt(() -> {
            tree.select(List.of("x"));
            return tree.menu();
        });
        assertThat(asked).as("nur für einen einzelnen Ordner").containsExactly("a");
        assertThat(leaf.getComponents()).noneMatch(c -> c instanceof JMenuItem m && m.getText().startsWith("Korb"));
    }

    @Test
    void removeAsksOnlyForFoldersWithContent() throws Exception {
        Recorder recorder = new Recorder();
        List<String> questions = new ArrayList<>();
        FolderTree<Entry> tree = onEdt(() -> tree(recorder));
        onEdt(() -> {
            tree.setConfirmation((parent, question) -> {
                questions.add(question);
                return false;
            });
            tree.select(List.of("x"));
            tree.removeSelected();
            tree.select(List.of("a"));
            tree.removeSelected();
            return null;
        });
        assertThat(recorder.calls).containsExactly("remove x");
        assertThat(questions).containsExactly("Ordner „Ordner a“ samt Inhalt wirklich entfernen?");
    }

    @Test
    void newStarGoesIntoSelectedFolderOrTopLevel() throws Exception {
        FolderTree<Entry> tree = onEdt(() -> tree(new Recorder()));
        assertThat(onEdt(tree::targetFolderId)).isNull();
        onEdt(() -> {
            tree.select(List.of("b1"));
            return null;
        });
        assertThat(onEdt(tree::targetFolderId)).isEqualTo("b");
        onEdt(() -> {
            tree.select(List.of("a"));
            return null;
        });
        assertThat(onEdt(tree::targetFolderId)).isEqualTo("a");
    }

    @Test
    void filterKeepsMatchingEntriesWithTheirFoldersAndSelectionSurvivesRebuild() throws Exception {
        FolderTree<Entry> tree = onEdt(() -> tree(new Recorder()));
        int rows = onEdt(() -> {
            tree.select(List.of("b1"));
            tree.setFilter(entry -> entry.id().equals("b1"));
            return tree.component().getRowCount();
        });
        assertThat(rows).isEqualTo(3); // a › b › b1
        assertThat(onEdt(() -> tree.selection().stream().map(Entry::id).toList())).containsExactly("b1");
        int all = onEdt(() -> {
            tree.setFilter(null);
            return tree.component().getRowCount();
        });
        assertThat(all).isEqualTo(5);
    }

    @Test
    void renameInTheTreeGoesToTheStoreOnlyForFolders() throws Exception {
        Recorder recorder = new Recorder();
        FolderTree<Entry> tree = onEdt(() -> tree(recorder));
        onEdt(() -> {
            javax.swing.tree.TreePath a = tree.component().getPathForRow(0);
            javax.swing.tree.TreePath x = tree.component().getPathForRow(4);
            tree.component().getModel().valueForPathChanged(a, "Projekt");
            tree.component().getModel().valueForPathChanged(x, "egal");
            return null;
        });
        assertThat(recorder.calls).containsExactly("rename a Projekt");
    }

    /** Ablage, die einen neuen Ordner „n“ anlegt, den Baum aber erst später meldet (wie die App per invokeLater). */
    static final class LateRecorder extends Recorder {
        @Override
        public String createFolder(String parentId, String name) {
            super.createFolder(parentId, name);
            return "n";
        }
    }

    private static String editingId(FolderTree<Entry> tree) {
        javax.swing.tree.TreePath path = tree.component().getEditingPath();
        Entry entry = path == null ? null : tree.entryOf(path.getLastPathComponent());
        return entry == null ? null : entry.id();
    }

    @Test
    void aNewFolderStartsRenamingEvenWhenTheStoreReportsTheTreeLater() throws Exception {
        LateRecorder recorder = new LateRecorder();
        FolderTree<Entry> tree = onEdt(() -> tree(recorder));
        onEdt(() -> {
            tree.createFolder(null);
            return null;
        });
        assertThat(recorder.calls).containsExactly("create null " + FolderTree.NEW_FOLDER);
        String editing = onEdt(() -> {
            tree.setRoots(List.of(A, X, new Entry("n", FolderTree.NEW_FOLDER, true, List.of())));
            return editingId(tree);
        });
        assertThat(editing).isEqualTo("n");
    }

    @Test
    void editingSurvivesARebuildWithTheTypedText() throws Exception {
        Recorder recorder = new Recorder();
        FolderTree<Entry> tree = onEdt(() -> tree(recorder));
        Object[] state = onEdt(() -> {
            tree.rename("a");
            javax.swing.text.JTextComponent field = field(tree);
            field.setText("Projekt");
            tree.setRoots(List.of(A, X));
            return new Object[]{editingId(tree), field(tree).getText()};
        });
        assertThat(state).containsExactly("a", "Projekt");
        onEdt(() -> tree.component().stopEditing());
        assertThat(recorder.calls).containsExactly("rename a Projekt");
    }

    private static javax.swing.text.JTextComponent field(FolderTree<Entry> tree) {
        return tree.editorField();
    }

    /**
     * ADR 0053 §5: Ein Eintrag darf Kinder tragen, wenn die Ablage es erlaubt (ein Dokument mit Anhängen). Ablegen auf
     * ihn legt hinein, seine Kinder stehen im Baum unter ihm.
     */
    @Test
    void anEntryThatHoldsChildrenTakesADropAndShowsItsChildren() throws Exception {
        Recorder recorder = new Recorder();
        FolderTree.Shape<Entry> holding = new FolderTree.Shape<>() {
            @Override
            public String id(Entry entry) {
                return SHAPE.id(entry);
            }

            @Override
            public boolean isFolder(Entry entry) {
                return SHAPE.isFolder(entry);
            }

            @Override
            public boolean holdsChildren(Entry entry) {
                return entry.folder() || entry.id().startsWith("d");
            }

            @Override
            public List<Entry> children(Entry entry) {
                return SHAPE.children(entry);
            }

            @Override
            public String name(Entry entry) {
                return SHAPE.name(entry);
            }
        };
        Entry document = new Entry("d1", "Dokument", false, List.of(Entry.leaf("g1")));
        int[] rows = new int[1];
        FolderTree<Entry> tree = onEdt(() -> {
            FolderTree<Entry> built = new FolderTree<>(holding, recorder);
            built.setRoots(List.of(document, X));
            rows[0] = built.component().getRowCount();
            return built;
        });
        assertThat(rows[0]).as("der Anhang steht unter dem Dokument").isEqualTo(3);
        assertThat(tree.target(List.of(X), document, null, -1, -1)).isEqualTo(new FolderTree.Target("d1", -1));
        assertThat(tree.target(List.of(X), X, null, 1, -1)).as("ein gewöhnlicher Eintrag: dahinter")
                .isEqualTo(new FolderTree.Target(null, 2));
    }

    @Test
    void leavesAreRenamableWhenTheShapeAllowsItAndAnEmptyNameResetsThem() throws Exception {
        Recorder recorder = new Recorder();
        FolderTree.Shape<Entry> all = new FolderTree.Shape<>() {
            @Override
            public String id(Entry entry) {
                return SHAPE.id(entry);
            }

            @Override
            public boolean isFolder(Entry entry) {
                return SHAPE.isFolder(entry);
            }

            @Override
            public List<Entry> children(Entry entry) {
                return SHAPE.children(entry);
            }

            @Override
            public String name(Entry entry) {
                return SHAPE.name(entry);
            }

            @Override
            public boolean renamable(Entry entry) {
                return true;
            }
        };
        List<String> menu = onEdt(() -> {
            FolderTree<Entry> tree = new FolderTree<>(all, recorder);
            tree.setRoots(List.of(A, X));
            javax.swing.tree.TreePath a = tree.component().getPathForRow(0);
            javax.swing.tree.TreePath x = tree.component().getPathForRow(4);
            tree.component().getModel().valueForPathChanged(x, "Alias");
            tree.component().getModel().valueForPathChanged(x, "");
            tree.component().getModel().valueForPathChanged(a, "");
            tree.select(List.of("x"));
            return java.util.Arrays.stream(tree.menu().getComponents()).filter(c -> c instanceof JMenuItem)
                    .map(c -> ((JMenuItem) c).getText()).toList();
        });
        assertThat(recorder.calls).containsExactly("rename x Alias", "rename x ");
        assertThat(menu).contains(FolderTree.RENAME);
    }

    @Test
    void aClickOnTheAlreadySelectedNameStartsRenamingAfterTheDoubleClickTime() throws Exception {
        Recorder recorder = new Recorder();
        FolderTree<Entry> tree = onEdt(() -> {
            FolderTree<Entry> made = tree(recorder);
            made.component().setSize(300, 400);
            made.select(List.of("a"));
            return made;
        });
        onEdt(() -> {
            java.awt.Rectangle row = tree.component().getRowBounds(0);
            click(tree, row.x + 5, row.y + row.height / 2, 1);
            return null;
        });
        long until = System.currentTimeMillis() + 5_000;
        while (!onEdt(() -> tree.isEditing()) && System.currentTimeMillis() < until) {
            Thread.sleep(50);
        }
        assertThat(onEdt(() -> editingId(tree))).isEqualTo("a");
    }

    @Test
    void aClickOnANotYetSelectedNameOnlySelects() throws Exception {
        Recorder recorder = new Recorder();
        FolderTree<Entry> tree = onEdt(() -> {
            FolderTree<Entry> made = tree(recorder);
            made.component().setSize(300, 400);
            made.select(List.of("x"));
            return made;
        });
        onEdt(() -> {
            java.awt.Rectangle row = tree.component().getRowBounds(0);
            click(tree, row.x + 5, row.y + row.height / 2, 1);
            return null;
        });
        Thread.sleep(1_000);
        assertThat(onEdt(() -> tree.isEditing())).isFalse();
    }

    private static void click(FolderTree<Entry> tree, int x, int y, int count) {
        java.awt.Component target = tree.component();
        long now = System.currentTimeMillis();
        tree.click(new java.awt.event.MouseEvent(target, java.awt.event.MouseEvent.MOUSE_PRESSED, now,
                        java.awt.event.InputEvent.BUTTON1_DOWN_MASK, x, y, count, false,
                        java.awt.event.MouseEvent.BUTTON1),
                new java.awt.event.MouseEvent(target, java.awt.event.MouseEvent.MOUSE_CLICKED, now, 0, x, y, count,
                        false, java.awt.event.MouseEvent.BUTTON1));
    }
}
