package com.aresstack.spaceharvester.app.ui;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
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
        return scroll;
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
        javax.swing.JMenuItem newTabItem = new javax.swing.JMenuItem(OPEN_NEW_TAB);
        newTabItem.addActionListener(event -> openInNewTab.accept(artifact.id()));
        menu.add(openItem);
        menu.add(newTabItem);
        menu.add(exportMenu(artifact));
        menu.add(renameItem);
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
        menu.addSeparator();
        menu.add(deleteItem);
        return menu;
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

    private static Icon icon(ChatArtifact artifact) {
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            return ComposerIcons.openBook();
        }
        return artifact.kind() == ChatArtifact.Kind.GRAPHIC ? ComposerIcons.picture() : ComposerIcons.document();
    }
}
