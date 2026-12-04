package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.runtime.AppRuntime;
import com.aresstack.spaceharvester.app.ui.AppContext;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.SignInSlot;
import com.aresstack.spaceharvester.app.ui.PillTabs;
import com.aresstack.spaceharvester.app.ui.View;
import com.aresstack.spaceharvester.application.changelog.ChangeLevel;
import com.aresstack.spaceharvester.application.passages.PassageId;
import com.aresstack.spaceharvester.application.sources.HarvestSource;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.util.List;
import java.util.Objects;

/**
 * Inhalte: die Leseansicht. Welche Seite sie zeigt, entscheidet der Explorer links (oder die Suche, ein Auftrag, eine
 * Adresse); eine eigene Quellen-, Space- oder Seitenauswahl hat sie nicht. Oben steht, wo die Seite liegt
 * (Wissensquelle › Space).
 */
public final class ContentView implements View {

    private final AppContext context;
    private final JPanel root = new JPanel(new BorderLayout());
    private final LocationBar crumbs = new LocationBar();
    private JPanel historyHeader;
    private boolean searchFront;
    /** Pfad der gezeigten Seite, sobald der Core ihn geliefert hat: die Vorfahren in der Bereichsanzeige. */
    private com.aresstack.spaceharvester.application.navigation.PageNavigation.Position position;
    private java.util.function.Consumer<com.aresstack.spaceharvester.application.navigation.PageNavigation.Position>
            positionListener = shown -> { };
    /** Markiert Quelle ({@code spaceKey} {@code null}) oder Space im Baum; die Auswahl dort bestimmt die Mitte. */
    private java.util.function.BiConsumer<String, String> locate = (source, space) -> { };
    /** Wählt eine Seite im Baum, wenn Zurück/Vor sie wieder zeigt. */
    private java.util.function.BiConsumer<String, String> locatePage = (source, pageId) -> { };
    /** Ob der Baum dem Zurück/Vor und dem Reiterwechsel folgt (Kettenschalter im Explorer, Standard ja). */
    private java.util.function.BooleanSupplier followTree = () -> true;
    private final PageDetailPanel detail;
    /** Mehrere Seiten offen wie im Command Deck; vorn steht immer genau eine (Angelo 30.11.2026). */
    private final ReaderTabs readerTabs;
    /** Stand des gezeigten Reiters (etwa „50 Knoten, 51 Kanten“) links in der Statuszeile des Hauptfensters. */
    private final com.aresstack.spaceharvester.app.ui.controls.StatusLabel statusInfo =
            new com.aresstack.spaceharvester.app.ui.controls.StatusLabel();
    private final JPanel body = new JPanel(new BorderLayout());
    /**
     * Die Mitte: die Seitenansicht; Artefakte stehen dort als Reiter wie Seiten (ADR 0053 §2), die Wippe links
     * schaltet nur noch die Seitenleiste um.
     */
    private final java.awt.CardLayout middle = new java.awt.CardLayout();
    private final JPanel middleDeck = new JPanel(middle);
    private static final String PAGE_MIDDLE = "seite";
    /** Die Mitte, solange ein Suchreiter vorn steht: die Trefferliste der Suche (ADR 0053 §4). */
    private static final String SEARCH_MIDDLE = "suche";
    /** Der Kopf der Seitenansicht (Adresse, Titel, Aktionen); solange eine Suche vorn steht, deren Kopf. */
    private JPanel top;
    /** Der Kopf der Suche („Suche in …“), {@code null} ohne Suche. */
    private JComponent searchHeader;
    /** Die Bereichsanzeige über einem Artefakt-Reiter. */
    static final String ARTIFACTS = "Artefakte";
    /** Die untere Leiste: die Werkzeuge der Seitenansicht, beim Artefakt seine Formate. */
    private final JPanel tools = new JPanel(new BorderLayout());
    /** Ob die Werkzeuge vorn die Zeile füllen ({@link View#TOOLS_FILL}), gespiegelt auf die Hülle, die die Suchleiste sieht. */
    private final java.beans.PropertyChangeListener fillMirror = event -> mirrorFill((JComponent) event.getSource());
    /** Ob links die Artefakte stehen (Wippe); dann verschwindet die Zahl am Chip. */
    private boolean artifactsFront;
    /** Ein Artefakt steht vorn: Die Bereichsanzeige nennt „Artefakte“. */
    private boolean artifactFront;
    private JPanel north;
    /** Ein Artefakt soll vorn stehen (Klick auf einen Verweis im Chat): die Leseansicht zeigen. */
    private Runnable artifactsWanted = () -> { };
    /** „Artefakte“ in der Bereichsanzeige: links die Artefakte zeigen. */
    private Runnable artifactsListWanted = () -> { };
    /** Die Export-Reiter im Reiter „Export“; Artefakte stehen dort nicht mehr. */
    private final ArtifactTabs exportTabs;
    /** Die Einmalcode-Abfrage der gezeigten Wissensquelle (ADR 0018), etwa für Anhänge und Bilder. */
    private final SignInSlot signIn;
    /** Die Artefakt-Reiter für den Chat (ADR 0053 §2): öffnen, Fokus, Änderungen. */
    private final ReaderArtifacts artifactHost;

