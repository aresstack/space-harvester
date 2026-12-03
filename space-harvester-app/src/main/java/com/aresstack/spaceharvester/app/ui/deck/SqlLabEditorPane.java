package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.controls.ClosableTab;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.app.ui.controls.TabStrip;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.deck.editor.EditorSession;
import com.aresstack.spaceharvester.deck.editor.EditorSessions;
import com.aresstack.spaceharvester.deck.sqllab.SqlCatalog;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlDataset;
import com.aresstack.spaceharvester.deck.sqllab.SqlDraft;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSession;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSessions;
import com.aresstack.spaceharvester.deck.sqllab.SqlRun;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.GridBagLayout;
import java.awt.LayoutManager;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import javax.swing.ButtonGroup;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;

/**
 * Der SQL-Editor einer SQL-Lab-Verbindung: oben die Entwürfe als Reiter ({@link ClosableTab}) und rechts die Wahl von
 * Datenbank, Katalog (nur wenn die Datenbank Kataloge hat), Schema und Zeilenlimit, darunter der gemeinsame Editor
 * des Command Deck ({@link DocumentEditor}) mit SQL-Hervorhebung. Jeder Entwurf merkt sich seine eigene Wahl.
 *
 * <p>Ausgeführt wird nur über {@link #run()}, und das ruft nur der Knopf „Ausführen“ oder Strg+Eingabe im Editor.
 * Kein Beobachter des Textes führt aus: Eine Änderung am Entwurf, gleich von wem, löst nie eine Ausführung aus.
 */
final class SqlLabEditorPane extends JPanel {

    static final String ROW_LIMIT_KEY = "deck.sqllab.row-limit";
    static final String DATABASE_KEY = "deck.sqllab.database";
    /** Zeilenlimits zur Wahl; der Server kann ein kleineres durchsetzen. */
    static final List<Integer> ROW_LIMITS = List.of(10, 100, 1_000, 10_000, 100_000);
    static final int DEFAULT_ROW_LIMIT = 1_000;
    static final String DRAFT_TITLE = "Entwurf";
    static final String RUN_TIP = "SQL ausführen (Strg+Eingabe)";
    static final String NEW_DRAFT_TIP = "Neuer Entwurf";
    static final String NO_DATABASE = "Bitte zuerst eine Datenbank wählen";
    static final String EMPTY_DRAFT = "Der Entwurf ist leer";
    /** Der Eintrag „Vorgabe der Datenbank“ in den Listen Katalog und Schema. */
    static final String DEFAULT = "";
    private static final String NO_DRAFT = "none";
    private static final String RUN_ACTION = "sqllab-run";
    private static final int SELECTOR_WIDTH = 170;
    private static final int ROWS_WIDTH = 130;
    /** So viel Breite behalten die Reiter der Entwürfe mindestens: ein Reiter mit Kreuz und das Plus. */
    static final int TABS_WIDTH = 190;
    /** Abstand zwischen den Auswahllisten, wie in den übrigen Werkzeugzeilen. */
    private static final int CHOICE_GAP = 6;
    private static final int TITLE_LIMIT = 40;
    private static final char KEY_SEPARATOR = '\n';

    private final SqlLabSession session;
    private final Consumer<StatusNote> report;
    private final SqlLabDraftStore store = new SqlLabDraftStore();
    /** Die Entwürfe liegen im Speicher: Geladen wird ohne Hintergrund, der Editor ist sofort gefüllt. */
    private final EditorSessions documents = new EditorSessions(Runnable::run);
    /** Die Reiter der Entwürfe: dieselbe Zeile wie in Leseansicht und Suche; mehr Reiter als Platz rollen. */
    private final TabStrip tabs = new TabStrip(NEW_DRAFT_TIP, () -> open(null, ""));
    private final ButtonGroup pillGroup = new ButtonGroup();
    private final List<Draft> drafts = new ArrayList<>();
    private final CardLayout cards = new CardLayout();
    private final JPanel stage = new JPanel(cards);
    private final CardLayout toolCards = new CardLayout();
    private final JPanel editorTools = new JPanel(toolCards);
    final JComboBox<SqlDatabase> database =
            Comic.combo(value -> value instanceof SqlDatabase known ? known.name() : "Datenbank wählen");
    final JComboBox<String> catalog =
            Comic.combo(value -> value == null || value.toString().isEmpty() ? "Standard-Katalog" : value.toString());
    final JComboBox<String> schema =
            Comic.combo(value -> value == null || value.toString().isEmpty() ? "Standard-Schema" : value.toString());
    final JComboBox<Integer> rowLimit = Comic.combo(value -> value instanceof Integer limit
            ? NumberFormat.getIntegerInstance(Locale.GERMANY).format(limit) + " Zeilen" : "");
    private final Map<Integer, List<String>> catalogsOf = new HashMap<>();
    private final Map<String, List<String>> schemasOf = new HashMap<>();
    private Draft shown;
    /** Der Entwurf, dessen Abfrage zuletzt gestartet wurde. */
    private Draft ran;
    private int counter;
    private boolean adjusting;

