package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.PlaceholderField;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTree;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTreeIcons;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTreeRenderer;
import com.aresstack.spaceharvester.app.ui.controls.SideCards;
import com.aresstack.spaceharvester.app.ui.controls.SideFoot;
import com.aresstack.spaceharvester.app.ui.controls.SideHead;
import com.aresstack.spaceharvester.app.ui.controls.SideViews;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.deck.metadata.MetadataAsset;
import com.aresstack.spaceharvester.deck.metadata.MetadataCatalog;
import com.aresstack.spaceharvester.deck.metadata.MetadataColumn;
import com.aresstack.spaceharvester.deck.metadata.MetadataEntityType;
import com.aresstack.spaceharvester.deck.metadata.MetadataPage;
import com.aresstack.spaceharvester.deck.metadata.MetadataSession;
import com.aresstack.spaceharvester.deck.metadata.MetadataSessions;
import com.aresstack.spaceharvester.deck.metadata.MetadataTableDetails;
import java.awt.Component;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;

/**
 * Objektbrowser einer OpenMetadata-Verbindung in der Seitenleiste, zwei Sichten: „Datenbanken“ (Datenbankdienst,
 * Datenbank, Schema, Tabelle, Spalte) und „Suche“ (Tabellen nach Name und Beschreibung, Suche des Servers). Jede Ebene
 * wird erst beim Aufklappen gelesen, lange Listen seitenweise („Weitere laden …“). Ein Klick zeigt das Objekt mit
 * seiner Beschreibung rechts ({@link #onShow}). Liest nur über den {@link MetadataCatalog}. Ein Fehler steht als
 * Fehler am Knoten und in der Statuszeile, nie als „leer“. Aufbau wie der Objektbrowser von SQL Lab.
 */
final class OpenMetadataObjectBrowser {

    static final String DATABASES = "Datenbanken";
    static final String SEARCH = "Suche";
    /** Art der Seitenleiste ({@link SideViews#kind}). */
    static final String SIDE_KIND = "OpenMetadata";
    static final String REREAD = "Neu lesen";
    /** Höchstzahl der Treffer einer Suche. */
    static final int SEARCH_LIMIT = 50;
    private static final String NOT_CONNECTED = "Nicht verbunden";
    private static final String SEPARATOR = " › ";

    private final MetadataSession session;
    private final SideCards cards = new SideCards(SIDE_KIND);
    private final Root root = new Root();
    private final DefaultTreeModel model = new DefaultTreeModel(root, true);
    private final NavigationTree tree =
            new NavigationTree(model, "Datenbankdienste, Datenbanken, Schemata, Tabellen und Spalten");
    private final DefaultMutableTreeNode hitsRoot = new DefaultMutableTreeNode(SEARCH, true);
    private final DefaultTreeModel hitsModel = new DefaultTreeModel(hitsRoot, true);
    private final NavigationTree hitsTree = new NavigationTree(hitsModel, "Gefundene Tabellen mit Spalten");
    /** Sucht Tabellen beim Server nach Name und Beschreibung, mit der Eingabetaste. */
    final PlaceholderField search = new PlaceholderField(12, "Tabellen suchen (Eingabe) …");
    private final Consumer<StatusNote> report;
    private Consumer<Shown> show = shown -> { };
    /** Ein Objekt wurde angeklickt und steht rechts: Schlüssel, Name (für die Reiter). */
    private java.util.function.BiConsumer<String, String> opened = (key, name) -> { };
    /** „In neuem Reiter öffnen“ im Kontextmenü: Schlüssel, Name. */
    private java.util.function.BiConsumer<String, String> openInNewTab = (key, name) -> { };
    private boolean disposed;
    /** Der Knoten, den der Nutzer zuletzt angeklickt hat; spät eintreffende Antworten ändern die Auswahl nur für ihn. */
    private Object activated;
    /** Zählt die Suchen; nur die Antwort der neuesten Suche wird gezeigt. */
    private int searchRound;

