package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.chat.ChatExport;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.chat.artifact.GraphicReferences;
import com.aresstack.spaceharvester.app.ui.Comic;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Ein Artefakt als Reiter der Leseansicht (ADR 0053 §2): die Karten, die {@link PageDetailPanel} für einen Artefakt-Ort
 * zeigt, so wie es für Seite, Quellenseite und Bereich eigene Karten hat. Dieselbe Symbolleiste oben wie bei der Seite:
 * <ul>
 *   <li><b>Leseansicht</b>: die vorhandene {@link ArtifactView} unverändert (Abschnitte, Bearbeiten, Zitieren,
 *       Zeichnen).</li>
 *   <li><b>Anhänge</b>: die Grafiken, die das Dokument einbettet, zum Öffnen als Reiter.</li>
 *   <li><b>Info</b>: Art, Titel, Stand, Auflagen, angelegt, geändert, erzeugender Chat (Name, Klick öffnet ihn).</li>
 *   <li><b>Untere Leiste</b>: Kopieren, Rückgängig, Löschen und die Ausgabeformate (verschoben aus
 *       {@link ArtifactTabs}).</li>
 * </ul>
 * Gelesen und geschrieben wird im Ordner des Projekts des Artefakts ({@link ChatArtifactStore#projectChat}), nicht in
 * dem des offenen Chats: Ein Reiter zeigt sein Artefakt auch nach einem Projektwechsel.
 */
final class ArtifactPage {

    static final String UNDO = "Letzte Änderung rückgängig machen";
    static final String DELETE = "Artefakt löschen (bis zum nächsten Start links unter „Artefakte“ wiederherstellbar)";
    static final String DELETE_TITLE = com.aresstack.spaceharvester.app.ui.Texts.ARTIFACT_DELETE_TITLE;
    static final String EXPORT_AS = "Exportieren als %s (Ablage im Ausgabeordner)";

    static String deleteQuestion(String title) {
        return com.aresstack.spaceharvester.app.ui.Texts.artifactDeleteQuestion(title);
    }
    static final String NOT_FOUND = "Dieses Artefakt gibt es nicht mehr.";
    static final String NO_ATTACHMENTS = "Keine Anhänge";
    static final String ATTACHMENTS_HEAD = "Eingebettete Grafiken";
    /** Die Artefakte, die der Benutzer im Baum links unter das Dokument gelegt hat (ADR 0053 §5). */
    static final String FILED_HEAD = "Angehängte Artefakte";
    static final String KIND = "Art";
    static final String TITLE = "Titel";
    static final String REVISION = "Stand";
    static final String EDITIONS = "Auflagen";
    static final String CREATED = "Angelegt";
    static final String CHANGED = "Geändert";
    static final String CHAT = "Erzeugt im Chat";
    /** Die Summen der Zusammenführung, die den gezeigten Stand ergeben hat (ADR 0057 §6). */
    static final String MERGED = "Zusammengeführt";
    static final String OPEN_CHAT = "Chat öffnen";
    /** Die Chats, die das Artefakt dauerhaft ändern dürfen (ADR 0058 §6), je mit „Entfernen“. */
    static final String GRANTS = "Schreibfreigabe";
    static final String REVOKE = "Entfernen";
    static final String DOCUMENT = "Dokument";
    static final String GRAPHIC = "Grafik";
    static final String BOOK = "Buch";
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", Locale.GERMAN);

    private final ChatArtifactStore store;
    private final Consumer<String> status;
    private final Supplier<Path> output;
    private final JPanel reading = new JPanel(new BorderLayout());
    private final JPanel attachments = new JPanel(new BorderLayout());
    private final JPanel attachmentList = new JPanel();
    private final JPanel info = new JPanel(new BorderLayout());
    private final JPanel infoRows = new JPanel(new GridBagLayout());
    private final JPanel foot = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 0));
    private final com.aresstack.spaceharvester.app.ui.controls.FlatIconButton undo =
            new com.aresstack.spaceharvester.app.ui.controls.FlatIconButton(
                    com.aresstack.spaceharvester.app.ui.Glyph.UNDO, UNDO);
    private final com.aresstack.spaceharvester.app.ui.controls.FlatIconButton delete =
            new com.aresstack.spaceharvester.app.ui.controls.FlatIconButton(
                    com.aresstack.spaceharvester.app.ui.Glyph.TRASH, DELETE);
    private final JPanel formats = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 0));
    /**
     * Kopiert den ganzen Text des Artefakts (Markdown des Dokuments, SVG der Grafik) in die Zwischenablage, wie der
     * Kopieren-Knopf der übrigen Ansichten (Angelo 04.12.2026: bisher ging das nur über einen Export).
     */
    private final com.aresstack.spaceharvester.app.ui.controls.CopyButton copy =
            new com.aresstack.spaceharvester.app.ui.controls.CopyButton(this::copyText);
    private final Consumer<ChatArtifactStore.Event> listener = this::changed;
    /**
     * Ungespeicherte Bearbeitungen je Artefakt (Projekt und Kennung): Abschnitt und Text. Wer den Reiter wechselt,
     * findet seinen Editor beim Zurückkehren so wieder, wie er ihn verlassen hat.
     */
    private final java.util.Map<String, String[]> drafts = new java.util.HashMap<>();
    private ZoneId zone = ZoneId.systemDefault();
    private String projectId;
    private String artifactId;
    private String chatKey;
    private ArtifactView view;
    private ChatArtifact shown;
    /** Der Titel hat sich geändert (umbenannt): der Kopf und der Reiter tragen ihn. */
    private Consumer<String> titled = title -> { };
    /** Das gezeigte Artefakt hat einen neuen Stand (die Podcast-Ansicht baut sich dann neu). */
    private Runnable changedListener = () -> { };
    /** Das gezeigte Artefakt wurde gelöscht. */
    private Runnable gone = () -> { };
    /** Öffnet ein anderes Artefakt desselben Projekts (Klick auf einen Anhang): Projekt, Kennung. */
    private BiConsumer<String, String> opener = (project, id) -> { };
    /** Der Name eines gespeicherten Chats; {@code null}, wenn es ihn nicht mehr gibt. */
    private java.util.function.Function<String, String> chatTitle = id -> null;
    /** Zeigt einen gespeicherten Chat (Klick auf seinen Namen in der Info-Karte). */
    private Consumer<String> chatOpener = id -> { };
    /** Die „wirklich“-Rückfrage (Ja/Nein) vor dem Löschen; Tests antworten selbst. */
    java.util.function.BiPredicate<String, String> confirm = (title, question) ->
            com.aresstack.spaceharvester.app.ui.Dialogs.confirm(reading, title, question);

    ArtifactPage(ChatArtifactStore store, Consumer<String> status, Supplier<Path> output) {
        this.store = Objects.requireNonNull(store, "store");
        this.status = status == null ? text -> { } : status;
        this.output = output == null ? () -> null : output;
        reading.setOpaque(false);
        attachments.setOpaque(false);
        attachmentList.setOpaque(false);
        attachmentList.setLayout(new BoxLayout(attachmentList, BoxLayout.Y_AXIS));
        attachmentList.setBorder(BorderFactory.createEmptyBorder(16, 24, 24, 24));
        JPanel attachmentHolder = new com.aresstack.spaceharvester.app.ui.controls.ScrollColumn(new BorderLayout());
        attachmentHolder.add(attachmentList, BorderLayout.NORTH);
        attachments.add(Comic.scroll(attachmentHolder), BorderLayout.CENTER);
        info.setOpaque(false);
        infoRows.setOpaque(false);
        infoRows.setBorder(BorderFactory.createEmptyBorder(16, 24, 24, 24));
        JPanel infoHolder = new com.aresstack.spaceharvester.app.ui.controls.ScrollColumn(new BorderLayout());
        infoHolder.add(infoRows, BorderLayout.NORTH);
        info.add(Comic.scroll(infoHolder), BorderLayout.CENTER);
        foot.setOpaque(false);
        formats.setOpaque(false);
        undo.addActionListener(event -> undo());
        delete.addActionListener(event -> deleteShown());
        foot.add(copy);
        foot.add(Box.createHorizontalStrut(12));
        foot.add(undo);
        foot.add(delete);
        foot.add(Box.createHorizontalStrut(12));
        foot.add(formats);
        store.addListener(listener);
        // Zieht der Benutzer links ein Artefakt unter das Dokument (oder heraus), folgen die Anhänge.
        // Schwach gehalten: Die Liste ist statisch und hielte sonst jedes Fenster fest.
        com.aresstack.spaceharvester.app.chat.artifact.ArtifactShelf.onChange(
                com.aresstack.spaceharvester.app.ui.WeakListeners.consumer(this,
                        (page, owner) -> SwingUtilities.invokeLater(page::shelfChanged),
                        com.aresstack.spaceharvester.app.chat.artifact.ArtifactShelf::forget));
    }

    private void shelfChanged() {
        if (shown != null) {
            renderAttachments();
        }
    }

    /** Der ganze Text des gezeigten Artefakts; {@code null} ohne. */
    String copyText() {
        return shown == null ? null : shown.content();
    }

    /** Für Tests: der Kopieren-Knopf der unteren Leiste. */
    com.aresstack.spaceharvester.app.ui.controls.CopyButton copyButton() {
        return copy;
    }

    /** Die Leseansicht des Artefakts. */
    JComponent reading() {
        return reading;
    }

    /** Der Reiter „Anhänge“. */
    JComponent attachments() {
        return attachments;
    }

    /** Der Reiter „Info“. */
    JComponent info() {
        return info;
    }

    /** Die untere Leiste der Leseansicht: Rückgängig, Löschen, Ausgabeformate. */
    JComponent footBar() {
        return foot;
    }

    /** Woher die Info-Karte den Namen des erzeugenden Chats nimmt und wer ihn auf Klick zeigt. */
    void chats(java.util.function.Function<String, String> title, Consumer<String> open) {
        chatTitle = Objects.requireNonNull(title, "title");
        chatOpener = Objects.requireNonNull(open, "open");
    }

    void onTitle(Consumer<String> listener) {
        titled = Objects.requireNonNull(listener, "listener");
    }

    void onChanged(Runnable listener) {
        changedListener = Objects.requireNonNull(listener, "listener");
    }

    void onGone(Runnable listener) {
        gone = Objects.requireNonNull(listener, "listener");
    }

    void onOpen(BiConsumer<String, String> listener) {
        opener = Objects.requireNonNull(listener, "listener");
    }

    /** Für Tests: Zeitzone von „Angelegt“ und „Geändert“. */
    void zone(ZoneId value) {
        zone = Objects.requireNonNull(value, "value");
    }

    /**
     * Zeigt das Artefakt {@code artifactId} des Projekts {@code projectId}; {@code null}, wenn es das Artefakt nicht
     * (mehr) gibt, dann steht ein Hinweis da.
     */
    ChatArtifact show(String projectId, String artifactId) {
        clear();
        this.projectId = projectId;
        this.artifactId = artifactId == null ? null : artifactId.strip().toUpperCase(Locale.ROOT);
        chatKey = store.projectChat(projectId);
        shown = store.read(null, chatKey, this.artifactId);
        if (shown == null) {
            JLabel missing = Comic.muted(NOT_FOUND);
            missing.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
            reading.add(missing, BorderLayout.CENTER);
        } else {
            view = new ArtifactView(store, null, chatKey, shown.id(), status);
            reading.add(view, BorderLayout.CENTER);
            String[] draft = drafts.remove(draftKey());
            if (draft != null) {
                view.edit(draft[0]);
                if (view.editor() != null) {
                    view.editor().setText(draft[1]);
                }
            }
        }
        refresh();
        return shown;
    }

    /** Leert die Karten; die Ansicht meldet sich beim Speicher ab. */
    void clear() {
        if (view != null) {
            String section = view.editingSection();
            if (section != null && view.editor() != null) {
                drafts.put(draftKey(), new String[]{section, view.editor().getText()});
            }
            view.dispose();
            view = null;
        }
        reading.removeAll();
        projectId = null;
        artifactId = null;
        chatKey = null;
        shown = null;
        refresh();
    }

    private String draftKey() {
        return (projectId == null ? "" : projectId) + '\n' + artifactId;
    }

    /** Ob gerade genau dieses Artefakt gezeigt wird. */
    boolean shows(String projectId, String artifactId) {
        return this.artifactId != null && artifactId != null
                && this.artifactId.equalsIgnoreCase(artifactId.strip())
                && Objects.equals(owner(this.projectId), owner(projectId));
    }

    /** Ob das Artefakt im Ordner {@code owner} liegt (der Ordner eines Chats, {@link ChatArtifactStore#owner}). */
    boolean ownedBy(Path owner) {
        return artifactId != null && owner != null && owner.equals(owner(projectId));
    }

    String projectId() {
        return projectId;
    }

    String artifactId() {
        return artifactId;
    }

    /** Der gezeigte Stand; {@code null} ohne oder wenn es das Artefakt nicht mehr gibt. */
    ChatArtifact artifact() {
        return shown;
    }

    /** Für Tests: die Leseansicht des Artefakts. */
    ArtifactView view() {
        return view;
    }

    private Path owner(String project) {
        return store.projectOwner(project);
    }

    private void changed(ChatArtifactStore.Event event) {
        Runnable update = () -> {
            if (artifactId == null || !artifactId.equals(event.artifact().id())
                    || !Objects.equals(event.owner(), owner(projectId))) {
                return;
            }
            if (event.deleted()) {
                shown = null;
                refresh();
                gone.run();
                return;
            }
            boolean renamed = shown == null || !shown.title().equals(event.artifact().title());
            shown = event.artifact();
            refresh();
            if (renamed) {
                titled.accept(shown.title());
            }
            changedListener.run();
        };
        if (SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            SwingUtilities.invokeLater(update);
        }
    }

    /** Anhänge, Info und untere Leiste nach dem gezeigten Stand. */
    private void refresh() {
        undo.setEnabled(shown != null && shown.undoable());
        delete.setEnabled(shown != null);
        copy.setEnabled(shown != null);
        renderFormats();
        renderAttachments();
        renderInfo();
        reading.revalidate();
        reading.repaint();
        foot.revalidate();
        foot.repaint();
    }

    private void renderFormats() {
        formats.removeAll();
        if (shown == null) {
            return;
        }
        if (shown.kind() == ChatArtifact.Kind.GRAPHIC) {
            formats.add(formatButton("svg", "SVG", () -> export(null)));
            return;
        }
        for (ChatExport.Format format : ChatExport.Format.values()) {
            formats.add(formatButton(formatIcon(format), format.label, () -> export(format)));
        }
    }

    /** Die Grafiken, die das Dokument einbettet; ein Klick öffnet sie als Reiter. */
    private void renderAttachments() {
        attachmentList.removeAll();
        List<ChatArtifact> graphics = new ArrayList<>();
        if (shown != null && shown.kind() == ChatArtifact.Kind.DOCUMENT) {
            for (String id : GraphicReferences.ids(shown.content())) {
                ChatArtifact graphic = store.read(null, chatKey, id);
                if (graphic != null) {
                    graphics.add(graphic);
                }
            }
        }
        // Abgelegt: was der Benutzer im Baum links unter das Dokument gezogen hat; der Text ändert sich dadurch nicht.
        List<ChatArtifact> filed = new ArrayList<>();
        if (shown != null && shown.kind() == ChatArtifact.Kind.DOCUMENT) {
            for (String id : com.aresstack.spaceharvester.app.chat.artifact.ArtifactShelf.attachments(
                    store.projectOwner(projectId), shown.id(), each -> store.read(null, chatKey, each) != null)) {
                ChatArtifact artifact = store.read(null, chatKey, id);
                if (artifact != null && graphics.stream().noneMatch(graphic -> graphic.id().equals(id))) {
                    filed.add(artifact);
                }
            }
        }
        if (graphics.isEmpty() && filed.isEmpty()) {
            attachmentList.add(Comic.muted(shown == null ? " " : NO_ATTACHMENTS));
        }
        attachmentGroup(ATTACHMENTS_HEAD, graphics, 0);
        attachmentGroup(FILED_HEAD, filed, graphics.isEmpty() ? 0 : 16);
        attachmentList.revalidate();
        attachmentList.repaint();
    }

    /** Eine Gruppe von Anhängen unter ihrer Überschrift; ein Klick öffnet den Anhang als Reiter. */
    private void attachmentGroup(String heading, List<ChatArtifact> artifacts, int gap) {
        if (artifacts.isEmpty()) {
            return;
        }
        JLabel head = Comic.muted(heading);
        head.setBorder(BorderFactory.createEmptyBorder(gap, 0, 8, 0));
        attachmentList.add(head);
        for (ChatArtifact artifact : artifacts) {
            JButton open = new JButton(artifact.title(), artifact.kind() == ChatArtifact.Kind.GRAPHIC
                    ? ComposerIcons.picture() : ComposerIcons.document());
            open.setName("artifact.attachment." + artifact.id());
            open.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
            open.setBorderPainted(false);
            open.setContentAreaFilled(false);
            open.setFocusPainted(false);
            open.setFont(Comic.regular(13f));
            open.setForeground(Comic.BLUE);
            com.aresstack.spaceharvester.app.ui.controls.Cursors.set(open,
                    java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            open.setToolTipText("„" + artifact.title() + "“ als Reiter öffnen");
            String project = projectId;
            open.addActionListener(event -> opener.accept(project, artifact.id()));
            attachmentList.add(open);
        }
    }

    private void renderInfo() {
        infoRows.removeAll();
        if (shown != null) {
            List<String[]> rows = infoRows(shown);
            GridBagConstraints at = new GridBagConstraints();
            at.anchor = GridBagConstraints.NORTHWEST;
            at.insets = new Insets(0, 0, 6, 16);
            for (int i = 0; i < rows.size(); i++) {
                at.gridy = i;
                at.gridx = 0;
                at.weightx = 0;
                at.fill = GridBagConstraints.NONE;
                JLabel name = Comic.muted(rows.get(i)[0]);
                infoRows.add(name, at);
                at.gridx = 1;
                at.weightx = 1;
                at.fill = GridBagConstraints.HORIZONTAL;
                infoRows.add(infoValue(rows.get(i), i), at);
            }
        }
        infoRows.revalidate();
        infoRows.repaint();
    }

    /** Der Wert einer Zeile; der Name des Chats ist ein Verweis, der ihn öffnet. */
    private JComponent infoValue(String[] row, int index) {
        if (CHAT.equals(row[0]) && shown != null) {
            String chatId = shown.chatId();
            JButton link = new JButton(row[1]);
            link.setName("artifact.info." + index);
            link.setToolTipText(OPEN_CHAT);
            link.setFont(Comic.regular(13f));
            link.setForeground(Comic.BLUE);
            link.setBorderPainted(false);
            link.setContentAreaFilled(false);
            link.setFocusPainted(false);
            link.setMargin(new Insets(0, 0, 0, 0));
            link.setBorder(BorderFactory.createEmptyBorder());
            link.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
            com.aresstack.spaceharvester.app.ui.controls.Cursors.set(link,
                    java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            link.addActionListener(event -> chatOpener.accept(chatId));
            return link;
        }
        if (GRANTS.equals(row[0]) && shown != null) {
            return grantsValue(shown, index);
        }
        if (MERGED.equals(row[0])) {
            // Die Summen sind ein Satz; er bricht um, statt abgeschnitten zu werden.
            javax.swing.JTextArea wrapped = new javax.swing.JTextArea(row[1]);
            wrapped.setLineWrap(true);
            wrapped.setWrapStyleWord(true);
            wrapped.setEditable(false);
            wrapped.setOpaque(false);
            wrapped.setBorder(BorderFactory.createEmptyBorder());
            wrapped.setFont(Comic.regular(13f));
            wrapped.setForeground(Comic.INK);
            wrapped.setName("artifact.info." + index);
            return wrapped;
        }
        JLabel value = new JLabel(row[1]);
        value.setFont(Comic.regular(13f));
        value.setForeground(Comic.INK);
        value.setName("artifact.info." + index);
        return value;
    }

    /**
     * Die Zeile „Schreibfreigabe“ (ADR 0058 §6): je dauerhaft freigegebenem Chat sein Name und „Entfernen“; danach
     * fragt dieser Chat wieder. Chats, die es nicht mehr gibt, stehen nicht da.
     */
    private JComponent grantsValue(ChatArtifact artifact, int index) {
        JPanel list = new JPanel();
        list.setLayout(new javax.swing.BoxLayout(list, javax.swing.BoxLayout.Y_AXIS));
        list.setOpaque(false);
        list.setName("artifact.info." + index);
        int each = 0;
        for (String[] grant : grants(artifact)) {
            JPanel line = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
            line.setOpaque(false);
            line.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
            JLabel name = new JLabel(grant[1]);
            name.setFont(Comic.regular(13f));
            name.setForeground(Comic.INK);
            line.add(name);
            line.add(javax.swing.Box.createHorizontalStrut(10));
            JButton remove = new JButton(REVOKE);
            remove.setName("artifact.grant.remove." + each++);
            remove.setToolTipText("„" + grant[1] + "“ fragt danach wieder, bevor er dieses Artefakt ändert");
            remove.setFont(Comic.regular(13f));
            remove.setForeground(Comic.BLUE);
            remove.setBorderPainted(false);
            remove.setContentAreaFilled(false);
            remove.setFocusPainted(false);
            remove.setMargin(new Insets(0, 0, 0, 0));
            remove.setBorder(BorderFactory.createEmptyBorder());
            com.aresstack.spaceharvester.app.ui.controls.Cursors.set(remove,
                    java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            String grantee = grant[0];
            remove.addActionListener(event -> revoke(grantee));
            line.add(remove);
            list.add(line);
        }
        return list;
    }

    /** Die dauerhaft schreibberechtigten Chats, die es noch gibt: je Kennung und Name. */
    private List<String[]> grants(ChatArtifact artifact) {
        List<String[]> named = new ArrayList<>();
        for (ChatArtifact.Grant grant : artifact.grants()) {
            if (grant.right() != ChatArtifact.Right.WRITE) {
                continue;
            }
            String name = chatTitle.apply(grant.chatId());
            if (name != null && !name.isBlank()) {
                named.add(new String[]{grant.chatId(), name});
            }
        }
        return named;
    }

    /** Nimmt die dauerhafte Schreibfreigabe eines Chats zurück (ADR 0058 §6). */
    void revoke(String grantee) {
        ChatArtifact artifact = shown;
        if (artifact == null) {
            return;
        }
        ChatArtifactStore.WriteResult result = store.revoke(null, chatKey, artifact.id(), grantee,
                ChatArtifact.Right.WRITE);
        if (result.success()) {
            shown = result.artifact();
            renderInfo();
        }
        status.accept(result.success() ? "Schreibfreigabe entfernt: " + artifact.title() : result.reason());
    }

    /** Die Zeilen der Info-Karte: Bezeichnung und Wert. */
    List<String[]> infoRows(ChatArtifact artifact) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{KIND, kind(artifact)});
        rows.add(new String[]{TITLE, artifact.title()});
        rows.add(new String[]{REVISION, String.valueOf(artifact.revision())});
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            rows.add(new String[]{EDITIONS, String.valueOf(artifact.editions().size())});
        }
        rows.add(new String[]{CREATED, when(artifact.createdAt())});
        long changed = artifact.revisions().isEmpty() ? artifact.createdAt() : artifact.current().at();
        rows.add(new String[]{CHANGED, when(changed)});
        String merged = com.aresstack.spaceharvester.app.chat.artifact.DocumentMerge.mergedNote(artifact);
        if (merged != null && !merged.isBlank()) {
            rows.add(new String[]{MERGED, merged});
        }
        String chat = artifact.chatId() == null || artifact.chatId().isBlank() ? null
                : chatTitle.apply(artifact.chatId());
        if (chat != null && !chat.isBlank()) {
            rows.add(new String[]{CHAT, chat});
        }
        List<String[]> grants = grants(artifact);
        if (!grants.isEmpty()) {
            rows.add(new String[]{GRANTS, String.join(", ", grants.stream().map(grant -> grant[1]).toList())});
        }
        return rows;
    }

    /** Die Art in Worten (Info-Karte und Statuszeile): Buch, Grafik oder Dokument. */
    static String kind(ChatArtifact artifact) {
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            return BOOK;
        }
        return artifact.kind() == ChatArtifact.Kind.GRAPHIC ? GRAPHIC : DOCUMENT;
    }

    private String when(long millis) {
        return WHEN.format(Instant.ofEpochMilli(millis).atZone(zone));
    }

    /** Holt den Stand vor der letzten Änderung zurück (als neue Revision). */
    void undo() {
        if (shown == null) {
            return;
        }
        ChatArtifactStore.WriteResult result = store.undo(null, chatKey, shown.id(), ChatArtifactStore.ANY,
                ChatArtifact.Origin.USER);
        status.accept(result.success() ? "Rückgängig: " + result.artifact().title() + ", Stand "
                + result.revision() : result.reason());
    }

    /** Löscht das Artefakt nach „wirklich löschen?“ (ADR 0047); der Reiter schließt sich über {@link #onGone}. */
    void deleteShown() {
        ChatArtifact artifact = shown;
        if (artifact == null || !confirm.test(DELETE_TITLE, deleteQuestion(
                artifact.title()))) {
            return;
        }
        ChatArtifactStore.WriteResult result = store.delete(null, chatKey, artifact.id());
        status.accept(result.success() ? "Gelöscht: " + artifact.title() + " (bis zum nächsten Start links unter "
                + "„Artefakte“ wiederherstellbar)" : result.reason());
    }

    private void export(ChatExport.Format format) {
        if (shown != null) {
            export(shown, format, id -> store.read(null, chatKey, id));
        }
    }

    /**
     * Exportiert im Hintergrund in den Ausgabeordner; {@code format} {@code null} heißt SVG; {@code resolve} findet
     * eingebettete Grafiken.
     */
    void export(ChatArtifact artifact, ChatExport.Format format,
                java.util.function.Function<String, ChatArtifact> resolve) {
        Path directory = output.get();
        if (directory == null) {
            status.accept("Export nicht möglich: kein Ausgabeordner eingestellt");
            return;
        }
        status.accept("Export läuft: " + artifact.title());
        com.aresstack.spaceharvester.app.ui.Background.run(() -> format == null
                        ? com.aresstack.spaceharvester.app.chat.artifact.ArtifactExport.writeSvg(artifact, directory)
                        : com.aresstack.spaceharvester.app.chat.artifact.ArtifactExport.write(artifact, format,
                        directory, resolve),
                file -> status.accept("Export gespeichert: " + file.getFileName()),
                error -> status.accept("Export fehlgeschlagen: " + error.getClass().getSimpleName()));
    }

    private static String formatIcon(ChatExport.Format format) {
        return switch (format) {
            case MARKDOWN -> "markdown";
            case WORD -> "docx";
            case PDF -> "pdf";
        };
    }

    /** Ein Knopf der unteren Leiste wie die der Export-Fläche (Formatsymbol, Tooltip). */
    private static com.aresstack.spaceharvester.app.ui.IconButton formatButton(String icon, String label,
                                                                               Runnable action) {
        com.aresstack.spaceharvester.app.ui.IconButton button = new com.aresstack.spaceharvester.app.ui.IconButton(
                com.aresstack.spaceharvester.app.ui.FormatIcon.of(icon), EXPORT_AS.formatted(label));
        button.addActionListener(event -> action.run());
        return button;
    }
}
