package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.controls.ComicDivider;
import com.aresstack.spaceharvester.app.ui.controls.SaveChooser;
import com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.app.ui.content.viewer.AttachmentViewerPanel;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.app.ui.extraction.ExtractionView;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysisProvider;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import com.aresstack.spaceharvester.deck.editor.DocumentStore;
import com.aresstack.spaceharvester.deck.editor.EditorSession;
import com.aresstack.spaceharvester.deck.editor.EditorSessions;
import com.aresstack.spaceharvester.deck.eakte.EakteEntry;
import com.aresstack.spaceharvester.deck.eakte.EakteLink;
import com.aresstack.spaceharvester.deck.eakte.EakteSession;
import com.aresstack.spaceharvester.deck.eakte.EakteSessions;
import com.aresstack.spaceharvester.app.chat.VirtualAttachments;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;

/**
 * Eine E-Akte-Sitzung, nur lesend: links der Baum mit Mappen und Dokumenten (eine Mappe wird erst beim Aufklappen oder
 * Wählen mit {@code PROPFIND Depth: 1} gelesen, nie die ganze E-Akte), rechts auf ganzer Fläche das gewählte Dokument
 * mit den Viewern der App (wie im Bereich Dateien: PDF, Word, Outlook-Nachricht …). Keine zweite Liste neben dem Baum
 * (Angelo 24.11.): Typ, Größe, Datum stehen im Tooltip. Aktionen in der Fußleiste des Deck ({@link #footTools()}), Stand
 * und Fehler in der Statuszeile der App; ein Fehler wird nie stillschweigend zu „leer“, er steht als Fehler da.
 * Kennung jedes Eintrags ist das vom Server gelieferte {@code DAV:href}, nie ein Name.
 *
 * <p>Zum gezeigten Dokument gibt es drei Sichten, umgeschaltet über „Vorschau | Text | Extraktion“ mittig in der
 * Leiste mit der Lupe unter dem Dokument, nie in der Titelleiste (Angelo 24.11.2026) ({@link #viewToggle()}, nur sichtbar, solange ein Dokument gezeigt wird; die Stellung gilt je Sitzungsreiter). Die
 * Extraktion ({@link ExtractionView}, experimentell) ordnet ihre Ergebnisse dem Dokumentstand {@code href} + ETag zu.
 */
