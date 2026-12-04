package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.enterpriseai.ui.comic.control.ComposerButton;
import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Dialogs;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.PlaceholderField;
import com.aresstack.spaceharvester.app.ui.controls.BusyOverlay;
import com.aresstack.spaceharvester.app.ui.controls.InputFrame;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.app.ui.deck.editor.EditorIcons;
import com.aresstack.spaceharvester.deck.editor.EditorSession;
import com.aresstack.spaceharvester.deck.editor.EditorSessions;
import com.aresstack.spaceharvester.deck.ndv.NdvBookmark;
import com.aresstack.spaceharvester.deck.ndv.NdvDocumentStore;
import com.aresstack.spaceharvester.deck.ndv.NdvHistory;
import com.aresstack.spaceharvester.deck.ndv.NdvNameFilter;
import com.aresstack.spaceharvester.deck.ndv.NdvObject;
import com.aresstack.spaceharvester.deck.ndv.NdvSession;
import com.aresstack.spaceharvester.deck.ndv.NdvSessions;
import com.aresstack.spaceharvester.deck.ndv.NdvState;
import com.aresstack.spaceharvester.deck.ndv.NdvTypeGroups;
import com.aresstack.spaceharvester.deck.ndv.analysis.NdvAccessRules;
import com.aresstack.spaceharvester.deck.ndv.analysis.NdvAnalysis;
import com.aresstack.spaceharvester.deck.ndv.analysis.NdvSourceCache;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;

/**
 * Eine NDV-Sitzung im Command Deck, mit allen Funktionen des NDV-Reiters aus MainframeMate ({@code NdvConnectionTab}):
 * links die Navigation als derselbe Baum wie die Wissensquellen ({@link NdvLibraryTree}, Angelo 30.11.2026):
 * Bibliotheken als Ordner, ihre Objekte direkt darunter als Liste oder nach Art gruppiert (Natural Navigator); die
 * Mitte gehört dem Lesen: Pfadleiste mit Zurück/Vorwärts und
 * Lesezeichen, darunter der Quelltext im gemeinsamen Editor mit den Angaben des Servers.
 * Rechts neben der Adresszeile Namensfilter, Arten und Namens-Ausdruck; im Fuß der linken Leiste ({@link #tools()}) Ansicht,
 * Details und Neu laden; unten
 * ({@link #foot()}) Zustand und Aktionen der Sitzung.
 *
 * <p>Auflisten und Öffnen schreiben nichts auf den Server. Der Quelltext erscheint unten im gemeinsamen Editor des
 * Command Deck ({@link NdvDocumentStore}); auf den Server geschrieben wird nur mit „Speichern“ (Strg+S), und nur, wenn
 * ihn seit dem Laden niemand geändert hat – wie {@code writeIfUnchanged} in MainframeMate. Alle Gespräche mit dem
 * Server laufen im Hintergrund; die Sitzung reiht sie.
 */
final class NdvBrowser extends JPanel {

    static final String LIBRARY_KEY = "deck.ndv.library";
    private static final String HINT = "hint";

    private final NdvSession session;
    private final NdvSessions sessions;
    private final Executor background;
    private final NdvNavigatorState state = new NdvNavigatorState();
    private final List<String> allLibraries = new ArrayList<>();
    /** Die Bibliotheken, die der Filter durchlässt, in der Reihenfolge des Servers. */
    private final List<String> libraries = new ArrayList<>();
    /**
     * Seitenleiste links (Angelo 24.11.): oben die eine Suche, darunter ein Reiter, unten in der Fußleiste die Reiter.
     * Nichts mehr neben dem Quelltext; Ressourcen, Aufrufe/Daten und Gliederung stehen hier. Den Reiter Callees/Caller
     * des Editors gibt es hier nicht: Er zeigte dasselbe wie „Aufrufe/Daten“ (Angelo 28.11.2026), dessen Symbol er erbt.
     */
    static final String SIDE_LIBRARIES = "Bibliotheken";
    static final String SIDE_RESOURCES = EditorSideBar.RESOURCES;
    static final String SIDE_RELATIONS = "Aufrufe/Daten";
    static final String SIDE_OUTLINE = EditorSideBar.OUTLINE;
    /** Nur in der Diagramm-Ansicht („Visuell“): deren Werkzeuge; danach zurück zum vorigen Reiter. */
    static final String SIDE_DIAGRAM = EditorSideBar.DIAGRAM;
    /** Die Seitenleiste des Code-Viewers (gemeinsam mit FTP); erster Reiter: Bibliotheken. */
    private EditorSideBar sideBar;
    /** Die Objekte der geöffneten Bibliothek, wie der Server sie liefert. */
    private final List<NdvObject> objects = new ArrayList<>();
    /**
     * Die Navigation links (Angelo 30.11.2026): ein Baum wie die Wissensquellen, Bibliotheken als Ordner, ihre Objekte
     * direkt darunter – keine zweite Liste.
     */
    private final NdvLibraryTree tree;
    /**
     * Der eine Filter über dem Baum (Angelo 30.11.2026): passt der Text auf eine Bibliothek, bleibt sie mit ihrem
     * ganzen Inhalt stehen; sonst zeigt die geöffnete Bibliothek nur die passenden Objekte.
     */
    private final PlaceholderField objectFilter = new PlaceholderField(12, "Objekt filtern, * erlaubt");
    private final IconButton typeFilter = new IconButton(Glyph.FILTER, "Arten ein- und ausblenden");
    private final ComposerButton nameFilterButton = Comic.button(".*",
            "Namens-Ausdruck: nur passende Objekte zeigen, je Bibliothek gemerkt");
    /** Nach Art gruppieren an oder aus wie in IntelliJ (Angelo 30.11.2026): an = Zwischenknoten je Art. */
    private final IconButton groupToggle = new IconButton(EditorIcons.group(),
            "Nach Art gruppieren (Programme, Subprogramme, … als Ordner in jeder Bibliothek)");
    private final IconButton detailsToggle = new IconButton(Glyph.TABLE, "Details zeigen (Modus, DBID, FNR)");
    private final IconButton linkToggle = new IconButton(Glyph.CROSSHAIR,
            "Mit Editor verknüpfen: das geöffnete Objekt in der Liste markieren");
    private final IconButton expandAll = new IconButton(Glyph.EXPAND_ALL, "Alle Gruppen aufklappen");
    private final IconButton collapseAll = new IconButton(Glyph.COLLAPSE_ALL, "Alles zuklappen");
    /** Das eine Zurück wie im Space Harvester; gedrückt halten zeigt den Verlauf, Vor per Pfeil rechts/Maustaste. */
    private final com.aresstack.spaceharvester.app.ui.controls.BackButton backButton = new com.aresstack.spaceharvester.app.ui.controls.BackButton("Zurück (Pfeil links in der Liste)");
    private final PlaceholderField pathField = new PlaceholderField(20, "host:port/BIBLIOTHEK/OBJEKT");
    static final String SIDE_FAVORITES = "Favoriten";
    private final com.aresstack.spaceharvester.app.ui.controls.FavoritesList favorites =
            new com.aresstack.spaceharvester.app.ui.controls.FavoritesList(
                    "Noch keine Favoriten: mit dem Stern an einem Objekt merken");
    /**
     * Rechts an der Adresszeile wie in der Leseansicht der Wissensquellen (Angelo 30.11.2026): Inhalt kopieren, neu
     * laden, Lesezeichen für das geöffnete Objekt (Lesezeichen für Bibliotheken entfallen).
     */
    private final IconButton copyButton = new IconButton(EditorIcons.copy(),
            "Quelltext des geöffneten Objekts in die Zwischenablage kopieren");
    private final IconButton reloadButton = new IconButton(Glyph.REFRESH,
            "Objekt neu vom Server laden; ungespeicherte Änderungen gehen verloren");
    private final IconButton bookmarkStar = new IconButton(Glyph.STAR, "Lesezeichen für das geöffnete Objekt");
    /** Umschalter der Ansicht des gezeigten Quelltexts (Text | Podcast, Visuell), vor Kopieren. */
    private final EditorViewSlot viewSlot = new EditorViewSlot();
    private final NdvNameFilter nameFilter = new NdvNameFilter();
    private final Set<Integer> hiddenTypes = new LinkedHashSet<>();
    private final NdvHistory history = new NdvHistory();
    private final EditorSessions editors;
    private final NdvDocumentStore store;
    private final CardLayout sourceCards = new CardLayout();
    private final JPanel sourceStage = new JPanel(sourceCards);
    private final Map<EditorSession, DocumentEditor> editorOf = new LinkedHashMap<>();
    private final JPanel right;
    /** Die Navigation steht links (Angelo 29.11.2026), die Mitte gehört dem Quelltext. */
    private final JPanel navigation = new JPanel(new BorderLayout());
    /**
     * Unauffällig über dem Quelltext, was am geöffneten Objekt interessiert (Angelo 30.11.2026): Zeilen, Größe,
     * Benutzer, Datum, dazu Laden/ungespeichert. Bibliothek und Name stehen in der Adresse; alle Angaben des Servers
     * im Tooltip.
     */
    private final JLabel sourceInfo = Comic.muted(SOURCE_HINT);
    static final String SOURCE_HINT = "Objekt im Baum anklicken";
    /** Laden über dem Baum: erst die Bibliotheken, dann die Objekte einer Bibliothek (abbrechbar). */
    private final BusyOverlay busy;
    /** Ob gerade Objekte geladen werden (sonst Bibliotheken oder nichts). */
    private boolean objectsLoading;
    /**
     * Stand der Sitzung (Angelo 23.11.): steht links in der Statuszeile der App, nicht im Fuß; der Fuß trägt nur noch
     * Aktionen. {@link NdvWorkspace} zeigt den Stand der gewählten Sitzung.
     */
    private StatusNote statusNote = StatusNote.plain(" ");
    private Runnable statusChanged = () -> { };
    // Aktionen als Icon-Knöpfe mit Tooltip (Angelo 23.11.: keine Textknöpfe in den Leisten).
    private final IconButton open = new IconButton(FilesIcons.file(), "Öffnen: Quelltext des gewählten Objekts laden "
            + "(Eingabe)");
    private final IconButton save = new IconButton(FilesIcons.save(),
            "Speichern: Quelltext auf den Server schreiben (Strg+S); nur, wenn ihn seit dem Laden niemand geändert hat");
    private final IconButton reconnect = new IconButton(Glyph.SYNC, "Neu verbinden: Verbindung neu aufbauen");
    private final JPanel tools = com.aresstack.spaceharvester.app.ui.controls.SideFoot.buttons();
    private final JPanel foot = new JPanel(new BorderLayout());
    /** Die Werkzeugknöpfe je Editor ({@link DocumentEditor#detachTools}), gezeigt die des gezeigten Quelltexts. */
    private final CardLayout editorToolCards = new CardLayout();
    private final JPanel editorTools = new JPanel(editorToolCards);
    /** Zwischenspeicher, Abhängigkeiten und Sperrliste dieses Servers (wie NdvSourceCacheService in MainframeMate). */
    private NdvAnalysis analysis;
    private final NdvAccessRules rules = NdvAnalysisSettings.rules();
    private final IconButton hideBlockedToggle = new IconButton(Glyph.LOCK, "Gesperrte ausblenden (Sperrliste)");
    private final IconButton indexToggle = new IconButton(Glyph.PULSE,
            "Index-Leiste: Zwischenspeicher, Sperrliste, Suche im Quelltext");
    private final NdvIndexPanel indexPanel;
    private final NdvRelationsPanel relationsPanel;
    /** Objekt zu jedem geöffneten Dokument (Ort im Editor → Objekt). */
    private final Map<String, NdvObject> objectOf = new LinkedHashMap<>();
    /** Zeile, zu der nach dem Laden gesprungen wird (Ort im Editor → Zeile). */
    private final Map<String, Integer> pendingLine = new LinkedHashMap<>();
    private final Runnable rulesChanged = () -> SwingUtilities.invokeLater(this::rulesChanged);
    private final Runnable analysisChanged = () -> SwingUtilities.invokeLater(this::analysisChanged);
    /** Geänderte Wissensquellen oder Einstellungen: Zustand „Globale Suche“ neu zeigen. */
    private final Runnable settingsChanged = () -> SwingUtilities.invokeLater(this::updateSearchLink);
    /** Rückfrage (in Tests ersetzbar). */
    java.util.function.BiPredicate<String, String> confirm = (title, question) -> Dialogs.confirm(this, title,
            question);
    /** Frage nach der NDV-Bibliothek zu einer STEPLIB (in Tests ersetzbar); {@code null} = abgebrochen. */
    java.util.function.BiFunction<String, String, String> askLibrary = this::askLibrary;
    private boolean hideBlocked;
    private boolean indexVisible;
    private String lastPrefetch = "";
    /** Je Bibliothek die Regeln, mit denen der Graph zuletzt gebaut wurde. */
    private final Map<String, Integer> builtWith = new java.util.concurrent.ConcurrentHashMap<>();
    /** Zählt Auflistungen; eine überholte hört bei der nächsten Seite auf. */
    private final AtomicInteger listing = new AtomicInteger();
    private String library;
    private NdvObject shown;
    /** Objekt, das nach dem Laden der Bibliothek geöffnet wird (Lesezeichen, wie {@code pendingObjectName}). */
    private String pendingObject;
    /** Die Bibliothek, zu der {@link #pendingObject} gehört; eine andere Navigation verwirft es. */
    private String pendingLibrary;
    /** Das Dokument, das unten im Editor steht. */
    private EditorSession document;
    private long announcedRevision;
    private boolean everConnected;
    private boolean groupByType;
    private boolean showDetails;
    private boolean linkWithEditor;
    private String note = "";
    private Runnable libraryChanged = () -> { };
    private boolean noteIsError;
    /**
     * Die Reiter über dem Quelltext (ADR 0056 §5, wie die Dokumentreiter der E-Akte): Ein Objekt öffnet im
     * wiederverwendbaren Reiter, die Stecknadel oder „In neuem Reiter öffnen“ machen einen, der stehen bleibt. Eine
     * Bibliothek hat ihre leere Seite. Ein Reiter merkt sich nur den Pfad, nie den Quelltext.
     */
    private final DeckContentTabs sourceTabs = new DeckContentTabs(new DeckContentTabs.Owner() {
        @Override
        public void reveal(String key, String title, String view) {
            if (!choosing) {
                showTab(key);
            }
        }

        @Override
        public void empty() {
            showNoSource();
        }

        @Override
        public String view() {
            return null; // der Quelltext hat nur eine Sicht
        }
    });
    /** Ein Reiter kommt nach vorn und öffnet dafür: Das ist keine neue Wahl für die Reiter. */
    private boolean tabSwitching;
    /** Solange das gerade Geöffnete seinen Reiter sucht: Es ist schon zu sehen, der Reiter öffnet nichts nach. */
    private boolean choosing;

