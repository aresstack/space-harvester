package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.FindBar;

import javax.swing.AbstractAction;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeWillExpandListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Der eine Baum der linken Seitenleiste, herausgelöst aus den Wissensquellen der Space-Harvester-Perspektive (Angelo
 * 30.11.2026: „dasselbe Design, nicht kopieren, sondern genau dasselbe verwenden“). Jeder Baum der App – Wissensquellen,
 * NDV-Bibliotheken, Dateien, FTP, E-Akte, Analysen – ist ein {@code NavigationTree} und sieht und verhält sich gleich:
 *
 * <ul>
 *     <li>Darstellung: Wurzel unsichtbar, Griffe davor, durchsichtig auf dem Grund der Leiste, Comic-Schrift, Zeilen
 *     über {@link NavigationTreeRenderer} (gewählt Comic-Gelb, Ordner- und Seitensymbole der Wissensquellen).</li>
 *     <li>Ein Klick öffnet ({@link #onActivate}), auch die Eingabetaste; der Doppelklick und der Griff klappen auf und
 *     zu (Angelo 17.11.2026: einheitlich, kein Doppelklick zum Lesen); wo der Baum Filter ist, kann er den Doppelklick
 *     selbst deuten ({@link #onDoubleActivate}, Suche: Angelo 03.12.2026). Wandert die Maus beim Klick einen Punkt, gilt
 *     das Loslassen auf derselben Zeile trotzdem als Klick (Angelo 20.11.2026).</li>
 *     <li>Aufklappen lädt nach ({@link #onExpand}): der Baum fragt die Quelle erst, wenn jemand aufklappt.</li>
 *     <li>Ein abgeschnittener Titel zeigt sich ganz im Tooltip ({@link TreeTextTip}).</li>
 *     <li>Der Stern ganz rechts ({@link #stars}): Favorit bzw. Lesezeichen setzen und entfernen, gefüllt als Favorit,
 *     sonst gedämpft und beim Darüberfahren in Tinte.</li>
 *     <li>Steht die Fußleiste unter dem Baum ({@link #findable}), markiert ihre Lupe ({@link FindBar.Own}) passende
 *     Titel und springt von Treffer zu Treffer, ohne zu filtern und ohne die Auswahl zu ändern.</li>
 * </ul>
 *
 * Was ein Baum darüber hinaus braucht (Bestandszeichen der Wissensquellen, Kontextmenü), hängt er über die
 * Haken an; die Darstellung je Eintrag liefert eine Unterklasse von {@link NavigationTreeRenderer}.
 */
public class NavigationTree extends JTree implements FindBar.Own {

    /** Eine Stelle in einer Zeile, die einen Klick selbst behandelt (etwa der Stern); {@code true} = erledigt. */
    @FunctionalInterface
    public interface ClickZone {
        boolean clicked(TreePath path, Point point, int count);
    }

    /**
     * Der Stern ganz rechts in der Zeile (Angelo 16.11.2026 für die Wissensquellen, 30.11.2026 „auch in dem Baum, genau
     * wie wir das im Space Harvester haben“). Bekommt den Knoten des Baums, nicht das Objekt darin.
     */
    public interface Stars {

        /** Ob dieser Knoten einen Stern trägt. */
        boolean starrable(Object node);

        /** Ob er gerade Favorit ist (Stern gefüllt). */
        boolean favorite(Object node);

        /** Favorit setzen oder entfernen. */
        void toggle(Object node);

        /** Tooltip über dem Stern. */
        default String tip(Object node) {
            return favorite(node) ? "Lesezeichen entfernen" : "Lesezeichen setzen";
        }
    }

    /** Breite der Spalte des Sterns ganz rechts. */
    public static final int STAR_WIDTH = 30;

    private Stars stars;
    /** Zeile, über deren Stern die Maus steht; -1 sonst (Angelo, 16.11.2026: Hervorhebung nur auf dem Stern). */
    private int hoverStarRow = -1;
    private Consumer<TreePath> activation = path -> { };
    /** Doppelklick auf eine Zeile; ohne eigenen Haken klappt er auf und zu. */
    private Consumer<TreePath> doubleActivation = this::toggle;
    /** Läuft beim Drücken der linken Taste, bevor Swing die Auswahl ändert. */
    private Runnable beforePress = () -> { };
    private Consumer<TreePath> expansion = path -> { };
    private Consumer<MouseEvent> popup = event -> { };
    private ClickZone zone = (path, point, count) -> false;
    private BiFunction<TreePath, Point, String> tips = this::standardTip;
    private Predicate<Object> searchable = node -> true;
    private JComponent findCorner;
    /** Ob die Lupe der Fußleiste in diesem Baum sucht; nur wo die Fußleiste unter dem Baum steht. */
    private boolean findable;
    private List<Object> findHits = List.of();
    private Set<Object> findMarked = Set.of();
    private int findAt = -1;
    private final MouseAdapter mouse = new Clicks();

    public NavigationTree(String accessibleName) {
        this(new DefaultTreeModel(null), accessibleName);
    }

    public NavigationTree(TreeModel model, String accessibleName) {
        super(model);
        setRootVisible(false);
        setShowsRootHandles(true);
        setToggleClickCount(0);
        setOpaque(false);
        setRowHeight(0);
        setFont(Comic.regular(13f));
        getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        getAccessibleContext().setAccessibleName(accessibleName);
        setCellRenderer(new NavigationTreeRenderer());
        addTreeWillExpandListener(new TreeWillExpandListener() {
            @Override
            public void treeWillExpand(TreeExpansionEvent event) {
                expansion.accept(event.getPath());
            }

            @Override
            public void treeWillCollapse(TreeExpansionEvent event) {
            }
        });
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        ToolTipManager.sharedInstance().registerComponent(this);
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "navigation-tree-activate");
        getActionMap().put("navigation-tree-activate", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                TreePath path = getLeadSelectionPath();
                if (path != null) {
                    activation.accept(path);
                }
            }
        });
    }

    // ------------------------------------------------------------------ Haken

    /** Ein Klick oder die Eingabetaste auf einer Zeile: öffnen bzw. wählen. */
    public NavigationTree onActivate(Consumer<TreePath> action) {
        activation = Objects.requireNonNull(action, "action");
        return this;
    }

    /** Doppelklick auf eine Zeile; ohne diesen Haken klappt er sie auf und zu ({@link #toggle}). */
    public NavigationTree onDoubleActivate(Consumer<TreePath> action) {
        doubleActivation = Objects.requireNonNull(action, "action");
        return this;
    }

    /**
     * Beim ersten Drücken der linken Taste, bevor Swing die Zeile wählt: Wer den Doppelklick anders deutet, kann sich
     * hier die Auswahl vor dem Klick merken.
     */
    public NavigationTree beforePress(Runnable action) {
        beforePress = Objects.requireNonNull(action, "action");
        return this;
    }

    /** Bevor eine Zeile aufklappt (Griff, Doppelklick, Tastatur): Kinder nachladen. */
    public NavigationTree onExpand(Consumer<TreePath> action) {
        expansion = Objects.requireNonNull(action, "action");
        return this;
    }

    /** Rechtsklick (Drücken oder Loslassen, je nach System); {@link #selectRowAt} wählt die Zeile darunter. */
    public NavigationTree onPopup(Consumer<MouseEvent> action) {
        popup = Objects.requireNonNull(action, "action");
        return this;
    }

    /**
     * Stern ganz rechts in jeder Zeile, die {@link Stars#starrable} ist: Jede Zeile reicht dann bis an den rechten Rand
     * des sichtbaren Bereichs ({@link #rowEnd}), ein zu langer Titel wird davor mit „…“ gekürzt.
     *
     * <p>Angelo 01.12.2026: Beim Ziehen des Trenners hingen Sterne und Bestandszeichen hinterher, weil die Zeilen für
     * die alte Breite vermessen waren und erst nach dem Zeichnen neu vermessen wurden. Die Zeilen hängen deshalb nicht
     * mehr von der Breite ab: Vermessen reichen sie bis {@link #ROW_REACH}, der Baum ist so breit wie der sichtbare
     * Bereich, und der Renderer legt sich beim Zeichnen auf dessen aktuelle Breite
     * ({@link NavigationTreeRenderer#setBounds}). Eine neue Breite kostet so kein Vermessen.
     */
    public NavigationTree stars(Stars value) {
        stars = Objects.requireNonNull(value, "stars");
        remeasure();
        return this;
    }

    /**
     * So weit reicht eine Zeile mit Spalten rechts beim Vermessen: weiter als jeder sichtbare Bereich, damit das
     * Zeichnen sie nie vor dessen rechtem Rand abschneidet. Zu sehen ist sie nur bis {@link #rowEnd}.
     */
    public static final int ROW_REACH = Short.MAX_VALUE;
    /** Luft zwischen Zeile und rechtem Rand des sichtbaren Bereichs. */
    static final int RIGHT_GAP = 4;

    /** Die Breite, über die eine Zeile reicht: die des sichtbaren Bereichs im Bildlauf, sonst die eigene. */
    private int visibleWidth() {
        return getParent() instanceof javax.swing.JViewport viewport ? viewport.getWidth() : getWidth();
    }

    /** Wo eine Zeile mit Spalten rechts endet, in Koordinaten des Baums: kurz vor dem rechten Rand des Sichtbaren. */
    public int rowEnd() {
        return visibleWidth() - RIGHT_GAP;
    }

    /**
     * Wo die Zeile {@code path} beim Zeichnen endet: am rechten Rand des Sichtbaren, aber nie vor der Mindestbreite für
     * Titel und Spalten (tief eingerückt in schmaler Leiste). Treffer auf die Spalten rechnen mit demselben Rand wie
     * das Zeichnen ({@link NavigationTreeRenderer#setBounds}).
     */
    public int rowEnd(TreePath path) {
        Rectangle bounds = path == null ? null : getPathBounds(path);
        if (bounds == null || !(getCellRenderer() instanceof NavigationTreeRenderer renderer)) {
            return rowEnd();
        }
        int columns = renderer.columns(path.getLastPathComponent(), stars != null);
        return bounds.x + NavigationTreeRenderer.rowWidth(bounds.x, columns, rowEnd());
    }

    /** Mit Sternen ist der Baum so breit wie der sichtbare Bereich; die Zeilen enden an seinem Rand. */
    @Override
    public boolean getScrollableTracksViewportWidth() {
        return stars != null || super.getScrollableTracksViewportWidth();
    }

    /**
     * Mit Sternen ist die gewünschte Breite die des sichtbaren Bereichs (wie zuvor, als jede Zeile so breit war), nicht
     * die vermessene Reichweite der Zeilen.
     */
    @Override
    public java.awt.Dimension getPreferredScrollableViewportSize() {
        java.awt.Dimension size = super.getPreferredScrollableViewportSize();
        if (stars != null) {
            size.width = Math.max(visibleWidth(),
                    indent(1) + STAR_WIDTH + NavigationTreeRenderer.MIN_TITLE_WIDTH + RIGHT_GAP);
        }
        return size;
    }

    /** Die Sterne des Baums, {@code null} ohne. */
    public Stars stars() {
        return stars;
    }

    /** Ob der Punkt auf dem Stern der Zeile liegt (ganz rechts). */
    public boolean onStar(TreePath path, Point point) {
        Rectangle bounds = path == null || stars == null ? null : getPathBounds(path);
        return bounds != null && point != null && stars.starrable(path.getLastPathComponent())
                && point.x >= rowEnd(path) - STAR_WIDTH && point.x < rowEnd(path);
    }

    /** Zeile, über deren Stern die Maus gerade steht, sonst -1. */
    public int hoverStarRow() {
        return hoverStarRow;
    }

    /** Vermisst alle Zeilen neu, etwa nachdem sich ihre Spalten geändert haben. */
    public void remeasure() {
        // Die Oberfläche des Baums vermisst bei einem neuen Renderer alle Zeilen; dieselbe Meldung mit demselben
        // Renderer vermisst einmal, statt über einen Zwischen-Renderer zweimal.
        firePropertyChange(CELL_RENDERER_PROPERTY, null, getCellRenderer());
    }

    /** Linker Rand einer Zeile dieser Tiefe, wie {@code BasicTreeUI} ihn ohne sichtbare Wurzel legt. */
    public int indent(int depth) {
        if (getUI() instanceof javax.swing.plaf.basic.BasicTreeUI basic) {
            return (basic.getLeftChildIndent() + basic.getRightChildIndent()) * depth;
        }
        return 0;
    }

    /** Eine Stelle der Zeile, die den Klick selbst behandelt (Stern, Bestandszeichen). */
    public NavigationTree clickZone(ClickZone value) {
        zone = Objects.requireNonNull(value, "zone");
        return this;
    }

    /**
     * Die Vorgabe der Tooltips: über dem Symbol seine Legende ({@link NavigationTreeRenderer#iconTip}), sonst der ganze
     * Titel, wenn er abgeschnitten ist.
     */
    public String standardTip(TreePath path, Point point) {
        if (onStar(path, point)) {
            return stars.tip(path.getLastPathComponent());
        }
        String legend = iconTip(path, point);
        return legend != null ? legend : TreeTextTip.fullText(this, path);
    }

    /**
     * Die Legende des Symbols der Zeile {@code path}, wenn {@code point} auf dem Symbol liegt (Angelo, 30.11.2026: „nur
     * immer, wenn man über das Icon geht … quasi als Legende“), sonst {@code null}.
     */
    public String iconTip(TreePath path, Point point) {
        if (path == null || point == null || !(getCellRenderer() instanceof NavigationTreeRenderer renderer)) {
            return null;
        }
        Object node = path.getLastPathComponent();
        String legend = renderer.iconTip(node instanceof DefaultMutableTreeNode tree ? tree.getUserObject() : node);
        Rectangle row = getPathBounds(path);
        if (legend == null || row == null) {
            return null;
        }
        Component cell = renderer.getTreeCellRendererComponent(this, node, isPathSelected(path), isExpanded(path),
                getModel().isLeaf(node), getRowForPath(path), false);
        Icon icon = cell instanceof JLabel label ? label.getIcon() : null;
        if (icon == null) {
            return null;
        }
        int left = row.x + ((JLabel) cell).getInsets().left;
        return point.x >= left && point.x < left + icon.getIconWidth() ? legend : null;
    }

    /** Der Tooltip nie über der Maus, sonst schluckt er den nächsten Klick (etwa auf das Bestandszeichen). */
    @Override
    public Point getToolTipLocation(MouseEvent event) {
        return TipAboveMouse.location(this, event);
    }

    /** Tooltip über einer Zeile; Vorgabe {@link #standardTip}. */
    public NavigationTree tips(BiFunction<TreePath, Point, String> value) {
        tips = Objects.requireNonNull(value, "tips");
        return this;
    }

    /** Welche Knoten die Lupe durchsucht; Vorgabe: alle. */
    public NavigationTree searchable(Predicate<Object> value) {
        searchable = Objects.requireNonNull(value, "searchable");
        return this;
    }

    /**
     * Die Lupe der Fußleiste sucht in diesem Baum, mit {@code corner} rechts in der Ecke ({@code null} = leer). Nur für
     * Bäume, unter denen die Fußleiste steht; sonst sucht sie weiter in der Ansicht daneben (etwa im Quelltext).
     */
    public NavigationTree findable(JComponent corner) {
        findable = true;
        findCorner = corner;
        return this;
    }

    /** Die Maus des Baums (für Tests, die Klicks ohne Bildschirm schicken). */
    public MouseAdapter mouse() {
        return mouse;
    }

    // ------------------------------------------------------------------ Bedienung

    /** Klappt auf, was zu ist, und zu, was auf ist. */
    public void toggle(TreePath path) {
        if (isExpanded(path)) {
            collapsePath(path);
        } else {
            expandPath(path);
        }
    }

    /** Alles zuklappen, von unten nach oben. */
    public void collapseAll() {
        for (int row = getRowCount() - 1; row >= 0; row--) {
            collapseRow(row);
        }
    }

    /** Alles aufklappen, was schon geladen ist. */
    public void expandAll() {
        for (int row = 0; row < getRowCount(); row++) {
            expandRow(row);
        }
    }

    /** Wählt die Zeile unter der Maus, wenn sie nicht schon gewählt ist (Rechtsklick); ihr Pfad oder {@code null}. */
    public TreePath selectRowAt(MouseEvent event) {
        TreePath path = getPathForLocation(event.getX(), event.getY());
        if (path != null && !isPathSelected(path)) {
            setSelectionPath(path);
        }
        return path;
    }

    /**
     * Beim Ziehen (Drag and Drop oder Ziehen mit gedrückter Maus) rollt der Baum nur hoch und runter, nie nach links
     * oder rechts (Angelo 30.11.2026: „links und rechts scrollen ist nicht sinnvoll“). Swing rollt sonst zum Rechteck
     * unter der Maus samt waagerechtem Versatz.
     */
    @Override
    public void scrollRectToVisible(Rectangle rect) {
        if (rect != null && dragging()) {
            Rectangle visible = getVisibleRect();
            super.scrollRectToVisible(new Rectangle(visible.x, rect.y, visible.width, rect.height));
            return;
        }
        super.scrollRectToVisible(rect);
    }

    /** Ob gerade etwas über den Baum gezogen wird oder die Maus mit gedrückter Taste wandert. */
    private boolean dragging() {
        return getDropLocation() != null || ((Clicks) mouse).dragging();
    }

    /** Wählt die Zeile und rollt sie in den sichtbaren Bereich. */
    public void reveal(TreePath path) {
        if (path != null) {
            setSelectionPath(path);
            scrollPathToVisible(path);
        }
    }

    // ------------------------------------------------------------------ Umbenennen

    /** Doppelklickzeit, wenn das System keine meldet (Vorgabe von Windows). */
    private static final int DEFAULT_DOUBLE_CLICK_MILLIS = 500;
    /** Welche Knoten umbenennbar sind; {@code null} = der Baum benennt nicht um. */
    private Predicate<Object> renamable;
    private RenameEditor renameEditor;
    /** Zeile, deren Name beim Drücken schon allein gewählt war: Ein Klick darauf benennt nach kurzer Pause um. */
    private TreePath armed;
    private javax.swing.Timer renameDelay;

    /**
     * Umbenennen direkt im Baum, wie im Explorer (herausgelöst aus {@link FolderTree}, Angelo 30.11.2026 und
     * 01.12.2026: in jedem Baum gleich): F2, ein einfacher Klick auf den schon allein gewählten Namen nach der
     * Doppelklickzeit, und {@link #rename} für Kontextmenüs. {@code which} bekommt den Knoten des Baums und sagt, ob er
     * umbenennbar ist. Der neue Name geht, wie in Swing üblich, an {@code TreeModel.valueForPathChanged}.
     */
    public NavigationTree renaming(Predicate<Object> which) {
        renamable = Objects.requireNonNull(which, "which");
        if (renameEditor == null) {
            renameEditor = new RenameEditor();
            setCellEditor(renameEditor);
            setEditable(true);
            setInvokesStopCellEditing(true);
            renameDelay = new javax.swing.Timer(doubleClickInterval(), e -> renameArmed());
            renameDelay.setRepeats(false);
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), "navigation-tree-rename");
            getActionMap().put("navigation-tree-rename", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent event) {
                    rename(getSelectionPath(), null);
                }
            });
        }
        return this;
    }

    /** Ob der Knoten am Ende von {@code path} umbenannt werden kann. */
    public boolean renamable(TreePath path) {
        return renamable != null && path != null && renamable.test(path.getLastPathComponent());
    }

    /**
     * Startet das Umbenennen von {@code path}, wenn er umbenennbar ist; mit {@code text} statt des Namens im Feld
     * ({@code null} = der Name). Der Text ist ganz markiert, Tippen ersetzt ihn.
     */
    public void rename(TreePath path, String text) {
        if (!renamable(path)) {
            return;
        }
        if (!isPathSelected(path) || getSelectionCount() != 1) {
            setSelectionPath(path); // das Feld prüft die Auswahl
        }
        scrollPathToVisible(path);
        startEditingAtPath(path);
        if (isEditing()) {
            renameField().ifPresent(field -> {
                if (text != null) {
                    field.setText(text);
                }
                field.selectAll();
                field.requestFocusInWindow();
            });
        }
    }

    /** Das Eingabefeld des Umbenennens, solange es eins gibt. */
    public java.util.Optional<javax.swing.text.JTextComponent> renameField() {
        return renameEditor == null ? java.util.Optional.empty() : renameEditor.field();
    }

    /**
     * Wie im Explorer: Ein einfacher Klick auf den Namen, der schon allein gewählt ist, startet nach der
     * Doppelklickzeit das Umbenennen; ein zweiter Klick (Doppelklick), Ziehen oder ein anderer Klick bricht ab.
     * Geprüft vor allen anderen Mauszuhörern, denn die Auswahl ändert sich schon beim Drücken.
     */
    @Override
    protected void processMouseEvent(MouseEvent event) {
        if (event.getID() == MouseEvent.MOUSE_PRESSED && event.getClickCount() <= 1
                && SwingUtilities.isLeftMouseButton(event)) {
            beforePress.run();
        }
        if (renamable != null) {
            switch (event.getID()) {
                case MouseEvent.MOUSE_PRESSED -> renamePressed(event);
                case MouseEvent.MOUSE_CLICKED -> renameClicked(event);
                default -> {
                }
            }
        }
        super.processMouseEvent(event);
    }

    @Override
    protected void processMouseMotionEvent(MouseEvent event) {
        if (renamable != null && event.getID() == MouseEvent.MOUSE_DRAGGED) {
            armed = null;
            renameDelay.stop();
        }
        super.processMouseMotionEvent(event);
    }

    /** Drücken: merkt die Zeile, wenn sie schon allein gewählt war (auch für Tests ohne Bildschirm). */
    void renamePressed(MouseEvent event) {
        if (renamable == null) {
            return;
        }
        renameDelay.stop();
        TreePath path = getPathForLocation(event.getX(), event.getY());
        boolean plain = SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 1
                && !event.isControlDown() && !event.isShiftDown() && !event.isMetaDown();
        armed = plain && path != null && !isEditing() && getSelectionCount() == 1
                && isPathSelected(path) && renamable(path) ? path : null;
    }

    /** Klick: auf der gemerkten Zeile startet das verzögerte Umbenennen. */
    void renameClicked(MouseEvent event) {
        if (renamable == null) {
            return;
        }
        TreePath path = getPathForLocation(event.getX(), event.getY());
        if (armed != null && event.getClickCount() == 1 && armed.equals(path)) {
            renameDelay.restart();
        } else {
            armed = null;
        }
    }

    private void renameArmed() {
        TreePath path = armed;
        armed = null;
        if (path != null && !isEditing() && getSelectionCount() == 1 && isPathSelected(path)
                && !typingElsewhere()) {
            rename(path, null);
        }
    }

    /** Ob der Nutzer inzwischen in ein Eingabefeld außerhalb des Baums gewechselt ist (dann nicht umbenennen). */
    private boolean typingElsewhere() {
        Component owner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        return owner instanceof javax.swing.text.JTextComponent text && text.isEditable()
                && !SwingUtilities.isDescendingFrom(owner, this);
    }

    /** Doppelklickzeit des Systems; ohne Angabe die übliche Vorgabe von Windows. */
    private static int doubleClickInterval() {
        Object value = java.awt.Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval");
        return value instanceof Integer millis && millis > 0 ? millis : DEFAULT_DOUBLE_CLICK_MILLIS;
    }

    /** Das Umbenennen-Feld im Baum; startet nur ohne Ereignis (F2, Menü, Klick auf den gewählten Namen). */
    private final class RenameEditor extends javax.swing.tree.DefaultTreeCellEditor {
        RenameEditor() {
            super(NavigationTree.this, new javax.swing.tree.DefaultTreeCellRenderer());
        }

        @Override
        public boolean isCellEditable(java.util.EventObject event) {
            // Nie direkt per Mausereignis: Der Klick wählt bzw. öffnet; den Klick auf den schon gewählten Namen
            // übersetzt der Baum selbst verzögert (ein Doppelklick klappt dann nur).
            return event == null && renamable(getSelectionPath()) && super.isCellEditable(null);
        }

        java.util.Optional<javax.swing.text.JTextComponent> field() {
            return realEditor instanceof javax.swing.DefaultCellEditor cell
                    && cell.getComponent() instanceof javax.swing.text.JTextComponent text
                    ? java.util.Optional.of(text) : java.util.Optional.empty();
        }
    }

    // ------------------------------------------------------------------ Lupe

    /** Ob die Lupe diesen Knoten markiert. */
    public boolean findMarked(Object node) {
        return node != null && findMarked.contains(node);
    }

    /** Ob dieser Knoten der aktuelle Treffer der Lupe ist. */
    public boolean findCurrent(Object node) {
        return node != null && findAt >= 0 && findAt < findHits.size() && findHits.get(findAt) == node;
    }

    /** Die Treffer der Lupe in Baumreihenfolge. */
    public List<Object> findHits() {
        return findHits;
    }

    @Override
    public boolean ownsFind() {
        return findable;
    }

    @Override
    public void find(String query) {
        String wanted = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Object> hits = new ArrayList<>();
        Object root = getModel().getRoot();
        if (!wanted.isEmpty() && root != null) {
            collect(root, wanted, hits);
        }
        findHits = List.copyOf(hits);
        findMarked = new HashSet<>(hits);
        findAt = hits.isEmpty() ? -1 : 0;
        showFindHit();
    }

    private void collect(Object node, String wanted, List<Object> hits) {
        TreeModel model = getModel();
        for (int index = 0; index < model.getChildCount(node); index++) {
            Object child = model.getChild(node, index);
            if (searchable.test(child) && String.valueOf(child).toLowerCase(Locale.ROOT).contains(wanted)) {
                hits.add(child);
            }
            collect(child, wanted, hits);
        }
    }

    @Override
    public void findStep(int direction) {
        if (!findHits.isEmpty()) {
            findAt = Math.floorMod(findAt + direction, findHits.size());
            showFindHit();
        }
    }

    @Override
    public String findCounter() {
        return findHits.isEmpty() ? "Keine Treffer" : (findAt + 1) + " / " + findHits.size();
    }

    @Override
    public boolean canFold() {
        return false;
    }

    @Override
    public boolean folding() {
        return false;
    }

    @Override
    public void folding(boolean on) {
        // Die Lupe im Baum filtert nicht; dafür gibt es das Filterfeld oben.
    }

    @Override
    public Icon foldIcon() {
        return null;
    }

    @Override
    public JComponent findCorner() {
        return findCorner;
    }

    /** Rollt zum aktuellen Treffer; die Auswahl bleibt, wie sie ist. */
    private void showFindHit() {
        if (findAt >= 0 && findAt < findHits.size()) {
            TreePath path = pathTo(findHits.get(findAt));
            if (path != null) {
                scrollPathToVisible(path);
            }
        }
        repaint();
    }

    /** Der Pfad von der Wurzel zu {@code node}, gesucht über das Modell; {@code null}, wenn er nicht mehr drin ist. */
    public TreePath pathTo(Object node) {
        Object root = getModel().getRoot();
        return root == null ? null : search(new TreePath(root), node);
    }

    private TreePath search(TreePath at, Object node) {
        Object last = at.getLastPathComponent();
        if (last == node) {
            return at;
        }
        TreeModel model = getModel();
        for (int index = 0; index < model.getChildCount(last); index++) {
            TreePath found = search(at.pathByAddingChild(model.getChild(last, index)), node);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ Maus

    /** Ein Klick öffnet, der Doppelklick klappt; Rechtsklick wählt die Zeile und zeigt das Menü. */
    private final class Clicks extends MouseAdapter {
        /** Die Zeile unter dem Drücken der linken Taste, bis zum Loslassen. */
        private TreePath pressed;
        /** Ob die Maus zwischen Drücken und Loslassen gewandert ist: Swing meldet dann keinen Klick. */
        private boolean moved;
        /** Klickzahl beim Drücken; beim Loslassen nach Bewegung setzt AWT sie (etwa unter X11) auf 0. */
        private int pressedCount;
        /** Ob seit dem Drücken gezogen wird, bis zum Loslassen. */
        private boolean buttonDown;

        @Override
        public void mouseClicked(MouseEvent event) {
            if (SwingUtilities.isLeftMouseButton(event)) {
                clicked(getPathForLocation(event.getX(), event.getY()), event.getPoint(), event.getClickCount(),
                        selecting(event));
            }
        }

        /** Strg, Umschalt oder Befehlstaste: der Klick baut eine Mehrfachauswahl, er öffnet nichts. */
        private boolean selecting(MouseEvent event) {
            return event.isControlDown() || event.isShiftDown() || event.isMetaDown();
        }

        private void clicked(TreePath path, Point point, int count, boolean selecting) {
            if (path == null || selecting) {
                return;
            }
            if (onStar(path, point)) {
                if (count == 1) {
                    stars.toggle(path.getLastPathComponent());
                    repaint();
                }
                return;
            }
            if (zone.clicked(path, point, count)) {
                return;
            }
            if (count == 1) {
                activation.accept(path);
            } else if (count == 2) {
                doubleActivation.accept(path);
            }
        }

        @Override
        public void mousePressed(MouseEvent event) {
            pressed = SwingUtilities.isLeftMouseButton(event) ? getPathForLocation(event.getX(), event.getY()) : null;
            pressedCount = Math.max(1, event.getClickCount());
            moved = false;
            buttonDown = false;
            showPopup(event);
        }

        @Override
        public void mouseDragged(MouseEvent event) {
            if (pressed != null) {
                moved = true;
            }
            buttonDown = true;
        }

        /** Ob die Maus mit gedrückter Taste über den Baum wandert. */
        boolean dragging() {
            return buttonDown;
        }

        @Override
        public void mouseReleased(MouseEvent event) {
            showPopup(event);
            TreePath path = getPathForLocation(event.getX(), event.getY());
            if (moved && pressed != null && pressed.equals(path) && SwingUtilities.isLeftMouseButton(event)) {
                clicked(path, event.getPoint(), pressedCount, selecting(event));
            }
            pressed = null;
            moved = false;
            buttonDown = false;
        }

        @Override
        public void mouseMoved(MouseEvent event) {
            buttonDown = false; // nach einem Ziehen kommt das Loslassen nicht immer an
            TreePath path = getPathForLocation(event.getX(), event.getY());
            setToolTipText(tips.apply(path, event.getPoint()));
            int starRow = onStar(path, event.getPoint()) ? getRowForPath(path) : -1;
            if (starRow != hoverStarRow) {
                hoverStarRow = starRow;
                repaint();
            }
        }

        @Override
        public void mouseExited(MouseEvent event) {
            if (hoverStarRow >= 0) {
                hoverStarRow = -1;
                repaint();
            }
        }

        private void showPopup(MouseEvent event) {
            if (event.isPopupTrigger()) {
                popup.accept(event);
            }
        }
    }
}