    private String sourceId;
    /** „Wissensquellen“ im Explorer gewählt: die Bereichsanzeige nennt keine Quelle (Architekt 17.11.2026). */
    private boolean allSources;
    private String spaceKey;
    /** Der gewählte Favoriten-Ordner (ADR 0034), sonst {@code null}. */
    private ExportPanel.Selection.Collection folder;
    /**
     * Die Stellung von „mit Unterseiten“ am Ordner (ADR 0034 §6): Vorgabe an (der oberste Ordner enthält alles
     * darunter), eine Stellung für alle Ordner, gemerkt nur für die Sitzung, wie an der Seite.
     */
    private boolean folderSubfolders = true;

    public ContentView(AppContext context) {
        this.context = context;
        this.detail = new PageDetailPanel(context);
        this.readerTabs = new ReaderTabs(detail);
        // Ein leerer Reiter vorn: oben steht keine Seite mehr, Chat und Export gelten der Auswahl links.
        readerTabs.onEmptied(() -> {
            allSources = false;
            sourceId = null;
            spaceKey = null;
            position = null;
            renderCrumbs();
        });
        detail.onShown(this::pageShown);
        detail.onStatusNote(statusInfo::show);
        this.signIn = new SignInSlot(context, requests -> sourceId == null ? java.util.Optional.empty()
                : requests.pendingFor(sourceId));
        // Nach dem Einmalcode lädt die gezeigte Seite neu, damit Bilder und Anhänge ohne Sperre erscheinen.
        signIn.onAccepted(detail::reloadShown);
        root.setBackground(Comic.SURFACE);

        detail.onPosition(shown -> {
            position = shown;
            renderCrumbs();
            positionListener.accept(shown);
        });
        // Zurück/Vor (im Viewer-Header, Maustasten): Bereichsanzeige und Baum folgen dem wieder gezeigten Ort.
        detail.onNavigated(place -> {
            if (place.artifact()) {
                // Ein Artefakt liegt in keiner Wissensquelle: kein Baum, oben „Artefakte“ (ADR 0053 §2).
                artifactCrumbs();
                return;
            }
            artifactFront = false;
            allSources = false;
            sourceId = place.sourceId();
            // Ein Ordner steht als Ebene im Verlauf: Space und Wurzel des Teilbaums (ChangeLevel).
            ChangeLevel level = ChangeLevel.of(place.page() ? null : place.spaceKey());
            // Ein Reiter zeigt seine Seite schon geladen wieder: ihr Space steht fest und bleibt in der Anzeige.
            spaceKey = place.page() && detail.showsLoadedPage(place.sourceId(), place.pageId())
                    ? detail.shownSpaceKey() : level.spaceKey();
            renderCrumbs();
            if (!followTree.getAsBoolean()) {
                // Kettenschalter aus (Angelo 30.11.2026): der Baum bleibt, wie er ist; das Fadenkreuz führt hin.
                return;
            }
            if (place.page()) {
                locatePage.accept(place.sourceId(), place.pageId());
            } else if (level.subtree()) {
                locatePage.accept(place.sourceId(), level.rootPageId());
            } else {
                locate.accept(place.sourceId(), place.spaceKey());
            }
        });

        // Dieselbe Kopfleiste wie die Suche und die Seitenleisten (HeadBar): eine Höhe, eine Linie.
        top = new com.aresstack.spaceharvester.app.ui.controls.HeadBar(new BorderLayout(12, 0), 12, 12);
        top.setBackground(Comic.SURFACE);
        top.setOpaque(true);
        // Eine Zeile statt zwei (Angelo, 16.11.2026): links, wo die Seite liegt, mittig ihre Überschrift, rechts Stern
        // und das Dreieck mit den weiteren Aktionen. Die Überschrift kürzt sich mit „…“, wenn der Platz nicht reicht.
        historyHeader = locationHeader();
        top.add(historyHeader, BorderLayout.WEST);
        top.add(detail.headerTitle(), BorderLayout.CENTER);
        top.add(detail.headerActions(), BorderLayout.EAST);

        north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(top, BorderLayout.NORTH);
        // Unter dem Kopf (Adresse, Titel und Stern des vorderen Reiters) die Reiter wie im Command Deck.
        JPanel below = new JPanel(new BorderLayout());
        below.setOpaque(false);
        below.add(readerTabs.component(), BorderLayout.NORTH);
        signIn.setBorder(BorderFactory.createEmptyBorder(8, 12, 0, 12));
        below.add(signIn, BorderLayout.CENTER);
        north.add(below, BorderLayout.CENTER);
        root.add(north, BorderLayout.NORTH);
        body.setOpaque(false);
        root.add(body, BorderLayout.CENTER);
        middleDeck.setOpaque(false);
        body.add(middleDeck, BorderLayout.CENTER);
        middleDeck.add(detail, PAGE_MIDDLE);
        java.util.function.Consumer<String> status =
                text -> statusInfo.show(com.aresstack.spaceharvester.app.ui.controls.StatusNote.plain(text));
        // Unter „Export“ nur Exporte (Entwurf UX 27.11.2026).
        exportTabs = new ArtifactTabs(detail.export(), () -> new ExportPanel(context));
        detail.artifactTabs(exportTabs);
        // Artefakte sind Reiter wie Seiten (ADR 0053 §2); der Chat öffnet sie über die Reiter.
        artifactHost = new ReaderArtifacts(detail.chat().artifactStore(), readerTabs, detail, status,
                () -> artifactsWanted.run());
        detail.chat().artifactHost(artifactHost);
        detail.onArtifactOpened(place -> artifactCrumbs());
        detail.onArtifactGone(readerTabs::closeFront);
        detail.onOpenArtifact(readerTabs::openArtifactInNewTab);
        tools.setOpaque(false);
        refreshTools();
        context.onChange(ignored -> renderCrumbs());
        renderCrumbs();
        // Die Checkbox am Ordner löst ihn mit der neuen Stellung auf; eine Änderung am Ordner gilt sofort, also auch
        // ab der nächsten Frage im Chat (ADR 0034 §3, Beobachter, kein Zeitgeber).
        detail.onFolderSubfolders(on -> {
            folderSubfolders = on;
            refreshFolder();
        });
        context.favorites().onChange(() -> {
            if (javax.swing.SwingUtilities.isEventDispatchThread()) {
                refreshFolder();
            } else {
                javax.swing.SwingUtilities.invokeLater(this::refreshFolder);
            }
        });
    }

