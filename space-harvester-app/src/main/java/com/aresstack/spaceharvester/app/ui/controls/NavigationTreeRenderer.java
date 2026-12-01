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

    /** Mindestbreite für den Titel vor den Spalten rechts, damit auch bei sehr schmalem Baum wenigstens „…“ bleibt. */
    static final int MIN_TITLE_WIDTH = 40;

    /** Trägt die Farbe des Sterns; die Symbole malen in der Vordergrundfarbe ihres Wirts. */
    private final javax.swing.JLabel starHost = new javax.swing.JLabel();
    /** Der Knoten der Zeile, ob sie einen Stern trägt und ob er gefüllt ist. */
    private Object node;
    private boolean starred;
    private boolean favorite;
    private boolean starHover;
    /** Breite der Spalten rechts; 0 = die Zeile ist nur so breit wie Symbol und Titel. */
    private int columns;
    /** Der Baum der Zeile, solange er Spalten rechts hat; sein sichtbarer Rand bestimmt, wo die Zeile endet. */
    private NavigationTree reach;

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
        node = value;
        NavigationTree.Stars stars = tree instanceof NavigationTree navigation ? navigation.stars() : null;
        starred = stars != null && stars.starrable(value);
        favorite = starred && stars.favorite(value);
        starHover = starred && row == ((NavigationTree) tree).hoverStarRow();
        columns = columns(value, stars != null);
        // Die Spalten rechts liegen im rechten Rand des Labels: der Titel endet davor und wird nötigenfalls mit „…“
        // gekürzt, statt die Symbole aus dem sichtbaren Bereich zu schieben.
        setBorder(javax.swing.BorderFactory.createEmptyBorder(0, leftInset(value), 0, columns));
        reach = columns != 0 && tree instanceof NavigationTree navigation ? navigation : null;
        return this;
    }

    /**
     * Der Baum legt die Zeile zum Zeichnen auf ihre vermessene Breite ({@link NavigationTree#ROW_REACH}); sie endet aber
     * am rechten Rand des sichtbaren Bereichs, wie er jetzt ist. Stern, Bestandszeichen und Kürzen mit „…“ richten sich
     * nach {@code getWidth()} und stehen so im selben Bild wie der Rand an ihrem Platz.
     */
    /** Breite einer Zeile ab {@code x} bis {@code end}, mindestens Platz für die Spalten und etwas Titel. */
    static int rowWidth(int x, int columns, int end) {
        return Math.max(columns + MIN_TITLE_WIDTH, end - x);
    }

    @Override
    public void setBounds(int x, int y, int width, int height) {
        if (reach != null) {
            width = Math.min(width, rowWidth(x, columns, reach.rowEnd()));
        }
        super.setBounds(x, y, width, height);
    }

    /**
     * Breite der Spalten rechts in dieser Zeile; Vorgabe: die des Sterns in jeder Zeile eines Baums mit Sternen, damit
     * die Titel bündig enden. Die Wissensquellen fügen ihr Bestandszeichen hinzu.
     */
    protected int columns(Object node, boolean stars) {
        return stars ? NavigationTree.STAR_WIDTH : 0;
    }

    /** Linker Rand vor dem Symbol (die Wissensquellen rücken eine Gruppe um ihren Farbstreifen ein). */
    protected int leftInset(Object node) {
        return 0;
    }

    /** Das Symbol des Sterns; die Wissensquellen färben ihn nach der Gruppe des Favoriten. */
    protected Icon star(Object node, boolean favorite) {
        return favorite ? com.aresstack.spaceharvester.app.ui.Glyph.STAR_FILLED
                : com.aresstack.spaceharvester.app.ui.Glyph.STAR;
    }

    @Override
    public java.awt.Dimension getPreferredSize() {
        java.awt.Dimension size = super.getPreferredSize();
        return reach == null ? size : new java.awt.Dimension(NavigationTree.ROW_REACH, size.height);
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
        if (starred) {
            // Der Stern ganz rechts (Angelo, 16.11.2026): immer sichtbar, damit man weiß, wo man klickt – als Favorit
            // gefüllt in Tinte, sonst als gedämpfter Umriss, beim Darüberfahren in Tinte.
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                starHost.setForeground(favorite || starHover ? Comic.INK : Comic.MUTED);
                starHost.setBackground(getBackground());
                Icon star = star(node, favorite);
                int sx = getWidth() - NavigationTree.STAR_WIDTH;
                star.paintIcon(starHost, g, sx + (NavigationTree.STAR_WIDTH - star.getIconWidth()) / 2,
                        (getHeight() - star.getIconHeight()) / 2);
            } finally {
                g.dispose();
            }
        }
    }
}
