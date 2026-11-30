package com.aresstack.spaceharvester.app.ui.deck.visual;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.controls.MessagePlate;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.deck.editor.EditorSessions;
import com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter;
import com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter.DiagramType;
import com.aresstack.spaceharvester.mainframe.diagram.SourceDiagrams;
import com.aresstack.spaceharvester.mainframe.model.JclElement;
import com.aresstack.spaceharvester.mainframe.outline.SourceLanguage;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.util.Optional;
import com.aresstack.spaceharvester.app.ui.theme.AppColors;

/**
 * Diagramm-Ansicht „Visuell“ eines Editors, übernommen aus MainframeMates {@code SplitPreviewTab} (Diagramm-Modus):
 * Großrechner-Quelltext wird über die Gliederung zum Diagramm (Struktur, Ablauf, Sequenz, Mindmap, ER-Diagramm),
 * Mermaid-Quelltext direkt gezeichnet und ist dann im Diagramm bearbeitbar. Rechts die Seitenleiste wie in MainframeMate:
 * Bearbeiten, Übersicht/Details, Diagrammtyp, Mindmap-Tiefe, Details zum gewählten Element, Bearbeiten-Felder, Status
 * und darunter die Gliederung (Auswahl zeigt das Element im Diagramm). Export über den Knopf oben rechts. Die Suche
 * unten im Editor sucht, solange das Diagramm sichtbar ist, darin nach Knoten.
 */