    /**
     * Wählt einen Favoriten-Ordner (ADR 0034): löst ihn mit der gemerkten Stellung von „mit Unterseiten“ auf (aus = die
     * direkten Favoriten, an = samt Unterordnern) und wendet die Auswahl an wie eine Auswahl im Baum.
     */
    public void folder(String folderId, String title) {
        selection(ExportPanel.Selection.Collection.of(context.favorites(), folderId, title, folderSubfolders));
    }

    /** Löst den gewählten Ordner neu auf; gleiche Wurzeln und Stellung lassen die Auswahl, wie sie ist. */
    private void refreshFolder() {
        if (folder == null) {
            return;
        }
        ExportPanel.Selection.Collection next = folder.withSubfolders(context.favorites(), folderSubfolders);
        if (!next.equals(folder)) {
            selection(next);
        }
    }

    /** Der Speicher der Artefakte, derselbe wie der des Chats (für die Liste „Artefakte“ links, ADR 0047 §5). */
    public com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore artifactStore() {
        return detail.chat().artifactStore();
    }

    /**
     * Öffnet ein Artefakt des aktiven Projekts als Reiter (Klick in der Liste „Artefakte“ links, ADR 0053 §2): wie ein
     * Klick im Baum im wiederverwendbaren Reiter; steht es schon in einem, kommt dieser nach vorn.
     */
    public void openArtifact(String artifactId) {
        readerTabs.openArtifact(activeProject(), artifactId);
    }

    /** „In neuem Reiter öffnen“ und Mittelklick in der Liste „Artefakte“: in einem angepinnten Reiter. */
    public void openArtifactInNewTab(String artifactId) {
        readerTabs.openArtifactInNewTab(activeProject(), artifactId);
    }

    /** Das aktive Projekt; ohne eines das Standardprojekt. */
    private String activeProject() {
        String id = context.projects().active() == null ? null : context.projects().active().id();
        return id == null || id.isEmpty() ? com.aresstack.spaceharvester.app.project.Project.DEFAULT_ID : id;
    }

    /**
     * Die Wippe links (ADR 0053 §2): Sie schaltet nur noch die Seitenleiste um, nicht die Mitte. Stehen die Artefakte
     * links, verschwindet die Zahl am Chip.
     */
    public void showArtifacts(boolean shown) {
        artifactsFront = shown;
        artifactHost.front(shown);
    }

    /**
     * „Ausgeben“ aus der Liste „Artefakte“ links: exportiert ein Artefakt des aktiven Projekts in den Ausgabeordner;
     * {@code format} {@code null} heißt SVG (Grafik).
     */
    public void exportArtifact(String artifactId, com.aresstack.spaceharvester.app.chat.ChatExport.Format format) {
        String projectId = context.projects().active() == null ? null : context.projects().active().id();
        com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore store = artifactStore();
        com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact artifact = store.readInProject(projectId,
                artifactId);
        if (artifact != null) {
            detail.artifactPage().export(artifact, format, id -> store.readInProject(projectId, id));
        }
    }

    /** Ob links die Artefakte stehen. */
    public boolean artifactsShown() {
        return artifactsFront;
    }