    /** Was rechts zu zeigen ist: ein Objekt, bei Tabellen mit Spalten, bei Spalten die Spalte. */
    record Shown(MetadataAsset asset, MetadataTableDetails table, MetadataColumn column, String path) {
    }

    OpenMetadataObjectBrowser(MetadataSession session, Consumer<StatusNote> report) {
        this.session = session;
        this.report = report;
        prepare(tree, model);
        prepare(hitsTree, hitsModel);
        hitsTree.setRootVisible(false);
        search.addActionListener(e -> search());
        IconButton collapse = new IconButton(Glyph.COLLAPSE_ALL, "Alles zuklappen");
        collapse.addActionListener(e -> shownTree().collapseAll());
        IconButton reread = new IconButton(Glyph.REFRESH, "Gewähltes neu lesen; ohne Auswahl die ganze Liste");
        reread.addActionListener(e -> rereadSelected());
        cards.card(new SideViews.View(DATABASES, SqlLabIcons.DATABASE,
                        "Datenbanken: Dienste, Datenbanken, Schemata, Tabellen und Spalten mit Beschreibungen", true),
                new SideHead(DATABASES, null), Comic.scroll(tree));
        cards.card(new SideViews.View(SEARCH, NavigationTreeIcons.FOLDER,
                        "Suche: Tabellen nach Name und Beschreibung finden", false),
                new SideHead(SEARCH, search), Comic.scroll(hitsTree));
        cards.foot(new SideFoot(SideFoot.buttons(collapse, reread), null, null));
    }

    JComponent component() {
        return cards;
    }

    /** Wer das gewählte Objekt rechts zeigt. */
    void onShow(Consumer<Shown> target) {
        show = target;
    }

    /** Wer erfährt, welches Objekt angeklickt rechts steht (Schlüssel, Name), etwa die Reiter. */
    void onOpened(java.util.function.BiConsumer<String, String> target) {
        opened = target;
    }

    /** Wer „In neuem Reiter öffnen“ ausführt (Schlüssel, Name). */
    void onOpenInNewTab(java.util.function.BiConsumer<String, String> target) {
        openInNewTab = target;
    }

