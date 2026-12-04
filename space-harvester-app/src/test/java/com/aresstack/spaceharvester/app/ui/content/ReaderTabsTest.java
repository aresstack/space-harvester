package com.aresstack.spaceharvester.app.ui.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.ui.AppContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Die Reiter der Leseansicht (Angelo 30.11.2026): mehrere Seiten offen, genau eine vorn; der Wechsel zeigt die Seite
 * eines Reiters ohne neues Laden und steuert Kopf, Bereichsanzeige, Baum und Chat mit wie das Öffnen einer Seite.
 */
class ReaderTabsTest {

    @TempDir
    Path home;

    private AppContext context;
    private ContentView view;

    @BeforeEach
    void start() throws Exception {
        StringBuilder sources = new StringBuilder();
        for (String id : List.of("handbuch", "notizen")) {
            Path files = Files.createDirectories(home.resolve(id));
            for (int i = 0; i < 3; i++) {
                Files.writeString(files.resolve("%s-%d.md".formatted(id, i)),
                        "# %s %d\n\nText der Seite %d.\n".formatted(id, i, i));
            }
            sources.append("""
                        - id: %s
                          type: files
                          title: %s
                          options:
                            directory: %s
                    """.formatted(id, id, files));
        }
        // Eine Quelle, die niemand annimmt: Spaces und Seitenliste scheitern am Netz.
        sources.append("""
                    - id: wiki
                      type: confluence
                      base-url: http://127.0.0.1:9
                      options:
                        connectTimeoutMillis: 500
                """);
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                %s""".formatted(home.resolve("data"), sources));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        view = onEdt(() -> new ContentView(context));
    }

    @AfterEach
    void close() throws Exception {
        if (context != null) {
            context.shutdown();
        }
    }

    @Test
    void aSecondTabKeepsTheFirstPageLoadedAndSwitchingShowsItWithoutLoadingAgain() throws Exception {
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        List<String[]> located = new ArrayList<>();
        onEdt(() -> {
            view.onLocatePage((source, page) -> located.add(new String[] {source, page}));
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        assertThat(onEdt(tabs::count)).isEqualTo(1);
        assertThat(onEdt(() -> tabs.labels().get(0))).isEqualTo(onEdt(() -> detail.titleLabel().getText()));
        Object firstPage = onEdt(detail::shownPage);
        javax.swing.text.Document firstText = onEdt(() -> detail.reader().getDocument());

        // Ein zweiter Reiter: Die nächste Seite öffnet darin, der erste behält seine.
        onEdt(() -> {
            view.openPageInNewTab("notizen", pages("notizen").get(0));
            return null;
        });
        await(() -> shown(detail, pages("notizen").get(0)));
        assertThat(onEdt(tabs::count)).isEqualTo(2);
        assertThat(onEdt(tabs::frontIndex)).isEqualTo(1);
        assertThat(onEdt(() -> view.chosenSource())).isEqualTo("notizen");
        assertThat(onEdt(() -> detail.chat().readingPage().sourceId())).isEqualTo("notizen");

        // Zurück auf den ersten Reiter: sofort dieselbe geladene Seite, ohne Sanduhr, und alles folgt ihr.
        located.clear();
        onEdt(() -> {
            tabs.select(0);
            return null;
        });
        assertThat(onEdt(detail::shownPage)).as("dieselbe geladene Seite, nicht neu geholt").isSameAs(firstPage);
        assertThat(onEdt(() -> detail.reader().getDocument())).as("derselbe Lesetext").isSameAs(firstText);
        assertThat(onEdt(tabs::frontIndex)).isEqualTo(0);
        assertThat(onEdt(() -> view.chosenSource())).isEqualTo("handbuch");
        assertThat(onEdt(() -> view.crumbs())).contains("handbuch");
        assertThat(onEdt(() -> detail.chat().readingPage().pageId()))
                .as("der Chat bezieht sich auf den vorderen Reiter").isEqualTo(pages.get(0));
        assertThat(located).as("der Baum zeigt die Seite des vorderen Reiters")
                .anySatisfy(entry -> assertThat(entry).containsExactly("handbuch", pages.get(0)));
    }

    /** Das aktive Projekt, wie die Liste „Artefakte“ links es öffnet. */
    private String project() {
        String id = context.projects().active() == null ? null : context.projects().active().id();
        return id == null || id.isEmpty() ? com.aresstack.spaceharvester.app.project.Project.DEFAULT_ID : id;
    }

    /** Erfunden: ein Dokument im Projekt, wie der Chat es anlegt. */
    private com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact document(String title, String markdown) {
        var store = context.chatArtifacts();
        return store.createDocument(null, store.projectChat(project()), title, markdown,
                com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact.Origin.AI);
    }

    @Test
    void anArtifactOpensAsATabBesideThePagesWithTheSameViewsOnTop() throws Exception {
        // ADR 0053 §2: Ein Klick in der Liste „Artefakte“ öffnet wie ein Klick im Baum im wiederverwendbaren Reiter.
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        String flyer = document("Flyer Sommerfest", "# Flyer Sommerfest\n\n## Programm\n\nGrillen ab 18 Uhr.").id();
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        onEdt(() -> {
            view.openArtifactInNewTab(flyer);
            return null;
        });
        assertThat(onEdt(tabs::count)).isEqualTo(2);
        assertThat(onEdt(tabs::frontIndex)).isEqualTo(1);
        assertThat(onEdt(() -> tabs.labels().get(1))).isEqualTo("Flyer Sommerfest");
        assertThat(onEdt(() -> detail.titleLabel().getText())).isEqualTo("Flyer Sommerfest");
        assertThat(onEdt(() -> detail.showsArtifact(project(), flyer))).isTrue();
        assertThat(onEdt(() -> detail.tabs().selected())).as("Leseansicht beim Öffnen").isEqualTo("Leseansicht");
        assertThat(onEdt(() -> detail.artifactPage().view().sectionOrder())).containsExactly("a1", "a2");
        assertThat(onEdt(() -> detail.tabs().button("Podcast-Ansicht").isVisible()))
                .as("ein Dokument hat eine Podcast-Ansicht (ADR 0053 §3)").isTrue();
        // Podcast-Ansicht: das Dokument in seinen erzählten Teilen.
        onEdt(() -> {
            detail.tabs().select("Podcast-Ansicht");
            return null;
        });
        await(() -> detail.artifactPodcast().shown() != null);
        assertThat(onEdt(() -> detail.artifactPodcast().shown().id())).isEqualTo(project() + "/" + flyer);
        assertThat(onEdt(() -> detail.artifactPodcast().isShowing() || detail.artifactPodcast().getParent() != null))
                .isTrue();
        onEdt(() -> {
            detail.tabs().select("Leseansicht");
            return null;
        });
        assertThat(onEdt(() -> view.crumbs())).isEqualTo(ContentView.ARTIFACTS + LocationBar.SEPARATOR + "Flyer Sommerfest");
        assertThat(onEdt(() -> javax.swing.SwingUtilities.isDescendingFrom(detail.artifactPage().footBar(),
                detail.footTools()))).as("unten Rückgängig, Löschen und die Formate").isTrue();

        // Zurück zur Seite und wieder zum Artefakt: Sein Reiter kommt nach vorn, nichts öffnet doppelt.
        onEdt(() -> {
            tabs.select(0);
            return null;
        });
        assertThat(onEdt(() -> view.crumbs())).contains("handbuch");
        assertThat(onEdt(() -> detail.tabs().button("Podcast-Ansicht").isVisible())).as("bei der Seite wieder da")
                .isTrue();
        String pageTitle = onEdt(() -> detail.titleLabel().getText());
        context.chatArtifacts().renameInProject(project(), flyer, "Flyer Sommerfest 2026");
        onEdt(() -> null);
        assertThat(onEdt(() -> detail.titleLabel().getText())).as("das Artefakt im Hintergrund benennt die Seite nicht um")
                .isEqualTo(pageTitle);
        // „Zurück“ im Verlauf zum Artefakt holt seinen Reiter nach vorn, statt einen zweiten zu öffnen.
        onEdt(() -> {
            detail.restoreHistoryPlace(PageDetailPanel.Place.artifact(project(), flyer, "Flyer Sommerfest"));
            return null;
        });
        assertThat(onEdt(tabs::count)).isEqualTo(2);
        assertThat(onEdt(tabs::frontIndex)).isEqualTo(1);
        onEdt(() -> {
            tabs.select(0);
            return null;
        });
        onEdt(() -> {
            view.openArtifact(flyer.toLowerCase(java.util.Locale.ROOT));
            return null;
        });
        assertThat(onEdt(tabs::count)).isEqualTo(2);
        assertThat(onEdt(tabs::frontIndex)).isEqualTo(1);
        assertThat(onEdt(() -> detail.showsArtifact(project(), flyer))).isTrue();

        // Info nennt Art und Titel, die interne Kennung nicht.
        onEdt(() -> {
            detail.tabs().select("Info");
            return null;
        });
        assertThat(onEdt(() -> detail.artifactPage().infoRows(detail.artifactPage().artifact()).stream()
                .map(row -> row[0] + "=" + row[1]).toList()))
                .contains("Art=Dokument", "Titel=Flyer Sommerfest 2026")
                .noneMatch(row -> row.startsWith("Kennung"));

        // Ein Chatwechsel lässt die Reiter stehen (ADR 0053 §2: Reiter gehören dem Fenster).
        onEdt(() -> {
            view.artifactHost().chat(null, "anderer-chat");
            return null;
        });
        assertThat(onEdt(tabs::count)).isEqualTo(2);

        // Gelöscht: Der Reiter geht zu.
        onEdt(() -> {
            detail.artifactPage().confirm = (title, question) -> true;
            detail.artifactPage().deleteShown();
            return null;
        });
        await(() -> tabs.count() == 1);
        assertThat(onEdt(() -> detail.showsArtifact(project(), flyer))).isFalse();
    }

    @Test
    void aGraphicHasNoPodcastView() throws Exception {
        // ADR 0053 §3: Eine Grafik hat keinen Sprechtext, ihre Podcast-Ansicht ist nicht wählbar.
        PageDetailPanel detail = view.detail();
        var store = context.chatArtifacts();
        String plan = store.createGraphic(null, store.projectChat(project()), "Lageplan",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"/>",
                com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact.Origin.AI).id();
        onEdt(() -> {
            view.openArtifact(plan);
            return null;
        });
        assertThat(onEdt(() -> detail.showsArtifact(project(), plan))).isTrue();
        assertThat(onEdt(() -> detail.tabs().button("Podcast-Ansicht").isVisible())).isFalse();
    }

    @Test
    void theChatOpensArtifactsAsTabsButNeverOpensOneByItself() throws Exception {
        // ADR 0053 §2 und ADR 0047 §6 Punkt 8: Was die KI anlegt, öffnet sich nicht von selbst; Chip und Statuszeile.
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        var store = context.chatArtifacts();
        String chat = store.projectChat(project());
        ReaderArtifacts host = view.artifactHost();
        List<Integer> counts = new ArrayList<>();
        onEdt(() -> {
            host.onUnseen(counts::add);
            host.chat(null, chat);
            return null;
        });
        String id = document("Gartenfibel", "# Gartenfibel\n\nHumus.").id();
        onEdt(() -> {
            host.changed(id);
            return null;
        });
        assertThat(onEdt(tabs::count)).as("kein Reiter von selbst").isEqualTo(1);
        assertThat(onEdt(() -> detail.showsArtifact(project(), id))).isFalse();
        assertThat(onEdt(host::focus)).isNull();
        assertThat(counts).containsExactly(1);
        onEdt(() -> {
            host.front(true);
            return null;
        });
        assertThat(counts).containsExactly(1, 0);

        // Ein Klick auf den Verweis im Chat öffnet den Reiter vorn; dann ist er das Artefakt der KI.
        onEdt(() -> {
            host.open(id);
            return null;
        });
        assertThat(onEdt(() -> detail.showsArtifact(project(), id))).isTrue();
        assertThat(onEdt(host::focus)).isEqualTo(id);
        // Ändert die KI es jetzt, zeigt der offene Reiter die Änderung, ohne zu zählen.
        store.edit(null, chat, id, com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore.ANY,
                com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact.Origin.AI, "",
                document -> document.replaceText("a1", "Lockerer Humus."));
        onEdt(() -> {
            host.front(false);
            host.changed(id);
            return null;
        });
        await(() -> detail.artifactPage().view().artifact().revision() == 2);
        assertThat(counts).containsExactly(1, 0);
    }

    @Test
    void openingAPageThatStandsInAnotherTabBringsThatTabToTheFront() throws Exception {
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        Object firstPage = onEdt(detail::shownPage);
        onEdt(() -> {
            tabs.newTab();
            return null;
        });
        assertThat(onEdt(detail::isEmpty)).as("ein neuer Reiter ist leer").isTrue();
        assertThat(onEdt(() -> tabs.labels().get(1))).isEqualTo(ReaderTabs.EMPTY);
        onEdt(() -> {
            view.openPage("handbuch", pages.get(1));
            return null;
        });
        await(() -> shown(detail, pages.get(1)));
        assertThat(onEdt(tabs::count)).as("geöffnet wird im vorderen Reiter").isEqualTo(2);

        // Wie ein Klick im Baum, in der Suche oder im Chat auf die Seite des ersten Reiters.
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        assertThat(onEdt(tabs::frontIndex)).isEqualTo(0);
        assertThat(onEdt(detail::shownPage)).isSameAs(firstPage);
        assertThat(onEdt(tabs::count)).isEqualTo(2);
    }

    @Test
    void closingTheFrontTabShowsTheNeighbourAndTheLastTabStaysEmpty() throws Exception {
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        onEdt(() -> {
            view.openPageInNewTab("handbuch", pages.get(1));
            // Noch während sie lädt, ein dritter Reiter: Er lädt seine Seite beim Zurückholen wie bisher.
            view.openPageInNewTab("handbuch", pages.get(2));
            return null;
        });
        await(() -> shown(detail, pages.get(2)));
        assertThat(onEdt(tabs::count)).isEqualTo(3);
        onEdt(() -> {
            tabs.select(1);
            return null;
        });
        await(() -> shown(detail, pages.get(1)));
        onEdt(() -> {
            tabs.close(2);
            return null;
        });
        assertThat(onEdt(tabs::frontIndex)).as("einen Hintergrundreiter schließen lässt den vorderen").isEqualTo(1);
        onEdt(() -> {
            tabs.pill(1).cross().doClick();
            return null;
        });
        assertThat(onEdt(tabs::count)).isEqualTo(1);
        assertThat(onEdt(() -> shown(detail, pages.get(0)))).as("der Nachbar kommt nach vorn").isTrue();

        onEdt(() -> {
            tabs.close(0);
            return null;
        });
        assertThat(onEdt(tabs::count)).as("ein Reiter bleibt immer").isEqualTo(1);
        assertThat(onEdt(detail::isEmpty)).isTrue();
        assertThat(onEdt(() -> tabs.labels().get(0))).isEqualTo(ReaderTabs.EMPTY);
        assertThat(onEdt(() -> view.chosenSource())).isNull();
    }

    @Test
    void aNewTabFromTheTreeKeepsThePageThatTheRightClickSelectionCleared() throws Exception {
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        Object firstPage = onEdt(detail::shownPage);
        String other = pages("notizen").get(0);
        onEdt(() -> {
            // Der Rechtsklick wählt die Seite der anderen Quelle zuerst aus; das leert die Mitte.
            view.selection(ExportPanel.Selection.of("notizen", context.runtime().workspace().spaces("notizen").get(0)
                    .key(), other, other));
            view.openPageInNewTab("notizen", other);
            return null;
        });
        await(() -> shown(detail, other));
        assertThat(onEdt(tabs::count)).isEqualTo(2);
        onEdt(() -> {
            tabs.select(0);
            return null;
        });
        assertThat(onEdt(detail::shownPage)).as("die vorige Seite blieb geladen in ihrem Reiter").isSameAs(firstPage);
    }

    /**
     * Angelo 02.12.2026: Ein Reiter aus „In neuem Reiter öffnen“ ist angepinnt; der nächste gewöhnliche Klick öffnet im
     * wiederverwendbaren Reiter, nicht im zuletzt neu geöffneten.
     */
    @Test
    void anOrdinaryClickOpensInTheReusableTabNotInTheTabOpenedAsNew() throws Exception {
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        String other = pages("notizen").get(0);
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        onEdt(() -> {
            view.openPageInNewTab("notizen", other);
            return null;
        });
        await(() -> shown(detail, other));
        assertThat(onEdt(() -> tabs.pill(1).isPinned())).as("der neue Reiter ist angepinnt").isTrue();
        assertThat(onEdt(() -> tabs.pill(0).isPinned())).isFalse();
        Object pinnedPage = onEdt(detail::shownPage);

        onEdt(() -> {
            view.openPage("handbuch", pages.get(1));
            return null;
        });
        await(() -> shown(detail, pages.get(1)));
        assertThat(onEdt(tabs::count)).as("kein weiterer Reiter").isEqualTo(2);
        assertThat(onEdt(tabs::frontIndex)).as("geöffnet im wiederverwendbaren Reiter").isZero();
        assertThat(onEdt(() -> tabs.labels().get(1))).isNotEqualTo(ReaderTabs.EMPTY);
        onEdt(() -> {
            tabs.select(1);
            return null;
        });
        assertThat(onEdt(detail::shownPage)).as("der angepinnte Reiter wurde nicht überschrieben").isSameAs(pinnedPage);
    }

    @Test
    void pinningTheReusableTabMakesTheNextClickOpenANewOneThatIsReusable() throws Exception {
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        Object firstPage = onEdt(detail::shownPage);
        onEdt(() -> {
            tabs.pill(0).pin().doClick();
            return null;
        });
        assertThat(onEdt(() -> tabs.pill(0).isPinned())).isTrue();
        assertThat(onEdt(() -> tabs.pill(0).pin().getToolTipText())).isEqualTo(ReaderTabs.UNPIN);
        assertThat(onEdt(tabs::reusableIndex)).as("kein wiederverwendbarer Reiter mehr").isNegative();

        onEdt(() -> {
            view.openPage("handbuch", pages.get(1));
            return null;
        });
        await(() -> shown(detail, pages.get(1)));
        assertThat(onEdt(tabs::count)).as("ein neuer Reiter").isEqualTo(2);
        assertThat(onEdt(tabs::frontIndex)).isEqualTo(1);
        assertThat(onEdt(tabs::reusableIndex)).as("der neue ist der wiederverwendbare").isEqualTo(1);

        onEdt(() -> {
            view.openPage("handbuch", pages.get(2));
            return null;
        });
        await(() -> shown(detail, pages.get(2)));
        assertThat(onEdt(tabs::count)).as("ohne Pin wird wie bisher wiederverwendet").isEqualTo(2);
        onEdt(() -> {
            tabs.select(0);
            return null;
        });
        assertThat(onEdt(detail::shownPage)).isSameAs(firstPage);
    }

    @Test
    void unpinningMakesTheTabReusableAndAnEmptyReusableTabGoesAway() throws Exception {
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        onEdt(() -> {
            tabs.newTab();
            return null;
        });
        assertThat(onEdt(tabs::reusableIndex)).as("„+“ gibt den wiederverwendbaren Reiter").isEqualTo(1);
        assertThat(onEdt(() -> tabs.pill(0).isPinned())).isTrue();
        onEdt(() -> {
            tabs.pill(0).pin().doClick();
            return null;
        });
        assertThat(onEdt(tabs::count)).as("der leere wiederverwendbare Reiter verschwindet").isEqualTo(1);
        assertThat(onEdt(tabs::reusableIndex)).isZero();
        assertThat(onEdt(() -> tabs.pill(0).isPinned())).isFalse();
        assertThat(onEdt(() -> tabs.pill(0).pin().getToolTipText())).isEqualTo(ReaderTabs.PIN);
    }

    /** Angelo 02.12.2026: Ein Link öffnet einen eigenen Reiter; „Zurück“ darin schließt ihn und zeigt den Ausgangsreiter. */
    @Test
    void aLinkOpensANewTabAndGoingBackClosesIt() throws Exception {
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        Object firstPage = onEdt(detail::shownPage);
        PageDetailPanel.Place origin = onEdt(() -> detail.currentHistoryPlace().orElseThrow());

        onEdt(() -> {
            view.openLinkInNewTab("handbuch", pages.get(1));
            return null;
        });
        await(() -> shown(detail, pages.get(1)));
        assertThat(onEdt(tabs::count)).as("der Ausgangsreiter bleibt stehen").isEqualTo(2);
        assertThat(onEdt(tabs::frontIndex)).isEqualTo(1);
        assertThat(onEdt(() -> tabs.pill(1).isPinned())).isTrue();
        assertThat(onEdt(() -> ((com.aresstack.spaceharvester.app.ui.controls.BackButton) detail.backButton())
                .closesTab())).as("Zurück rot hinterlegt, solange er den Reiter schließt").isTrue();

        onEdt(() -> {
            view.restoreHistoryPlace(origin);
            return null;
        });
        assertThat(onEdt(tabs::count)).as("„Zurück“ schließt den Reiter des Links").isEqualTo(1);
        assertThat(onEdt(() -> ((com.aresstack.spaceharvester.app.ui.controls.BackButton) detail.backButton())
                .closesTab())).isFalse();
        assertThat(onEdt(detail::shownPage)).isSameAs(firstPage);
    }

    /** Nur gleich nach dem Öffnen (Angelo 02.12.2026): Nach einem Umschalten schließt „Zurück“ den Reiter nicht mehr. */
    @Test
    void afterSwitchingTabsGoingBackNoLongerClosesTheLinkTab() throws Exception {
        PageDetailPanel detail = view.detail();
        ReaderTabs tabs = view.readerTabs();
        List<String> pages = pages("handbuch");
        onEdt(() -> {
            view.openPage("handbuch", pages.get(0));
            return null;
        });
        await(() -> shown(detail, pages.get(0)));
        PageDetailPanel.Place origin = onEdt(() -> detail.currentHistoryPlace().orElseThrow());
        onEdt(() -> {
            view.openLinkInNewTab("handbuch", pages.get(1));
            return null;
        });
        await(() -> shown(detail, pages.get(1)));
        onEdt(() -> {
            tabs.select(0);
            tabs.select(1);
            return null;
        });
        await(() -> shown(detail, pages.get(1)));
        assertThat(onEdt(() -> ((com.aresstack.spaceharvester.app.ui.controls.BackButton) detail.backButton())
                .closesTab())).as("nach dem Umschalten nicht wieder rot").isFalse();
        onEdt(() -> {
            view.restoreHistoryPlace(origin);
            return null;
        });
        assertThat(onEdt(tabs::count)).as("gewöhnliches Zurück, der Reiter bleibt").isEqualTo(2);
        assertThat(onEdt(tabs::frontIndex)).isZero();
    }

    @Test
    void manyTabsRollInsteadOfBeingCutOffAndThePlusStaysReachable() throws Exception {
        ReaderTabs tabs = view.readerTabs();
        onEdt(() -> {
            for (int i = 0; i < 12; i++) {
                tabs.newTab();
            }
            javax.swing.JComponent bar = tabs.component();
            bar.setSize(400, bar.getPreferredSize().height);
            lay(bar);
            lay(bar);
            java.awt.Rectangle plus = javax.swing.SwingUtilities.convertRectangle(tabs.newTabButton().getParent(),
                    tabs.newTabButton().getBounds(), bar);
            assertThat(plus.x + plus.width).as("„+“ ganz zu sehen").isLessThanOrEqualTo(bar.getWidth());
            assertThat(plus.width).isPositive();
            java.awt.Component row = tabs.pill(0).getParent();
            assertThat(row.getHeight()).as("eine Zeile, kein Umbruch").isEqualTo(tabs.pill(0).getHeight());
            return null;
        });
    }

    private static void lay(java.awt.Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                lay(child);
            }
        }
    }

    private List<String> pages(String sourceId) {
        String space = context.runtime().workspace().spaces(sourceId).get(0).key();
        return context.runtime().workspace().liveMetadata(sourceId, space, null, 10).entries().stream()
                .map(entry -> entry.page().pageId()).toList();
    }

    private static boolean shown(PageDetailPanel detail, String pageId) {
        return detail.shownPage() != null && pageId.equals(detail.shownPage().header().metadata().pageId());
    }

    private static void await(BooleanSupplier condition) throws Exception {
        for (int i = 0; i < 600; i++) {
            if (onEdt(condition::getAsBoolean)) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Bedingung nicht erreicht");
    }

    private static <T> T onEdt(Callable<T> work) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(work.call());
            } catch (Exception e) {
                failure.set(e);
            }
        });
        if (failure.get() != null) {
            throw failure.get();
        }
        return result.get();
    }
}