    /** Wer die Leseansicht nach vorn holt, wenn ein Verweis im Chat ein Artefakt öffnet. */
    public void onArtifactsWanted(Runnable listener) {
        artifactsWanted = listener == null ? () -> { } : listener;
    }

    /** Wer links die Artefakte zeigt („Artefakte“ in der Bereichsanzeige über einem Artefakt-Reiter). */
    public void onArtifactsListWanted(Runnable listener) {
        artifactsListWanted = listener == null ? () -> { } : listener;
    }

    /** Wie viele Artefakte die KI geändert hat, seit man zuletzt unter „Artefakte“ war (Chip an der Wippe). */
    public void onUnseenArtifacts(java.util.function.IntConsumer listener) {
        artifactHost.onUnseen(listener);
    }

    /** Die Formate des Artefakts vorn unter „Artefakte“, sonst die Werkzeuge der Seitenansicht. */
    private void refreshTools() {
        JComponent shown = detail.footTools();
        if (tools.getComponentCount() == 1 && tools.getComponent(0) == shown) {
            return;
        }
        if (tools.getComponentCount() == 1 && tools.getComponent(0) instanceof JComponent old) {
            old.removePropertyChangeListener(View.TOOLS_FILL, fillMirror);
        }
        tools.removeAll();
        if (shown != null) {
            tools.add(shown, BorderLayout.CENTER);
            shown.addPropertyChangeListener(View.TOOLS_FILL, fillMirror);
        }
        mirrorFill(shown);
    }

    /** Die Suchleiste fragt nur die Hülle, ob die Werkzeuge die Zeile füllen; sie folgt dem gezeigten Inhalt. */
    private void mirrorFill(JComponent shown) {
        tools.putClientProperty(View.TOOLS_FILL, shown != null && Boolean.TRUE.equals(shown.getClientProperty(
                View.TOOLS_FILL)));
        tools.revalidate();
        tools.repaint();
    }

    /** Der Ort der Artefakte in der Perspektive Space Harvester: die Reiter der Leseansicht (ADR 0056 §1). */
    public ChatPanel.ArtifactHost readerArtifacts() {
        return artifactHost;
    }

    /** Für Tests: die Artefakt-Reiter für den Chat. */
    ReaderArtifacts artifactHost() {
        return artifactHost;
    }

    @Override
    public JComponent component() {
        return root;
    }

    /** Die Bereichsanzeige bei „Wissensquellen“: kein Verweis, keine Quelle. */
    static final String ALL_SOURCES = "Wissensquellen";

    /** Ein Space wurde gewählt (z. B. „Inhalte öffnen“ eines Auftrags): ohne Seite, die wählt man im Explorer. */
    public void openSpace(String sourceId, String spaceKey) {
        allSources = false;
        // Ein Space hat dieselbe Seite wie die Quelle, als Ausschnitt seiner Updates (ADR-0030-Nachtrag, TZ5).
        if (!detail.showsLevel(sourceId, spaceKey)) {
            detail.showSource(sourceId, spaceKey, spaceKey);
        }
        this.sourceId = sourceId;
        this.spaceKey = spaceKey;
        renderCrumbs();
    }

    /** Die Quellenseite unter „Leseansicht“ (Doppelklick auf eine Quelle im Explorer, ADR 0030). */
    /** Die Quelle, deren Updates gerade zu sehen sind, sonst {@code null}. */
    public String shownSource() {
        // Nur die ganze Quelle: „Nach dem Update Änderungen anzeigen“ öffnet die Quelle, nicht einen Space.
        return detail.showsSource() && detail.sourceView().spaceKey() == null ? detail.sourceView().sourceId() : null;
    }

    public void openSource(String sourceId, String title) {
        allSources = false;
        if (!detail.showsLevel(sourceId, null)) {
            detail.showSource(sourceId, title);
        }
        this.sourceId = sourceId;
        this.spaceKey = null;
        renderCrumbs();
        detail.showReading();
    }

    /** Öffnet eine Seite (aus dem Explorer, der Suche, einem Auftrag). */
    public void openPage(String sourceId, String pageId) {
        if (!Objects.equals(sourceId, this.sourceId)) {
            this.spaceKey = null;
        }
        this.sourceId = sourceId;
        renderCrumbs();
        detail.load(sourceId, pageId, false);
    }

    /**
     * Öffnet eine Seite in einem eigenen Reiter (Angelo 30.11.2026); steht sie schon in einem Reiter, kommt dieser nach
     * vorn, ohne sie neu zu laden.
     */
    public void openPageInNewTab(String sourceId, String pageId) {
        readerTabs.openInNewTab(sourceId, pageId);
    }

    /**
     * Öffnet eine verlinkte Seite in einem eigenen Reiter (Angelo 02.12.2026); „Zurück“ darin schließt ihn und zeigt
     * wieder den Ausgangsreiter.
     */
    public void openLinkInNewTab(String sourceId, String pageId) {
        readerTabs.openFromLink(sourceId, pageId);
    }

