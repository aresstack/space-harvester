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
import com.aresstack.spaceharvester.deck.sqllab.SqlCatalog;
import com.aresstack.spaceharvester.deck.sqllab.SqlColumn;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlDataset;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetDetails;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatasetPage;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSession;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSessions;
import com.aresstack.spaceharvester.deck.sqllab.SqlSchemaRef;
import com.aresstack.spaceharvester.deck.sqllab.SqlTable;
import com.aresstack.spaceharvester.deck.sqllab.SqlTableStructure;
import java.awt.Component;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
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
 * Objektbrowser einer SQL-Lab-Verbindung in der Seitenleiste, zwei Sichten: „Datenbanken“ (Datenbankverbindung,
 * Katalog, Schema, Tabelle oder Sicht, Spalte mit Datentyp) und „Datasets“ (physische und virtuelle Datasets mit
 * Spalten und Kennzahlen). Jede Ebene wird erst beim Aufklappen gelesen, nie alles auf einmal. Liest nur Metadaten
 * über den {@link SqlCatalog}; ausführen kann der Objektbrowser nichts. Ein Fehler steht als Fehler am Knoten und in
 * der Statuszeile, nie als „leer“.
 */
final class SqlLabObjectBrowser {

    static final String DATABASES = "Datenbanken";
    static final String DATASETS = "Datasets";
    /** Art der Seitenleiste ({@link SideViews#kind}). */
    static final String SIDE_KIND = "SQL Lab";
    static final String INSERT = "Namen in den Editor einfügen";
    static final String INSERT_EXPRESSION = "Ausdruck in den Editor einfügen";
    static final String REREAD = "Neu lesen";
    static final String OPEN_QUERY = "Abfrage als neuen Entwurf öffnen";
    private static final String NOT_CONNECTED = "Nicht verbunden";
    private static final String SEPARATOR = " › ";

    private final SqlLabSession session;
    private final SideCards cards = new SideCards(SIDE_KIND);
    private final Root databaseRoot = new Root();
    private final DefaultTreeModel databaseModel = new DefaultTreeModel(databaseRoot, true);
    private final NavigationTree databaseTree =
            new NavigationTree(databaseModel, "Datenbanken, Schemata, Tabellen und Spalten");
    private final DatasetRoot datasetRoot = new DatasetRoot();
    private final DefaultTreeModel datasetModel = new DefaultTreeModel(datasetRoot, true);
    private final NavigationTree datasetTree = new NavigationTree(datasetModel, "Datasets mit Spalten und Kennzahlen");
    /** „Tabellen filtern …“: zeigt in den gelesenen Schemata nur passende Tabellen und Sichten. */
    final PlaceholderField filter = new PlaceholderField(12, "Tabellen filtern …");
    /** Sucht Datasets beim Server nach ihrem Namen, mit der Eingabetaste. */
    final PlaceholderField datasetSearch = new PlaceholderField(12, "Datasets suchen (Eingabe) …");
    private final Consumer<StatusNote> report;
    private Consumer<String> insert = text -> { };
    private BiConsumer<String, String> openDraft = (title, sql) -> { };
    private boolean datasetsAsked;
    private boolean disposed;