    /** Ein Entwurf mit seinem Editor, seinem Reiter und seiner Wahl von Datenbank, Katalog und Schema. */
    private static final class Draft {

        private final String id;
        private final String title;
        private final EditorSession document;
        private final DocumentEditor editor;
        private ClosableTab pill;
        private SqlDatabase database;
        private String catalog = DEFAULT;
        private String schema = DEFAULT;

        Draft(String id, String title, EditorSession document, DocumentEditor editor) {
            this.id = id;
            this.title = title;
            this.document = document;
            this.editor = editor;
        }
    }

    /**
     * @param report Stand und Fehler für die Statuszeile
     */
    SqlLabEditorPane(SqlLabSession session, Consumer<StatusNote> report) {
        super(new BorderLayout());
        this.session = session;
        this.report = report;
        setOpaque(false);

        size(database, SELECTOR_WIDTH);
        size(catalog, SELECTOR_WIDTH);
        size(schema, SELECTOR_WIDTH);
        size(rowLimit, ROWS_WIDTH);
        database.setToolTipText("Datenbank, in der die Abfrage läuft");
        catalog.setToolTipText("Katalog, in dem die Abfrage läuft");
        schema.setToolTipText("Schema, in dem die Abfrage läuft");
        rowLimit.setToolTipText("So viele Zeilen liefert der Server höchstens");
        database.getAccessibleContext().setAccessibleName("Datenbank");
        catalog.getAccessibleContext().setAccessibleName("Katalog");
        schema.getAccessibleContext().setAccessibleName("Schema");
        rowLimit.getAccessibleContext().setAccessibleName("Zeilenlimit");
        catalog.setVisible(false);
        ROW_LIMITS.forEach(rowLimit::addItem);
        int remembered = AppState.shared().getInt(ROW_LIMIT_KEY, DEFAULT_ROW_LIMIT);
        rowLimit.setSelectedItem(ROW_LIMITS.contains(remembered) ? remembered : DEFAULT_ROW_LIMIT);
        rowLimit.addActionListener(e -> AppState.shared().put(ROW_LIMIT_KEY, limit()));
        database.addActionListener(e -> {
            if (!adjusting) {
                databaseChosen();
            }
        });
        catalog.addActionListener(e -> {
            if (!adjusting) {
                catalogChosen();
            }
        });
        schema.addActionListener(e -> {
            if (!adjusting && shown != null) {
                shown.schema = chosen(schema);
            }
        });

        stage.setOpaque(false);
        JPanel none = new JPanel(new GridBagLayout());
        none.setOpaque(false);
        none.add(Comic.muted("Kein Entwurf offen. Das Plus in der Reiterzeile legt einen an."));
        stage.add(none, NO_DRAFT);
        editorTools.setOpaque(false);
        JPanel noTools = new JPanel();
        noTools.setOpaque(false);
        editorTools.add(noTools, NO_DRAFT);

        JPanel choice = new JPanel(new ChoiceLayout());
        choice.setOpaque(false);
        choice.add(database);
        choice.add(catalog);
        choice.add(schema);
        choice.add(rowLimit);
        JComponent choiceBar = DeckBars.head(null, choice);
        JPanel head = new JPanel(new HeadLayout(tabs.component(), choiceBar));
        head.setOpaque(false);
        head.add(tabs.component());
        head.add(choiceBar);
        add(head, BorderLayout.NORTH);
        add(stage, BorderLayout.CENTER);
        open(null, "");
    }

    /** Die Werkzeugknöpfe des gezeigten Editors (Umbruch, Rückgängig, Kopieren …) für die Leiste mit der Lupe. */
    JComponent editorTools() {
        return editorTools;
    }