    /** Öffnet einen Ordner (Knoten ohne eigenen Inhalt) in einem eigenen Reiter der Leseansicht. */
    public void openContainerInNewTab(String sourceId, String spaceKey, String pageId, String title) {
        readerTabs.openPinned(() -> openContainer(sourceId, spaceKey, pageId, title));
    }

    /** Für Tests: die Reiter der Leseansicht. */
    ReaderTabs readerTabs() {
        return readerTabs;
    }

    /**
     * Öffnet einen Knoten ohne eigenen Inhalt (einen Ordner) aus dem Explorer: „Änderungen | Bereich“ für den Teilbaum
     * unter ihm, nie die vorher gezeigte Seite (Angelo 26.11.2026); schon gezeigt, bleibt er.
     */
    public void openContainer(String sourceId, String spaceKey, String pageId, String title) {
        allSources = false;
        String space = spaceKey == null || spaceKey.isBlank() ? null : spaceKey;
        if (!detail.showsLevel(sourceId, ChangeLevel.key(space, pageId))) {
            detail.showContainer(sourceId, space, pageId, title == null || title.isBlank() ? pageId : title);
        }
        this.sourceId = sourceId;
        this.spaceKey = space;
        renderCrumbs();
    }

    /**
     * Öffnet einen Absatz über seine stabile Passage-ID (#452): seine Seite im zuletzt gewählten Reiter, der Absatz markiert.
     * {@code sourceId} ist die Quelle des Aufrufers (z. B. eines Suchtreffers); maßgeblich ist die ID selbst.
     */
    public void openProgram(String sourceId, String pageId, String rawSha256, int line) {
        if (!Objects.equals(sourceId, this.sourceId)) {
            this.spaceKey = null;
        }
        this.sourceId = sourceId;
        renderCrumbs();
        detail.openProgram(sourceId, pageId, rawSha256, line);
    }

    public void openPassage(String sourceId, String passageId) {
        String source = PassageId.looksLike(passageId) ? PassageId.parse(passageId).sourceId() : sourceId;
        if (!Objects.equals(source, this.sourceId)) {
            this.spaceKey = null;
        }
        this.sourceId = source;
        renderCrumbs();
        detail.openPassage(passageId);
    }

    /** Was „Jetzt analysieren“ in den leeren Analysen der Auswahl tut (wie „Analysieren“ im Baum). */
    public void onAnalyzeArea(Runnable action) {
        detail.onAnalyzeArea(action);
    }

    /** Setzt den Inhalt des Unterreiters „Analysen → Aussagen“ (#499), siehe {@link PageDetailPanel#statementsTab}. */
    public void statementsTab(JComponent component) {
        detail.statementsTab(component);
    }

    /** Setzt den Inhalt des Unterreiters „Analysen → Graph“ (#499), siehe {@link PageDetailPanel#knowledgeGraphTab}. */
    public void knowledgeGraphTab(JComponent component) {
        detail.knowledgeGraphTab(component);
    }