    /**
     * Zeigt das Objekt mit diesem Schlüssel wieder, als wäre es angeklickt (ein Reiter kommt nach vorn): erst im Baum der
     * Datenbanken, sonst unter den Suchtreffern. {@code false}, wenn es in keinem steht.
     */
    boolean reveal(String key) {
        for (NavigationTree target : List.of(tree, hitsTree)) {
            DefaultTreeModel targetModel = target == hitsTree ? hitsModel : model;
            var all = ((DefaultMutableTreeNode) targetModel.getRoot()).depthFirstEnumeration();
            while (all.hasMoreElements()) {
                TreeNode node = all.nextElement();
                if (node instanceof Item item && !(node instanceof More) && !(node instanceof Root)
                        && key.equals(key(item))) {
                    TreePath path = new TreePath(((DefaultMutableTreeNode) node).getPath());
                    if (target == hitsTree) {
                        cards.show(SEARCH);
                    } else {
                        cards.show(DATABASES);
                    }
                    target.setSelectionPath(path);
                    target.scrollPathToVisible(path);
                    activate(target, targetModel, node);
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Der Schlüssel eines Objekts für die Reiter, gleich in beiden Bäumen: der voll qualifizierte Name, bei Spalten der
     * der Tabelle mit dem Weg der Spalte; ohne Namen der Pfad.
     */
    private String key(Item item) {
        if (item instanceof ColumnNode column) {
            List<String> names = new ArrayList<>();
            for (TreeNode at = column; at instanceof ColumnNode named; at = at.getParent()) {
                names.add(0, named.name());
            }
            TableNode table = column.table();
            return (table == null ? "" : key(table)) + "#" + String.join(".", names);
        }
        if (item instanceof Lazy lazy && lazy.asset != null && !lazy.asset.fqn().isEmpty()) {
            return lazy.asset.fqn();
        }
        return describe(item);
    }

    /** Nach dem Verbinden (auch erneut): die Datenbankdienste lesen; was an der Anmeldung scheiterte, neu erlauben. */
    void connected() {
        root.depthFirstEnumeration().asIterator().forEachRemaining(node -> {
            if (node instanceof Lazy lazy && lazy.error != null) {
                lazy.error = null;
                model.nodeChanged(lazy);
            }
        });
        if (!root.loaded) {
            load(tree, model, root, false);
        }
    }

    void dispose() {
        disposed = true;
    }

    NavigationTree tree() {
        return tree;
    }

    NavigationTree hitsTree() {
        return hitsTree;
    }

    void show(String view) {
        cards.show(view);
    }

    /** Für Tests: die Texte der Zeilen, die der Baum gerade zeigt. */
    static List<String> rows(NavigationTree tree) {
        List<String> names = new ArrayList<>();
        for (int row = 0; row < tree.getRowCount(); row++) {
            Object node = tree.getPathForRow(row).getLastPathComponent();
            names.add(node instanceof Item item ? item.text() : String.valueOf(node));
        }
        return names;
    }

    /** Für Tests: Fehler eines Knotens, sonst {@code null}. */
    static String error(Object node) {
        return node instanceof Lazy lazy ? lazy.error : null;
    }

    // ---- Aufbau -----------------------------------------------------------------------------------------------------

    private void prepare(NavigationTree target, DefaultTreeModel targetModel) {
        targetModel.setAsksAllowsChildren(true);
        target.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        target.setCellRenderer(new ObjectRenderer());
        target.onExpand(path -> {
            if (path.getLastPathComponent() instanceof Lazy lazy && !lazy.loaded) {
                load(target, targetModel, lazy, false);
            }
        });
        target.onActivate(path -> activate(target, targetModel, path.getLastPathComponent()));
        target.onPopup(event -> {
            TreePath path = target.selectRowAt(event);
            JPopupMenu menu = path == null ? null : menuFor(target, targetModel, path.getLastPathComponent());
            if (menu != null) {
                menu.show(target, event.getX(), event.getY());
            }
        });
    }

    /**
     * Das Kontextmenü eines Knotens: „Neu lesen“ an allem, was Kinder liest, zuletzt „In neuem Reiter öffnen“ (ADR 0056
     * §5) an jedem Objekt; {@code null} ohne Eintrag.
     */
    JPopupMenu menuFor(NavigationTree target, DefaultTreeModel targetModel, Object node) {
        JPopupMenu menu = new JPopupMenu();
        if (node instanceof Lazy lazy && lazy != root) {
            JMenuItem again = new JMenuItem(REREAD);
            again.addActionListener(e -> load(target, targetModel, lazy, true));
            menu.add(again);
        }
        if (node instanceof Item item && !(node instanceof More) && !(node instanceof Root)) {
            if (menu.getComponentCount() > 0) {
                menu.addSeparator();
            }
            JMenuItem newTab = new JMenuItem(DeckContentTabs.OPEN_IN_NEW_TAB);
            newTab.addActionListener(e -> openInNewTab.accept(key(item), item.name()));
            menu.add(newTab);
        }
        return menu.getComponentCount() == 0 ? null : menu;
    }

    /**
     * Ein leerer Reiter kommt nach vorn: Er hat kein Objekt, also auch keine Auswahl in den Bäumen. Eine noch lesende
     * Tabelle füllt danach nur den Zwischenspeicher; ein neuer Klick auf denselben Knoten öffnet ihn wieder.
     */
    void forgetActivation() {
        activated = null;
        tree.clearSelection();
        hitsTree.clearSelection();
    }

    /** Ein Klick: „Weitere laden“ liest die nächste Seite; sonst rechts zeigen, eine Tabelle dafür erst lesen. */
    void activate(NavigationTree target, DefaultTreeModel targetModel, Object node) {
        activated = node;
        if (node instanceof More more) {
            load(target, targetModel, more.owner, false);
            return;
        }
        if (node instanceof TableNode table && table.details == null) {
            load(target, targetModel, table, false);
            return;
        }
        if (node instanceof Item item) {
            show.accept(shown(item));
            report.accept(StatusNote.plain(describe(item)));
            if (!(node instanceof Root)) {
                opened.accept(key(item), item.name());
            }
        }
    }

    private Shown shown(Item item) {
        String path = describe(item);
        if (item instanceof TableNode table) {
            return new Shown(asset(table), table.details, null, path);
        }
        if (item instanceof ColumnNode column) {
            TableNode table = column.table();
            return new Shown(table == null ? null : asset(table), table == null ? null : table.details,
                    column.column, path);
        }
        return new Shown(item instanceof Lazy lazy ? lazy.asset : null, null, null, path);
    }

    /** Nach dem Lesen der Einzelheiten deren frischer Stand (Titel, Beschreibung), sonst der aus der Liste. */
    private static MetadataAsset asset(TableNode table) {
        return table.details == null ? table.asset : table.details.table();
    }

    private NavigationTree shownTree() {
        return SEARCH.equals(cards.shown()) ? hitsTree : tree;
    }

    private void rereadSelected() {
        NavigationTree target = shownTree();
        DefaultTreeModel targetModel = target == hitsTree ? hitsModel : model;
        TreePath path = target.getSelectionPath();
        Object node = path == null ? null : path.getLastPathComponent();
        while (node instanceof TreeNode leaf && !(node instanceof Lazy)) {
            node = leaf.getParent();
        }
        if (node instanceof Lazy lazy && lazy != root) {
            load(target, targetModel, lazy, true);
        } else if (target == hitsTree) {
            search();
        } else {
            load(tree, model, root, true);
        }
    }

    // ---- Nachladen --------------------------------------------------------------------------------------------------

    /**
     * Liest die Kinder eines Knotens. Mit {@code refresh} von vorn; sonst die nächste Seite, falls der Knoten eine
     * hat, oder die erste.
     */
    private void load(NavigationTree target, DefaultTreeModel targetModel, Lazy node, boolean refresh) {
        if (node.loading || disposed) {
            return;
        }
        MetadataCatalog catalog = session.catalog().orElse(null);
        if (catalog == null) {
            node.error = NOT_CONNECTED;
            targetModel.nodeChanged(node);
            report.accept(new StatusNote(NOT_CONNECTED, StatusNote.Tone.ERROR, null, null));
            return;
        }
        String after = refresh || !node.loaded ? null : node.after;
        node.loading = true;
        node.error = null;
        targetModel.nodeChanged(node);
        report.accept(StatusNote.plain("Lese " + describe(node) + " …"));
        Background.run(() -> node.read(catalog, after), read -> {
            node.loading = false;
            if (disposed) {
                return;
            }
            boolean open = node == targetModel.getRoot() || target.isExpanded(new TreePath(node.getPath()));
            node.fill(read, after != null);
            node.loaded = true;
            targetModel.nodeStructureChanged(node);
            if ((open || node instanceof TableNode) && node.getChildCount() > 0) {
                target.expandPath(new TreePath(node.getPath()));
            }
            report.accept(StatusNote.plain(describe(node) + " · " + node.summary()));
            if (node instanceof TableNode table) {
                showLoaded(target, table);
            }
        }, error -> {
            node.loading = false;
            if (disposed) {
                return;
            }
            node.error = MetadataSessions.describe(error);
            targetModel.nodeChanged(node);
            report.accept(new StatusNote(describe(node) + ": " + node.error, StatusNote.Tone.ERROR, null, null));
        });
    }

    /**
     * Zeigt eine fertig gelesene Tabelle nur, wenn der Nutzer sie zuletzt angeklickt hat oder gerade sie oder eine
     * ihrer Spalten ausgewählt ist; sonst bleibt seine neuere Auswahl stehen.
     */
    private void showLoaded(NavigationTree target, TableNode table) {
        TreePath own = new TreePath(table.getPath());
        if (activated == table) {
            target.setSelectionPath(own);
            show.accept(shown(table));
            opened.accept(key(table), table.name());
            return;
        }
        TreePath selected = target.getSelectionPath();
        if (selected != null && own.isDescendant(selected) && selected.getLastPathComponent() instanceof Item item) {
            show.accept(shown(item));
        }
    }

    /** Sucht Tabellen beim Server; leere Eingabe tut nichts. */
    void search() {
        String text = search.getText().strip();
        if (text.isEmpty() || disposed) {
            return;
        }
        MetadataCatalog catalog = session.catalog().orElse(null);
        if (catalog == null) {
            report.accept(new StatusNote(NOT_CONNECTED, StatusNote.Tone.ERROR, null, null));
            return;
        }
        int round = ++searchRound;
        report.accept(StatusNote.plain("Suche Tabellen mit „" + text + "“ …"));
        Background.run(() -> catalog.searchTables(text, SEARCH_LIMIT), found -> {
            if (disposed || round != searchRound) {
                return;
            }
            hitsRoot.removeAllChildren();
            found.forEach(asset -> hitsRoot.add(new TableNode(asset, true)));
            hitsModel.nodeStructureChanged(hitsRoot);
            report.accept(StatusNote.plain(session.profile().label() + SEPARATOR + (found.isEmpty()
                    ? "keine Tabelle mit „" + text + "“" : count(found.size(), "Tabelle", "Tabellen")
                    + " mit „" + text + "“")));
        }, error -> {
            if (!disposed && round == searchRound) {
                report.accept(new StatusNote("Suche: " + MetadataSessions.describe(error), StatusNote.Tone.ERROR,
                        null, null));
            }
        });
    }

    /** Der Weg zu einem Knoten in Worten, für Statuszeile und Kopf der Ansicht rechts. */
    private String describe(Item item) {
        List<String> names = new ArrayList<>();
        for (TreeNode at = (TreeNode) item; at != null; at = at.getParent()) {
            if (at instanceof Item named && !(at instanceof Root)) {
                names.add(0, named.name());
            }
        }
        names.add(0, session.profile().label());
        String kind = item.kind();
        return String.join(SEPARATOR, names) + (kind.isEmpty() ? "" : " · " + kind);
    }

    private static String count(int number, String one, String many) {
        return number + " " + (number == 1 ? one : many);
    }

    private static String tip(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String text = description.strip();
        return "<html><div style='width:320px'>" + text.replace("&", "&amp;").replace("<", "&lt;")
                .replace("\n", "<br>") + "</div></html>";
    }

    // ---- Knoten -----------------------------------------------------------------------------------------------------

    /** Was jeder Knoten über sich sagt. */
    interface Item {

        String name();

        default String text() {
            return name();
        }

        Icon icon();

        /** Art in einem Wort für die Statuszeile, sonst leer. */
        String kind();

        default String tip() {
            return null;
        }
    }

    /** Ein Knoten, dessen Kinder erst beim Aufklappen gelesen werden, seitenweise. */
    private abstract static class Lazy extends DefaultMutableTreeNode implements Item {

        final MetadataAsset asset;
        boolean loaded;
        boolean loading;
        String error;
        /** Zeiger auf die nächste Seite der Kinder; {@code null}, wenn alle gelesen sind. */
        String after;
        int total = -1;

        Lazy(MetadataAsset asset) {
            super(asset == null ? "" : asset.label(), true);
            this.asset = asset;
        }

        @Override
        public String name() {
            return asset.label();
        }

        @Override
        public String tip() {
            return OpenMetadataObjectBrowser.tip(asset.description());
        }

        @Override
        public boolean getAllowsChildren() {
            return !loaded || getChildCount() > 0;
        }

        /** Liest eine Seite der Kinder beim Server; nie auf dem EDT. */
        abstract Object read(MetadataCatalog catalog, String after) throws IOException;

        /** Kinder für eine gelesene Seite. */
        abstract List<DefaultMutableTreeNode> children(MetadataPage<MetadataAsset> page);

        /** Übernimmt das Gelesene; auf dem EDT. Eine weitere Seite hängt an, sonst ersetzt sie. */
        @SuppressWarnings("unchecked")
        void fill(Object read, boolean more) {
            MetadataPage<MetadataAsset> page = (MetadataPage<MetadataAsset>) read;
            if (!more) {
                removeAllChildren();
            } else if (getChildCount() > 0 && getLastChild() instanceof More) {
                remove(getChildCount() - 1);
            }
            children(page).forEach(this::add);
            after = page.after();
            total = page.total();
            if (after != null) {
                int listed = listed();
                add(new More(this, total < 0 ? -1 : total - listed));
            }
        }

        int listed() {
            int listed = 0;
            for (int i = 0; i < getChildCount(); i++) {
                if (!(getChildAt(i) instanceof More)) {
                    listed++;
                }
            }
            return listed;
        }

        abstract String summary();
    }

    /** Die unsichtbare Wurzel: die Datenbankdienste. */
    private final class Root extends Lazy {

        Root() {
            super(new MetadataAsset(MetadataEntityType.DATABASE_SERVICE, "", DATABASES, "", "", ""));
        }

        @Override
        Object read(MetadataCatalog catalog, String after) throws IOException {
            return catalog.databaseServices(after);
        }

        @Override
        List<DefaultMutableTreeNode> children(MetadataPage<MetadataAsset> page) {
            return page.items().stream().<DefaultMutableTreeNode>map(ServiceNode::new).toList();
        }

        @Override
        String summary() {
            String version = session.serverVersion();
            return count(listed(), "Datenbankdienst", "Datenbankdienste")
                    + (version.isEmpty() ? "" : " · OpenMetadata " + version);
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.DATABASE;
        }

        @Override
        public String kind() {
            return "";
        }
    }

    private static final class ServiceNode extends Lazy {

        ServiceNode(MetadataAsset asset) {
            super(asset);
        }

        @Override
        Object read(MetadataCatalog catalog, String after) throws IOException {
            return catalog.databases(asset.fqn(), after);
        }

        @Override
        List<DefaultMutableTreeNode> children(MetadataPage<MetadataAsset> page) {
            return page.items().stream().<DefaultMutableTreeNode>map(DatabaseNode::new).toList();
        }

        @Override
        String summary() {
            return count(listed(), "Datenbank", "Datenbanken");
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.CATALOG;
        }

        @Override
        public String kind() {
            return MetadataEntityType.DATABASE_SERVICE.label();
        }
    }

    private static final class DatabaseNode extends Lazy {

        DatabaseNode(MetadataAsset asset) {
            super(asset);
        }

        @Override
        Object read(MetadataCatalog catalog, String after) throws IOException {
            return catalog.schemas(asset.fqn(), after);
        }

        @Override
        List<DefaultMutableTreeNode> children(MetadataPage<MetadataAsset> page) {
            return page.items().stream().<DefaultMutableTreeNode>map(SchemaNode::new).toList();
        }

        @Override
        String summary() {
            return count(listed(), "Schema", "Schemata");
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.DATABASE;
        }

        @Override
        public String kind() {
            return MetadataEntityType.DATABASE.label();
        }
    }

    private static final class SchemaNode extends Lazy {

        SchemaNode(MetadataAsset asset) {
            super(asset);
        }

        @Override
        Object read(MetadataCatalog catalog, String after) throws IOException {
            return catalog.tables(asset.fqn(), after);
        }

        @Override
        List<DefaultMutableTreeNode> children(MetadataPage<MetadataAsset> page) {
            return page.items().stream().<DefaultMutableTreeNode>map(asset -> new TableNode(asset, false)).toList();
        }

        @Override
        String summary() {
            return listed() == 0 ? "leer" : count(listed(), "Tabelle", "Tabellen");
        }

        @Override
        public Icon icon() {
            return NavigationTreeIcons.FOLDER;
        }

        @Override
        public String kind() {
            return MetadataEntityType.DATABASE_SCHEMA.label();
        }
    }

    /** Eine Tabelle: Spalten, Tags, Verantwortliche und Domänen werden beim Aufklappen oder Anklicken gelesen. */
    private static final class TableNode extends Lazy {

        /** Treffer der Suche: Die Zeile nennt das Schema dazu. */
        private final boolean hit;
        MetadataTableDetails details;

        TableNode(MetadataAsset asset, boolean hit) {
            super(asset);
            this.hit = hit;
        }

        @Override
        public String text() {
            if (!hit) {
                return name();
            }
            String fqn = asset.fqn();
            int last = fqn.lastIndexOf('.');
            return last > 0 ? name() + "  (" + fqn.substring(0, last) + ")" : name();
        }

        @Override
        Object read(MetadataCatalog catalog, String after) throws IOException {
            return catalog.table(asset.fqn());
        }

        @Override
        List<DefaultMutableTreeNode> children(MetadataPage<MetadataAsset> page) {
            return List.of();
        }

        @Override
        void fill(Object read, boolean more) {
            details = (MetadataTableDetails) read;
            removeAllChildren();
            details.columns().forEach(column -> add(new ColumnNode(column)));
            after = null;
        }

        @Override
        String summary() {
            return details == null ? "" : count(details.columns().size(), "Spalte", "Spalten");
        }

        @Override
        public Icon icon() {
            return details != null && details.tableType().toLowerCase(java.util.Locale.ROOT).contains("view")
                    ? SqlLabIcons.VIEW : SqlLabIcons.TABLE;
        }

        @Override
        public String kind() {
            return MetadataEntityType.TABLE.label();
        }
    }

    /** Eine Spalte mit Datentyp; Unterspalten (Struktur-Typen) darunter. */
    private static final class ColumnNode extends DefaultMutableTreeNode implements Item {

        final MetadataColumn column;

        ColumnNode(MetadataColumn column) {
            super(column.name(), !column.children().isEmpty());
            this.column = column;
            column.children().forEach(child -> add(new ColumnNode(child)));
        }

        TableNode table() {
            for (TreeNode at = getParent(); at != null; at = at.getParent()) {
                if (at instanceof TableNode table) {
                    return table;
                }
            }
            return null;
        }

        @Override
        public String name() {
            return column.name();
        }

        @Override
        public String text() {
            return column.dataType().isEmpty() ? column.name() : column.name() + "  " + column.dataType();
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.COLUMN;
        }

        @Override
        public String kind() {
            return "Spalte";
        }

        @Override
        public String tip() {
            return OpenMetadataObjectBrowser.tip(column.description());
        }
    }

    /** „Weitere laden …“ am Ende einer Liste: ein Klick liest die nächste Seite. */
    private static final class More extends DefaultMutableTreeNode implements Item {

        final Lazy owner;
        private final int remaining;

        More(Lazy owner, int remaining) {
            super("Weitere laden", false);
            this.owner = owner;
            this.remaining = remaining;
        }

        @Override
        public String name() {
            return remaining > 0 ? "Weitere laden … (noch " + remaining + ")" : "Weitere laden …";
        }

        @Override
        public Icon icon() {
            return ComposerIcons.chevronDown();
        }

        @Override
        public String kind() {
            return "";
        }

        @Override
        public String tip() {
            return "Liest die nächste Seite";
        }
    }

    private static final class ObjectRenderer extends NavigationTreeRenderer {

        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded,
                                                      boolean leaf, int row, boolean focus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, focus);
            if (value instanceof Item item) {
                setIcon(item.icon());
                String text = item.text();
                setToolTipText(item.tip());
                if (value instanceof Lazy lazy) {
                    if (lazy.loading) {
                        text += " …";
                    }
                    if (lazy.error != null) {
                        setForeground(Comic.RED);
                        setToolTipText(SqlLabResultView.plainTip(lazy.error));
                    } else if (!lazy.loaded && item.tip() == null) {
                        setToolTipText("Wird beim Aufklappen gelesen");
                    }
                }
                setText(text);
            }
            return this;
        }
    }
}