    /** Übernimmt die Datenbankverbindungen der Sitzung (nach dem Verbinden und nach „Neu lesen“). */
    void databases(List<SqlDatabase> known) {
        catalogsOf.clear();
        schemasOf.clear();
        adjusting = true;
        try {
            database.removeAllItems();
            known.forEach(database::addItem);
            database.setSelectedItem(null);
        } finally {
            adjusting = false;
        }
        String remembered = AppState.shared().get(DATABASE_KEY);
        SqlDatabase preferred = known.stream().filter(candidate -> candidate.name().equals(remembered)).findFirst()
                .orElse(known.isEmpty() ? null : known.get(0));
        for (Draft draft : drafts) {
            // Ein Entwurf behält seine Datenbank, solange es sie noch gibt; sonst gilt die gemerkte oder die erste.
            SqlDatabase before = draft.database;
            draft.database = before == null ? preferred : known.stream()
                    .filter(candidate -> candidate.id() == before.id()).findFirst().orElse(preferred);
            if (before == null || draft.database == null || draft.database.id() != before.id()) {
                draft.catalog = DEFAULT;
                draft.schema = DEFAULT;
            }
        }
        if (shown != null) {
            applyContext(shown);
        }
    }

    // ---- Entwürfe ---------------------------------------------------------------------------------------------------

    /** Der gezeigte Entwurf mit Text und Wahl. */
    Optional<SqlDraft> current() {
        return Optional.ofNullable(shown).map(SqlLabEditorPane::snapshot);
    }

    /** Ersetzt den Text des gezeigten Entwurfs (im Editor rückgängig zu machen); ohne Entwurf entsteht einer. */
    SqlDraft write(String sql) {
        if (shown == null) {
            return snapshot(open(null, sql));
        }
        shown.editor.replaceText(sql == null ? "" : sql);
        return snapshot(shown);
    }

    /** Legt einen neuen Entwurf an und zeigt ihn. */
    SqlDraft create(String title, String sql) {
        return snapshot(open(title, sql));
    }

    /**
     * Legt einen Entwurf mit der Abfrage eines virtuellen Datasets an und zeigt ihn. Er läuft dort, wo das Dataset
     * liegt (Datenbank, Katalog, Schema), nicht dort, wo der gezeigte Entwurf läuft. Steht die Datenbank des Datasets
     * nicht zur Wahl, bleibt die Datenbank offen: Ausführen verlangt dann zuerst eine Wahl.
     */
    SqlDraft create(SqlDataset origin, String sql) {
        return snapshot(open(origin.name(), sql, origin));
    }

    /** Fügt Text an der Schreibmarke des gezeigten Entwurfs ein; ohne Entwurf entsteht einer damit. */
    void insert(String text) {
        if (shown == null) {
            open(null, text);
            return;
        }
        shown.editor.insertAt(shown.editor.caretOffset(), text);
        shown.editor.focusText();
    }

    /** Titel der offenen Entwürfe in der Reihenfolge der Reiter. */
    List<String> titles() {
        return drafts.stream().map(draft -> draft.title).toList();
    }

    /** Der Editor des gezeigten Entwurfs; {@code null} ohne. */
    DocumentEditor shownEditor() {
        return shown == null ? null : shown.editor;
    }

    /** Titel des Entwurfs, dessen Abfrage zuletzt gestartet wurde; leer ohne. */
    String ranTitle() {
        return ran == null ? "" : ran.title;
    }

    private Draft open(String title, String sql) {
        return open(title, sql, null);
    }