    /**
     * @param report Stand und Fehler für die Statuszeile
     */
    SqlLabObjectBrowser(SqlLabSession session, Consumer<StatusNote> report) {
        this.session = session;
        this.report = report;
        prepare(databaseTree, databaseModel);
        prepare(datasetTree, datasetModel);
        filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }
        });
        datasetSearch.addActionListener(e -> searchDatasets());
        IconButton collapse = new IconButton(Glyph.COLLAPSE_ALL, "Alles zuklappen");
        collapse.addActionListener(e -> shownTree().collapseAll());
        IconButton reread = new IconButton(Glyph.REFRESH, "Gewähltes neu lesen (übergeht den Zwischenspeicher des "
                + "Servers); ohne Auswahl die ganze Liste");
        reread.addActionListener(e -> rereadSelected());
        cards.card(new SideViews.View(DATABASES, SqlLabIcons.DATABASE,
                        "Datenbanken: Kataloge, Schemata, Tabellen, Sichten und Spalten", true),
                new SideHead(DATABASES, filter), Comic.scroll(databaseTree));
        cards.card(new SideViews.View(DATASETS, SqlLabIcons.DATASET,
                        "Datasets: physische und virtuelle Datasets mit Spalten und Kennzahlen", false),
                new SideHead(DATASETS, datasetSearch), Comic.scroll(datasetTree));
        cards.foot(new SideFoot(SideFoot.buttons(collapse, reread), null, null));
        // Die Datasets werden erst gelesen, wenn ihre Sicht zum ersten Mal gezeigt wird (Klick auf ihr Symbol).
        cards.onShown(() -> {
            if (DATASETS.equals(cards.shown()) && !datasetsAsked && session.catalog().isPresent()) {
                searchDatasets();
            }
        });
    }

    JComponent component() {
        return cards;
    }

    /** Wohin „Namen in den Editor einfügen“ schreibt. */
    void onInsert(Consumer<String> target) {
        insert = target;
    }

    /** Wer aus der Abfrage eines virtuellen Datasets einen neuen Entwurf macht (Titel, SQL). */
    void onOpenDraft(BiConsumer<String, String> target) {
        openDraft = target;
    }

    /** Übernimmt die Datenbankverbindungen der Sitzung (nach dem Verbinden, ohne neue Anfrage). */
    void connected() {
        // Nach erneutem Anmelden: Was zuvor an der fehlenden Anmeldung scheiterte, lässt sich wieder aufklappen.
        clearErrors(databaseModel, databaseRoot);
        clearErrors(datasetModel, datasetRoot);
        databaseRoot.fill(session.databases());
        databaseRoot.loaded = true;
        databaseRoot.error = null;
        databaseModel.nodeStructureChanged(databaseRoot);
        if (session.databases().isEmpty()) {
            report.accept(StatusNote.plain(session.profile().label() + SEPARATOR
                    + "keine Datenbank für SQL Lab freigegeben"));
        } else {
            report.accept(StatusNote.plain(session.profile().label() + SEPARATOR + count(session.databases().size(),
                    "Datenbank", "Datenbanken")));
        }
        if (DATASETS.equals(cards.shown()) && !datasetsAsked) {
            searchDatasets();
        }
    }

    void dispose() {
        disposed = true;
    }

    private static void clearErrors(DefaultTreeModel model, DefaultMutableTreeNode root) {
        List<Lazy<?>> failed = new ArrayList<>();
        root.depthFirstEnumeration().asIterator().forEachRemaining(node -> {
            if (node instanceof Lazy<?> lazy && lazy.error != null) {
                failed.add(lazy);
            }
        });
        for (Lazy<?> lazy : failed) {
            lazy.error = null;
            model.nodeChanged(lazy);
        }
    }

    NavigationTree databaseTree() {
        return databaseTree;
    }

    NavigationTree datasetTree() {
        return datasetTree;
    }

    /** Zeigt eine der beiden Sichten ({@link #DATABASES}, {@link #DATASETS}). */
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

    // ---- Aufbau -----------------------------------------------------------------------------------------------------

    private void prepare(NavigationTree tree, DefaultTreeModel model) {
        model.setAsksAllowsChildren(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new ObjectRenderer());
        tree.onExpand(path -> {
            if (path.getLastPathComponent() instanceof Lazy<?> lazy && !lazy.loaded) {
                load(tree, model, lazy, false);
            }
        });
        tree.onActivate(path -> {
            Object node = path.getLastPathComponent();
            if (node instanceof More more) {
                loadDatasets(more.query, more.page);
            } else if (node instanceof Item item) {
                report.accept(StatusNote.plain(describe(item)));
            }
        });
        tree.onPopup(event -> {
            TreePath path = tree.selectRowAt(event);
            if (path != null && path.getLastPathComponent() instanceof Item item) {
                JPopupMenu menu = contextMenu(tree, model, item);
                if (menu.getComponentCount() > 0) {
                    menu.show(tree, event.getX(), event.getY());
                }
            }
        });
    }

    /** Das Menü eines Knotens (für Tests sichtbar). */
    JPopupMenu contextMenu(NavigationTree tree, DefaultTreeModel model, Item item) {
        JPopupMenu menu = new JPopupMenu();
        String text = item.insertText();
        if (text != null && !text.isBlank()) {
            JMenuItem entry = new JMenuItem(item instanceof MetricNode ? INSERT_EXPRESSION : INSERT);
            entry.addActionListener(e -> insert.accept(text));
            menu.add(entry);
        }
        if (item instanceof DatasetNode dataset && dataset.dataset.virtual()) {
            JMenuItem open = new JMenuItem(OPEN_QUERY);
            open.addActionListener(e -> openQuery(dataset));
            menu.add(open);
        }
        if (item instanceof Lazy<?> lazy) {
            JMenuItem again = new JMenuItem(REREAD);
            again.addActionListener(e -> load(tree, model, lazy, true));
            menu.add(again);
        }
        return menu;
    }

    private NavigationTree shownTree() {
        return DATASETS.equals(cards.shown()) ? datasetTree : databaseTree;
    }

    private void rereadSelected() {
        boolean datasets = DATASETS.equals(cards.shown());
        NavigationTree tree = datasets ? datasetTree : databaseTree;
        TreePath path = tree.getSelectionPath();
        Object node = path == null ? null : path.getLastPathComponent();
        // Eine Spalte oder Kennzahl liest man über das neu, was sie enthält.
        while (node instanceof TreeNode leaf && !(node instanceof Lazy<?>)) {
            node = leaf.getParent();
        }
        if (node instanceof Lazy<?> lazy && lazy != databaseRoot) {
            load(tree, datasets ? datasetModel : databaseModel, lazy, true);
        } else if (datasets) {
            searchDatasets();
        } else {
            load(databaseTree, databaseModel, databaseRoot, true);
        }
    }

    // ---- Nachladen --------------------------------------------------------------------------------------------------

    private <T> void load(NavigationTree tree, DefaultTreeModel model, Lazy<T> node, boolean refresh) {
        if (node.loading || disposed) {
            return;
        }
        SqlCatalog catalog = session.catalog().orElse(null);
        if (catalog == null) {
            node.error = NOT_CONNECTED;
            model.nodeChanged(node);
            report.accept(new StatusNote(NOT_CONNECTED, StatusNote.Tone.ERROR, null, null));
            return;
        }
        node.loading = true;
        node.error = null;
        model.nodeChanged(node);
        report.accept(StatusNote.plain("Lese " + describe(node) + " …"));
        Background.run(() -> node.read(catalog, refresh), read -> {
            node.loading = false;
            if (disposed) {
                return;
            }
            TreePath chosen = tree.getSelectionPath();
            boolean open = node == model.getRoot() || tree.isExpanded(new TreePath(node.getPath()));
            node.fill(read);
            node.loaded = true;
            if (node == databaseRoot && read instanceof List<?> databases) {
                session.databases(databases.stream().map(SqlDatabase.class::cast).toList());
            }
            model.nodeStructureChanged(node);
            if (open && node.getChildCount() > 0) {
                tree.expandPath(new TreePath(node.getPath()));
            }
            // Ein Strukturwechsel nimmt dem Baum die Auswahl unter dem Knoten: Der Knoten selbst bleibt gewählt.
            if (chosen != null && chosen.getLastPathComponent() == node) {
                tree.setSelectionPath(chosen);
            }
            report.accept(StatusNote.plain(describe(node) + " · " + node.summary()));
        }, error -> {
            node.loading = false;
            if (disposed) {
                return;
            }
            node.error = SqlLabSessions.describe(error);
            model.nodeChanged(node);
            report.accept(new StatusNote(describe(node) + ": " + node.error, StatusNote.Tone.ERROR, null, null));
        });
    }

    /** Sucht beim Server: die erste Seite der Datasets, deren Name den Suchtext enthält (leer: alle). */
    void searchDatasets() {
        datasetsAsked = true;
        loadDatasets(datasetSearch.getText().strip(), 0);
    }

    private void loadDatasets(String query, int page) {
        if (datasetRoot.loading || disposed) {
            return;
        }
        SqlCatalog catalog = session.catalog().orElse(null);
        if (catalog == null) {
            report.accept(new StatusNote(NOT_CONNECTED, StatusNote.Tone.ERROR, null, null));
            return;
        }
        datasetRoot.loading = true;
        report.accept(StatusNote.plain(query.isEmpty() ? "Lese Datasets …" : "Suche Datasets mit „" + query + "“ …"));
        Background.run(() -> catalog.datasets(query, page), found -> {
            datasetRoot.loading = false;
            if (disposed) {
                return;
            }
            // Eine weitere Seite hängt an: Was schon aufgeklappt ist, bleibt es.
            List<TreePath> open = new ArrayList<>();
            Enumeration<TreePath> expanded = datasetTree.getExpandedDescendants(new TreePath(datasetRoot));
            if (expanded != null && page > 0) {
                expanded.asIterator().forEachRemaining(open::add);
            }
            datasetRoot.add(found, query, page);
            datasetRoot.loaded = true;
            datasetModel.nodeStructureChanged(datasetRoot);
            open.forEach(datasetTree::expandPath);
            int shown = datasetRoot.datasets();
            String what = found.total() == 0
                    ? query.isEmpty() ? "keine Datasets" : "kein Dataset mit „" + query + "“"
                    : shown < found.total() ? shown + " von " + count(found.total(), "Dataset", "Datasets")
                    : count(found.total(), "Dataset", "Datasets");
            report.accept(StatusNote.plain(session.profile().label() + SEPARATOR + what));
        }, error -> {
            datasetRoot.loading = false;
            if (!disposed) {
                report.accept(new StatusNote("Datasets: " + SqlLabSessions.describe(error), StatusNote.Tone.ERROR,
                        null, null));
            }
        });
    }

    /** Die Abfrage eines virtuellen Datasets als neuer Entwurf; sie wird dafür gelesen, falls noch nicht geschehen. */
    private void openQuery(DatasetNode node) {
        if (node.details != null) {
            openDraft.accept(node.dataset.name(), node.details.sql());
            return;
        }
        SqlCatalog catalog = session.catalog().orElse(null);
        if (catalog == null) {
            report.accept(new StatusNote(NOT_CONNECTED, StatusNote.Tone.ERROR, null, null));
            return;
        }
        int id = node.dataset.id();
        Background.run(() -> catalog.dataset(id), details -> {
            if (!disposed) {
                openDraft.accept(details.dataset().name(), details.sql());
            }
        }, error -> report.accept(new StatusNote(node.dataset.name() + ": " + SqlLabSessions.describe(error),
                StatusNote.Tone.ERROR, null, null)));
    }

    /** Filtert Tabellen und Sichten aller gelesenen Schemata nach dem Namen; Aufgeklapptes bleibt aufgeklappt. */
    private void applyFilter() {
        List<TreePath> open = new ArrayList<>();
        Enumeration<TreePath> expanded = databaseTree.getExpandedDescendants(new TreePath(databaseRoot));
        if (expanded != null) {
            expanded.asIterator().forEachRemaining(open::add);
        }
        List<SchemaNode> schemas = new ArrayList<>();
        databaseRoot.depthFirstEnumeration().asIterator().forEachRemaining(node -> {
            if (node instanceof SchemaNode schema && schema.loaded) {
                schemas.add(schema);
            }
        });
        for (SchemaNode schema : schemas) {
            schema.refill();
            databaseModel.nodeStructureChanged(schema);
        }
        open.forEach(databaseTree::expandPath);
    }

    private boolean matches(String name) {
        String needle = filter.getText().strip().toLowerCase(Locale.GERMANY);
        return needle.isEmpty() || name.toLowerCase(Locale.GERMANY).contains(needle);
    }

    /** Der Weg zu einem Knoten in Worten, für die Statuszeile. */
    private String describe(Item item) {
        List<String> parts = new ArrayList<>();
        parts.add(session.profile().label());
        if (item instanceof TreeNode node) {
            List<String> names = new ArrayList<>();
            for (TreeNode at = node; at != null; at = at.getParent()) {
                if (at instanceof Item named && !(at instanceof Root) && !(at instanceof DatasetRoot)) {
                    names.add(0, named.name());
                } else if (at instanceof DatasetRoot) {
                    names.add(0, DATASETS);
                }
            }
            parts.addAll(names);
        }
        String kind = item.kind();
        return String.join(SEPARATOR, parts) + (kind.isEmpty() ? "" : " · " + kind);
    }

    private static String count(int number, String one, String many) {
        return number + " " + (number == 1 ? one : many);
    }

    private static String html(List<String> lines) {
        return lines.isEmpty() ? null : "<html>" + String.join("<br>", lines.stream()
                .map(line -> line.replace("&", "&amp;").replace("<", "&lt;")).toList()) + "</html>";
    }

    // ---- Knoten -----------------------------------------------------------------------------------------------------

    /** Was jeder Knoten über sich sagt: Zeile, Symbol, Tooltip, und was er in den Editor einfügt. */
    interface Item {

        String name();

        /** Die Zeile im Baum. */
        default String text() {
            return name();
        }

        Icon icon();

        /** Art in einem Wort für die Statuszeile, sonst leer. */
        String kind();

        default String tip() {
            return null;
        }

        /** Was „in den Editor einfügen“ schreibt; {@code null} ohne. */
        default String insertText() {
            return null;
        }
    }

    /** Ein Knoten, dessen Kinder erst beim Aufklappen gelesen werden. */
    private abstract static class Lazy<T> extends DefaultMutableTreeNode implements Item {

        final String name;
        boolean loaded;
        boolean loading;
        String error;

        Lazy(String name) {
            super(name, true);
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public boolean getAllowsChildren() {
            return !loaded || getChildCount() > 0;
        }

        /** Liest die Kinder beim Server; nie auf dem EDT. */
        abstract T read(SqlCatalog catalog, boolean refresh) throws IOException;

        /** Übernimmt das Gelesene; auf dem EDT. */
        abstract void fill(T read);

        /** Was gelesen wurde, in Worten für die Statuszeile. */
        abstract String summary();

        void replaceChildren(List<? extends DefaultMutableTreeNode> next) {
            removeAllChildren();
            next.forEach(this::add);
        }
    }

    /** Die unsichtbare Wurzel der Sicht „Datenbanken“: die Datenbankverbindungen. */
    private final class Root extends Lazy<List<SqlDatabase>> {

        Root() {
            super(DATABASES);
        }

        @Override
        List<SqlDatabase> read(SqlCatalog catalog, boolean refresh) throws IOException {
            return catalog.databases();
        }

        @Override
        void fill(List<SqlDatabase> databases) {
            Map<Integer, DatabaseNode> known = new HashMap<>();
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i) instanceof DatabaseNode node) {
                    known.put(node.database.id(), node);
                }
            }
            // Schon aufgeklappte Datenbanken behalten ihren Inhalt.
            replaceChildren(databases.stream().map(database -> {
                DatabaseNode before = known.get(database.id());
                return before != null && before.database.equals(database) ? before : new DatabaseNode(database);
            }).toList());
        }

        @Override
        String summary() {
            return count(getChildCount(), "Datenbank", "Datenbanken");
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

    /** Eine Datenbankverbindung: darunter ihre Kataloge, ohne Kataloge gleich ihre Schemata. */
    private final class DatabaseNode extends Lazy<List<String>> {

        final SqlDatabase database;

        DatabaseNode(SqlDatabase database) {
            super(database.name());
            this.database = database;
        }

        @Override
        List<String> read(SqlCatalog catalog, boolean refresh) throws IOException {
            return database.hasCatalogs() ? catalog.catalogs(database.id(), refresh)
                    : catalog.schemas(database.id(), null, refresh);
        }

        @Override
        void fill(List<String> names) {
            replaceChildren(names.stream().map(name -> database.hasCatalogs()
                    ? new CatalogNode(database, name) : new SchemaNode(database, null, name)).toList());
        }

        @Override
        String summary() {
            return database.hasCatalogs() ? count(getChildCount(), "Katalog", "Kataloge")
                    : count(getChildCount(), "Schema", "Schemata");
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.DATABASE;
        }

        @Override
        public String kind() {
            return "Datenbank";
        }

        @Override
        public String tip() {
            List<String> lines = new ArrayList<>();
            if (!database.backend().isEmpty()) {
                lines.add("Art: " + database.backend());
            }
            lines.add(database.runsAsync() ? "Abfragen laufen beim Server im Hintergrund"
                    : "Abfragen antworten sofort");
            return html(lines);
        }
    }

    /** Ein Katalog einer Datenbank: darunter seine Schemata. */
    private final class CatalogNode extends Lazy<List<String>> {

        final SqlDatabase database;

        CatalogNode(SqlDatabase database, String name) {
            super(name);
            this.database = database;
        }

        @Override
        List<String> read(SqlCatalog catalog, boolean refresh) throws IOException {
            return catalog.schemas(database.id(), name, refresh);
        }

        @Override
        void fill(List<String> names) {
            replaceChildren(names.stream().map(schema -> new SchemaNode(database, name, schema)).toList());
        }

        @Override
        String summary() {
            return count(getChildCount(), "Schema", "Schemata");
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.CATALOG;
        }

        @Override
        public String kind() {
            return "Katalog";
        }

        @Override
        public String insertText() {
            return name;
        }
    }

    /** Ein Schema: darunter seine Tabellen und Sichten, gefiltert nach {@link #filter}. */
    private final class SchemaNode extends Lazy<List<SqlTable>> {

        final SqlSchemaRef ref;
        private List<SqlTable> listing = List.of();

        SchemaNode(SqlDatabase database, String catalog, String name) {
            super(name);
            this.ref = new SqlSchemaRef(database.id(), catalog, name);
        }

        @Override
        List<SqlTable> read(SqlCatalog catalog, boolean refresh) throws IOException {
            return catalog.tables(ref, refresh);
        }

        @Override
        void fill(List<SqlTable> tables) {
            listing = tables;
            refill();
        }

        /** Zeigt die gelesenen Tabellen, die zum Filter passen; schon aufgeklappte behalten ihre Spalten. */
        void refill() {
            Map<String, TableNode> known = new HashMap<>();
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i) instanceof TableNode node) {
                    known.put(node.name, node);
                }
            }
            replaceChildren(listing.stream().filter(table -> matches(table.name())).map(table -> {
                TableNode before = known.get(table.name());
                return before != null && before.table.equals(table) ? before : new TableNode(ref, table);
            }).toList());
        }

        @Override
        public boolean getAllowsChildren() {
            // Ein gelesenes Schema bleibt aufklappbar, auch wenn der Filter gerade alles verbirgt.
            return !loaded || !listing.isEmpty();
        }

        @Override
        String summary() {
            long views = listing.stream().filter(table -> table.kind() != SqlTable.Kind.TABLE).count();
            long tables = listing.size() - views;
            return listing.isEmpty() ? "leer" : count((int) tables, "Tabelle", "Tabellen") + ", "
                    + count((int) views, "Sicht", "Sichten");
        }

        @Override
        public Icon icon() {
            return NavigationTreeIcons.FOLDER;
        }

        @Override
        public String kind() {
            return "Schema";
        }

        @Override
        public String insertText() {
            return name;
        }
    }

    /** Eine Tabelle oder Sicht: darunter ihre Spalten. */
    private final class TableNode extends Lazy<SqlTableStructure> {

        final SqlSchemaRef schema;
        final SqlTable table;
        private String comment = "";

        TableNode(SqlSchemaRef schema, SqlTable table) {
            super(table.name());
            this.schema = schema;
            this.table = table;
        }

        @Override
        SqlTableStructure read(SqlCatalog catalog, boolean refresh) throws IOException {
            return catalog.table(schema, name);
        }

        @Override
        void fill(SqlTableStructure structure) {
            comment = structure.comment();
            replaceChildren(structure.columns().stream().map(ColumnNode::new).toList());
        }

        @Override
        String summary() {
            return count(getChildCount(), "Spalte", "Spalten");
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.of(table.kind());
        }

        @Override
        public String kind() {
            return table.kind().label();
        }

        @Override
        public String tip() {
            List<String> lines = new ArrayList<>();
            lines.add(table.kind().label());
            if (!comment.isEmpty()) {
                lines.add(comment);
            }
            return html(lines);
        }

        @Override
        public String insertText() {
            return schema.schema() + "." + name;
        }
    }

    /** Eine Spalte einer Tabelle oder Sicht mit ihrem Datentyp. */
    private static final class ColumnNode extends DefaultMutableTreeNode implements Item {

        final SqlColumn column;

        ColumnNode(SqlColumn column) {
            super(column.name(), false);
            this.column = column;
        }

        @Override
        public String name() {
            return column.name();
        }

        @Override
        public String text() {
            return column.fullType().isEmpty() ? column.name() : column.name() + "  ·  " + column.fullType();
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.COLUMN;
        }

        @Override
        public String kind() {
            return column.fullType().isEmpty() ? "Spalte" : "Spalte " + column.fullType();
        }

        @Override
        public String tip() {
            List<String> lines = new ArrayList<>();
            if (!column.fullType().isEmpty()) {
                lines.add("Datentyp: " + column.fullType());
            }
            if (!column.keys().isEmpty()) {
                lines.add("Schlüssel: " + String.join(", ", column.keys()));
            }
            if (!column.comment().isEmpty()) {
                lines.add(column.comment());
            }
            return html(lines);
        }

        @Override
        public String insertText() {
            return column.name();
        }
    }

    /** Die unsichtbare Wurzel der Sicht „Datasets“: die gelesenen Seiten und, solange es mehr gibt, „Weitere …“. */
    private final class DatasetRoot extends DefaultMutableTreeNode implements Item {

        boolean loaded;
        boolean loading;

        DatasetRoot() {
            super(DATASETS, true);
        }

        /** Seite 0 ersetzt die Liste (neue Suche), jede weitere hängt an. */
        void add(SqlDatasetPage found, String query, int page) {
            if (page == 0) {
                removeAllChildren();
            } else if (getChildCount() > 0 && getLastChild() instanceof More) {
                remove(getChildCount() - 1);
            }
            found.datasets().forEach(dataset -> add(new DatasetNode(dataset)));
            if (datasets() < found.total() && !found.datasets().isEmpty()) {
                add(new More(query, page + 1, found.total() - datasets()));
            }
        }

        int datasets() {
            int count = 0;
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i) instanceof DatasetNode) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public String name() {
            return DATASETS;
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.DATASET;
        }

        @Override
        public String kind() {
            return "";
        }
    }

    /** Ein Dataset: darunter seine Spalten (auch berechnete) und Kennzahlen. */
    private final class DatasetNode extends Lazy<SqlDatasetDetails> {

        final SqlDataset dataset;
        private SqlDatasetDetails details;

        DatasetNode(SqlDataset dataset) {
            super(dataset.name());
            this.dataset = dataset;
        }

        @Override
        SqlDatasetDetails read(SqlCatalog catalog, boolean refresh) throws IOException {
            return catalog.dataset(dataset.id());
        }

        @Override
        void fill(SqlDatasetDetails read) {
            details = read;
            List<DefaultMutableTreeNode> children = new ArrayList<>();
            read.columns().forEach(column -> children.add(new DatasetColumnNode(column, read.timeColumn())));
            read.metrics().forEach(metric -> children.add(new MetricNode(metric)));
            replaceChildren(children);
        }

        @Override
        String summary() {
            return details == null ? "" : count(details.columns().size(), "Spalte", "Spalten") + ", "
                    + count(details.metrics().size(), "Kennzahl", "Kennzahlen");
        }

        @Override
        public Icon icon() {
            return dataset.virtual() ? SqlLabIcons.VIRTUAL_DATASET : SqlLabIcons.DATASET;
        }

        @Override
        public String kind() {
            return dataset.virtual() ? "virtuelles Dataset" : "physisches Dataset";
        }

        @Override
        public String tip() {
            List<String> lines = new ArrayList<>();
            lines.add(dataset.virtual() ? "Virtuelles Dataset (gespeicherte Abfrage)" : "Physisches Dataset (Tabelle)");
            if (!dataset.databaseName().isEmpty()) {
                lines.add("Datenbank: " + dataset.databaseName());
            }
            if (!dataset.catalog().isEmpty()) {
                lines.add("Katalog: " + dataset.catalog());
            }
            if (!dataset.schema().isEmpty()) {
                lines.add("Schema: " + dataset.schema());
            }
            if (!dataset.description().isEmpty()) {
                lines.add(dataset.description());
            }
            return html(lines);
        }

        @Override
        public String insertText() {
            // Ein physisches Dataset heißt wie seine Tabelle; ein virtuelles ist keine Tabelle der Datenbank.
            return dataset.virtual() ? null : dataset.schema().isEmpty() ? name : dataset.schema() + "." + name;
        }
    }

    /** Eine Spalte eines Datasets, auch eine berechnete. */
    private static final class DatasetColumnNode extends DefaultMutableTreeNode implements Item {

        final SqlDatasetDetails.Column column;
        private final boolean timeColumn;

        DatasetColumnNode(SqlDatasetDetails.Column column, String timeColumn) {
            super(column.name(), false);
            this.column = column;
            this.timeColumn = column.name().equals(timeColumn);
        }

        @Override
        public String name() {
            return column.name();
        }

        @Override
        public String text() {
            return column.type().isEmpty() ? column.name() : column.name() + "  ·  " + column.type();
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.COLUMN;
        }

        @Override
        public String kind() {
            return column.expression().isEmpty() ? "Spalte" : "berechnete Spalte";
        }

        @Override
        public String tip() {
            List<String> lines = new ArrayList<>();
            if (!column.label().isEmpty()) {
                lines.add(column.label());
            }
            if (!column.type().isEmpty()) {
                lines.add("Datentyp: " + column.type());
            }
            if (timeColumn) {
                lines.add("Zeitspalte des Datasets");
            } else if (column.temporal()) {
                lines.add("Zeit");
            }
            if (!column.expression().isEmpty()) {
                lines.add("Berechnet: " + column.expression());
            }
            if (!column.description().isEmpty()) {
                lines.add(column.description());
            }
            return html(lines);
        }

        @Override
        public String insertText() {
            return column.expression().isEmpty() ? column.name() : column.expression();
        }
    }

    /** Eine Kennzahl eines Datasets. */
    private static final class MetricNode extends DefaultMutableTreeNode implements Item {

        final SqlDatasetDetails.Metric metric;

        MetricNode(SqlDatasetDetails.Metric metric) {
            super(metric.name(), false);
            this.metric = metric;
        }

        @Override
        public String name() {
            return metric.name();
        }

        @Override
        public Icon icon() {
            return SqlLabIcons.METRIC;
        }

        @Override
        public String kind() {
            return "Kennzahl";
        }

        @Override
        public String tip() {
            List<String> lines = new ArrayList<>();
            if (!metric.label().isEmpty()) {
                lines.add(metric.label());
            }
            if (!metric.expression().isEmpty()) {
                lines.add("Ausdruck: " + metric.expression());
            }
            if (!metric.description().isEmpty()) {
                lines.add(metric.description());
            }
            return html(lines);
        }

        @Override
        public String insertText() {
            return metric.expression();
        }
    }

    /** „Weitere laden …“ am Ende der Datasets: ein Klick liest die nächste Seite. */
    private static final class More extends DefaultMutableTreeNode implements Item {

        final String query;
        final int page;
        private final int remaining;

        More(String query, int page, int remaining) {
            super("Weitere laden", false);
            this.query = query;
            this.page = page;
            this.remaining = remaining;
        }

        @Override
        public String name() {
            return "Weitere laden … (noch " + remaining + ")";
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
            return "Liest die nächste Seite der Datasets";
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
                if (value instanceof Lazy<?> lazy) {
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

    /** Für Tests: Fehler eines Knotens, sonst {@code null}. */
    static String error(Object node) {
        return node instanceof Lazy<?> lazy ? lazy.error : null;
    }
}
