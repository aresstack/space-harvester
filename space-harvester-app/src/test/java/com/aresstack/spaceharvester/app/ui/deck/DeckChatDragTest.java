package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.chat.VirtualAttachments;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.util.List;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import org.junit.jupiter.api.Test;

/**
 * Angelo 03.12.2026: Aus jedem Baum des Command Deck lassen sich Elemente in den Chat ziehen. Ordner liefern nichts,
 * die übrigen gehen in Baumreihenfolge als virtuelle Dateianhänge hinüber, ihre Namen zusätzlich als Text.
 */
class DeckChatDragTest {

    @Test
    void selectedDocumentsTravelInTreeOrderFoldersStayBehind() throws Exception {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("Akte");
        DefaultMutableTreeNode folder = new DefaultMutableTreeNode("Mappe");
        DefaultMutableTreeNode first = new DefaultMutableTreeNode("Antrag.docx");
        DefaultMutableTreeNode second = new DefaultMutableTreeNode("Bescheid.pdf");
        root.add(folder);
        folder.add(first);
        folder.add(second);
        JTree tree = new JTree(new DefaultTreeModel(root));
        tree.expandRow(0);
        tree.expandRow(1);
        DeckChatDrag.install(tree, path -> {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
            return node.isLeaf() ? new VirtualAttachments.Item(node.toString(), "E-Akte", "/" + node, () -> "Text")
                    : null;
        });
        tree.setSelectionPaths(new TreePath[]{new TreePath(second.getPath()), new TreePath(folder.getPath()),
                new TreePath(first.getPath())});

        List<VirtualAttachments.Item> items = DeckChatDrag.items(tree, path -> {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
            return node.isLeaf() ? new VirtualAttachments.Item(node.toString(), "E-Akte", "/" + node, () -> "") : null;
        });
        assertThat(items).extracting(VirtualAttachments.Item::name).containsExactly("Antrag.docx", "Bescheid.pdf");

        Transferable transfer = DeckChatDrag.transferable(items);
        assertThat(transfer.isDataFlavorSupported(VirtualAttachments.FLAVOR)).isTrue();
        assertThat(((VirtualAttachments.Drop) transfer.getTransferData(VirtualAttachments.FLAVOR)).items())
                .isEqualTo(items);
        assertThat(transfer.getTransferData(DataFlavor.stringFlavor)).isEqualTo("Antrag.docx\nBescheid.pdf");
        assertThat(tree.getTransferHandler().getSourceActions(tree)).isEqualTo(javax.swing.TransferHandler.COPY);
    }

    @Test
    void onlyFoldersSelectedMeansNothingToDrag() {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("Akte");
        JTree tree = new JTree(new DefaultTreeModel(root));
        tree.setSelectionRow(0);
        assertThat(DeckChatDrag.items(tree, path -> null)).isEmpty();
    }
}
