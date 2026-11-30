package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.spaceharvester.app.ui.Comic;

import javax.swing.Icon;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/**
 * Die Zeile eines {@link NavigationTree}, wie in den Wissensquellen der Space-Harvester-Perspektive: Comic-Farben
 * ({@link ComicTreeRenderer}), Ordner- oder Seitensymbol davor, Treffer der Lupe gelb unterlegt, der aktuelle mit
 * Rand. Was ein Baum je Eintrag anders zeigt, liefert er polymorph über {@link #text}, {@link #icon}, {@link #tip}
 * und die Legende des Symbols {@link #iconTip}; ohne eigene Unterklasse zeigt er {@code toString()} und Ordner/Seite
 * nach Blatt oder nicht.
 */
public class NavigationTreeRenderer extends ComicTreeRenderer {

    /** Ob die Lupe diese Zeile markiert, und ob sie ihr aktueller Treffer ist. */
    private boolean found;
    private boolean foundCurrent;

    @Override
    public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded,
                                                  boolean leaf, int row, boolean focus) {
        super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, focus);
        Object item = value instanceof DefaultMutableTreeNode node ? node.getUserObject() : value;
        setFont(tree.getFont());
        setForeground(selected ? getTextSelectionColor() : Comic.INK);
        String text = text(item);
        if (text != null) {
            setText(text);
        }
        setIcon(icon(item, leaf, expanded));
        setToolTipText(tip(item));
        putClientProperty("html.disable", Boolean.TRUE);
        found = tree instanceof NavigationTree navigation && navigation.findMarked(value);
        foundCurrent = found && ((NavigationTree) tree).findCurrent(value);
        return this;
    }

    /** Der Titel der Zeile; {@code null} lässt den Text des Baums ({@code toString()}). */
    protected String text(Object item) {
        return null;
    }

    /** Das Symbol der Zeile: Ordner für alles, was Kinder haben kann, sonst Seite. */
    protected Icon icon(Object item, boolean leaf, boolean expanded) {
        return leaf ? NavigationTreeIcons.PAGE : NavigationTreeIcons.FOLDER;
    }

    /** Tooltip der Zeile; ohne zeigt der Baum den ganzen Titel, wenn er abgeschnitten ist. */
    protected String tip(Object item) {
        return null;
    }

    /**
     * Die Legende des Symbols, nur über dem Symbol gezeigt ({@link NavigationTree#iconTip}); {@code null}, wo das
     * Symbol nichts Eigenes bedeutet.
     */
    protected String iconTip(Object item) {
        return null;
    }

    /** Breite von Symbol und Titel ohne Ränder rechts: so weit reicht die Markierung der Lupe. */
    protected int textWidth() {
        int icon = getIcon() == null ? 0 : getIcon().getIconWidth() + getIconTextGap();
        String text = getText() == null ? "" : getText();
        return icon + getFontMetrics(getFont()).stringWidth(text) + 8;
    }

    @Override
    public void paint(Graphics graphics) {
        if (found) {
            // Treffer der Lupe: gelb unterlegt wie die Treffer im Lesetext, der aktuelle mit Rand.
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int textEnd = Math.min(getWidth() - 1, textWidth());
            g.setColor(Comic.YELLOW);
            g.fillRoundRect(1, 1, textEnd - 2, getHeight() - 3, 8, 8);
            if (foundCurrent) {
                g.setColor(Comic.INK);
                g.drawRoundRect(1, 1, textEnd - 2, getHeight() - 3, 8, 8);
            }
            g.dispose();
        }
        super.paint(graphics);
    }
}
