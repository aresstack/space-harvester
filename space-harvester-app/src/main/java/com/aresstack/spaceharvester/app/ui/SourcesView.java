package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.ui.controls.BusyOverlay;
import com.aresstack.spaceharvester.app.ui.controls.PopupHover;
import com.aresstack.enterpriseai.ui.comic.control.ComposerButton;
import com.aresstack.spaceharvester.app.runtime.AppRuntime;
import com.aresstack.spaceharvester.app.runtime.Workspace;
import com.aresstack.spaceharvester.app.settings.AppSettings;
import com.aresstack.spaceharvester.app.ui.controls.SectionHeader;
import com.aresstack.spaceharvester.app.settings.ConfigFileEditor;
import com.aresstack.spaceharvester.app.settings.SecretVault;
import com.aresstack.spaceharvester.app.settings.SourceDraft;
import com.aresstack.spaceharvester.app.settings.TrustStores;
import com.aresstack.spaceharvester.application.configuration.RefreshStrategy;
import com.aresstack.spaceharvester.application.configuration.SourceSyncOverride;
import com.aresstack.spaceharvester.application.configuration.SyncSettings;
import com.aresstack.spaceharvester.application.export.ExportPackageImport;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.spaceharvester.application.sources.HarvestSource;
import com.aresstack.spaceharvester.application.sources.Partition;
import com.aresstack.spaceharvester.application.sources.SourceCapability;
import com.aresstack.spaceharvester.application.sync.SpaceCatalog;
import com.aresstack.spaceharvester.application.sync.SyncMode;
import com.aresstack.spaceharvester.source.SourceSettingsConfig;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.RowSorter;
import javax.swing.Scrollable;
import javax.swing.ScrollPaneConstants;
import javax.swing.SortOrder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.GridBagLayout;
import java.awt.GridBagConstraints;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.function.Consumer;
import java.util.Arrays;
import com.aresstack.spaceharvester.app.ui.theme.AppColors;

/**
 * Wissensquellen, die Verwaltungszentrale: links je Quelle eine Karte mit Verbindungszeichen und Symbolknöpfen
 * (Einstellungen, entfernen, mehr), rechts die gewählte Quelle mit Textreitern: Spaces als Hauptinhalt mit dem
 * Kreispfeil für den vollständigen Abgleich am Space, Synchronisierung (Erkennung, Aktualisierung, Bereinigung),
 * Einstellungen (Geheimnisse nur als „gesetzt“) und die technischen Fähigkeiten. „Verbunden“ erscheint nur nach einer erfolgreichen
 * Prüfung.
 */
public final class SourcesView implements View {

    private final AppContext context;
    private final JPanel root = new JPanel(new BorderLayout());
    /** Die Quellenkarten; das Hauptfenster zeigt sie im linken Drawer statt des Explorers. */
    private final JPanel drawer = new JPanel(new BorderLayout(0, 6));
    private final List<AppSettings.SourceEntry> sources = new ArrayList<>();
    private final Map<String, SourceCard> cards = new LinkedHashMap<>();
    private final CardsPanel cardsPanel = new CardsPanel();
    private String selected;
    private final Feedback feedback = new Feedback();
    private final JPanel properties = new JPanel(new GridBagLayout());
    private final Map<String, EditableProperty> rows = new LinkedHashMap<>();
    private AppSettings.SourceEntry shown;
    /** Die Quelle, deren Spaces die Tabelle gerade zeigt. */
    private String spacesOf;
    private final Facts capabilities = new Facts();
    private final PillTabs tabs = new PillTabs();
    private final SpacesModel spacesModel = new SpacesModel();
    private final JTable spaces = Comic.table(new JTable(spacesModel));
    private final TableRowSorter<SpacesModel> sorter = new TableRowSorter<>(spacesModel);
    private final JTextField filter = Comic.field(14);
    private final JLabel spacesHint = Comic.muted(" ");
    final ComposerButton exportAll = Comic.button("Alle herunterladen",
            "Je Space dieser Quelle sofort einen Download starten; exportiert wird unter Aufträge");
    final ComposerButton exportMarked = Comic.button("Ausgewählte herunterladen",
            "Je angehaktem Space sofort einen Download starten; exportiert wird unter Aufträge");
    /** Kreispfeil am Space: vollständiger Abgleich des gewählten bzw. der angehakten Spaces, sofort angewendet. */
    final ComposerButton reconcile = Comic.button(Glyph.SYNC, "Bestand abgleichen",
            "Gewählten Space (oder alle angehakten) vollständig mit der Quelle abgleichen: neue Seiten aufnehmen, "
                    + "geänderte aktualisieren, verschobene neu zuordnen, gelöschte entfernen; je Space ein Auftrag");
    /** Nur den Seitenkatalog anlegen, ohne Inhalte; für Spaces, die der Cache noch nicht kennt. */
    final ComposerButton initialize = Comic.button("Initialisieren",
            "Seitenkatalog des gewählten Space (oder aller angehakten) anlegen, nur Kopfdaten, keine Inhalte");
    /** Änderungssuche seit dem letzten Lauf statt vollständiger Inventur. */
    final ComposerButton checkChanges = Comic.button("Änderungen prüfen",
            "Seit dem letzten Lauf geänderte und gelöschte Seiten abfragen und übernehmen; je Space ein Auftrag");
    final ComposerButton strategy = Comic.button("Strategie …", "Regeln für Erkennung, Aktualisierung und Bereinigung "
            + "unter „Synchronisierung“");
    private final JLabel spaceLine = Comic.muted(" ");
    /** Reiter „Synchronisierung“: was für die gewählte Quelle gilt. */
    final Facts syncFacts = new Facts();
    final ComposerButton editSourceRules = Comic.button(Glyph.PENCIL, "Diese Quelle anpassen …",
            "Erkennung, Aktualisierung und Bereinigung nur für diese Quelle ändern; „Wie global“ nimmt den gemeinsamen "
                    + "Wert");
    final ComposerButton editRules = Comic.button(Glyph.PENCIL, "Alle Quellen …",
            "Die gemeinsamen Werte aller Quellen ändern (auch unter Einstellungen › Cache)");
    /** Über den Werten: was der Reiter zeigt und wo sich die Werte ändern lassen. */
    private final JTextArea syncIntro = Comic.hint("So hält die App diese Quelle aktuell. Werte mit „(wie global)“ "
            + "stammen aus den gemeinsamen Regeln aller Quellen; ändern über die Knöpfe rechts.");
    /** Zeile unter der Maus für den runden Rand am Export-Knopf. */
    private int hoverRow = -1;
    private final ComposerButton add = Comic.primary("Quelle hinzufügen …",
            "Formular: Art, Adresse, Anmeldung, Zertifikate, Verbindungstest; schreibt die Konfigurationsdatei");
    private final JLabel title = new JLabel(" ");
    private final JLabel address = Comic.muted(" ");

    static final String SPACES = "Spaces";
    static final String SETTINGS = "Einstellungen";
    static final String CAPABILITIES = "Fähigkeiten";
    static final String SYNC = "Synchronisierung";

