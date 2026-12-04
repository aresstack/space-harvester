package com.aresstack.spaceharvester.app.ui;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.chat.artifact.ArtifactShelf;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;

import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Die globalen Artefakte des aktiven Projekts links unter „Artefakte“ (ADR 0047 §5, Angelo 27.11.2026): Dokumente,
 * Grafiken und Bücher aus dem Speicher des Projekts, ohne geladenen Chat; lokale Artefakte einer Seite (Zusammenfassung,
 * Podcast) stehen hier nicht. Neueste Änderung zuerst, das Filterfeld der Leiste filtert nach Titel. Ein Klick öffnet
 * das Artefakt in der Mitte. Neu gelesen wird nur auf Meldung (Wechsel des Projekts, Änderung am Speicher, Neustart der
 * App), nie per Zeitgeber. Nur auf dem EDT.
 *
 * <p>Ohne „Nach Art gruppieren“ zeigt die Leiste die Ordnung des Benutzers als Baum (ADR 0053 §5, {@link ArtifactShelf}):
 * Ordner mit Ziehen, „Verschieben nach …“, F2 und Entf wie die Favoriten; ein Artefakt unter einem Dokument ist dessen
 * Anhang. Was noch keinen Platz hat, steht oben, neueste zuerst. Gruppiert bleibt es die Liste nach Art.
 */
final class ArtifactList {

    static final String EMPTY = "In diesem Projekt gibt es noch keine Artefakte.";
    static final String NOTHING_FOUND = "Kein Artefakt mit diesem Titel";
    static final String OPEN = "Öffnen";
    static final String OPEN_NEW_TAB = "In neuem Reiter öffnen";
    static final String RENAME = "Umbenennen …";
    static final String RENAME_TITLE = "Artefakt umbenennen";
    static final String DELETE = "Löschen …";
    static final String EXPORT = "Ausgeben";
    static final String RESTORE = "Wiederherstellen";
    static final String RESTORE_TIP = "Gelöscht – Klick stellt das Artefakt wieder her (bis zum nächsten Start)";
    static final String SHOW_FOLDER = "Ordner in den Wissensquellen zeigen";
    static final String GROUP_BY_KIND = "Nach Art gruppieren";
    /** Die Gruppen heißen wie die Arten in der App (ADR 0047 §5a), in dieser Reihenfolge. */
    static final String DOCUMENTS = "Dokumente";
    static final String GRAPHICS = "Grafiken";
    static final String BOOKS = "Bücher";
    private static final List<String> GROUPS = List.of(DOCUMENTS, GRAPHICS, BOOKS);
    static final String DELETED = "Gelöscht";
    /** Einmal für die ganze App gemerkt, nicht je Projekt oder Liste (Angelo 27.11.2026). */
    static final String GROUPED_KEY = "artifacts.groupByKind";
    static final String STALE_TIP = Texts.BOOK_STALE + " – Klick auf „" + com.aresstack.spaceharvester.app.ui
            .controls.TabHeader.STALE + "“ erzeugt eine neue Auflage";