    /** Meldet den Pfad jeder angezeigten Seite, etwa damit der Explorer sie zeigt. */
    public void onPosition(java.util.function.Consumer<
            com.aresstack.spaceharvester.application.navigation.PageNavigation.Position> listener) {
        positionListener = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Ein Klick auf Quelle oder Space in der Bereichsanzeige: {@code listener} markiert den Knoten im Baum
     * ({@code spaceKey} {@code null} für die Quelle).
     */
    public void onLocate(java.util.function.BiConsumer<String, String> listener) {
        locate = Objects.requireNonNull(listener, "listener");
    }

    /** Zurück/Vor zeigt eine Seite wieder: {@code listener} wählt sie im Baum (Quelle, Seiten-ID). */
    public void onLocatePage(java.util.function.BiConsumer<String, String> listener) {
        locatePage = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Ob der Baum beim Zurück/Vor und beim Reiterwechsel selbst zur Seite aufklappt (Kettenschalter). Die Klicks in der
     * Bereichsanzeige („Im Baum zeigen“) gelten immer.
     */
    public void followTree(java.util.function.BooleanSupplier follow) {
        followTree = Objects.requireNonNull(follow, "follow");
    }

    /** Nach dem Laden kennt die Seite ihren Space. */
    private void pageShown(String sourceId, String spaceKey) {
        // Wählt der Benutzer links etwas, kommt der Export der Auswahl zurück; offene Export-Reiter bleiben stehen.
        exportTabs.showPage();
        // Öffnet sich eine Seite (etwa über einen Quellen-Link im Chat), während die Artefakte vorn stehen, kommt die
        // Seite nach vorn und links „Wissensquellen“.
        this.sourceId = sourceId;
        this.spaceKey = spaceKey == null || spaceKey.isBlank() ? null : spaceKey;
        renderCrumbs();
    }

    /** Die Wissensquelle der gezeigten Seite; ohne Seite die einzige, wenn es nur eine gibt. */
    private String currentSource() {
        if (sourceId != null) {
            return sourceId;
        }
        List<HarvestSource> sources = sources();
        return sources.size() == 1 ? sources.get(0).id() : null;
    }

    private void renderCrumbs() {
        signIn.refresh();
        if (artifactFront && detail.shownArtifact().isPresent()) {
            crumbs.show(List.of(new LocationBar.Part(ARTIFACTS, "Artefakte links zeigen",
                    () -> artifactsListWanted.run()), new LocationBar.Part(detail.shownArtifact().get().title(),
                    null, null)));
            return;
        }
        artifactFront = false;
        if (allSources) {
            crumbs.show(List.of(new LocationBar.Part(ALL_SOURCES, null, null)));
            return;
        }
        String source = currentSource();
        if (source == null) {
            crumbs.show(List.of(new LocationBar.Part(sources().isEmpty() ? "Keine Wissensquelle"
                    : "Seite im Explorer wählen", null, null)));
            return;
        }
        List<LocationBar.Part> parts = new java.util.ArrayList<>();
        parts.add(new LocationBar.Part(title(source), "Wissensquelle im Baum zeigen",
                () -> locate.accept(source, null)));
        String space = spaceKey;
        if (space != null) {
            parts.add(new LocationBar.Part(space, "Space im Baum zeigen", () -> locate.accept(source, space)));
        }
        // Die Vorfahren der gezeigten Seite, sobald ihr Pfad da ist und zur gezeigten Quelle gehört.
        if (position != null && source.equals(position.sourceId()) && Objects.equals(space, position.spaceKey())) {
            for (HarvestSource.PageNode ancestor : position.ancestors()) {
                String pageId = ancestor.pageId();
                if (!ancestor.kind().hasOwnContent()) {
                    parts.add(new LocationBar.Part(Breadcrumbs.title(ancestor), "Ordner im Baum zeigen", () -> locatePage.accept(source, pageId)));
                } else {
                    parts.add(new LocationBar.Part(Breadcrumbs.title(ancestor), "Seite öffnen und im Baum zeigen",
                            () -> open(source, pageId)));
                }
            }
        }
        crumbs.show(parts);
    }

    /** Ein Artefakt steht vorn: Die Bereichsanzeige nennt „Artefakte“, keine Wissensquelle. */
    private void artifactCrumbs() {
        artifactFront = true;
        allSources = false;
        sourceId = null;
        spaceKey = null;
        position = null;
        renderCrumbs();
    }

    /** Öffnet eine Seite aus der Bereichsanzeige; über den Navigator zeigt der Baum sie aufgeklappt und gewählt. */
    private void open(String source, String pageId) {
        AppContext.Navigator navigator = context.navigator();
        if (navigator != null) {
            navigator.openPage(source, pageId);
        } else {
            openPage(source, pageId);
        }
        if (!followTree.getAsBoolean()) {
            // Ausdrücklich „im Baum zeigen“: gilt auch bei ausgeschaltetem Kettenschalter.
            locatePage.accept(source, pageId);
        }
    }

    private String title(String id) {
        for (HarvestSource source : sources()) {
            if (source.id().equals(id)) {
                return source.title() == null || source.title().isBlank() ? id : source.title();
            }
        }
        return id;
    }

    private List<HarvestSource> sources() {
        AppRuntime runtime = context.runtime();
        return runtime == null ? List.of() : runtime.workspace().sources();
    }

    String chosenSource() {
        return sourceId;
    }

    String chosenSpace() {
        return spaceKey;
    }

    String crumbs() {
        return crumbs.text();
    }

    LocationBar locationBar() {
        return crumbs;
    }

    @Override
    public JComponent statusInfo() {
        return statusInfo;
    }

    /**
     * Die Reiter der Seitenansicht als Symbolknöpfe für die Icon-Leiste des Hauptfensters; sie schalten die Mitte um
     * (Angelo, 13.11.2026).
     */
    public JComponent tabBar() {
        return detail.tabIcons();
    }

    /**
     * Die Reiter der Icon-Leiste von Hand: {@code chosen} nach jedem Klick, der einen Reiter wählt, {@code again} beim
     * zweiten Klick auf den gewählten, dunkel gezeigten Reiter (er wird abgewählt, Angelo 27.11.2026).
     */
    public void onTabClick(Runnable chosen, Runnable again) {
        detail.tabs().alsoOnClick(name -> chosen.run());
        detail.tabs().onAgain(name -> again.run());
    }

    /**
     * Die Werkzeuge der Seitenansicht in der unteren Leiste, je nach Reiter ({@link PageDetailPanel#footTools()}):
     * in der Leseansicht einer Datei „Speichern“ und „Öffnen“
     * neben der Lupe samt „Typ · Größe“ rechts, im Text eines Videos der Transkript-Knopf (Angelo, 19.11.2026).
     */
    @Override
    public JComponent tools() {
        return tools;
    }

    @Override
    public JComponent help() {
        return detail.help();
    }

    /**
     * Der Chat als Seitenleiste für das Hauptfenster (Angelo, 21.11.2026): er steht neben der Arbeitsfläche und bleibt
     * in jedem Bereich stehen; sein Wissen ist weiter die Auswahl links.
     */
    public ChatSidebar chatSidebar() {
        if (chatSidebar == null) {
            chatSidebar = new ChatSidebar(detail.chat());
        }
        return chatSidebar;
    }

    private ChatSidebar chatSidebar;

    /** Die Analysen als Seitenleiste rechts; das Hauptfenster stellt sie zwischen Chat und Aufträge. */
    public AnalysesSidebar analysesSidebar() {
        if (analysesSidebar == null) {
            analysesSidebar = new AnalysesSidebar(detail);
        }
        return analysesSidebar;
    }

    private AnalysesSidebar analysesSidebar;

    /** Ob die Reiter ihre Auswahl zeigen: nur, solange die Mitte die Seitenansicht zeigt ({@link PillTabs#showSelection}). */
    public void tabsActive(boolean active) {
        detail.tabs().showSelection(active);
    }

    /**
     * Die Auswahl links im Explorer (Quelle, Space oder Seite samt Unterseiten) bestimmt die Reiter „Export“ und
     * „Chat“ (Angelo, 13.11.2026); {@code null} ohne Auswahl.
     */
    public void selection(ExportPanel.Selection selection) {
        exportTabs.showPage();
        detail.export().selection(selection);
        detail.localArtifacts(selection);
        detail.chat().onResolved(resolved -> detail.graph().within(resolved == null ? null : resolved.pages()));
        detail.chat().selection(selection);
        // Die Analysen der Auswahl stehen in der Seitenleiste auch neben der Suche: Sie folgen der Auswahl wie Chat
        // und Export. Welche Ebene sie zeigen (Seite oder Auswahl), bleibt bei der offenen Seite in der Mitte.
        detail.standing().selection(selection);
        detail.overviewSelection(selection);
        if (searchFront) {
            return;
        }
        folder = selection instanceof ExportPanel.Selection.Collection collection ? collection : null;
        // Eine Seite zeigt unter „Analysen“ ihre eigenen Analysen, jede weitere Ebene den Stand der Auswahl.
        detail.wide(selection == null || selection.global() || !selection.page());
        // Die globale Auswahl (alle Wissensquellen) lässt Brotkrumen und Einmalcode-Abfrage, wie sie sind; die Mitte
        // zeigt leer statt einer alten Seite und unter Eigenschaften die Gesamtsicht (Angelo 17.11.2026).
        if (selection != null && selection.global()) {
            allSources = true;
            if (context.runtime() != null) {
                List<String> ids = context.runtime().workspace().sources().stream().map(HarvestSource::id).toList();
                // Hat sich die Quellenliste geändert, baut sich die Gesamtsicht neu auf.
                if (!detail.showsAllSources(ids)) {
                    detail.showAllSources(ids, selection.title());
                }
            }
            renderCrumbs();
        } else if (selection != null) {
            allSources = false;
            // Quelle und Space der Auswahl: oben die Brotkrumen und die Einmalcode-Abfrage, auch ohne geöffnete Seite
            // (etwa ein Download aus „Export“ eines nur gewählten Spaces fragt den Code hier ab, nicht erst in Aufträge).
            // Eine andere Quelle, oder eine Quelle bzw. ein Space statt einer Seite: Die Seitenreiter (Leseansicht bis
            // Erweitert) haben dafür keinen Inhalt und zeigen leer statt der vorher geöffneten Seite; Export und Chat
            // folgen der Auswahl (Angelo, 16.11.2026).
            String space = selection.spaceKey() == null || selection.spaceKey().isBlank() ? null : selection.spaceKey();
            if (selection instanceof ExportPanel.Selection.Collection collection) {
                // Ein Favoriten-Ordner: der Überblick über seine Favoriten (ADR 0034 §7, Paket 5c); eine Änderung am
                // Ordner zeigt nur „veraltet“, nie einen KI-Lauf von selbst.
                if (!detail.showsFolder(collection)) {
                    detail.showFolder(collection);
                }
            } else if (!selection.page()) {
                // Die Wurzel einer Quelle oder ein Space: die Quellenseite mit den Updates dieser Ebene (ADR 0030,
                // Nachtrag TZ5); schon gezeigt, bleibt sie.
                if (!detail.showsLevel(selection.sourceId(), space)) {
                    detail.showSource(selection.sourceId(), space, selection.title());
                }
            } else if (!Objects.equals(selection.sourceId(), sourceId)
                    && !detail.showsPage(selection.sourceId(), selection.pageId())) {
                // Die Seite selbst öffnet der Navigator gleich; wird sie schon gezeigt (Zurück/Vor), bleibt sie.
                detail.clear();
            }
            sourceId = selection.sourceId();
            spaceKey = selection.spaceKey() == null || selection.spaceKey().isBlank() ? null : selection.spaceKey();
            renderCrumbs();
        }
    }

    /** Zeigt den Reiter „Export“ für die Auswahl links, etwa aus „Inhalte öffnen“ eines Auftrags. */
    public void showExport() {
        detail.showExport();
    }

    /** Keep the existing history button immediately before the breadcrumb, within its original width budget. */
    private JPanel locationHeader() {
        JComponent navigation = detail.navigation();
        JPanel header = new JPanel(new BorderLayout(6, 0)) {
            @Override
            public java.awt.Dimension getPreferredSize() {
                int available = getParent() == null ? 0 : getParent().getWidth();
                java.awt.Dimension button = navigation.getPreferredSize();
                int reserved = button.width + 6;
                java.awt.Dimension path = crumbs.preferredSizeForWidth(available, reserved);
                return new java.awt.Dimension(reserved + path.width, Math.max(button.height, path.height));
            }
        };
        header.setOpaque(false);
        header.add(navigation, BorderLayout.WEST);
        header.add(crumbs, BorderLayout.CENTER);
        return header;
    }

    /** Expose the one document-history control for placement in the active view header. */
    public JComponent documentNavigation() {
        return detail.navigation();
    }

    public void restoreDocumentNavigation() {
        JComponent navigation = documentNavigation();
        if (navigation.getParent() != historyHeader) {
            historyHeader.add(navigation, BorderLayout.WEST);
            historyHeader.revalidate();
            historyHeader.repaint();
        }
    }

    /**
     * Die Suchen als Reiter dieser Leseansicht (ADR 0053 §4): Steht ein Suchreiter vorn, zeigt die Mitte die
     * Trefferliste {@code surface} und oben den Kopf der Suche {@code header} statt des Kopfs der Seite; die Seite des
     * Reiters darunter bleibt geladen.
     *
     * @param park  der Stand der gezeigten Suche, {@code null} ohne
     * @param show  zeigt einen geparkten Stand; {@code null} leert die Suche
     * @param front ob jetzt ein Suchreiter vorn steht
     */
    public <S> SearchTabHost<S> searchTabs(JComponent header, JComponent surface, java.util.function.Supplier<S> park,
                                           java.util.function.Consumer<S> show,
                                           java.util.function.Consumer<Boolean> front) {
        searchHeader = java.util.Objects.requireNonNull(header, "header");
        middleDeck.add(surface, SEARCH_MIDDLE);
        return readerTabs.searches(park, show, inFront -> {
            searchSurface(inFront);
            front.accept(inFront);
        });
    }

    private void searchSurface(boolean shown) {
        north.remove(shown ? top : searchHeader);
        north.add(shown ? searchHeader : top, BorderLayout.NORTH);
        middle.show(middleDeck, shown ? SEARCH_MIDDLE : PAGE_MIDDLE);
        north.revalidate();
        north.repaint();
        middleDeck.revalidate();
        middleDeck.repaint();
    }

    /** Ob ein Suchreiter vorn steht. */
    public boolean searchTabInFront() {
        return readerTabs.searchInFront();
    }

    /**
     * Holt den zuletzt gezeigten Suchreiter nach vorn.
     *
     * @return ob jetzt ein Suchreiter vorn steht; ohne Suchreiter nicht (einen leeren gibt es nicht)
     */
    public boolean showSearchTab() {
        return readerTabs.showSearch();
    }

    /** Verlässt den vorderen Suchreiter: Die Seite darunter kommt nach vorn, der Suchreiter bleibt stehen. */
    public void leaveSearch() {
        readerTabs.leaveSearch();
    }

    /** Keep search filters separate from the displayed document and its navigation history. */
    public void searchFront(boolean active) {
        searchFront = active;
        detail.searchFront(active);
    }

    public void useWorkspaceHistory(com.aresstack.spaceharvester.app.ui.controls.BackButton.Navigator navigator,
                                    java.util.function.Consumer<PageDetailPanel.Place> listener) {
        detail.useWorkspaceHistory(navigator, listener);
    }

    public void refreshHistoryNavigation() {
        detail.refreshHistoryNavigation();
    }

    public java.util.Optional<PageDetailPanel.Place> currentHistoryPlace() {
        return detail.currentHistoryPlace();
    }

    /**
     * Wer erfährt, dass ein Reiter aus einem Link sein Elternteil vergessen hat (erstes Umschalten): Der Schritt vom
     * Elternteil zu ihm soll aus dem Verlauf verschwinden.
     */
    public void onForgetHistoryStep(java.util.function.BiConsumer<PageDetailPanel.Place, PageDetailPanel.Place> listener) {
        readerTabs.onForgetStep(listener);
    }

    public void restoreHistoryPlace(PageDetailPanel.Place place) {
        detail.restoreHistoryPlace(place);
    }

    public void beforeHistoryNavigation(Runnable listener) {
        detail.beforeHistoryNavigation(listener);
    }

    PageDetailPanel detail() {
        return detail;
    }
}