final class DiagramView extends JPanel implements DocumentEditor.CenterSearch, DocumentEditor.CenterTools,
        DiagramTools {

    static final String TYPE_KEY = "deck.visual.type";
    static final String DEPTH_KEY = "deck.visual.mindmap-depth";
    static final String COLLAPSED_KEY = "deck.visual.collapsed";
    /** Neu rastern, wenn sich der Zoom um so viele Prozentpunkte ändert; 0 = aus (MainframeMate: Einstellungen). */
    static final String REFRESH_KEY = "deck.visual.auto-refresh-percent";

    private final DocumentEditor editor;
    private final boolean mermaid;
    private final CallTargets targets;
    private final MermaidDiagramPanel diagram = new MermaidDiagramPanel(false);
    private final MessagePlate plate = new MessagePlate();
    // Symbolknöpfe und Auswahllisten der App statt Emoji-Knöpfen (Angelo 24.11.).
    private final IconButton editToggle = new IconButton(Glyph.PENCIL,
            "Bearbeiten im Diagramm: Knoten umbenennen, Kanten ziehen (rechte Maustaste)");
    private final IconButton collapseToggle = new IconButton(Glyph.OVERVIEW, "Übersicht (kompaktes Diagramm)");
    private final java.util.Map<DiagramType, IconButton> typeButtons = new java.util.EnumMap<>(DiagramType.class);
    private final JComponent[] barTools;
    /** Zoom und Einpassen, rechts neben dem Sprachwähler. */
    private final JComponent[] cornerTools;
    /** Der eine Play-Knopf, oben auf Höhe des Chats. */
    private final JComponent[] headTools;
    private final JComponent sideTools;
    private DiagramType type;
    private int mindmapDepth;
    private boolean collapsed;
    /** Zählt die Erzeugungen; eine Antwort der KI für eine überholte Erzeugung wird verworfen (aus jedem Faden). */
    private volatile long ticket;
    /** Vorlesen der Erklärung eines angeklickten Blocks (Angelo 28.11.2026), wie Play im Chat. */
    private final DiagramReadAloud readAloud = new DiagramReadAloud(VisualAction::speech,
            () -> textComponents(this.explanationView), this);
    /** Der Podcast zum Programm in der Podcast-Ansicht (Angelo 28.11.2026). */
    private final DiagramPodcast podcast = new DiagramPodcast(this, VisualAction::podcasts);
    /**
     * Meldet den Wechsel zwischen Diagramm- und Podcast-Ansicht an den Umschalter „Text | Podcast“ an der Adresszeile
     * ({@link VisualAction}).
     */
    private java.util.function.Consumer<Boolean> presented = on -> { };
    /** Der Play-Knopf des Podcasts; steht in der Podcast-Ansicht an Stelle des Vorlesens (nur ein Play-Knopf). */
    private final JPanel podcastTools = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
    /** Transkript kopieren, Untertitel, Minimieren: nur in der Podcast-Ansicht, unten neben der Lupe. */
    private final JPanel podcastExtras = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
    private boolean presenting;
    /** Wartet darauf, dass die vom Podcast gewählte Ansicht gezeichnet ist; {@code null} = niemand. */
    private Runnable whenShown;
    /** Eine für die Werkzeuge gewählte Ansicht wird gerade gezeichnet. */
    private boolean drawing;

    static final String PODCAST_VIEW = "Podcast-Ansicht: das Programm Schritt für Schritt am Diagramm erklären lassen";
    static final String DIAGRAM_VIEW = "Zurück zur Diagramm-Ansicht";

    DiagramView(DocumentEditor editor, EditorSessions editors) {
        super(new BorderLayout());
        this.editor = editor;
        this.mermaid = isMermaid(editor);
        this.targets = new CallTargets(editors, editor.session());
        AppState state = AppState.shared();
        this.type = restoreType(state);
        this.mindmapDepth = Math.max(0, Math.min(10, state.getInt(DEPTH_KEY, 0)));
        this.collapsed = state.getBoolean(COLLAPSED_KEY, false);
        setOpaque(true);
        setBackground(AppColors.of("comic.fieldBg"));
        getAccessibleContext().setAccessibleName("Diagramm " + editor.session().name());

        diagram.setAutoRefreshThresholdPercent(Math.max(0, state.getInt(REFRESH_KEY, 1)));
        diagram.setSourceChangeListener(source -> {
            if (mermaid) {
                editor.replaceText(source);
            }
        });
        diagram.setNodeDoubleClickListener(this::openTarget);
        diagram.setNodeDetailHandler(this::explain);
        diagram.setRenderedListener(() -> {
            drawing = false;
            Runnable waiting = whenShown;
            whenShown = null;
            if (waiting != null) {
                waiting.run();
            }
        });

        // Aufgeräumt wie die Textansicht (Angelo 30.11.2026): Neu zeichnen, Export, KI und Podcast unten neben der Lupe,
        // Zoom und Einpassen abgesetzt rechts neben dem Sprachwähler, Vorlesen oben auf Höhe des Chats.
        JLabel zoom = diagram.getZoomLabel();
        zoom.setFont(Comic.regular(12f));
        zoom.setForeground(Comic.MUTED);
        zoom.setPreferredSize(new Dimension(44, 24));
        zoom.setToolTipText("Vergrößerung");
        barTools = new JComponent[] {
                action(Glyph.REFRESH, "Neu zeichnen in dieser Vergrößerung", diagram::reRender),
                action(Glyph.EXPORT, "Diagramm exportieren (SVG oder PNG)", this::export),
                action(Glyph.SPARKLE, ASK_IN_CHAT, this::askInChat),
                podcastExtras};
        cornerTools = new JComponent[] {
                action(VisualIcons.minus(), "Verkleinern", diagram::zoomOut),
                zoom,
                action(Glyph.PLUS, "Vergrößern", diagram::zoomIn),
                action(Glyph.FIT, "Einpassen", diagram::fit)};
        headTools = new JComponent[] {readAloud.orb(), podcastTools};
        // Wird der Editor geschlossen, endet auch das Vorlesen und der Podcast (nicht nur beim Umschalten der Ansicht)
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.DISPLAYABILITY_CHANGED) != 0 && !isDisplayable()) {
                readAloud.close();
                if (presenting) {
                    present(false);
                }
            }
        });
        // Ein Play-Knopf wie in der Leseansicht der Wissensquellen (Angelo 30.11.2026): in der Diagrammansicht liest er
        // die Erklärung vor, in der Podcast-Ansicht (Kopfhörer) spielt er den Podcast.
        podcastTools.setOpaque(false);
        podcastTools.add(podcast.orb());
        podcastTools.setVisible(false);
        podcastExtras.setOpaque(false);
        podcastExtras.add(podcast.transcriptCopy());
        podcastExtras.add(podcast.footTools());
        podcastExtras.setVisible(false);
        sideTools = buildSideTools();

        add(plate, BorderLayout.NORTH);
        if (editor.sidePanelsDetached()) {
            // Der Arbeitsbereich hat eine Seitenleiste: dort stehen die Werkzeuge als Reiter, die Gliederung ist schon
            // ein Reiter und zeigt in dieser Ansicht das gewählte Element im Diagramm. Nichts rechts vom Diagramm.
            editor.outlineChooser(this::showElement);
            add(diagram, BorderLayout.CENTER);
        } else {
            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, diagram, sidebar());
            split.setResizeWeight(1.0);
            split.setBorder(BorderFactory.createEmptyBorder());
            split.setDividerSize(6);
            add(split, BorderLayout.CENTER);
            SwingUtilities.invokeLater(() -> split.setDividerLocation(Math.max(200, split.getWidth() - 300)));
        }
    }

    private static IconButton action(javax.swing.Icon icon, String tooltip, Runnable run) {
        IconButton button = new IconButton(icon, tooltip);
        button.getAccessibleContext().setAccessibleName(tooltip);
        button.addActionListener(e -> run.run());
        return button;
    }

    @Override
    public JComponent[] barTools() {
        return barTools;
    }

    @Override
    public JComponent[] cornerTools() {
        return cornerTools;
    }

    @Override
    public JComponent[] headTools() {
        return headTools;
    }

    @Override
    public JComponent sideTools() {
        return sideTools;
    }

    /**
     * Bearbeiten, Übersicht und die Diagrammarten in der Fußleiste der Seitenleiste statt oben im Reiter (Angelo
     * 28.11.2026: der Platz oben gehört der Erklärung).
     */
    @Override
    public JComponent footTools() {
        return editor.sidePanelsDetached() ? iconRow : null;
    }

    /** Die Symbolknöpfe der Ansicht (Bearbeiten, Übersicht, Diagrammarten). */
    private JComponent iconRow;

    /** Ob der Editor Mermaid-Quelltext zeigt (Endung oder erstes Wort), dann wird er direkt gezeichnet. */
    static boolean isMermaid(DocumentEditor editor) {
        String name = editor.session().name().toLowerCase(java.util.Locale.ROOT);
        return name.endsWith(".mmd") || name.endsWith(".mermaid") || SourceDiagrams.isMermaid(editor.text());
    }

    /** Ob „Visuell“ für diesen Editor angeboten wird: Großrechner-Quelltext oder Mermaid (wie MainframeMate). */
    static boolean applies(DocumentEditor editor) {
        return editor.language().isPresent() || isMermaid(editor);
    }

    // ---- Seitenleiste --------------------------------------------------------------------------------------------

    /** Ohne Seitenleiste des Arbeitsbereichs (etwa FTP): Werkzeuge und Gliederung rechts neben dem Diagramm. */
    private JComponent sidebar() {
        JPanel outer = new JPanel(new BorderLayout());
        outer.setBackground(Comic.SURFACE);
        outer.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, Comic.LINE));
        outer.setPreferredSize(new Dimension(300, 200));
        outer.setMinimumSize(new Dimension(220, 100));
        JComponent center = sideTools;
        if (!mermaid) {
            JComponent outline = editor.outlineView(this::showElement);
            registeredOutline = outline;
            JSplitPane parts = new JSplitPane(JSplitPane.VERTICAL_SPLIT, center, outline);
            parts.setResizeWeight(0.5);
            parts.setBorder(BorderFactory.createEmptyBorder());
            parts.setDividerSize(6);
            center = parts;
        }
        outer.add(center, BorderLayout.CENTER);
        return outer;
    }

    /** Die Werkzeuge der Ansicht: Bearbeiten, Übersicht, Diagrammart, Mindmap-Tiefe, Angaben zum gewählten Element. */
    private JComponent buildSideTools() {
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.setOpaque(false);
        header.setBorder(new EmptyBorder(4, 4, 4, 4));
        JPanel row = new JPanel(new FlowLayout(editor.sidePanelsDetached() ? FlowLayout.CENTER : FlowLayout.LEFT, 2, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        // Bearbeiten nur für Mermaid-Quelltext, der gespeichert werden darf; Diagramme aus der Gliederung nur lesen
        editToggle.getAccessibleContext().setAccessibleName("Bearbeiten im Diagramm");
        editToggle.setVisible(mermaid && editor.editable());
        editToggle.addActionListener(e -> editing(!editToggle.marked()));
        row.add(editToggle);

        if (!mermaid) {
            collapseToggle.getAccessibleContext().setAccessibleName("Übersicht");
            showCollapse();
            collapseToggle.addActionListener(e -> {
                collapsed = !collapsed;
                // ausdrücklich gewählt: „Details einblenden“ gilt auch für große Quelltexte
                autoCollapse = false;
                AppState.shared().put(COLLAPSED_KEY, collapsed);
                showCollapse();
                generate();
            });
            row.add(collapseToggle);
            row.add(Box.createHorizontalStrut(8));
            for (DiagramType each : DiagramType.values()) {
                IconButton button = new IconButton(VisualIcons.diagramType(each), each.getLabel());
                button.getAccessibleContext().setAccessibleName(each.getLabel());
                button.marked(each == type);
                button.addActionListener(e -> {
                    type = each;
                    AppState.shared().put(TYPE_KEY, each.name());
                    typeButtons.forEach((key, other) -> other.marked(key == each));
                    generate();
                });
                typeButtons.put(each, button);
                row.add(button);
            }
        }
        iconRow = row;
        if (!editor.sidePanelsDetached()) {
            // Ohne Seitenleiste des Arbeitsbereichs (etwa FTP) gibt es keine gemeinsame Fußleiste: oben im Reiter
            header.add(row);
        }

        // Die Erklärung des gewählten Blocks in voller Höhe, als Markdown wie im Chat (Angelo 28.11.2026)
        JPanel holder = new com.aresstack.spaceharvester.app.ui.controls.ScrollColumn(new BorderLayout());
        holder.setBorder(new EmptyBorder(6, 8, 8, 8));
        holder.add(explanationView, BorderLayout.NORTH);
        // Markierter Text und Code der Erklärung lassen sich wie im Chat zitieren (Angelo 30.11.2026)
        explanationView.putClientProperty(com.aresstack.spaceharvester.app.ui.controls.CodeQuoteOverlay.ENABLED,
                Boolean.TRUE);
        javax.swing.JScrollPane detail = Comic.scroll(holder);
        detail.setBorder(BorderFactory.createEmptyBorder());
        detail.setHorizontalScrollBarPolicy(javax.swing.JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        explanationScroll = detail;
        showMarkdown(START_TEXT);
        diagram.setDetailChangeListener(this::detailChanged);

        // Unter der Erklärung nur die Felder zum Bearbeiten, und nur solange bearbeitet wird. Keine Statuszeile mehr
        // („N Knoten, M Kanten“, „Kacheln geladen“): Angelo 30.11.2026, das nimmt nur Platz weg. Was der Nutzer
        // wissen muss, steht in der Hinweisplatte über dem Diagramm.
        JPanel edit = diagram.getEditPanel();
        edit.setOpaque(false);
        edit.setVisible(false);

        JPanel tools = new JPanel(new BorderLayout());
        tools.setOpaque(false);
        if (header.getComponentCount() > 0) {
            tools.add(header, BorderLayout.NORTH);
        }
        tools.add(detail, BorderLayout.CENTER);
        tools.add(edit, BorderLayout.SOUTH);
        return tools;
    }

    static final String START_TEXT = "Ein Klick auf einen Block im Diagramm zeigt hier seine Erklärung.";

    private final com.aresstack.spaceharvester.app.ui.markdown.MarkdownMessageView explanationView =
            new com.aresstack.spaceharvester.app.ui.markdown.MarkdownMessageView(
                    com.aresstack.spaceharvester.app.ui.markdown.MarkdownTheme.forSurface(Comic.SURFACE),
                    com.aresstack.spaceharvester.app.ui.markdown.DesktopLinkOpener.systemDefault(),
                    com.aresstack.spaceharvester.app.ui.markdown.CachingMermaidImageRenderer.forChat());
    private javax.swing.JScrollPane explanationScroll;
    /** Ob der letzte Klick einen Block mit eigener Erklärung traf (sonst zeigt das Panel seine Angaben). */
    private boolean ownDetail;

    /** Text des Detailbereichs als Markdown, oben beginnend. */
    private void showMarkdown(String markdown) {
        explanationView.setMarkdown(markdown);
        if (explanationScroll != null) {
            SwingUtilities.invokeLater(() -> explanationScroll.getVerticalScrollBar().setValue(0));
        }
        // Erst nach dem Umbruch des neuen Textes: die erklärten Zeilen wieder gelb und im Bild
        SwingUtilities.invokeLater(this::applyCodeMark);
    }

    /**
     * Knoten ohne eigenen Quelltext (Start, Ende, Knoten eines Mermaid-Diagramms): nur der Hinweis, nie die Interna
     * des Panels wie Knoten-ID, Typ, Lage und Größe (Angelo 30.11.2026).
     */
    private void detailChanged() {
        if (!ownDetail) {
            showMarkdown(clickedNode == null ? START_TEXT : NO_SOURCE_TEXT);
        }
    }

    static final String NO_SOURCE_TEXT = "Zu diesem Element gibt es keinen eigenen Quelltext.";
    /** Der zuletzt angeklickte Knoten, {@code null} ohne. */
    private String clickedNode;

    /**
     * Die selten gebrauchten Einstellungen (Mindmap-Tiefe, Neu zeichnen ab Zoom-Änderung) im Ausklappmenü neben dem
     * Auge statt dauernd im Seitenbereich (Angelo 28.11.2026).
     */
    void showOptions(Component anchor) {
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.setBorder(new EmptyBorder(6, 8, 6, 8));
        box.setBackground(Comic.SURFACE);
        if (!mermaid) {
            box.add(depthRow());
        }
        box.add(advanced());
        menu.add(box);
        menu.show(anchor, 0, anchor.getHeight());
    }

    private JComponent depthRow() {
        JPanel depth = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        depth.setOpaque(false);
        depth.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel label = Comic.caption("Mindmap-Tiefe");
        label.setToolTipText("Rekursionstiefe für externe Aufrufe in der Mindmap (0 = keine Rekursion)");
        javax.swing.JComboBox<Integer> choice = Comic.combo();
        for (int value = 0; value <= 10; value++) {
            choice.addItem(value);
        }
        choice.setSelectedItem(mindmapDepth);
        choice.setToolTipText("0 = flach, 1 = direkte Aufrufe, 2+ = rekursiv");
        choice.getAccessibleContext().setAccessibleName("Mindmap-Tiefe");
        choice.addActionListener(e -> {
            int value = choice.getSelectedItem() instanceof Integer chosen ? chosen : mindmapDepth;
            if (value != mindmapDepth) {
                mindmapDepth = value;
                AppState.shared().put(DEPTH_KEY, value);
                if (type == DiagramType.MINDMAP) {
                    generate();
                }
            }
        });
        depth.add(label);
        depth.add(choice);
        return depth;
    }

    /** Neu-Rastern beim Zoomen (in MainframeMate unter Einstellungen › Allgemein). */
    private JComponent advanced() {
        JPanel content = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        content.setOpaque(false);
        content.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel label = Comic.caption("Neu zeichnen ab Zoom-Änderung (%)");
        label.setToolTipText("Nach dem Zoomen schärfer neu zeichnen, wenn sich der Zoom um so viele Prozentpunkte "
                + "geändert hat; 0 = aus");
        int current = Math.max(0, AppState.shared().getInt(REFRESH_KEY, 1));
        javax.swing.JComboBox<Integer> spinner = Comic.combo();
        java.util.TreeSet<Integer> values = new java.util.TreeSet<>(java.util.List.of(0, 1, 2, 5, 10, 20, 50, 100));
        values.add(Math.min(100, current));
        values.forEach(spinner::addItem);
        spinner.setSelectedItem(Math.min(100, current));
        spinner.getAccessibleContext().setAccessibleName("Neu zeichnen ab Zoom-Änderung in Prozent");
        spinner.addActionListener(e -> {
            int value = spinner.getSelectedItem() instanceof Integer chosen ? chosen : current;
            AppState.shared().put(REFRESH_KEY, value);
            diagram.setAutoRefreshThresholdPercent(value);
        });
        content.add(label);
        content.add(spinner);
        return content;
    }

    private void showCollapse() {
        collapseToggle.marked(collapsed);
        collapseToggle.setToolTipText(collapsed ? "Details einblenden (vollständiges Diagramm)"
                : "Übersicht (kompaktes Diagramm)");
    }

    private JComponent registeredOutline;
    /** Nur die erste Erzeugung darf große Quelltexte von sich aus kompakt zeigen. */
    private boolean autoCollapse = true;

    private Runnable back;

    /** Was „Zurück zum Text“ tut (VisualAction: Knopf zurücksetzen und diese Ansicht freigeben). */
    void onBack(Runnable action) {
        back = action;
    }

    private void goBack() {
        if (back != null) {
            back.run();
        } else {
            editor.showText();
        }
    }

    /**
     * Die Ansicht wird nicht mehr gebraucht (zurück zum Text oder ersetzt): Gliederung abmelden, damit der Editor weder
     * sie noch dieses Diagramm (Bild, SVG, Kacheln) festhält; laufende Erzeugung verwerfen.
     */
    void dispose() {
        if (editor.sidePanelsDetached()) {
            editor.outlineChooser(null);
        }
        if (registeredOutline != null) {
            editor.releaseOutlineView(registeredOutline);
            registeredOutline = null;
        }
        readAloud.close();
        podcast.close();
        whenShown = null;
        ticket++;
        stopLabelling();
        cancelPending();
    }

    // ---- Podcast-Ansicht -------------------------------------------------------------------------------------------

    /**
     * Schaltet in die Podcast-Ansicht oder zurück (Angelo 28.11.2026: „eher wie so eine Präsentationsumgebung, deswegen
     * muss man da schon rein switchen“). Dort stehen der runde Knopf des Podcasts, das Transkript und die Schalter der
     * Zeitleiste; erst Play liest das Programm und startet den Podcast. Zurück beendet die Wiedergabe.
     */
    void present(boolean on) {
        presenting = on;
        podcastTools.setVisible(on);
        podcastExtras.setVisible(on);
        readAloud.show(!on);
        if (on) {
            podcast.show(new DiagramPodcast.Subject(programId(), this::program));
        } else {
            podcast.close();
            clearCodeMark();
        }
        presented.accept(on);
        revalidate();
        repaint();
    }

    /** Wer den Wechsel der Ansicht erfährt (der Umschalter an der Adresszeile). */
    void onPresent(java.util.function.Consumer<Boolean> listener) {
        presented = listener == null ? on -> { } : listener;
    }

    boolean presenting() {
        return presenting;
    }

    /** Die Kennung des Programms für den Podcast: Ablage und Ort des Dokuments. */
    private String programId() {
        String location = editor.session().location();
        return editor.session().store().id() + '\n' + (location == null || location.isBlank()
                ? editor.session().name() : location);
    }

    /**
     * Liest das Programm für den Podcast (blockiert, nie auf dem EDT): die nummerierten Schritte des Ablaufs mit ihrer
     * KI-Beschriftung (dieselbe, die das Diagramm zeigt), was die Mindmap zeigt, und aus den Querverweisen, wer das
     * Programm aufruft und was es aufruft.
     */
    com.aresstack.spaceharvester.application.podcast.PagePodcasts.Program program() {
        String text = editor.text();
        String name = editor.session().name();
        Optional<SourceLanguage> language = editor.language();
        var outline = editor.cobolDiagramOutline(text).get();
        boolean ai = VisualAction.aiAvailable();
        SourceDiagrams.Result flow = SourceDiagrams.generate(text, name, language, DiagramType.FLOWCHART,
                mindmapDepth, collapsed, false, targets, outline, ai);
        SourceDiagrams.Result mindmap = SourceDiagrams.generate(text, name, language, DiagramType.MINDMAP,
                mindmapDepth, collapsed, false, targets, outline, false);
        var relations = editor.shownRelations();
        String map = OutlineToMermaidConverter.withCallers(mindmap.mermaid().orElse(""),
                relations.callers().root().orElse(null), mindmapDepth);
        return ProgramMaterial.program(programId(), name, language.map(Enum::name).orElse(null), text, flow.details(),
                map, relations, views());
    }

    // ---- Werkzeuge (DiagramTools) ----------------------------------------------------------------------------------

    @Override
    public java.util.List<com.aresstack.spaceharvester.application.podcast.PodcastWriter.View> views() {
        return ProgramMaterial.views(java.util.Arrays.stream(DiagramType.values())
                .filter(each -> each != DiagramType.ER_DIAGRAM || type == DiagramType.ER_DIAGRAM).toList());
    }

    @Override
    public String view() {
        return type.getLabel();
    }

    @Override
    public String stepView() {
        return DiagramType.FLOWCHART.getLabel();
    }

    @Override
    public boolean showView(String view, Runnable shown) {
        DiagramType wanted = null;
        for (DiagramType each : DiagramType.values()) {
            if (each.getLabel().equalsIgnoreCase(view == null ? "" : view.strip())) {
                wanted = each;
            }
        }
        if (wanted == null || mermaid) {
            return false;
        }
        if (wanted == type && drawing) {
            whenShown = shown; // wird gerade gezeichnet: danach zeigen, die neueste Bitte gilt
            return true;
        }
        if (wanted == type && diagram.hasDiagram()) {
            whenShown = null;
            shown.run();
            return true;
        }
        // Gezeigt, nicht gemerkt: die eigene Wahl des Benutzers bleibt die Vorgabe für das nächste Öffnen.
        type = wanted;
        DiagramType chosen = wanted;
        typeButtons.forEach((key, button) -> button.marked(key == chosen));
        whenShown = shown;
        drawing = true;
        generate();
        return true;
    }

    @Override
    public int markSteps(java.util.List<Integer> steps) {
        markedStep = steps.isEmpty() ? 0 : steps.get(0);
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (int step : steps) {
            details.forEach((id, detail) -> {
                if (detail.number() == step && !ids.contains(id)) {
                    ids.add(id);
                }
            });
        }
        return marked(ids);
    }

    /** Ob die Werkzeuge gerade selbst markieren (dann ist die Auswahl kein Klick des Benutzers). */
    private boolean marking;

    private int marked(java.util.List<String> ids) {
        marking = true;
        try {
            return diagram.markNodes(ids);
        } finally {
            marking = false;
        }
    }

    @Override
    public int markNodes(java.util.List<String> names) {
        var rendered = diagram.getDiagram();
        if (rendered == null) {
            return 0;
        }
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (String name : names) {
            String wanted = name == null ? "" : name.strip().toLowerCase(java.util.Locale.ROOT);
            if (wanted.isEmpty()) {
                continue;
            }
            for (var node : rendered.getNodes()) {
                String label = node.getLabel() == null ? "" : node.getLabel().toLowerCase(java.util.Locale.ROOT);
                String id = node.getId() == null ? "" : node.getId().toLowerCase(java.util.Locale.ROOT);
                if ((label.contains(wanted) || id.equals(wanted)) && !ids.contains(node.getId())) {
                    ids.add(node.getId());
                }
            }
        }
        return marked(ids);
    }

    @Override
    public void fit() {
        clearCodeMark();
        marked(java.util.List.of());
        diagram.fit();
    }

    /** Die markierten Programmzeilen {@code [von, bis]}, {@code null} ohne. */
    private int[] codeMark;
    /** Der zuletzt markierte Schritt, 0 ohne. */
    private int markedStep;
    /** Die gelben Hervorhebungen im Quelltext des Schritts, je Textfeld. */
    private final java.util.List<java.util.Map.Entry<javax.swing.text.JTextComponent, Object>> codeTags =
            new java.util.ArrayList<>();

    @Override
    public int markCode(int from, int to) {
        java.util.Map<Integer, int[]> ranges = stepLines();
        int step = ProgramMaterial.stepFor(ranges, from, to);
        if (step <= 0) {
            return 0;
        }
        codeMark = new int[] {from, to};
        if (step != markedStep || selected == null || selected.number() != step) {
            markSteps(java.util.List.of(step)); // zeigt den Schritt; seine Darstellung markiert dann die Zeilen
        }
        applyCodeMark();
        return step;
    }

    /** Die Zeilen der Schritte, gemerkt für denselben Ablauf und denselben Text. */
    private java.util.Map<Integer, int[]> stepLines = java.util.Map.of();
    private Object stepLinesFor;
    private String stepLinesText;

    private java.util.Map<Integer, int[]> stepLines() {
        String text = editor.text();
        if (stepLinesFor != details || !java.util.Objects.equals(stepLinesText, text)) {
            stepLines = ProgramMaterial.stepLines(text, details);
            stepLinesFor = details;
            stepLinesText = text;
        }
        return stepLines;
    }

    @Override
    public int stepOf(int from, int to) {
        return ProgramMaterial.stepFor(stepLines(), from, to);
    }

    private void clearCodeMark() {
        codeMark = null;
        markedStep = 0;
        applyCodeMark();
    }

    /**
     * Hebt die markierten Zeilen im Quelltext des gezeigten Schritts gelb hervor (dieselbe Farbe wie die Marke des
     * Podcasts) und rollt sie ins Bild; nach jedem neuen Text im Seitenbereich erneut.
     */
    private void applyCodeMark() {
        for (var tag : codeTags) {
            tag.getKey().getHighlighter().removeHighlight(tag.getValue());
        }
        codeTags.clear();
        var shown = selected;
        if (codeMark == null || shown == null || shown.number() <= 0) {
            return;
        }
        int[] range = stepLines().get(shown.number());
        if (range == null) {
            return;
        }
        String[] program = editor.text().replace("\r", "").split("\n", -1);
        java.util.List<String> wanted = new java.util.ArrayList<>();
        for (int line = Math.max(codeMark[0], range[0]); line <= Math.min(codeMark[1], Math.min(range[1],
                program.length)); line++) {
            if (!program[line - 1].isBlank()) {
                wanted.add(program[line - 1].strip());
            }
        }
        if (wanted.isEmpty()) {
            return;
        }
        var painter = new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(
                com.aresstack.spaceharvester.app.ui.theme.AppColors.of("app.PagePodcastPictures.mark"));
        java.awt.Rectangle first = null;
        javax.swing.text.JTextComponent firstIn = null;
        for (javax.swing.text.JTextComponent text : textComponents(explanationView)) {
            String content = text.getText();
            if (content == null || !content.contains(wanted.get(0))) {
                continue;
            }
            int at = 0;
            for (String line : wanted) {
                int found = content.indexOf(line, at);
                if (found < 0) {
                    continue;
                }
                int start = content.lastIndexOf('\n', found) + 1;
                int end = found + line.length();
                try {
                    codeTags.add(java.util.Map.entry(text, text.getHighlighter().addHighlight(start, end, painter)));
                    if (first == null) {
                        var shape = text.modelToView2D(start);
                        first = shape == null ? null : shape.getBounds();
                        firstIn = text;
                    }
                } catch (javax.swing.text.BadLocationException e) {
                    // der Text hat sich inzwischen geändert; die nächste Darstellung markiert neu
                }
                at = end;
            }
            break;
        }
        if (first != null) {
            firstIn.scrollRectToVisible(new java.awt.Rectangle(first.x, Math.max(0, first.y - 24), first.width,
                    first.height + 48));
        }
    }

    private static java.util.List<javax.swing.text.JTextComponent> textComponents(java.awt.Container root) {
        java.util.List<javax.swing.text.JTextComponent> found = new java.util.ArrayList<>();
        for (Component child : root.getComponents()) {
            if (child instanceof javax.swing.text.JTextComponent text) {
                found.add(text);
            } else if (child instanceof java.awt.Container container) {
                found.addAll(textComponents(container));
            }
        }
        return found;
    }

    // ---- Erzeugen --------------------------------------------------------------------------------------------------

    /** Erzeugt das Diagramm aus dem aktuellen Text neu (im Hintergrund) und zeichnet es. */
    void generate() {
        plate.dismiss();
        diagram.setLoading();
        long mine = ++ticket;
        stopLabelling();
        String text = editor.text();
        String name = editor.session().name();
        Optional<SourceLanguage> language = editor.language();
        var preparedOutline = editor.cobolDiagramOutline(text);
        DiagramType wanted = type;
        int depth = mindmapDepth;
        var callers = editor.shownRelations().callers().root().orElse(null);
        boolean compact = collapsed;
        boolean auto = autoCollapse;
        // Große Quelltexte nur beim Öffnen automatisch kompakt (wie MainframeMate), danach entscheidet der Schalter
        autoCollapse = false;
        // Sofort zeichnen, nicht auf die KI warten (Angelo 30.11.2026): Blöcke und Nummern stehen gleich da, die
        // Titel der KI werden nachträglich eingesetzt, zuerst die der Blöcke, die man gerade sieht.
        boolean ai = !mermaid && VisualAction.aiAvailable();
        // Zweig „Aufgerufen von“ aus den Querverweisen, die schon vorliegen (UX-Manager 28.11.2026), in jeder Fassung
        java.util.function.UnaryOperator<SourceDiagrams.Result> finish = made -> {
            if (made.type() != DiagramType.MINDMAP || made.mermaid().isEmpty()) {
                return made;
            }
            return new SourceDiagrams.Result(Optional.of(OutlineToMermaidConverter.withCallers(
                    made.mermaid().get(), callers, depth)), made.type(), made.collapsed(), made.details(),
                    made.waiting());
        };
        new SwingWorker<SourceDiagrams.Labelling, Void>() {
            @Override
            protected SourceDiagrams.Labelling doInBackground() {
                if (mermaid) {
                    String trimmed = text == null ? "" : text.trim();
                    return SourceDiagrams.Labelling.of(new SourceDiagrams.Result(
                            trimmed.isEmpty() ? Optional.empty() : Optional.of(trimmed), wanted, false));
                }
                return SourceDiagrams.labelling(text, name, language, wanted, depth, compact, auto, targets,
                        preparedOutline.get(), ai, null);
            }

            @Override
            protected void done() {
                if (mine != ticket) {
                    return;
                }
                SourceDiagrams.Labelling labelling;
                SourceDiagrams.Result result;
                try {
                    labelling = get();
                    result = finish.apply(labelling.first());
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    diagram.setMermaidSource(null);
                    drawing = false;
                    plate.show("Diagramm nicht erzeugbar: " + cause.getMessage(), "Zurück zum Text", DiagramView.this::goBack);
                    return;
                }
                if (result.mermaid().isEmpty()) {
                    diagram.setMermaidSource(null);
                    drawing = false;
                    plate.show("Kein Diagramm erzeugbar – die Datei enthält keine erkennbare Struktur.",
                            "Zurück zum Text", DiagramView.this::goBack);
                    return;
                }
                if (!mermaid && result.collapsed() != collapsed) {
                    // Große Modelle zeigt MainframeMate zuerst kompakt und merkt sich das für die nächsten Typen
                    collapsed = result.collapsed();
                    showCollapse();
                }
                details = result.details();
                diagram.setMermaidSource(result.mermaid().get());
                diagram.setWaitingNodes(result.waiting());
                if (result.type() != wanted && language.orElse(null) == SourceLanguage.COBOL
                        && (wanted == DiagramType.FLOWCHART || wanted == DiagramType.SEQUENCE)) {
                    plate.show("COBOL: Statische Struktur und Aufrufbeziehungen – der tatsächliche Ablauf "
                            + "ist noch nicht vollständig analysiert.", null, null);
                }
                if (labelling.asks()) {
                    label(mine, labelling, finish);
                }
            }
        }.execute();
    }

    /** Die laufende Beschriftung durch die KI, {@code null} ohne. */
    private SourceDiagrams.Labelling labelling;

    /** Fragen der KI und das Neuzeichnen mit ihren Antworten laufen hier, nie im EDT. */
    private static final java.util.concurrent.ExecutorService LABELLING =
            java.util.concurrent.Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable, "diagramm-beschriftung");
                thread.setDaemon(true);
                return thread;
            });

    private void stopLabelling() {
        if (labelling != null) {
            labelling.cancel();
        }
        labelling = null;
        if (stopRetryNotes != null) {
            stopRetryNotes.run();
            stopRetryNotes = null;
        }
    }

    /** Meldet sich von den Hinweisen „KI-Dienst nicht erreichbar“ ab; {@code null} ohne laufende Beschriftung. */
    private Runnable stopRetryNotes;
    /** Ob die Platte gerade „nicht erreichbar, neuer Versuch …“ zeigt. */
    private boolean retrying;

    /** Text der Platte, solange der KI-Dienst nicht erreichbar ist. */
    static String retryText(DiagramLabels.Retry retry) {
        long seconds = Math.max(1, java.util.concurrent.TimeUnit.MILLISECONDS.toSeconds(retry.waitMillis()));
        return "KI-Dienst gerade nicht erreichbar (" + retry.problem() + ") – neuer Versuch in " + seconds
                + " s, die Beschriftung läuft weiter.";
    }

    /**
     * Setzt die Titel der KI nachträglich ein: Die Fragen laufen, die der Blöcke im Ausschnitt zuerst; nach jeder
     * Antwort wird neu gezeichnet, ohne Ausschnitt und Auswahl zu verlieren. Kommen Antworten, während noch gezeichnet
     * wird, nimmt das nächste Zeichnen sie alle auf einmal mit.
     */
    private void label(long mine, SourceDiagrams.Labelling running,
            java.util.function.UnaryOperator<SourceDiagrams.Result> finish) {
        labelling = running;
        java.util.concurrent.atomic.AtomicBoolean drawing = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicBoolean dirty = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable[] redraw = new Runnable[1];
        redraw[0] = () -> {
            if (mine != ticket || !drawing.compareAndSet(false, true)) {
                return;
            }
            dirty.set(false);
            LABELLING.execute(() -> {
                SourceDiagrams.Result made;
                try {
                    made = finish.apply(running.draw());
                } catch (RuntimeException e) {
                    made = null;
                }
                SourceDiagrams.Result now = made;
                SwingUtilities.invokeLater(() -> {
                    Runnable drawn = () -> {
                        if (mine == ticket && now != null) {
                            diagram.setWaitingNodes(now.waiting());
                        }
                        drawing.set(false);
                        if (dirty.get()) {
                            redraw[0].run();
                        }
                    };
                    if (mine != ticket || now == null || now.mermaid().isEmpty()) {
                        drawn.run();
                        return;
                    }
                    details = now.details();
                    titleArrived();
                    diagram.updateMermaidSource(now.mermaid().get(), drawn);
                });
            });
        };
        Runnable answered = () -> {
            dirty.set(true);
            redraw[0].run();
        };
        // Ist der KI-Dienst gerade nicht erreichbar, wiederholt die Beschriftung mit wachsender Pause; die Platte sagt
        // es, solange es dauert, und verschwindet mit der nächsten Antwort
        Runnable unsubscribe = VisualAction.onLabelRetry(retry -> SwingUtilities.invokeLater(() -> {
            if (mine != ticket) {
                return;
            }
            if (retry == null) {
                if (retrying) {
                    retrying = false;
                    plate.dismiss();
                }
                return;
            }
            retrying = true;
            plate.show(retryText(retry), null, null);
        }));
        stopRetryNotes = unsubscribe;
        LABELLING.execute(() -> {
            VisualAction.takeLabelProblem();
            try {
                running.run(diagram::visibleNodeIds, answered);
            } finally {
                unsubscribe.run();
            }
            String problem = VisualAction.takeLabelProblem();
            answered.run(); // die letzte Fassung, auch wenn die KI ausgeschaltet wurde
            SwingUtilities.invokeLater(() -> {
                if (mine == ticket && problem != null) {
                    plate.show("KI-Beschriftung nicht vollständig (" + problem
                            + ") – Blöcke ohne KI-Antwort tragen die einfache Beschriftung.", null, null);
                }
            });
        });
    }

    /** Was beim Klick auf einen Knoten im Detailbereich steht, je Mermaid-ID (aus der letzten Erzeugung). */
    private java.util.Map<String, com.aresstack.spaceharvester.mainframe.diagram.FlowLabels.Detail> details =
            java.util.Map.of();
    /** Der zuletzt angeklickte Block mit Quelltext, {@code null} ohne. */
    private com.aresstack.spaceharvester.mainframe.diagram.FlowLabels.Detail selected;
    /** Mermaid-ID des zuletzt angeklickten Blocks, {@code null} ohne. */
    private String selectedId;
    /** Die Erklärung, die gerade unter dem gewählten Block steht ({@code null} = keine). */
    private String shownExplanation;

    static final String ASK_IN_CHAT = "Gewählten Block im Chat erklären lassen (mit Zugriff auf Programme und Suche)";

    /**
     * Detailbereich für einen angeklickten Knoten (Angelo 28.11.2026: die Erklärung gehört hierher, nicht als Notiz
     * ins Diagramm): Schritt mit Nummer und Titel, die Zeilen, die Erklärung der KI und der Quelltext. Die Erklärung
     * wird erst beim Klick erfragt, damit das Diagramm nicht auf sie wartet; ein zweiter Klick nimmt sie aus dem
     * Zwischenspeicher der KI-Beschriftung.
     */
    private boolean explain(String nodeId) {
        var detail = nodeId == null ? null : details.get(nodeId);
        clickedNode = nodeId;
        selected = detail;
        selectedId = detail == null ? null : nodeId;
        ownDetail = detail != null;
        readAloud.explained(null); // ein neuer Klick löst das laufende Vorlesen ab
        if (!marking && presenting && detail != null && detail.number() > 0) {
            // Angelo 30.11.2026: ein angeklickter Schritt springt im laufenden Podcast dorthin, wo er erklärt wird
            podcast.jumpToStep(detail.number());
        }
        if (detail == null) {
            cancelPending();
            return false;
        }
        var summarizer = com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter
                .blockLabelSummarizer();
        boolean ai = detail.purpose() != null && VisualAction.aiAvailable() && summarizer != null;
        showDetail(detail, ai ? "KI erklärt den Abschnitt …" : null);
        if (!ai) {
            return true;
        }
        int length = com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter.labelLayout()
                .detailLength();
        if (pending != null && nodeId.equals(pendingFor) && !pending.isDone()) {
            return true; // dieselbe Frage läuft schon, ihre Antwort kommt hierher
        }
        cancelPending();
        pendingFor = nodeId;
        // Eigener Faden statt SwingWorker: eine langsame Antwort hält das Zeichnen von Diagrammen nicht auf, und eine
        // überholte Frage wird abgebrochen statt nur ihre Antwort verworfen.
        pending = EXPLAINING.submit(() -> {
            VisualAction.takeLabelProblem();
            String text = summarizer.describe(detail.code(), length, detail.purpose());
            String problem = VisualAction.takeLabelProblem();
            SwingUtilities.invokeLater(() -> explained(nodeId, text, problem));
        });
        return true;
    }

    /** Die Erklärung des Blocks {@code nodeId} ist da (auf dem EDT); gilt nur, solange der Block gewählt ist. */
    private void explained(String nodeId, String text, String problem) {
        if (selected == null || !nodeId.equals(selectedId)) {
            return; // inzwischen ein anderer Block gewählt
        }
        var detail = selected;
        boolean explained = text != null && !text.isBlank();
        showDetail(detail, explained ? text.strip()
                : "Keine Erklärung" + (problem == null ? "" : " (" + problem + ")") + ".");
        if (explained) {
            readAloud.explained(text.strip());
        }
        if (explained && explainedListener != null) {
            explainedListener.accept(text.strip());
        }
    }

    private void cancelPending() {
        if (pending != null) {
            pending.cancel(true);
        }
        pending = null;
        pendingFor = null;
    }

    /** Fragen nach Erklärungen, je Ansicht höchstens eine laufende (eine überholte wird abgebrochen). */
    private static final java.util.concurrent.ExecutorService EXPLAINING =
            java.util.concurrent.Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable, "diagramm-erklaerung");
                thread.setDaemon(true);
                return thread;
            });
    private java.util.concurrent.Future<?> pending;
    /** Der Block, nach dessen Erklärung gerade gefragt wird. */
    private String pendingFor;

    private java.util.function.Consumer<String> explainedListener;

    /**
     * Hört die fertige Erklärung eines angeklickten Blocks, nur den reinen Text ohne Überschrift und Quelltext (etwa
     * zum Vorlesen); auf dem EDT. {@code null} meldet ab.
     */
    void onExplained(java.util.function.Consumer<String> listener) {
        explainedListener = listener;
    }

    /** Sprache des Quelltexts als Kennung des Codeblocks („natural“, „cobol“, „jcl“), leer ohne erkannte Sprache. */
    private String fence() {
        return editor.language().map(l -> l.label().toLowerCase(java.util.Locale.ROOT)).orElse("");
    }

    /** Schreibt einen Block in den Detailbereich: Schritt, Zeilen, Erklärung ({@code null} = keine), Quelltext. */
    private void showDetail(com.aresstack.spaceharvester.mainframe.diagram.FlowLabels.Detail detail,
            String explanation) {
        shownExplanation = explanation;
        showMarkdown(detailText(detail, explanation, fence()));
    }

    /**
     * Neue Antworten der KI sind da: Hat der gewählte Block jetzt seinen Titel, steht er auch oben in der Erklärung,
     * ohne dass der Text nach oben springt.
     */
    private void titleArrived() {
        if (selected == null || selectedId == null) {
            return;
        }
        var now = details.get(selectedId);
        if (now == null || java.util.Objects.equals(now.title(), selected.title())) {
            return;
        }
        selected = now;
        explanationView.setMarkdown(detailText(now, shownExplanation, fence()));
    }

    /**
     * Text des Detailbereichs als Markdown: Schritt und Titel als Überschrift, die Zeilen, die Erklärung und der
     * Quelltext als Codeblock. Die Nummer steht als „Schritt 3“ da, nicht als ③: das Kreiszeichen fehlt der Schrift
     * des Seitenbereichs und erschien als Kästchen.
     */
    static String detailText(com.aresstack.spaceharvester.mainframe.diagram.FlowLabels.Detail detail,
            String explanation) {
        return detailText(detail, explanation, "");
    }

    /**
     * Wie oben; {@code language} steht am Codeblock (etwa „natural“), damit die Code-Box den Quelltext so hervorhebt
     * wie der Editor (Angelo 30.11.2026).
     */
    static String detailText(com.aresstack.spaceharvester.mainframe.diagram.FlowLabels.Detail detail,
            String explanation, String language) {
        StringBuilder text = new StringBuilder("### ");
        if (detail.number() > 0) {
            text.append("Schritt ").append(detail.number());
            if (detail.title() != null) {
                text.append(": ").append(detail.title());
            }
            text.append("\n\n*").append(detail.heading()).append("*\n\n");
        } else {
            text.append(detail.heading()).append("\n\n");
        }
        if (explanation != null) {
            text.append(explanation).append("\n\n");
        }
        text.append("**Quelltext**\n\n```").append(language == null ? "" : language).append('\n').append(detail.code().replace("```", "` ` `")).append("\n```\n");
        return text.toString();
    }

    /**
     * Fragt im Chat des Bereichs nach dem gewählten Block: derselbe Chat mit derselben Werkzeugschleife, die KI holt
     * sich das ganze Programm, aufgerufene und aufrufende Programme und Suchtreffer selbst (Angelo 28.11.2026).
     */
    private void askInChat() {
        var detail = selected;
        if (detail == null) {
            plate.show("Erst einen Block im Diagramm anklicken.", null, null);
            return;
        }
        String question = "Erkläre mir diesen Abschnitt aus " + editor.session().name() + " (" + detail.heading()
                + "): wozu ist er da, und wie passt er in das ganze Programm und die Programme, die es aufruft oder "
                + "die es aufrufen? Hole dir dazu selbst, was du brauchst. "
                + (detail.purpose() == null ? "" : detail.purpose());
        if (!VisualAction.askInChat(question, detail.code(), editor.session().name() + " – " + detail.heading())) {
            plate.show("Der Abschnitt steht als Zitat im Chat; bitte dort fragen.", null, null);
        }
    }

    private void showElement(JclElement element) {
        if (element != null && element.getName() != null && !element.getName().isEmpty() && diagram.hasDiagram()) {
            diagram.navigateToElement(element.getName());
        }
    }

    private void openTarget(String label) {
        if (label == null || label.isBlank()) {
            return;
        }
        String name = CallTargets.clean(label);
        var function = SystemFunctionsStore.shared().lookup().get(name.toUpperCase(java.util.Locale.ROOT));
        if (function != null) {
            // Systemfunktion (IDCAMS, IEFBR14, …): Wikipedia-Artikel wie in MainframeMate
            openWikipedia(function);
            return;
        }
        new SwingWorker<Boolean, Void>() {
            @Override
            protected Boolean doInBackground() {
                return targets.open(label);
            }

            @Override
            protected void done() {
                boolean opened;
                try {
                    opened = get();
                } catch (Exception e) {
                    opened = false;
                }
                if (!opened) {
                    plate.show("„" + name + "“ nicht gefunden (weder offen noch neben dieser Datei).", null, null);
                }
            }
        }.execute();
    }

    private void openWikipedia(com.aresstack.spaceharvester.mainframe.diagram.SystemFunction function) {
        String url = function.wikipediaUrl();
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() {
                try {
                    if (!java.awt.Desktop.isDesktopSupported()
                            || !java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                        return "kein Browser verfügbar (" + url + ")";
                    }
                    java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
                    return null;
                } catch (Exception e) {
                    return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
            }

            @Override
            protected void done() {
                String problem;
                try {
                    problem = get();
                } catch (Exception e) {
                    problem = e.getMessage();
                }
                if (problem != null) {
                    plate.show("Wikipedia nicht geöffnet: " + problem, null, null);
                }
            }
        }.execute();
    }

    private void export() {
        if (!diagram.hasDiagram()) {
            plate.show("Noch kein Diagramm zum Exportieren.", null, null);
            return;
        }
        String base = editor.session().name();
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        String exportText = editor.text();
        String exportName = editor.session().name();
        Optional<SourceLanguage> exportLanguage = editor.language();
        var exportOutline = editor.cobolDiagramOutline(exportText);
        Runnable fullRegenerator = mermaid ? null : () -> {
            // Vollständiges (nicht kompaktes) Diagramm für den Export, wie MainframeMate
            SourceDiagrams.Result full = SourceDiagrams.generate(exportText, exportName,
                    exportLanguage, type, mindmapDepth, false, false, targets, exportOutline.get());
            full.mermaid().ifPresent(diagram::setMermaidSource);
        };
        Frame owner = (Frame) SwingUtilities.getAncestorOfClass(Frame.class, this);
        MermaidExportDialog dialog = new MermaidExportDialog(owner, diagram, base, collapsed, fullRegenerator);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private static DiagramType restoreType(AppState state) {
        String value = state.get(TYPE_KEY);
        if (value != null) {
            try {
                return DiagramType.valueOf(value);
            } catch (IllegalArgumentException ignored) {
                // Vorgabe
            }
        }
        return DiagramType.STRUCTURE;
    }

    // ---- Suche (Suchzeile des Editors) -----------------------------------------------------------------------------

    @Override
    public int search(String query) {
        return diagram.hasDiagram() ? diagram.searchAndHighlight(query) : 0;
    }

    @Override
    public String step(int direction) {
        int count = direction < 0 ? diagram.searchPrev() : diagram.searchNext();
        return count == 0 ? null : diagram.getSearchResultIndex() + " / " + count;
    }

    @Override
    public void clearSearch() {
        diagram.clearSearch();
        editing(false);
    }

    /**
     * Bearbeiten an oder aus, an einer Stelle: Knopf, Diagramm und die Felder zum Bearbeiten unter der Erklärung
     * (vorher las ein zweiter Zuhörer den alten Zustand, weil Swing Zuhörer rückwärts aufruft).
     */
    /** Der Knopf „Bearbeiten“ (Tests). */
    com.aresstack.spaceharvester.app.ui.IconButton editToggle() {
        return editToggle;
    }

    void editing(boolean on) {
        editToggle.marked(on);
        diagram.setEditable(on);
        diagram.getEditPanel().setVisible(on);
    }

    // ---- für Tests -------------------------------------------------------------------------------------------------

    MermaidDiagramPanel diagram() {
        return diagram;
    }

    DiagramType type() {
        return type;
    }

    void chooseType(DiagramType next) {
        IconButton button = typeButtons.get(next);
        if (button != null) {
            button.doClick();
        }
    }

    String plateSentence() {
        return plate.sentence();
    }

    boolean mermaid() {
        return mermaid;
    }
}