    public SourcesView(AppContext context) {
        this.context = context;
        root.setBackground(Comic.SURFACE);

        JPanel left = drawer;
        left.setOpaque(false);
        left.add(Comic.caption("Wissensquellen"), BorderLayout.NORTH);
        JScrollPane cardsScroll = Comic.scroll(cardsPanel);
        cardsScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        cardsScroll.setBorder(BorderFactory.createEmptyBorder());
        cardsScroll.getViewport().setBackground(Comic.SURFACE);
        left.add(cardsScroll, BorderLayout.CENTER);
        add.addActionListener(e -> SourceForm.open(root, context, this::select));
        // Kein Hinweistext unter dem Knopf: Was Quellen speichern, erklärt das Fragezeichen im Quellenformular.
        left.add(add, BorderLayout.SOUTH);

        title.setFont(Comic.semiBold(18f));
        title.setForeground(Comic.INK);
        spaces.setRowSorter(sorter);
        sorter.setSortKeys(List.of(new RowSorter.SortKey(SpacesModel.NAME, SortOrder.ASCENDING)));
        sorter.setSortable(SpacesModel.MARK, false);
        sorter.setSortable(SpacesModel.EXPORT, false);
        spaces.getColumnModel().getColumn(SpacesModel.MARK).setMaxWidth(34);
        spaces.getColumnModel().getColumn(SpacesModel.MARK).setMinWidth(34);
        spaces.getColumnModel().getColumn(SpacesModel.EXPORT).setMaxWidth(40);
        spaces.getColumnModel().getColumn(SpacesModel.EXPORT).setMinWidth(40);
        // Derselbe runde Knopf wie an den Einstellungen, je Zeile mit Export-Symbol; der Rand erscheint beim
        // Darüberfahren.
        spaces.getColumnModel().getColumn(SpacesModel.EXPORT).setCellRenderer(new RowButton(Glyph.EXPORT,
                "Diesen Space herunterladen (Auftrag startet sofort)", () -> hoverRow));
        spaces.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int row = spaces.columnAtPoint(e.getPoint()) == SpacesModel.EXPORT ? spaces.rowAtPoint(e.getPoint())
                        : -1;
                if (row != hoverRow) {
                    hoverRow = row;
                    spaces.repaint();
                }
            }
        });
        spacesModel.onMarked(() -> {
            updateExportButtons();
            updateSpaceActions();
        });
        exportAll.addActionListener(e -> exportSpaces(spacesModel.rows.stream().map(Partition::key).toList()));
        exportMarked.addActionListener(e -> exportSpaces(spacesModel.marked()));
        spaces.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        spaces.setToolTipText("Doppelklick oder Enter öffnet den Space unter Inhalte");
        spaces.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = spaces.rowAtPoint(e.getPoint());
                if (row < 0) {
                    return;
                }
                int column = spaces.columnAtPoint(e.getPoint());
                if (column == SpacesModel.EXPORT) {
                    exportSpaces(List.of(spacesModel.rows.get(spaces.convertRowIndexToModel(row)).key()));
                } else if (e.getClickCount() == 2 && column != SpacesModel.MARK) {
                    openSelectedSpace();
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hoverRow = -1;
                spaces.repaint();
            }
        });
        spaces.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openSpace");
        spaces.getActionMap().put("openSpace", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                openSelectedSpace();
            }
        });
        filter.setToolTipText("Spaces nach Name oder Schlüssel filtern");
        filter.getAccessibleContext().setAccessibleName("Spaces filtern");
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyFilter();
            }
        });

        JPanel spacesTools = new JPanel(new BorderLayout(6, 0));
        spacesTools.setOpaque(false);
        spacesTools.add(Comic.muted("Filter"), BorderLayout.WEST);
        spacesTools.add(com.aresstack.spaceharvester.app.ui.controls.InputFrame.search(filter), BorderLayout.CENTER);
        JPanel spacesTop = new JPanel(new BorderLayout(0, 6));
        spacesTop.setOpaque(false);
        spacesTop.add(spacesTools, BorderLayout.NORTH);
        spacesTop.add(spacesHint, BorderLayout.SOUTH);
        JPanel spacesPanel = new JPanel(new BorderLayout(0, 6));
        spacesPanel.setOpaque(false);
        spacesPanel.add(spacesTop, BorderLayout.NORTH);
        JScrollPane table = Comic.scroll(spaces);
        table.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        table.setPreferredSize(new Dimension(400, 220));
        spacesPanel.add(table, BorderLayout.CENTER);
        // Werkzeugleiste am unteren Rand wie der Fortschritt unter Aufträge.
        JPanel spacesBar = new JPanel(new BorderLayout());
        spacesBar.setOpaque(false);
        spacesBar.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Comic.LINE),
                BorderFactory.createEmptyBorder(8, 0, 0, 0)));
        JPanel spaceActions = new JPanel(new BorderLayout(0, 6));
        spaceActions.setOpaque(false);
        spaceActions.add(spaceLine, BorderLayout.NORTH);
        spaceActions.add(Comic.row(reconcile, initialize, checkChanges, strategy), BorderLayout.WEST);
        spacesBar.add(spaceActions, BorderLayout.NORTH);
        // „Herunterladen“ bleibt getrennt: Es beschafft den JSON-Datenbestand, gleicht aber nichts ab.
        JPanel exportRow = new JPanel(new BorderLayout());
        exportRow.setOpaque(false);
        exportRow.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        exportRow.add(Comic.row(exportMarked, exportAll), BorderLayout.WEST);
        spacesBar.add(exportRow, BorderLayout.SOUTH);
        reconcile.addActionListener(e -> startSpaces("Abgleich", "Abgleiche",
                (workspace, id, key) -> workspace.startSync(id, key, SyncMode.SYNC_CACHE)));
        initialize.addActionListener(e -> startSpaces("Initialisierung", "Initialisierungen",
                (workspace, id, key) -> workspace.startSync(id, key, SyncMode.CATALOG_ONLY)));
        checkChanges.addActionListener(e -> startSpaces("Änderungsprüfung", "Änderungsprüfungen",
                (workspace, id, key) -> workspace.catchUp(id, key)));
        strategy.addActionListener(e -> tabs.select(SYNC));
        editSourceRules.addActionListener(e -> {
            String id = selectedId();
            if (id != null) {
                SettingDialogs.syncRules(root, context, id, () -> feedback.success("Regeln der Quelle übernommen"))
                        .open();
            }
        });
        editRules.addActionListener(e -> SettingDialogs.syncRules(root, context, null,
                () -> feedback.success("Regeln aller Quellen übernommen")).open());
        spaces.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateSpaceActions();
            }
        });
        spacesPanel.add(spacesBar, BorderLayout.SOUTH);
        updateExportButtons();

        JPanel header = new JPanel(new BorderLayout(0, 4));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(12, 14, 8, 14));
        header.add(title, BorderLayout.NORTH);
        header.add(address, BorderLayout.CENTER);
        header.add(feedback, BorderLayout.SOUTH);

        properties.setOpaque(false);
        JPanel settings = new JPanel(new BorderLayout());
        settings.setOpaque(false);
        settings.add(properties, BorderLayout.NORTH);
        JPanel capabilityPanel = new JPanel(new BorderLayout());
        capabilityPanel.setOpaque(false);
        capabilityPanel.add(capabilities, BorderLayout.NORTH);
        // Textreiter statt Trenner: je Reiter die ganze Höhe, die Einstellungen scrollen bei Bedarf.
        JPanel syncPanel = new JPanel(new BorderLayout(0, 8));
        syncPanel.setOpaque(false);
        // Zuerst die Knöpfe zum Ändern, rechts oben, mit dem Hinweis daneben; die Werte darunter.
        JPanel syncHead = new JPanel(new BorderLayout(12, 0));
        syncHead.setOpaque(false);
        syncHead.add(syncIntro, BorderLayout.CENTER);
        syncHead.add(Comic.row(editSourceRules, editRules), BorderLayout.EAST);
        syncPanel.add(syncHead, BorderLayout.NORTH);
        syncPanel.add(syncFacts, BorderLayout.CENTER);
        tabs.tab(SPACES, spacesPanel)
                .tab(SYNC, flush(Comic.column(syncPanel)))
                .tab(SETTINGS, flush(Comic.column(settings)))
                .tab(CAPABILITIES, flush(Comic.column(capabilityPanel)));
        JPanel tabsFrame = new JPanel(new BorderLayout());
        tabsFrame.setOpaque(false);
        tabsFrame.setBorder(BorderFactory.createEmptyBorder(0, 14, 12, 14));
        tabsFrame.add(tabs, BorderLayout.CENTER);

        JPanel detail = new JPanel(new BorderLayout());
        detail.setBackground(Comic.SURFACE);
        detail.add(header, BorderLayout.NORTH);
        detail.add(tabsFrame, BorderLayout.CENTER);

        root.add(detail, BorderLayout.CENTER);
        context.onChange(ignored -> refresh());
        refresh();
    }

    @Override
    public JComponent component() {
        return root;
    }

    /** Die Quellenkarten mit „Quelle hinzufügen …“ für den linken Drawer des Hauptfensters. */
    public JComponent drawer() {
        return drawer;
    }

    /** Wählt eine Quelle aus (z. B. von der Übersicht). */
    public void select(String sourceId) {
        if (sourceId == null || !cards.containsKey(sourceId)) {
            return;
        }
        if (!sourceId.equals(selected)) {
            selected = sourceId;
            filter.setText("");
        }
        // Eine gewählte Quelle in einer zugeklappten Gruppe klappt die Gruppe auf.
        String type = cards.get(sourceId).entry.config().type();
        if (collapsedTypes.remove(type)) {
            typeHeaders().stream().filter(h -> h.title().equals(Texts.sourceType(type))).forEach(h -> h.open(true));
            showGroups();
        }
        cards.values().forEach(SourceCard::update);
        cards.get(sourceId).scrollRectToVisible(new Rectangle(cards.get(sourceId).getSize()));
        showSelected();
        // Die App prüft beim Start keine Verbindung mehr (Angelo 24.11.2026: nichts ohne Klick); die gewählte Quelle
        // ist der Anlass, ihre Spaces live zu laden.
        if (context.runtime() != null
                && context.connection(sourceId).state() == AppContext.Connection.State.NOT_CHECKED) {
            context.checkConnection(sourceId, () -> { });
        }
    }

    /** Quellentypen, deren Gruppe zugeklappt ist; gilt für die Sitzung. */
    private final java.util.Set<String> collapsedTypes = new java.util.HashSet<>();

    /** Für Tests: die Gruppenüberschriften in Reihenfolge. */
    List<SectionHeader> typeHeaders() {
        List<SectionHeader> headers = new ArrayList<>();
        for (Component c : cardsPanel.getComponents()) {
            if (c instanceof SectionHeader header) {
                headers.add(header);
            }
        }
        return headers;
    }

    /** Zeigt die Karten offener Gruppen und versteckt die zugeklappten. */
    private void showGroups() {
        for (SourceCard card : cards.values()) {
            card.setVisible(!collapsedTypes.contains(card.entry.config().type()));
        }
        cardsPanel.revalidate();
        cardsPanel.repaint();
    }

    private void refresh() {
        AppSettings settings = context.settings();
        List<AppSettings.SourceEntry> entries = settings == null ? List.of() : settings.sources();
        if (!entries.equals(sources)) {
            sources.clear();
            sources.addAll(entries);
            cards.clear();
            cardsPanel.removeAll();
            // Je Quellentyp eine aufklappbare Gruppe, in der Reihenfolge der Datei; nur Typen mit Quellen.
            Map<String, List<AppSettings.SourceEntry>> byType = new LinkedHashMap<>();
            for (AppSettings.SourceEntry entry : entries) {
                byType.computeIfAbsent(entry.config().type(), t -> new ArrayList<>()).add(entry);
            }
            byType.forEach((type, group) -> {
                boolean open = !collapsedTypes.contains(type);
                SectionHeader header = new SectionHeader(Texts.sourceType(type), open, null) {
                    @Override
                    public void toggle() {
                        super.toggle();
                        if (isOpen()) {
                            collapsedTypes.remove(type);
                        } else {
                            collapsedTypes.add(type);
                        }
                        showGroups();
                    }
                };
                header.count(group.size());
                cardsPanel.add(header);
                for (AppSettings.SourceEntry entry : group) {
                    SourceCard card = new SourceCard(entry);
                    cards.put(entry.id(), card);
                    cardsPanel.add(card);
                }
            });
            showGroups();
        }
        if (selected == null || !cards.containsKey(selected)) {
            selected = sources.isEmpty() ? null : sources.get(0).id();
        }
        dropStaleWatches();
        cards.values().forEach(SourceCard::update);
        showSelected();
        updateSpaceActions();
    }

    /**
     * Ein Neustart der Laufzeit beendet die alten Aufträge ohne Meldung an die Wartenden; eine Wache auf eine
     * geschlossene Laufzeit würde nie fertig und ließe die Kreispfeile grau. Sie gibt deshalb auf, und die Statuszeile
     * sagt es.
     */
    private void dropStaleWatches() {
        AppRuntime current = context.runtime();
        for (CatchUpWatch watch : new ArrayList<>(watches.values())) {
            if (watch.runtime != current && watch.abandon()) {
                feedback.warning("Nachholen abgebrochen", "Die Verbindungen wurden neu gestartet; die Aufträge dazu "
                        + "stehen unter Aufträge.");
            }
        }
    }

    /** Reiter „Synchronisierung“: Erkennung, Aktualisierung, Bereinigung, wie sie für die gewählte Quelle gelten. */
    private void renderSync() {
        syncFacts.reset();
        AppSettings settings = context.settings();
        AppSettings.SourceEntry entry = selectedEntry();
        if (settings == null || entry == null) {
            return;
        }
        AppSettings.Cache cache = settings.cache();
        SourceSyncOverride rule = settings.syncRule(entry.id());
        SyncSettings effective = settings.effectiveSync(entry.id());
        syncFacts.add(SettingDialogs.PRESET_TITLE, settings.syncPreset(entry.id())
                        .map(com.aresstack.spaceharvester.application.configuration.SyncPreset::label)
                        .orElse(SettingDialogs.CUSTOM_PRESET) + " · Betriebsart, Hintergrundfüllung und Suchtreffer "
                        + "nachladen zusammen")
                .add("Erkennung", "Wie erfährt die App von neuen und geänderten Seiten?", Comic.MUTED)
                .add("Suchtreffer nachladen", (rule.prefetchHits() == null ? "Wie global"
                        : onOff(rule.prefetchHits())) + origin(rule.prefetchHits()), tone(rule.prefetchHits()))
                .add(SettingDialogs.CHANGE_SEARCH_TITLE, interval(effective.interval(), "CQL, ohne "
                        + "Administratorrechte") + origin(rule.changeSearchInterval()), tone(rule.changeSearchInterval()))
                .add(SettingDialogs.INVENTORY_TITLE, interval(effective.inventoryInterval(), "nur Seitenmetadaten")
                        + origin(rule.inventoryInterval()), tone(rule.inventoryInterval()))
                .add(SettingDialogs.MODE_TITLE, SettingDialogs.modeLabel(effective.mode()) + origin(rule.mode()),
                        tone(rule.mode()))
                .add(SettingDialogs.CATCH_UP_TITLE, onOff(effective.catchUpOnStart()) + origin(rule.catchUpOnStart()),
                        tone(rule.catchUpOnStart()))
                .add(SettingDialogs.BEFORE_SEARCH_TITLE, onOff(effective.beforeSearch()) + origin(rule.beforeSearch()),
                        tone(rule.beforeSearch()))
                .add("Webhooks", onOff(effective.events()) + origin(rule.events())
                        + " · nur im Server, Einrichtung in Confluence", tone(rule.events()))
                .add("Von Hand", "Kreispfeil „Bestand abgleichen“ am Space unter Spaces")
                .add(SettingDialogs.BACKGROUND_TITLE, onOff(effective.backgroundFill())
                        + (effective.backgroundFill() ? " · lädt fehlende und veraltete Seiten, wenn nichts anderes "
                        + "läuft" : "") + origin(rule.backgroundFill()), tone(rule.backgroundFill()))
                .add("Aktualisierung", "Wann prüft die App gespeicherte Seiten?", Comic.MUTED);
        java.time.Duration maxAge = rule.maxAge() != null ? rule.maxAge() : cache.maxAge();
        String strategyText = rule.refreshStrategy() != null ? SettingDialogs.strategyLabel(rule.refreshStrategy()) + OWN
                : SettingDialogs.refreshStrategy(cache) + GLOBAL;
        boolean timed = rule.refreshStrategy() != null
                ? rule.refreshStrategy() != RefreshStrategy.ALWAYS_CHECK_VERSION : !cache.maxAge().isZero();
        syncFacts.add(SettingDialogs.REFRESH_TITLE, strategyText + (timed && !maxAge.isZero()
                        ? " · Frist " + ConfigFileEditor.duration(maxAge) : ""),
                        tone(rule.refreshStrategy() != null ? rule.refreshStrategy() : rule.maxAge()))
                .add("Bereinigung", "Was geschieht mit Seiten, die nicht mehr gefunden werden?", Comic.MUTED)
                .add("Löschung bestätigt", "sofort aus Cache und Suche entfernt");
        java.time.Duration retention = rule.withheldRetention() != null ? rule.withheldRetention()
                : cache.withheldRetention();
        syncFacts.add("Nicht mehr sichtbar", "sofort aus der Suche; Rohdaten "
                        + (retention.isZero() ? "sofort entfernt"
                        : "zurückgehalten, endgültig entfernt nach " + ConfigFileEditor.duration(retention))
                        + (rule.withheldRetention() != null ? OWN : GLOBAL), tone(rule.withheldRetention()))
                .add("Abgleich fehlgeschlagen", "Bestand bleibt unverändert");
    }

    private static final String OWN = " (Regel dieser Quelle)";
    private static final String GLOBAL = " (wie global)";

    private static String interval(java.time.Duration value, String what) {
        return (value == null ? "aus" : "alle " + ConfigFileEditor.duration(value)) + " · " + what;
    }

    private static String onOff(boolean value) {
        return value ? "an" : "aus";
    }

    /** Woher der angezeigte, wirksame Wert kommt: eigene Regel oder geerbt. */
    private static String origin(Object own) {
        return own == null ? GLOBAL : OWN;
    }

    /** Eigene Regeln in Tinte, globale Werte gedämpft. */
    private static java.awt.Color tone(Object own) {
        return own == null ? Comic.MUTED : Comic.INK;
    }

    private AppSettings.SourceEntry selectedEntry() {
        SourceCard card = selected == null ? null : cards.get(selected);
        return card == null ? null : card.entry;
    }

    private void showSelected() {
        AppSettings.SourceEntry entry = selectedEntry();
        capabilities.reset();
        renderSync();
        if (entry == null) {
            showProperties(null);
            title.setText(sources.isEmpty() ? "Noch keine Wissensquelle eingerichtet" : " ");
            address.setText(" ");
            spacesModel.set(List.of());
            spacesHint.setText(sources.isEmpty()
                    ? "„Quelle hinzufügen …“ führt durch die Einrichtung; alternativ die Konfigurationsdatei bearbeiten."
                    : " ");
            feedback.clear();
            return;
        }
        SourceSettingsConfig config = entry.config();
        title.setText(config.title() == null ? config.id() : config.title() + "  (" + config.id() + ")");
        address.setText(Texts.sourceType(config.type()) + (config.baseUrl() == null ? ""
                : " · " + config.baseUrl()));
        showProperties(entry);

        AppRuntime runtime = context.runtime();
        Optional<HarvestSource> source = runtime == null ? Optional.empty() : runtime.workspace().sources().stream()
                .filter(s -> s.id().equals(entry.id())).findFirst();
        if (source.isPresent()) {
            for (SourceCapability capability : SourceCapability.values()) {
                boolean has = source.get().capabilities().contains(capability);
                capabilities.add(Texts.capability(capability), has ? "ja" : "nein", has ? Comic.INK : Comic.MUTED);
            }
        } else {
            capabilities.add("Stand", entry.secretMissing() && !context.secrets().has(entry)
                    ? "wartet auf Zugangsdaten" : "nicht gestartet");
        }

        AppContext.Connection connection = context.connection(entry.id());
        // Neu setzen löscht die Tabellenauswahl; derselbe Space derselben Quelle bleibt gewählt, damit Kreispfeil und
        // Export ihn nach dem Klick auf die Karte noch sehen.
        String keep = entry.id().equals(spacesOf) ? selectedSpace().map(Partition::key).orElse(null) : null;
        if (!entry.id().equals(spacesOf)) {
            spacesModel.unmarkAll();
        }
        spacesOf = entry.id();
        spacesModel.set(connection.spaces());
        loadCatalogs(entry.id(), connection.spaces());
        updateExportButtons();
        reselect(keep);
        // Erfolg zeigt das Zeichen an der Karte; hier erscheinen nur laufende Prüfungen und Probleme.
        if (context.runtime() != null && context.runtime().waitingForSecret().contains(entry.id())) {
            spacesHint.setText("Die Quelle wartet auf Zugangsdaten; an der Karte unter … eingeben.");
            feedback.clear();
        } else {
            switch (connection.state()) {
                case NOT_CHECKED -> {
                    spacesHint.setText("Nicht geprüft. „Verbindung prüfen …“ unter … an der Karte lädt die Spaces live.");
                    feedback.clear();
                }
                case CHECKING -> {
                    spacesHint.setText("Spaces werden live geladen …");
                    feedback.clear();
                }
                case CONNECTED -> {
                    spacesHint.setText(Texts.count(connection.spaces().size(), "Space", "Spaces")
                            + " sichtbar · live geprüft " + Texts.time(connection.checkedAt())
                            + " · Doppelklick öffnet, der Kreispfeil an der Karte synchronisiert den gewählten");
                    feedback.clear();
                }
                case FAILED -> {
                    spacesHint.setText("Prüfung fehlgeschlagen " + Texts.time(connection.checkedAt()));
                    feedback.problem(connection.error());
                }
            }
        }
        applyFilter();
    }

    /**
     * Die Einstellungen der Quelle als Zeilen mit Stift. Eine laufende Bearbeitung bleibt stehen, solange dieselbe
     * Quelle gezeigt wird; Verbindungsmeldungen bauen die Zeilen sonst neu.
     */
    private void showProperties(AppSettings.SourceEntry entry) {
        if (entry != null && entry.equals(shown) && rows.values().stream().anyMatch(EditableProperty::editing)) {
            return;
        }
        shown = entry;
        rows.clear();
        properties.removeAll();
        if (entry != null) {
            SourceSettingsConfig config = entry.config();
            boolean confluence = SourceDraft.CONFLUENCE.equals(config.type());
            row(EditableProperty.view("Typ", Texts.sourceType(config.type()), Comic.INK));
            row(EditableProperty.action("Im Wissensbaum anzeigen", config.showInExplorer() ? "Ja" : "Nein",
                    Comic.INK, "Sichtbarkeit umschalten; die Quelle bleibt eingerichtet",
                    () -> saveField(entry, d -> d.withUsage(!d.showInExplorer(), d.includeInGlobalSearch()),
                            () -> { }, feedback::problem)));
            row(EditableProperty.action("In globale Suche einbeziehen",
                    config.includeInGlobalSearch() ? "Ja" : "Nur gezielte Suche", Comic.INK,
                    "Globale Suche umschalten; explizite Auswahl bleibt möglich",
                    () -> saveField(entry, d -> d.withUsage(d.showInExplorer(), !d.includeInGlobalSearch()),
                            () -> { }, feedback::problem)));
            // ADR 0035 §5, Paket 4b1: Die Fristprüfung sucht in markierten Quellen nach Ausnahmen; Standard aus.
            row(EditableProperty.action("Rechtsquelle", config.legalSource() ? "Ja" : "Nein", Comic.INK,
                    "Als Rechtsquelle markieren: Die Fristprüfung sucht hier nach Erlassen und Genehmigungen",
                    () -> saveField(entry, d -> d.withLegalSource(!d.legalSource()), () -> { }, feedback::problem)));
            row(EditableProperty.action(ExclusionsDialog.TITLE, "Übersicht …", Comic.INK,
                    "Ausgeschlossene Ordner ansehen, wieder einblenden oder weitere ausschließen",
                    () -> ExclusionsDialog.open(root, context, entry.id(),
                            config.title() == null || config.title().isBlank() ? entry.id() : config.title(), () -> {
                                AppContext.Navigator navigator = context.navigator();
                                if (navigator != null) {
                                    navigator.exclusionsChanged(entry.id());
                                }
                            })));
            row(EditableProperty.text("Anzeigename", config.title(), config.title(), "Anzeigenamen ändern",
                    // Nur der Name: Die Laufzeit übernimmt ihn ohne Neustart, laufende Aufträge laufen weiter.
                    (value, ok, failed) -> context.changeSource(entry.id(), d -> d.withTitle(value), ok,
                            () -> select(entry.id()), failed)));
            if (confluence || config.baseUrl() != null) {
                String url = config.baseUrl() == null ? "" : config.baseUrl().toString();
                row(EditableProperty.text("Adresse", url, url, "Adresse der Quelle ändern",
                        (value, ok, failed) -> saveField(entry, d -> with(d, d.title(), value, d.directory()), ok,
                                failed)));
            }
            config.options().forEach((key, value) -> {
                if ("directory".equals(key)) {
                    row(EditableProperty.text("Ordner", value, value, "Ordner der Quelle ändern",
                            (typed, ok, failed) -> saveField(entry, d -> with(d, d.title(), d.baseUrl(), typed), ok,
                                    failed)));
                } else {
                    String label = switch (key) {
                        case "include" -> "Dateimuster";
                        case "includeEnabled" -> "Dateifilter aktiv";
                        case "exclude" -> "Ausgeschlossene Dateien";
                        default -> "Option " + key;
                    };
                    String displayed = "includeEnabled".equals(key) ? (Boolean.parseBoolean(value) ? "ja" : "nein")
                            : value;
                    row(EditableProperty.view(label, displayed, Comic.INK));
                }
            });
            boolean authenticated = config.auth().type() != SourceSettingsConfig.AuthType.NONE;
            SecretState secret = !authenticated ? null : SecretState.of(context.settings(), entry,
                    context.secrets().has(entry), context.vault().has(entry.id(),
                            AppRuntime.SessionSecrets.login(entry)));
            if (confluence) {
                // Keine eigene Zeile „Passwort“ mehr (Angelo): Woher Passwort bzw. Token kommen, steht an der Anmeldung,
                // und geändert wird beides im selben Dialog (KeePass oder Manuell mit Windows-Tresor). Ein eigener
                // Tresor-Dialog legte sonst neben einem KeePass-Eintrag einen Wert ab, den der nächste Start nicht nutzt.
                row(EditableProperty.action("Anmeldung", Texts.auth(config.auth())
                                + (secret == null ? "" : " · " + secret.text()),
                        secret == null ? Comic.INK : secret.color(),
                        "Zugangsdaten (KeePass oder Manuell), KeePass-Eintrag, Anmeldeart, Benutzer und Token bzw. "
                                + "Passwort ändern",
                        () -> setting(entry, SettingDialogs::auth)));
            } else {
                row(EditableProperty.view("Anmeldung", Texts.auth(config.auth()), Comic.INK));
                if (secret != null) {
                    // Andere Quellentypen haben keinen Anmeldung-Dialog; hier bleibt die Eingabe an der Zeile.
                    boolean token = config.auth().type() == SourceSettingsConfig.AuthType.PAT;
                    row(EditableProperty.action(token ? "Token" : "Passwort", secret.text(), secret.color(),
                            (token ? "Token" : "Passwort") + " neu eingeben", () -> storeSecret(entry)));
                }
            }
            if (confluence) {
                SourceSettingsConfig.ClientCertificate certificate = config.clientCertificate();
                row(EditableProperty.action("Client-Zertifikat", !certificate.enabled() ? "aus"
                                : (certificate.type() == SourceSettingsConfig.CertificateStoreType.WINDOWS_MY
                                ? "Windows-Zertifikatsspeicher (CurrentUser\\My)"
                                : "PKCS#12-Datei " + certificate.path())
                                + (certificate.alias() == null ? "" : ", Alias " + certificate.alias())
                                + (certificate.thumbprint() == null ? ""
                                : ", Fingerabdruck " + certificate.thumbprint()),
                        Comic.INK, "Client-Zertifikat wählen",
                        () -> setting(entry, SettingDialogs::certificate)));
                row(EditableProperty.action(SettingDialogs.TRUST_TITLE,
                        SettingDialogs.trustLabel(config.trustBundle(), context.settings()), Comic.INK,
                        "Festlegen, welchen Zertifizierungsstellen die App bei Serverzertifikaten glaubt",
                        () -> setting(entry, SettingDialogs::trust)));
                row(EditableProperty.action("Proxy", SettingDialogs.proxyLabel(context.settings().proxy().mode())
                                + " · gilt für alle Quellen", Comic.INK, "Proxy ändern (gilt für alle Quellen)",
                        () -> SettingDialogs.proxy(root, context,
                                config.baseUrl() == null ? null : config.baseUrl().toString(),
                                () -> select(entry.id())).open()));
            }
        }
        properties.revalidate();
        properties.repaint();
    }

    private void row(EditableProperty property) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = rows.size();
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.NORTHWEST;
        // Eine Bearbeitung je Quelle: Eine neue schließt die offene, und solange eine Zeile speichert, beginnt keine
        // zweite; so überschreiben sich zwei Änderungen derselben Datei nicht.
        property.coordinate(() -> rows.values().stream().anyMatch(EditableProperty::saving),
                () -> rows.values().stream().filter(other -> other != property).forEach(EditableProperty::cancel));
        rows.put(property.name(), property);
        properties.add(property, c);
    }

    /**
     * Ändert ein Feld der Quelle in der Konfigurationsdatei und lädt neu ({@link AppContext#changeSource}). Weil das
     * die Quellen neu starten kann, fragt es vorher bei laufenden Aufträgen nach.
     */
    private void saveField(AppSettings.SourceEntry entry, UnaryOperator<SourceDraft> change, Runnable ok,
                           Consumer<Throwable> failed) {
        if (!Dialogs.restartAllowed(root, context)) {
            failed.accept(new IllegalStateException("Nicht übernommen: Es laufen noch Aufträge."));
            return;
        }
        context.changeSource(entry.id(), change, ok, () -> select(entry.id()), failed);
    }

    private static SourceDraft with(SourceDraft d, String title, String baseUrl, String directory) {
        return new SourceDraft(d.id(), d.type(), title, baseUrl, directory, d.include(), d.authType(), d.username(),
                d.secretVariable(), d.certificateType(), d.certificatePath(), d.certificatePasswordVariable(),
                d.certificateAlias(), d.thumbprint(), d.trustBundle(), d.extraOptions(), d.baseUrlType(),
                d.showInExplorer(), d.includeInGlobalSearch(), d.color(), d.legalSource());
    }

    /**
     * Token oder Passwort neu eingeben: verschlüsselt im Tresor (Windows), sonst nur für die Sitzung. Die Datei bleibt
     * unverändert; der Wert erscheint nirgends.
     */
    private void storeSecret(AppSettings.SourceEntry entry) {
        boolean token = entry.config().auth().type() == SourceSettingsConfig.AuthType.PAT;
        SecretVault vault = context.vault();
        boolean persist = vault.available();
        char[] value = Dialogs.askSecret(root, (token ? "Token" : "Passwort") + " für " + entry.id(),
                (token ? "Personal Access Token" : "Passwort für " + entry.config().auth().username())
                        + " der Quelle " + entry.id() + ". " + (persist
                        ? "Wird " + vault.describe() + " abgelegt, nie in der Konfigurationsdatei."
                        : "Gilt nur für diese Sitzung; auf diesem System gibt es keinen Tresor."),
                persist ? "Speichern" : "Übernehmen");
        if (value == null || value.length == 0) {
            return;
        }
        if (!Dialogs.restartAllowed(root, context)) {
            Arrays.fill(value, '\0');
            return;
        }
        String login = AppRuntime.SessionSecrets.login(entry);
        feedback.working("Zugangsdaten werden übernommen …");
        Background.execute(() -> {
            if (persist) {
                vault.store(entry.id(), login, Arrays.copyOf(value, value.length));
            }
        }, () -> {
            context.secrets().put(entry.id(), login, value);
            context.reload(() -> feedback.success(persist ? "Zugangsdaten verschlüsselt gespeichert"
                    : "Zugangsdaten für diese Sitzung übernommen"));
        }, error -> {
            Arrays.fill(value, '\0');
            feedback.problem(error);
        });
    }

    private void applyFilter() {
        String text = filter.getText().trim().toLowerCase(Locale.ROOT);
        sorter.setRowFilter(text.isEmpty() ? null : new RowFilter<>() {
            @Override
            public boolean include(Entry<? extends SpacesModel, ? extends Integer> row) {
                Partition partition = spacesModel.rows.get(row.getIdentifier());
                return partition.key().toLowerCase(Locale.ROOT).contains(text)
                        || partition.name().toLowerCase(Locale.ROOT).contains(text);
            }
        });
    }

    /**
     * Lädt die Spaces live und zeigt die Verbindungsdiagnose des Core als Stufenliste (#189), damit sichtbar wird, an
     * welcher Stufe (Proxy, Namensauflösung, TCP, TLS, Anmeldung, API) es hängt.
     */
    private void check(AppSettings.SourceEntry entry) {
        context.checkConnection(entry.id(), () -> { });
        AppRuntime runtime = context.runtime();
        if (runtime == null) {
            return;
        }
        String title = "Verbindung prüfen · " + (entry.config().title() == null || entry.config().title().isBlank()
                ? entry.id() : entry.config().title());
        Background.run(() -> runtime.workspace().diagnose(entry.id()), found -> {
            if (found.isPresent()) {
                Dialogs.view(root, title, new DiagnosisPanel(found.get()));
            } else {
                feedback.warning("Nicht prüfbar", "Die Quelle ist abgeschaltet oder wartet auf ihre Zugangsdaten.");
            }
        }, feedback::problem);
    }

    /** Ob die Quelle über https spricht; BSCW-Quellen alter Form nennen die Adresse in {@code options.rootUrl}. */
    static boolean https(AppSettings.SourceEntry entry) {
        java.net.URI base = entry.config().baseUrl();
        if (base != null) {
            return "https".equalsIgnoreCase(base.getScheme());
        }
        String legacy = entry.config().options() == null ? null : entry.config().options().get("rootUrl");
        return legacy != null && legacy.strip().toLowerCase(Locale.ROOT).startsWith("https://");
    }

    private static JPanel transparent() {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        return panel;
    }

    /**
     * Zertifikatsexport der Quelle (Strang ZX): im Hintergrund über den Core, Schleier über der Karte mit Esc,
     * Ergebnis in der Statuszeile, Fehler in der Meldungsplatte. Datei in den Ausgabeordner, ohne Speichern-Dialog.
     */
    private void exportCertificates(SourceCard card, boolean qr) {
        AppSettings.SourceEntry entry = card.entry;
        AppRuntime runtime = context.runtime();
        if (runtime == null || context.settings() == null) {
            return;
        }
        java.nio.file.Path directory = context.exportDirectory();
        String name = entry.config().title() == null || entry.config().title().isBlank() ? entry.id()
                : entry.config().title();
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        card.busy("Zertifikate werden gesammelt …", () -> {
            cancelled.set(true);
            card.busy(null, null);
        });
        Background.run(() -> qr ? runtime.workspace().exportCertificateCodes(entry.id(), directory, cancelled::get)
                : runtime.workspace().exportCertificates(entry.id(), directory, cancelled::get), found -> {
            card.busy(null, null);
            if (cancelled.get()) {
                return;
            }
            if (found.isEmpty()) {
                feedback.warning("Nicht exportierbar", "Die Quelle " + name + " ist dem Programm nicht bekannt.");
                return;
            }
            com.aresstack.spaceharvester.application.sources.CertificateExport result = found.get();
            String summary = (qr ? "QR-Codes der Zertifikate von " : "Zertifikate von ") + name + " gespeichert: " + result.file().getFileName()
                    + " im Ausgabeordner (" + Texts.count((int) result.roots(), "Stammzertifikat", "Stammzertifikate")
                    + ", " + Texts.count((int) result.intermediates(), "Zwischenzertifikat", "Zwischenzertifikate")
                    + (result.missing() > 0 ? ", davon " + result.missing() + " nicht vom Server gesendet" : "") + ")";
            context.events().publish(new com.aresstack.spaceharvester.app.event.StatusMessageEvent(summary,
                    Integer.MAX_VALUE, com.aresstack.spaceharvester.app.event.Severity.INFO, true));
            if (!result.serverTrusted() || !result.problems().isEmpty()) {
                feedback.warning("Zertifikate von " + name + " unvollständig",
                        String.join(" ", result.problems().isEmpty()
                                ? List.of("Die Kette des Servers endet an keinem vertrauten Stammzertifikat; "
                                + "Einzelheiten in LIESMICH.txt im ZIP.") : result.problems()));
            }
        }, error -> {
            card.busy(null, null);
            if (!(error instanceof java.util.concurrent.CancellationException) && !cancelled.get()) {
                feedback.problem(error);
            }
        });
    }

    /** Die QR-Codes der vertrauten Zertifikate am Bildschirm (Strang ZX); sammelt im Hintergrund mit Schleier. */
    private void showCertificateCodes(SourceCard card) {
        AppSettings.SourceEntry entry = card.entry;
        AppRuntime runtime = context.runtime();
        if (runtime == null) {
            return;
        }
        String name = entry.config().title() == null || entry.config().title().isBlank() ? entry.id()
                : entry.config().title();
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        card.busy("Zertifikate werden gesammelt …", () -> {
            cancelled.set(true);
            card.busy(null, null);
        });
        Background.run(() -> runtime.workspace().certificateCodes(entry.id(), cancelled::get), found -> {
            card.busy(null, null);
            if (cancelled.get()) {
                return;
            }
            if (found.isEmpty()) {
                feedback.warning("Nicht verfügbar", "Die Quelle " + name + " ist dem Programm nicht bekannt.");
                return;
            }
            if (found.get().isEmpty()) {
                feedback.warning("Keine vertrauten Zertifikate", "Für " + name + " gibt es kein Zertifikat, dem "
                        + "dieser Rechner vertraut; Einzelheiten zeigt das Archiv unter „Zertifikate exportieren …“.");
                return;
            }
            QrCodesView.open(root, name, found.get());
        }, error -> {
            card.busy(null, null);
            if (!(error instanceof java.util.concurrent.CancellationException) && !cancelled.get()) {
                feedback.problem(error);
            }
        });
    }

    private void askSecret(AppSettings.SourceEntry entry) {
        boolean token = entry.config().auth().type() == SourceSettingsConfig.AuthType.PAT;
        char[] value = Dialogs.askSecret(root, (token ? "Token" : "Passwort") + " für " + entry.id(),
                (token ? "Personal Access Token" : "Passwort für " + entry.config().auth().username())
                        + " der Quelle " + entry.id() + ". Gilt nur für diese Sitzung und wird nicht gespeichert.");
        if (value == null || value.length == 0) {
            return;
        }
        if (!Dialogs.restartAllowed(root, context)) {
            Arrays.fill(value, '\0');
            return;
        }
        context.secrets().put(entry.id(), AppRuntime.SessionSecrets.login(entry), value);
        // Die Eingabe geht einer Property oder Variable vor und gilt sofort (Neustart der Quellen).
        feedback.working(entry.secretMissing() ? "Quelle wird mit den neuen Zugangsdaten gestartet …"
                : "Die Eingabe ersetzt für diese Sitzung den Wert aus Property/Umgebung; Quellen starten neu …");
        context.reload(() -> { });
    }

    /** Ein Einstellungsdialog der Quelle, z. B. „Anmeldung“; liest den Eintrag frisch aus der Datei. */
    private void setting(AppSettings.SourceEntry entry, SettingDialog dialog) {
        SourceDraft.Editable editable;
        try {
            editable = new ConfigFileEditor(context.loader()).editable(context.configFile(), entry.id());
        } catch (IOException | RuntimeException e) {
            feedback.problem(e);
            return;
        }
        dialog.create(root, context, editable, this::select).open();
    }

    /** Erzeugt einen der {@link SettingDialogs} zu einer Quelle. */
    interface SettingDialog {
        SettingDialogs.Shell create(java.awt.Component parent, AppContext context, SourceDraft.Editable editing,
                                    Consumer<String> saved);
    }

    /** Öffnet das Formular der Quelle mit dem Eintrag frisch aus der Datei. */
    private void edit(AppSettings.SourceEntry entry) {
        String id = entry.id();
        ConfigFileEditor editor = new ConfigFileEditor(context.loader());
        SourceDraft.Editable editable;
        try {
            editable = editor.editable(context.configFile(), id);
        } catch (IOException | RuntimeException e) {
            feedback.problem(e);
            return;
        }
        SourceForm.open(root, context, editable, this::select);
    }

    /** Ob die Daten der Quelle gerade gelöscht werden (entfernt oder umgestellt); aus dem Speicher des Core. */
    private boolean dataBeingDeleted(AppSettings.SourceEntry entry) {
        try {
            return context.runtime() != null && context.runtime().workspace().sourceDataBeingDeleted(entry.id());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Ob die Daten einer entfernten Quelle dieser ID noch gelöscht werden; aus dem Speicher des Core. */
    private boolean removing(AppSettings.SourceEntry entry) {
        try {
            return context.runtime() != null
                    && context.runtime().workspace().sourceRemovalsPending().containsKey(entry.id());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean disabled(AppSettings.SourceEntry entry) {
        return context.settings() != null && context.settings().disabled(entry.id());
    }

    /**
     * Schaltet die Quelle ab oder wieder ein ({@code SourceManagement.setEnabled}, #188); abgeschaltet bleibt sie
     * eingerichtet, ihr Bestand bleibt, laufende Aufträge brechen ab.
     */
    private void enable(AppSettings.SourceEntry entry, boolean enabled) {
        String id = entry.id();
        if (!enabled && !Dialogs.confirm(root, "Quelle abschalten", "Quelle " + id + " wirklich abschalten? Sie ruht danach und wird "
                + "nicht mehr durchsucht, gelesen oder abgeglichen, ihre laufenden Aufträge brechen ab. Einstellungen, "
                + "Zugangsdaten und lokaler Bestand bleiben; „Einschalten“ holt sie zurück.")) {
            return;
        }
        if (!Dialogs.restartAllowed(root, context)) {
            return;
        }
        feedback.working(enabled ? "Quelle wird eingeschaltet …" : "Quelle wird abgeschaltet …");
        context.sourceEnabled(id, enabled, () -> feedback.success(enabled ? "Quelle " + id + " eingeschaltet"
                : "Quelle " + id + " abgeschaltet; Bestand bleibt"), feedback::problem);
    }

    /**
     * „Daten bereinigen“: löscht nach Rückfrage alle lokal gespeicherten Daten dieser einen Quelle als Auftrag
     * ({@code SourceManagement.purge}); Einstellungen, Zugangsdaten und Schalter bleiben, andere Quellen auch. Der
     * Fortschritt läuft in der Statuszeile.
     */
    private void purge(AppSettings.SourceEntry entry) {
        String id = entry.id();
        String name = entry.config().title() == null || entry.config().title().isBlank() ? id : entry.config().title();
        if (!Dialogs.confirm(root, "Daten bereinigen", "Wirklich alle gespeicherten Daten der Quelle " + name + " löschen? "
                + "Der Index muss danach neu aufgebaut werden, das kann lange dauern.")) {
            return;
        }
        AppRuntime runtime = context.runtime();
        if (runtime == null) {
            return;
        }
        feedback.working("Daten der Quelle " + name + " werden gelöscht …");
        Background.run(() -> runtime.workspace().purgeSourceData(id),
                started -> feedback.success("Daten der Quelle " + name + " werden gelöscht; Fortschritt in der "
                        + "Statuszeile"), feedback::problem);
    }

    /**
     * „Ohne Erwerbsgrund bereinigen“ (ADR 0037, Punkt 3; Angelo 26.11.2026): erst eine frische Inventur je Bereich
     * (Statuszeile), dann eine Rückfrage mit Anzahl und Umfang. Ressourcen mit unbekanntem Grund (vor dem Merken der
     * Gründe erworben) stehen als eigenes Ankreuzfeld da, anfangs leer, und werden nur angekreuzt mit entfernt.
     * Originale in der Quelle bleiben unberührt; das Entfernen läuft als Abgleichsauftrag.
     */
    private void cleanUp(AppSettings.SourceEntry entry) {
        String id = entry.id();
        String name = entry.config().title() == null || entry.config().title().isBlank() ? id : entry.config().title();
        AppRuntime runtime = context.runtime();
        if (runtime == null) {
            return;
        }
        feedback.working("Quelle " + name + " wird inventarisiert, um Ressourcen ohne Erwerbsgrund zu finden …");
        Background.run(() -> runtime.workspace().cleanupPreviews(id),
                previews -> cleanUp(runtime, id, name, previews), feedback::problem);
    }

    private void cleanUp(AppRuntime runtime, String id, String name,
                         List<com.aresstack.spaceharvester.application.sync.SpaceSyncJobs.CleanupPreview> previews) {
        CleanupChoice choice = CleanupChoice.of(previews);
        if (choice.incomplete() > 0 && choice.withoutReason() + choice.unknown() == 0) {
            feedback.warning("Nichts bereinigt", "Die Inventur von " + choice.incomplete() + " Bereich(en) der "
                    + "Quelle " + name + " ist nicht vollständig.");
            return;
        }
        if (choice.withoutReason() + choice.unknown() == 0) {
            feedback.success("Quelle " + name + ": keine Ressourcen ohne Erwerbsgrund");
            return;
        }
        String text = choice.text(name);
        boolean includeUnknown;
        if (choice.unknown() == 0) {
            if (!Dialogs.confirm(root, "Ohne Erwerbsgrund bereinigen", text)) {
                return;
            }
            includeUnknown = false;
        } else {
            Boolean answer = Dialogs.confirm(root, "Ohne Erwerbsgrund bereinigen", text,
                    "Auch die " + choice.unknown() + " Ressourcen mit unbekanntem Grund entfernen", "Bereinigen");
            if (answer == null) {
                return;
            }
            includeUnknown = answer;
        }
        java.util.Map<String, java.util.Set<String>> chosen = choice.chosen(includeUnknown);
        if (chosen.values().stream().allMatch(java.util.Set::isEmpty)) {
            feedback.success("Nichts bereinigt");
            return;
        }
        feedback.working("Ressourcen ohne Erwerbsgrund der Quelle " + name + " werden entfernt …");
        Background.run(() -> runtime.workspace().cleanUp(id, chosen),
                started -> feedback.success("Ressourcen ohne Erwerbsgrund der Quelle " + name + " werden entfernt; "
                        + "Fortschritt in der Statuszeile"), feedback::problem);
    }

    /**
     * „JSON-Paket importieren“: übernimmt nach Rückfrage Pakete „JSON mit Medien“ ({@code export.zip} ab
     * {@code json-package/3}) in den Bestand dieser Quelle ({@code ExportPackageImport}). Mehrere Pakete oder ganze
     * Ordner auf einmal (Angelo 12.11.2026: 20 bis 30 Spaces je Quelle), dann ein Auftrag für alle, nach einer
     * einzigen Rückfrage. Hat ein Space schon Daten, nennt die Rückfrage das: Ja ersetzt sie. Der Fortschritt läuft in
     * der Statuszeile.
     */
    private void importPackage(AppSettings.SourceEntry entry) {
        String id = entry.id();
        String name = entry.config().title() == null || entry.config().title().isBlank() ? id : entry.config().title();
        AppRuntime runtime = context.runtime();
        if (runtime == null) {
            return;
        }
        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser();
        chooser.setDialogTitle("JSON-Pakete importieren (mehrere Dateien oder Ordner)");
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileSelectionMode(javax.swing.JFileChooser.FILES_AND_DIRECTORIES);
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("JSON-Pakete (*.zip) und Ordner",
                "zip"));
        if (chooser.showOpenDialog(root) != javax.swing.JFileChooser.APPROVE_OPTION) {
            return;
        }
        List<java.nio.file.Path> chosen = new ArrayList<>();
        java.io.File[] selected = chooser.getSelectedFiles();
        if (selected != null) {
            for (java.io.File file : selected) {
                chosen.add(file.toPath());
            }
        }
        if (chosen.isEmpty() && chooser.getSelectedFile() != null) {
            chosen.add(chooser.getSelectedFile().toPath());
        }
        if (chosen.isEmpty()) {
            return;
        }
        feedback.working("Pakete werden geprüft …");
        Background.run(() -> checkPackages(runtime.workspace(), id, packageFiles(chosen)),
                checked -> confirmImport(runtime, id, name, checked), feedback::problem);
    }

    /** Die gewählten Dateien; ein Ordner steht für alle {@code .zip} darin, nach Namen sortiert. */
    static List<java.nio.file.Path> packageFiles(List<java.nio.file.Path> chosen) throws IOException {
        java.util.Set<java.nio.file.Path> files = new java.util.LinkedHashSet<>();
        for (java.nio.file.Path path : chosen) {
            if (java.nio.file.Files.isDirectory(path)) {
                try (java.util.stream.Stream<java.nio.file.Path> inside = java.nio.file.Files.list(path)) {
                    inside.filter(java.nio.file.Files::isRegularFile)
                            .filter(file -> file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                            .sorted().forEach(files::add);
                }
            } else {
                files.add(path);
            }
        }
        return new ArrayList<>(files);
    }

    /** Ein lesbares Paket mit seiner Vorschau. */
    record ReadyPackage(java.nio.file.Path file, ExportPackageImport.Preview preview) {
    }

    /** Was sich importieren lässt und was nicht, mit Grund. */
    record CheckedPackages(List<ReadyPackage> ready, List<String> skipped) {
    }

    private static CheckedPackages checkPackages(Workspace workspace, String sourceId, List<java.nio.file.Path> files) {
        List<ReadyPackage> ready = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (java.nio.file.Path file : files) {
            try {
                ExportPackageImport.Preview preview = workspace.previewPackage(file, sourceId);
                if (preview.spaceHasData() && preview.rootPageId() != null) {
                    skipped.add(file.getFileName() + " (Teilbaum, Space " + preview.spaceKey() + " hat schon Daten)");
                } else {
                    ready.add(new ReadyPackage(file, preview));
                }
            } catch (com.aresstack.spaceharvester.application.export.ExportPackageException e) {
                skipped.add(file.getFileName() + " (kein importierbares Paket)");
            }
        }
        return new CheckedPackages(ready, skipped);
    }

    private void confirmImport(AppRuntime runtime, String id, String name, CheckedPackages checked) {
        String skipped = checked.skipped().isEmpty() ? ""
                : " Übersprungen: " + String.join(", ", checked.skipped()) + ".";
        if (checked.ready().isEmpty()) {
            feedback.info("Kein importierbares Paket gefunden", skipped.strip());
            return;
        }
        int pages = 0;
        int files = 0;
        List<String> filled = new ArrayList<>();
        List<String> spaces = new ArrayList<>();
        java.util.Set<String> origins = new java.util.TreeSet<>();
        for (ReadyPackage ready : checked.ready()) {
            ExportPackageImport.Preview preview = ready.preview();
            pages += preview.pages();
            files += preview.assets();
            spaces.add(preview.spaceKey());
            if (preview.spaceHasData()) {
                filled.add(preview.spaceKey());
            }
            if (!preview.sourceId().equals(id)) {
                origins.add(preview.sourceId());
            }
        }
        boolean replace = !filled.isEmpty();
        String origin = origins.isEmpty() ? "" : " Die Pakete stammen aus " + String.join(", ", origins) + ".";
        String question;
        if (checked.ready().size() == 1) {
            ExportPackageImport.Preview preview = checked.ready().get(0).preview();
            String what = "Space " + preview.spaceName() + " mit " + Texts.count(pages, "Seite", "Seiten") + " und "
                    + Texts.count(files, "Datei", "Dateien");
            question = replace
                    ? "Der Space " + preview.spaceKey() + " hat in der Quelle " + name + " schon Daten. Wirklich durch "
                            + "das Paket ersetzen (" + what + ")? Seiten, die das Paket nicht enthält, werden entfernt."
                    : what + " wirklich in die Quelle " + name + " importieren?";
        } else {
            question = Texts.count(checked.ready().size(), "Paket", "Pakete") + " (" + shortList(spaces) + ") mit "
                    + Texts.count(pages, "Seite", "Seiten") + " und " + Texts.count(files, "Datei", "Dateien")
                    + " wirklich in die Quelle " + name + " importieren?"
                    + (replace ? " Schon Daten haben " + shortList(filled) + "; sie werden ersetzt, Seiten, die das "
                    + "Paket nicht enthält, werden entfernt." : "");
        }
        if (!Dialogs.confirm(root, "JSON-Pakete importieren", question + origin + skipped)) {
            feedback.success("Import abgebrochen");
            return;
        }
        List<java.nio.file.Path> chosen = new ArrayList<>();
        for (ReadyPackage ready : checked.ready()) {
            chosen.add(ready.file());
        }
        feedback.working(chosen.size() == 1 ? "Paket wird importiert …" : "Pakete werden importiert …");
        Background.run(() -> runtime.workspace().importPackages(chosen, id, replace),
                started -> feedback.success(Texts.count(chosen.size(), "Paket wird", "Pakete werden")
                        + " in die Quelle " + name + " importiert; Fortschritt in der Statuszeile"), feedback::problem);
    }

    /** Höchstens acht Einträge, dann „und N weitere“. */
    static String shortList(List<String> items) {
        if (items.size() <= 8) {
            return String.join(", ", items);
        }
        return String.join(", ", items.subList(0, 8)) + " und " + (items.size() - 8) + " weitere";
    }

    private void remove(AppSettings.SourceEntry entry) {
        String id = entry.id();
        ConfigFileEditor editor = new ConfigFileEditor(context.loader());
        boolean plaintext;
        try {
            plaintext = editor.fileHasPlaintextSecret(context.configFile());
        } catch (IOException | RuntimeException e) {
            feedback.problem(e);
            return;
        }
        // Mit Klartext-Geheimnis irgendwo in der Datei entsteht keine .bak (und eine alte wird gelöscht), sonst läge
        // das Geheimnis dort weiter; das muss der Bediener vor dem Bestätigen wissen.
        String backup = plaintext
                ? "Weil die Konfigurationsdatei ein Passwort oder Token im Klartext enthält, wird KEINE Sicherung (.bak) "
                        + "angelegt "
                        + "und eine vorhandene gelöscht; das Entfernen lässt sich nicht rückgängig machen."
                : "Die vorige Fassung bleibt als .bak erhalten.";
        if (!Dialogs.confirm(root, "Quelle entfernen", "Quelle " + id + " wirklich entfernen? Sie wird aus der "
                + "Konfigurationsdatei entfernt. " + backup + " Ihre offenen Aufträge werden abgebrochen, ihr lokaler Bestand (Seiten, "
                + "Suchindex, Analysen, Bilder) wird gelöscht; fertige Exporte bleiben. Die Quellen starten danach neu.")
                || !Dialogs.restartAllowed(root, context)) {
            return;
        }
        feedback.working("Quelle wird entfernt …");
        AppRuntime runtime = context.runtime();
        Background.execute(() -> {
            // Gehört zur Entfernung: Ein späterer Eintrag mit derselben ID erbt sonst das gespeicherte Geheimnis.
            // Erst der Tresor (verschlüsselt gemerkt), dann die Datei; scheitert die Datei, kommt er zurück.
            SecretVault vault = context.vault();
            String stored = vault.raw(id);
            vault.remove(id);
            try {
                ConfigFileEditor.Draft removed = editor.remove(context.configFile(), id);
                // Auch der Schalter gehört zur Quelle: Eine neue Quelle mit derselben ID startet sonst abgeschaltet.
                if (removed.settings() != null && removed.settings().disabled(id)) {
                    java.util.Set<String> disabled = new java.util.TreeSet<>(removed.settings().disabledSources());
                    disabled.remove(id);
                    removed = editor.withDisabledSources(context.configFile(), removed, disabled);
                }
                if (removed.settings() != null && removed.settings().syncRules().containsKey(id)) {
                    removed = editor.withSyncRule(context.configFile(), removed, id, SourceSyncOverride.NONE);
                }
                // Ebenso die Freigabe für den KI-Dienst.
                if (removed.settings() != null && removed.settings().ai().externalProcessingSources().contains(id)) {
                    removed = editor.withAi(context.configFile(), removed,
                            SourceForm.withRelease(removed.settings(), id, false));
                }
                editor.save(context.configFile(), removed, !plaintext);
            } catch (IOException | RuntimeException e) {
                if (stored != null) {
                    try {
                        vault.restore(id, stored);
                    } catch (IOException | RuntimeException restore) {
                        e.addSuppressed(restore);
                    }
                }
                throw e;
            }
            // Erst nach der Datei: Der Core bricht die Aufträge ab und löscht den Bestand der Quelle (#188).
            if (runtime != null) {
                runtime.workspace().removeSource(id);
            }
        }, () -> {
            context.secrets().remove(id);
            context.reload(() -> feedback.success("Quelle " + id + " entfernt"));
        }, feedback::problem);
    }

    /** Startet einen Auftrag für einen Space. */
    @FunctionalInterface
    private interface SpaceStart {
        JobStatus start(Workspace workspace, String sourceId, String spaceKey);
    }

    /**
     * Startet für die angehakten Spaces, sonst den gewählten, je einen Auftrag: Kreispfeil (vollständiger Abgleich),
     * Initialisieren oder Änderungen prüfen. Ohne Auswahl startet nichts, auch nicht der erste Space der Liste.
     */
    static final String SYNC_CARD_TOOLTIP = "Änderungen seit dem letzten Lauf nachholen: je Space dieser Quelle ein "
            + "Auftrag im Hintergrund; die Kreispfeile bleiben grau, bis alle durch sind";

    /** Quellen, deren Nachholen läuft; so lange bleiben die Kreispfeile ihrer Karte ausgegraut. */
    private final java.util.Set<String> catchingUp = new java.util.HashSet<>();
    /** Laufende Wachen auf die Nachhol-Aufträge, je Quelle eine; bei Neustart der Laufzeit geben sie auf. */
    private final Map<String, CatchUpWatch> watches = new java.util.HashMap<>();

    /** Für Tests: die Kreispfeile an der Karte dieser Quelle. */
    IconButton syncButton(String sourceId) {
        SourceCard card = cards.get(sourceId);
        return card == null ? null : card.sync;
    }

    /**
     * Kreispfeile an der Quellenkarte: je Space der Quelle die Änderungen seit dem letzten bestätigten Stand nachholen
     * ({@link Workspace#catchUp}), in der Betriebsart der Quelle; Spaces ohne bestätigten Stand bekommen einen ersten.
     * Der Knopf bleibt ausgegraut, bis jeder gestartete Auftrag beendet ist, auch gescheitert; das Ergebnis steht in
     * der Statuszeile und unter Aufträge.
     */
    /**
     * Holt die Änderungen einer Quelle nach, je Space ein Auftrag; {@code spaceKeys} leer heißt alle Spaces, die die
     * Verbindung kennt. Auch aus dem Baum (Kreispfeile an Quelle oder Space, Angelo 16.11.2026). Die ganze Quelle
     * läuft nur einmal zugleich (die Karte zeigt es); einzelne Spaces starten unabhängig davon, damit kein Klick
     * verloren geht (Codex zu #802).
     *
     * @return ob gestartet wurde; {@code false} ohne Spaces oder solange die ganze Quelle schon nachholt
     */
    boolean catchUp(String id, List<String> spaceKeys) {
        return catchUp(id, spaceKeys, CatchUpReport.NONE);
    }

    /**
     * Ausgang eines Nachholens für einen Aufrufer außerhalb dieser Ansicht, etwa die Kreispfeile im Baum: Deren Klick
     * sieht die Meldezeile hier nicht (EDT).
     */
    interface CatchUpReport {

        CatchUpReport NONE = new CatchUpReport() {
            @Override
            public void started(List<String> jobs) {
            }

            @Override
            public void failed(String message) {
            }
        };

        /** Alle Aufträge laufen. */
        void started(List<String> jobs);

        /** Mindestens ein Space startete nicht, oder das Nachholen scheiterte. */
        void failed(String message);

        /**
         * Die Aufträge, die tatsächlich angelaufen sind, auch wenn andere Spaces nicht starteten; vor {@link #started}
         * bzw. {@link #failed}. Wer ihr Ende abonnieren will, bekommt sie so immer.
         */
        default void accepted(List<String> jobs) {
        }
    }

    /** Wie {@link #catchUp(String, List)}, meldet den Ausgang zusätzlich an {@code report}. */
    boolean catchUp(String id, List<String> spaceKeys, CatchUpReport report) {
        AppRuntime runtime = context.runtime();
        List<String> keys = spaceKeys.isEmpty()
                ? context.connection(id).spaces().stream().map(Partition::key).toList() : spaceKeys;
        if (runtime == null || keys.isEmpty()) {
            feedback.info("Keine Spaces bekannt", "Zuerst die Verbindung prüfen; danach holen die Kreispfeile je Space "
                    + "die Änderungen nach.");
            report.failed("Nachholen nicht gestartet: keine Spaces bekannt; zuerst die Verbindung prüfen");
            return false;
        }
        boolean whole = spaceKeys.isEmpty();
        if (whole) {
            if (!catchingUp.add(id)) {
                report.failed("Nachholen nicht gestartet: die Quelle holt schon nach");
                return false;
            }
            cards.values().forEach(SourceCard::update);
        }
        // In der Betriebsart, die unter Synchronisierung für die Quelle gilt (Standard: Cache synchronisieren).
        SyncMode mode = context.settings() != null ? context.settings().effectiveSync(id).mode()
                : com.aresstack.spaceharvester.application.configuration.SyncSettings.DEFAULT_MODE;
        feedback.working("Nachholen von " + Texts.count(keys.size(), "Space", "Spaces") + " wird gestartet …");
        // Die ganze Quelle steht in der Auftragsliste als eine aufklappbare Zeile über ihren Spaces (Angelo 22.11.2026).
        String group = whole && keys.size() > 1 ? java.util.UUID.randomUUID().toString() : null;
        Background.run(() -> {
            if (!LargeFolders.confirm(context, id, null)) {
                return null;
            }
            List<String> jobs = new ArrayList<>();
            Map<String, Exception> failed = new LinkedHashMap<>();
            for (String key : keys) {
                try {
                    jobs.add(runtime.workspace().catchUp(id, key, mode, group).id());
                } catch (RuntimeException e) {
                    failed.put(key, e);
                }
            }
            return new CatchUpStarted(jobs, failed);
        }, started -> {
            if (started == null) {
                report.failed("Nachholen abgebrochen");
                if (whole) {
                    watches.remove(id);
                    catchingUp.remove(id);
                    cards.values().forEach(SourceCard::update);
                }
                feedback.info("Nachholen abgebrochen", "Nichts gestartet.");
                return;
            }
            if (!started.jobs().isEmpty()) {
                report.accepted(List.copyOf(started.jobs()));
            }
            if (started.failed().isEmpty()) {
                report.started(started.jobs());
            } else {
                report.failed(Texts.count(started.failed().size(), "Space", "Spaces") + " nicht nachgeholt: "
                        + started.failed().entrySet().stream()
                        .map(f -> f.getKey() + ": " + Problems.describe(f.getValue()).title())
                        .collect(java.util.stream.Collectors.joining("; ")));
            }
            if (!whole) {
                // Einzelne Spaces: keine Karten-Sperre, keine Beobachtung; der Auftrag steht unter Aufträge.
                if (started.failed().isEmpty()) {
                    feedback.success(Texts.count(started.jobs().size(), "Space wird", "Spaces werden") + " nachgeholt");
                } else {
                    feedback.warning(Texts.count(started.failed().size(), "Space", "Spaces") + " nicht gestartet",
                            started.failed().entrySet().stream().map(f -> f.getKey() + ": " + f.getValue().getMessage())
                                    .collect(java.util.stream.Collectors.joining("\n")));
                }
                return;
            }
            if (started.jobs().isEmpty()) {
                finishCatchUp(id, new CatchUpResult(0, 0, started.failed()));
                return;
            }
            if (context.runtime() != runtime) {
                // Die Laufzeit wurde zwischen Start und Rückkehr neu gestartet; ihre Aufträge sind beendet.
                finishCatchUp(id, new CatchUpResult(started.jobs().size(), started.jobs().size(), started.failed()));
                return;
            }
            CatchUpWatch watch = new CatchUpWatch(runtime, id, started);
            watches.put(id, watch);
            watch.begin();
        }, error -> {
            report.failed("Nachholen ließ sich nicht starten: " + Problems.describe(error).title());
            if (whole) {
                finishCatchUp(id, error);
            } else {
                feedback.problem(error);
            }
        });
        return true;
    }

    private void finishCatchUp(String id, CatchUpResult result) {
        watches.remove(id);
        catchingUp.remove(id);
        cards.values().forEach(SourceCard::update);
        String done = Texts.count(result.started(), "Space", "Spaces") + " nachgeholt";
        if (result.failed().isEmpty() && result.broken() == 0) {
            feedback.success(done);
        } else {
            int notOk = result.failed().size() + result.broken();
            feedback.warning(Texts.count(result.started() - result.broken(), "Space", "Spaces") + " nachgeholt, "
                    + Texts.count(notOk, "Space", "Spaces") + " nicht",
                    result.failed().entrySet().stream().map(f -> f.getKey() + ": " + f.getValue().getMessage())
                            .collect(java.util.stream.Collectors.joining("\n"))
                            + (result.broken() == 0 ? "" : "\nEinzelheiten unter Aufträge"));
        }
    }

    private void finishCatchUp(String id, Throwable error) {
        watches.remove(id);
        catchingUp.remove(id);
        cards.values().forEach(SourceCard::update);
        feedback.problem(error);
    }

    private record CatchUpStarted(List<String> jobs, Map<String, Exception> failed) {
    }

    private record CatchUpResult(int started, int broken, Map<String, Exception> failed) {
    }

    /**
     * Wartet auf das Ende der Nachhol-Aufträge einer Quelle ohne Abfragen (ADR 0027): erst beim Core anmelden
     * ({@link Workspace#subscribeJobs}), dann den Stand jedes Auftrags einmal lesen, danach nur Meldungen. Sobald jeder
     * Auftrag beendet ist (auch gescheitert oder gelöscht), meldet die Statuszeile das Ergebnis.
     */
    private final class CatchUpWatch implements com.aresstack.spaceharvester.application.jobs.JobListener {

        private final AppRuntime runtime;
        private final String sourceId;
        private final CatchUpStarted started;
        /** Noch nicht beendete Aufträge. */
        private final java.util.Set<String> open;
        private int broken;
        private boolean finished;
        private com.aresstack.spaceharvester.application.observe.Subscription subscription =
                com.aresstack.spaceharvester.application.observe.Subscription.NONE;

        CatchUpWatch(AppRuntime runtime, String sourceId, CatchUpStarted started) {
            this.runtime = runtime;
            this.sourceId = sourceId;
            this.started = started;
            this.open = new java.util.HashSet<>(started.jobs());
        }

        void begin() {
            subscription = runtime.workspace().subscribeJobs(this);
            // Was zwischen Start und Anmeldung schon endete, holt das einmalige Lesen nach.
            Background.run(() -> {
                List<JobStatus> current = new ArrayList<>();
                for (String job : started.jobs()) {
                    current.add(runtime.workspace().job(job));
                }
                return current;
            }, current -> {
                for (int i = 0; i < current.size(); i++) {
                    JobStatus status = current.get(i);
                    if (status == null) {
                        ended(started.jobs().get(i), false);
                    } else {
                        changed(status);
                    }
                }
            }, error -> {
                subscription.close();
                synchronized (this) {
                    finished = true;
                }
                finishCatchUp(sourceId, error);
            });
        }

        /**
         * Gibt die Wache auf, ohne ein Ergebnis zu melden (EDT); die Kreispfeile werden wieder frei.
         *
         * @return ob sie noch lief
         */
        boolean abandon() {
            synchronized (this) {
                if (finished) {
                    return false;
                }
                finished = true;
            }
            subscription.close();
            watches.remove(sourceId);
            catchingUp.remove(sourceId);
            return true;
        }

        @Override
        public void changed(JobStatus status) {
            if (status.state().terminal()) {
                ended(status.id(), status.state() == com.aresstack.spaceharvester.application.jobs.JobState.COMPLETED);
            }
        }

        @Override
        public void removed(JobStatus last) {
            ended(last.id(), last.state() == com.aresstack.spaceharvester.application.jobs.JobState.COMPLETED);
        }

        /** Vom Zustell-Thread des Core oder vom EDT; das Ergebnis kommt einmal, auf dem EDT. */
        private void ended(String jobId, boolean ok) {
            boolean done;
            synchronized (this) {
                if (finished || !open.remove(jobId)) {
                    return;
                }
                if (!ok) {
                    broken++;
                }
                done = open.isEmpty();
                finished = done;
            }
            if (done) {
                subscription.close();
                CatchUpResult result = new CatchUpResult(started.jobs().size(), broken, started.failed());
                javax.swing.SwingUtilities.invokeLater(() -> finishCatchUp(sourceId, result));
            }
        }
    }

    private void startSpaces(String one, String many, SpaceStart action) {
        List<String> keys = spaceTargets();
        String id = selectedId();
        AppRuntime runtime = context.runtime();
        if (keys.isEmpty()) {
            feedback.info("Bitte zuerst einen Space auswählen",
                    "Die Aktionen gelten für den gewählten Space oder alle angehakten.");
            spaces.requestFocusInWindow();
            return;
        }
        if (id == null || runtime == null) {
            return;
        }
        feedback.working(one + " wird gestartet …");
        // Jeder Space für sich: Scheitert ein späterer Start (Auftragsgrenze, läuft schon), laufen die früheren weiter
        // und die Meldung nennt beides.
        Background.run(() -> {
            if (!LargeFolders.confirm(context, id, null)) {
                return null;
            }
            List<JobStatus> started = new ArrayList<>();
            Map<String, Exception> failed = new LinkedHashMap<>();
            for (String key : keys) {
                try {
                    started.add(action.start(runtime.workspace(), id, key));
                } catch (RuntimeException e) {
                    failed.put(key, e);
                }
            }
            if (started.isEmpty() && !failed.isEmpty()) {
                throw failed.values().iterator().next();
            }
            return new java.util.AbstractMap.SimpleEntry<>(started, failed);
        }, result -> {
            if (result == null) {
                feedback.info(one + " abgebrochen", "Nichts gestartet.");
                return;
            }
            List<JobStatus> started = result.getKey();
            Map<String, Exception> failed = result.getValue();
            String done = started.size() == 1 && failed.isEmpty() ? one + " von " + keys.get(0) + " gestartet"
                    : Texts.count(started.size(), one, many) + " gestartet";
            if (failed.isEmpty()) {
                feedback.success(done);
            } else {
                feedback.warning(done + ", " + Texts.count(failed.size(), "Space", "Spaces") + " nicht",
                        failed.entrySet().stream().map(f -> f.getKey() + ": " + f.getValue().getMessage())
                                .collect(java.util.stream.Collectors.joining("\n")));
            }
            if (started.size() == 1 && failed.isEmpty()) {
                context.navigator().showJob(started.get(0).id());
            } else {
                context.navigator().show(AppContext.Section.ACTIVITIES);
            }
        }, feedback::problem);
    }

    /**
     * Lädt Katalogstand und Zähler der Spaces aus dem Cache, ohne die Quelle zu fragen; gilt nur, solange dieselbe
     * Quelle gewählt ist.
     */
    private void loadCatalogs(String sourceId, List<Partition> partitions) {
        AppRuntime runtime = context.runtime();
        if (runtime == null || partitions.isEmpty()) {
            return;
        }
        Background.run(() -> {
            Map<String, SpaceCatalog> catalogs = new LinkedHashMap<>();
            for (Partition partition : partitions) {
                try {
                    catalogs.put(partition.key(), runtime.workspace().catalog(sourceId, partition.key()));
                } catch (RuntimeException e) {
                    // ohne Recht oder Quelle gerade nicht aktiv: die Zeile bleibt ohne Stand
                }
            }
            return catalogs;
        }, catalogs -> {
            if (sourceId.equals(spacesOf)) {
                spacesModel.catalogs(catalogs);
            }
        }, failure -> { });
    }

    /** Die angehakten Spaces, ohne Häkchen der gewählte. */
    List<String> spaceTargets() {
        List<String> marked = spacesModel.marked();
        return marked.isEmpty() ? selectedSpace().map(Partition::key).map(List::of).orElse(List.of()) : marked;
    }

    private void updateSpaceActions() {
        List<String> keys = spaceTargets();
        boolean ready = !keys.isEmpty() && context.runtime() != null;
        reconcile.setEnabled(ready);
        initialize.setEnabled(ready);
        checkChanges.setEnabled(ready);
        spaceLine.setText(keys.isEmpty() ? "Space wählen oder anhaken, um ihn abzugleichen, zu initialisieren oder Änderungen zu prüfen"
                : keys.size() == 1 ? "Space " + keys.get(0)
                : Texts.count(keys.size(), "Space", "Spaces") + " angehakt: " + String.join(", ", keys));
    }

    private void reselect(String key) {
        if (key == null) {
            return;
        }
        for (int i = 0; i < spacesModel.rows.size(); i++) {
            if (spacesModel.rows.get(i).key().equals(key)) {
                int view = spaces.convertRowIndexToView(i);
                if (view >= 0) {
                    spaces.setRowSelectionInterval(view, view);
                }
                return;
            }
        }
    }

    /** Startet je Space sofort einen Download dieser Quelle ({@link Downloads}). */
    private void exportSpaces(List<String> keys) {
        String id = selectedId();
        if (id != null && !keys.isEmpty()) {
            context.navigator().download(id, keys);
        }
    }

    private void updateExportButtons() {
        int marked = spacesModel.marked().size();
        exportMarked.setEnabled(marked > 0);
        exportMarked.setText(marked == 0 ? "Ausgewählte herunterladen" : "Ausgewählte herunterladen (" + marked + ")");
        exportAll.setEnabled(!spacesModel.rows.isEmpty());
    }

    /** Für Tests: hakt einen Space an wie ein Klick in die erste Spalte. */
    void mark(String key, boolean marked) {
        for (int i = 0; i < spacesModel.rows.size(); i++) {
            if (spacesModel.rows.get(i).key().equals(key)) {
                spacesModel.setValueAt(marked, i, SpacesModel.MARK);
            }
        }
    }

    /** Für Tests: der Export-Knopf in der Zeile dieses Space. */
    void exportRow(String key) {
        exportSpaces(List.of(key));
    }

    private void openSelectedSpace() {
        selectedSpace().ifPresent(space -> context.navigator().openSpace(selectedId(), space.key()));
    }

    /** Für Tests: wechselt den Reiter. */
    void showTab(String name) {
        tabs.select(name);
    }

    /** Für Tests: der gezeigte Reiter (Spaces, Synchronisierung, Einstellungen, Fähigkeiten). */
    String selectedTab() {
        return tabs.selected();
    }

    private String selectedId() {
        AppSettings.SourceEntry entry = selectedEntry();
        return entry == null ? null : entry.id();
    }

    private Optional<Partition> selectedSpace() {
        int row = spaces.getSelectedRow();
        return row < 0 ? Optional.empty() : Optional.of(spacesModel.rows.get(spaces.convertRowIndexToModel(row)));
    }

    /** Die Karten untereinander, so breit wie der Sichtbereich: lange Namen brechen um, nichts scrollt waagerecht. */
    private static final class CardsPanel extends JPanel implements Scrollable {

        private static final int GAP = 8;

        CardsPanel() {
            super(null);
            setBackground(Comic.SURFACE);
        }

        /** Höhen aus der tatsächlichen Breite: umbrechende Namen kennen ihre Höhe erst mit der Breite. */
        @Override
        public void doLayout() {
            int y = place(getWidth(), true);
            if (y != lastHeight) {
                lastHeight = y;
                revalidate();
            }
        }

        /** Überschriften mit ihrer festen Höhe, Karten mit ihrer Höhe bei dieser Breite; versteckte Karten fehlen. */
        private int place(int width, boolean apply) {
            int y = 0;
            for (Component c : getComponents()) {
                if (!c.isVisible()) {
                    continue;
                }
                int h = c instanceof SourceCard card ? card.heightFor(width) : c.getPreferredSize().height;
                if (apply) {
                    c.setBounds(0, y, width, h);
                }
                y += h + (c instanceof SourceCard ? GAP : 2);
            }
            return y;
        }

        private int lastHeight = -1;

        @Override
        public Dimension getPreferredSize() {
            int width = getWidth() > 0 ? getWidth() : getParent() != null && getParent().getWidth() > 0
                    ? getParent().getWidth() : 220;
            return new Dimension(width, place(width, false));
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return 24;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(24, visible.height - 48);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return getParent() != null && getParent().getHeight() > getPreferredSize().height;
        }
    }

    /**
     * Eine Quelle als Karte: Verbindungszeichen, Name (bricht um), Art und Ort, Zustand und die Aktionen als
     * Symbolknöpfe mit Tooltip. Ein Klick auf die Karte wählt die Quelle; Tab erreicht die Knöpfe.
     */
    private final class SourceCard extends JPanel {

        private final AppSettings.SourceEntry entry;
        private final StatusMark mark = new StatusMark();
        private final JTextArea name = Comic.note("");
        private final JTextArea where = Comic.note("");
        private final JTextArea state = Comic.note("");
        private final IconButton edit = new IconButton(Glyph.PENCIL, "Einstellungen der Quelle öffnen");
        private final IconButton remove = new IconButton(Glyph.TRASH,
                "Quelle entfernen (fragt nach; der lokale Bestand bleibt im Datenordner)");
        /** Kreispfeile vor den drei Punkten: Änderungen seit dem letzten bestätigten Stand je Space nachholen. */
        // Zwei sich verfolgende Kreispfeile, das übliche Aktualisieren-Symbol (Angelo, 16.11.2026).
        final IconButton sync = new IconButton(Glyph.SYNC, SYNC_CARD_TOOLTIP);
        private final IconButton more = new IconButton(Glyph.MORE, "Weitere Aktionen");

        private final JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        /** Schleier über der Karte, solange ein Lauf an ihr hängt (Zertifikatsexport); sonst unsichtbar. */
        final BusyOverlay busy = new BusyOverlay(transparent());

        SourceCard(AppSettings.SourceEntry entry) {
            super(null);
            this.entry = entry;
            setOpaque(true);
            busy.setVisible(false);
            add(busy);
            SourceSettingsConfig config = entry.config();
            name.setText(config.title() == null ? config.id() : config.title());
            name.setFont(Comic.semiBold(13.5f));
            name.setForeground(Comic.INK);
            where.setText(Texts.sourceType(config.type()) + " · " + where(config)
                    + (config.showInExplorer() ? "" : " · Im Baum ausgeblendet")
                    + (config.includeInGlobalSearch() ? "" : " · Nur gezielte Suche"));
            setToolTipText(config.includeInGlobalSearch() ? null : "Nur gezielte Suche – nicht in der globalen Suche");
            where.setForeground(Comic.MUTED);
            where.setFont(Comic.regular(12f));
            state.setFont(Comic.regular(12f));

            add(mark);
            add(name);
            add(where);
            add(state);
            actions.setOpaque(false);
            actions.add(edit);
            actions.add(remove);
            actions.add(sync);
            actions.add(more);
            add(actions);

            edit.addActionListener(e -> {
                select(entry.id());
                tabs.select(SETTINGS);
            });
            remove.addActionListener(e -> {
                select(entry.id());
                SourcesView.this.remove(entry);
            });
            sync.addActionListener(e -> {
                select(entry.id());
                SourcesView.this.catchUp(entry.id(), List.of());
            });
            more.addActionListener(e -> {
                select(entry.id());
                PopupHover.clearOnClose(menu(), more)
                        .show(more, 0, more.getHeight());
            });
            MouseAdapter choose = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    select(entry.id());
                }
            };
            for (Component c : List.of(this, name, where, state, mark, actions)) {
                c.addMouseListener(choose);
            }
            getAccessibleContext().setAccessibleName(name.getText());
        }

        private JPopupMenu menu() {
            JPopupMenu menu = new JPopupMenu();
            JMenuItem wizard = new JMenuItem("Bearbeiten …");
            wizard.addActionListener(e -> SourcesView.this.edit(entry));
            menu.add(wizard);
            boolean off = disabled(entry);
            boolean running = context.runtime() != null && !off
                    && !context.runtime().waitingForSecret().contains(entry.id());
            JMenuItem check = new JMenuItem("Verbindung prüfen …");
            check.setToolTipText("Prüft Proxy, Namensauflösung, TCP, TLS, Anmeldung und API und lädt die Spaces live");
            check.setEnabled(running && context.connection(entry.id()).state() != AppContext.Connection.State.CHECKING);
            check.addActionListener(e -> SourcesView.this.check(entry));
            menu.add(check);
            JMenuItem certificates = new JMenuItem("Zertifikate exportieren …");
            boolean https = https(entry);
            // Nie ausblenden, nur sperren: das Menü sieht je Quelle gleich aus (UX-Manager, Strang ZX).
            certificates.setToolTipText(!https ? "Nur für Quellen mit https"
                    : "Serverkette samt fehlender Zertifizierungsstellen und das Client-Zertifikat (öffentlicher "
                    + "Teil) als ZIP mit Anleitung in den Ausgabeordner, zum Import auf einem anderen Rechner");
            certificates.setEnabled(https && context.runtime() != null && !busy.isBusy());
            certificates.addActionListener(e -> SourcesView.this.exportCertificates(this, false));
            menu.add(certificates);
            // Eigener Eintrag mit Untermenü (ein Elterneintrag mit ▸ löst beim Klick nichts aus; UX-Manager).
            javax.swing.JMenu codes = new javax.swing.JMenu("Zertifikate als QR-Code");
            String codesTip = !https ? "Nur für Quellen mit https"
                    : "Ein QR-Code je vertrautem Zertifikat (Inhalt PEM), zum Abscannen mit dem Telefon";
            codes.setToolTipText(codesTip);
            codes.setEnabled(certificates.isEnabled());
            JMenuItem showCodes = new JMenuItem("Anzeigen …");
            showCodes.setToolTipText("Die QR-Codes groß am Bildschirm zeigen, einen nach dem anderen");
            showCodes.addActionListener(e -> SourcesView.this.showCertificateCodes(this));
            codes.add(showCodes);
            JMenuItem saveCodes = new JMenuItem("Als Bilder speichern");
            saveCodes.setToolTipText("Je Zertifikat ein PNG als ZIP in den Ausgabeordner");
            saveCodes.addActionListener(e -> SourcesView.this.exportCertificates(this, true));
            codes.add(saveCodes);
            menu.add(codes);
            JMenuItem export = new JMenuItem("Herunterladen");
            export.setToolTipText("Je Space dieser Quelle sofort einen Download starten");
            export.setEnabled(running);
            export.addActionListener(e -> context.navigator().download(entry.id(), List.of()));
            menu.add(export);
            JMenuItem toggle = new JMenuItem(off ? "Einschalten" : "Abschalten …");
            toggle.setToolTipText(off ? "Die Quelle wieder suchen, lesen und abgleichen"
                    : "Die Quelle ruhen lassen; Einstellungen und lokaler Bestand bleiben");
            toggle.addActionListener(e -> SourcesView.this.enable(entry, off));
            menu.add(toggle);
            if (entry.config().auth().type() != SourceSettingsConfig.AuthType.NONE) {
                JMenuItem secret = new JMenuItem("Zugangsdaten für diese Sitzung eingeben …");
                secret.setToolTipText("Passwort oder Token nur für diese Sitzung; es wird nicht gespeichert");
                secret.addActionListener(e -> askSecret(entry));
                menu.add(secret);
            }
            JMenuItem importing = new JMenuItem("JSON-Paket importieren …");
            importing.setToolTipText("Ein Paket „JSON mit Medien“ (export.zip) in den lokalen Bestand dieser Quelle "
                    + "übernehmen, ohne die Quelle zu fragen");
            importing.setEnabled(context.runtime() != null
                    && !context.runtime().waitingForSecret().contains(entry.id()));
            importing.addActionListener(e -> SourcesView.this.importPackage(entry));
            menu.add(importing);
            JMenuItem withoutReason = new JMenuItem("Ohne Erwerbsgrund bereinigen …");
            withoutReason.setToolTipText("Lokal gespeicherte Ressourcen entfernen, die weder der eingestellte Umfang "
                    + "noch eine Indexieren-Markierung noch die Navigation begründet; Originale bleiben in der Quelle");
            withoutReason.setEnabled(context.runtime() != null && !dataBeingDeleted(entry)
                    && !context.runtime().waitingForSecret().contains(entry.id()));
            withoutReason.addActionListener(e -> SourcesView.this.cleanUp(entry));
            menu.add(withoutReason);
            JMenuItem purge = new JMenuItem("Daten bereinigen …");
            purge.setToolTipText("Alle lokal gespeicherten Daten dieser Quelle löschen; die Quelle bleibt eingerichtet");
            // Auch abgeschaltet; nur nicht, solange der Core die Quelle nicht geöffnet hat (wartet auf ihr Geheimnis).
            boolean deleting = dataBeingDeleted(entry);
            purge.setEnabled(context.runtime() != null && !deleting
                    && !context.runtime().waitingForSecret().contains(entry.id()));
            if (deleting) {
                // Fundstelle 22: Ein zweites Bereinigen bräche das laufende Löschen ab.
                purge.setToolTipText("Gesperrt: Die Daten dieser Quelle werden gerade gelöscht; Fortschritt unter "
                        + "Aufträge");
            }
            purge.addActionListener(e -> SourcesView.this.purge(entry));
            menu.add(purge);
            return menu;
        }

        /** Übernimmt Auswahl und Verbindungsstand; die Karte selbst bleibt dieselbe. */
        void update() {
            boolean chosen = entry.id().equals(selected);
            setBackground(chosen ? Comic.YELLOW : Comic.SURFACE);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(chosen ? Comic.INK : entry.config().includeInGlobalSearch()
                            ? Comic.LINE : AppColors.of("app.SourcesView.chosenBorder"), chosen ? 2 : 1, true),
                    BorderFactory.createEmptyBorder(chosen ? 7 : 8, chosen ? 7 : 8, chosen ? 5 : 6, chosen ? 7 : 8)));
            AppContext.Connection connection = context.connection(entry.id());
            boolean waiting = context.runtime() != null && context.runtime().waitingForSecret().contains(entry.id());
            String text;
            Color color;
            StatusMark.State mode;
            boolean removing = removing(entry);
            if (removing) {
                // Fundstelle 22: wieder eingerichtet, aber die Daten der entfernten Quelle werden noch gelöscht.
                text = "Wird noch entfernt · danach leer und wieder bereit";
                color = com.aresstack.spaceharvester.app.ui.controls.StatusLabel.WARNING_COLOR;
                mode = StatusMark.State.UNCHECKED;
            } else if (disabled(entry)) {
                text = "Abgeschaltet · Einstellungen und Bestand bleiben";
                color = Comic.MUTED;
                mode = StatusMark.State.UNCHECKED;
            } else if (waiting) {
                text = "Zugangsdaten fehlen";
                color = Comic.RED;
                mode = StatusMark.State.FAILED;
            } else {
                switch (connection.state()) {
                    case CONNECTED -> {
                        text = "Verbunden · " + Texts.count(connection.spaces().size(), "Space", "Spaces");
                        color = Comic.INK;
                        mode = StatusMark.State.CONNECTED;
                    }
                    case FAILED -> {
                        text = "Fehler: " + Problems.describe(connection.error()).title();
                        color = Comic.RED;
                        mode = StatusMark.State.FAILED;
                    }
                    case CHECKING -> {
                        text = "Wird geprüft …";
                        color = Comic.BLUE;
                        mode = StatusMark.State.CHECKING;
                    }
                    default -> {
                        text = "Nicht geprüft";
                        color = Comic.MUTED;
                        mode = StatusMark.State.UNCHECKED;
                    }
                }
            }
            state.setText(text);
            state.setForeground(color);
            mark.state(mode, text);
            // Ausgegraut, bis alle gestarteten Aufträge durch oder gescheitert sind, wie die Knöpfe beim Export.
            sync.setEnabled(!removing && !disabled(entry) && !waiting
                    && connection.state() == AppContext.Connection.State.CONNECTED
                    && !catchingUp.contains(entry.id()));
            revalidate();
            repaint();
        }

        private static final int MARK = 18;
        private static final int GAP = 8;

        /** Höhe der Karte bei dieser Breite; die Texte brechen in der Spalte neben dem Zeichen um. */
        int heightFor(int width) {
            return place(width, false);
        }

        @Override
        public void doLayout() {
            place(getWidth(), true);
            busy.setBounds(0, 0, getWidth(), getHeight());
        }

        /** Zeigt bzw. nimmt den Schleier; {@code cancel} ist die Esc-Fläche, {@code null} ohne. */
        void busy(String text, Runnable cancel) {
            boolean on = text != null;
            busy.setText(on ? text : "");
            busy.onCancel(on ? cancel : null);
            busy.setVisible(on);
            busy.setBusy(on);
            setComponentZOrder(busy, 0);
            revalidate();
            repaint();
        }

        private int place(int width, boolean apply) {
            Insets in = getInsets();
            int x = in.left + MARK + GAP;
            int column = Math.max(60, width - x - in.right);
            int y = in.top;
            for (JTextArea area : List.of(name, where, state)) {
                area.setSize(column, Short.MAX_VALUE);
                int h = area.getPreferredSize().height;
                if (apply) {
                    area.setBounds(x, y, column, h);
                }
                y += h;
            }
            if (apply) {
                mark.setBounds(in.left, in.top, MARK, MARK);
            }
            y += 4;
            int h = actions.getPreferredSize().height;
            if (apply) {
                actions.setBounds(x - 2, y, column + 2, h);
            }
            return y + h + in.bottom;
        }

        @Override
        public Dimension getPreferredSize() {
            int width = getWidth() > 0 ? getWidth() : 220;
            return new Dimension(width, heightFor(width));
        }
    }

    /** Eine Spalte ohne eigenen Rand, bündig mit der Space-Tabelle im Nachbarreiter. */
    private static JScrollPane flush(JScrollPane column) {
        ((JComponent) column.getViewport().getView()).setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
        column.setBorder(BorderFactory.createEmptyBorder());
        return column;
    }

    /** Nur der letzte Ordnername; der volle Pfad steht rechts unter Einstellungen. */
    private static String folder(String directory) {
        String trimmed = directory.replaceAll("[/\\\\]+$", "");
        int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        return slash < 0 ? trimmed : trimmed.substring(slash + 1);
    }

    private static String where(SourceSettingsConfig config) {
        return config.baseUrl() == null ? folder(config.options().getOrDefault("directory", ""))
                : config.baseUrl().getHost() != null ? config.baseUrl().getHost()
                : config.baseUrl().getRawAuthority() != null ? config.baseUrl().getRawAuthority()
                : config.baseUrl().toString();
    }

    /** Zeichnet einen runden Symbolknopf wie {@link IconButton} in eine Tabellenzelle. */
    private static final class RowButton extends JLabel implements javax.swing.table.TableCellRenderer {

        private final java.util.function.IntSupplier hoverRow;
        private boolean hover;

        RowButton(Glyph glyph, String tooltip, java.util.function.IntSupplier hoverRow) {
            super(glyph);
            this.hoverRow = hoverRow;
            setHorizontalAlignment(CENTER);
            setToolTipText(tooltip);
            setForeground(Comic.INK);
            setOpaque(true);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
                                                       int row, int column) {
            hover = row == hoverRow.getAsInt();
            setBackground(selected ? table.getSelectionBackground() : table.getBackground());
            return this;
        }

        @Override
        protected void paintComponent(java.awt.Graphics graphics) {
            graphics.setColor(getBackground());
            graphics.fillRect(0, 0, getWidth(), getHeight());
            if (hover) {
                RoundHover.paint(graphics, 0, 0, getWidth(), getHeight(), false);
            }
            Glyph glyph = (Glyph) getIcon();
            glyph.paintIcon(this, graphics, (getWidth() - glyph.getIconWidth()) / 2,
                    (getHeight() - glyph.getIconHeight()) / 2);
        }
    }

    private static final class SpacesModel extends AbstractTableModel {

        static final int MARK = 0;
        static final int NAME = 1;
        static final int KEY = 2;
        static final int STATE = 3;
        static final int PAGES = 4;
        static final int EXPORT = 5;

        private List<Partition> rows = new ArrayList<>();
        /** Katalogstand je Space-Key, sobald geladen. */
        private Map<String, SpaceCatalog> catalogs = Map.of();
        /** Angehakte Spaces (Schlüssel); bleiben beim Neuladen derselben Quelle erhalten. */
        private final java.util.Set<String> marked = new java.util.LinkedHashSet<>();
        private Runnable onMarked = () -> { };

        void set(List<Partition> partitions) {
            rows = new ArrayList<>(partitions);
            marked.retainAll(rows.stream().map(Partition::key).toList());
            catalogs = Map.of();
            fireTableDataChanged();
        }

        void catalogs(Map<String, SpaceCatalog> loaded) {
            catalogs = Map.copyOf(loaded);
            fireTableDataChanged();
        }

        SpaceCatalog catalog(int row) {
            return catalogs.get(rows.get(row).key());
        }

        void onMarked(Runnable listener) {
            this.onMarked = listener;
        }

        void unmarkAll() {
            marked.clear();
            fireTableDataChanged();
            onMarked.run();
        }

        /** Die angehakten Spaces in der Reihenfolge der Liste. */
        List<String> marked() {
            return rows.stream().map(Partition::key).filter(marked::contains).toList();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 6;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case NAME -> "Name";
                case KEY -> "Schlüssel";
                case STATE -> "Katalog";
                case PAGES -> "Bekannt / im Index";
                default -> "";
            };
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == MARK ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == MARK;
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            if (column == MARK) {
                String key = rows.get(row).key();
                if (Boolean.TRUE.equals(value)) {
                    marked.add(key);
                } else {
                    marked.remove(key);
                }
                fireTableCellUpdated(row, column);
                onMarked.run();
            }
        }

        @Override
        public Object getValueAt(int row, int column) {
            Partition partition = rows.get(row);
            return switch (column) {
                case MARK -> marked.contains(partition.key());
                case NAME -> partition.name();
                case KEY -> partition.key();
                case STATE -> catalogState(catalogs.get(partition.key()));
                case PAGES -> pages(catalogs.get(partition.key()));
                default -> "";
            };
        }
    }

    /** Katalogstand wie im Core: Unbekannt, Teilbestand oder Erfasst. */
    static String catalogState(SpaceCatalog catalog) {
        if (catalog == null) {
            return "";
        }
        return switch (catalog.state()) {
            case UNKNOWN -> "Unbekannt";
            case PARTIAL -> "Teilbestand";
            case CATALOGED -> "Erfasst";
        };
    }

    /** „bekannte Seiten / Inhalte im Index“, mit veralteten und zurückgehaltenen, wo es welche gibt. */
    static String pages(SpaceCatalog catalog) {
        if (catalog == null) {
            return "";
        }
        String text = catalog.knownPages() + " / " + catalog.cachedPages();
        if (catalog.stalePages() > 0) {
            text += " · " + catalog.stalePages() + " veraltet";
        }
        if (catalog.withheldPages() > 0) {
            text += " · " + catalog.withheldPages() + " zurückgehalten";
        }
        return text;
    }
}