    NdvBrowser(NdvSession session, NdvSessions sessions, EditorSessions editors, Executor background,
               Runnable closed) {
        super(new BorderLayout());
        this.session = Objects.requireNonNull(session, "session");
        this.editors = Objects.requireNonNull(editors, "editors");
        this.store = new NdvDocumentStore(session);
        this.sessions = sessions;
        this.background = background;
        // Aufrufziel aus der Diagramm-Ansicht: unten im Editor zeigen (auch frisch geöffnete Quelltexte)
        editors.onReveal(revealed -> SwingUtilities.invokeLater(() -> {
            if (revealed.store() == store) {
                show(revealed);
            }
        }));
        setBackground(Comic.SURFACE);
        groupByType = state.groupByType();
        showDetails = state.showDetails();
        linkWithEditor = state.linkWithEditor();
        hiddenTypes.addAll(state.hiddenTypes());
        hideBlocked = state.hideBlacklisted();
        indexVisible = state.indexVisible();
        analysis = NdvAnalysisSettings.analysis(session);
        indexPanel = new NdvIndexPanel(this::openHit);
        relationsPanel = new NdvRelationsPanel(new NdvRelationsPanel.Navigator() {
            @Override
            public void site(String object, int line) {
                openByName(object, line);
            }

            @Override
            public void target(String object) {
                openByName(object, 0);
            }
        });

        // Links: ein Baum wie die Wissensquellen (Angelo 30.11.2026). Bibliotheken sind Ordner; Aufklappen oder ein
        // Klick öffnet sie, ihre Objekte hängen direkt darunter. Ein Klick auf ein Objekt öffnet den Quelltext.
        tree = new NdvLibraryTree(state.expandedTypes(), state::expandedTypes);
        tree.details(showDetails);
        // Objekte in den Chat ziehen (Angelo 03.12.2026), Quelltext wie im Editor; Bibliotheken und Gruppen nicht.
        DeckChatDrag.install(tree, this::chatItem);
        tree.onExpand(path -> {
            if (!tree.rebuilding() && NdvLibraryTree.item(path) instanceof NdvLibraryTree.Library lib
                    && !lib.name().equals(library)) {
                openLibrary(lib.name());
            }
        });
        tree.onActivate(path -> {
            switch (NdvLibraryTree.item(path)) {
                case NdvLibraryTree.Library lib -> {
                    showNoSource();
                    chooseTab(lib.name(), lib.name());
                    if (lib.name().equals(library)) {
                        tree.expandPath(path);
                    } else {
                        openLibrary(lib.name());
                    }
                }
                case NdvObject object -> open(object);
                case null, default -> {
                    showNoSource();
                    if (library != null) {
                        // Eine Gruppe liegt in der offenen Bibliothek: deren leere Seite, also auch ihr Reiter.
                        chooseTab(library, library);
                    }
                    tree.toggle(path);
                }
            }
        });
        // Der Stern am Objekt wie in den Wissensquellen (Angelo 30.11.2026); Bibliotheken bekommen keinen.
        tree.stars(new com.aresstack.spaceharvester.app.ui.controls.NavigationTree.Stars() {
            @Override
            public boolean starrable(Object node) {
                return NdvLibraryTree.itemOf(node) instanceof NdvObject;
            }

            @Override
            public boolean favorite(Object node) {
                return NdvLibraryTree.itemOf(node) instanceof NdvObject object && bookmarked(object);
            }

            @Override
            public void toggle(Object node) {
                if (NdvLibraryTree.itemOf(node) instanceof NdvObject object) {
                    toggleBookmark(NdvBookmark.of(object));
                }
            }

            @Override
            public String tip(Object node) {
                return NdvLibraryTree.itemOf(node) instanceof NdvObject object
                        ? bookmarkTip(object, bookmarked(object)) : null;
            }
        });
        tree.onPopup(event -> {
            tree.selectRowAt(event);
            contextMenu().show(tree, event.getX(), event.getY());
        });
        tree.addTreeSelectionListener(event -> {
            showState();
            updateFilterState();
        });
        tree.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent event) {
                // Wie ListKeyboardNavigation in MainframeMate: oben an der ersten Zeile weiter zur letzten, unten an
                // der letzten weiter zur ersten. Links und rechts klappen wie in jedem Baum.
                int size = tree.getRowCount();
                int[] rows = tree.getSelectionRows();
                int row = rows == null || rows.length == 0 ? -1 : rows[0];
                if (size > 0 && event.getKeyCode() == KeyEvent.VK_UP && row == 0) {
                    selectRow(size - 1);
                    event.consume();
                } else if (size > 0 && event.getKeyCode() == KeyEvent.VK_DOWN && row == size - 1) {
                    selectRow(0);
                    event.consume();
                }
            }
        });
        installFieldKeys(objectFilter);
        busy = new BusyOverlay(Comic.scroll(tree));
        busy.onCancel(() -> {
            listing.incrementAndGet();
            busy.setBusy(false);
            objectsLoading = false;
            note(objects.size() + " Objekte in " + library + " (abgebrochen, unvollständig)", false);
        });
        navigation.setOpaque(false);
        navigation.add(busy, BorderLayout.CENTER);
        JPanel left = sideBar();

        // Pfadleiste über den Objekten: Zurück, Vorwärts, Pfad mit „Öffnen“ im Feld, Lesezeichen.
        Comic.style(pathField);
        pathField.getAccessibleContext().setAccessibleName("Pfad");
        pathField.addActionListener(e -> navigateToPath());
        installFieldKeys(pathField);
        InputFrame pathFrame = new InputFrame(pathField);
        javax.swing.JButton go = pathFrame.addButton(InputFrame.flatButton("Öffnen", "Pfad öffnen (Eingabe)"));
        go.addActionListener(e -> navigateToPath());
        backButton.navigator(com.aresstack.spaceharvester.app.ui.controls.BackButton.Navigator.of(this::visits, this::jump));
        bookmarkStar.addActionListener(e -> toggleShownBookmark());
        copyButton.addActionListener(e -> copyShown());
        reloadButton.addActionListener(e -> reloadShown());
        JPanel pathBar = new JPanel(new BorderLayout(4, 0));
        pathBar.setOpaque(false);
        pathBar.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
        pathBar.add(backButton, BorderLayout.WEST);
        pathBar.add(pathFrame, BorderLayout.CENTER);
        // Filter, Arten und Namens-Ausdruck wirken auf den Baum und stehen deshalb über ihm (Angelo 30.11.2026).
        pathBar.add(Comic.row(viewSlot, copyButton, reloadButton, bookmarkStar), BorderLayout.EAST);

        // Rechts unten: Quelltext im gemeinsamen Editor; die Adresse ist sein Titel, darunter nur eine leise Zeile.
        sourceStage.setOpaque(false);
        JPanel empty = new JPanel();
        empty.setOpaque(false);
        sourceStage.add(empty, HINT);
        JPanel sourcePanel = new JPanel(new BorderLayout(0, 4));
        sourcePanel.setOpaque(false);
        sourcePanel.add(sourceInfo, BorderLayout.NORTH);
        sourcePanel.add(sourceStage, BorderLayout.CENTER);

        // Die Mitte: Adresszeile und Quelltext. Die Objekte stehen links in der Seitenleiste.
        right = new JPanel(new BorderLayout());
        right.setOpaque(false);
        right.setBorder(BorderFactory.createEmptyBorder(8, 6, 0, 12));
        // Ganz oben die Reiter (ADR 0056 §5), darunter Adresszeile und Quelltext des vorderen.
        JPanel addressed = new JPanel(new BorderLayout());
        addressed.setOpaque(false);
        addressed.add(sourceTabs.component(), BorderLayout.NORTH);
        addressed.add(pathBar, BorderLayout.CENTER);
        right.add(addressed, BorderLayout.NORTH);
        right.add(sourcePanel, BorderLayout.CENTER);
        // Unter der Arbeitsfläche rechts die Leiste mit der Lupe, auf einer Linie mit der Fußleiste der Seitenleiste.
        var split = new com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane(
                left, DeckBars.withFind(right), 280).withDividerToggle();
        add(split, BorderLayout.CENTER);
        add(indexPanel, BorderLayout.EAST);
        indexPanel.setVisible(indexVisible);

        // Kopfzeile rechts: Namensfilter (✕ im Feld), Arten, Namens-Ausdruck, Ansicht, Details, Verknüpfen, Neu laden.
        objectFilter.getDocument().addDocumentListener(changes(this::filterObjects));
        typeFilter.addActionListener(e -> typeMenu().show(typeFilter, 0, typeFilter.getHeight()));
        nameFilterButton.addActionListener(e -> nameFilterMenu().show(nameFilterButton, 0,
                nameFilterButton.getHeight()));
        nameFilter.observe(() -> {
            state.saveFilter(nameFilter, session.profile().host(), session.user(), scope());
            filterObjects();
        });
        // Angelo 29.11.2026: die Werkzeuge stehen im Fuß der linken Seitenleiste, deshalb als Symbole.
        groupToggle.marked(groupByType);
        groupToggle.addActionListener(e -> {
            groupByType = !groupByType;
            groupToggle.marked(groupByType);
            state.groupByType(groupByType);
            filterObjects();
        });
        detailsToggle.addActionListener(e -> {
            showDetails = !showDetails;
            state.showDetails(showDetails);
            applyDetails();
        });
        linkToggle.addActionListener(e -> {
            linkWithEditor = !linkWithEditor;
            state.linkWithEditor(linkWithEditor);
            linkToggle.marked(linkWithEditor);
            if (linkWithEditor && shown != null) {
                selectShown();
            }
        });
        linkToggle.marked(linkWithEditor);
        expandAll.addActionListener(e -> tree.expandGroups());
        collapseAll.addActionListener(e -> tree.collapseAll());
        hideBlockedToggle.addActionListener(e -> {
            hideBlocked = !hideBlocked;
            state.hideBlacklisted(hideBlocked);
            hideBlockedToggle.marked(hideBlocked);
            filterObjects();
        });
        hideBlockedToggle.marked(hideBlocked);
        indexToggle.addActionListener(e -> showIndex(!indexVisible));
        indexToggle.marked(indexVisible);
        indexPanel.cacheSelection.addActionListener(e -> cacheSelectedOrAll());
        indexPanel.cancel.addActionListener(e -> {
            if (library != null) {
                analysis.cache().cancel(library);
            }
        });
        indexPanel.clearCache.addActionListener(e -> clearCache());
        indexPanel.indexRule.addActionListener(e -> createSearchRule());
        indexPanel.indexNow.addActionListener(e -> indexNow());
        indexPanel.whitelist.addActionListener(e -> rules.whitelist(selectedPaths()));
        indexPanel.blacklist.addActionListener(e -> rules.blacklist(selectedPaths()));
        indexPanel.removeFilter.addActionListener(e -> rules.remove(selectedPaths()));
        indexPanel.search.getDocument().addDocumentListener(changes(this::searchSource));
        IconButton refresh = new IconButton(Glyph.REFRESH, "Bibliotheken und Objekte neu vom Server laden");
        refresh.addActionListener(e -> refresh());
        // Wie unter den Wissensquellen: „Alles zuklappen“ im Fuß, daneben „Gruppen aufklappen“ für die Ansicht nach Art.
        tools.add(collapseAll);
        tools.add(expandAll);
        tools.add(groupToggle);
        tools.add(detailsToggle);
        tools.add(linkToggle);
        tools.add(hideBlockedToggle);
        tools.add(indexToggle);
        tools.add(refresh);

        // Aktionen neben der Lupe der gemeinsamen Fußleiste (Angelo 23.11.); Trennen und Schließen macht das ✕ am Reiter, der Stand steht in der
        // Statuszeile der App. „Neu verbinden“ erscheint nur, wenn die Verbindung weg ist.
        open.addActionListener(e -> openSelected());
        save.addActionListener(e -> save());
        reconnect.addActionListener(e -> {
            beforeReconnect.run(); // vom Menschen ausgelöst: darf auch mit gesperrtem Eintrag
            sessions.reconnect(session);
        });
        // Links bündig rechts neben der Lupe (Angelo 30.11.2026): erst die Knöpfe des gezeigten Editors, dann Öffnen,
        // Speichern, Neu verbinden. Die Leiste füllt dafür die Zeile rechts der Lupe (NdvWorkspace).
        foot.setOpaque(false);
        editorTools.setOpaque(false);
        JPanel noEditor = new JPanel();
        noEditor.setOpaque(false);
        editorTools.add(noEditor, HINT);
        JPanel actions = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0));
        actions.setOpaque(false);
        actions.add(editorTools);
        actions.add(open);
        actions.add(save);
        actions.add(reconnect);
        foot.add(actions, BorderLayout.WEST);

        state.restoreFilter(nameFilter, session.profile().host(), session.user(), scope());
        applyDetails();
        updateFilterButtons();
        updatePath();
        session.observe(changed -> SwingUtilities.invokeLater(this::stateChanged));
        // Beobachtet werden Sperrliste und Analyse nur, solange der Bereich sichtbar ist (wie removeChangeListener).
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.DISPLAYABILITY_CHANGED) != 0) {
                if (isDisplayable()) {
                    watch();
                } else {
                    unwatch();
                }
            }
        });
        watch();
        stateChanged();
        updateIndex();
        // Wie flashActiveFilterButtons in MainframeMate: aktive Arten- und Sperrfilter blinken beim Öffnen kurz auf.
        if (!hiddenTypes.isEmpty()) {
            flash(typeFilter);
        }
        if (hideBlocked) {
            flash(hideBlockedToggle);
        }
    }

    JComponent tools() {
        return tools;
    }

    /** Läuft, bevor der Mensch „Neu verbinden“ drückt (der Bereich gibt den Sperrschutz dafür einmal frei). */
    private Runnable beforeReconnect = () -> { };

    void beforeReconnect(Runnable action) {
        beforeReconnect = action == null ? () -> { } : action;
    }

    JComponent foot() {
        return foot;
    }

    NdvSession session() {
        return session;
    }

    /** Die Ablage dieser Sitzung im gemeinsamen Editor. */
    /** Herkunft der aus diesem Baum gezogenen Anhänge. */
    static final String CHAT_ORIGIN = "NDV";

    /** Ein Objekt als virtueller Dateianhang des Chats (Angelo 03.12.2026), gelesen über die Ablage des Editors. */
    com.aresstack.spaceharvester.app.chat.VirtualAttachments.Item chatItem(javax.swing.tree.TreePath path) {
        if (!(NdvLibraryTree.item(path) instanceof NdvObject object)) {
            return null;
        }
        String location = store.register(object);
        return new com.aresstack.spaceharvester.app.chat.VirtualAttachments.Item(NdvDocumentStore.name(object),
                CHAT_ORIGIN, location, () -> store.load(location).text(), store);
    }

    NdvDocumentStore store() {
        return store;
    }

    /** Für den Reiter: {@code NDV: user@host:port – BIBLIOTHEK} wie der Tooltip in MainframeMate. */
    String tooltip() {
        return "NDV: " + (session.user().isEmpty() ? "" : session.user() + "@") + session.profile().label()
                + (library != null ? " – " + library : "");
    }

    private void stateChanged() {
        if (session.state() == NdvState.CONNECTED && !everConnected) {
            everConnected = true;
            unwatch();
            analysis = NdvAnalysisSettings.analysis(session);
            watch();
            // Erst jetzt ist der Benutzer bekannt: den gemerkten Filter dieses Benutzers holen (nicht den anonymen).
            state.restoreFilter(nameFilter, session.profile().host(), session.user(), scope());
            updateFilterButtons();
            loadLibraries();
        }
        showState();
    }

    // ---- Navigation ------------------------------------------------------------------------------------------------

    /** Bibliotheken neu und, wenn eine gewählt ist, ihre Objekte. */
    void refresh() {
        pendingObject = null;
        pendingLibrary = null;
        String current = library;
        library = null;
        loadLibraries();
        if (current != null) {
            openLibraryInternal(current);
        }
    }

    void loadLibraries() {
        busy.setBusy(true);
        busy.setText("Lade Bibliotheken …");
        note("Lade Bibliotheken …", false);
        work(() -> session.libraries("*"), list -> {
            busy.setBusy(objectsLoading);
            allLibraries.clear();
            allLibraries.addAll(list);
            filterLibraries();
            note(list.isEmpty() ? "Keine Bibliotheken gefunden" : list.size() + " Bibliotheken", list.isEmpty());
            if (library == null && history.canBack() == false && tree.selectedLibraries().isEmpty()) {
                // Erst die Standard-Bibliothek des Formulars, sonst die zuletzt geöffnete.
                String preferred = session.profile().defaultLibrary();
                String wanted = !preferred.isEmpty() ? preferred : AppState.shared().get(LIBRARY_KEY);
                if (wanted != null && allLibraries.contains(wanted)) {
                    // Die Bibliotheksliste zuerst in den Verlauf, damit „Zurück“ dorthin und „Vor“ wieder zurück führt.
                    history.add("");
                    openLibrary(wanted);
                } else if (wanted != null && wanted.equals(preferred) && !preferred.isEmpty()) {
                    history.add("");
                    openLibrary(preferred);
                } else {
                    history.add("");
                    updatePath();
                }
            }
        }, error -> {
            busy.setBusy(objectsLoading);
            note("Bibliotheken nicht lesbar: " + ConnectForm.describe(error), true);
        });
    }

    /** Öffnet eine Bibliothek und merkt sie im Verlauf. */
    void openLibrary(String name) {
        openLibraryInternal(name);
        history.add(library);
        updatePath();
    }

    /** Öffnet eine Bibliothek und danach ein Objekt darin (Lesezeichen, {@code navigateToLibraryAndOpen}). */
    void openLibraryAndObject(String name, String objectName) {
        pendingObject = objectName;
        pendingLibrary = name == null ? null : name.toUpperCase(Locale.ROOT);
        openLibrary(name);
    }

    /** Listet die Objekte einer Bibliothek; jede Seite erscheint sofort, Abbrechen lässt sie stehen. */
    private void openLibraryInternal(String name) {
        library = name.toUpperCase(Locale.ROOT);
        if (pendingLibrary != null && !pendingLibrary.equals(library)) {
            // Eine andere Bibliothek gewählt, bevor das Lesezeichen geladen war: das Lesezeichen gilt nicht mehr.
            pendingObject = null;
            pendingLibrary = null;
        }
        AppState.shared().put(LIBRARY_KEY, library);
        tree.selectLibrary(library);
        state.restoreFilter(nameFilter, session.profile().host(), session.user(), scope());
        updateFilterButtons();
        int generation = listing.incrementAndGet();
        objects.clear();
        filterObjects();
        String current = library;
        busy.setText("Lade Objekte aus " + current + " …");
        busy.setBusy(true);
        objectsLoading = true;
        note("Lade Objekte aus " + current + " …", false);
        updatePath();
        work(() -> session.objects(current, "*", (page, total) -> {
            if (listing.get() != generation) {
                return false;
            }
            List<NdvObject> copy = List.copyOf(page);
            SwingUtilities.invokeLater(() -> {
                if (listing.get() == generation) {
                    if (total == copy.size()) {
                        // Erste Seite, auch nach einem Wiederholen ab vorn.
                        objects.clear();
                    }
                    objects.addAll(copy);
                    filterObjects();
                    busy.setText(objects.size() + " Objekte aus " + current + " …");
                    note(objects.size() + " Objekte in " + current + " (laden …)", false);
                }
            });
            return true;
        }), count -> {
            if (listing.get() != generation) {
                return;
            }
            busy.setBusy(false);
            objectsLoading = false;
            note(objects.isEmpty() ? "Keine Objekte in " + current
                    : objects.size() + " Objekte in " + current, false);
            openPending();
            // Wie in MainframeMate: nach dem Auflisten Abhängigkeiten aufbauen und Quelltexte vorab laden.
            NdvAnalysisSettings.searchLink().visited(session.profile(), session.account(),
                    navigationPaths(current, objects));
            startAnalysis(current, List.copyOf(objects), false);
        }, error -> {
            if (listing.get() != generation) {
                return;
            }
            busy.setBusy(false);
            objectsLoading = false;
            note((!objects.isEmpty() ? objects.size() + " Objekte (unvollständig) – " : "")
                    + "Objekte nicht lesbar: " + ConnectForm.describe(error), true);
        });
    }

    /** Zeigt wieder die Bibliotheksliste (Eintrag „host:port“ im Verlauf). */
    private void showLibraries() {
        listing.incrementAndGet();
        pendingObject = null;
        pendingLibrary = null;
        library = null;
        tree.clearSelection();
        objects.clear();
        busy.setBusy(false);
        objectsLoading = false;
        state.restoreFilter(nameFilter, session.profile().host(), session.user(), scope());
        updateFilterButtons();
        filterObjects();
        note(allLibraries.size() + " Bibliotheken", false);
        updatePath();
        tree.requestFocusInWindow();
    }

    /**
     * Pfadleiste wie {@code navigateToPath}: leer oder {@code host:port} = Bibliotheken, {@code BIBLIOTHEK} = die
     * Bibliothek, {@code BIBLIOTHEK/OBJEKT} (Endung darf fehlen) öffnet das Objekt darin (Angelo 30.11.2026).
     */
    void navigateToPath() {
        String text = pathField.getText().trim();
        String label = session.profile().label();
        String rest = text.equals(label) ? "" : text.startsWith(label + "/") ? text.substring(label.length() + 1) : text;
        NdvBookmark target = NdvBookmark.parse(rest).orElse(null);
        if (target == null) {
            showLibraries();
            history.add("");
        } else if (target.object().isEmpty()) {
            openLibrary(target.library());
        } else if (target.library().equals(library) && !objectsLoading) {
            pendingObject = target.object();
            pendingLibrary = library;
            openPending();
        } else {
            openLibraryAndObject(target.library(), target.object());
        }
        updatePath();
    }

    void navigateBack() {
        if (sourceTabs.back()) {
            return; // ein gerade per „In neuem Reiter öffnen“ geöffneter Reiter schließt (Angelo 02.12.2026)
        }
        history.back().ifPresentOrElse(this::go, () -> {
            if (library != null) {
                showLibraries();
                history.add("");
            }
        });
        updatePath();
    }

    void navigateForward() {
        history.forward().ifPresent(this::go);
        updatePath();
    }

    /** Springt {@code steps} Einträge weit (Verlauf des Zurück-Knopfs); ein Schritt wie die Maustasten. */
    void jump(int steps) {
        if (steps == -1) {
            navigateBack();
        } else if (steps == 1) {
            navigateForward();
        } else {
            history.go(steps).ifPresent(this::go);
            updatePath();
        }
    }

    /** Der Verlauf mit Namen; ohne Einträge zurück, aber in einer Bibliothek, führt Zurück zur Bibliotheksliste. */
    private com.aresstack.spaceharvester.app.ui.controls.BackButton.History visits() {
        java.util.List<String> back = history.backEntries().stream().map(NdvBrowser::visitName).toList();
        if (back.isEmpty() && library != null) {
            back = java.util.List.of(visitName(""));
        }
        return new com.aresstack.spaceharvester.app.ui.controls.BackButton.History(history.forwardEntries().stream().map(NdvBrowser::visitName).toList(), back);
    }

    private static String visitName(String entry) {
        return entry.isEmpty() ? "Bibliotheken" : entry;
    }

    private void go(String entry) {
        if (entry.isEmpty()) {
            showLibraries();
        } else {
            openLibraryInternal(entry);
        }
    }

    /** Meldet einen Wechsel der Bibliothek (Tooltip der Sitzung). */
    void onLibraryChanged(Runnable listener) {
        libraryChanged = Objects.requireNonNull(listener, "listener");
    }

    private void updatePath() {
        libraryChanged.run();
        updateIndex();
        backButton.refresh();
        updateAddress();
    }

    /** Das geöffnete Objekt, wenn es in der offenen Bibliothek liegt: dann steht es in der Adresse. */
    private NdvObject addressed() {
        return shown != null && library != null && shown.library().equals(library) ? shown : null;
    }

    /**
     * Adresse, Stern und Favoriten: Die Adresse zeigt {@code host:port/BIBLIOTHEK/OBJEKT.ENDUNG}, solange ein Objekt der
     * offenen Bibliothek geöffnet ist, sonst die Bibliothek; der Stern gilt dem Objekt.
     */
    private void updateAddress() {
        bookmarks = Set.copyOf(state.bookmarks(session.profile().host()));
        NdvObject object = addressed();
        pathField.setText(session.profile().label() + (library != null ? "/" + library : "")
                + (object != null ? "/" + NdvBookmark.of(object).object() : ""));
        favorites.show(state.bookmarks(session.profile().host()).stream()
                .map(bookmark -> new com.aresstack.spaceharvester.app.ui.controls.FavoritesList.Entry(
                        bookmark.label(), bookmark.label(), () -> openBookmark(bookmark)))
                .toList());
        boolean marked = object != null && bookmarked(object);
        bookmarkStar.setIcon(marked ? Glyph.STAR_FILLED : Glyph.STAR);
        bookmarkStar.setEnabled(object != null);
        bookmarkStar.setToolTipText(object == null ? "Lesezeichen: erst ein Objekt öffnen"
                : bookmarkTip(object, marked));
        copyButton.setEnabled(object != null);
        reloadButton.setEnabled(object != null);
        tree.repaint();
    }

    /** Die Lesezeichen dieses Servers, nachgeführt bei jeder Änderung; der Baum fragt sie je gezeichneter Zeile. */
    private Set<NdvBookmark> bookmarks = Set.of();

    private boolean bookmarked(NdvObject object) {
        return bookmarks.contains(NdvBookmark.of(object));
    }

    private static String bookmarkTip(NdvObject object, boolean marked) {
        return "Lesezeichen für " + NdvBookmark.of(object).label() + (marked ? " entfernen" : " setzen");
    }

    /** Nach dem Laden das vorgemerkte Objekt öffnen (wie {@code autoOpenPendingObject}). */
    private void openPending() {
        String wanted = pendingObject;
        String wantedLibrary = pendingLibrary;
        pendingObject = null;
        pendingLibrary = null;
        if (wanted == null || wanted.isEmpty() || wantedLibrary != null && !wantedLibrary.equals(library)) {
            return;
        }
        NdvBookmark probe = new NdvBookmark(library, wanted);
        List<NdvObject> matches = objects.stream()
                .filter(object -> object.displayName().equalsIgnoreCase(probe.objectName())).toList();
        int line = pendingLineByName;
        pendingLineByName = 0;
        if (matches.size() > 1) {
            note("Mehrdeutiges Lesezeichen: " + wanted + " – bitte Objekt in der Liste auswählen", true);
            return;
        }
        if (matches.size() == 1) {
            openAt(matches.getFirst(), line);
            return;
        }
        note("Lesezeichen nicht gefunden: " + library + "/" + wanted, true);
    }

    // ---- Lesezeichen -----------------------------------------------------------------------------------------------

    private void toggleShownBookmark() {
        NdvObject object = addressed();
        if (object != null) {
            toggleBookmark(NdvBookmark.of(object));
        }
    }

    /** Kopiert den Quelltext des geöffneten Objekts, wie er im Editor steht. */
    private void copyShown() {
        DocumentEditor editor = document == null ? null : editorOf.get(document);
        if (editor != null) {
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new java.awt.datatransfer.StringSelection(editor.text()), null);
            note("Kopiert: " + document.location(), false);
        }
    }

    /** Liest das geöffnete Objekt neu vom Server; ungespeicherte Änderungen erst nach Rückfrage verwerfen. */
    private void reloadShown() {
        if (document == null) {
            return;
        }
        if (document.dirty() && !Dialogs.confirm(this, "Neu laden",
                "„" + document.name() + "“ hat ungespeicherte Änderungen. Wirklich neu laden und verwerfen?")) {
            return;
        }
        document.load();
    }

    private void toggleBookmark(NdvBookmark bookmark) {
        List<NdvBookmark> all = new ArrayList<>(state.bookmarks(session.profile().host()));
        if (!all.remove(bookmark)) {
            all.add(bookmark);
        }
        state.bookmarks(session.profile().host(), all);
        updatePath();
    }

    void openBookmark(NdvBookmark bookmark) {
        if (bookmark.object().isEmpty()) {
            pendingObject = null;
            openLibrary(bookmark.library());
        } else {
            openLibraryAndObject(bookmark.library(), bookmark.object());
        }
    }

    // ---- Öffnen und Editor -----------------------------------------------------------------------------------------

    /**
     * Öffnet den Quelltext des gewählten Objekts unten im gemeinsamen Editor; schreibt nichts. Ist er schon offen und
     * unverändert, wird er neu vom Server gelesen; ungespeicherte Änderungen bleiben stehen.
     */
    void openSelected() {
        NdvObject object = leadObject();
        if (object != null) {
            open(object);
        }
    }

    private void open(NdvObject object) {
        if (!object.source()) {
            note("„" + object.displayName() + "“ hat keinen Quelltext (Art: " + object.type().name() + ")", true);
            return;
        }
        String location = store.register(object);
        objectOf.put(location, object);
        boolean known = editors.find(store, location).isPresent();
        EditorSession opened = editors.open(store, location, NdvDocumentStore.name(object));
        shown = object;
        show(opened);
        if (!tabSwitching) {
            chooseTab(location, object.displayName());
        }
        if (known && !opened.dirty() && opened.state() != EditorSession.State.LOADING
                && opened.state() != EditorSession.State.SAVING) {
            opened.load();
        }
        if (linkWithEditor) {
            selectShown();
        }
    }

    /** Die Seitenleiste: Suche oben (je Reiter ein Feld, sichtbar immer eins), Reiter, Fußleiste mit den Reitern. */
    private JPanel sideBar() {
        // Wer zuletzt Callees/Caller offen hatte, landet beim Reiter, der es jetzt zeigt.
        String remembered = EditorSideBar.CALLS.equals(state.sideTab()) ? SIDE_RELATIONS : state.sideTab();
        sideBar = new EditorSideBar(
                new EditorSideBar.Home(SIDE_LIBRARIES, FilesIcons.folder(), "Bibliotheken",
                        new com.aresstack.spaceharvester.app.ui.controls.SideHead(SIDE_LIBRARIES, objectFilter)
                                .actions(typeFilter, nameFilterButton),
                        navigation, tools),
                false,
                List.of(new EditorSideBar.Extra(SIDE_RELATIONS, EditorIcons.relations(), "Aufrufe/Aufrufer/Daten aus "
                        + "dem Index der Bibliothek (Tiefe bis " + NdvAnalysis.HIERARCHY_DEPTH + ")",
                        "Aufrufe/Daten filtern", relationsPanel, relationsPanel::query)),
                // Angelo 28.11.2026: überall eine Favoriten-Perle; hier sind es die Lesezeichen des Sterns.
                List.of(new EditorSideBar.Extra(SIDE_FAVORITES, Glyph.STAR,
                        "Favoriten: gemerkte Bibliotheken und Objekte (Stern an der Adresszeile)",
                        "Favoriten filtern", favorites, favorites::filter)),
                remembered, state::sideTab);
        sideBar.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 6));
        return sideBar;
    }

    /** Die Navigation der Seitenleiste (für Tests). */
    JPanel navigation() {
        return navigation;
    }

    /** Zeigt einen Reiter der Seitenleiste samt seiner Suche. */
    void selectSide(String name) {
        sideBar.select(name);
    }

    String sideTab() {
        return sideBar.tab();
    }

    /** Die Favoriten der Seitenleiste (für Tests). */
    com.aresstack.spaceharvester.app.ui.controls.FavoritesList favorites() {
        return favorites;
    }

    PlaceholderField sideFilter(String name) {
        return name.equals(SIDE_LIBRARIES) ? objectFilter : sideBar.filter(name);
    }

    /** Schreibt den Quelltext im Editor auf den Server (Konfliktprüfung macht die Ablage). */
    void save() {
        if (document != null && document.dirty()) {
            document.save();
        }
    }

    /**
     * Jeder Knoten hat seine eigene Seite (Angelo 04.12.2026): Bibliotheken und Gruppen haben (noch) keinen Quelltext,
     * also die leere Seite statt des zuvor geöffneten Objekts. Das Objekt bleibt im gemeinsamen Editor offen (auch mit
     * ungespeicherten Änderungen); ein Klick darauf im Baum zeigt es wieder.
     */
    private void showNoSource() {
        if (document == null) {
            return;
        }
        document = null;
        shown = null;
        announcedRevision = -1;
        sourceCards.show(sourceStage, HINT);
        editorToolCards.show(editorTools, HINT);
        viewSlot.show(null);
        sideBar.clear();
        sourceInfo.setText(SOURCE_HINT);
        sourceInfo.setToolTipText(null);
        showRelations();
        updateAddress();
        showState();
    }

    private void show(EditorSession opened) {
        DocumentEditor editor = editorOf.get(opened);
        if (editor == null) {
            editor = new DocumentEditor(opened);
            sideBar.attach(editor);
            editorOf.put(opened, editor);
            sourceStage.add(editor, opened.location());
            editorTools.add(editor.detachTools(), opened.location());
            opened.observe(changed -> SwingUtilities.invokeLater(() -> documentChanged(changed)));
        }
        document = opened;
        // Neu gezeigt: der geladene Stand wird gemeldet, auch wenn das Laden schon fertig war.
        announcedRevision = -1;
        sourceCards.show(sourceStage, opened.location());
        editorToolCards.show(editorTools, opened.location());
        viewSlot.show(editor);
        sideBar.show(editor);
        if (opened.state() == EditorSession.State.LOADING) {
            note("Lade Quelltext: " + opened.location() + " …", false);
        }
        updateAddress();
        documentChanged(opened);
    }

    /** Die leise Zeile über dem Quelltext: Größe, Benutzer, Datum (Angelo 30.11.2026: „einigermaßen interessant“). */
    static List<String> info(NdvObject object) {
        List<String> parts = new ArrayList<>();
        if (object.sourceSize() > 0) {
            parts.add(object.sourceSize() + " Bytes");
        }
        if (!object.user().isEmpty()) {
            parts.add(object.user());
        }
        if (!object.changed().isEmpty()) {
            parts.add(object.changed());
        }
        return parts;
    }

    /**
     * Alle Angaben des Servers für den Tooltip der leisen Zeile, wie der Kopf in MainframeMate ({@code createNdvMetadataBanner}):
     * Bibliothek, Art (Modus) [Kind], DBID/FNR, Benutzer, Datum, Codepage; darunter GP, Zugriff und Größe.
     */
    static String[] metadata(NdvObject object) {
        String sep = "  |  ";
        StringBuilder first = new StringBuilder("Library: ").append(object.library()).append(sep)
                .append(object.type().name());
        NdvObject.Details details = object.details();
        if (!details.mode().isEmpty()) {
            first.append(" (").append(details.mode()).append(")");
        }
        if (!details.kind().isEmpty() && !"SOURCE".equalsIgnoreCase(details.kind())) {
            first.append(" [").append(details.kind()).append("]");
        }
        int dbid = object.location().databaseId();
        int fnr = object.location().fileNumber();
        if (dbid > 0 || fnr > 0) {
            first.append(sep);
            if (dbid > 0) {
                first.append("DBID: ").append(dbid);
            }
            if (fnr > 0) {
                first.append(dbid > 0 ? "  " : "").append("FNR: ").append(fnr);
            }
        }
        if (!object.user().isEmpty()) {
            first.append(sep).append("User: ").append(object.user());
        }
        if (!object.changed().isEmpty()) {
            first.append(sep).append(object.changed());
        }
        if (!details.codePage().isEmpty()) {
            first.append(sep).append("CP: ").append(details.codePage());
        }
        List<String> second = new ArrayList<>();
        if (!details.gpUser().isEmpty()) {
            second.add("GP-User: " + details.gpUser());
        }
        if (!details.gpDate().isEmpty()) {
            second.add("GP-Datum: " + details.gpDate());
        }
        if (!details.accessDate().isEmpty()) {
            second.add("Zugriff: " + details.accessDate());
        }
        if (object.sourceSize() > 0) {
            second.add("Größe: " + object.sourceSize() + " Bytes");
        }
        return new String[] {first.toString(), String.join(sep, second)};
    }

    private void documentChanged(EditorSession changed) {
        if (changed != document) {
            return;
        }
        EditorSession.State docState = changed.state();
        List<String> parts = new ArrayList<>();
        if (docState == EditorSession.State.LOADING || docState == EditorSession.State.SAVING) {
            parts.add(docState.label() + " …");
        } else {
            changed.text().ifPresent(text -> parts.add(lines(text)));
        }
        NdvObject object = objectOf.get(changed.location());
        if (object != null) {
            parts.addAll(info(object));
        }
        if (changed.dirty() && docState != EditorSession.State.LOADING) {
            parts.add("ungespeichert");
        }
        sourceInfo.setText(String.join(" · ", parts));
        if (object != null) {
            String[] all = metadata(object);
            sourceInfo.setToolTipText(all[0] + (all[1].isEmpty() ? "" : "  |  " + all[1]));
        }
        if (changed.revision() != announcedRevision && docState == EditorSession.State.READY) {
            announcedRevision = changed.revision();
            String text = changed.text().orElse("");
            // In den Zwischenspeicher nur der Stand des Servers (geladen oder gespeichert), nie ungespeicherter Text.
            loaded(changed, changed.document().map(com.aresstack.spaceharvester.deck.editor.EditorDocument::text)
                    .orElse(""));
            note(text.isEmpty() ? "Leerer Quelltext: " + changed.location() : "Geöffnet: " + changed.location(),
                    text.isEmpty());
        } else if (docState == EditorSession.State.READY && changed.note().isPresent()) {
            String message = changed.note().get();
            note(message.equals("Gespeichert") ? "Gespeichert: " + changed.location() : message,
                    !message.equals("Gespeichert"));
            if (message.equals("Gespeichert") && objectOf.containsKey(changed.location())) {
                // Wie onSourceSaved: Zwischenspeicher und Abhängigkeiten nachführen.
                NdvObject saved = objectOf.get(changed.location());
                String text = changed.document().map(com.aresstack.spaceharvester.deck.editor.EditorDocument::text)
                        .orElse("");
                work(() -> {
                    analysis.saved(saved, text);
                    return Boolean.TRUE;
                }, ok -> showRelations(), error -> note("Abhängigkeiten nicht nachgeführt: "
                        + ConnectForm.describe(error), true));
            }
        } else if (docState == EditorSession.State.CONFLICT) {
            // Den Grund und „Überschreiben“ zeigt der Hinweis im Editor; die Statuszeile sagt nur das Ergebnis.
            note("Nicht gespeichert: " + changed.location() + " wurde auf dem Server geändert", true);
        } else if (docState == EditorSession.State.FAILED) {
            note("Quelltext nicht lesbar: " + changed.location(), true);
        }
        showState();
    }

    private static String lines(String text) {
        long count = text.isEmpty() ? 0 : text.lines().count();
        return count == 1 ? "1 Zeile" : count + " Zeilen";
    }

    /** Ungespeicherte Dokumente dieser Sitzung (Rückfrage vor dem Schließen). */
    List<EditorSession> unsaved() {
        return editors.all().stream().filter(doc -> doc.store() == store && doc.dirty()).toList();
    }

    /** Nimmt alle Dokumente dieser Sitzung aus dem gemeinsamen Editor. */
    void closeDocuments() {
        editors.all().stream().filter(doc -> doc.store() == store).forEach(editors::close);
    }

    private void selectShown() {
        if (shown == null) {
            return;
        }
        tree.select(shown);
    }

    /**
     * Ob eine Bibliothek begehbar ist: erlaubt, oder bei „Alles sperren“ nicht selbst gesperrt und mit freigegebenen
     * Objekten darin (die Objekte prüft danach jedes einzeln).
     */
    boolean libraryAccessible(String lib) {
        String path = NdvAccessRules.path(lib, "");
        return rules.isAllowed(path) || !rules.isBlacklisted(path) && rules.hasWhitelistedDescendants(path);
    }

    // ---- Analyse: Zwischenspeicher, Abhängigkeiten, Sperrliste (wie NdvSourceCacheService in MainframeMate) ------

    private void watch() {
        rules.unobserve(rulesChanged);
        analysis.unobserve(analysisChanged);
        analysis.cache().unobserve(analysisChanged);
        NdvAnalysisSettings.unobserve(settingsChanged);
        rules.observe(rulesChanged);
        analysis.observe(analysisChanged);
        analysis.cache().observe(analysisChanged);
        NdvAnalysisSettings.observe(settingsChanged);
    }

    private void unwatch() {
        NdvAnalysisSettings.unobserve(settingsChanged);
        rules.unobserve(rulesChanged);
        analysis.unobserve(analysisChanged);
        analysis.cache().unobserve(analysisChanged);
    }

    /** Die Analyse dieses Servers (für Tests). */
    NdvAnalysis analysis() {
        return analysis;
    }

    /**
     * Baut aus dem Zwischenspeicher sofort den Graphen und lädt dann im Hintergrund nach, was fehlt oder sich
     * geändert hat (nur Erlaubtes); danach wird der Graph neu gebaut. Mit {@code explicit} auch ohne Änderung der
     * Sperrliste erneut.
     */
    List<String> navigationPaths(String lib, List<NdvObject> listed) {
        return listed.stream().filter(NdvObject::source)
                .filter(object -> !object.location().ddm())
                .filter(object -> lib.equalsIgnoreCase(object.library()))
                .filter(object -> rules.isAllowed(NdvAccessRules.path(lib, object.displayName())))
                .map(NdvObject::path).distinct().toList();
    }

    private void startAnalysis(String lib, List<NdvObject> listed, boolean explicit) {
        if (lib == null || listed.isEmpty()) {
            return;
        }
        // Mit Größe und Datum jedes Objekts: Ein auf dem Server geänderter Quelltext ändert meist weder Anzahl noch
        // Regeln, muss nach „Neu laden“ aber neu geprüft werden.
        String key = lib + "|" + rules.snapshot().hashCode() + "|" + listed.stream()
                .map(o -> o.path() + ":" + o.location().databaseId() + ":" + o.location().fileNumber()
                        + ":" + o.sourceSize() + ":" + o.changed()).toList().hashCode();
        if (!explicit && key.equals(lastPrefetch) && analysis.graph(lib).isPresent()) {
            return;
        }
        lastPrefetch = key;
        List<NdvObject> allowed = listed.stream()
                .filter(o -> rules.isAllowed(NdvAccessRules.path(lib, o.displayName()))).toList();
        work(() -> {
            if (analysis.cache().size(lib) > 0) {
                analysis.build(lib);
            }
            return Boolean.TRUE;
        }, ok -> showRelations(), error -> { });
        work(() -> analysis.cache().prefetch(session, lib, allowed, new NdvSourceCache.PrefetchListener() {
            @Override
            public void progress(int current, int total, String name) {
                SwingUtilities.invokeLater(() -> {
                    indexPanel.progress(current, total);
                    updateIndex();
                });
            }

            @Override
            public void complete(NdvSourceCache.PrefetchResult result) {
                // Nach „Cache leeren“ nichts neu bauen; nach geänderten Regeln auch ohne Neues (Gesperrtes fällt heraus).
                int rulesNow = rules.snapshot().hashCode();
                if (analysis.cache().size(lib) > 0 && (result.loaded() > 0 || analysis.graph(lib).isEmpty()
                        || !Integer.valueOf(rulesNow).equals(builtWith.get(lib)))) {
                    analysis.build(lib);
                    builtWith.put(lib, rulesNow);
                }
            }
        }), result -> {
            indexPanel.done();
            updateIndex();
            showRelations();
            if (!result.failed().isEmpty()) {
                // Jeder Fehler mit Grund: das erste Objekt mit Grund, die übrigen gezählt.
                Map.Entry<String, String> first = result.failed().entrySet().iterator().next();
                note(result.failed().size() + " Quelltexte nicht zwischengespeichert, z. B. " + first.getKey() + ": "
                        + first.getValue(), true);
            }
        }, error -> {
            indexPanel.done();
            updateIndex();
            note("Zwischenspeichern fehlgeschlagen: " + ConnectForm.describe(error), true);
        });
    }

    /**
     * „Auswahl zwischenspeichern“ wie {@code indexSelectedOrAll}: auf Objektebene die gewählten oder alle sichtbaren
     * Objekte, in der Bibliotheksliste die gewählten oder alle sichtbaren Bibliotheken.
     */
    void cacheSelectedOrAll() {
        showIndex(true);
        if (library == null) {
            List<String> libs = tree.selectedLibraries().isEmpty() ? visibleLibraries()
                    : List.copyOf(tree.selectedLibraries());
            indexPanel.place(session.profile().label(), libs.size() == 1 ? "Bibliothek: " + libs.getFirst()
                    : libs.size() + " Bibliotheken");
            for (String lib : libs) {
                if (!libraryAccessible(lib)) {
                    continue;
                }
                work(() -> {
                    List<NdvObject> listed = new ArrayList<>();
                    session.objects(lib, "*", (page, total) -> {
                        listed.addAll(page);
                        return true;
                    });
                    return listed;
                }, listed -> startAnalysis(lib, listed, true), error -> note("Objekte nicht lesbar in " + lib + ": "
                        + ConnectForm.describe(error), true));
            }
            return;
        }
        List<NdvObject> chosen = selectedObjects();
        if (chosen.isEmpty()) {
            chosen = visibleObjectList();
        }
        indexPanel.place(session.profile().label() + "/" + library, chosen.size() + " Objekte");
        startAnalysis(library, chosen, true);
    }

    /** „Cache leeren“ wie in MainframeMate, mit Rückfrage. */
    void clearCache() {
        if (library == null) {
            note("Keine Bibliothek ausgewählt", true);
            return;
        }
        String lib = library;
        if (!confirm.test("Cache leeren", "Zwischengespeicherte Quelltexte, Suche und Abhängigkeiten von " + lib
                + " wirklich verwerfen? Sie werden beim nächsten Öffnen neu geladen.")) {
            return;
        }
        work(() -> {
            analysis.clear(lib);
            return Boolean.TRUE;
        }, ok -> {
            lastPrefetch = "";
            note("Cache für " + lib + " geleert", false);
            updateIndex();
            showRelations();
        }, error -> note("Cache nicht geleert: " + ConnectForm.describe(error), true));
    }

    private void showIndex(boolean visible) {
        indexVisible = visible;
        state.indexVisible(visible);
        indexToggle.marked(visible);
        indexPanel.setVisible(visible);
        updateIndex();
        revalidate();
        repaint();
    }

    /** Pfade der Auswahl für die Sperrliste; ohne Auswahl die Bibliothek (wie {@code getSelectedPrefixedPaths}). */
    List<String> selectedPaths() {
        List<String> paths = new ArrayList<>();
        // Gewählte Bibliotheken zählen auch, wenn eine andere offen ist: im Baum stehen alle Bibliotheken.
        tree.selectedLibraries().forEach(lib -> paths.add(NdvAccessRules.path(lib, "")));
        selectedObjects().forEach(o -> paths.add(NdvAccessRules.path(o.library(), o.displayName())));
        if (paths.isEmpty() && library != null) {
            paths.add(NdvAccessRules.path(library, ""));
        }
        return paths;
    }

    private void rulesChanged() {
        filterObjects();
        updateFilterState();
        // Wie securityChangeListener: geänderte Regeln lösen das Vorabladen erneut aus.
        if (library != null && !objectsLoading() && !objects.isEmpty()) {
            startAnalysis(library, List.copyOf(objects), false);
        }
    }

    // ---- Globale Suche: „Indexieren (Regel anlegen)“ und „Jetzt indexieren“ wie die IndexingSidebar -------------

    /** Die Bibliotheken für die Regel: die geöffnete, sonst die in der Liste gewählten. */
    List<String> indexLibraries() {
        if (library != null) {
            return List.of(library);
        }
        return List.copyOf(tree.selectedLibraries());
    }

    /** Zustand „Globale Suche“ in der Index-Leiste: Regel vorhanden, deckt die Bibliothek ab, oder fehlt. */
    void updateSearchLink() {
        if (indexPanel == null) {
            return;
        }
        NdvSearchLink link = NdvAnalysisSettings.searchLink();
        List<String> libs = indexLibraries();
        if (!link.available()) {
            indexPanel.searchRule("Ohne Wissensquellen nicht verfügbar", Comic.MUTED, false, false);
            return;
        }
        java.util.Optional<NdvSearchLink.Rule> rule;
        try {
            rule = link.rule(session.profile(), session.account());
        } catch (RuntimeException e) {
            indexPanel.searchRule("Wissensquellen nicht lesbar: " + ConnectForm.describe(e), Comic.RED, false,
                    false);
            return;
        }
        if (rule.isEmpty()) {
            indexPanel.searchRule("Nicht in der globalen Suche", Comic.MUTED, !libs.isEmpty(), false);
        } else if (!libs.isEmpty() && libs.stream().allMatch(rule.get()::covers)) {
            indexPanel.searchRule("In „" + rule.get().title() + "“, global durchsuchbar", Comic.GREEN, true, true);
        } else if (libs.isEmpty()) {
            indexPanel.searchRule("Quelle „" + rule.get().title() + "“: " + String.join(", ",
                    rule.get().libraries()), Comic.GREEN, false, true);
        } else {
            indexPanel.searchRule("„" + rule.get().title() + "“ ohne " + String.join(", ", libs.stream()
                    .filter(lib -> !rule.get().covers(lib)).toList()), Comic.YELLOW, true, true);
        }
    }

    /**
     * „Indexieren (Regel anlegen)“: Wissensquelle für diesen Server anlegen oder um die Bibliothek ergänzen; nach dem
     * Speichern gleich indexieren (wie die erste Ausführung der Regel in MainframeMate).
     */
    void createSearchRule() {
        List<String> libs = indexLibraries();
        NdvSearchLink link = NdvAnalysisSettings.searchLink();
        if (libs.isEmpty() || !link.available()) {
            note("Für die globale Suche erst eine Bibliothek wählen", true);
            return;
        }
        List<String> blocked = libs.stream().filter(lib -> !rules.isAllowed(NdvAccessRules.path(lib, ""))).toList();
        if (!blocked.isEmpty()) {
            note("Gesperrt, nicht indiziert: " + String.join(", ", blocked), true);
            return;
        }
        try {
            link.createRule(this, session.profile(), session.account(), libs, sourceId -> {
                note("Regel für " + String.join(", ", libs) + " gespeichert; Indexieren startet", false);
                indexNow(sourceId);
            });
        } catch (RuntimeException e) {
            note("Regel nicht angelegt: " + ConnectForm.describe(e), true);
        }
    }

    /** „Jetzt indexieren“: Abgleich der Wissensquelle dieses Servers als eigener Auftrag. */
    void indexNow() {
        NdvAnalysisSettings.searchLink().rule(session.profile(), session.account()).ifPresentOrElse(rule -> indexNow(rule.sourceId()),
                () -> note("Für diesen Server gibt es noch keine Regel", true));
    }

    private void indexNow(String sourceId) {
        NdvSearchLink link = NdvAnalysisSettings.searchLink();
        indexPanel.indexNow.setEnabled(false);
        work(() -> link.indexNow(sourceId), started -> {
            note(started, false);
            updateSearchLink();
        }, error -> {
            note("Indexieren nicht gestartet: " + ConnectForm.describe(error), true);
            updateSearchLink();
        });
    }

    private void analysisChanged() {
        updateIndex();
    }

    private void updateFilterState() {
        updateSearchLink();
        List<String> paths = selectedPaths();
        if (paths.isEmpty()) {
            indexPanel.filter("-");
        } else if (paths.size() == 1) {
            indexPanel.filter(rules.describe(paths.getFirst()));
        } else {
            long blocked = paths.stream().filter(p -> !rules.isAllowed(p)).count();
            indexPanel.filter(paths.size() + " gewählt, " + blocked + " gesperrt");
        }
    }

    /** Zustand des Zwischenspeichers wie {@code computeNdvCacheStatus}. */
    private void updateIndex() {
        if (indexPanel == null) {
            return;
        }
        String when = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern(
                "dd.MM.yyyy HH:mm"));
        if (library == null) {
            indexPanel.place(session.profile().label(), "Bibliotheksliste");
            int total = analysis.cache().totalSize();
            indexPanel.status(total > 0 ? new NdvIndexPanel.Status("Zwischengespeichert", Comic.GREEN,
                    total + " Quelltexte", when) : new NdvIndexPanel.Status("Nicht zwischengespeichert", Comic.MUTED,
                    "-", "-"));
        } else {
            indexPanel.place(session.profile().label() + "/" + library, objects.size() + " Objekte");
            int cached = analysis.cache().size(library);
            int total = (int) objects.stream().filter(NdvSourceCache::naturalSource).count();
            if (analysis.cache().prefetching(library)) {
                indexPanel.status(new NdvIndexPanel.Status("Wird zwischengespeichert …", Comic.BLUE,
                        cached + " / " + total, "-"));
            } else if (cached > 0) {
                String graph = analysis.graph(library).map(g -> ", " + g.getKnownSources().size() + " analysiert")
                        .orElse("");
                indexPanel.status(new NdvIndexPanel.Status("Zwischengespeichert", Comic.GREEN,
                        cached + " / " + total + graph, when));
            } else {
                indexPanel.status(new NdvIndexPanel.Status("Nicht zwischengespeichert", Comic.MUTED,
                        "0 / " + total, "-"));
            }
        }
        updateFilterState();
    }

    private static final int SEARCH_LIMIT = 200;

    private void searchSource() {
        String needle = indexPanel.search.getText();
        String lib = library;
        if (lib == null) {
            indexPanel.hits(List.of(), needle, SEARCH_LIMIT);
            return;
        }
        indexPanel.hits(analysis.cache().search(lib, needle, SEARCH_LIMIT), needle, SEARCH_LIMIT);
    }

    private void openHit(NdvSourceCache.Hit hit) {
        List<NdvObject> matches = objects.stream().filter(hit::matches).toList();
        if (matches.size() != 1 || objects.stream()
                .filter(object -> object.path().equalsIgnoreCase(matches.getFirst().path())).count() != 1) {
            note("Quelltextfundstelle nicht eindeutig in der aktuellen Bibliothek auflösbar", true);
            return;
        }
        openAt(matches.getFirst(), hit.line());
    }

    /** Beziehungen des geöffneten Objekts neu zeigen. */
    private void showRelations() {
        if (shown == null) {
            relationsPanel.show(null, java.util.Optional.empty(), null);
            return;
        }
        String text = document != null ? document.text().orElse("") : "";
        relationsPanel.show(shown.displayName(), analysis.graph(shown.library()),
                analysis.analyze(text, shown.displayName()));
    }

    /** Nach dem Laden: zwischenspeichern, Beziehungen zeigen, vorgemerkte Zeile anspringen. */
    private void loaded(EditorSession changed, String text) {
        NdvObject object = objectOf.get(changed.location());
        if (object != null && !text.isEmpty()) {
            analysis.cache().put(object, text);
        }
        showRelations();
        Integer line = pendingLine.remove(changed.location());
        DocumentEditor editor = editorOf.get(changed);
        if (line != null && editor != null) {
            SwingUtilities.invokeLater(() -> editor.goToLine(line));
        }
    }

    /**
     * Öffnet ein Objekt nach Namen, wie {@code openNdvDependencyTarget}: erst in der eigenen Bibliothek, sonst über
     * die Suchreihenfolge; mit Zeile springt der Editor dorthin.
     */
    void openByName(String name, int line) {
        openByName(name, line, null);
    }

    /** Öffnet ein Objekt einer bestimmten Bibliothek ({@code null} = Suchreihenfolge) und springt zur Zeile. */
    void openInLibrary(String library, String name, int line) {
        openByName(name, line, library == null || library.isBlank() ? null : library.trim().toUpperCase(Locale.ROOT));
    }

    private void openByName(String name, int line, String inLibrary) {
        String wanted = name.toUpperCase(Locale.ROOT);
        String lib = inLibrary != null ? inLibrary : library;
        if (lib != null && lib.equals(library)) {
            List<NdvObject> matches = objects.stream()
                    .filter(object -> object.displayName().equalsIgnoreCase(wanted)).toList();
            if (matches.size() > 1) {
                note("Mehrdeutiger Objektname: " + wanted + " – bitte Objekt in der Liste auswählen", true);
                return;
            }
            if (matches.size() == 1) {
                openAt(matches.getFirst(), line);
                return;
            }
        }
        java.util.Optional<String> target = inLibrary != null ? java.util.Optional.of(inLibrary)
                : NdvAnalysisSettings.resolver().resolve(wanted, library, session.profile().defaultLibrary(),
                analysis.cache());
        if (target.isEmpty() || target.get().equals(library)) {
            note("„" + wanted + "“ nicht gefunden – Suchreihenfolge unter Einstellungen › NDV", true);
            return;
        }
        pendingLineByName = line;
        openLibraryAndObject(target.get(), wanted);
    }

    /** Zeile für ein Objekt, das erst nach dem Laden einer anderen Bibliothek geöffnet wird. */
    private int pendingLineByName;

    private void openAt(NdvObject object, int line) {
        String location = store.register(object);
        DocumentEditor existing = editors.find(store, location).map(editorOf::get).orElse(null);
        if (line > 0) {
            pendingLine.put(location, line);
        }
        open(object);
        EditorSession opened = editors.find(store, location).orElse(null);
        if (existing != null && opened != null && opened.state() == EditorSession.State.READY && line > 0
                && opened.dirty()) {
            pendingLine.remove(location);
            existing.goToLine(line);
        }
    }

    /**
     * Öffnet ein Natural-Programm aus der JCL über die STEPLIB-Zuordnung (wie {@code openNaturalFromJcl}): fehlt die
     * Zuordnung, gilt die Suchreihenfolge, sonst wird einmal gefragt und die Antwort gemerkt.
     */
    void openFromJcl(String stepLib, String program) {
        var resolver = NdvAnalysisSettings.resolver();
        String lib = resolver.forStepLib(stepLib).orElse(null);
        if (lib == null && !resolver.searchOrder().isEmpty()) {
            lib = resolver.resolve(program, null, session.profile().defaultLibrary(), analysis.cache()).orElse(null);
        }
        if (lib == null) {
            String answer = askLibrary.apply(stepLib, com.aresstack.spaceharvester.deck.ndv.analysis
                    .NdvLibraryResolver.suggest(stepLib));
            if (answer == null || answer.isBlank()) {
                return;
            }
            lib = answer.trim().toUpperCase(Locale.ROOT);
            if (stepLib != null && !stepLib.isBlank()) {
                NdvAnalysisSettings.stepLibs(resolver.withStepLib(stepLib, lib).stepLibs());
            }
        }
        openLibraryAndObject(lib, program.toUpperCase(Locale.ROOT));
    }

    private String askLibrary(String stepLib, String suggestion) {
        PlaceholderField field = new PlaceholderField(16, suggestion);
        Comic.style(field);
        field.setText(suggestion);
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setOpaque(false);
        body.add(Comic.wrapped("In der JCL wird die STEPLIB „" + stepLib + "“ verwendet. Welche NDV-Bibliothek "
                + "entspricht ihr? Die Zuordnung wird gemerkt (Einstellungen › NDV).", Comic.TEXT, 12.5f),
                BorderLayout.NORTH);
        body.add(new InputFrame(field), BorderLayout.CENTER);
        return Dialogs.formOverlay(this, "Natural-Bibliothek zuordnen", body, "Übernehmen") ? field.getText() : null;
    }

    /**
     * Die Objekte der geöffneten Bibliothek, die durch alle Filter kommen, nach Namen sortiert. Passt der Filtertext
     * auf den Namen der Bibliothek, zählt er für ihre Objekte nicht: Sie steht dann mit ihrem ganzen Inhalt da.
     */
    private List<NdvObject> visibleObjectList() {
        Pattern typed = glob(objectFilter.getText());
        Pattern pattern = library != null && typed.matcher(library).find() ? glob("") : typed;
        List<NdvObject> visible = new ArrayList<>(objects.stream().filter(object -> visible(object, pattern)).toList());
        visible.sort(NdvLibraryTree.byName());
        return visible;
    }

    NdvIndexPanel indexPanel() {
        return indexPanel;
    }

    NdvRelationsPanel relationsPanel() {
        return relationsPanel;
    }

    IconButton hideBlockedToggle() {
        return hideBlockedToggle;
    }

    IconButton indexToggle() {
        return indexToggle;
    }

    // ---- Auswahl, Kontextmenü, Tastatur ----------------------------------------------------------------------------

    private void selectRow(int row) {
        tree.setSelectionRow(row);
        tree.scrollRowToVisible(row);
    }

    /** Die gewählten Objekte; eine gewählte Gruppe zählt mit allen Objekten. */
    List<NdvObject> selectedObjects() {
        return tree.selectedObjects();
    }

    private NdvObject leadObject() {
        return tree.leadObject();
    }

    JPopupMenu contextMenu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem openItem = new JMenuItem("Öffnen");
        openItem.setEnabled(leadObject() != null);
        openItem.addActionListener(e -> openSelected());
        menu.add(openItem);
        menu.addSeparator();
        JMenuItem all = new JMenuItem("Alles auswählen");
        all.addActionListener(e -> selectAll());
        menu.add(all);
        JMenuItem none = new JMenuItem("Nichts auswählen");
        none.addActionListener(e -> selectNone());
        menu.add(none);
        menu.addSeparator();
        int selectedCount = selectedObjects().size();
        JMenuItem cache = new JMenuItem(selectedCount == 0 ? "Alles zwischenspeichern"
                : "Auswahl zwischenspeichern (" + selectedCount + ")");
        cache.addActionListener(e -> cacheSelectedOrAll());
        menu.add(cache);
        JMenuItem rule = new JMenuItem("Indexieren (Regel anlegen)");
        rule.setEnabled(NdvAnalysisSettings.searchLink().available() && !indexLibraries().isEmpty());
        rule.addActionListener(e -> createSearchRule());
        menu.add(rule);
        menu.addSeparator();
        JMenuItem block = new JMenuItem("Sperren");
        block.addActionListener(e -> rules.blacklist(selectedPaths()));
        menu.add(block);
        JMenuItem allow = new JMenuItem("Freigeben");
        allow.addActionListener(e -> rules.whitelist(selectedPaths()));
        menu.add(allow);
        JMenuItem unfilter = new JMenuItem("Filter entfernen");
        unfilter.addActionListener(e -> rules.remove(selectedPaths()));
        menu.add(unfilter);
        // Zuletzt „In neuem Reiter öffnen“ (ADR 0056 §5): ein angepinnter Reiter, der nie überschrieben wird.
        Object item = NdvLibraryTree.item(tree.getSelectionPath());
        String key = item instanceof NdvObject object && object.source() ? store.register(object)
                : item instanceof NdvLibraryTree.Library lib ? lib.name() : null;
        if (key != null) {
            if (item instanceof NdvObject object) {
                objectOf.put(key, object);
            }
            String title = item instanceof NdvObject object ? object.displayName() : key;
            menu.addSeparator();
            JMenuItem newTab = new JMenuItem(DeckContentTabs.OPEN_IN_NEW_TAB);
            newTab.addActionListener(e -> sourceTabs.openPinned(key, title));
            menu.add(newTab);
        }
        return menu;
    }

    /**
     * Ein Reiter kommt nach vorn: Ein Objekt öffnet auf dem gewohnten Weg (der gemeinsame Editor hält es ohnehin), eine
     * Bibliothek zeigt ihre leere Seite. Kennt die Sitzung das Objekt nicht mehr, öffnet es über seine Bibliothek.
     */
    private void showTab(String key) {
        tabSwitching = true;
        try {
            int slash = key.indexOf('/');
            if (slash < 0) {
                showNoSource();
                if (key.equals(library)) {
                    tree.selectLibrary(key);
                } else {
                    openLibrary(key);
                }
                return;
            }
            NdvObject object = objectOf.get(key);
            if (object != null) {
                if (!object.library().equals(library)) {
                    // Die Bibliothek des Objekts zurück, sonst stimmen Adresse, Lesezeichen und Aufrufziele nicht.
                    openLibrary(object.library());
                }
                open(object);
                return;
            }
            String file = key.substring(slash + 1);
            int dot = file.lastIndexOf('.');
            openLibraryAndObject(key.substring(0, slash), dot < 0 ? file : file.substring(0, dot));
        } finally {
            tabSwitching = false;
        }
    }

    /** Das Geöffnete kommt in seinen Reiter oder in den wiederverwendbaren; es ist schon zu sehen. */
    private void chooseTab(String key, String title) {
        choosing = true;
        try {
            sourceTabs.chosen(key, title);
        } finally {
            choosing = false;
        }
    }

    /** Für Tests: die Reiter über dem Quelltext. */
    DeckContentTabs sourceTabs() {
        return sourceTabs;
    }

    void selectAll() {
        tree.selectAllObjects();
    }

    void selectNone() {
        tree.clearSelection();
    }

    /**
     * Ein Eingabefeld über dem Baum wie {@code ListKeyboardNavigation.installFieldNavigation}: Pfeil runter springt
     * in die erste Zeile, hoch in die letzte.
     */
    private void installFieldKeys(JComponent field) {
        field.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent event) {
                int size = tree.getRowCount();
                if (size > 0 && (event.getKeyCode() == KeyEvent.VK_DOWN || event.getKeyCode() == KeyEvent.VK_UP)) {
                    selectRow(event.getKeyCode() == KeyEvent.VK_DOWN ? 0 : size - 1);
                    tree.requestFocusInWindow();
                    event.consume();
                }
            }
        });
    }

    // ---- Filter und Ansicht -----------------------------------------------------------------------------------------

    /** Bereich des Namensfilters: die Bibliothek oder die Bibliotheksliste (wie {@code currentScope}). */
    private String scope() {
        return library == null ? NdvNavigatorState.SCOPE_LIBRARIES : library;
    }

    /** Artenfilter wie {@code createTypeFilterMenu}: Alle anzeigen, Auswahl umkehren, Häkchen je Art. */
    JPopupMenu typeMenu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem all = new JMenuItem("Alle anzeigen");
        all.addActionListener(e -> setHiddenTypes(Set.of()));
        menu.add(all);
        JMenuItem invert = new JMenuItem("Auswahl umkehren");
        invert.addActionListener(e -> {
            Set<Integer> inverted = new LinkedHashSet<>(NdvTypeGroups.ORDER);
            inverted.removeAll(hiddenTypes);
            setHiddenTypes(inverted);
        });
        menu.add(invert);
        menu.addSeparator();
        for (int typeId : NdvTypeGroups.ORDER) {
            JCheckBoxMenuItem item = new JCheckBoxMenuItem(NdvTypeGroups.groupName(typeId),
                    !hiddenTypes.contains(typeId));
            item.addActionListener(e -> hideType(typeId, !item.isSelected()));
            menu.add(item);
        }
        return menu;
    }

    void hideType(int typeId, boolean hidden) {
        Set<Integer> next = new LinkedHashSet<>(hiddenTypes);
        if (hidden) {
            next.add(typeId);
        } else {
            next.remove(typeId);
        }
        setHiddenTypes(next);
    }

    private void setHiddenTypes(Set<Integer> types) {
        hiddenTypes.clear();
        hiddenTypes.addAll(types);
        state.hiddenTypes(hiddenTypes);
        updateFilterButtons();
        filterObjects();
    }

    /**
     * Namens-Ausdruck wie {@code RegexNameFilter.buildPopupMenu}: aktueller Ausdruck, bearbeiten, zurücksetzen,
     * darunter die Präfixe (erste drei Buchstaben) zum Ankreuzen; das Menü bleibt beim Ankreuzen offen.
     */
    JPopupMenu nameFilterMenu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem info = new JMenuItem(nameFilter.regex().isEmpty() ? "(kein Ausdruck aktiv)"
                : "Aktuell: " + nameFilter.regex() + (nameFilter.invalid() ? " – ungültig, filtert nichts" : ""));
        info.setEnabled(false);
        menu.add(info);
        menu.addSeparator();
        JMenuItem edit = new JMenuItem("Ausdruck bearbeiten …");
        edit.addActionListener(e -> editNameFilter());
        menu.add(edit);
        JMenuItem reset = new JMenuItem("Filter zurücksetzen");
        reset.setEnabled(!nameFilter.regex().isEmpty());
        reset.addActionListener(e -> nameFilter.clear());
        menu.add(reset);
        menu.addSeparator();
        List<String> names = new ArrayList<>();
        if (library == null) {
            names.addAll(allLibraries);
        } else {
            objects.forEach(object -> names.add(object.displayName()));
        }
        java.util.SortedSet<String> candidates = NdvNameFilter.candidates(names);
        if (candidates.isEmpty()) {
            JMenuItem empty = new JMenuItem("(keine Einträge verfügbar)");
            empty.setEnabled(false);
            menu.add(empty);
            return menu;
        }
        JMenuItem header = new JMenuItem("Präfixe (erste 3 Buchstaben) ankreuzen:");
        header.setEnabled(false);
        menu.add(header);
        JPanel list = new JPanel();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        list.setBackground(javax.swing.UIManager.getColor("MenuItem.background"));
        for (String prefix : candidates) {
            JCheckBox box = Comic.checkBox(prefix);
            box.setSelected(nameFilter.prefixes().contains(prefix));
            box.setFocusable(false);
            box.setBorder(BorderFactory.createEmptyBorder(1, 6, 1, 6));
            box.addActionListener(e -> nameFilter.toggle(prefix, box.isSelected()));
            list.add(box);
        }
        JScrollPane scroll = Comic.scroll(list);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getViewport().setBackground(list.getBackground());
        Dimension natural = list.getPreferredSize();
        scroll.setPreferredSize(new Dimension(Math.max(natural.width + 24, 140), Math.min(natural.height + 4, 360)));
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        menu.add(scroll);
        return menu;
    }

    private void editNameFilter() {
        PlaceholderField field = new PlaceholderField(28, "z. B. ^LAG|^KAS");
        Comic.style(field);
        field.setText(nameFilter.regex());
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setOpaque(false);
        body.add(Comic.wrapped("Regulärer Ausdruck für die Objektnamen dieser Bibliothek, ohne Rücksicht auf Groß- und "
                + "Kleinschreibung.", Comic.TEXT, 12.5f), BorderLayout.NORTH);
        body.add(new InputFrame(field), BorderLayout.CENTER);
        if (Dialogs.formOverlay(this, "Namens-Ausdruck", body, "Übernehmen")) {
            nameFilter.manual(field.getText());
        }
    }

    /** Ausdruck setzen ohne Dialog (für Tests und die Pfadleiste). */
    void nameFilter(String regex) {
        nameFilter.manual(regex);
    }

    void namePrefix(String prefix, boolean selected) {
        nameFilter.toggle(prefix, selected);
    }

    private void updateFilterButtons() {
        typeFilter.marked(!hiddenTypes.isEmpty());
        typeFilter.setToolTipText(hiddenTypes.isEmpty() ? "Arten ein- und ausblenden"
                : hiddenTypes.size() + " Arten ausgeblendet – ein- und ausblenden");
        boolean active = nameFilter.active();
        nameFilterButton.setText(active ? ".*•" : ".*");
        nameFilterButton.setToolTipText(active ? "Namens-Ausdruck aktiv: " + nameFilter.regex()
                : "Namens-Ausdruck: nur passende Objekte zeigen, je Bibliothek gemerkt");
    }

    /** Bibliotheken, deren Name zum Filter passt; die geöffnete auch, wenn eins ihrer Objekte passt. */
    private void filterLibraries() {
        Pattern pattern = glob(objectFilter.getText());
        boolean openShown = library != null && !visibleObjectList().isEmpty();
        libraries.clear();
        allLibraries.stream().filter(name -> pattern.matcher(name).find() || openShown && name.equals(library))
                .filter(name -> library != null || nameFilter.matches(name))
                .filter(name -> !hideBlocked || libraryAccessible(name))
                .forEach(libraries::add);
        // Eine ausdrücklich geöffnete Bibliothek, die der Server nicht auflistet (Standard-Bibliothek, Adresse), braucht
        // trotzdem einen Ordner, sonst hätten ihre Objekte keinen Platz.
        if (library != null && !allLibraries.contains(library)
                && (openShown || pattern.matcher(library).find())) {
            libraries.add(library);
        }
        tree.libraries(libraries);
    }

    /** Ob ein Objekt durch Text-, Arten- und Namensfilter kommt (wie {@code applyFilter}). */
    private boolean visible(NdvObject object, Pattern pattern) {
        return !hiddenTypes.contains(object.type().id()) && nameFilter.matches(object.displayName())
                && (!hideBlocked || rules.isAllowed(NdvAccessRules.path(object.library(), object.displayName())))
                && (pattern.matcher(object.displayName()).find() || pattern.matcher(object.type().label()).find()
                || pattern.matcher(object.user()).find());
    }

    private void filterObjects() {
        filterLibraries();
        if (library == null) {
            tree.close();
        } else {
            tree.objects(library, visibleObjectList(), groupByType);
        }
        expandAll.setEnabled(groupByType);
        showState();
    }

    private void applyDetails() {
        detailsToggle.marked(showDetails);
        tree.details(showDetails);
    }

    /** Blinkt dreimal gelb hinter einem Knopf (Erinnerung an einen aktiven Filter). */
    private static void flash(JComponent button) {
        Color original = button.getBackground();
        boolean opaque = button.isOpaque();
        int[] count = {0};
        javax.swing.Timer timer = new javax.swing.Timer(250, null);
        timer.addActionListener(e -> {
            if (count[0] >= 6) {
                button.setBackground(original);
                button.setOpaque(opaque);
                button.repaint();
                timer.stop();
                return;
            }
            boolean on = count[0] % 2 == 0;
            button.setOpaque(on || opaque);
            button.setBackground(on ? Comic.YELLOW : original);
            button.repaint();
            count[0]++;
        });
        timer.setInitialDelay(500);
        timer.start();
    }

    /** Teil eines Namens; {@code *} steht für beliebig viel, ohne Rücksicht auf Groß- und Kleinschreibung. */
    static Pattern glob(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            return Pattern.compile("");
        }
        return Pattern.compile(Pattern.quote(trimmed).replace("*", "\\E.*\\Q"), Pattern.CASE_INSENSITIVE);
    }

    private void note(String text, boolean error) {
        note = text;
        noteIsError = error;
        showState();
    }

    void showState() {
        NdvState current = session.state();
        boolean connected = current == NdvState.CONNECTED;
        open.setEnabled(connected && leadObject() != null);
        EditorSession.State documentState = document == null ? null : document.state();
        save.setEnabled(connected && document != null && document.dirty()
                && (documentState == EditorSession.State.READY || documentState == EditorSession.State.CONFLICT));
        reconnect.setVisible(current == NdvState.FAILED || current == NdvState.DISCONNECTED);
        String head = session.profile().label() + (session.user().isEmpty() ? "" : " · " + session.user()) + " · "
                + current.label();
        String filtered = "";
        int passing = library == null ? 0 : visibleObjectList().size();
        if (library != null && passing != objects.size()) {
            filtered = " · " + passing + " passen zum Filter";
        }
        String text = switch (current) {
            case FAILED -> head + session.failure().map(reason -> " – " + oneLine(reason)).orElse("");
            case CONNECTED -> note.isEmpty() ? head : head + " · " + note + filtered;
            default -> head;
        };
        boolean error = current == NdvState.FAILED || connected && noteIsError;
        statusNote = new StatusNote(text, error ? StatusNote.Tone.ERROR : StatusNote.Tone.PLAIN, null, null);
        statusChanged.run();
    }

    /** Der Stand der Sitzung für die Statuszeile der App. */
    StatusNote statusNote() {
        return statusNote;
    }

    /** Meldet jede Änderung des Stands (auf dem EDT); ein Beobachter je Sitzung, der Bereich NDV. */
    void onStatusChanged(Runnable listener) {
        statusChanged = listener == null ? () -> { } : listener;
    }

    private <T> void work(java.util.concurrent.Callable<T> task, java.util.function.Consumer<T> done,
                          java.util.function.Consumer<Throwable> failed) {
        background.execute(() -> {
            try {
                T result = task.call();
                SwingUtilities.invokeLater(() -> done.accept(result));
            } catch (Throwable e) {
                SwingUtilities.invokeLater(() -> failed.accept(e));
            }
        });
    }

    private static javax.swing.AbstractAction action(Runnable run) {
        return new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                run.run();
            }
        };
    }

    private static javax.swing.event.DocumentListener changes(Runnable action) {
        return new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                action.run();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                action.run();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                action.run();
            }
        };
    }

    /**
     * Eine mehrzeilige Meldung (Ursache, Leerzeile, „Mögliche Ursachen:“ mit Aufzählung) als eine Zeile für die
     * Statuszeile: Zeilen mit „ · “ getrennt, nach einem Doppelpunkt nur ein Leerzeichen. JLabel zeigt Umbrüche
     * nicht an, ohne Trenner liefen die Zeilen zusammen („…:2700Mögliche Ursachen:•“).
     */
    static String oneLine(String message) {
        StringBuilder line = new StringBuilder();
        for (String part : message.split("\\R")) {
            String text = part.strip();
            if (text.startsWith("•")) {
                text = text.substring(1).strip();
            }
            if (text.isEmpty()) {
                continue;
            }
            if (!line.isEmpty()) {
                line.append(line.charAt(line.length() - 1) == ':' ? " " : " · ");
            }
            line.append(text);
        }
        return line.toString();
    }

    // Für Tests
    String statusText() {
        return statusNote.text();
    }

    List<String> visibleLibraries() {
        return List.copyOf(libraries);
    }

    List<String> visibleObjects() {
        return visibleObjectList().stream().map(NdvObject::displayName).toList();
    }

    void selectObject(String name) {
        NdvObject object = objects.stream().filter(candidate -> candidate.displayName().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException(name));
        tree.select(object);
    }

    String sourceText() {
        DocumentEditor editor = document == null ? null : editorOf.get(document);
        return editor == null ? "" : editor.text();
    }

    DocumentEditor editor() {
        return document == null ? null : editorOf.get(document);
    }

    EditorSession document() {
        return document;
    }

    boolean saveEnabled() {
        return save.isEnabled();
    }

    NdvObject shown() {
        return shown;
    }

    String library() {
        return library;
    }

    PlaceholderField objectFilter() {
        return objectFilter;
    }

    PlaceholderField pathField() {
        return pathField;
    }

    /** Die leise Zeile über dem Quelltext. */
    String sourceInfoText() {
        return sourceInfo.getText();
    }

    /** Alle Angaben des Servers (Tooltip der leisen Zeile). */
    String sourceDetailsText() {
        return sourceInfo.getToolTipText() == null ? "" : sourceInfo.getToolTipText();
    }

    NdvLibraryTree tree() {
        return tree;
    }

    IconButton groupToggle() {
        return groupToggle;
    }

    IconButton detailsToggle() {
        return detailsToggle;
    }

    IconButton typeFilterButton() {
        return typeFilter;
    }

    IconButton bookmarkStar() {
        return bookmarkStar;
    }

    boolean canBack() {
        return history.canBack() || library != null;
    }

    boolean canForward() {
        return history.canForward();
    }

    boolean objectsLoading() {
        return objectsLoading;
    }
}
