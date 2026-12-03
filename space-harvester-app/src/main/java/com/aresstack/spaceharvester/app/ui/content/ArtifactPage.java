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
 *   <li><b>Info</b>: Art, Titel, Kennung, Stand, Auflagen, angelegt, geändert, erzeugender Chat.</li>
 *   <li><b>Untere Leiste</b>: Rückgängig, Löschen und die Ausgabeformate, verschoben aus {@link ArtifactTabs}.</li>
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
    static final String NO_ATTACHMENTS = "Dieses Artefakt hat keine Anhänge.";
    static final String ATTACHMENTS_HEAD = "Eingebettete Grafiken";
    static final String KIND = "Art";
    static final String TITLE = "Titel";
    static final String ID = "Kennung";
    static final String REVISION = "Stand";
    static final String EDITIONS = "Auflagen";
    static final String CREATED = "Angelegt";
    static final String CHANGED = "Geändert";
    static final String CHAT = "Erzeugt im Chat";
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
    private final Consumer<ChatArtifactStore.Event> listener = this::changed;
    private ZoneId zone = ZoneId.systemDefault();
    private String projectId;
    private String artifactId;
    private String chatKey;
    private ArtifactView view;
    private ChatArtifact shown;
    /** Der Titel hat sich geändert (umbenannt): der Kopf und der Reiter tragen ihn. */
    private Consumer<String> titled = title -> { };
    /** Das gezeigte Artefakt wurde gelöscht. */
    private Runnable gone = () -> { };
    /** Öffnet ein anderes Artefakt desselben Projekts (Klick auf einen Anhang): Projekt, Kennung. */
    private BiConsumer<String, String> opener = (project, id) -> { };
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
        foot.add(undo);
        foot.add(delete);
        foot.add(Box.createHorizontalStrut(12));
        foot.add(formats);
        store.addListener(listener);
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

    void onTitle(Consumer<String> listener) {
        titled = Objects.requireNonNull(listener, "listener");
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
        }
        refresh();
        return shown;
    }

    /** Leert die Karten; die Ansicht meldet sich beim Speicher ab. */
    void clear() {
        if (view != null) {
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
        if (graphics.isEmpty()) {
            attachmentList.add(Comic.muted(shown == null ? " " : NO_ATTACHMENTS));
        } else {
            JLabel head = Comic.muted(ATTACHMENTS_HEAD);
            head.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
            attachmentList.add(head);
            for (ChatArtifact graphic : graphics) {
                JButton open = new JButton(graphic.title(), ComposerIcons.picture());
                open.setName("artifact.attachment." + graphic.id());
                open.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
                open.setBorderPainted(false);
                open.setContentAreaFilled(false);
                open.setFocusPainted(false);
                open.setFont(Comic.regular(13f));
                open.setForeground(Comic.BLUE);
                open.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
                open.setToolTipText("„" + graphic.title() + "“ als Reiter öffnen");
                String project = projectId;
                open.addActionListener(event -> opener.accept(project, graphic.id()));
                attachmentList.add(open);
            }
        }
        attachmentList.revalidate();
        attachmentList.repaint();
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
                JLabel value = new JLabel(rows.get(i)[1]);
                value.setFont(Comic.regular(13f));
                value.setForeground(Comic.INK);
                value.setName("artifact.info." + i);
                infoRows.add(value, at);
            }
        }
        infoRows.revalidate();
        infoRows.repaint();
    }

    /** Die Zeilen der Info-Karte: Bezeichnung und Wert. */
    List<String[]> infoRows(ChatArtifact artifact) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{KIND, kind(artifact)});
        rows.add(new String[]{TITLE, artifact.title()});
        rows.add(new String[]{ID, artifact.id()});
        rows.add(new String[]{REVISION, String.valueOf(artifact.revision())});
        if (artifact.id().startsWith(ChatArtifactStore.BOOK)) {
            rows.add(new String[]{EDITIONS, String.valueOf(artifact.editions().size())});
        }
        rows.add(new String[]{CREATED, when(artifact.createdAt())});
        long changed = artifact.revisions().isEmpty() ? artifact.createdAt() : artifact.current().at();
        rows.add(new String[]{CHANGED, when(changed)});
        if (artifact.chatId() != null && !artifact.chatId().isBlank()) {
            rows.add(new String[]{CHAT, artifact.chatId()});
        }
        return rows;
    }

    private static String kind(ChatArtifact artifact) {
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