final class EakteBrowser extends JPanel {

    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.GERMANY).withZone(ZoneId.systemDefault());
    private static final String READ_ONLY = "nur lesen";
    private static final String NO_PREVIEW = "keine";
    private static final String EXTRACTION_CARD = "extraktion";
    private static final String VIEWER_CARD = "viewer";
    private static final String EXPORTS_CARD = "exporte";
    /** Kennung einer Anlage einer E-Mail: {@code href} der E-Mail, dieses Zeichen, die Nummer der Anlage. */
    static final String PART = "#anlage/";
    static final String PREVIEW = "Vorschau";
    static final String TEXT = "Text";
    static final String EXTRACTION = "Extraktion";
    static final String EXPORTS = "Exporte";
    /** Wortlaut der Texte zum annotierten Export: UX-Manager, 03.12.2026. */
    static final String ANNOTATE = "Annotiert exportieren: Kopie des PDFs oder Word-Dokuments mit Kommentaren, "
            + "Textmarker und Analyseseite. Bei einer Mappe alle ihre PDFs und Word-Dokumente. Das Ergebnis steht "
            + "unter ‚Exporte‘.";
    static final String ANNOTATE_FOLDER = "Alle Dokumente annotiert exportieren";
    static final String ANNOTATE_DOCUMENT = "Annotiert exportieren";
    static final String ANNOTATE_MAIL = "Anlagen annotiert exportieren";
    /** Statuszeile hinter dem Namen einer Datei anderer Art. */
    static final String NOT_ANNOTATABLE = "ist weder PDF noch Word (.docx). Annotiert exportieren geht nur für diese "
            + "beiden.";
    /** Tooltip der Menüeinträge: welche Arten von Dokumenten der Export annotiert. */
    static final String ANNOTATE_KINDS = "PDF und Word (.docx)";
    static final String EXPORT_FOLDER = "E-Akte annotiert";
    /** Öffnet erst den Steckbrief, daher mit Punkten (UX-Manager 03.12.2026); abgelegt wird dort. */
    static final String FILE_AS_LEGAL_SOURCE = "Als Rechtsquelle ablegen…";
    static final String PICK_TITLE = "Unterlage aus der E-Akte wählen";
    static final String PICK_ACTION = "Weiter";
    static final String PICK_TIP = "Öffnet den Steckbrief der gewählten Unterlage";
    static final String PICK_DOCUMENT = "Wähle ein Dokument oder die Anlage einer E-Mail";
    static final String PICK_ATTACHMENT = "Wähle eine Anlage der E-Mail";
    static final String PICK_SIZE_KEY = "eakte.pickLegalSource";
    /** Anteil des Bildschirms für die Auswahl, solange der Benutzer keine Größe gezogen hat. */
    private static final double PICK_SHARE = 0.4;
    /** Herkunft der Dokumentreferenzen der Extraktion. */
    static final String ORIGIN = "eakte";

    private final EakteSession session;
    private final EditorSessions editors;
    private final DocumentStore preview;
    private final Folder root = new Folder(null, "E-Akte (" + READ_ONLY + ")");
    private final DefaultTreeModel treeModel = new DefaultTreeModel(root, true);
    /** Derselbe Baum wie die Wissensquellen; die Wurzel (die Akte) bleibt sichtbar. */
    private final com.aresstack.spaceharvester.app.ui.controls.NavigationTree tree =
            new com.aresstack.spaceharvester.app.ui.controls.NavigationTree(treeModel, "Mappen der E-Akte");
    private final CardLayout previewCards = new CardLayout();
    private final JPanel previewStage = new JPanel(previewCards);
    /** Kurz warten, bevor ein gewähltes Dokument geladen wird (Pfeiltasten durch den Baum laden nicht alles). */
    private final javax.swing.Timer previewDelay = new javax.swing.Timer(250, e -> previewChosen());
    private final JPanel footTools;
    /** Was die Mappen zuletzt enthielten ({@code DAV:href} → Einträge); Aktualisieren liest neu. */
    private final Map<String, List<EakteEntry>> listing = new HashMap<>();
    private final Map<EditorSession, Path> previewFiles = new HashMap<>();
    /** Inhalt der Anlagen gezeigter E-Mails nach ihrer Kennung ({@link #PART}); kommen nicht vom Server. */
    private final Map<String, byte[]> parts = new HashMap<>();
    private Consumer<StatusNote> status = note -> { };
    private StatusNote current = StatusNote.plain(" ");
    private EditorSession shownPreview;
    /** {@code href} des gezeigten Dokuments (auch einer Anlage), sonst {@code null}. */
    private String shownHref;
    /** Solange der Baum seine Auswahl nach einem Umbau nur wiederherstellt: nichts neu laden. */
    private boolean restoring;
    /** Ein Rechtsklick wählt gerade die Zeile unter der Maus: Die Sicht „Exporte“ bleibt dabei stehen. */
    private boolean popupSelecting;
    /** Das gezeigte Dokument formatiert, mit den Anhang-Viewern der Leseansicht (Jira, Confluence): PDF, Word, … */
    private AttachmentViewerPanel viewer;
    /** Der Editor der Textansicht des gezeigten Dokuments; {@code null} ohne. */
    private DocumentEditor shownEditor;
    /** Ob der Viewer für das gezeigte Dokument eine Vorschau hat ({@link DeckFileViewer#shows}). */
    private boolean viewerShows;
    static final String FOLDERS = "Ordner";
    static final String OUTLINE = "Gliederung";
    static final String FAVORITES = "Favoriten";
    static final String COPY_LINK = "Link kopieren";
    static final String OPEN_IN_BROWSER = "Im Browser öffnen";
    /** Art der Seitenleiste für die Kette ({@link com.aresstack.spaceharvester.app.ui.controls.SideViews#kind}). */
    static final String SIDE_KIND = "E-Akte";
    private final com.aresstack.spaceharvester.app.ui.controls.SideCards leftCards =
            new com.aresstack.spaceharvester.app.ui.controls.SideCards(SIDE_KIND);
    private final javax.swing.DefaultListModel<AttachmentViewerPanel.Heading> outlineModel =
            new javax.swing.DefaultListModel<>();
    private final javax.swing.JList<AttachmentViewerPanel.Heading> outlineList = new javax.swing.JList<>(outlineModel);
    private final javax.swing.JLabel outlineEmpty = Comic.muted(" ");
    /** „Titel filtern …“ im Kopf der Seitenleiste: zeigt in den gelesenen Mappen nur passende Dokumente. */
    final com.aresstack.spaceharvester.app.ui.PlaceholderField filter =
            new com.aresstack.spaceharvester.app.ui.PlaceholderField(12, "Titel filtern …");
    private final com.aresstack.spaceharvester.app.ui.IconButton collapseAll =
            new com.aresstack.spaceharvester.app.ui.IconButton(Glyph.COLLAPSE_ALL, "Alle Mappen zuklappen");
    private final SegmentedToggle viewToggle = new SegmentedToggle();
    private final ExtractionView extraction = new ExtractionView(DocumentAnalysisProvider.NONE);
    private final EakteExportsView exports = new EakteExportsView();
    private final com.aresstack.spaceharvester.app.ui.IconButton annotate =
            new com.aresstack.spaceharvester.app.ui.IconButton(ComposerIcons.marker(), ANNOTATE);
    /** Der annotierte Export und die Ablage, aus der er ein einzelnes Dokument liest; {@code null} ohne Dienst. */
    private com.aresstack.spaceharvester.application.deadlines.AnnotatedExports exportService;
    private com.aresstack.spaceharvester.application.extraction.DocumentContent exportContent;
    /** Wohin die Exporte geschrieben werden: ein Ordner im Ausgabeordner der App; Tests setzen einen eigenen. */
    java.util.function.Supplier<Path> exportRoot = () -> SaveChooser.directory().resolve(EXPORT_FOLDER);
    private Path temp;
    /** Reiter geschlossen: nichts mehr laden, späte Kopien gleich wieder löschen. */
    private boolean disposed;
    /** Zurück/Vor über die gewählten Mappen und Dokumente (Maustasten 4/5), wie in den anderen Deck-Bereichen. */
    private final com.aresstack.spaceharvester.deck.NavigationHistory<TreePath> visits =
            new com.aresstack.spaceharvester.deck.NavigationHistory<>();
    private boolean revisiting;
    /** „Speichern unter“: Ziel wählen (Dialog im Ausgabeordner der App); Tests setzen ein festes Ziel. */
    Function<String, Optional<Path>> saveTarget = this::chooseTarget;
    /** Die Favoriten des Bereichs (Stern im Baum), geteilt mit den anderen Sitzungen. */
    private final EakteFavorites favorites;
    /** Die Favoriten dieses Servers als Perle der Seitenleiste; ein Klick zeigt den Eintrag im Baum. */
    private final com.aresstack.spaceharvester.app.ui.controls.FavoritesList favoritesList =
            new com.aresstack.spaceharvester.app.ui.controls.FavoritesList(
                    "Noch keine Favoriten: mit dem Stern an einer Mappe oder einem Dokument merken");
    private final Runnable favoritesChanged = this::showFavorites;
    /** Was „Link kopieren“ in die Zwischenablage legt und „Im Browser öffnen“ öffnet; Tests fangen es ab. */
    Consumer<String> clipboard = text -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
            .setContents(new java.awt.datatransfer.StringSelection(text), null);
    Consumer<java.net.URI> browser = uri -> {
        try {
            java.awt.Desktop.getDesktop().browse(uri);
        } catch (IOException | RuntimeException e) {
            report(new StatusNote("Browser lässt sich nicht öffnen: " + EakteSessions.describe(e),
                    StatusNote.Tone.ERROR, null, null));
        }
    };
    /** Wartet, bis eine Mappe gelesen ist ({@code DAV:href} → was danach geschieht); für das Öffnen eines Favoriten. */
    private final Map<Folder, List<Runnable>> afterLoad = new HashMap<>();
    /**
     * Zählt die Navigationen: Jedes Öffnen eines Favoriten und jede Wahl im Baum durch den Nutzer erhöht ihn. Ein
     * Favorit, dessen Mappe noch gelesen wird, macht danach nur weiter, wenn inzwischen nichts anderes gewählt wurde.
     */
    private int navigation;
    /** Solange ein Favorit selbst im Baum wählt: zählt nicht als neue Navigation. */
    private boolean revealing;

    /**
     * Die Dokumentreiter über dem Dokument (ADR 0056 §4): Ein Klick im Baum öffnet im wiederverwendbaren Reiter, die
     * Stecknadel oder „In neuem Reiter öffnen“ machen einen, der stehen bleibt. Nur der vordere hält einen Viewer.
     */
    private final DeckContentTabs docTabs = new DeckContentTabs(new DeckContentTabs.Owner() {
        @Override
        public void reveal(String key, String title, String view) {
            showTab(key, title, view);
        }

        @Override
        public void empty() {
            emptyTab();
        }

        @Override
        public String view() {
            return viewToggle.selected();
        }
    });
    /** Ein Reiter kommt nach vorn und wählt dafür im Baum: Das ist keine neue Wahl für die Reiter. */
    private boolean tabSwitching;
    /** Im Kontextmenü des Baums wurde „In neuem Reiter öffnen“ gewählt. */
    private boolean openedInNewTab;
    /**
     * Der Reiter, dessen Knoten gerade erst über den Weg der Favoriten gesucht wird (nicht mehr im Baum); bei einer Anlage
     * führt der Weg über ihre E-Mail, die dafür keinen Reiter bekommt. {@code null}: keiner.
     */
    private String pendingTab;

    EakteBrowser(EakteSession session, EditorSessions editors, DocumentStore preview, EakteFavorites favorites) {
        super(new BorderLayout());
        this.session = session;
        this.editors = editors;
        this.preview = preview;
        this.favorites = favorites;
        setOpaque(false);

        treeModel.setAsksAllowsChildren(true);
        tree.setRootVisible(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new FolderRenderer());
        tree.onExpand(path -> {
            if (path.getLastPathComponent() instanceof Folder folder && !folder.loaded) {
                load(folder);
            }
        });
        tree.addTreeSelectionListener(event -> selectionChanged());
        extraction.eaktePicker(this::pickLegalSource);
        // Der Stern an Mappe und Dokument wie in den anderen Bereichen (Angelo 03.12.2026); die Wurzel und die
        // Anlagen einer E-Mail haben keine eigene Adresse und bekommen keinen.
        tree.stars(new com.aresstack.spaceharvester.app.ui.controls.NavigationTree.Stars() {
            @Override
            public boolean starrable(Object node) {
                return linkable(node) != null;
            }

            @Override
            public boolean favorite(Object node) {
                String href = linkable(node);
                return href != null && favorites.contains(session.profile(), href);
            }

            @Override
            public void toggle(Object node) {
                toggleFavorite(node);
            }

            @Override
            public String tip(Object node) {
                return favorite(node) ? "Favorit entfernen" : "Als Favorit merken";
            }
        });
        tree.onPopup(event -> {
            popupSelecting = true;
            try {
                tree.selectRowAt(event);
            } finally {
                popupSelecting = false;
            }
            javax.swing.JPopupMenu menu = contextMenu();
            if (menu.getComponentCount() > 0) {
                // Der Rechtsklick hat den Knoten nur gewählt; erst nach dem Menü zählt er für die Reiter, es sei denn,
                // er kam in einen neuen Reiter.
                openedInNewTab = false;
                menu.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
                    @Override
                    public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                    }

                    @Override
                    public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
                        SwingUtilities.invokeLater(() -> {
                            if (!openedInNewTab) {
                                chooseTab();
                            }
                        });
                    }

                    @Override
                    public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
                    }
                });
                menu.show(tree, event.getX(), event.getY());
            }
        });
        bind(tree, "BACK_SPACE", "up", this::up);
        bind(tree, "ENTER", "open", this::openSelected);
        // Dokumente und Anlagen in den Chat ziehen (Angelo 03.12.2026), Text wie in der Textansicht.
        DeckChatDrag.install(tree, this::chatItem);
        previewDelay.setRepeats(false);

        previewStage.setOpaque(false);
        JPanel none = new JPanel(new java.awt.GridBagLayout());
        none.setOpaque(false);
        none.add(Comic.muted("Dokument im Baum wählen, es erscheint hier"));
        previewStage.add(none, NO_PREVIEW);
        previewStage.add(extraction, EXTRACTION_CARD);
        previewStage.add(exports, EXPORTS_CARD);
        viewToggle.segment(PREVIEW).segment(TEXT).segment(EXTRACTION).segment(EXPORTS);
        viewToggle.setToolTipText("Sicht rechts: das gezeigte Dokument formatiert (Viewer wie bei den "
                + "Confluence-Anhängen), als Text oder als experimentelle Extraktion; „Exporte“ zeigt die "
                + "annotierten PDFs");
        viewToggle.getAccessibleContext().setAccessibleName("Vorschau, Text, Extraktion oder Exporte");
        viewToggle.onSelect(view -> {
            docTabs.viewChanged(view);
            showView();
        });
        extraction.onSource(this::showSource);
        exports.onStatus(this::report);
        exports.onChange(() -> {
            int running = exports.running();
            viewToggle.count(EXPORTS, running, Comic.BLUE, running == 1 ? "Exporte: einer läuft"
                    : "Exporte: " + running + " laufen", "Exporte: die annotierten PDFs, laufende und fertige");
        });
        annotate.addActionListener(e -> annotateSelected());
        extraction.onStatus(note -> {
            if (extractionShown()) {
                report(note);
            }
        });
        previewStage.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));
        // Seitenleiste wie der Explorer: Kopf mit Überschrift und Filter, unten die gemeinsame Fußleiste; rechts die
        // Arbeitsfläche mit dem Platz für die Leiste mit der Lupe (DeckBars.withFind), beide Leisten auf einer Linie.
        // Rechts über dem Dokument die Dokumentreiter (ADR 0056 §4); der Baum links bleibt.
        JPanel documents = new JPanel(new BorderLayout());
        documents.setOpaque(false);
        documents.add(docTabs.component(), BorderLayout.NORTH);
        documents.add(previewStage, BorderLayout.CENTER);
        var split = new com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane(
                leftPane(), DeckBars.withFind(documents), 300).withDividerToggle();
        add(split, BorderLayout.CENTER);

        // Leiste mit der Lupe unter dem Dokument: die Aktionen, mittig die vorhandene Vorschau als Reiter
        // „Vorschau | Text | Extraktion“ und daneben „Analyse starten“ als Symbolknopf (Angelo 24.11.2026).
        // Rechtsbündig „Annotiert exportieren“ (Angelo 03.12.2026): Der Knopf geht immer, er analysiert selbst.
        footTools = DeckBars.toolsWithCorner(annotate,
                DeckBars.action(Glyph.REFRESH, "Aktualisieren: gewählte Mappe neu lesen", this::reload),
                DeckBars.action(ComposerIcons.openExternal(), "Öffnen mit dem zugehörigen Programm (Kopie in einem "
                        + "temporären Ordner, der beim Schließen gelöscht wird)", this::openExternally),
                DeckBars.action(ComposerIcons.download(), "Speichern unter …", this::saveSelected),
                viewToggle,
                extraction.actions());
        extraction.actions().setVisible(false);
    }

    /**
     * Schließt den annotierten Export an: den Dienst und die Ablage, aus der er ein einzelnes Dokument liest;
     * {@code null} trennt ihn. Frühere Exporte liest der Dienst im Hintergrund aus ihrem Ordner. Auf dem EDT.
     */
    void exports(com.aresstack.spaceharvester.application.deadlines.AnnotatedExports service,
                 com.aresstack.spaceharvester.application.extraction.DocumentContent content) {
        exportService = service;
        exportContent = content;
        exports.service(service);
        if (service != null) {
            Path root = exportRoot.get();
            com.aresstack.spaceharvester.app.ui.Background.execute(() -> service.restore(root), () -> { },
                    error -> { });
        }
    }

    /** Die Sicht „Exporte“ dieser Sitzung (für Tests). */
    EakteExportsView exportsView() {
        return exports;
    }

    /** Der Knopf „Annotiert exportieren“ rechts in der Leiste (für Tests). */
    JComponent annotateButton() {
        return annotate;
    }

    /**
     * „Annotiert exportieren“ für das, was im Baum gewählt ist: ein PDF oder Word-Dokument (auch die Anlage einer
     * E-Mail) allein, bei
     * einer E-Mail ihre Anlagen dieser Art, bei einer Mappe alle. Startet einen Auftrag, der erst analysiert und
     * dann die Kopien schreibt, und zeigt „Exporte“.
     */
    void annotateSelected() {
        TreePath path = tree.getSelectionPath();
        Object node = path == null ? null : path.getLastPathComponent();
        if (node instanceof Folder folder) {
            annotateFolder(folder);
        } else if (selected() != null) {
            annotateDocument(selected());
        } else {
            report(StatusNote.plain("Bitte ein Dokument oder eine Mappe wählen"));
        }
    }

    private void annotateDocument(EakteEntry entry) {
        if (EakteExports.document(entry.name(), entry.contentType())) {
            startExport(entry.name(), true, () -> EakteExports.single(exportContent, entry));
        } else if (EakteExports.mail(entry)) {
            startExport(entry.name(), false, () -> EakteExports.mail(session, entry));
        } else {
            report(new StatusNote("„" + entry.name() + "“ " + NOT_ANNOTATABLE, StatusNote.Tone.WARNING, null, null));
        }
    }

    private void annotateFolder(Folder folder) {
        if (folder.href == null) {
            report(StatusNote.plain("Die E-Akte ist noch nicht angemeldet"));
            return;
        }
        String href = folder.href;
        startExport(folder.isRoot() ? "E-Akte" : folder.name, false, () -> EakteExports.folder(session, href));
    }

    private void startExport(String title, boolean single,
                             java.util.function.Supplier<com.aresstack.spaceharvester.application.deadlines
                                     .AnnotatedExports.Documents> documents) {
        var service = exportService;
        if (service == null || exportContent == null) {
            report(new StatusNote("Annotiert exportieren: Der Analysedienst läuft noch nicht",
                    StatusNote.Tone.WARNING, null, null));
            return;
        }
        Path root = exportRoot.get();
        // Der Auftrag wird außerhalb des EDT angelegt (das Auftragssystem schreibt ihn fort); gezeigt wird danach.
        com.aresstack.spaceharvester.app.ui.Background.run(
                () -> service.start(ORIGIN, title, root, single, documents.get()),
                run -> {
                    viewToggle.select(EXPORTS);
                    showView();
                    exports.select(run.id());
                    if (run.state() == com.aresstack.spaceharvester.application.deadlines.AnnotatedExports.State.RUNNING) {
                        report(StatusNote.plain("Annotierter Export gestartet: „" + title + "“"));
                    }
                },
                error -> report(new StatusNote("Annotierter Export nicht gestartet: "
                        + EakteSessions.describe(error), StatusNote.Tone.ERROR, null, null)));
    }

    /**
     * Rechtsklick im Baum: der annotierte Export für die Mappe, das Dokument oder die E-Mail darunter, dann „Link
     * kopieren“ und „Im Browser öffnen“.
     */
    javax.swing.JPopupMenu contextMenu() {
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
        TreePath path = tree.getSelectionPath();
        Object node = path == null ? null : path.getLastPathComponent();

        EakteEntry entry = selected();
        String label = node instanceof Folder ? ANNOTATE_FOLDER
                : entry == null ? null
                : EakteExports.document(entry.name(), entry.contentType()) ? ANNOTATE_DOCUMENT
                : EakteExports.mail(entry) ? ANNOTATE_MAIL : null;
        if (label != null) {
            javax.swing.JMenuItem item = new javax.swing.JMenuItem(label);
            item.setToolTipText(ANNOTATE_KINDS);
            item.addActionListener(e -> annotateSelected());
            menu.add(item);
        }
        if (choosable(node) && extraction.canFile()) {
            // Paket 4b2: öffnet die Extraktion auf der Seite „Rechtsquelle“ mit dem Steckbrief; abgelegt wird dort.
            javax.swing.JMenuItem legal = new javax.swing.JMenuItem(FILE_AS_LEGAL_SOURCE);
            legal.addActionListener(e -> fileAsLegalSource(path));
            menu.add(legal);
        }
        addLinkItems(menu);
        // Zuletzt „In neuem Reiter öffnen“ (ADR 0056 §4): ein angepinnter Reiter, der nie überschrieben wird.
        String tabKey = tabKey(node);
        if (tabKey != null) {
            if (menu.getComponentCount() > 0) {
                menu.addSeparator();
            }
            javax.swing.JMenuItem newTab = new javax.swing.JMenuItem(DeckContentTabs.OPEN_IN_NEW_TAB);
            newTab.addActionListener(e -> {
                openedInNewTab = true;
                docTabs.openPinned(tabKey, tabTitle(node));
            });
            menu.add(newTab);
        }
        return menu;
    }

    /**
     * Links die Reiter „Ordner“ und „Gliederung“ (Angelo 24.11.: die Gliederung steht in der Seitenleiste, nie neben
     * dem Text). Sie stehen als Symbole in der Knopfleiste auf dem Trenner und lassen sich als Kugeln herausziehen
     * (Angelo 28.11.2026); die Ordner sind die Leiste selbst und bleiben in ihr.
     */
    private JComponent leftPane() {
        outlineList.setOpaque(false);
        outlineList.setFont(Comic.regular(13f));
        outlineList.getAccessibleContext().setAccessibleName("Gliederung des Dokuments");
        outlineList.setCellRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index,
                                                          boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof AttachmentViewerPanel.Heading heading) {
                    setText(heading.text());
                    setBorder(BorderFactory.createEmptyBorder(3, 6 + 16 * (heading.level() - 1), 3, 6));
                    setFont(Comic.regular(13f).deriveFont(heading.level() == 1 ? java.awt.Font.BOLD : java.awt.Font.PLAIN));
                }
                if (!selected) {
                    setOpaque(false);
                }
                return this;
            }
        });
        outlineList.addListSelectionListener(event -> {
            AttachmentViewerPanel.Heading heading = outlineList.getSelectedValue();
            if (!event.getValueIsAdjusting() && heading != null && viewer != null) {
                viewToggle.select(PREVIEW);
                viewer.showHeading(heading);
            }
        });
        outlineEmpty.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        JPanel outline = new JPanel(new BorderLayout());
        outline.setOpaque(false);
        outline.add(Comic.scroll(outlineList), BorderLayout.CENTER);
        outline.add(outlineEmpty, BorderLayout.NORTH);
        refreshOutline();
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
        collapseAll.addActionListener(e -> {
            for (int row = tree.getRowCount() - 1; row > 0; row--) {
                tree.collapseRow(row);
            }
        });
        leftCards.card(new com.aresstack.spaceharvester.app.ui.controls.SideViews.View(FOLDERS, FilesIcons.folder(),
                        "Ordner: die Mappen der E-Akte", true),
                new com.aresstack.spaceharvester.app.ui.controls.SideHead("E-Akte", filter), Comic.scroll(tree));
        leftCards.card(new com.aresstack.spaceharvester.app.ui.controls.SideViews.View(OUTLINE,
                        com.aresstack.spaceharvester.app.ui.deck.editor.EditorIcons.outline(),
                        "Gliederung: die Überschriften des gezeigten Dokuments", false),
                new com.aresstack.spaceharvester.app.ui.controls.SideHead(OUTLINE, null), outline);
        // Überall eine Favoriten-Perle (Angelo 28.11.2026), hier die mit dem Stern gemerkten Mappen und Dokumente.
        leftCards.card(new com.aresstack.spaceharvester.app.ui.controls.SideViews.View(FAVORITES, Glyph.STAR,
                        "Favoriten: gemerkte Mappen und Dokumente (Stern im Baum)", false),
                new com.aresstack.spaceharvester.app.ui.controls.SideHead(FAVORITES, null), favoritesList);
        favorites.onChange(favoritesChanged);
        showFavorites();
        // Die Knöpfe links in der Fußleiste gehören zu den Ordnern.
        JPanel folderTools = com.aresstack.spaceharvester.app.ui.controls.SideFoot.buttons(collapseAll);
        leftCards.onShown(() -> folderTools.setVisible(FOLDERS.equals(leftCards.shown())));
        leftCards.foot(new com.aresstack.spaceharvester.app.ui.controls.SideFoot(folderTools, null, null));
        return leftCards;
    }

    /** Filtert die Dokumente aller gelesenen Mappen nach dem Titel; aufgeklappte Mappen bleiben aufgeklappt. */
    private void applyFilter() {
        java.util.List<TreePath> open = new ArrayList<>();
        java.util.Enumeration<TreePath> expanded = tree.getExpandedDescendants(new TreePath(root));
        if (expanded != null) {
            expanded.asIterator().forEachRemaining(open::add);
        }
        TreePath chosen = tree.getSelectionPath();
        java.util.Enumeration<javax.swing.tree.TreeNode> nodes = root.depthFirstEnumeration();
        List<Folder> folders = new ArrayList<>();
        nodes.asIterator().forEachRemaining(node -> {
            if (node instanceof Folder folder && folder.href != null && listing.containsKey(folder.href)) {
                folders.add(folder);
            }
        });
        for (Folder folder : folders) {
            folder.fill(listing.get(folder.href), this::matches);
            treeModel.nodeStructureChanged(folder);
        }
        open.forEach(tree::expandPath);
        if (chosen != null && chosen.getLastPathComponent() instanceof Folder) {
            tree.setSelectionPath(chosen);
        }
    }

    /** Für Tests: die Namen der Knoten, die der Baum gerade zeigt. */
    List<String> visibleNames() {
        List<String> names = new ArrayList<>();
        for (int row = 0; row < tree.getRowCount(); row++) {
            names.add(String.valueOf(tree.getPathForRow(row).getLastPathComponent()));
        }
        return names;
    }

    /** Ob ein Dokument zum Filter passt (ohne Groß/klein). */
    private boolean matches(EakteEntry entry) {
        String needle = filter.getText().strip().toLowerCase(Locale.GERMANY);
        return needle.isEmpty() || entry.name().toLowerCase(Locale.GERMANY).contains(needle);
    }

    /** Überschriften des gezeigten Dokuments in die Gliederung; ohne sagt sie, warum sie leer ist. */
    private void refreshOutline() {
        java.util.List<AttachmentViewerPanel.Heading> headings = viewer == null ? List.of() : viewer.headings();
        outlineModel.clear();
        headings.forEach(outlineModel::addElement);
        outlineEmpty.setText(headings.isEmpty() ? viewer == null ? "Kein Dokument gezeigt"
                : "Keine Überschriften (Word-Formatvorlagen „Überschrift 1–3“)" : "");
        outlineEmpty.setVisible(headings.isEmpty());
    }

    /** Die Reiter „Ordner“ und „Gliederung“ der Seitenleiste. */
    com.aresstack.spaceharvester.app.ui.controls.SideCards leftCards() {
        return leftCards;
    }

    /** Die Überschriften, wie die Gliederung sie zeigt. */
    List<AttachmentViewerPanel.Heading> outline() {
        return java.util.Collections.list(outlineModel.elements());
    }

    /**
     * Klick auf eine Fundstelle der Extraktion: zeigt das Dokument, springt zur Stelle und markiert sie (Angelo
     * 24.11.2026). Zuerst in der Vorschau (PDF-Seite, Word-Dokument); findet sie sich dort nicht, etwa ohne wörtlichen
     * Auszug, in der Textansicht über Auszug oder Zeichenbereich. Sonst sagt die Statuszeile, dass sie fehlt.
     */
    void showSource(SourceReference source) {
        if (viewer != null && viewerShows) {
            viewToggle.select(PREVIEW);
            final AttachmentViewerPanel asked = viewer;
            viewer.showPassage(source.excerpt(), found -> {
                if (!found && asked == viewer) {
                    showSourceInText(source);
                }
            });
            return;
        }
        showSourceInText(source);
    }

    private void showSourceInText(SourceReference source) {
        if (shownEditor == null) {
            return;
        }
        viewToggle.select(TEXT);
        if (!shownEditor.showPassage(source.excerpt(), source.start(), source.end())) {
            report(new StatusNote("Fundstelle im Dokument nicht gefunden"
                    + (source.excerpt().isEmpty() ? "" : ": „" + source.excerpt() + "“"),
                    StatusNote.Tone.WARNING, null, null));
        }
    }

    /** Der Editor der Textansicht; {@code null} ohne. Für Tests. */
    DocumentEditor shownEditor() {
        return shownEditor;
    }

    /** Für Tests: den gezeigten Viewer. */
    AttachmentViewerPanel viewer() {
        return viewer;
    }

    /** Der Umschalter „Vorschau | Text | Extraktion“ in der Leiste mit der Lupe ({@link #footTools()}). */
    JComponent viewToggle() {
        return viewToggle;
    }

    /** Die Extraktionsansicht dieser Sitzung (später schließt der Bereich hier die Analyse an). */
    ExtractionView extraction() {
        return extraction;
    }

    /** Die Dokumentreferenz der Extraktion: {@code DAV:href} plus ETag, nie der Name. */
    static DocumentRef documentRef(EakteEntry entry) {
        return new DocumentRef(ORIGIN, entry.href(), entry.etag());
    }

    private boolean extractionShown() {
        return shownPreview != null && EXTRACTION.equals(viewToggle.selected());
    }

    /** Zeigt im Vorschaubereich die gewählte Sicht des gezeigten Dokuments. */
    private void showView() {
        if (PREVIEW.equals(viewToggle.selected()) && shownHref != null && shownHref.equals(recognizedHref)) {
            // Erkannter Text liegt vor: die Vorschau zeigt jetzt die Kopie mit Textebene (durchsuchbares PDF).
            recognizedHref = null;
            previewSelected();
            return;
        }
        boolean extracting = extractionShown();
        extraction.actions().setVisible(shownPreview != null);
        if (EXPORTS.equals(viewToggle.selected())) {
            // „Exporte“ gehört zur ganzen E-Akte, nicht zum gezeigten Dokument: auch ohne Dokument zu sehen.
            previewCards.show(previewStage, EXPORTS_CARD);
            return;
        }
        if (shownPreview == null) {
            previewCards.show(previewStage, NO_PREVIEW);
            return;
        }
        previewCards.show(previewStage, extracting ? EXTRACTION_CARD
                : TEXT.equals(viewToggle.selected()) || viewer == null ? shownPreview.location() : VIEWER_CARD);
        if (extracting) {
            report(extraction.currentStatus());
        }
    }

    JComponent footTools() {
        return footTools;
    }

    void onStatus(Consumer<StatusNote> observer) {
        status = observer;
    }

    StatusNote status() {
        return current;
    }

    /** Liest die Wurzel, sobald die Sitzung angemeldet ist (einmal). */
    void connected() {
        if (root.href == null) {
            session.rootHref().ifPresent(href -> {
                root.href = href;
                tree.setSelectionPath(new TreePath(root));
            });
        }
    }

    /** Inhalt der gewählten Mappe (bzw. der Mappe des gewählten Dokuments), wie der Baum ihn zeigt. */
    List<EakteEntry> entries() {
        Folder chosen = chosenFolder();
        return chosen == null || chosen.href == null ? List.of() : listing.getOrDefault(chosen.href, List.of());
    }

    /** {@code DAV:href} der gewählten Mappe. */
    String folder() {
        Folder chosen = chosenFolder();
        return chosen == null ? null : chosen.href;
    }

    /** Wählt die Mappe mit diesem {@code DAV:href} unter der gewählten oder die Wurzel. */
    void show(String href) {
        Folder parent = chosenFolder();
        Folder target = href.equals(root.href) ? root : parent == null ? null : parent.child(href);
        if (target != null) {
            TreePath path = new TreePath(target.getPath());
            tree.expandPath(path.getParentPath());
            tree.setSelectionPath(path);
            tree.scrollPathToVisible(path);
        }
    }

    /** Wählt den Eintrag mit diesem {@code DAV:href} in der gewählten Mappe im Baum. */
    void selectEntry(String href) {
        Folder chosen = chosenFolder();
        DefaultMutableTreeNode node = chosen == null ? null : chosen.node(href);
        if (node != null) {
            TreePath path = new TreePath(node.getPath());
            tree.setSelectionPath(path);
            tree.scrollPathToVisible(path);
        }
    }

    /** Maustaste Zurück: die vorher gewählte Mappe oder das vorher gewählte Dokument. */
    void navigateBack() {
        if (docTabs.back()) {
            return; // ein gerade per „In neuem Reiter öffnen“ geöffneter Reiter schließt (Angelo 02.12.2026)
        }
        revisit(visits.back());
    }

    /** Maustaste Vor. */
    void navigateForward() {
        revisit(visits.forward());
    }

    private void revisit(java.util.Optional<TreePath> target) {
        // Ein Eintrag, den „Aktualisieren“ inzwischen ersetzt hat, steht nicht mehr im Baum und wird übergangen.
        target.filter(path -> ((DefaultMutableTreeNode) path.getLastPathComponent()).getRoot() == root)
                .ifPresent(path -> {
                    revisiting = true;
                    try {
                        tree.expandPath(path.getParentPath());
                        tree.setSelectionPath(path);
                        tree.scrollPathToVisible(path);
                    } finally {
                        revisiting = false;
                    }
                });
    }

    /** Zur übergeordneten Mappe. */
    void up() {
        Folder chosen = chosenFolder();
        if (chosen != null && chosen.getParent() instanceof Folder parent) {
            tree.setSelectionPath(new TreePath(parent.getPath()));
        }
    }

    /** Aktualisieren: die gewählte Mappe neu lesen. */
    void reload() {
        Folder chosen = chosenFolder();
        if (chosen == null) {
            connected();
            return;
        }
        listing.remove(chosen.href);
        load(chosen);
    }

    /** Eingabe: Mappe auf-/zuklappen, Dokument (neu) zeigen. */
    void openSelected() {
        TreePath path = tree.getSelectionPath();
        if (path == null) {
            return;
        }
        if (path.getLastPathComponent() instanceof Doc || path.getLastPathComponent() instanceof Part) {
            previewSelected();
        } else if (tree.isExpanded(path)) {
            tree.collapsePath(path);
        } else {
            tree.expandPath(path);
        }
    }

    /** Ein Dokument im Baum gewählt: rechts zeigen; eine Mappe: lesen. */
    private void selectionChanged() {
        if (restoring) {
            return;
        }
        TreePath path = tree.getSelectionPath();
        if (path != null && !revisiting) {
            visits.add(path);
        }
        // Ein Reiter kommt nach vorn: Seine Sicht gilt, auch „Exporte“.
        boolean restoringTab = tabSwitching || pendingTab != null;
        if (!popupSelecting) {
            chooseTab();
        }
        if (!revealing) {
            navigation++; // eigene Wahl im Baum: ein noch laufender Favorit springt nicht mehr dazwischen
        }
        if (selected() != null) {
            if (!popupSelecting && !restoringTab && EXPORTS.equals(viewToggle.selected())) {
                // Ein Dokument im Baum gewählt, während „Exporte“ zu sehen ist: Es soll rechts erscheinen.
                viewToggle.select(PREVIEW);
                showView();
            }
            previewDelay.restart();
        } else {
            previewDelay.stop();
            if (folderChosenNow()) {
                // Jeder Knoten hat seine eigene Seite (Angelo 04.12.2026): Eine Mappe hat noch keinen Inhalt, also
                // die leere Seite statt der Vorschau des zuvor gewählten Dokuments. Eine Auswahl, die beim Umbau des
                // Baums nur kurz wegfällt (kein Pfad), lässt die Vorschau stehen.
                dropPreview();
            }
            folderChosen();
        }
    }

    /** Der Knoten im Baum ist gewählt: Er steht in seinem Reiter oder im wiederverwendbaren (ADR 0056 §4). */
    private void chooseTab() {
        if (tabSwitching || disposed) {
            return;
        }
        TreePath path = tree.getSelectionPath();
        Object node = path == null ? null : path.getLastPathComponent();
        String key = tabKey(node);
        if (key == null) {
            return;
        }
        if (pendingTab != null) {
            int part = pendingTab.indexOf(PART);
            if (part > 0 && key.equals(pendingTab.substring(0, part))) {
                return; // die E-Mail auf dem Weg zu ihrer Anlage: kein eigener Reiter
            }
            pendingTab = null;
        }
        docTabs.chosen(key, tabTitle(node));
    }

    /** Der Schlüssel eines Knotens für die Reiter: sein {@code DAV:href}; {@code null} ohne (Wurzel vor der Anmeldung). */
    private static String tabKey(Object node) {
        if (node instanceof Folder folder) {
            return folder.href;
        }
        if (node instanceof Doc doc) {
            return doc.entry.href();
        }
        return node instanceof Part part ? part.entry.href() : null;
    }

    private static String tabTitle(Object node) {
        if (node instanceof Folder folder) {
            return label(folder);
        }
        if (node instanceof Doc doc) {
            return doc.entry.name();
        }
        return node instanceof Part part ? part.entry.name() : "";
    }

    /**
     * Ein Reiter kommt nach vorn: seine Sicht, dann der Knoten auf dem Weg, den der Baum schon nimmt. Steht er nicht mehr
     * im Baum (neu gelesen), sucht ihn der Weg der Favoriten.
     */
    private void showTab(String key, String title, String view) {
        pendingTab = null; // ein anderer Reiter kommt nach vorn: ein noch gesuchter gilt nicht mehr
        tabSwitching = true;
        try {
            if (view != null && viewToggle.names().contains(view) && !view.equals(viewToggle.selected())) {
                viewToggle.select(view);
            }
            DefaultMutableTreeNode node = nodeOf(key);
            if (node != null) {
                choose(node);
                return;
            }
        } finally {
            tabSwitching = false;
        }
        // Nicht mehr im Baum (neu gelesen): über den Weg der Favoriten; eine Anlage über ihre E-Mail, deren Anlagen
        // erst beim Zeigen wieder im Baum stehen (mailShown wählt sie dann).
        pendingTab = key;
        int part = key.indexOf(PART);
        reveal(part > 0 ? key.substring(0, part) : key, title);
    }

    /** Ein leerer Reiter vorn oder keiner: keine Auswahl im Baum, die leere Seite. */
    private void emptyTab() {
        pendingTab = null;
        tabSwitching = true;
        try {
            previewDelay.stop();
            tree.clearSelection();
            dropPreview();
        } finally {
            tabSwitching = false;
        }
    }

    /** Der Knoten (Mappe, Dokument, Anlage) mit diesem {@code DAV:href} im Baum, sonst {@code null}. */
    private DefaultMutableTreeNode nodeOf(String href) {
        java.util.Enumeration<javax.swing.tree.TreeNode> all = root.depthFirstEnumeration();
        while (all.hasMoreElements()) {
            if (all.nextElement() instanceof DefaultMutableTreeNode node && href.equals(tabKey(node))) {
                return node;
            }
        }
        return null;
    }

    /** Für Tests: der Reiter, dessen Knoten gerade erst gesucht wird; {@code null} ohne. */
    String pendingTab() {
        return pendingTab;
    }

    /** Für Tests: die Dokumentreiter. */
    DeckContentTabs docTabs() {
        return docTabs;
    }

    private void folderChosen() {
        Folder chosen = chosenFolder();
        if (chosen == null || chosen.href == null) {
            return;
        }
        List<EakteEntry> known = listing.get(chosen.href);
        if (known != null) {
            showEntries(chosen, known);
        } else {
            load(chosen);
        }
    }

    /** Liest eine Mappe ({@code Depth: 1}) außerhalb des EDT; Mappen kommen in den Baum, alles in die Tabelle. */
    private void load(Folder folder) {
        if (folder.href == null || folder.loading) {
            return;
        }
        folder.loading = true;
        folder.error = null;
        treeModel.nodeChanged(folder);
        if (folder == chosenFolder()) {
            report(StatusNote.plain("Lese " + label(folder) + " …"));
        }
        session.list(folder.href).whenComplete((entries, error) -> SwingUtilities.invokeLater(() -> {
            folder.loading = false;
            List<Runnable> waiting = afterLoad.remove(folder);
            if (error != null) {
                folder.error = EakteSessions.describe(error);
                treeModel.nodeChanged(folder);
                if (folder == chosenFolder() || waiting != null) {
                    report(new StatusNote(label(folder) + ": " + folder.error, StatusNote.Tone.ERROR, null, null));
                }
                return;
            }
            List<EakteEntry> sorted = entries.stream().sorted(ORDER).toList();
            listing.put(folder.href, sorted);
            // Ein Strukturwechsel nimmt dem Baum die Auswahl (an der Wurzel ganz): danach wiederherstellen.
            TreePath chosenPath = tree.getSelectionPath();
            folder.fill(sorted, this::matches);
            treeModel.nodeStructureChanged(folder);
            if (chosenPath != null && chosenPath.getLastPathComponent() instanceof DefaultMutableTreeNode still
                    && (still == folder || still.isNodeAncestor(folder))) {
                boolean before = revealing;
                revealing = true; // die Auswahl kommt nur wieder, das ist keine neue Navigation
                try {
                    tree.setSelectionPath(chosenPath);
                } finally {
                    revealing = before;
                }
            }
            if (folder == chosenFolder()) {
                tree.expandPath(new TreePath(folder.getPath()));
                showEntries(folder, sorted);
            }
            if (waiting != null && !disposed) {
                waiting.forEach(Runnable::run);
            }
        }));
    }

    private void showEntries(Folder folder, List<EakteEntry> entries) {
        long folders = entries.stream().filter(EakteEntry::folder).count();
        long documents = entries.size() - folders;
        String content = entries.isEmpty() ? "leer"
                : folders + (folders == 1 ? " Mappe, " : " Mappen, ") + documents
                + (documents == 1 ? " Dokument" : " Dokumente");
        report(StatusNote.plain(session.profile().label() + " › " + label(folder) + " · " + content + " · "
                + READ_ONLY));
    }

    // ---- Dokumente ------------------------------------------------------------------------------------------------

    /** Vorschau mit den Viewern der App; es gibt immer nur eine, die vorige und ihre Kopie verschwinden. */
    /**
     * Nach der Wahl im Baum: zeigen, aber nicht dasselbe Dokument noch einmal holen (die Auswahl kommt auch nach einem
     * Umbau des Baums wieder, etwa wenn die Anlagen einer E-Mail erscheinen).
     */
    private void previewChosen() {
        EakteEntry entry = selected();
        if (entry != null && shownPreview != null && entry.href().equals(shownHref)) {
            partsListed(entry); // schon gezeigt: ein gesuchter Anlagen-Reiter findet seine Anlage trotzdem
            return;
        }
        previewSelected();
    }

    void previewSelected() {
        EakteEntry entry = document();
        if (entry == null) {
            return;
        }
        fetchToTemp(entry).thenAccept(file -> SwingUtilities.invokeLater(() -> {
            if (folderChosenNow()) {
                return; // inzwischen eine Mappe gewählt: ihre leere Seite bleibt, die späte Vorschau kommt nicht
            }
            EakteEntry now = selected();
            if (now == null || !now.href().equals(entry.href())) {
                return; // inzwischen anderes gewählt oder ein leerer Reiter vorn: die späte Vorschau kommt nicht
            }
            showPreview(entry, file);
        }));
    }

    /** Ob im Baum gerade eine Mappe gewählt ist (sie hat ihre eigene, leere Seite). */
    private boolean folderChosenNow() {
        TreePath path = tree.getSelectionPath();
        return path != null && path.getLastPathComponent() instanceof Folder;
    }

    /**
     * Das gezeigte Dokument, zu dem der Text-Reiter gerade Text erkannt hat, den die Vorschau noch nicht zeigt; beim
     * nächsten Wechsel zur Vorschau baut sie ihn ein.
     */
    private String recognizedHref;

    private void showPreview(EakteEntry entry, Path file) {
        dropPreview();
        EditorSession opened = editors.open(preview, file.toString(), entry.name());
        previewFiles.put(opened, file);
        shownPreview = opened;
        shownHref = entry.href();
        DocumentEditor editor = new DocumentEditor(opened);
        shownEditor = editor;
        viewerShows = DeckFileViewer.shows(entry.name());
        editor.readOnlyView(); // ganze Fläche fürs Dokument; gesucht wird nur mit der Lupe des Deck
        // Der Text-Reiter kümmert sich um die Texterkennung von PDFs ohne Textebene (Angelo 03.12.2026). Die Vorschau
        // baut den erkannten Text erst ein, wenn wieder zu ihr gewechselt wird, und nur wenn er da ist (Angelo
        // 04.12.2026: durchsuchbares PDF; das Öffnen der Vorschau allein erkennt nichts).
        previewStage.add(new TextRecognitionPane(editor, file, entry.name(), ORIGIN, entry.href(), "E-Akte", opened)
                .onRecognized(() -> {
                    if (entry.href().equals(shownHref)) {
                        recognizedHref = entry.href();
                        if (PREVIEW.equals(viewToggle.selected())) {
                            showView();
                        }
                    }
                }), opened.location());
        // Gemeinsamer Viewer für lokale Dateien im Deck (wie im Bereich Dateien); Umschalter unten in der Leiste
        DeckFileViewer fileViewer = new DeckFileViewer(TextRecognitionPane.viewable(file, entry.name()),
                entry.name(), null);
        viewer = fileViewer.viewer();
        viewer.detachFooter(); // Speichern/Öffnen stehen schon in der Fußleiste des Deck
        viewer.onHeadings(this::refreshOutline);
        if (!entry.href().contains(PART)) {
            // Eine E-Mail: ihre Anlagen kommen als Unterknoten in den Baum, ein Klick auf eine Anlage wählt ihn
            // (Angelo 24.11.2026: der Erlass steckt als PDF in der archivierten E-Mail).
            viewer.onMail(() -> mailShown(entry));
            viewer.onMailAttachment(attachment -> selectPart(entry, attachment.index()));
        }
        previewStage.add(fileViewer, VIEWER_CARD);
        partsListed(entry);
        if (!DeckFileViewer.shows(entry.name()) && PREVIEW.equals(viewToggle.selected())) {
            viewToggle.select(TEXT); // etwa Outlook-Nachrichten: dafür hat der Viewer keine Vorschau, der Text schon
        }
        extraction.show(documentRef(entry));
        viewToggle.setVisible(true);
        showView();
        if (!extractionShown()) {
            report(StatusNote.plain("Vorschau: „" + entry.name() + "“ · " + READ_ONLY));
        }
    }

    /** Hängt die Anlagen der gezeigten E-Mail als Unterknoten an ihren Knoten im Baum. */
    private void mailShown(EakteEntry mail) {
        Doc doc = docNode(mail.href());
        if (doc == null || viewer == null || viewer.mail().isEmpty()) {
            return;
        }
        addParts(doc, viewer.mail().get().attachments());
        pendingPart(mail);
    }

    /** Stehen die Anlagen der E-Mail {@code mail} schon im Baum, nicht erst auf ihr Lesen warten. */
    private void partsListed(EakteEntry mail) {
        Doc doc = docNode(mail.href());
        if (doc != null && doc.getChildCount() > 0) {
            pendingPart(mail);
        }
    }

    /**
     * Die Anlagen der E-Mail {@code mail} stehen im Baum: Wird gerade der Reiter einer ihrer Anlagen gesucht, zeigt er
     * die Anlage; gibt es sie nicht mehr, bleibt die E-Mail, und ein eigener Klick auf sie zählt wieder.
     */
    private void pendingPart(EakteEntry mail) {
        if (pendingTab == null || !pendingTab.startsWith(mail.href() + PART)) {
            return;
        }
        DefaultMutableTreeNode part = nodeOf(pendingTab);
        if (part != null) {
            choose(part); // der Reiter der Anlage zeigt die Anlage, nicht ihre E-Mail
        } else {
            pendingTab = null;
        }
    }

    /** Die Anlagen einer E-Mail als Unterknoten ihres Knotens; beide Bäume (Seitenleiste, Auswahl) sehen sie. */
    private void addParts(Doc doc, List<com.aresstack.spaceharvester.app.ui.content.viewer.MailMessage.Attachment>
            attachments) {
        if (doc.getChildCount() > 0 || attachments.isEmpty()) {
            return;
        }
        EakteEntry mail = doc.entry;
        TreePath chosen = tree.getSelectionPath();
        for (var attachment : attachments) {
            EakteEntry part = new EakteEntry(attachment.name(), mail.href() + PART + attachment.index(), false,
                    attachment.data().length, mail.modified(), attachment.mediaType(), mail.created(), mail.etag(),
                    mail.objectAddress());
            parts.put(part.href(), attachment.data());
            doc.add(new Part(part));
        }
        restoring = true;
        try {
            treeModel.nodeStructureChanged(doc);
            if (chosen != null) {
                tree.setSelectionPath(chosen);
            }
        } finally {
            restoring = false;
        }
        tree.expandPath(new TreePath(doc.getPath()));
    }

    /** Wählt die Anlage {@code index} der E-Mail {@code mail} im Baum; sie erscheint dann rechts. */
    private void selectPart(EakteEntry mail, int index) {
        Doc doc = docNode(mail.href());
        if (doc == null) {
            return;
        }
        String href = mail.href() + PART + index;
        for (int i = 0; i < doc.getChildCount(); i++) {
            if (doc.getChildAt(i) instanceof Part part && part.entry.href().equals(href)) {
                TreePath path = new TreePath(part.getPath());
                tree.setSelectionPath(path);
                tree.scrollPathToVisible(path);
                return;
            }
        }
    }

    /** Der Knoten des Dokuments {@code href} im Baum, sonst {@code null}. */
    // ---- Rechtsquelle ablegen (Paket 4b2) ---------------------------------------------------------------------------

    /** Wählbar als Rechtsquelle sind Dokumente und Anlagen von E-Mails, keine Mappen und keine E-Mails selbst. */
    static boolean choosable(Object node) {
        return node instanceof Part || node instanceof Doc doc && !EakteExports.mail(doc.entry);
    }

    /**
     * Der eine Weg zum Steckbrief, aus dem Kontextmenü und aus der Auswahl: die Unterlage im Baum zeigen und die
     * Extraktion auf der Seite „Rechtsquelle“ öffnen. Abgelegt wird erst dort, mit dem Hauptknopf.
     */
    void fileAsLegalSource(TreePath path) {
        if (path == null || !choosable(path.getLastPathComponent())) {
            return;
        }
        EakteEntry entry = path.getLastPathComponent() instanceof Part part ? part.entry
                : ((Doc) path.getLastPathComponent()).entry;
        tree.setSelectionPath(path);
        tree.scrollPathToVisible(path);
        extraction.wantLegalSource(documentRef(entry));
        viewToggle.select(EXTRACTION);
    }

    /**
     * „Ablegen…“ → „Aus der E-Akte…“: eine Auswahl mit demselben Baum der Akte (dieselben Knoten, dieselbe Sitzung,
     * dieselben Meldungen). Gelesene Mappen stehen schon da, ungelesene laden beim Aufklappen; eine gewählte E-Mail
     * lädt ihre Anlagen (der Klick). Danach weiter wie über das Kontextmenü.
     */
    void pickLegalSource() {
        javax.swing.JTextArea note = Comic.hint(" ");
        var picker = pickerTree(note::setText);
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setOpaque(false);
        body.add(Comic.scroll(picker), BorderLayout.CENTER);
        body.add(note, BorderLayout.SOUTH);
        boolean chosen = com.aresstack.spaceharvester.app.ui.Dialogs.formOverlaySized(this, PICK_TITLE, body,
                PICK_ACTION, PICK_SIZE_KEY, PICK_SHARE, accept -> {
                    Runnable update = () -> {
                        TreePath path = picker.getSelectionPath();
                        Object node = path == null ? null : path.getLastPathComponent();
                        accept.setEnabled(choosable(node));
                        accept.setToolTipText(choosable(node) ? PICK_TIP
                                : node instanceof Doc ? PICK_ATTACHMENT : PICK_DOCUMENT);
                    };
                    update.run();
                    picker.addTreeSelectionListener(event -> update.run());
                }, true);
        TreePath path = picker.getSelectionPath();
        // Die Auswahl hängt danach nicht mehr am Modell der Seitenleiste.
        picker.setModel(new DefaultTreeModel(new DefaultMutableTreeNode()));
        if (chosen) {
            fileAsLegalSource(path);
        }
    }

    /**
     * Der Baum der Auswahl: dasselbe Modell und dieselben Knoten wie die Seitenleiste, derselbe Renderer, Mappen laden
     * beim Aufklappen; eine gewählte E-Mail lädt ihre Anlagen. {@code say} bekommt die Meldungen der E-Akte.
     */
    com.aresstack.spaceharvester.app.ui.controls.NavigationTree pickerTree(Consumer<String> say) {
        var picker = new com.aresstack.spaceharvester.app.ui.controls.NavigationTree(treeModel, PICK_TITLE);
        picker.setRootVisible(true);
        picker.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        picker.setCellRenderer(new FolderRenderer());
        picker.onExpand(path -> {
            if (path.getLastPathComponent() instanceof Folder folder && !folder.loaded) {
                load(folder);
            }
        });
        picker.expandPath(new TreePath(root));
        // Offen beim Vorgang des Dokuments, aus dem man kommt (UX-Manager 03.12.2026); der ganze Baum bleibt sichtbar,
        // die Genehmigung kann in einem anderen Vorgang liegen.
        TreePath shown = tree.getSelectionPath();
        if (shown != null) {
            picker.expandPath(shown.getParentPath());
            SwingUtilities.invokeLater(() -> picker.scrollPathToVisible(shown));
        }
        picker.addTreeSelectionListener(event -> {
            TreePath path = event.getNewLeadSelectionPath();
            if (path != null && path.getLastPathComponent() instanceof Doc mail && EakteExports.mail(mail.entry)
                    && mail.getChildCount() == 0) {
                loadParts(mail, say, () -> picker.expandPath(path));
            }
        });
        return picker;
    }

    /** Liest eine E-Mail (Mappe, dann Inhalt, wie beim Export) außerhalb des EDT und hängt ihre Anlagen an. */
    private void loadParts(Doc doc, Consumer<String> say, Runnable done) {
        EakteEntry mail = doc.entry;
        say.accept(loading(mail));
        com.aresstack.spaceharvester.app.ui.Background.run(() -> {
            EakteDocumentContent.Current current = EakteDocumentContent.current(session, mail.href(), mail.etag())
                    .orElseThrow(() -> new IOException(EakteDocumentContent.NOT_FOUND));
            return com.aresstack.spaceharvester.app.ui.content.viewer.MailMessage.read(mail.name(),
                    current.bytes()).attachments();
        }, attachments -> {
            addParts(doc, attachments);
            say.accept(" ");
            done.run();
        }, failure -> say.accept("„" + mail.name() + "“: " + EakteSessions.describe(failure)));
    }

    /** Für Tests: der Baum der Seitenleiste. */
    JTree tree() {
        return tree;
    }

    /** Für Tests: der Weg zu einem Dokument oder einer Anlage im Baum, sonst {@code null}. */
    TreePath pathOf(String href) {
        java.util.Enumeration<javax.swing.tree.TreeNode> all = root.depthFirstEnumeration();
        while (all.hasMoreElements()) {
            javax.swing.tree.TreeNode node = all.nextElement();
            if (node instanceof Doc doc && doc.entry.href().equals(href)
                    || node instanceof Part part && part.entry.href().equals(href)) {
                return new TreePath(((DefaultMutableTreeNode) node).getPath());
            }
        }
        return null;
    }

    /** Die Meldung, während ein Dokument vom Server kommt. */
    private static String loading(EakteEntry entry) {
        return "Lade „" + entry.name() + "“ …";
    }

    private Doc docNode(String href) {
        java.util.Enumeration<javax.swing.tree.TreeNode> all = root.depthFirstEnumeration();
        while (all.hasMoreElements()) {
            if (all.nextElement() instanceof Doc doc && doc.entry.href().equals(href)) {
                return doc;
            }
        }
        return null;
    }

    private void dropPreview() {
        if (shownPreview == null) {
            return;
        }
        EditorSession old = shownPreview;
        shownPreview = null;
        shownHref = null;
        shownEditor = null;
        for (Component component : previewStage.getComponents()) {
            if (component instanceof DocumentEditor || component instanceof DeckFileViewer
                    || component instanceof TextRecognitionPane) {
                previewStage.remove(component);
            }
        }
        if (viewer != null) {
            viewer.close();
            viewer = null;
            refreshOutline();
        }
        extraction.show(null);
        showView();
        editors.close(old);
        deleteQuietly(previewFiles.remove(old));
    }

    /** Öffnen mit dem zugehörigen Programm über eine Kopie im temporären Ordner dieser Sitzung. */
    void openExternally() {
        EakteEntry entry = document();
        if (entry == null) {
            return;
        }
        fetchToTemp(entry).thenAccept(file -> {
            try {
                java.awt.Desktop.getDesktop().open(file.toFile());
            } catch (IOException | RuntimeException e) {
                SwingUtilities.invokeLater(() -> report(new StatusNote("„" + entry.name() + "“ lässt sich nicht "
                        + "öffnen: " + EakteSessions.describe(e) + " – „Vorschau“ oder „Speichern unter“ geht",
                        StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    /** „Speichern unter“: gestreamt in eine Teildatei daneben, erst am Ende an den Platz; bei Fehler weg. */
    void saveSelected() {
        EakteEntry entry = document();
        if (entry == null) {
            return;
        }
        saveTarget.apply(safeName(entry.name())).ifPresent(target -> fetch(entry, target)
                .thenAccept(path -> SwingUtilities.invokeLater(() -> report(StatusNote.plain("Gespeichert: " + path)))));
    }

    private Optional<Path> chooseTarget(String name) {
        JFileChooser chooser = SaveChooser.create(name);
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return Optional.empty();
        }
        Path target = chooser.getSelectedFile().toPath();
        if (Files.exists(target) && !com.aresstack.spaceharvester.app.ui.Dialogs.confirm(this, "Speichern unter",
                "„" + target.getFileName() + "“ gibt es schon. Wirklich überschreiben?")) {
            return Optional.empty();
        }
        return Optional.of(target);
    }

    private CompletableFuture<Path> fetchToTemp(EakteEntry entry) {
        if (disposed) {
            return new CompletableFuture<>();
        }
        try {
            if (temp == null) {
                temp = Files.createTempDirectory("space-harvester-eakte-");
                temp.toFile().deleteOnExit();
            }
            // Eigener Unterordner je Abruf: gleiche Namen in verschiedenen Mappen stören sich nicht.
            Path folder = Files.createTempDirectory(temp, "d");
            folder.toFile().deleteOnExit();
            Path file = folder.resolve(safeName(entry.name()));
            file.toFile().deleteOnExit();
            Path root = temp;
            CompletableFuture<Path> fetched = new CompletableFuture<>();
            fetch(entry, file).thenAccept(path -> SwingUtilities.invokeLater(() -> {
                if (disposed) { // Reiter inzwischen zu: die späte Kopie nicht liegen lassen
                    deleteQuietly(path);
                    deleteQuietly(folder);
                    deleteQuietly(root);
                } else {
                    fetched.complete(path);
                }
            }));
            return fetched;
        } catch (IOException e) {
            report(new StatusNote("Kein temporärer Ordner: " + EakteSessions.describe(e), StatusNote.Tone.ERROR,
                    null, null));
            return new CompletableFuture<>();
        }
    }

    /** Lädt gestreamt nach {@code target}; Fehler stehen in der Statuszeile, die Zukunft endet dann nie. */
    private CompletableFuture<Path> fetch(EakteEntry entry, Path target) {
        CompletableFuture<Path> done = new CompletableFuture<>();
        byte[] attachment = parts.get(entry.href());
        if (attachment != null) { // Anlage einer E-Mail: schon im Speicher, nicht vom Server
            try {
                Files.write(target, attachment);
                done.complete(target);
            } catch (IOException e) {
                failed(entry, e);
            }
            return done;
        }
        report(StatusNote.plain(loading(entry)));
        Path part;
        OutputStream out;
        try {
            Path directory = target.toAbsolutePath().getParent();
            part = Files.createTempFile(directory, "." + safeName(entry.name()), ".teil");
            out = Files.newOutputStream(part);
        } catch (IOException e) {
            failed(entry, e);
            return done;
        }
        session.download(entry.href(), out).whenComplete((bytes, error) -> {
            Throwable problem = error;
            try {
                out.close();
                if (problem == null) {
                    Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                problem = problem == null ? e : problem;
            }
            if (problem != null) {
                deleteQuietly(part);
                failed(entry, problem);
                return;
            }
            done.complete(target);
        });
        return done;
    }

    private void failed(EakteEntry entry, Throwable error) {
        SwingUtilities.invokeLater(() -> report(new StatusNote("„" + entry.name() + "“: "
                + EakteSessions.describe(error), StatusNote.Tone.ERROR, null, null)));
    }

    /** Schließt die Vorschau und löscht den temporären Ordner dieser Sitzung (Reiter zu, Programmende). */
    void dispose() {
        disposed = true;
        favorites.removeListener(favoritesChanged);
        afterLoad.clear();
        previewDelay.stop();
        dropPreview();
        extraction.close();
        exports.close();
        if (temp != null) {
            try (Stream<Path> files = Files.walk(temp)) {
                files.sorted(Comparator.reverseOrder()).forEach(EakteBrowser::deleteQuietly);
            } catch (IOException ignored) {
                // was bleibt, löscht deleteOnExit
            }
            temp = null;
        }
    }

    Path tempFolder() {
        return temp;
    }

    EditorSession shownPreview() {
        return shownPreview;
    }

    /** Die Anlagen, die unter der E-Mail {@code href} im Baum stehen (für Tests). */
    List<String> partsOf(String href) {
        Doc doc = docNode(href);
        List<String> names = new ArrayList<>();
        for (int i = 0; doc != null && i < doc.getChildCount(); i++) {
            names.add(((Part) doc.getChildAt(i)).entry.name());
        }
        return names;
    }

    /** Das gezeigte Dokument (auch eine Anlage), sonst {@code null} (für Tests). */
    EakteEntry shownEntry() {
        return shownPreview == null ? null : selected();
    }

    // ---- Favoriten und Links -------------------------------------------------------------------------------------

    /**
     * {@code DAV:href} eines Knotens mit eigener Adresse (Mappe außer der Wurzel, Dokument; bei einer Anlage die
     * E-Mail), sonst {@code null}.
     */
    private static String linkable(Object node) {
        if (node instanceof Folder folder) {
            return folder.isRoot() ? null : folder.href;
        }
        if (node instanceof Doc doc) {
            return doc.entry.href();
        }
        return null;
    }

    private void toggleFavorite(Object node) {
        String href = linkable(node);
        if (href == null) {
            return;
        }
        boolean folder = node instanceof Folder;
        String name = folder ? ((Folder) node).name : ((Doc) node).entry.name();
        boolean marked = favorites.toggle(session.profile(), href, folder, name);
        report(StatusNote.plain(marked ? "Als Favorit gemerkt: „" + name + "“" : "Favorit entfernt: „" + name + "“"));
    }

    /** Die Favoriten dieses Servers in die Perle; der Baum zeichnet die Sterne neu. */
    private void showFavorites() {
        favoritesList.show(favorites.of(session.profile()).stream()
                .map(favorite -> new com.aresstack.spaceharvester.app.ui.controls.FavoritesList.Entry(favorite.name(),
                        favorite.link().url(), () -> reveal(favorite.link().href(), favorite.name())))
                .toList());
        tree.repaint();
    }

    /** Die Favoriten-Perle (für Tests). */
    com.aresstack.spaceharvester.app.ui.controls.FavoritesList favoritesList() {
        return favoritesList;
    }

    /** Für Tests: der Stern am Knoten des Eintrags {@code href} umschalten, wie ein Klick. */
    void toggleFavorite(String href) {
        java.util.Enumeration<javax.swing.tree.TreeNode> all = root.depthFirstEnumeration();
        while (all.hasMoreElements()) {
            Object node = all.nextElement();
            if (EakteLink.same(linkable(node), href)) {
                toggleFavorite(node);
                return;
            }
        }
    }

    /**
     * Zeigt den Eintrag {@code href} im Baum: liest von der Wurzel aus nur die Mappen auf dem Weg (je eine mit
     * {@code PROPFIND Depth: 1}), klappt sie auf und wählt die Mappe bzw. das Dokument, das dann rechts erscheint.
     * Gibt es ihn unter der Adresse nicht mehr (umbenannt, verschoben, gelöscht), sagt das die Statuszeile; der Favorit
     * bleibt.
     */
    void reveal(String href, String name) {
        if (root.href == null) {
            report(new StatusNote("„" + name + "“: Die E-Akte ist noch nicht angemeldet", StatusNote.Tone.WARNING,
                    null, null));
            pendingTab = null;
            return;
        }
        if (!EakteLink.within(href, root.href)) {
            report(new StatusNote("„" + name + "“ liegt nicht unter der WebDAV-Wurzel dieser Verbindung",
                    StatusNote.Tone.ERROR, null, null));
            pendingTab = null;
            return;
        }
        report(StatusNote.plain("Öffne „" + name + "“ …"));
        walk(root, href, name, ++navigation);
    }

    private void walk(Folder folder, String href, String name, int step) {
        if (step != navigation || disposed) {
            return; // inzwischen anders gewählt: dieser Favorit wird nicht mehr geöffnet
        }
        if (EakteLink.same(folder.href, href)) {
            choose(folder);
            return;
        }
        if (!folder.loaded || !listing.containsKey(folder.href)) {
            whenLoaded(folder, () -> walk(folder, href, name, step));
            return;
        }
        for (int i = 0; i < folder.getChildCount(); i++) {
            Object child = folder.getChildAt(i);
            if (child instanceof Doc doc && EakteLink.same(doc.entry.href(), href)) {
                choose(doc);
                return;
            }
            if (child instanceof Folder sub && EakteLink.within(href, sub.href)) {
                tree.expandPath(new TreePath(folder.getPath()));
                walk(sub, href, name, step);
                return;
            }
        }
        pendingTab = null; // nichts gefunden: ein späterer eigener Klick bekommt wieder seinen Reiter
        boolean hidden = listing.getOrDefault(folder.href, List.of()).stream()
                .anyMatch(entry -> EakteLink.same(entry.href(), href));
        report(new StatusNote(hidden ? "„" + name + "“ ist durch „Titel filtern …“ ausgeblendet"
                : "„" + name + "“ gibt es unter dieser Adresse nicht mehr (umbenannt, verschoben oder gelöscht?)",
                StatusNote.Tone.WARNING, null, null));
    }

    /** Liest die Mappe und macht danach weiter; ein Lesefehler steht schon in der Statuszeile. */
    private void whenLoaded(Folder folder, Runnable then) {
        afterLoad.computeIfAbsent(folder, key -> new ArrayList<>()).add(then);
        if (!folder.loading) {
            listing.remove(folder.href);
            load(folder);
        }
    }

    private void choose(DefaultMutableTreeNode node) {
        TreePath path = new TreePath(node.getPath());
        revealing = true;
        try {
            tree.expandPath(path.getParentPath());
            tree.setSelectionPath(path);
            tree.scrollPathToVisible(path);
        } finally {
            revealing = false;
        }
        leftCards.show(FOLDERS);
    }

    /** Rechtsklick im Baum: „Link kopieren“ und „Im Browser öffnen“ für Mappe und Dokument (Angelo 03.12.2026). */
    private void addLinkItems(javax.swing.JPopupMenu menu) {
        TreePath path = tree.getSelectionPath();
        String href = path == null ? null : linkable(path.getLastPathComponent());
        if (href != null) {
            if (menu.getComponentCount() > 0) {
                menu.addSeparator();
            }
            javax.swing.JMenuItem copy = new javax.swing.JMenuItem(COPY_LINK);
            copy.setToolTipText("Die WebDAV-Adresse in die Zwischenablage (der echte Link, ohne „"
                    + EakteLink.PREFIX + "“)");
            copy.addActionListener(e -> copyLink());
            menu.add(copy);
            javax.swing.JMenuItem open = new javax.swing.JMenuItem(OPEN_IN_BROWSER);
            open.setToolTipText("Öffnet die WebDAV-Adresse im Browser; dort meldet man sich selbst an");
            open.addActionListener(e -> openInBrowser());
            menu.add(open);
        }
    }

    /** Der Link des gewählten Eintrags (Mappe, Dokument; bei einer Anlage ihre E-Mail), sonst {@code null}. */
    EakteLink selectedLink() {
        TreePath path = tree.getSelectionPath();
        Object node = path == null ? null : path.getLastPathComponent();
        if (node instanceof Part part) {
            node = part.getParent();
        }
        String href = linkable(node);
        return href == null ? null : EakteLink.of(session.profile(), href);
    }

    /** „Link kopieren“: der echte Link ohne Präfix. */
    void copyLink() {
        EakteLink link = selectedLink();
        if (link == null) {
            report(StatusNote.plain("Bitte eine Mappe oder ein Dokument wählen"));
            return;
        }
        clipboard.accept(link.url());
        report(StatusNote.plain("Link kopiert: " + link.url()));
    }

    /** „Im Browser öffnen“: die WebDAV-Adresse des gewählten Eintrags. */
    void openInBrowser() {
        EakteLink link = selectedLink();
        if (link == null) {
            report(StatusNote.plain("Bitte eine Mappe oder ein Dokument wählen"));
            return;
        }
        browser.accept(link.address());
    }

    // ---- Chat ------------------------------------------------------------------------------------------------------

    /** Herkunft der aus diesem Baum gezogenen Anhänge. */
    static final String CHAT_ORIGIN = "E-Akte";

    /**
     * Ein Dokument oder eine Anlage als virtueller Dateianhang des Chats (Angelo 03.12.2026); Mappen liefern nichts.
     * Gelesen wird erst, wenn das Modell den Anhang anfordert: dasselbe Dokument wie in der Vorschau, derselbe Text wie
     * in der Textansicht ({@link #preview}).
     */
    VirtualAttachments.Item chatItem(TreePath path) {
        Object node = path == null ? null : path.getLastPathComponent();
        EakteEntry entry = node instanceof Part part ? part.entry : node instanceof Doc doc ? doc.entry : null;
        if (entry == null) {
            return null;
        }
        byte[] attachment = parts.get(entry.href()); // Anlage einer E-Mail: schon im Speicher, nicht vom Server
        return new VirtualAttachments.Item(entry.name(), CHAT_ORIGIN, entry.href(),
                () -> chatText(entry, attachment), session, chatNode(node, false));
    }

    /**
     * Der im Baum gewählte Knoten für den Chat ({@link #chatNode}); leer ohne Auswahl.
     *
     * @param contents auch den Inhalt einer gewählten Mappe, so weit der Baum ihn schon kennt
     */
    String chatSelection(boolean contents) {
        TreePath path = tree.getSelectionPath();
        return path == null ? "" : chatNode(path.getLastPathComponent(), contents);
    }

    /**
     * Was der Baum über einen Knoten weiß, für das Modell (Angelo 04.12.2026: Die KI sah weder Aktennummer noch Titel
     * der Knoten und erfand Namen): Art, Name genau wie im Baum, die Mappen darüber von oben nach unten mit ihren
     * Namen und die Angaben, die der Server geliefert hat (dieselben wie im Tooltip). Nichts wird geladen, nichts
     * erfunden; was der Server nicht liefert, fehlt.
     */
    String chatNode(Object node, boolean contents) {
        if (!(node instanceof DefaultMutableTreeNode treeNode) || (node instanceof Folder folder && folder.isRoot())) {
            return node instanceof Folder ? CHAT_ROOT : "";
        }
        StringBuilder b = new StringBuilder("Gewählt in der E-Akte: ").append(kind(node)).append(" \u201E")
                .append(nodeName(node)).append("\u201C\n");
        b.append(CHAT_VERBATIM).append('\n');
        List<DefaultMutableTreeNode> above = new ArrayList<>();
        for (javax.swing.tree.TreeNode up = treeNode.getParent(); up != null; up = up.getParent()) {
            if (!(up instanceof Folder folder && folder.isRoot())) {
                above.addFirst((DefaultMutableTreeNode) up);
            }
        }
        List<String> names = new ArrayList<>(above.stream().map(EakteBrowser::nodeName).toList());
        names.add(nodeName(node));
        b.append("Pfad: ").append(String.join(" \u203A ", names)).append('\n');
        if (!above.isEmpty()) {
            b.append("Darüber (von oben nach unten):\n");
            for (int i = 0; i < above.size(); i++) {
                b.append(i + 1).append(". ").append(kind(above.get(i))).append(" \u201E")
                        .append(nodeName(above.get(i))).append('\u201C').append(facts(above.get(i))).append('\n');
            }
        }
        EakteEntry entry = entryOf(node);
        if (entry != null) {
            b.append("Angaben des Servers zum gewählten Knoten:\n");
            String file = fileName(entry);
            if (!file.isEmpty() && !file.equals(entry.name())) {
                b.append("- Dateiname: ").append(file).append('\n');
            }
            for (String line : detailLines(entry, false)) {
                b.append("- ").append(line).append('\n');
            }
        }
        if (contents && node instanceof Folder folder) {
            if (!folder.loaded) {
                b.append("Inhalt: noch nicht gelesen (wird beim Aufklappen gelesen)\n");
            } else if (folder.getChildCount() == 0) {
                b.append("Inhalt: leer\n");
            } else {
                b.append("Inhalt (").append(folder.getChildCount()).append(" Einträge, wie im Baum):\n");
                for (int i = 0; i < folder.getChildCount(); i++) {
                    Object child = folder.getChildAt(i);
                    b.append("- ").append(kind(child)).append(" \u201E").append(nodeName(child)).append('\u201C')
                            .append(facts(child)).append('\n');
                }
            }
        }
        return b.toString().strip();
    }

    /** An der Wurzel ist noch nichts gewählt, das eine Akte wäre. */
    static final String CHAT_ROOT = "Gewählt in der E-Akte: die Wurzel (noch keine Mappe und kein Dokument).";
    static final String CHAT_VERBATIM = "Namen stehen wörtlich so, wie der Baum sie zeigt (Aktenzeichen inklusive).";

    private static String kind(Object node) {
        return switch (node) {
            case Part ignored -> "Anlage der E-Mail";
            case Doc ignored -> "Dokument";
            default -> "Mappe";
        };
    }

    private static String nodeName(Object node) {
        return switch (node) {
            case Part part -> part.entry.name();
            case Doc doc -> doc.entry.name();
            case Folder folder -> folder.name;
            default -> String.valueOf(node);
        };
    }

    private static EakteEntry entryOf(Object node) {
        return switch (node) {
            case Part part -> part.entry;
            case Doc doc -> doc.entry;
            case Folder folder -> folder.entry;
            default -> null;
        };
    }

    /** Die Angaben des Servers in einer Klammer hinter dem Namen; leer ohne. */
    private static String facts(Object node) {
        EakteEntry entry = entryOf(node);
        if (entry == null) {
            return "";
        }
        List<String> lines = detailLines(entry, false);
        if (entry.folder()) {
            lines.removeIf(line -> line.startsWith(TYPE));
        }
        return lines.isEmpty() ? "" : " (" + String.join("; ", lines) + ")";
    }

    /** Der letzte Abschnitt der Adresse, dekodiert: der Dateiname, wenn der Anzeigename ohne Endung kommt. */
    private static String fileName(EakteEntry entry) {
        String href = entry.href();
        int hash = href.indexOf('#');
        if (hash >= 0 || entry.folder()) {
            return "";
        }
        String last = href.endsWith("/") ? "" : href.substring(href.lastIndexOf('/') + 1);
        try {
            return java.net.URLDecoder.decode(last.replace("+", "%2B"), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return last;
        }
    }

    /** Liest das Dokument (oder nimmt die Anlage) und gibt den Text der Textansicht; blockiert, nie auf dem EDT. */
    private String chatText(EakteEntry entry, byte[] part) throws Exception {
        byte[] bytes = part != null ? part : EakteDocumentContent.await(session.read(entry.href()));
        Path folder = Files.createTempDirectory("space-harvester-eakte-chat-");
        Path file = folder.resolve(safeName(entry.name()));
        try {
            Files.write(file, bytes);
            return preview.load(file.toString()).text();
        } finally {
            deleteQuietly(file);
            deleteQuietly(folder);
        }
    }

    // ---- Hilfen ---------------------------------------------------------------------------------------------------

    private EakteEntry document() {
        EakteEntry entry = selected();
        if (entry == null || entry.folder()) {
            report(StatusNote.plain("Bitte ein Dokument wählen"));
            return null;
        }
        return entry;
    }

    /** Das im Baum gewählte Dokument, sonst {@code null}. */
    private EakteEntry selected() {
        TreePath path = tree.getSelectionPath();
        if (path != null && path.getLastPathComponent() instanceof Part part) {
            return part.entry;
        }
        return path != null && path.getLastPathComponent() instanceof Doc doc ? doc.entry : null;
    }

    /** Die gewählte Mappe; ist ein Dokument gewählt, seine Mappe. */
    private Folder chosenFolder() {
        TreePath path = tree.getSelectionPath();
        if (path == null) {
            return null;
        }
        Object last = path.getLastPathComponent();
        if (last instanceof Part part) {
            last = part.getParent();
        }
        if (last instanceof Doc doc) {
            last = doc.getParent();
        }
        return last instanceof Folder folder ? folder : null;
    }

    private static String label(Folder folder) {
        return folder.isRoot() ? "E-Akte" : "E-Akte › " + folder.name;
    }

    private void report(StatusNote note) {
        current = note;
        status.accept(note);
    }

    /** Ein Dateiname ohne Pfadteile und Zeichen, die Windows nicht nimmt. */
    static String safeName(String name) {
        String safe = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
        return safe.isEmpty() || safe.equals(".") || safe.equals("..") ? "Dokument" : safe;
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // deleteOnExit
        }
    }

    private static void bind(JComponent component, String key, String name, Runnable run) {
        component.getInputMap().put(KeyStroke.getKeyStroke(key), name);
        component.getActionMap().put(name, new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                run.run();
            }
        });
    }

    /** Mappen zuerst, dann nach Name (deutsch, ohne Groß/klein). */
    private static final Comparator<EakteEntry> ORDER = Comparator.comparing((EakteEntry entry) -> !entry.folder())
            .thenComparing(EakteEntry::name, java.text.Collator.getInstance(Locale.GERMANY));

    /** Typ, wie man ihn liest: Mappe, bekannte Inhaltsarten mit Namen, sonst der Typ des Servers. */
    static String type(EakteEntry entry) {
        if (entry.folder()) {
            return "Mappe";
        }
        String type = entry.contentType() == null ? "" : entry.contentType().toLowerCase(Locale.ROOT);
        int semicolon = type.indexOf(';');
        type = (semicolon < 0 ? type : type.substring(0, semicolon)).strip();
        return switch (type) {
            case "application/vnd.ms-outlook" -> "Outlook-Nachricht";
            case "message/rfc822" -> "E-Mail";
            case "application/pdf" -> "PDF";
            case "text/plain" -> "Text";
            case "text/html" -> "HTML";
            case "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ->
                    "Word";
            case "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" ->
                    "Excel";
            case "application/vnd.ms-powerpoint",
                 "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "PowerPoint";
            default -> type;
        };
    }

    /** Eine Mappe im Baum; ungelesen hat sie einen Platzhalter, damit sie aufklappbar ist. */
    private static final class Folder extends DefaultMutableTreeNode {

        private String href;
        private final String name;
        /** Was der Server über die Mappe gemeldet hat; {@code null} an der Wurzel. */
        private EakteEntry entry;
        private boolean loaded;
        private boolean loading;
        private String error;

        Folder(String href, String name) {
            super(name, true);
            this.href = href;
            this.name = name;
        }

        Folder child(String href) {
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i) instanceof Folder folder && href.equals(folder.href)) {
                    return folder;
                }
            }
            return null;
        }

        /** Ein Kind (Mappe oder Dokument) mit diesem {@code DAV:href}. */
        DefaultMutableTreeNode node(String href) {
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i) instanceof Folder folder && href.equals(folder.href)) {
                    return folder;
                }
                if (getChildAt(i) instanceof Doc doc && href.equals(doc.entry.href())) {
                    return doc;
                }
            }
            return null;
        }

        /** Übernimmt Untermappen und Dokumente (Reihenfolge wie gelesen); schon gelesene Mappen behalten ihren Inhalt. */
        void fill(List<EakteEntry> entries, java.util.function.Predicate<EakteEntry> shown) {
            Map<String, Folder> known = new HashMap<>();
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i) instanceof Folder folder) {
                    known.put(folder.href, folder);
                }
            }
            removeAllChildren();
            List<DefaultMutableTreeNode> next = new ArrayList<>();
            for (EakteEntry entry : entries) {
                if (entry.folder()) {
                    Folder folder = known.getOrDefault(entry.href(), new Folder(entry.href(), entry.name()));
                    folder.entry = entry;
                    next.add(folder);
                } else if (shown.test(entry)) {
                    next.add(new Doc(entry));
                }
            }
            next.forEach(this::add);
            loaded = true;
        }

        @Override
        public boolean getAllowsChildren() {
            return !loaded || getChildCount() > 0;
        }
    }

    /** Ein Dokument im Baum; eine gezeigte E-Mail bekommt ihre Anlagen als Unterknoten ({@link Part}). */
    private static final class Doc extends DefaultMutableTreeNode {

        private final EakteEntry entry;

        Doc(EakteEntry entry) {
            super(entry.name(), true);
            this.entry = entry;
        }

        @Override
        public boolean getAllowsChildren() {
            return getChildCount() > 0;
        }
    }

    /** Eine Anlage einer E-Mail (Blatt unter ihrem {@link Doc}); Inhalt aus der E-Mail, nicht vom Server. */
    private static final class Part extends DefaultMutableTreeNode {

        private final EakteEntry entry;

        Part(EakteEntry entry) {
            super(entry.name(), false);
            this.entry = entry;
        }
    }

    private final class FolderRenderer extends com.aresstack.spaceharvester.app.ui.controls.NavigationTreeRenderer {

        @Override
        public Component getTreeCellRendererComponent(JTree t, Object value, boolean selected, boolean expanded,
                                                      boolean leaf, int row, boolean focus) {
            super.getTreeCellRendererComponent(t, value, selected, expanded, leaf, row, focus);
            if (value instanceof Doc doc) {
                setIcon(FilesIcons.forName(doc.entry.name()));
                setText(doc.entry.name());
                setToolTipText(details(doc.entry));
            } else if (value instanceof Part part) {
                setIcon(FilesIcons.forName(part.entry.name()));
                setText(part.entry.name());
                setToolTipText("Anlage der E-Mail „" + ((Doc) part.getParent()).entry.name() + "“");
            } else if (value instanceof Folder folder) {
                setIcon(com.aresstack.spaceharvester.app.ui.controls.NavigationTreeIcons.FOLDER);
                setText(folder.loading ? folder.name + " …" : folder.name);
                if (folder.error != null) {
                    setForeground(Comic.RED);
                    setToolTipText(folder.error);
                } else {
                    setToolTipText(folder.loaded ? null : "Wird beim Aufklappen gelesen");
                }
            }
            return this;
        }
    }

    private static final String TYPE = "Typ: ";

    /** Typ, Größe, Datum und was der Server sonst noch geliefert hat (nur Vorhandenes). */
    private static String details(EakteEntry entry) {
            List<String> lines = detailLines(entry, true);
            return lines.isEmpty() ? null : "<html>" + String.join("<br>", lines.stream()
                    .map(line -> line.replace("&", "&amp;").replace("<", "&lt;")).toList()) + "</html>";
        }

    /** Die Angaben wie im Tooltip, je eine Zeile; die Änderungskennung nur mit {@code version}. */
    private static List<String> detailLines(EakteEntry entry, boolean version) {
            List<String> lines = new ArrayList<>();
            lines.add(TYPE + type(entry));
            if (entry.size() >= 0) {
                lines.add("Größe: " + size(entry.size()));
            }
            if (entry.modified() != null) {
                lines.add("Geändert: " + WHEN.format(entry.modified()));
            }
            if (!entry.objectAddress().isEmpty()) {
                lines.add("Objektadresse: " + entry.objectAddress());
            }
            if (entry.created() != null) {
                lines.add("Angelegt: " + WHEN.format(entry.created()));
            }
            if (!entry.contentType().isEmpty()) {
                lines.add("Inhaltsart: " + entry.contentType());
            }
            if (version && !entry.etag().isEmpty()) {
                lines.add("Version (ETag): " + entry.etag());
            }
            return lines;
        }

        private static String size(long bytes) {
            if (bytes < 1024) {
                return bytes + " B";
            }
            if (bytes < 1024 * 1024) {
                return String.format(Locale.GERMANY, "%.1f KB", bytes / 1024.0);
            }
            return String.format(Locale.GERMANY, "%.1f MB", bytes / (1024.0 * 1024));
        }
}