    private final AppContext context;
    private final DefaultListModel<ChatArtifact> model = new DefaultListModel<>();
    /** So breit wie der sichtbare Bereich: lange Titel enden mit „…“, und die Zeit weicht zuerst. */
    private final JList<ChatArtifact> list = new JList<>(model) {
        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }
    };
    private final javax.swing.JScrollPane scroll;
    /** Liste (nach Art gruppiert) oder Baum (die Ordnung des Benutzers), je nach Schalter. */
    private final java.awt.CardLayout cards = new java.awt.CardLayout();
    private final javax.swing.JPanel body = new javax.swing.JPanel(cards);
    private static final String LIST_CARD = "liste";
    private static final String TREE_CARD = "baum";
    static final String NEW_FOLDER_TIP = "Neuer Ordner";
    /** Der Baum der Ordnung (ADR 0053 §5), derselbe Baustein wie die Favoriten. */
    private final com.aresstack.spaceharvester.app.ui.controls.FolderTree<ArtifactShelf.Node> tree;
    private final IconButtonHolder newFolder = new IconButtonHolder();
    /** Alle gezeigten Artefakte (auch gelöschte) nach Kennung, für Baum und Menü. */
    private final java.util.Map<String, ChatArtifact> byId = new java.util.HashMap<>();
    private final Consumer<ChatArtifactStore.Event> changed = event -> SwingUtilities.invokeLater(this::reload);
    private ChatArtifactStore store;
    private Consumer<String> open = id -> { };
    /** Mittelklick und „In neuem Reiter öffnen“: das Artefakt in einem angepinnten Reiter (ADR 0053 §2). */
    private Consumer<String> openInNewTab = id -> { };
    /** „Ausgeben ▸“: Kennung und Format; {@code null} als Format heißt SVG. */
    private java.util.function.BiConsumer<String, com.aresstack.spaceharvester.app.chat.ChatExport.Format> export =
            (id, format) -> { };
    private Consumer<String> note = text -> { };
    private String filter = "";
    private List<ChatArtifact> all = List.of();
    /** Gelöschte bis zum nächsten Start, durchgestrichen am Ende der Liste wie gelöschte Chats. */
    private List<ChatArtifact> trash = List.of();
    private final java.util.Set<String> trashed = new java.util.HashSet<>();
    /** Bücher: ihr Favoritenordner und ob die neueste Auflage veraltet ist; im Hintergrund gelesen. */
    private final java.util.Map<String, String> bookFolders = new java.util.HashMap<>();
    private final java.util.Set<String> staleBooks = new java.util.HashSet<>();
    private int bookCheck;
    private Consumer<String> newEdition = folderId -> { };
    private Consumer<String> showFolder = folderId -> { };
    /** Hält die Meldung neuer Auflagen, solange die Liste lebt. */
    @SuppressWarnings("unused")
    private final AutoCloseable editions;
    /** Liest Dateien abseits des EDT und meldet auf dem EDT zurück; Tests rechnen gleich. */
    java.util.function.BiConsumer<java.util.concurrent.Callable<BookStates>, Consumer<BookStates>> background =
            (work, done) -> Background.run(work, done, failure -> { });
    /** Die „wirklich“-Rückfrage (Ja/Nein) vor dem Löschen; Tests antworten selbst. */
    java.util.function.BiPredicate<String, String> confirm = (title, question) ->
            Dialogs.confirm(list, title, question);
    /** Fragt den neuen Titel; {@code null} heißt abgebrochen. Tests antworten selbst. */
    java.util.function.UnaryOperator<String> askTitle = current ->
            Dialogs.askText(list, RENAME_TITLE, "Neuer Titel:", current);

    ArtifactList(AppContext context) {
        this.context = context;
        list.setOpaque(false);
        list.setFont(Comic.regular(13f));
        list.setSelectionBackground(Comic.YELLOW);
        list.setSelectionForeground(Comic.INK);
        list.setCellRenderer(new Row(trashed, staleBooks, this::groupOf));
        list.getAccessibleContext().setAccessibleName("Artefakte");
        javax.swing.ToolTipManager.sharedInstance().registerComponent(list);
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (SwingUtilities.isMiddleMouseButton(event)) {
                    int row = list.locationToIndex(event.getPoint());
                    if (row >= 0 && list.getCellBounds(row, row).contains(event.getPoint())
                            && !trashed.contains(model.get(row).id())) {
                        list.setSelectedIndex(row);
                        openInNewTab.accept(model.get(row).id());
                    }
                    return;
                }
                if (!SwingUtilities.isLeftMouseButton(event)) {
                    return;
                }
                int row = list.locationToIndex(event.getPoint());
                String folderId = row < 0 ? null : bookFolders.get(model.get(row).id());
                // „Veraltet“ am Buch ist zugleich der Knopf, wie im Analysebereich.
                if (folderId != null && onStaleBadge(row, event.getPoint())) {
                    newEdition.accept(folderId);
                } else {
                    openSelected();
                }
            }

            @Override
            public void mousePressed(MouseEvent event) {
                popup(event);
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                popup(event);
            }
        });
        list.getInputMap().put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_DELETE, 0), "delete");
        list.getActionMap().put("delete", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                delete(list.getSelectedValue());
            }
        });
        list.getInputMap().put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0), "open");
        list.getActionMap().put("open", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                openSelected();
            }
        });
        scroll = Comic.scroll(list);
        context.projects().addListener(() -> SwingUtilities.invokeLater(this::reload));
        context.onChange(ignored -> reload());
        // Eine neue Auflage macht das Buch wieder aktuell (oder legt es an).
        editions = com.aresstack.spaceharvester.app.research.BookArtifacts.onChange(
                folderId -> SwingUtilities.invokeLater(this::reload));
        tree = new com.aresstack.spaceharvester.app.ui.controls.FolderTree<>(new Shape(), new ShelfActions());
        tree.keepContentOnRemove();
        // Artefakte in den Chat ziehen (Angelo 04.12.2026): als Verweis mit Kennung, Ordner nicht.
        tree.exportAlso(com.aresstack.spaceharvester.app.ui.content.ChatPanel.ARTIFACTS,
                nodes -> chatArtifacts(nodes.stream().filter(node -> node instanceof ArtifactShelf.Entry)
                        .map(node -> byId.get(node.id())).toList()));
        installChatDrag();
        tree.component().getAccessibleContext().setAccessibleName("Artefakte");
        tree.setCellRenderer(new TreeRow());
        tree.component().addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                int row = tree.component().getRowForLocation(event.getX(), event.getY());
                if (row < 0) {
                    return;
                }
                ArtifactShelf.Node node = tree.entryOf(tree.component().getPathForRow(row).getLastPathComponent());
                ChatArtifact artifact = node instanceof ArtifactShelf.Entry ? byId.get(node.id()) : null;
                if (artifact == null) {
                    return;
                }
                if (SwingUtilities.isMiddleMouseButton(event)) {
                    if (!trashed.contains(artifact.id())) {
                        openInNewTab.accept(artifact.id());
                    }
                } else if (SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 1
                        && !event.isControlDown() && !event.isShiftDown()) {
                    openArtifact(artifact);
                }
            }
        });
        tree.component().getInputMap(JComponent.WHEN_FOCUSED).put(
                javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0), "artifact-open");
        tree.component().getActionMap().put("artifact-open", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                List<ArtifactShelf.Node> selected = tree.selection();
                if (selected.size() == 1 && byId.get(selected.get(0).id()) != null) {
                    openArtifact(byId.get(selected.get(0).id()));
                }
            }
        });
        tree.leafItems((id, menu) -> {
            ChatArtifact artifact = byId.get(id);
            if (artifact != null) {
                leafItems(artifact, menu);
            }
        });
        newFolder.button.addActionListener(event -> tree.createFolder());
        body.setOpaque(false);
        body.add(scroll, LIST_CARD);
        body.add(Comic.scroll(tree.component()), TREE_CARD);
        // Schwach gehalten: Die Liste ist statisch und hielte sonst jedes Fenster fest.
        ArtifactShelf.onChange(WeakListeners.consumer(this, (list, owner) -> SwingUtilities.invokeLater(list::show),
                ArtifactShelf::forget));
    }

    /** Der Knopf „Neuer Ordner“, nur im Baum (ohne Gruppieren) zu sehen. */
    private static final class IconButtonHolder {
        final IconButton button =
                new IconButton(
                        com.aresstack.spaceharvester.app.ui.deck.FilesIcons.newFolder(), NEW_FOLDER_TIP);
    }

    /** „Neuer Ordner“ für die Fußleiste. */
    IconButton newFolderButton() {
        return newFolder.button;
    }

    /** Für Tests: der Baum der Ordnung. */
    com.aresstack.spaceharvester.app.ui.controls.FolderTree<ArtifactShelf.Node> tree() {
        return tree;
    }

    /** Öffnet ein Artefakt; ein gelöschtes holt der Klick zurück. */
    private void openArtifact(ChatArtifact artifact) {
        if (trashed.contains(artifact.id())) {
            restore(artifact);
        } else {
            open.accept(artifact.id());
        }
    }

    /** Wie der Baum die Ordnung liest: Dokumente tragen Anhänge, Bücher und Grafiken nicht. */
    private final class Shape implements com.aresstack.spaceharvester.app.ui.controls.FolderTree.Shape<ArtifactShelf.Node> {
        @Override
        public String id(ArtifactShelf.Node node) {
            return node.id();
        }

        @Override
        public boolean isFolder(ArtifactShelf.Node node) {
            return node instanceof ArtifactShelf.Folder;
        }

        @Override
        public boolean holdsChildren(ArtifactShelf.Node node) {
            return node instanceof ArtifactShelf.Folder || holder(node.id());
        }

        @Override
        public List<ArtifactShelf.Node> children(ArtifactShelf.Node node) {
            return node.children();
        }

        @Override
        public String name(ArtifactShelf.Node node) {
            if (node instanceof ArtifactShelf.Folder folder) {
                return folder.name();
            }
            ChatArtifact artifact = byId.get(node.id());
            return artifact == null || artifact.title() == null ? node.id() : artifact.title();
        }

        @Override
        public boolean renamable(ArtifactShelf.Node node) {
            return node instanceof ArtifactShelf.Folder
                    || (byId.containsKey(node.id()) && !trashed.contains(node.id()));
        }
    }

    /** Ob das Artefakt Anhänge tragen darf: ein Dokument, kein Buch, nicht gelöscht. */
    private boolean holder(String id) {
        ChatArtifact artifact = byId.get(id);
        return artifact != null && !trashed.contains(id) && artifact.kind() == ChatArtifact.Kind.DOCUMENT
                && !id.startsWith(ChatArtifactStore.BOOK);
    }

    /** Die Wünsche des Baums an die Ordnung bzw. an den Speicher (Umbenennen und Löschen eines Artefakts). */
    private final class ShelfActions implements com.aresstack.spaceharvester.app.ui.controls.FolderTree.Actions {
        @Override
        public String createFolder(String parentId, String name) {
            return ArtifactShelf.createFolder(owner(), liveIds(), parentId, name);
        }

        @Override
        public void rename(String id, String name) {
            if (ArtifactShelf.isFolder(id)) {
                ArtifactShelf.rename(owner(), liveIds(), id, name);
                return;
            }
            ChatArtifact artifact = byId.get(id);
            if (artifact != null && store != null && name != null && !name.isBlank()
                    && !name.strip().equals(artifact.title()) && !trashed.contains(id)) {
                store.renameInProject(projectId(), id, name.strip());
            }
        }

        @Override
        public void remove(String id) {
            if (ArtifactShelf.isFolder(id)) {
                ArtifactShelf.remove(owner(), liveIds(), id);
            } else {
                delete(byId.get(id));
            }
        }

        @Override
        public boolean move(List<String> ids, String targetFolderId, int index) {
            if (ids.stream().anyMatch(trashed::contains)) {
                return false;
            }
            List<String> holders = all.stream().map(ChatArtifact::id).filter(ArtifactList.this::holder).toList();
            return ArtifactShelf.move(owner(), liveIds(), holders, ids, targetFolderId, index);
        }
    }

    /** Der Artefakt-Ordner des aktiven Projekts; {@code null} ohne Speicher oder Datenordner. */
    private java.nio.file.Path owner() {
        return store == null ? null : store.projectOwner(projectId());
    }

    /** Die Kennungen der vorhandenen Artefakte, neueste zuerst. */
    private List<String> liveIds() {
        return all.stream().map(ChatArtifact::id).toList();
    }

    /** Ob nach Art gruppiert wird (Schalter unten, gemerkt in {@link AppState}). */
    boolean grouped() {
        return AppState.shared().getBoolean(GROUPED_KEY, false);
    }

    /** Schaltet das Gruppieren nach Art und merkt es für die ganze App. */
    void grouped(boolean grouped) {
        AppState.shared().put(GROUPED_KEY, grouped);
        show();
    }

    /** Ob der Baum der Ordnung zu sehen ist (ohne Gruppieren). */
    boolean treeShown() {
        return !grouped();
    }

    /**
     * Die Überschrift samt Zahl, wenn nach Art gruppiert wird und mit der Zeile eine neue Gruppe beginnt, sonst
     * {@code null}: „Dokumente“, „Grafiken“, „Bücher“, am Ende „Gelöscht“. Eine Art ohne Artefakte hat keine Gruppe.
     */
    private String groupOf(int index) {
        if (!grouped() || index < 0 || index >= model.size()) {
            return null;
        }
        String group = kindGroup(model.get(index));
        if (index > 0 && group.equals(kindGroup(model.get(index - 1)))) {
            return null;
        }
        int count = 0;
        for (int i = index; i < model.size() && group.equals(kindGroup(model.get(i))); i++) {
            count++;
        }
        return group + " (" + count + ")";
    }

    /**
     * Die Artefakte als Verweise für den Chat ({@link com.aresstack.spaceharvester.app.ui.content.ChatPanel#ARTIFACTS});
     * {@code null}, wenn keines dabei ist (gelöschte und unbekannte fallen weg).
     */
    com.aresstack.spaceharvester.app.ui.content.ChatPanel.Artifacts chatArtifacts(List<ChatArtifact> artifacts) {
        List<com.aresstack.spaceharvester.app.chat.ChatRecord.ArtifactReference> references = artifacts.stream()
                .filter(java.util.Objects::nonNull)
                .filter(artifact -> !trashed.contains(artifact.id()))
                .map(artifact -> new com.aresstack.spaceharvester.app.chat.ChatRecord.ArtifactReference(
                        artifact.id(), artifact.kind() == ChatArtifact.Kind.GRAPHIC, artifact.title()))
                .toList();
        return references.isEmpty() ? null
                : new com.aresstack.spaceharvester.app.ui.content.ChatPanel.Artifacts(references);
    }

    /** Die Liste nach Art: gewählte Artefakte lassen sich in den Chat ziehen (wie aus dem Baum). */
    private void installChatDrag() {
        list.setTransferHandler(new javax.swing.TransferHandler() {
            @Override
            public int getSourceActions(JComponent component) {
                return COPY;
            }

            @Override
            protected java.awt.datatransfer.Transferable createTransferable(JComponent component) {
                com.aresstack.spaceharvester.app.ui.content.ChatPanel.Artifacts artifacts =
                        chatArtifacts(list.getSelectedValuesList());
                if (artifacts == null) {
                    return null;
                }
                return new java.awt.datatransfer.Transferable() {
                    @Override
                    public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
                        return new java.awt.datatransfer.DataFlavor[]{
                                com.aresstack.spaceharvester.app.ui.content.ChatPanel.ARTIFACTS};
                    }

                    @Override
                    public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor flavor) {
                        return com.aresstack.spaceharvester.app.ui.content.ChatPanel.ARTIFACTS.equals(flavor);
                    }

                    @Override
                    public Object getTransferData(java.awt.datatransfer.DataFlavor flavor)
                            throws java.awt.datatransfer.UnsupportedFlavorException {
                        if (!isDataFlavorSupported(flavor)) {
                            throw new java.awt.datatransfer.UnsupportedFlavorException(flavor);
                        }
                        return artifacts;
                    }
                };
            }
        });
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            list.setDragEnabled(true);
        }
    }

    private String kindGroup(ChatArtifact artifact) {
        if (trashed.contains(artifact.id())) {
            return DELETED;
        }
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            return BOOKS;
        }
        return artifact.kind() == ChatArtifact.Kind.GRAPHIC ? GRAPHICS : DOCUMENTS;
    }

    /** Was „Neue Auflage erzeugen“ und „Ordner in den Wissensquellen zeigen“ am Buch tun (Ordner-ID). */
    void books(Consumer<String> newEdition, Consumer<String> showFolder) {
        this.newEdition = newEdition == null ? folderId -> { } : newEdition;
        this.showFolder = showFolder == null ? folderId -> { } : showFolder;
    }

    JComponent component() {
        return body;
    }

    /**
     * Der Speicher der Artefakte (derselbe wie der des Chats, damit jede Änderung hier ankommt) und was ein Klick
     * öffnet.
     */
    void connect(ChatArtifactStore store, Consumer<String> open,
                 java.util.function.BiConsumer<String, com.aresstack.spaceharvester.app.chat.ChatExport.Format> export) {
        this.export = export == null ? (id, format) -> { } : export;
        if (this.store != null) {
            this.store.removeListener(changed);
        }
        this.store = store;
        this.open = open == null ? id -> { } : open;
        if (store != null) {
            store.addListener(changed);
        }
        reload();
    }

    /** Was Mittelklick und „In neuem Reiter öffnen“ tun. */
    void openInNewTab(Consumer<String> open) {
        openInNewTab = open == null ? id -> { } : open;
    }

    /** Wohin der Hinweis unter der Liste geht (die Fußleiste der Seitenleiste). */
    void onNote(Consumer<String> note) {
        this.note = note == null ? text -> { } : note;
    }

    /** Filtert nach Titel, ohne Groß- und Kleinschreibung; leer zeigt alle. */
    void filter(String text) {
        filter = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        show();
    }

    /** Der geltende Titelfilter in Kleinbuchstaben; leer ohne Filter (für Tests). */
    String filter() {
        return filter;
    }

    /** Liest die Artefakte des aktiven Projekts neu. */
    void reload() {
        if (store == null) {
            all = List.of();
            trash = List.of();
        } else {
            trash = store.deletedInProject(projectId());
            all = store.listInProject(projectId()).stream()
                    .sorted(Comparator.comparingLong(ArtifactList::changedAt).reversed()
                            .thenComparing(ChatArtifact::id))
                    .toList();
        }
        show();
        checkBooks();
    }

    /** Ordner und Stand der Bücher; nach einer Auflage oder einem Wechsel des Projekts neu. */
    record BookStates(java.util.Map<String, String> folders, java.util.Set<String> stale) {
    }

    private void checkBooks() {
        List<String> books = all.stream().map(ChatArtifact::id).filter(id -> id.startsWith(ChatArtifactStore.BOOK))
                .toList();
        int mine = ++bookCheck;
        var artifacts = context.bookArtifacts();
        if (books.isEmpty() || artifacts == null) {
            applyBooks(new BookStates(java.util.Map.of(), java.util.Set.of()));
            return;
        }
        String projectId = projectId();
        background.accept(() -> {
            java.util.Map<String, String> folders = new java.util.HashMap<>();
            java.util.Set<String> stale = new java.util.HashSet<>();
            for (String id : books) {
                String folderId = artifacts.folderOf(projectId, id);
                if (folderId != null) {
                    folders.put(id, folderId);
                    if (artifacts.stale(folderId)) {
                        stale.add(id);
                    }
                }
            }
            return new BookStates(folders, stale);
        }, states -> {
            if (mine == bookCheck) {
                applyBooks(states);
            }
        });
    }

    /** Für Tests: Ordner und Stand der Bücher setzen, ohne Dateien zu lesen. */
    void books(BookStates states) {
        applyBooks(states);
    }

    private void applyBooks(BookStates states) {
        bookFolders.clear();
        bookFolders.putAll(states.folders());
        staleBooks.clear();
        staleBooks.addAll(states.stale());
        // Das Abzeichen macht die Zeile höher; ein Setzen der Buchzeilen lässt die Liste die Höhen neu messen.
        for (int i = 0; i < model.size(); i++) {
            if (model.get(i).id().startsWith(ChatArtifactStore.BOOK)) {
                model.set(i, model.get(i));
            }
        }
        list.repaint();
        // Auch der Baum misst die Zeilen neu: „Veraltet“ macht sie breiter.
        if (!grouped()) {
            show();
        }
    }

    /** Für Tests: die Bücher mit veralteter neuester Auflage. */
    java.util.Set<String> staleBooks() {
        return java.util.Set.copyOf(staleBooks);
    }

    /** Ob der Punkt in der Zeile auf dem Abzeichen „Veraltet“ liegt. */
    boolean onStaleBadge(int row, java.awt.Point point) {
        java.awt.Rectangle cell = list.getCellBounds(row, row);
        if (cell == null || !cell.contains(point) || !staleBooks.contains(model.get(row).id())) {
            return false;
        }
        var renderer = (com.aresstack.spaceharvester.app.ui.controls.ArtifactRow) list.getCellRenderer()
                .getListCellRendererComponent(list, model.get(row), row, list.isSelectedIndex(row), false);
        return renderer.onStaleBadge(cell, point);
    }

    /** Für Tests: die gezeigten Kennungen in ihrer Reihenfolge. */
    List<String> shownIds() {
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (int i = 0; i < model.size(); i++) {
            ids.add(model.get(i).id());
        }
        return ids;
    }

    /** Für Tests: die Liste selbst. */
    JList<ChatArtifact> list() {
        return list;
    }

    private void show() {
        String keep = list.getSelectedValue() == null ? null : list.getSelectedValue().id();
        model.clear();
        trashed.clear();
        trash.forEach(artifact -> trashed.add(artifact.id()));
        // Gruppiert: Dokumente, Grafiken, Bücher, je die neueste Änderung zuerst; Gelöschte am Ende.
        List<ChatArtifact> live = !grouped() ? all : all.stream()
                .sorted(Comparator.comparingInt(artifact -> GROUPS.indexOf(kindGroup(artifact)))).toList();
        for (ChatArtifact artifact : java.util.stream.Stream.concat(live.stream(), trash.stream()).toList()) {
            if (filter.isEmpty() || artifact.title().toLowerCase(Locale.ROOT).contains(filter)) {
                model.addElement(artifact);
                if (artifact.id().equals(keep)) {
                    list.setSelectedIndex(model.size() - 1);
                }
            }
        }
        note.accept(all.isEmpty() ? EMPTY : model.isEmpty() ? NOTHING_FOUND : " ");
        byId.clear();
        all.forEach(artifact -> byId.put(artifact.id(), artifact));
        trash.forEach(artifact -> byId.putIfAbsent(artifact.id(), artifact));
        boolean treeShown = !grouped();
        newFolder.button.setVisible(treeShown);
        if (treeShown) {
            // Die Ordnung; die Gelöschten stehen bis zum nächsten Start durchgestrichen am Ende.
            List<ArtifactShelf.Node> roots = new java.util.ArrayList<>(ArtifactShelf.tree(owner(), liveIds()));
            trash.forEach(artifact -> roots.add(new ArtifactShelf.Entry(artifact.id(), List.of())));
            tree.setFilter(filter.isEmpty() ? null : node -> node instanceof ArtifactShelf.Entry
                    && byId.get(node.id()) != null && byId.get(node.id()).title() != null
                    && byId.get(node.id()).title().toLowerCase(Locale.ROOT).contains(filter));
            tree.setRoots(roots);
        }
        cards.show(body, treeShown ? TREE_CARD : LIST_CARD);
    }

    /** Das Rechtsklick-Menü: nur, was für die Art gilt (Entwurf UX 27.11.2026). */
    javax.swing.JPopupMenu menu(ChatArtifact artifact) {
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
        if (trashed.contains(artifact.id())) {
            javax.swing.JMenuItem restoreItem = new javax.swing.JMenuItem(RESTORE);
            restoreItem.addActionListener(event -> restore(artifact));
            menu.add(restoreItem);
            return menu;
        }
        javax.swing.JMenuItem openItem = new javax.swing.JMenuItem(OPEN);
        openItem.addActionListener(event -> open.accept(artifact.id()));
        javax.swing.JMenuItem renameItem = new javax.swing.JMenuItem(RENAME);
        renameItem.addActionListener(event -> rename(artifact));
        javax.swing.JMenuItem deleteItem = new javax.swing.JMenuItem(DELETE);
        deleteItem.addActionListener(event -> delete(artifact));
        menu.add(openItem);
        menu.add(newTabItem(artifact));
        menu.add(exportMenu(artifact));
        menu.add(renameItem);
        bookItems(artifact, menu);
        menu.addSeparator();
        menu.add(deleteItem);
        return menu;
    }

    /**
     * Was der Baum am einzelnen Artefakt ins Menü nimmt; Umbenennen, Verschieben und Entfernen bringt er selbst mit
     * (ADR 0053 §5). Ein gelöschtes hat nur „Wiederherstellen“.
     */
    private void leafItems(ChatArtifact artifact, javax.swing.JPopupMenu menu) {
        if (trashed.contains(artifact.id())) {
            javax.swing.JMenuItem restoreItem = new javax.swing.JMenuItem(RESTORE);
            restoreItem.addActionListener(event -> restore(artifact));
            menu.add(restoreItem);
            return;
        }
        javax.swing.JMenuItem openItem = new javax.swing.JMenuItem(OPEN);
        openItem.addActionListener(event -> open.accept(artifact.id()));
        menu.add(openItem);
        menu.add(newTabItem(artifact));
        menu.add(exportMenu(artifact));
        bookItems(artifact, menu);
    }

    private javax.swing.JMenuItem newTabItem(ChatArtifact artifact) {
        javax.swing.JMenuItem newTabItem = new javax.swing.JMenuItem(OPEN_NEW_TAB);
        newTabItem.addActionListener(event -> openInNewTab.accept(artifact.id()));
        return newTabItem;
    }

    /** Am Buch: „Neue Auflage erzeugen“ und „Ordner in den Wissensquellen zeigen“. */
    private void bookItems(ChatArtifact artifact, javax.swing.JPopupMenu menu) {
        String folderId = bookFolders.get(artifact.id());
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            javax.swing.JMenuItem editionItem = new javax.swing.JMenuItem(Texts.NEW_EDITION);
            editionItem.setToolTipText(Texts.NEW_EDITION_TIP);
            editionItem.addActionListener(event -> newEdition.accept(folderId));
            editionItem.setEnabled(folderId != null);
            javax.swing.JMenuItem folderItem = new javax.swing.JMenuItem(SHOW_FOLDER);
            folderItem.addActionListener(event -> showFolder.accept(folderId));
            folderItem.setEnabled(folderId != null);
            menu.addSeparator();
            menu.add(editionItem);
            menu.add(folderItem);
        }
    }

    /** „Ausgeben ▸“ mit den Formaten der Art: beim Dokument Markdown, Word, PDF, bei der Grafik SVG. */
    private javax.swing.JMenu exportMenu(ChatArtifact artifact) {
        javax.swing.JMenu menu = new javax.swing.JMenu(EXPORT);
        if (artifact.kind() == ChatArtifact.Kind.GRAPHIC) {
            javax.swing.JMenuItem svg = new javax.swing.JMenuItem("SVG");
            svg.addActionListener(event -> export.accept(artifact.id(), null));
            menu.add(svg);
            return menu;
        }
        for (com.aresstack.spaceharvester.app.chat.ChatExport.Format format
                : com.aresstack.spaceharvester.app.chat.ChatExport.Format.values()) {
            javax.swing.JMenuItem item = new javax.swing.JMenuItem(format.label);
            item.addActionListener(event -> export.accept(artifact.id(), format));
            menu.add(item);
        }
        return menu;
    }

    private void popup(MouseEvent event) {
        if (!event.isPopupTrigger()) {
            return;
        }
        int row = list.locationToIndex(event.getPoint());
        if (row < 0 || !list.getCellBounds(row, row).contains(event.getPoint())) {
            return;
        }
        list.setSelectedIndex(row);
        menu(model.get(row)).show(list, event.getX(), event.getY());
    }

    /** Benennt um; der Titel ist keine Revision. */
    void rename(ChatArtifact artifact) {
        if (artifact == null || store == null) {
            return;
        }
        String title = askTitle.apply(artifact.title());
        if (title != null && !title.isBlank() && !title.strip().equals(artifact.title())) {
            store.renameInProject(projectId(), artifact.id(), title.strip());
        }
    }

    /** Löscht nach Rückfrage; bis zum nächsten Start im Papierkorb. */
    void delete(ChatArtifact artifact) {
        if (artifact == null || store == null || trashed.contains(artifact.id())
                || !confirm.test(Texts.ARTIFACT_DELETE_TITLE, Texts.artifactDeleteQuestion(artifact.title()))) {
            return;
        }
        store.deleteInProject(projectId(), artifact.id());
    }

    private String projectId() {
        return context.projects().active() == null ? null : context.projects().active().id();
    }

    private void openSelected() {
        ChatArtifact artifact = list.getSelectedValue();
        if (artifact == null) {
            return;
        }
        if (trashed.contains(artifact.id())) {
            restore(artifact);
        } else {
            open.accept(artifact.id());
        }
    }

    /** Holt ein gelöschtes Artefakt zurück und öffnet es. */
    void restore(ChatArtifact artifact) {
        if (artifact == null || store == null) {
            return;
        }
        ChatArtifact restored = store.restoreInProject(projectId(), artifact.id());
        if (restored != null) {
            open.accept(restored.id());
        }
    }

    /** Zeitpunkt des neuesten Stands. */
    private static long changedAt(ChatArtifact artifact) {
        return artifact.revisions().isEmpty() ? artifact.createdAt() : artifact.current().at();
    }

    /** Wann zuletzt geändert: heute als Uhrzeit, sonst als Datum ({@link com.aresstack.spaceharvester.app.ui.controls.ArtifactRow#when}). */
    static String when(long millis, java.time.ZoneId zone, java.time.LocalDate today) {
        return com.aresstack.spaceharvester.app.ui.controls.ArtifactRow.when(millis, zone, today);
    }

    /**
     * Eine Zeile, einzeilig: Symbol der Art, Titel (gekürzt mit „…“, voll im Tooltip), Zeit rechts gedämpft. Reicht die
     * Breite nicht, weicht zuerst die Zeit, dann wird der Titel gekürzt.
     */
    /** Die Zeile eines Artefakts, dieselbe wie unter „Export“ ({@link com.aresstack.spaceharvester.app.ui.controls.ArtifactRow}). */
    private static final class Row implements javax.swing.ListCellRenderer<ChatArtifact> {
        final com.aresstack.spaceharvester.app.ui.controls.ArtifactRow row =
                new com.aresstack.spaceharvester.app.ui.controls.ArtifactRow();
        private final java.util.Set<String> trashed;
        private final java.util.Set<String> staleBooks;
        private final java.util.function.IntFunction<String> groupOf;

        Row(java.util.Set<String> trashed, java.util.Set<String> staleBooks,
            java.util.function.IntFunction<String> groupOf) {
            this.trashed = trashed;
            this.staleBooks = staleBooks;
            this.groupOf = groupOf;
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends ChatArtifact> owner, ChatArtifact artifact,
                                                      int index, boolean selected, boolean focus) {
            boolean gone = trashed.contains(artifact.id());
            boolean old = !gone && staleBooks.contains(artifact.id());
            String text = artifact.title() == null ? "" : artifact.title();
            return row.show(owner, selected, groupOf.apply(index), icon(artifact), text, gone, old,
                    when(changedAt(artifact), java.time.ZoneId.systemDefault(), java.time.LocalDate.now()),
                    gone ? RESTORE_TIP : old ? text + " · " + STALE_TIP : text);
        }
    }

    /** Eine Zeile des Baums: Ordner mit Ordnersymbol, Artefakt mit dem Symbol seiner Art; Gelöschte durchgestrichen. */
    private final class TreeRow extends com.aresstack.spaceharvester.app.ui.controls.ComicTreeRenderer {
        @Override
        public Component getTreeCellRendererComponent(javax.swing.JTree owner, Object value, boolean selected,
                                                      boolean expanded, boolean leaf, int row, boolean focus) {
            super.getTreeCellRendererComponent(owner, value, selected, expanded, leaf, row, focus);
            ArtifactShelf.Node node = tree.entryOf(value);
            setToolTipText(null);
            if (node instanceof ArtifactShelf.Folder folder) {
                setText(folder.name());
                setIcon(com.aresstack.enterpriseai.ui.comic.paint.SidebarIcons.folder());
            } else if (node != null && byId.get(node.id()) != null) {
                ChatArtifact artifact = byId.get(node.id());
                String title = artifact.title() == null ? "" : artifact.title();
                boolean gone = trashed.contains(artifact.id());
                boolean old = !gone && staleBooks.contains(artifact.id());
                // „Veraltet“ sieht man, ohne mit der Maus zu suchen: gedämpft hinter dem Titel (UX-Manager 03.12.2026).
                setText(gone ? "<html><s>" + Explorer.escape(title) + "</s></html>"
                        : old ? "<html>" + Explorer.escape(title) + " <font color='#7a7a7a'>· "
                        + com.aresstack.spaceharvester.app.ui.controls.TabHeader.STALE + "</font></html>" : title);
                setIcon(icon(artifact));
                String when = when(changedAt(artifact), java.time.ZoneId.systemDefault(), java.time.LocalDate.now());
                setToolTipText(gone ? RESTORE_TIP : (old ? title + " · " + STALE_TIP : title) + " · " + when);
            } else {
                setText("");
            }
            setBorder(javax.swing.BorderFactory.createEmptyBorder(3, 2, 3, 2));
            return this;
        }
    }

    private static Icon icon(ChatArtifact artifact) {
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            return ComposerIcons.openBook();
        }
        return artifact.kind() == ChatArtifact.Kind.GRAPHIC ? ComposerIcons.picture() : ComposerIcons.document();
    }
}