    /** @param origin das Dataset, dessen Abfrage der Entwurf ist; {@code null} für einen gewöhnlichen Entwurf */
    private Draft open(String title, String sql, SqlDataset origin) {
        String name = unique(title);
        String id = "sqllab:/" + session.id() + "/" + (++counter);
        store.put(id, name, sql);
        EditorSession document = documents.open(store, id, SqlLabDraftStore.documentName(name));
        DocumentEditor editor = new DocumentEditor(document);
        editor.codeOnly();
        editor.shortcut(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK), RUN_ACTION, this::run);
        Draft draft = new Draft(id, name, document, editor);
        // Die Abfrage eines Datasets läuft, wo das Dataset liegt. Sonst beginnt ein neuer Entwurf mit der Wahl des
        // gezeigten, sonst mit der gemerkten oder ersten Datenbank.
        if (origin != null) {
            draft.database = offered(origin.databaseId());
            if (draft.database != null) {
                draft.catalog = draft.database.hasCatalogs() ? origin.catalog() : DEFAULT;
                draft.schema = origin.schema();
            }
        } else if (shown != null) {
            draft.database = shown.database;
            draft.catalog = shown.catalog;
            draft.schema = shown.schema;
        } else if (database.getItemCount() > 0) {
            String remembered = AppState.shared().get(DATABASE_KEY);
            draft.database = database.getItemAt(0);
            for (int i = 0; i < database.getItemCount(); i++) {
                if (database.getItemAt(i).name().equals(remembered)) {
                    draft.database = database.getItemAt(i);
                }
            }
        }
        ClosableTab pill = new ClosableTab(null, name, "SQL-Entwurf „" + name + "“",
                "Entwurf schließen (auch Mittelklick auf den Reiter)", () -> close(draft));
        pill.addActionListener(e -> show(draft));
        draft.pill = pill;
        pillGroup.add(pill);
        tabs.add(pill);
        drafts.add(draft);
        stage.add(editor, id);
        editorTools.add(editor.detachTools(), id);
        show(draft);
        return draft;
    }

    /** Die Datenbank mit dieser Kennung, wenn sie zur Wahl steht; sonst {@code null}. */
    private SqlDatabase offered(int id) {
        for (int i = 0; i < database.getItemCount(); i++) {
            if (database.getItemAt(i).id() == id) {
                return database.getItemAt(i);
            }
        }
        return null;
    }

    private void show(Draft draft) {
        shown = draft;
        if (draft == null) {
            pillGroup.clearSelection();
            cards.show(stage, NO_DRAFT);
            toolCards.show(editorTools, NO_DRAFT);
            return;
        }
        draft.pill.setSelected(true);
        tabs.reveal(draft.pill);
        cards.show(stage, draft.id);
        toolCards.show(editorTools, draft.id);
        applyContext(draft);
    }

    /** Das Kreuz am Reiter: Der Entwurf verschwindet samt Text; gefragt wird nicht, er liegt nirgends sonst. */
    private void close(Draft draft) {
        int index = drafts.indexOf(draft);
        if (index < 0) {
            return;
        }
        drafts.remove(index);
        documents.close(draft.document);
        store.remove(draft.id);
        pillGroup.remove(draft.pill);
        tabs.remove(draft.pill);
        stage.remove(draft.editor);
        editorTools.remove(draft.editor.detachTools());
        if (ran == draft) {
            ran = null;
        }
        if (shown == draft) {
            show(drafts.isEmpty() ? null : drafts.get(Math.min(index, drafts.size() - 1)));
        }
    }

    /** Ein Titel, den noch kein Reiter trägt: ohne Vorgabe „Entwurf n“, bei Gleichheit mit „(2)“, „(3)“ … */
    private String unique(String wanted) {
        String title = wanted == null ? "" : wanted.replaceAll("\\s+", " ").strip();
        if (title.length() > TITLE_LIMIT) {
            title = title.substring(0, TITLE_LIMIT).strip();
        }
        List<String> taken = titles();
        if (title.isEmpty()) {
            int number = drafts.size() + 1;
            while (taken.contains(DRAFT_TITLE + " " + number)) {
                number++;
            }
            return DRAFT_TITLE + " " + number;
        }
        String candidate = title;
        for (int copy = 2; taken.contains(candidate); copy++) {
            candidate = title + " (" + copy + ")";
        }
        return candidate;
    }

    private static SqlDraft snapshot(Draft draft) {
        return new SqlDraft(draft.title, draft.editor.text(), draft.database == null ? "" : draft.database.name(),
                draft.catalog, draft.schema);
    }

    // ---- Ausführen --------------------------------------------------------------------------------------------------

    /**
     * Führt den gezeigten Entwurf aus. Aufgerufen nur vom Knopf „Ausführen“ und von Strg+Eingabe; die Sitzung prüft
     * selbst noch einmal, dass gerade eine Eingabe des Nutzers verarbeitet wird, und führt sonst nichts aus.
     */
    void run() {
        Draft draft = shown;
        if (draft == null) {
            report.accept(warning("Kein Entwurf offen"));
            return;
        }
        if (draft.database == null) {
            report.accept(warning(NO_DATABASE));
            return;
        }
        String sql = draft.editor.text();
        if (sql.isBlank()) {
            report.accept(warning(EMPTY_DRAFT));
            return;
        }
        Draft before = ran;
        ran = draft;
        try {
            session.run(SqlRun.in(draft.database, draft.catalog, draft.schema, sql, limit()));
        } catch (IllegalStateException | IllegalArgumentException refused) {
            // Auch NotUserTriggeredException: Ohne Eingabe des Nutzers hat die Sitzung nichts ausgeführt.
            ran = before;
            report.accept(warning(refused.getMessage()));
        }
    }

    int limit() {
        return rowLimit.getSelectedItem() instanceof Integer chosen ? chosen : DEFAULT_ROW_LIMIT;
    }

    // ---- Datenbank, Katalog, Schema ---------------------------------------------------------------------------------

    private void databaseChosen() {
        if (shown == null) {
            return;
        }
        shown.database = database.getSelectedItem() instanceof SqlDatabase picked ? picked : null;
        shown.catalog = DEFAULT;
        shown.schema = DEFAULT;
        if (shown.database != null) {
            AppState.shared().put(DATABASE_KEY, shown.database.name());
        }
        needCatalogs(shown);
        needSchemas(shown);
    }

    private void catalogChosen() {
        if (shown == null) {
            return;
        }
        shown.catalog = chosen(catalog);
        shown.schema = DEFAULT;
        needSchemas(shown);
    }

    /** Stellt die Auswahlfelder auf die Wahl des Entwurfs; Listen, die noch fehlen, werden gelesen. */
    private void applyContext(Draft draft) {
        adjusting = true;
        try {
            database.setSelectedItem(draft.database);
        } finally {
            adjusting = false;
        }
        needCatalogs(draft);
        needSchemas(draft);
    }

    private void needCatalogs(Draft draft) {
        SqlDatabase chosen = draft.database;
        boolean any = chosen != null && chosen.hasCatalogs();
        if (catalog.isVisible() != any) {
            catalog.setVisible(any);
            revalidate();
        }
        if (!any) {
            offer(catalog, List.of(), DEFAULT);
            return;
        }
        List<String> known = catalogsOf.get(chosen.id());
        if (known != null) {
            keepCatalog(draft, offer(catalog, known, draft.catalog));
            return;
        }
        offer(catalog, own(draft.catalog), draft.catalog);
        SqlCatalog source = session.catalog().orElse(null);
        if (source == null) {
            return;
        }
        Background.run(() -> source.catalogs(chosen.id(), false), names -> {
            catalogsOf.put(chosen.id(), names);
            if (shown == draft && draft.database == chosen && !keepCatalog(draft, offer(catalog, names,
                    draft.catalog))) {
                needSchemas(draft);
            }
        }, error -> report.accept(new StatusNote("Kataloge von " + chosen.name() + ": "
                + SqlLabSessions.describe(error), StatusNote.Tone.ERROR, null, null)));
    }

    /**
     * Übernimmt, was die gelesene Liste der Kataloge für den Entwurf zeigt. Gibt es seinen Katalog dort nicht, gilt
     * die Vorgabe der Datenbank, und sein Schema gilt nicht mehr.
     *
     * @return ob der Katalog des Entwurfs geblieben ist
     */
    private static boolean keepCatalog(Draft draft, String offered) {
        if (offered.equals(draft.catalog)) {
            return true;
        }
        draft.catalog = offered;
        draft.schema = DEFAULT;
        return false;
    }

    private void needSchemas(Draft draft) {
        SqlDatabase chosen = draft.database;
        if (chosen == null) {
            offer(schema, List.of(), DEFAULT);
            return;
        }
        String inCatalog = draft.catalog;
        String key = chosen.id() + String.valueOf(KEY_SEPARATOR) + inCatalog;
        List<String> known = schemasOf.get(key);
        if (known != null) {
            draft.schema = offer(schema, known, draft.schema);
            return;
        }
        offer(schema, own(draft.schema), draft.schema);
        SqlCatalog source = session.catalog().orElse(null);
        if (source == null) {
            return;
        }
        Background.run(() -> source.schemas(chosen.id(), inCatalog.isEmpty() ? null : inCatalog, false), names -> {
            schemasOf.put(key, names);
            if (shown == draft && draft.database == chosen && draft.catalog.equals(inCatalog)) {
                draft.schema = offer(schema, names, draft.schema);
            }
        }, error -> report.accept(new StatusNote("Schemata von " + chosen.name() + ": "
                + SqlLabSessions.describe(error), StatusNote.Tone.ERROR, null, null)));
    }

    /**
     * Füllt eine der Listen Katalog oder Schema: zuerst die Vorgabe der Datenbank, dann die Namen.
     *
     * @return was die Liste danach zeigt: {@code chosen}, wenn es unter den Namen ist, sonst die Vorgabe
     */
    private String offer(JComboBox<String> combo, List<String> names, String chosen) {
        String picked = names.contains(chosen) ? chosen : DEFAULT;
        adjusting = true;
        try {
            combo.removeAllItems();
            combo.addItem(DEFAULT);
            names.forEach(combo::addItem);
            combo.setSelectedItem(picked);
        } finally {
            adjusting = false;
        }
        return picked;
    }

    /**
     * Was eine Liste zeigt, solange ihre Namen noch nicht gelesen sind: die Wahl des Entwurfs. So zeigt die Liste
     * immer, womit die Abfrage läuft, auch wenn das Lesen dauert oder scheitert.
     */
    private static List<String> own(String chosen) {
        return chosen.isEmpty() ? List.of() : List.of(chosen);
    }

    private static String chosen(JComboBox<String> combo) {
        return combo.getSelectedItem() instanceof String picked ? picked : DEFAULT;
    }

    /** Das Plus der Reiterzeile (neuer Entwurf), etwa für Tests. */
    javax.swing.AbstractButton newDraftButton() {
        return tabs.plusButton();
    }

    /**
     * Kopfzeile des Editors: links die Reiter, rechts die Wahl, wo die Abfrage läuft. Die Wahl bekommt ihre
     * Wunschbreite, solange den Reitern {@link #TABS_WIDTH} bleibt; wird es enger, gibt die Wahl nach, nie die Reiter
     * (mehr Reiter als Platz rollen in ihrer Zeile).
     */
    private record HeadLayout(JComponent tabs, JComponent choice) implements LayoutManager {

        @Override
        public void addLayoutComponent(String name, Component component) {
        }

        @Override
        public void removeLayoutComponent(Component component) {
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            return new Dimension(tabs.getPreferredSize().width + choice.getPreferredSize().width,
                    DeckBars.HEAD_HEIGHT);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return new Dimension(0, DeckBars.HEAD_HEIGHT);
        }

        @Override
        public void layoutContainer(Container parent) {
            int width = parent.getWidth();
            int east = Math.max(0, Math.min(choice.getPreferredSize().width, width - TABS_WIDTH));
            tabs.setBounds(0, 0, width - east, parent.getHeight());
            choice.setBounds(width - east, 0, east, parent.getHeight());
        }
    }

    /**
     * Die Auswahllisten nebeneinander in ihrer Wunschbreite; reicht der Platz nicht, teilen sie ihn im Verhältnis
     * ihrer Wunschbreiten. Der Text einer schmaleren Liste endet mit „…“, ihr Tooltip nennt ihn ganz.
     */
    private static final class ChoiceLayout implements LayoutManager {

        @Override
        public void addLayoutComponent(String name, Component component) {
        }

        @Override
        public void removeLayoutComponent(Component component) {
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            int width = 0;
            int height = 0;
            int shown = 0;
            for (Component each : parent.getComponents()) {
                if (each.isVisible()) {
                    Dimension wanted = each.getPreferredSize();
                    width += wanted.width;
                    height = Math.max(height, wanted.height);
                    shown++;
                }
            }
            return new Dimension(width + CHOICE_GAP * Math.max(0, shown - 1), height);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return new Dimension(0, preferredLayoutSize(parent).height);
        }

        @Override
        public void layoutContainer(Container parent) {
            int wanted = 0;
            int shown = 0;
            for (Component each : parent.getComponents()) {
                if (each.isVisible()) {
                    wanted += each.getPreferredSize().width;
                    shown++;
                }
            }
            int room = Math.max(0, parent.getWidth() - CHOICE_GAP * Math.max(0, shown - 1));
            int x = 0;
            for (Component each : parent.getComponents()) {
                if (!each.isVisible()) {
                    continue;
                }
                Dimension own = each.getPreferredSize();
                int width = wanted <= room ? own.width : (int) ((long) own.width * room / wanted);
                int height = Math.min(own.height, parent.getHeight());
                each.setBounds(x, (parent.getHeight() - height) / 2, width, height);
                x += width + CHOICE_GAP;
            }
        }
    }

    private static void size(JComboBox<?> combo, int width) {
        Dimension wanted = combo.getPreferredSize();
        combo.setPreferredSize(new Dimension(width, wanted.height));
    }

    private static StatusNote warning(String text) {
        return new StatusNote(text, StatusNote.Tone.WARNING, null, null);
    }
}
