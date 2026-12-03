package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.chat.VirtualAttachments;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import javax.swing.JComponent;
import javax.swing.JTree;
import javax.swing.TransferHandler;
import javax.swing.tree.TreePath;

/**
 * Elemente aus den Bäumen des Command Deck in den Chat ziehen (Angelo 03.12.2026: wie aus dem Quellenbaum, „alles aus
 * dem Baum als virtuellen Dateianhang“). Derselbe Weg in jedem Bereich: Der Bereich sagt nur, welcher Knoten welches
 * Element ist und wie seine Textansicht den Text liest; Ordner, Bibliotheken und Gruppen liefern nichts. Kopieren
 * (Strg+C) gibt weiter die Namen als Text.
 */
final class DeckChatDrag {

    private DeckChatDrag() {
    }

    /**
     * @param tree der Baum des Bereichs
     * @param item das Element hinter einem gewählten Pfad, {@code null} für Knoten ohne Text (Ordner, Gruppen); läuft
     *             auf dem EDT, darf also nichts laden, nur festhalten, wie später gelesen wird
     */
    static void install(JTree tree, Function<TreePath, VirtualAttachments.Item> item) {
        Objects.requireNonNull(item, "item");
        tree.setTransferHandler(new TransferHandler() {
            @Override
            public int getSourceActions(JComponent component) {
                return COPY;
            }

            @Override
            protected Transferable createTransferable(JComponent component) {
                List<VirtualAttachments.Item> items = items(tree, item);
                return items.isEmpty() ? null : transferable(items);
            }
        });
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            tree.setDragEnabled(true);
        }
    }

    /** Die Elemente der gewählten Knoten in Baumreihenfolge, ohne Knoten ohne Text. */
    static List<VirtualAttachments.Item> items(JTree tree, Function<TreePath, VirtualAttachments.Item> item) {
        TreePath[] paths = tree.getSelectionPaths();
        if (paths == null) {
            return List.of();
        }
        List<TreePath> ordered = new ArrayList<>(List.of(paths));
        ordered.sort(java.util.Comparator.comparingInt(tree::getRowForPath));
        List<VirtualAttachments.Item> items = new ArrayList<>();
        for (TreePath path : ordered) {
            VirtualAttachments.Item found = item.apply(path);
            if (found != null) {
                items.add(found);
            }
        }
        return items;
    }

    /** Die Übergabe: die Elemente für den Chat und ihre Namen als Text. */
    static Transferable transferable(List<VirtualAttachments.Item> items) {
        VirtualAttachments.Drop drop = new VirtualAttachments.Drop(items);
        String names = String.join("\n", items.stream().map(VirtualAttachments.Item::name).toList());
        return new Transferable() {
            @Override
            public DataFlavor[] getTransferDataFlavors() {
                return new DataFlavor[]{VirtualAttachments.FLAVOR, DataFlavor.stringFlavor};
            }

            @Override
            public boolean isDataFlavorSupported(DataFlavor flavor) {
                return VirtualAttachments.FLAVOR.equals(flavor) || DataFlavor.stringFlavor.equals(flavor);
            }

            @Override
            public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                if (VirtualAttachments.FLAVOR.equals(flavor)) {
                    return drop;
                }
                if (DataFlavor.stringFlavor.equals(flavor)) {
                    return names;
                }
                throw new UnsupportedFlavorException(flavor);
            }
        };
    }
}
