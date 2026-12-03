package com.aresstack.spaceharvester.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.application.jobs.JobStatus;
import com.aresstack.enterpriseai.ui.comic.control.ComicWindowCloseButton;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.font.TextAttribute;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Oberfläche ohne Bildschirm: Das Hauptfenster baut alle Bereiche auf einer echten Laufzeit (lokale Dateien), zeigt
 * jeden Bereich, rendert ihn und navigiert vom Abgleich zur Seite.
 */
class MainWindowTest {

    @TempDir
    Path home;

    private AppContext context;
    /** Work this test starts; what an earlier test class left running in the same JVM is not this test's. */
    private long started;

    @org.junit.jupiter.api.BeforeEach
    void mark() {
        started = Background.mark();
    }

    @AfterEach
    void shutdown() throws Exception {
        if (context != null) {
            try {
                SwingUtilities.invokeAndWait(() -> { });
                Background.awaitIdle(started, java.time.Duration.ofSeconds(30));
            } finally {
                context.shutdown();
            }
        }
    }

    /** Eine Meldung mit ✕ (etwa das Ergebnis eines Exports) bleibt in der Statuszeile stehen, bis sie weggeklickt wird. */
    @Test
    void aClosableStatusMessageStaysUntilItsCrossIsClicked() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("betrieb.md"), "# Betrieb\n\nText.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: handbuch
                      type: files
                      title: Betriebshandbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        MainWindow[] window = new MainWindow[1];
        SwingUtilities.invokeAndWait(() -> {
            window[0] = new MainWindow(context);
            window[0].content(() -> { }, () -> { }).setSize(1280, 820);
            // Ein langer Stand eines anderen Bereichs macht den linken Teil nicht breit: Sonst stünde der Auftragstext
            // mittig und Zurück und Vor rechts, neben einer leeren Fläche (Angelo 22.11.2026).
            window[0].show(AppContext.Section.CONTENT);
            int own = window[0].viewStatus().getPreferredSize().width;
            javax.swing.JLabel far = new javax.swing.JLabel("Sehr langer Stand eines anderen Bereichs ".repeat(8));
            ((JPanel) window[0].viewStatus()).add(far, "fremd");
            assertThat(far.getPreferredSize().width).isGreaterThan(900);
            assertThat(window[0].viewStatus().getPreferredSize().width).isEqualTo(own);
            ((JPanel) window[0].viewStatus()).remove(far);
            context.events().publish(new com.aresstack.spaceharvester.app.event.StatusMessageEvent(
                    "PDF wird eingeplant …", Integer.MAX_VALUE,
                    com.aresstack.spaceharvester.app.event.Severity.INFO, false));
            assertThat(window[0].statusText().getText()).isEqualTo("PDF wird eingeplant …");
            assertThat(window[0].statusClose().isVisible()).as("Laufmeldung ohne ✕").isFalse();
            context.events().publish(new com.aresstack.spaceharvester.app.event.StatusMessageEvent(
                    "handbuch.pdf gespeichert in Ausgabe", 8000,
                    com.aresstack.spaceharvester.app.event.Severity.INFO, true));
            assertThat(window[0].statusText().getText()).isEqualTo("handbuch.pdf gespeichert in Ausgabe");
            assertThat(window[0].statusClose().isVisible()).as("Ergebnis mit ✕").isTrue();
            assertThat(SwingUtilities.isDescendingFrom(window[0].statusClose(), window[0].statusLine())).isTrue();
            window[0].statusClose().doClick();
            assertThat(window[0].statusText().getText()).isEqualTo(" ");
            assertThat(window[0].statusClose().isVisible()).isFalse();
            // Eine Ansicht beendet nur ihre eigene Meldung: steht inzwischen eine andere dort, bleibt sie.
            context.events().publish(new com.aresstack.spaceharvester.app.event.StatusMessageEvent(
                    "Anhänge eingeplant", Integer.MAX_VALUE,
                    com.aresstack.spaceharvester.app.event.Severity.INFO, true));
            context.events().publish(com.aresstack.spaceharvester.app.event.StatusMessageEvent.clear(
                    "Seite wird geladen …"));
            assertThat(window[0].statusText().getText()).isEqualTo("Anhänge eingeplant");
            context.events().publish(com.aresstack.spaceharvester.app.event.StatusMessageEvent.clear(
                    "Anhänge eingeplant"));
            assertThat(window[0].statusText().getText()).isEqualTo(" ");
            assertThat(window[0].statusClose().isVisible()).isFalse();
        });
    }

    @Test
    void everySectionRendersAndNavigationReachesAPage() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("betrieb.md"), "# Betrieb\n\nNeustart mit systemctl.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: handbuch
                      type: files
                      title: Betriebshandbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(context.runtime()).isNotNull();

        MainWindow[] window = new MainWindow[1];
        JPanel[] surface = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            window[0] = new MainWindow(context);
            surface[0] = window[0].content(() -> { }, () -> { });
            surface[0].setSize(1280, 820);
        });
        // Suche nur unter der Arbeitsfläche, nicht unter dem Explorer; der Fortschritt steckt in der Statuszeile.
        assertThat(SwingUtilities.isDescendingFrom(window[0].findBar(), window[0].deck().getParent().getParent()))
                .isTrue();
        assertThat(SwingUtilities.isDescendingFrom(window[0].findBar(), window[0].explorer().component())).isFalse();
        assertThat(SwingUtilities.isDescendingFrom(window[0].statusLine(), surface[0])).isTrue();
        for (AppContext.Section section : AppContext.Section.values()) {
            Path png = home.resolve(section.name() + ".png");
            SwingUtilities.invokeAndWait(() -> {
                window[0].show(section);
                Screenshots.write(surface[0], png);
            });
            assertThat(png).isNotEmptyFile();
        }
        // Oben nur Symbole; Name und Tastenkürzel stehen im Tooltip und für Bildschirmleser im Namen. Links
        // die Reiter der Seitenansicht, rechts Aufträge, dann Verwaltung und Einstellungen (Angelo,
        // 13.11.2026); Inhalte hat keinen eigenen Knopf mehr.
        assertThat(find(surface[0], AbstractButton.class).stream()
                .filter(button -> !(button instanceof com.aresstack.spaceharvester.app.ui.controls.ClosableTab))
                .map(button -> button.getAccessibleContext().getAccessibleName()).toList())
                .as("Die Suche hat keinen Knopf mehr: sie ist die Mitte ohne gewählten Knopf (Angelo 27.11.2026)")
                .doesNotContain("Suche")
                .containsSubsequence("Leseansicht", "Podcast-Ansicht", "Anhänge", "Info",
                        "Export", "Wissensquellen verwalten", "Einstellungen")
                .as("Chat, Analysen und Aufträge stehen im Umschalter der rechten Leiste (Angelo 27.11.2026)")
                .containsSubsequence("Chat", "Analysen", "Aufträge")
                .doesNotContain("Inhalte")
                .as("Herunterladen geht über den Explorer, kein eigener Bereich").doesNotContain("Herunterladen")
                .as("Status ist kein Bereich mehr, sondern Einstellungen › Diagnose").doesNotContain("Status");
        assertThat(find(surface[0], AbstractButton.class).stream().map(AbstractButton::getToolTipText).toList())
                .doesNotContain("Suche (Strg+1)")
                .contains("Aufträge (Strg+3)", "Wissensquellen verwalten (Strg+4)",
                        "Einstellungen (Strg+5)")
                .as("Begriffe stehen unter Analysen, kein eigener Bereich (BG2c)")
                .noneMatch(tip -> tip != null && tip.startsWith("Begriffe (Strg+"))
                .doesNotContain("Inhalte (Strg+2)");
        // Ein Reiter in der Leiste schaltet die Mitte auf Inhalte; in anderen Bereichen zeigt keiner der Reiter eine
        // Auswahl, zurück unter Inhalte ist der gewählte Reiter wieder dunkel.
        List<AbstractButton> tabs = find(surface[0], AbstractButton.class).stream()
                .filter(button -> "Podcast-Ansicht".equals(button.getAccessibleContext().getAccessibleName())
                        || "Leseansicht".equals(button.getAccessibleContext().getAccessibleName())).toList();
        // Die Suche ist ein Reiter der Leseansicht; eine Suche öffnet ihn (ADR 0053 §4).
        SwingUtilities.invokeAndWait(() -> window[0].search("betrieb"));
        assertThat(tabs).noneMatch(AbstractButton::isSelected);
        SwingUtilities.invokeAndWait(() -> tabs.stream().filter(b -> "Podcast-Ansicht".equals(
                b.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow().doClick());
        assertThat(window[0].current()).isEqualTo(AppContext.Section.CONTENT);
        assertThat(tabs).filteredOn(AbstractButton::isSelected)
                .extracting(b -> b.getAccessibleContext().getAccessibleName()).containsExactly("Podcast-Ansicht");
        // Die Aufträge sind kein Bereich der Mitte mehr: sie öffnen die Seitenleiste, die Mitte bleibt bei „Text“.
        SwingUtilities.invokeAndWait(() -> window[0].show(AppContext.Section.ACTIVITIES));
        assertThat(window[0].current()).isEqualTo(AppContext.Section.CONTENT);
        assertThat(window[0].jobsOpen()).isTrue();
        SwingUtilities.invokeAndWait(() -> window[0].show(AppContext.Section.SOURCES));
        assertThat(tabs).noneMatch(AbstractButton::isSelected);
        SwingUtilities.invokeAndWait(() -> window[0].show(AppContext.Section.CONTENT));
        assertThat(tabs).filteredOn(AbstractButton::isSelected)
                .extracting(b -> b.getAccessibleContext().getAccessibleName()).containsExactly("Podcast-Ansicht");
        assertThat(find(surface[0], com.aresstack.enterpriseai.ui.comic.control.ComicSearchBar.class))
                .as("keine globale Suchleiste mehr; gesucht wird im Bereich Suche").isEmpty();
        SwingUtilities.invokeAndWait(() -> window[0].show(AppContext.Section.STATUS));
        assertThat(window[0].current()).as("Status führt zu Einstellungen › Diagnose").isEqualTo(AppContext.Section.SETTINGS);
        assertThat(labelTexts(surface[0])).as("Status ist die Diagnose, nicht die Begrüßung")
                .doesNotContain(AboutDialog.TAGLINE);
        // Die Diagnose hält ihre Abfrage an, wenn der Bereich wechselt; kommt man über Einstellungen zurück und ihre
        // Seite steht noch an, wird sie erneut gezeigt und fragt weiter ab.
        int[] shown = new int[1];
        View counting = new View() {
            @Override
            public JComponent component() {
                return new JPanel();
            }

            @Override
            public void shown() {
                shown[0]++;
            }
        };
        SwingUtilities.invokeAndWait(() -> {
            window[0].settings().diagnosis(counting);
            window[0].settings().select(SettingsView.DIAGNOSIS);
            window[0].show(AppContext.Section.SEARCH);
            window[0].show(AppContext.Section.SETTINGS);
        });
        assertThat(shown[0]).as("Seite gewählt, Bereich erneut sichtbar").isEqualTo(2);
        // „Zu den Einstellungen“ aus der Diagnose führt zur Seite Allgemein, nicht zurück auf die Diagnose.
        SwingUtilities.invokeAndWait(() -> window[0].showGeneralSettings());
        assertThat(window[0].settings().selected()).isEqualTo(SettingsView.GENERAL);

        String space = context.runtime().workspace().spaces("handbuch").get(0).key();
        String job = context.runtime().workspace().startSync("handbuch", space).id();
        for (int i = 0; i < 600 && !context.runtime().workspace().job(job).state().terminal(); i++) {
            Thread.sleep(50);
        }
        String pageId = context.runtime().workspace().cachedPages("handbuch", space, null, 10).pages().get(0)
                .header().key().pageId();

        // Der Explorer links: Wissensquelle → Space → Seite, erst beim Aufklappen geladen.
        javax.swing.JTree tree = window[0].explorer().tree();
        SwingUtilities.invokeAndWait(() -> {
            assertThat(tree.getRowCount()).isEqualTo(1);
            assertThat(tree.getPathForRow(0).getLastPathComponent().toString()).isEqualTo("Betriebshandbuch");
            tree.expandRow(0);
        });
        awaitRows(tree, 2);
        SwingUtilities.invokeAndWait(() -> tree.expandRow(1));
        awaitRows(tree, 3);
        String[] page = new String[1];
        SwingUtilities.invokeAndWait(() -> page[0] = tree.getPathForRow(2).getLastPathComponent().toString());
        assertThat(page[0]).isNotEqualTo(Explorer.LOADING).containsIgnoringCase("betrieb");
        SwingUtilities.invokeAndWait(() -> {
            tree.setSelectionRow(1);
            assertThat(window[0].explorer().scope()).isEqualTo(new Explorer.Scope("handbuch", space));
            window[0].explorer().filter().setText("betr");
        });
        for (int i = 0; i < 100; i++) {
            int[] found = new int[1];
            SwingUtilities.invokeAndWait(() -> found[0] = window[0].explorer().matches().getModel().getSize());
            if (found[0] > 0) {
                break;
            }
            Thread.sleep(50);
        }
        SwingUtilities.invokeAndWait(() -> assertThat(window[0].explorer().matches().getModel().getSize())
                .as("Titelfilter findet die Seite").isEqualTo(1));
        SwingUtilities.invokeAndWait(() -> Screenshots.write(surface[0], home.resolve("explorer.png")));

        // „Indexieren“ im Kontextmenü des Space: markiert ihn und startet den Abgleich sofort, ohne Dialog.
        List<String> jobsBefore = context.runtime().workspace().jobs().stream().map(JobStatus::id).toList();
        SwingUtilities.invokeAndWait(() -> {
            window[0].explorer().filter().setText("");
            Explorer.Item spaceNode = ((Explorer.Node) tree.getPathForRow(1).getLastPathComponent()).item();
            assertThat(spaceNode).isInstanceOf(Explorer.SpaceItem.class);
            javax.swing.JPopupMenu menu = window[0].explorer().menu(spaceNode);
            javax.swing.JMenuItem index = (javax.swing.JMenuItem) java.util.Arrays.stream(menu.getComponents())
                    .filter(c -> c instanceof javax.swing.JMenuItem item && Explorer.INDEX.equals(item.getText()))
                    .findFirst().orElseThrow();
            index.doClick();
        });
        // Der Abgleich plant danach selbst Folgeaufträge ein (Anreicherung, Bilder), und Hintergrundaufträge des
        // Starts können noch nachkommen; gezählt wird, was der Klick startet.
        List<JobStatus> clicked = List.of();
        for (int i = 0; i < 100 && clicked.isEmpty(); i++) {
            Thread.sleep(50);
            clicked = context.runtime().workspace().jobs().stream().filter(j -> !jobsBefore.contains(j.id()))
                    .filter(j -> !j.type().followUp()).filter(j -> !j.type().background()).toList();
        }
        assertThat(clicked).as("vom Klick gestartete Aufträge").singleElement()
                .extracting(JobStatus::type).isEqualTo(com.aresstack.spaceharvester.application.jobs.JobType.SYNC);
        SwingUtilities.invokeAndWait(() -> {
            window[0].showJob(job);
            window[0].showDiagnosis(job);
            window[0].openSpace("handbuch", space);
            window[0].openPage("handbuch", pageId);
            window[0].search("betrieb");
        });
        Thread.sleep(500);
        SwingUtilities.invokeAndWait(() -> Screenshots.write(surface[0], home.resolve("export.png")));
    }

    @Test
    void anOverlayCoversTheContentAreaOnlyUnderContents() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();

        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            surface.setSize(1280, 820);
            window.show(AppContext.Section.CONTENT);
            JPanel picture = new JPanel();
            assertThat(window.contentOverlay()).isNull();

            context.events().publish(com.aresstack.spaceharvester.app.event.ContentOverlayEvent.show(picture));
            layout(surface);
            assertThat(window.contentOverlay()).isSameAs(picture);
            // Die Fläche deckt genau den Inhaltsbereich; Zeitleiste und Suchleiste darunter bleiben frei.
            assertThat(SwingUtilities.convertRectangle(picture.getParent(), picture.getBounds(), surface))
                    .isEqualTo(SwingUtilities.convertRectangle(window.deck().getParent(), window.deck().getBounds(),
                            surface));

            // In einem anderen Bereich liegt sie nicht über dessen Ansicht, zurück unter „Inhalte“ wieder schon.
            window.show(AppContext.Section.STATUS);
            assertThat(window.contentOverlay()).isNull();
            window.show(AppContext.Section.CONTENT);
            assertThat(window.contentOverlay()).isSameAs(picture);

            context.events().publish(com.aresstack.spaceharvester.app.event.ContentOverlayEvent.hide(picture));
            assertThat(window.contentOverlay()).isNull();
        });
    }

    @Test
    void everyVisibleDividerShowsItsResizeCursor() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            surface.setSize(1280, 820);
            // Zugeklappter Chat: sein Trenner lässt sich nicht ziehen und zeigt den normalen Zeiger.
            window.chatOpen(true);
            assertThat(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.draggable(window.chatSplit()))
                    .isTrue();
            window.chatOpen(false);
            assertThat(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.draggable(window.chatSplit()))
                    .isFalse();
            assertThat(window.chatSplit().isEnabled()).isTrue();
            // Auch F8 (Verschieben per Tastatur) greift am gesperrten Trenner nicht, offen wieder schon.
            javax.swing.KeyStroke f8 = javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F8, 0);
            javax.swing.InputMap keys = window.chatSplit()
                    .getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
            assertThat(keys.get(f8)).isEqualTo("none");
            window.chatOpen(true);
            assertThat(keys.get(f8)).isEqualTo("startResize");
            window.chatOpen(false);
            for (AppContext.Section section : AppContext.Section.values()) {
                window.show(section);
                layout(surface);
                layout(surface);
                java.util.List<javax.swing.plaf.basic.BasicSplitPaneDivider> dividers = new java.util.ArrayList<>();
                dividers(surface, dividers);
                assertThat(dividers).as(section.name()).isNotEmpty();
                for (javax.swing.plaf.basic.BasicSplitPaneDivider divider : dividers) {
                    java.awt.Point middle = SwingUtilities.convertPoint(divider, divider.getWidth() / 2,
                            divider.getHeight() / 2, surface);
                    if (surface.findComponentAt(middle) != divider) {
                        continue; // liegt auf einer gerade nicht gezeigten Karte
                    }
                    javax.swing.JSplitPane pane = (javax.swing.JSplitPane) divider.getParent();
                    String where = section.name() + " " + divider.getBounds();
                    // AWT sucht den Zeiger nur in eingeschalteten Flächen: Eine abgeschaltete Fläche über dem
                    // Trenner nähme ihm den Doppelpfeil.
                    for (java.awt.Container up = divider.getParent(); up != null; up = up.getParent()) {
                        assertThat(up.isEnabled()).as(where + " in " + up.getClass().getSimpleName()).isTrue();
                    }
                    int expected = pane == window.chatSplit() && !window.jobsOpen() ? java.awt.Cursor.DEFAULT_CURSOR
                            : pane.getOrientation() == javax.swing.JSplitPane.VERTICAL_SPLIT
                                    ? java.awt.Cursor.S_RESIZE_CURSOR : java.awt.Cursor.E_RESIZE_CURSOR;
                    assertThat(divider.getCursor().getType()).as(where).isEqualTo(expected);
                }
            }
        });
    }

    private static void dividers(java.awt.Container root,
            java.util.List<javax.swing.plaf.basic.BasicSplitPaneDivider> found) {
        for (Component component : root.getComponents()) {
            if (component instanceof javax.swing.plaf.basic.BasicSplitPaneDivider divider) {
                found.add(divider);
            } else if (component instanceof java.awt.Container container) {
                dividers(container, found);
            }
        }
    }

    @Test
    void theFreeAreaOfTheWindowBarTellsAboutTheDoubleClick() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            surface.setSize(1280, 820);
            layout(surface);
            JPanel bar = window.windowBar();
            java.awt.event.MouseEvent over = new java.awt.event.MouseEvent(bar, java.awt.event.MouseEvent.MOUSE_MOVED,
                    0, 0, 2, 2, 0, false);
            // Nicht maximiert (hier ohne Fenster) nennt die freie Fläche den Doppelklick zum Vergrößern.
            assertThat(bar.getToolTipText(over)).isEqualTo("Doppelklick: Vollbild");
            assertThat(MainWindow.windowBarTooltip(true)).isEqualTo("Doppelklick: Verkleinern");
            // Knöpfe und Felder der Leiste behalten ihre eigenen Tooltips, keiner zeigt den der Leiste.
            java.util.List<String> own = new java.util.ArrayList<>();
            tooltips(bar, own);
            assertThat(own).isNotEmpty().doesNotContain(MainWindow.MAXIMIZE_TOOLTIP, MainWindow.RESTORE_TOOLTIP);
        });
    }

    private static void tooltips(java.awt.Container root, java.util.List<String> found) {
        for (Component component : root.getComponents()) {
            if (component instanceof JComponent child && child.getToolTipText() != null) {
                found.add(child.getToolTipText());
            }
            if (component instanceof java.awt.Container container) {
                tooltips(container, found);
            }
        }
    }

    @Test
    void withoutSourcesTheOverviewWelcomesWithTheWayToTheFirstSource() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();

        JPanel[] surface = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            surface[0] = window.content(() -> { }, () -> { });
            surface[0].setSize(1280, 820);
            window.show(AppContext.Section.STATUS);
            Screenshots.write(surface[0], home.resolve("welcome.png"));
        });
        assertThat(home.resolve("welcome.png")).isNotEmptyFile();
        assertThat(buttonTexts(surface[0])).contains("Erste Wissensquelle hinzufügen …");
        assertThat(labelTexts(surface[0])).contains("Space Harvester", AboutDialog.TAGLINE);
        assertThat(labelTexts(AboutDialog.body(context))).contains(AboutDialog.TAGLINE);
    }

    /**
     * Die Analysen sind die dritte Seitenleiste rechts, ihr Knopf steht zwischen Chat und Aufträgen (Angelo
     * 27.11.2026): Er klappt sie auf, blendet Chat und Aufträge aus, ein zweiter Klick klappt zu; die Mitte bleibt.
     */
    /**
     * Angelo 28.11.2026: Die Fußleiste der Analysen stand schief, das Fragezeichen hing oben. Jede Fußleiste des
     * Fensters ist eine {@link com.aresstack.spaceharvester.app.ui.controls.FootBar}, alle sind gleich hoch und
     * stehen auf einer Linie, auch bei schmaler Seitenleiste; die Lupe der Analysen steht auf der Höhe der Lupe der
     * Mitte.
     */
    @Test
    void everyFootBarOfTheWindowHasTheSameHeightAndStandsOnOneLine() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            try {
                surface.setSize(1400, 820);
                window.analysesToggle().doClick();
                for (boolean narrow : new boolean[] {false, true}) {
                    if (narrow) {
                        window.chatSplit().setDividerLocation(window.chatSplit().getWidth()
                                - com.aresstack.spaceharvester.app.ui.content.ChatSidebar.MIN_WIDTH);
                    }
                    for (int pass = 0; pass < 3; pass++) {
                        layoutAll(surface);
                    }
                    var feet = find(surface,
                            com.aresstack.spaceharvester.app.ui.controls.FootBar.class).stream()
                            .filter(foot -> shownUpTo(foot, surface) && foot.getWidth() > 0).toList();
                    Component analyses = find((java.awt.Container) window.chatSplit().getRightComponent(),
                            com.aresstack.spaceharvester.app.ui.content.AnalysesSidebar.class).get(0);
                    var inSidebar = feet.stream()
                            .filter(foot -> SwingUtilities.isDescendingFrom(foot, analyses)).toList();
                    assertThat(inSidebar).as("die Analysen haben genau eine Fußleiste, die gemeinsame").hasSize(1);
                    assertThat(inSidebar.get(0)).isInstanceOf(FindBar.class);
                    assertThat(feet.size()).as("Explorer, Mitte, Analysen").isGreaterThanOrEqualTo(3);
                    java.util.Set<Integer> bottoms = new java.util.HashSet<>();
                    for (Component foot : feet) {
                        assertThat(foot.getHeight()).as("narrow " + narrow).isEqualTo(Comic.FOOT_HEIGHT);
                        bottoms.add(SwingUtilities.convertPoint(foot, 0, foot.getHeight(), surface).y);
                    }
                    assertThat(bottoms).as("alle auf einer Linie, schmal: " + narrow).hasSize(1);
                    FindBar side = (FindBar) inSidebar.get(0);
                    int magnifier = SwingUtilities.convertPoint(side.findButton(), 0,
                            side.findButton().getHeight() / 2, surface).y;
                    assertThat(SwingUtilities.convertPoint(window.findBar().findButton(), 0,
                            window.findBar().findButton().getHeight() / 2, surface).y).isEqualTo(magnifier);
                    for (Component help : find(side.helpArea(),
                            com.aresstack.spaceharvester.app.ui.controls.HelpButton.class)) {
                        if (help.isVisible()) {
                            assertThat(SwingUtilities.convertPoint(help, 0, help.getHeight() / 2, surface).y)
                                    .as("Fragezeichen auf Höhe der Lupe").isBetween(magnifier - 1, magnifier + 1);
                        }
                    }
                }
            } finally {
                window.jobsOpen(false);
                window.chatOpen(false);
            }
        });
    }

    private static boolean shownUpTo(Component component, Component root) {
        for (Component up = component; up != null && up != root; up = up.getParent()) {
            if (!up.isVisible()) {
                return false;
            }
        }
        return true;
    }

    @Test
    void theAnalysesAreASidebarWhoseButtonSitsBetweenChatAndJobs() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            try {
                surface.setSize(1400, 820);
                window.chatOpen(true);
                layoutAll(surface);
                AppContext.Section before = window.current();
                Component sidebar = find((java.awt.Container) window.chatSplit().getRightComponent(),
                        com.aresstack.spaceharvester.app.ui.content.AnalysesSidebar.class).get(0);
                assertThat(window.analysesOpen()).isFalse();
                assertThat(((java.awt.Container) sidebar).getComponents()).noneMatch(Component::isVisible);

                window.analysesToggle().doClick();
                layoutAll(surface);
                assertThat(window.analysesOpen()).isTrue();
                assertThat(window.chatOpen()).isFalse();
                assertThat(window.jobsOpen()).isFalse();
                assertThat(window.analysesToggle().isSelected()).isTrue();
                assertThat(window.chatToggle().isSelected()).isFalse();
                assertThat(window.current()).as("die Mitte bleibt").isEqualTo(before);
                assertThat(((java.awt.Container) sidebar).getComponents()).allMatch(Component::isVisible);
                assertThat(sidebar.getWidth())
                        .isGreaterThanOrEqualTo(com.aresstack.spaceharvester.app.ui.content.ChatSidebar.MIN_WIDTH);
                assertThat(WindowSizes.recallInt(MainWindow.SIDE_JOBS_KEY, -1)).isEqualTo(2);
                // Kein Zurück-Knopf in der Leiste: Der gehört zur Ansicht in der Mitte.
                assertThat(find((java.awt.Container) sidebar,
                        com.aresstack.spaceharvester.app.ui.controls.BackButton.class)).isEmpty();

                window.jobsOpen(true);
                assertThat(window.analysesOpen()).isFalse();
                assertThat(window.analysesToggle().isSelected()).isFalse();
                window.analysesToggle().doClick();
                assertThat(window.analysesOpen()).isTrue();
                // Der Umschalter ist die Knopfleiste auf dem Trenner der Leiste (Angelo 28.11.2026): senkrecht,
                // mittig auf der Linie, mit dem gewählten Symbol; nicht mehr im Kopf der Leiste und nicht oben.
                assertThat(SwingUtilities.isDescendingFrom(window.analysesToggle(), sidebar)).isFalse();
                assertThat(SwingUtilities.isDescendingFrom(window.analysesToggle(), window.windowBar())).isFalse();
                assertThat(((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) window.sideSwitch()).vertical())
                        .isTrue();
                layoutAll(surface);
                layoutAll(surface);
                assertThat(window.rightRail().onDivider()).isTrue();
                assertThat(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.grip(window.chatSplit()))
                        .as("die Knopfleiste ersetzt den gelben Griff").isFalse();
                java.awt.Component divider = ((javax.swing.plaf.basic.BasicSplitPaneUI) window.chatSplit().getUI())
                        .getDivider();
                java.awt.Rectangle line = SwingUtilities.convertRectangle(divider.getParent(), divider.getBounds(),
                        surface);
                java.awt.Rectangle onLine = SwingUtilities.convertRectangle(window.sideSwitch().getParent(),
                        window.sideSwitch().getBounds(), surface);
                assertThat(onLine.x + onLine.width / 2).as("mittig auf dem Trenner")
                        .isEqualTo(line.x + line.width / 2);
                assertThat(onLine.y + onLine.height / 2).as("senkrecht mittig, an der Stelle des gelben Griffs")
                        .isEqualTo(line.y + line.height / 2);
                // Auch offen ist die Knopfleiste leicht durchscheinend, bis die Maus über ihr steht (Angelo
                // 28.11.2026: immer, nicht nur zugeklappt).
                assertThat(((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) window.sideSwitch())
                        .glassy()).isTrue();
                window.jobsToggle().doClick();
                assertThat(window.jobsOpen()).isTrue();
                assertThat(window.jobsToggle().isSelected()).isTrue();
                window.analysesToggle().doClick();
                // Ein zweiter Klick auf das gewählte Symbol klappt die Leiste zu; zugeklappt steht der Umschalter
                // ohne gewähltes Symbol senkrecht am rechten Fensterrand, auf genau der Höhe, auf der er aufgeklappt
                // saß (Angelo 28.11.2026), und klappt von dort wieder auf; die Kopfleisten bleiben so breit, wie sie
                // sind.
                layoutAll(surface);
                layoutAll(surface);
                java.awt.Rectangle open = SwingUtilities.convertRectangle(window.sideSwitch().getParent(),
                        window.sideSwitch().getBounds(), surface);
                window.analysesToggle().doClick();
                assertThat(window.analysesOpen()).isFalse();
                assertThat(window.chatOpen()).isFalse();
                assertThat(window.jobsOpen()).isFalse();
                layoutAll(surface);
                layoutAll(surface);
                java.awt.Rectangle edge = SwingUtilities.convertRectangle(window.sideSwitch().getParent(),
                        window.sideSwitch().getBounds(), surface);
                java.awt.Rectangle bar = SwingUtilities.convertRectangle(window.windowBar().getParent(),
                        window.windowBar().getBounds(), surface);
                assertThat(SwingUtilities.isDescendingFrom(window.analysesToggle(), window.windowBar())).isFalse();
                // Ohne Luft am Fensterrahmen (Angelo 28.11.2026), nicht hinter dessen Polster.
                int frame = com.aresstack.spaceharvester.app.ui.controls.EdgeOverlay.FRAME_LINE;
                assertThat(window.rightRail().onDivider()).isFalse();
                assertThat(edge.x + edge.width).as("ganz am rechten Fensterrand")
                        .isEqualTo(surface.getWidth() - frame);
                assertThat(edge.height).as("senkrecht: Symbole untereinander").isGreaterThan(2 * edge.width);
                assertThat(edge.y).as("zugeklappt auf derselben Höhe wie aufgeklappt, nicht oben").isEqualTo(open.y);
                assertThat(edge.y).isGreaterThan(bar.y + bar.height
                        + com.aresstack.spaceharvester.app.ui.controls.HeadBar.HEIGHT
                        + com.aresstack.spaceharvester.app.ui.controls.EdgeOverlay.HEAD_GAP);
                assertThat(window.split().getWidth()).as("die Arbeitsfläche behält ihre Breite")
                        .isEqualTo(surface.getWidth() - surface.getInsets().left - surface.getInsets().right);
                assertThat(List.of(window.chatToggle(), window.analysesToggle(), window.jobsToggle()))
                        .noneMatch(AbstractButton::isSelected);
                window.chatToggle().doClick();
                assertThat(window.chatOpen()).isTrue();
                assertThat(window.chatToggle().isSelected()).isTrue();
                window.chatToggle().doClick();
                assertThat(window.chatOpen()).isFalse();
                // Links genauso: Der zweite Klick auf das gewählte Symbol klappt die Leiste zu, der Umschalter
                // wandert ohne Wahl an den linken Rand, auf der Höhe, auf der er aufgeklappt saß, und öffnet von dort
                // wieder.
                var view = window.explorer().view;
                assertThat(view.selected()).isEqualTo(Explorer.SOURCES_TAB);
                layoutAll(surface);
                layoutAll(surface);
                int leftOpen = SwingUtilities.convertRectangle(view.getParent(), view.getBounds(), surface).y;
                view.button(Explorer.SOURCES_TAB).doClick();
                assertThat(window.split().isLeftCollapsed()).isTrue();
                assertThat(view.selected()).isNull();
                layoutAll(surface);
                layoutAll(surface);
                java.awt.Rectangle left = SwingUtilities.convertRectangle(view.getParent(), view.getBounds(), surface);
                assertThat(SwingUtilities.isDescendingFrom(view, window.split())).isFalse();
                assertThat(left.x).as("ganz am linken Fensterrand").isEqualTo(frame);
                assertThat(left.y).as("zugeklappt auf derselben Höhe wie aufgeklappt").isEqualTo(leftOpen);
                assertThat(left.height).isGreaterThan(2 * left.width);
                view.button(Explorer.FAVORITES_TAB).doClick();
                assertThat(window.split().isLeftCollapsed()).isFalse();
                assertThat(view.selected()).isEqualTo(Explorer.FAVORITES_TAB);
                // Offen sitzt dieselbe Knopfleiste auf dem Trenner der linken Leiste.
                assertThat(view.vertical()).isTrue();
                layoutAll(surface);
                layoutAll(surface);
                assertThat(window.leftRail().onDivider()).isTrue();
                java.awt.Component leftDivider = ((javax.swing.plaf.basic.BasicSplitPaneUI) window.split().getUI())
                        .getDivider();
                java.awt.Rectangle leftLine = SwingUtilities.convertRectangle(leftDivider.getParent(),
                        leftDivider.getBounds(), surface);
                left = SwingUtilities.convertRectangle(view.getParent(), view.getBounds(), surface);
                assertThat(left.x + left.width / 2).as("mittig auf dem Trenner")
                        .isEqualTo(leftLine.x + leftLine.width / 2);
                assertThat(left.y + left.height / 2).as("senkrecht mittig, an der Stelle des gelben Griffs")
                        .isEqualTo(leftLine.y + leftLine.height / 2);
            } finally {
                // Der Bedienzustand liegt in den Benutzer-Einstellungen: andere Tests starten wieder mit dem Chat, zu.
                window.chatOpen(true);
                window.chatOpen(false);
            }
        });
    }

    /**
     * Der Chat ist eine Seitenleiste rechts neben der Arbeitsfläche (Angelo, 21.11.2026): der Knopf oben rechts vor
     * „Aufträge“, Strg+J und „»“ in der Leiste klappen sie auf und zu; sie bleibt in jedem Bereich stehen, zugeklappt
     * bleibt nur der schmale Teiler, und Zustand samt Breite gelten für den nächsten Start.
     */
    /**
     * Angelo 28.11.2026: Ein Symbol der rechten Knopfleiste lässt sich als Kugel herauslösen. Die Kugel öffnet ihren
     * eigenen Bereich neben dem der Leiste; beide teilen sich die Höhe. Zurück in der Leiste schaltet sie wieder um.
     */
    /**
     * Angelo 28.11.2026: Im Proving Ground hatte die linke Leiste nur einen Trenner mit gelbem Griff, keine Knöpfe.
     * Die Kette des linken Rands sitzt in jeder Perspektive auf dem Trenner der Leiste, die dort gilt, mit einem
     * Symbol für diese Leiste; die Bereiche der Kugeln stehen in ihr.
     */
    @Test
    void inEveryPerspectiveTheLeftSidebarCarriesTheStringOfPearlsOnItsOwnDivider() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        MainWindow[] made = new MainWindow[1];
        JPanel[] shown = new JPanel[1];
        String chat = com.aresstack.spaceharvester.app.ui.content.ChatSidebar.TITLE;
        String proving = com.aresstack.spaceharvester.app.ui.perspective.Perspectives.PROVING_GROUND;
        String deck = com.aresstack.spaceharvester.app.ui.perspective.Perspectives.COMMAND_DECK;
        String harvester = com.aresstack.spaceharvester.app.ui.perspective.Perspectives.HARVESTER;
        try {
            SwingUtilities.invokeAndWait(() -> {
                made[0] = new MainWindow(context);
                shown[0] = made[0].content(() -> { }, () -> { });
                shown[0].setSize(1400, 820);
                layoutAll(shown[0]);
                // Im Space Harvester: die drei Symbole des Explorers auf dem Trenner des Fensters.
                assertThat(made[0].explorer().view.names()).containsExactly(Explorer.SOURCES_TAB,
                        Explorer.FAVORITES_TAB, Explorer.ARTIFACTS_TAB);
                assertThat(made[0].leftRail().target()).isSameAs(made[0].split());
                made[0].perspectives().select(proving);
            });
            SwingUtilities.invokeAndWait(() -> {
                MainWindow window = made[0];
                JPanel surface = shown[0];
                layoutAll(surface);
                layoutAll(surface);
                com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane pane =
                        com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane.activeIn(window.stage());
                assertThat(pane).isNotNull().isNotSameAs(window.split());
                // Die Knopfleiste zeigt das Symbol dieser Leiste, gewählt, und ersetzt den gelben Griff.
                assertThat(window.explorer().view.names()).containsExactly(MainWindow.PANE_TOOL);
                assertThat(window.explorer().view.selected()).isEqualTo(MainWindow.PANE_TOOL);
                assertThat(window.leftRail().target()).isSameAs(pane);
                assertThat(window.leftRail().active()).isTrue();
                assertThat(window.leftRail().onDivider()).isTrue();
                assertThat(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.grip(pane)).isFalse();
                assertThat(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.grip(window.split()))
                        .as("der Trenner des Fensters hat wieder seinen Griff").isTrue();
                Component rail = window.explorer().view;
                Component line = ((javax.swing.plaf.basic.BasicSplitPaneUI) pane.getUI()).getDivider();
                java.awt.Rectangle railAt = SwingUtilities.convertRectangle(rail.getParent(), rail.getBounds(),
                        surface);
                java.awt.Rectangle lineAt = SwingUtilities.convertRectangle(line.getParent(), line.getBounds(),
                        surface);
                assertThat(railAt.x + railAt.width / 2).isEqualTo(lineAt.x + lineAt.width / 2);
                assertThat(rail.isShowing() || rail.getWidth() > 0).isTrue();

                // Eine Kugel von rechts steht mit ihrem Bereich in dieser Leiste, unter deren eigenem Inhalt.
                window.chatOpen(true);
                window.sidePearls().move(chat, window.leftPearls(), 1);
                layoutAll(surface);
                layoutAll(surface);
                Component chatArea = find(surface,
                        com.aresstack.spaceharvester.app.ui.content.ChatSidebar.class).get(0);
                assertThat(chatArea.getParent()).isSameAs(pane.stack());
                assertThat(pane.stack().shown()).containsExactly(pane.primary(), chatArea);
                assertThat(window.split().isLeftCollapsed()).as("die Leiste des Fensters bleibt zu").isTrue();
                assertThat(window.leftStack().shown()).doesNotContain(chatArea);

                // Ein zweiter Klick auf das Symbol klappt den eigenen Inhalt zu; die Kugel hält die Leiste offen.
                window.explorer().view.button(MainWindow.PANE_TOOL).doClick();
                layoutAll(surface);
                assertThat(pane.isLeftCollapsed()).isTrue();
                assertThat(window.explorer().view.selected()).isNull();
                assertThat(pane.stack().shown()).containsExactly(chatArea);
                window.explorer().view.button(MainWindow.PANE_TOOL).doClick();
                layoutAll(surface);
                assertThat(pane.isLeftCollapsed()).isFalse();
                assertThat(pane.stack().shown()).containsExactly(pane.primary(), chatArea);

                // Zurück im Space Harvester: die Leiste des Proving Ground zeigt wieder nur ihren Inhalt.
                window.perspectives().select(harvester);
                layoutAll(surface);
                assertThat(window.leftRail().target()).isSameAs(window.split());
                assertThat(window.explorer().view.names()).containsExactly(Explorer.SOURCES_TAB,
                        Explorer.FAVORITES_TAB, Explorer.ARTIFACTS_TAB);
                assertThat(window.explorer().view.selected()).isEqualTo(Explorer.SOURCES_TAB);
                assertThat(pane.stack().shown()).containsExactly(pane.primary());
                assertThat(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.grip(pane)).isTrue();
                window.perspectives().select(deck);
            });
            // Jeder Bereich des Command Deck: mit eigener Leiste trägt sie die Kette, ohne steht die Kette am Rand.
            for (com.aresstack.spaceharvester.app.ui.deck.DeckArea area
                    : com.aresstack.spaceharvester.app.ui.deck.DeckArea.values()) {
                SwingUtilities.invokeAndWait(() -> made[0].commandDeck().show(area));
                SwingUtilities.invokeAndWait(() -> { });
                SwingUtilities.invokeAndWait(() -> {
                    MainWindow window = made[0];
                    layoutAll(shown[0]);
                    com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane pane =
                            com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane.activeIn(window.stage());
                    if (pane == null) {
                        assertThat(window.leftRail().target()).as(area.name()).isSameAs(window.split());
                        assertThat(window.explorer().view.names()).as(area.name()).isEmpty();
                    } else {
                        assertThat(window.leftRail().target()).as(area.name()).isSameAs(pane);
                        // Eine Leiste mit eigenen Reitern (z. B. Dateien: Dateien, Favoriten) stellt diese in die
                        // Knopfleiste, jede andere ihr eines Symbol.
                        var views = pane.views();
                        List<String> tools = views == null ? List.of(MainWindow.PANE_TOOL)
                                : views.views().stream().filter(view -> views.offered(view.name()))
                                        .map(view -> views.kind() + " · " + view.name()).toList();
                        String chosen = views == null ? MainWindow.PANE_TOOL : views.kind() + " · " + views.shown();
                        assertThat(window.explorer().view.names()).as(area.name())
                                .containsExactlyElementsOf(tools);
                        assertThat(window.explorer().view.selected()).as(area.name())
                                .isEqualTo(pane.isLeftCollapsed() ? null : chosen);
                        assertThat(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.grip(pane))
                                .as(area.name()).isFalse();
                        assertThat(pane.stack().shown()).as(area.name()).contains(pane.primary());
                    }
                });
            }
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                MainWindow window = made[0];
                for (String perspective : List.of(deck, proving, harvester)) {
                    window.perspectives().select(perspective);
                    for (String tool : window.sidePearls().tools()) {
                        window.sidePearls().home(tool);
                    }
                    AppState.shared().put(MainWindow.PEARLS_KEY + "." + perspective, (String) null);
                }
                window.chatOpen(true);
                window.chatOpen(false);
            });
        }
    }

    /** Eine Seitenleiste mit drei Reitern, wie NDV oder FTP sie haben: der erste ist die Leiste selbst. */
    private static final class TabbedSide extends JPanel
            implements com.aresstack.spaceharvester.app.ui.controls.SideViews {
        private final java.util.Map<String, JPanel> areas = new java.util.LinkedHashMap<>();
        private final java.util.Set<String> out = new java.util.HashSet<>();
        private String shown = "Bestand";
        private Runnable changed = () -> { };

        @Override
        public String kind() {
            return "Lager";
        }

        @Override
        public List<View> views() {
            return List.of(new View("Bestand", Glyph.TABLE, "Bestand", true),
                    new View("Teile", Glyph.STAR, "Teile", false), new View("Plan", Glyph.SIDEBAR, "Plan", false));
        }

        @Override
        public String shown() {
            return shown;
        }

        @Override
        public void show(String name) {
            if (!out.contains(name)) {
                shown = name;
            }
        }

        @Override
        public JComponent area(String name) {
            return areas.computeIfAbsent(name, key -> new JPanel());
        }

        @Override
        public void standalone(String name, boolean standalone) {
            if (standalone) {
                out.add(name);
                if (name.equals(shown)) {
                    shown = "Bestand";
                }
            } else {
                out.remove(name);
            }
        }

        @Override
        public void onViews(Runnable listener) {
            changed = listener == null ? () -> { } : listener;
        }
    }

    /**
     * Angelo 28.11.2026: Die Umschalter der Seitenleisten (Bibliotheken, Ressourcen, Aufrufe, Gliederung …) werden
     * Perlen. Hat die linke Leiste einer Perspektive eigene Reiter, stehen sie statt des einen Symbols in der
     * Knopfleiste auf ihrem Trenner; ein Klick zeigt den Reiter, herausgezogen steht er als Kugel mit eigenem Bereich
     * in der Leiste oder am rechten Rand, und die Anordnung ist je Art der Leiste gemerkt.
     */
    @Test
    void theTabsOfASidebarStandInTheRailOnItsDividerAndLeaveItAsBallsWithTheirOwnArea() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        MainWindow[] made = new MainWindow[1];
        JPanel[] shown = new JPanel[1];
        TabbedSide[] sides = new TabbedSide[2];
        com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane[] panes =
                new com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane[2];
        String mission = com.aresstack.spaceharvester.app.ui.perspective.Perspectives.MISSION_CONTROL;
        String harvester = com.aresstack.spaceharvester.app.ui.perspective.Perspectives.HARVESTER;
        String key = MainWindow.PEARLS_KEY + "." + mission + ".Lager";
        String stock = "Lager · Bestand";
        String parts = "Lager · Teile";
        String plan = "Lager · Plan";
        try {
            SwingUtilities.invokeAndWait(() -> {
                made[0] = new MainWindow(context);
                shown[0] = made[0].content(() -> { }, () -> { });
                shown[0].setSize(1400, 820);
                made[0].perspectives().select(mission);
            });
            SwingUtilities.invokeAndWait(() -> {
                MainWindow window = made[0];
                layoutAll(shown[0]);
                assertThat(window.explorer().view.names()).as("ohne Leiste keine Knopfleiste").isEmpty();
                // Die Perspektive bekommt eine linke Leiste mit Reitern.
                Container card = visibleCard(window.stage());
                for (int index = 0; index < 2; index++) {
                    sides[index] = new TabbedSide();
                    panes[index] = new com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane(sides[index],
                            new JPanel(), 280);
                    panes[index].setVisible(index == 0);
                    card.add(panes[index], 0);
                }
                ((Runnable) window.stage().getClientProperty(
                        com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane.HOST)).run();
                layoutAll(shown[0]);

                com.aresstack.spaceharvester.app.ui.controls.PearlString left = window.leftPearls();
                assertThat(window.explorer().view.names()).containsExactly(stock, parts, plan);
                assertThat(window.explorer().view.selected()).isEqualTo(stock);
                assertThat(window.leftRail().target()).isSameAs(panes[0]);

                // Ein Klick zeigt den Reiter in der Leiste.
                window.explorer().view.button(plan).doClick();
                assertThat(sides[0].shown()).isEqualTo("Plan");

                // Der Reiter der Leiste selbst bleibt in ihr; die anderen werden Kugeln mit eigenem Bereich.
                left.detach(plan, 1);
                layoutAll(shown[0]);
                assertThat(left.pearls()).containsExactly(plan);
                assertThat(sides[0].out).containsExactly("Plan");
                assertThat(sides[0].shown()).as("die Leiste zeigt wieder ihren ersten Reiter").isEqualTo("Bestand");
                assertThat(window.explorer().view.names()).containsExactly(stock, parts);
                assertThat(window.explorer().view.selected()).isEqualTo(stock);
                left.open(plan, true);
                layoutAll(shown[0]);
                assertThat(panes[0].stack().shown()).containsExactly(sides[0], sides[0].area("Plan"));
                assertThat(AppState.shared().get(key)).as("gemerkt je Art der Leiste").startsWith("L=R,2:1");
                // Der Höhenanteil des Bereichs ist je Reiter gemerkt.
                panes[0].stack().setSize(280, 600);
                panes[0].stack().doLayout();
                panes[0].stack().pull(1, 60);
                double share = panes[0].stack().share(sides[0].area("Plan"));
                assertThat(share).isLessThan(1.0);
                assertThat(AppState.shared().get(MainWindow.VIEW_SHARES_KEY)).contains(plan + "=");

                // Am rechten Rand steht der Bereich in der rechten Leiste.
                left.move(parts, window.sidePearls(), 0);
                window.sidePearls().open(parts, true);
                layoutAll(shown[0]);
                assertThat(sides[0].area("Teile").getParent()).isSameAs(window.sideStack());
                assertThat(window.sideStack().shown()).contains(sides[0].area("Teile"));

                // Eine zweite Leiste derselben Art (andere Sitzung) übernimmt die Anordnung; die erste hat ihre
                // Reiter wieder bei sich.
                panes[0].setVisible(false);
                panes[1].setVisible(true);
                ((Runnable) window.stage().getClientProperty(
                        com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane.HOST)).run();
                layoutAll(shown[0]);
                assertThat(sides[0].out).isEmpty();
                assertThat(sides[0].area("Plan").getParent()).isNull();
                assertThat(sides[0].area("Teile").getParent()).isNull();
                assertThat(sides[1].out).containsExactlyInAnyOrder("Plan", "Teile");
                assertThat(panes[1].stack().shown()).containsExactly(sides[1], sides[1].area("Plan"));
                assertThat(panes[1].stack().share(sides[1].area("Plan"))).as("mit dem gemerkten Höhenanteil")
                        .isCloseTo(panes[0].stack().share(sides[0].area("Plan")),
                                org.assertj.core.data.Offset.offset(0.01));
                assertThat(window.sideStack().shown()).contains(sides[1].area("Teile"));

                // Zurück in der Leiste zeigt sie den Reiter, dessen Bereich eben noch offen war, auch wenn nur die
                // Kugel die Leiste offen hielt.
                window.explorer().view.button(stock).doClick();
                layoutAll(shown[0]);
                assertThat(panes[1].isLeftCollapsed()).isTrue();
                assertThat(panes[1].stack().shown()).containsExactly(sides[1].area("Plan"));
                left.attach(plan, 2);
                layoutAll(shown[0]);
                assertThat(panes[1].isLeftCollapsed()).isFalse();
                assertThat(panes[1].stack().shown()).containsExactly(sides[1]);
                assertThat(sides[1].out).containsExactly("Teile");
                assertThat(sides[1].shown()).isEqualTo("Plan");
                assertThat(window.explorer().view.selected()).isEqualTo(plan);

                // Im Space Harvester gibt es diese Reiter nicht, auch nicht als Kugel am rechten Rand.
                window.perspectives().select(harvester);
                layoutAll(shown[0]);
                assertThat(window.explorer().view.names()).containsExactly(Explorer.SOURCES_TAB,
                        Explorer.FAVORITES_TAB, Explorer.ARTIFACTS_TAB);
                assertThat(window.sidePearls().pearls()).doesNotContain(parts);
                assertThat(sides[1].out).isEmpty();
                assertThat(sides[1].area("Teile").getParent()).isNull();

                // Wieder dort steht alles wie verlassen.
                window.perspectives().select(mission);
            });
            SwingUtilities.invokeAndWait(() -> { });
            SwingUtilities.invokeAndWait(() -> {
                MainWindow window = made[0];
                layoutAll(shown[0]);
                assertThat(window.explorer().view.names()).containsExactly(stock, plan);
                assertThat(window.sidePearls().pearls()).contains(parts);
                assertThat(sides[1].out).containsExactly("Teile");
                assertThat(sides[1].area("Teile").getParent()).isSameAs(window.sideStack());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                MainWindow window = made[0];
                for (String tool : window.leftPearls().tools()) {
                    window.leftPearls().home(tool);
                }
                AppState.shared().put(key, (String) null);
                AppState.shared().put(MainWindow.SEATS_KEY + "." + mission + ".Lager", (String) null);
                AppState.shared().put(MainWindow.VIEW_SHARES_KEY, (String) null);
                window.perspectives().select(harvester);
            });
        }
    }

    private static Container visibleCard(Container stage) {
        for (Component child : stage.getComponents()) {
            if (child.isVisible() && child instanceof Container card) {
                return card;
            }
        }
        throw new AssertionError("keine sichtbare Karte");
    }

    @Test
    void favoritesAndArtifactsLeaveTheSwitchOfTheExplorerAsBallsWithTheirOwnAreaAndFootBar() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            String harvester = com.aresstack.spaceharvester.app.ui.perspective.Perspectives.HARVESTER;
            try {
                surface.setSize(1400, 820);
                layoutAll(surface);
                com.aresstack.spaceharvester.app.ui.controls.PearlString left = window.leftPearls();
                Explorer explorer = window.explorer();
                Component side = window.leftStack().shown().get(0);
                Component favorites = explorer.favoriteView().component();
                Component newFolder = explorer.favoriteView().newFolderButton();
                Component artifacts = explorer.artifactList().component();
                assertThat(left.tools()).containsExactly(Explorer.SOURCES_TAB, Explorer.FAVORITES_TAB,
                        Explorer.ARTIFACTS_TAB, MainWindow.PANE_TOOL);
                assertThat(explorer.view.names()).as("das Symbol fremder Leisten steht hier nicht")
                        .containsExactly(Explorer.SOURCES_TAB, Explorer.FAVORITES_TAB, Explorer.ARTIFACTS_TAB);
                assertThat(SwingUtilities.isDescendingFrom(favorites, side)).isTrue();
                assertThat(newFolder.isVisible()).as("in der Leiste nur unter „Favoriten“").isFalse();

                // Die gezeigten Favoriten werden zur Kugel: eigener Bereich unter dem Baum, die Leiste zeigt den Baum.
                explorer.showOnlyFavorites(true);
                left.detach(Explorer.FAVORITES_TAB, 1);
                layoutAll(surface);
                layoutAll(surface);
                javax.swing.JComponent favoritesArea = explorer.area(Explorer.FAVORITES_TAB);
                assertThat(window.leftStack().shown()).containsExactly(side, favoritesArea);
                assertThat(SwingUtilities.isDescendingFrom(favorites, favoritesArea)).isTrue();
                assertThat(favorites.isShowing() || favorites.isVisible()).isTrue();
                assertThat(explorer.onlyFavorites()).isFalse();
                assertThat(explorer.view.selected()).isEqualTo(Explorer.SOURCES_TAB);
                assertThat(explorer.view.names()).containsExactly(Explorer.SOURCES_TAB, Explorer.ARTIFACTS_TAB);
                // Der Bereich hat seine eigene Fußleiste, dieselbe Klasse und Höhe wie alle; „Neuer Ordner“ steht dort.
                List<FindBar> bars = find(favoritesArea, FindBar.class);
                assertThat(bars).hasSize(1);
                assertThat(bars.get(0).getHeight()).isEqualTo(explorer.footBar().getHeight()).isPositive();
                assertThat(SwingUtilities.isDescendingFrom(newFolder, bars.get(0))).isTrue();
                assertThat(SwingUtilities.convertPoint(bars.get(0), 0, 0, surface).x)
                        .as("in einer Flucht mit der Fußleiste des Explorers")
                        .isEqualTo(SwingUtilities.convertPoint(explorer.footBar(), 0, 0, surface).x);
                assertThat(bars.get(0).getWidth()).isEqualTo(explorer.footBar().getWidth());
                assertThat(newFolder.isVisible()).isTrue();
                assertThat(AppState.shared().get(MainWindow.PEARLS_KEY + "." + harvester)).isEqualTo("L=R,1:1;R=");

                // Die Wissensquellen sind die Leiste selbst und bleiben in ihr.
                left.detach(Explorer.SOURCES_TAB, 0);
                assertThat(left.pearl(Explorer.SOURCES_TAB)).isFalse();

                // Die Artefakte als Kugel: Ihr Bereich geht auf, die Mitte zeigt die Artefakte; eine Seite aus dem
                // Baum holt die Seitenansicht nach vorn, ohne den Bereich zu schließen.
                // Ein Titelfilter der Leiste wirkt in der herausgezogenen Liste nicht unsichtbar weiter.
                explorer.artifactList().filter("entwurf");
                left.detach(Explorer.ARTIFACTS_TAB, 2);
                layoutAll(surface);
                assertThat(explorer.artifactList().filter()).isEmpty();
                javax.swing.JComponent artifactsArea = explorer.area(Explorer.ARTIFACTS_TAB);
                assertThat(left.open(Explorer.ARTIFACTS_TAB)).isFalse();
                assertThat(explorer.artifactsInFront()).isFalse();
                explorer.showArtifacts(true);
                layoutAll(surface);
                assertThat(left.open(Explorer.ARTIFACTS_TAB)).as("ein Verweis öffnet die Kugel").isTrue();
                assertThat(window.leftStack().shown()).containsExactly(side, favoritesArea, artifactsArea);
                assertThat(SwingUtilities.isDescendingFrom(artifacts, artifactsArea)).isTrue();
                assertThat(explorer.artifactsInFront()).isTrue();
                assertThat(SwingUtilities.isDescendingFrom(explorer.groupByKindButton(), artifactsArea)).isTrue();
                assertThat(explorer.groupByKindButton().isVisible()).isTrue();
                explorer.showArtifacts(false);
                assertThat(left.open(Explorer.ARTIFACTS_TAB)).isTrue();
                assertThat(explorer.artifactsInFront()).isFalse();
                // Die Zahl der neuen Artefakte steht an der Kugel.
                explorer.unseenArtifacts(2);
                assertThat(((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) left
                        .button(Explorer.ARTIFACTS_TAB).getParent()).count(Explorer.ARTIFACTS_TAB)).isEqualTo(2);
                // Die Fußleiste der Artefakte filtert die Liste über ihr Feld hinter der Schleuse.
                FindBar artifactBar = find(artifactsArea, FindBar.class).get(0);
                artifactBar.filtering(true);
                assertThat(artifactBar.filtering()).isTrue();

                // Ein neues Fenster stellt beide Kugeln samt ihren Bereichen wieder her.
                MainWindow again = new MainWindow(context);
                JPanel againSurface = again.content(() -> { }, () -> { });
                againSurface.setSize(1400, 820);
                layoutAll(againSurface);
                assertThat(again.leftPearls().pearls()).containsExactly(Explorer.FAVORITES_TAB,
                        Explorer.ARTIFACTS_TAB);
                assertThat(again.leftStack().shown()).hasSize(3);
                assertThat(again.leftStack().shown().get(1)).isSameAs(
                        again.explorer().area(Explorer.FAVORITES_TAB));

                // Am waagerechten Trenner gezogen: Auch links sind die Höhenanteile gemerkt.
                int before = side.getHeight();
                window.leftStack().pull(1, 60);
                layoutAll(surface);
                assertThat(side.getHeight()).isEqualTo(before + 60);
                assertThat(AppState.shared().get(MainWindow.LEFT_SHARES_KEY)).isNotBlank();
                MainWindow third = new MainWindow(context);
                JPanel thirdSurface = third.content(() -> { }, () -> { });
                thirdSurface.setSize(1400, 820);
                layoutAll(thirdSurface);
                assertThat(third.leftStack().shown().get(0).getHeight()).isCloseTo(side.getHeight(),
                        org.assertj.core.data.Offset.offset(1));
                assertThat(third.leftStack().shown().get(1).getHeight()).isCloseTo(favoritesArea.getHeight(),
                        org.assertj.core.data.Offset.offset(1));

                // An den rechten Rand gezogen, steht der Bereich in der rechten Leiste.
                left.move(Explorer.FAVORITES_TAB, window.sidePearls(), 0);
                layoutAll(surface);
                assertThat(favoritesArea.getParent()).isSameAs(window.sideStack());
                assertThat(window.sideStack().shown()).contains(favoritesArea);
                assertThat(window.leftStack().shown()).containsExactly(side, artifactsArea);
                // Auch am anderen Rand erfährt der Explorer, dass der Bereich seiner Kugel auf- und zugeht.
                left.move(Explorer.ARTIFACTS_TAB, window.sidePearls(), 0);
                explorer.showArtifacts(false);
                window.sidePearls().open(Explorer.ARTIFACTS_TAB, false);
                assertThat(explorer.artifactsInFront()).isFalse();
                window.sidePearls().open(Explorer.ARTIFACTS_TAB, true);
                assertThat(explorer.artifactsInFront()).as("rechts geöffnet zeigt die Mitte die Artefakte").isTrue();
                window.sidePearls().open(Explorer.ARTIFACTS_TAB, false);
                assertThat(explorer.artifactsInFront()).isFalse();
                window.sidePearls().open(Explorer.ARTIFACTS_TAB, true);
                window.sidePearls().move(Explorer.ARTIFACTS_TAB, left, 1);
                layoutAll(surface);
                assertThat(window.leftStack().shown()).containsExactly(side, artifactsArea);

                // Zurück in der Leiste: Die offene Hälfte ist gewählt, Liste und Knopf stehen wieder im Explorer.
                left.home(Explorer.FAVORITES_TAB);
                left.home(Explorer.ARTIFACTS_TAB);
                layoutAll(surface);
                assertThat(left.pearls()).isEmpty();
                assertThat(window.leftStack().shown()).containsExactly(side);
                assertThat(explorer.view.names()).containsExactly(Explorer.SOURCES_TAB, Explorer.FAVORITES_TAB,
                        Explorer.ARTIFACTS_TAB);
                assertThat(SwingUtilities.isDescendingFrom(favorites, side)).isTrue();
                assertThat(SwingUtilities.isDescendingFrom(artifacts, side)).isTrue();
                assertThat(SwingUtilities.isDescendingFrom(newFolder, explorer.footBar())).isTrue();
                assertThat(explorer.view.selected()).isEqualTo(Explorer.ARTIFACTS_TAB);
                assertThat(explorer.artifactsShown()).isTrue();
                assertThat(artifacts.isVisible()).isTrue();
                assertThat(explorer.view.count(Explorer.ARTIFACTS_TAB)).isEqualTo(2);
            } finally {
                for (String tool : window.leftPearls().tools()) {
                    window.leftPearls().home(tool);
                }
                AppState.shared().put(MainWindow.PEARLS_KEY + "." + harvester, (String) null);
                AppState.shared().put(MainWindow.LEFT_SHARES_KEY, (String) null);
            }
        });
    }

    /**
     * Angelo 28.11.2026: Die Kugel des Chats, am linken Rand auf der Knopfleiste abgelegt, fügt sich mit ihr zu einer
     * Leiste zum Umschalten. Von beiden Bereichen ist höchstens einer offen; waren beide offen, bleibt der obere.
     */
    @Test
    void aBallDroppedOnTheLeftRailJoinsItAndTheirAreasSwitch() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            String harvester = com.aresstack.spaceharvester.app.ui.perspective.Perspectives.HARVESTER;
            try {
                surface.setSize(1400, 820);
                window.chatOpen(true);
                layoutAll(surface);
                com.aresstack.spaceharvester.app.ui.controls.PearlString right = window.sidePearls();
                com.aresstack.spaceharvester.app.ui.controls.PearlString left = window.leftPearls();
                String chat = com.aresstack.spaceharvester.app.ui.content.ChatSidebar.TITLE;
                Component chatArea = find(surface,
                        com.aresstack.spaceharvester.app.ui.content.ChatSidebar.class).get(0);
                right.move(chat, left, 1);
                layoutAll(surface);
                layoutAll(surface);
                assertThat(window.leftStack().shown()).hasSize(2);

                // Auf der Leiste abgelegt: eine Leiste, der Explorer (oben) bleibt offen, der Chat geht zu.
                left.join(chat, com.aresstack.spaceharvester.app.ui.controls.PearlString.RAIL, true);
                layoutAll(surface);
                layoutAll(surface);
                assertThat(left.run(chat)).containsExactly(
                        com.aresstack.spaceharvester.app.ui.controls.PearlString.RAIL, chat);
                assertThat(window.chatOpen()).isFalse();
                assertThat(window.split().isLeftCollapsed()).isFalse();
                assertThat(window.leftStack().shown()).hasSize(1);
                Component ballView = window.chatToggle().getParent();
                Component rail = window.explorer().view;
                assertThat(SwingUtilities.convertPoint(ballView.getParent(), ballView.getLocation(), surface).y)
                        .as("ohne Abstand unter der Leiste")
                        .isEqualTo(SwingUtilities.convertPoint(rail.getParent(), rail.getLocation(), surface).y
                                + rail.getHeight());

                // Umschalten: Der Chat geht auf, der Explorer zu; die Leiste bleibt mit dem Chat offen.
                window.chatToggle().doClick();
                layoutAll(surface);
                layoutAll(surface);
                assertThat(window.chatOpen()).isTrue();
                assertThat(window.explorer().view.selected()).isNull();
                assertThat(window.leftStack().shown()).containsExactly(chatArea);
                assertThat(chatArea.getHeight()).isPositive();

                // Und zurück: Ein Symbol der Leiste gewählt, geht der Chat zu.
                window.explorer().view.button(window.explorer().view.names().get(0)).doClick();
                layoutAll(surface);
                layoutAll(surface);
                assertThat(window.chatOpen()).isFalse();
                assertThat(window.split().isLeftCollapsed()).isFalse();
                assertThat(window.leftStack().shown()).hasSize(1).doesNotContain(chatArea);
            } finally {
                window.perspectives().select(harvester);
                for (String tool : window.sidePearls().tools()) {
                    window.sidePearls().home(tool);
                }
                window.split().openLeft();
                window.chatOpen(true);
                window.chatOpen(false);
                AppState.shared().put(MainWindow.SEATS_KEY + "." + harvester, (String) null);
            }
        });
    }

    @Test
    void aBallMovedToTheLeftEdgeShowsItsAreaInTheLeftSidebarAndEachPerspectiveKeepsItsOwnArrangement()
            throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            String harvester = com.aresstack.spaceharvester.app.ui.perspective.Perspectives.HARVESTER;
            String deck = com.aresstack.spaceharvester.app.ui.perspective.Perspectives.COMMAND_DECK;
            try {
                surface.setSize(1400, 820);
                window.chatOpen(true);
                layoutAll(surface);
                com.aresstack.spaceharvester.app.ui.controls.PearlString right = window.sidePearls();
                com.aresstack.spaceharvester.app.ui.controls.PearlString left = window.leftPearls();
                String chat = com.aresstack.spaceharvester.app.ui.content.ChatSidebar.TITLE;
                Component chatArea = find(surface,
                        com.aresstack.spaceharvester.app.ui.content.ChatSidebar.class).get(0);
                int full = window.leftStack().getHeight();
                int leftBefore = window.split().getPreferredLeftWidth();
                assertThat(window.leftStack().shown()).hasSize(1);

                // Der offene Chat wandert an den linken Rand: Sein Bereich steht unter dem Explorer, rechts ist zu.
                right.move(chat, left, 1);
                layoutAll(surface);
                layoutAll(surface);
                assertThat(chatArea.getParent()).isSameAs(window.leftStack());
                assertThat(window.chatOpen()).isTrue();
                List<Component> shown = window.leftStack().shown();
                assertThat(shown).hasSize(2);
                assertThat(shown.get(1)).isSameAs(chatArea);
                assertThat(shown.get(0).getHeight() + shown.get(1).getHeight()
                        + com.aresstack.spaceharvester.app.ui.controls.AreaStack.GAP).isEqualTo(full);
                assertThat(window.chatSplit().getDividerSize()).as("rechts ist nichts mehr offen").isZero();
                assertThat(AppState.shared().get(MainWindow.PEARLS_KEY + "." + harvester)).isEqualTo("L=R,*0:1;R=");
                // Auch links hat der Chat seine Mindestbreite, sonst überlappen sich die Knöpfe neben „Senden“.
                assertThat(window.leftStack().getWidth()).isGreaterThanOrEqualTo(
                        com.aresstack.spaceharvester.app.ui.content.ChatSidebar.MIN_WIDTH);
                assertThat(window.leftStack().getMinimumSize().width).isEqualTo(
                        com.aresstack.spaceharvester.app.ui.content.ChatSidebar.MIN_WIDTH);
                // Die Kugel sitzt auf dem linken Trenner, neben ihrem Bereich.
                Component ballView = window.chatToggle().getParent();
                java.awt.Rectangle ballAt = SwingUtilities.convertRectangle(ballView.getParent(),
                        ballView.getBounds(), surface);
                java.awt.Rectangle lower = SwingUtilities.convertRectangle(window.leftStack(),
                        chatArea.getBounds(), surface);
                Component line = ((javax.swing.plaf.basic.BasicSplitPaneUI) window.split().getUI()).getDivider();
                java.awt.Rectangle lineAt = SwingUtilities.convertRectangle(line.getParent(), line.getBounds(),
                        surface);
                assertBeside(ballAt, lower);
                assertThat(ballAt.x + ballAt.width / 2).isEqualTo(lineAt.x + lineAt.width / 2);

                // Groß wird nur die rechte Leiste: Am linken Rand bietet der Bereich das nicht an.
                assertThat(((com.aresstack.spaceharvester.app.ui.content.ChatSidebar) chatArea).enlargeButton()
                        .isVisible()).isFalse();
                // Ein neues Fenster stellt die Anordnung samt Bereich wieder her, nicht nur die Kugel.
                MainWindow again = new MainWindow(context);
                JPanel againSurface = again.content(() -> { }, () -> { });
                againSurface.setSize(1400, 820);
                layoutAll(againSurface);
                assertThat(again.leftPearls().pearls()).containsExactly(chat);
                assertThat(again.leftStack().shown()).hasSize(2);
                assertThat(again.leftStack().shown().get(1))
                        .isInstanceOf(com.aresstack.spaceharvester.app.ui.content.ChatSidebar.class);

                // Der Explorer zugeklappt: Die Leiste bleibt für den Chat offen, er hat die ganze Höhe.
                window.split().collapseLeft();
                layoutAll(surface);
                assertThat(window.split().isLeftCollapsed()).isTrue();
                assertThat(window.leftStack().shown()).containsExactly(chatArea);
                assertThat(window.leftStack().getWidth()).isGreaterThan(0);
                assertThat(chatArea.getHeight()).isEqualTo(full);
                // Auch die Kugel zu: Jetzt ist die linke Leiste wirklich zu.
                window.chatToggle().doClick();
                layoutAll(surface);
                assertThat(window.chatOpen()).isFalse();
                assertThat(window.leftStack().getWidth()).isZero();
                // Ohne Gast gilt wieder die Breite von vorher, auch wenn die Leiste gerade zu ist.
                assertThat(window.split().getPreferredLeftWidth()).isEqualTo(leftBefore);
                window.chatToggle().doClick();
                window.split().openLeft();
                layoutAll(surface);
                assertThat(window.leftStack().shown()).hasSize(2);

                // Jede Perspektive hat ihre eigene Anordnung: Im Command Deck steht der Chat in seiner Leiste.
                window.perspectives().select(deck);
                layoutAll(surface);
                assertThat(right.pearls()).isEmpty();
                assertThat(left.pearls()).isEmpty();
                assertThat(right.pearl(chat)).isFalse();
                assertThat(chatArea.getParent()).isNotSameAs(window.leftStack());
                assertThat(((com.aresstack.spaceharvester.app.ui.content.ChatSidebar) chatArea).enlargeButton()
                        .isVisible()).as("rechts lässt sich der Bereich wieder groß stellen").isTrue();
                right.detach(chat, 0);
                assertThat(AppState.shared().get(MainWindow.PEARLS_KEY + "." + deck)).startsWith("L=;R=0:");
                assertThat(AppState.shared().get(MainWindow.PEARLS_KEY + "." + harvester))
                        .as("die andere Perspektive bleibt, wie sie war").startsWith("L=R,*0:");

                // Zurück im Space Harvester steht der Chat wieder links.
                window.perspectives().select(harvester);
                layoutAll(surface);
                assertThat(left.pearls()).containsExactly(chat);
                assertThat(chatArea.getParent()).isSameAs(window.leftStack());
            } finally {
                for (String perspective : List.of(deck, harvester)) {
                    window.perspectives().select(perspective);
                    for (String tool : window.sidePearls().tools()) {
                        window.sidePearls().home(tool);
                    }
                }
                window.split().openLeft();
                window.chatOpen(true);
                window.chatOpen(false);
            }
        });
    }

    @Test
    void aToolOfTheRightRailBecomesABallWithItsOwnAreaThatSharesTheHeight() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            try {
                surface.setSize(1400, 820);
                window.chatOpen(true);
                layoutAll(surface);
                com.aresstack.spaceharvester.app.ui.controls.PearlString dock = window.sidePearls();
                String chat = com.aresstack.spaceharvester.app.ui.content.ChatSidebar.TITLE;
                Component chatArea = find(window.sideStack(),
                        com.aresstack.spaceharvester.app.ui.content.ChatSidebar.class).get(0);
                int full = window.sideStack().getHeight();
                assertThat(chatArea.getHeight()).isEqualTo(full);

                // Der offene Chat wird zur Kugel: Sein Bereich bleibt offen, die Leiste zeigt keine Wahl mehr.
                dock.detach(chat, 1);
                layoutAll(surface);
                assertThat(window.chatOpen()).isTrue();
                assertThat(window.chatToggle().isSelected()).isTrue();
                assertThat(window.analysesToggle().isSelected()).isFalse();
                assertThat(window.jobsToggle().isSelected()).isFalse();
                assertThat(chatArea.getParent()).isSameAs(window.sideStack());
                assertThat(chatArea.getHeight()).as("allein hat er die ganze Höhe").isEqualTo(full);
                assertThat(window.chatSplit().getDividerSize())
                        .isEqualTo(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.THICKNESS);
                assertThat(AppState.shared().get(MainWindow.PEARLS_KEY + "." + com.aresstack.spaceharvester.app.ui.perspective.Perspectives.HARVESTER))
                        .isEqualTo("L=;R=R,0:1");

                // Die Leiste schaltet daneben weiter um: Analysen und Chat teilen sich die Höhe.
                window.analysesToggle().doClick();
                layoutAll(surface);
                assertThat(window.analysesOpen()).isTrue();
                assertThat(window.chatOpen()).isTrue();
                List<Component> shown = window.sideStack().shown();
                assertThat(shown).hasSize(2);
                assertThat(shown.get(1)).isSameAs(chatArea);
                assertThat(shown.get(0).getHeight()).isCloseTo(shown.get(1).getHeight(),
                        org.assertj.core.data.Offset.offset(1));
                assertThat(shown.get(0).getHeight() + shown.get(1).getHeight()
                        + com.aresstack.spaceharvester.app.ui.controls.AreaStack.GAP).isEqualTo(full);
                // Jede Gruppe sitzt auf dem Trenner neben ihrem eigenen Bereich: die verschmolzene Leiste (Analysen
                // und Aufträge) am oberen, die Kugel des Chats am unteren. Zwei Gruppen, zwei Bereiche, ein Trenner.
                // Eine feste Höhe gibt es nicht (Angelo 28.11.2026): Nur die Reihenfolge zählt.
                layoutAll(surface);
                layoutAll(surface);
                java.awt.Rectangle railAt = SwingUtilities.convertRectangle(window.sideSwitch().getParent(),
                        window.sideSwitch().getBounds(), surface);
                Component ballView = window.chatToggle().getParent();
                java.awt.Rectangle ballAt = SwingUtilities.convertRectangle(ballView.getParent(),
                        ballView.getBounds(), surface);
                java.awt.Rectangle upper = SwingUtilities.convertRectangle(window.sideStack(),
                        shown.get(0).getBounds(), surface);
                java.awt.Rectangle lower = SwingUtilities.convertRectangle(window.sideStack(),
                        shown.get(1).getBounds(), surface);
                assertBeside(railAt, upper);
                assertBeside(ballAt, lower);
                assertThat(((com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle) window.sideSwitch())
                        .names()).as("die übrigen Symbole bleiben eine verschmolzene Leiste").hasSize(2);
                Component line = ((javax.swing.plaf.basic.BasicSplitPaneUI) window.chatSplit().getUI()).getDivider();
                java.awt.Rectangle lineAt = SwingUtilities.convertRectangle(line.getParent(), line.getBounds(),
                        surface);
                assertThat(railAt.x + railAt.width / 2).isEqualTo(lineAt.x + lineAt.width / 2);
                assertThat(ballAt.x + ballAt.width / 2).isEqualTo(lineAt.x + lineAt.width / 2);
                assertThat(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.gaps(window.chatSplit()))
                        .as("die Linie ruht hinter Leiste und Kugel").hasSize(2);

                // Die Kugel über die Leiste geschoben: Die Bereiche tauschen die Plätze, die Größen bleiben.
                dock.order(chat, 0);
                layoutAll(surface);
                layoutAll(surface);
                assertThat(window.sideStack().shown().get(0)).isSameAs(chatArea);
                assertThat(chatArea.getY()).isZero();
                ballView = window.chatToggle().getParent();
                ballAt = SwingUtilities.convertRectangle(ballView.getParent(), ballView.getBounds(), surface);
                // Die Kugel sitzt jetzt oben, neben ihrem Bereich.
                assertBeside(ballAt, upper);
                dock.order(chat, 1);
                layoutAll(surface);

                // Am waagerechten Trenner gezogen: Die Höhen ändern sich, der Trenner schiebt die Kugel wie einen
                // Schieber mit, und die Anteile sind gemerkt.
                ballView = window.chatToggle().getParent();
                ballAt = SwingUtilities.convertRectangle(ballView.getParent(), ballView.getBounds(), surface);
                lower = SwingUtilities.convertRectangle(window.sideStack(),
                        window.sideStack().shown().get(1).getBounds(), surface);
                // So weit, dass der Trenner an der Kugel vorbeigeht.
                int past = ballAt.y + ballAt.height - lower.y + 40;
                window.sideStack().pull(1, past);
                layoutAll(surface);
                layoutAll(surface);
                shown = window.sideStack().shown();
                assertThat(shown.get(0).getHeight() - shown.get(1).getHeight()).isCloseTo(2 * past,
                        org.assertj.core.data.Offset.offset(1));
                ballView = window.chatToggle().getParent();
                ballAt = SwingUtilities.convertRectangle(ballView.getParent(), ballView.getBounds(), surface);
                lower = SwingUtilities.convertRectangle(window.sideStack(), shown.get(1).getBounds(), surface);
                assertThat(ballAt.y).as("der Trenner hat die Kugel mitgenommen: Sie klebt an ihm")
                        .isCloseTo(lower.y, org.assertj.core.data.Offset.offset(1));
                assertThat(AppState.shared().get(MainWindow.SIDE_SHARES_KEY)).isNotBlank();
                int pushed = ballAt.y;
                window.sideStack().pull(1, -past);
                layoutAll(surface);
                layoutAll(surface);
                ballAt = SwingUtilities.convertRectangle(ballView.getParent(), ballView.getBounds(), surface);
                assertThat(ballAt.y).as("geht der Trenner zurück, bleibt die Kugel, wo sie ist").isEqualTo(pushed);
                window.analysesToggle().doClick();
                window.jobsToggle().doClick();
                layoutAll(surface);
                assertThat(window.analysesOpen()).as("in der Leiste ist höchstens eines offen").isFalse();
                assertThat(window.jobsOpen()).isTrue();
                assertThat(window.chatOpen()).isTrue();

                // Die Kugel schließt nur ihren Bereich; mit der Leiste zusammen ist dann alles zu.
                window.chatToggle().doClick();
                layoutAll(surface);
                assertThat(window.chatOpen()).isFalse();
                assertThat(window.jobsOpen()).isTrue();
                assertThat(window.sideStack().shown()).hasSize(1);
                window.jobsToggle().doClick();
                layoutAll(surface);
                assertThat(window.chatSplit().getDividerSize()).as("alles zu: kein Trenner").isZero();
                assertThat(window.sideStack().getWidth()).isZero();
                window.chatOpen(true);
                layoutAll(surface);
                assertThat(window.chatOpen()).as("Strg+J öffnet auch den Chat als Kugel").isTrue();
                assertThat(window.sideStack().getWidth()).isGreaterThan(0);

                // Zurück in die Leiste: Der offene Chat ist wieder ihre Wahl.
                dock.attach(chat, 0);
                layoutAll(surface);
                assertThat(dock.pearls()).isEmpty();
                assertThat(window.chatOpen()).isTrue();
                assertThat(window.chatToggle().isSelected()).isTrue();
                assertThat(chatArea.getParent()).isNotSameAs(window.sideStack());
                assertThat(chatArea.getHeight()).isEqualTo(full);
                assertThat(AppState.shared().get(MainWindow.PEARLS_KEY + "." + com.aresstack.spaceharvester.app.ui.perspective.Perspectives.HARVESTER))
                        .isEqualTo("L=;R=");
            } finally {
                // Der Bedienzustand liegt in den Benutzer-Einstellungen: andere Tests starten ohne Kugeln, Chat zu.
                for (String tool : window.sidePearls().tools()) {
                    window.sidePearls().home(tool);
                }
                window.chatOpen(true);
                window.chatOpen(false);
                AppState.shared().put(MainWindow.SIDE_SHARES_KEY, "");
            }
        });
    }

    @Test
    void theChatIsASidebarNextToTheWorkAreaThatTheButtonTopRightOpensAndCloses() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            try {
                surface.setSize(1400, 820);
                window.chatOpen(false);
                layoutAll(surface);
                javax.swing.JSplitPane chatSplit = window.chatSplit();
                // Rechts steht der Stapel aus Chat und Aufträgen; hier zählt die Chat-Leiste darin.
                Component sideDeck = chatSplit.getRightComponent();
                Component sidebar = find((java.awt.Container) sideDeck,
                        com.aresstack.spaceharvester.app.ui.content.ChatSidebar.class).get(0);
                assertThat(SwingUtilities.isDescendingFrom(window.deck(), chatSplit.getLeftComponent())).isTrue();
                assertThat(window.split().getRightComponent()).isSameAs(chatSplit);
                // Zu: kein Platz für die Leiste und kein Trenner; der Knopf ist hell.
                assertThat(window.chatToggle().isSelected()).isFalse();
                assertThat(window.chatToggle().getToolTipText()).isEqualTo(MainWindow.CHAT_TOOLTIP);
                assertThat(sidebar.getWidth()).isZero();
                assertThat(chatSplit.getDividerSize()).as("zugeklappt ohne Trenner").isZero();
                assertThat(((java.awt.Container) sidebar).getComponents())
                        .as("zugeklappt ist nichts aus der Leiste erreichbar").noneMatch(Component::isVisible);

                window.chatToggle().doClick();
                layoutAll(surface);
                assertThat(window.chatOpen()).isTrue();
                assertThat(window.chatToggle().isSelected()).isTrue();
                assertThat(sidebar.getWidth())
                        .isGreaterThanOrEqualTo(com.aresstack.spaceharvester.app.ui.content.ChatSidebar.MIN_WIDTH);
                assertThat(chatSplit.getLeftComponent().getWidth()).as("die Arbeitsfläche behält ihre Mindestbreite")
                        .isGreaterThanOrEqualTo(320);
                assertThat(chatSplit.getDividerSize())
                        .isEqualTo(com.aresstack.spaceharvester.app.ui.controls.ComicDivider.THICKNESS);
                // Die Leiste bleibt in jedem Bereich stehen.
                int width = sidebar.getWidth();
                for (AppContext.Section section : AppContext.Section.values()) {
                    window.show(section);
                    layoutAll(surface);
                    assertThat(sideDeck.getWidth()).as(section.name()).isEqualTo(width);
                }
                // „Aufträge“ hat die Leiste auf die Aufträge umgeschaltet, die Mitte blieb; der Chat-Knopf holt den
                // Chat zurück, ein zweiter Klick auf den aktiven Knopf klappt zu.
                assertThat(window.jobsOpen()).isTrue();
                assertThat(window.chatOpen()).isFalse();
                assertThat(window.chatToggle().isSelected()).isFalse();
                assertThat(window.current()).isNotEqualTo(AppContext.Section.ACTIVITIES);
                assertThat(WindowSizes.recallInt(MainWindow.SIDE_JOBS_KEY, -1)).isEqualTo(1);
                // Strg+F sucht groß gezeigt in den Aufträgen, sonst (Fokus in der Mitte) in der Mitte.
                assertThat(window.findTarget()).isSameAs(window.findBar());
                window.chatLarge(true);
                assertThat(window.findTarget()).isSameAs(window.activities().findBar());
                window.chatLarge(false);
                window.jobsOpen(false);
                assertThat(window.jobsOpen()).isFalse();
                assertThat(window.findTarget()).isSameAs(window.findBar());
                window.jobsOpen(true);
                window.chatToggle().doClick();
                layoutAll(surface);
                assertThat(window.chatOpen()).isTrue();
                assertThat(window.jobsOpen()).isFalse();
                assertThat(sidebar.getWidth()).isEqualTo(width);
                // Ziehen am Teiler ändert die Breite, sie wird gemerkt und nach Zu/Auf wiederhergestellt.
                chatSplit.setDividerLocation(chatSplit.getDividerLocation() - 60);
                layoutAll(surface);
                assertThat(sidebar.getWidth()).isEqualTo(width + 60);
                assertThat(WindowSizes.recallInt(MainWindow.CHAT_WIDTH_KEY, -1)).isEqualTo(width + 60);
                assertThat(WindowSizes.recallInt(MainWindow.CHAT_OPEN_KEY, -1)).isEqualTo(1);
                ((javax.swing.JMenuItem) ((com.aresstack.spaceharvester.app.ui.content.ChatSidebar) sidebar).moreMenu()
                        .getComponent(0)).doClick(0);
                layoutAll(surface);
                assertThat(window.chatOpen()).isFalse();
                assertThat(window.chatToggle().isSelected()).isFalse();
                assertThat(sidebar.getWidth()).isZero();
                // Strg+J klappt wieder auf, mit der gemerkten Breite.
                surface.getActionMap().get("chat").actionPerformed(null);
                layoutAll(surface);
                assertThat(window.chatOpen()).isTrue();
                assertThat(sidebar.getWidth()).isEqualTo(width + 60);
                assertThat(surface.getInputMap(javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW).get(
                        javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_J,
                                java.awt.event.InputEvent.CTRL_DOWN_MASK))).isEqualTo("chat");
                // „Groß anzeigen“: die Leiste nimmt die ganze Arbeitsfläche, der Explorer bleibt; derselbe Knopf und Esc
                // stellen die vorige Breite wieder her.
                com.aresstack.spaceharvester.app.ui.content.ChatSidebar bar =
                        (com.aresstack.spaceharvester.app.ui.content.ChatSidebar) sidebar;
                assertThat(bar.enlargeButton().getToolTipText())
                        .isEqualTo(com.aresstack.spaceharvester.app.ui.content.ChatSidebar.ENLARGE);
                bar.enlargeButton().doClick();
                layoutAll(surface);
                assertThat(window.chatLarge()).isTrue();
                assertThat(chatSplit.getLeftComponent().isVisible()).isFalse();
                assertThat(sidebar.getWidth()).isEqualTo(chatSplit.getWidth());
                assertThat(window.split().isLeftCollapsed()).as("der Explorer bleibt").isFalse();
                assertThat(bar.enlargeButton().getToolTipText())
                        .isEqualTo(com.aresstack.spaceharvester.app.ui.content.ChatSidebar.SHRINK);
                assertThat(WindowSizes.recallInt(MainWindow.CHAT_LARGE_KEY, -1)).isEqualTo(1);
                surface.getActionMap().get("chat-shrink").actionPerformed(null);
                layoutAll(surface);
                assertThat(window.chatLarge()).isFalse();
                assertThat(chatSplit.getLeftComponent().isVisible()).isTrue();
                assertThat(sidebar.getWidth()).isEqualTo(width + 60);
                assertThat(WindowSizes.recallInt(MainWindow.CHAT_WIDTH_KEY, -1)).isEqualTo(width + 60);
                assertThat(surface.getInputMap(javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW).get(
                        javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0)))
                        .as("Esc gilt im ganzen Fenster, auch mit Fokus im Explorer").isEqualTo("chat-shrink");
                // Wer einen Bereich aufruft, sieht ihn: aus groß wird wieder die Leiste. Die Auswahl im Explorer
                // (openSource) lässt sie groß.
                bar.enlargeButton().doClick();
                window.openSource("gibt-es-nicht", "Quelle");
                assertThat(window.chatLarge()).isTrue();
                window.show(AppContext.Section.SETTINGS);
                layoutAll(surface);
                assertThat(window.chatLarge()).isFalse();
                assertThat(chatSplit.getLeftComponent().isVisible()).isTrue();
                assertThat(sidebar.getWidth()).isEqualTo(width + 60);
                // Esc tut in der Leiste nichts; zugeklappt und wieder auf bleibt „groß“ gemerkt.
                surface.getActionMap().get("chat-shrink").actionPerformed(null);
                assertThat(window.chatOpen()).isTrue();
                bar.enlargeButton().doClick();
                window.chatOpen(false);
                layoutAll(surface);
                assertThat(chatSplit.getLeftComponent().isVisible()).as("zugeklappt ist die Arbeitsfläche da").isTrue();
                assertThat(sidebar.getWidth()).isZero();
                window.chatOpen(true);
                layoutAll(surface);
                assertThat(sidebar.getWidth()).isEqualTo(chatSplit.getWidth());
                // Eine Antwort bei offener Leiste ist gelesen; bei zugeklappter trägt der Knopf einen Punkt, bis die
                // Leiste aufgeht.
                javax.swing.Icon plain = window.chatToggle().getIcon();
                window.chatAnswered();
                assertThat(window.chatUnread()).isFalse();
                assertThat(window.chatToggle().getIcon()).isSameAs(plain);
                window.chatOpen(false);
                window.chatAnswered();
                assertThat(window.chatUnread()).isTrue();
                assertThat(window.chatToggle().getIcon()).isNotSameAs(plain);
                assertThat(window.chatToggle().getToolTipText()).isEqualTo(MainWindow.CHAT_UNREAD_TOOLTIP);
                window.chatToggle().doClick();
                assertThat(window.chatUnread()).isFalse();
                assertThat(window.chatToggle().getToolTipText()).isEqualTo(MainWindow.CHAT_TOOLTIP);
            } finally {
                // Der Bedienzustand liegt in den Benutzer-Einstellungen: andere Tests starten wieder mit dem Standard.
                window.chatLarge(false);
                window.chatOpen(false);
                WindowSizes.rememberInt(MainWindow.CHAT_WIDTH_KEY,
                        com.aresstack.spaceharvester.app.ui.content.ChatSidebar.DEFAULT_WIDTH);
            }
        });
    }

    /**
     * Angelo 28.11.2026: Zugeklappt sitzen die Knopfleiste und jede Kugel auf genau der Höhe, auf der sie aufgeklappt
     * sitzen, nur eben am Fensterrand; links wie rechts, auch eine Kugel, deren Bereich zu ist.
     */
    @Test
    void collapsedRailsAndBallsKeepTheHeightTheyHaveWhenOpen() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            try {
                surface.setSize(1400, 820);
                for (int pass = 0; pass < 3; pass++) {
                    layoutAll(surface);
                }
                int frame = com.aresstack.spaceharvester.app.ui.controls.EdgeOverlay.FRAME_LINE;
                // Links: die Knopfleiste des Explorers.
                Component leftRail = window.explorer().view;
                java.awt.Rectangle leftOpen = SwingUtilities.convertRectangle(leftRail.getParent(),
                        leftRail.getBounds(), surface);
                window.toggleDrawer();
                for (int pass = 0; pass < 3; pass++) {
                    layoutAll(surface);
                }
                assertThat(window.split().isLeftCollapsed()).isTrue();
                java.awt.Rectangle leftShut = SwingUtilities.convertRectangle(leftRail.getParent(),
                        leftRail.getBounds(), surface);
                assertThat(leftShut.y).as("links zugeklappt auf derselben Höhe").isEqualTo(leftOpen.y);
                assertThat(leftShut.x).as("am linken Fensterrand").isLessThanOrEqualTo(frame + 1);
                window.toggleDrawer();

                // Rechts: Leiste (Analysen offen) oben, die Kugel des Chats mit offenem Bereich unten.
                window.chatOpen(true);
                window.sidePearls().detach(com.aresstack.spaceharvester.app.ui.content.ChatSidebar.TITLE, 1);
                window.analysesToggle().doClick();
                for (int pass = 0; pass < 3; pass++) {
                    layoutAll(surface);
                }
                Component rail = window.sideSwitch();
                Component ball = window.chatToggle().getParent();
                int railOpen = SwingUtilities.convertRectangle(rail.getParent(), rail.getBounds(), surface).y;
                int ballOpen = SwingUtilities.convertRectangle(ball.getParent(), ball.getBounds(), surface).y;
                assertThat(ballOpen).isGreaterThan(railOpen + rail.getHeight());

                // Nur der Bereich der Kugel zu: Sie bleibt, wo sie saß, und rückt nicht nach oben.
                window.chatToggle().doClick();
                for (int pass = 0; pass < 3; pass++) {
                    layoutAll(surface);
                }
                ball = window.chatToggle().getParent();
                assertThat(SwingUtilities.convertRectangle(ball.getParent(), ball.getBounds(), surface).y)
                        .as("eine Kugel mit geschlossenem Bereich bleibt auf ihrer Höhe").isEqualTo(ballOpen);
                window.chatToggle().doClick();
                for (int pass = 0; pass < 3; pass++) {
                    layoutAll(surface);
                }

                // Alles zu: Leiste und Kugel stehen am rechten Fensterrand, jede auf ihrer Höhe.
                window.chatToggle().doClick();
                window.analysesToggle().doClick();
                for (int pass = 0; pass < 3; pass++) {
                    layoutAll(surface);
                }
                assertThat(window.rightRail().onDivider()).isFalse();
                ball = window.chatToggle().getParent();
                java.awt.Rectangle railShut = SwingUtilities.convertRectangle(rail.getParent(), rail.getBounds(),
                        surface);
                java.awt.Rectangle ballShut = SwingUtilities.convertRectangle(ball.getParent(), ball.getBounds(),
                        surface);
                assertThat(railShut.y).as("rechts zugeklappt auf derselben Höhe").isEqualTo(railOpen);
                assertThat(ballShut.y).isEqualTo(ballOpen);
                assertThat(railShut.x + railShut.width).as("am rechten Fensterrand")
                        .isEqualTo(surface.getWidth() - frame);

                // Auch beim Start mit zugeklappten Leisten: Die Höhen sind gemerkt, nichts wird gleichmäßig verteilt.
                window.toggleDrawer();
                MainWindow again = new MainWindow(context);
                JPanel againSurface = again.content(() -> { }, () -> { });
                againSurface.setSize(1400, 820);
                for (int pass = 0; pass < 3; pass++) {
                    layoutAll(againSurface);
                }
                assertThat(again.split().isLeftCollapsed()).isTrue();
                assertThat(again.rightRail().onDivider()).isFalse();
                Component againRail = again.sideSwitch();
                Component againBall = again.chatToggle().getParent();
                Component againLeft = again.explorer().view;
                assertThat(againBall).isNotSameAs(againRail);
                assertThat(SwingUtilities.convertRectangle(againRail.getParent(), againRail.getBounds(),
                        againSurface).y).as("Start zugeklappt: Leiste rechts").isEqualTo(railOpen);
                assertThat(SwingUtilities.convertRectangle(againBall.getParent(), againBall.getBounds(),
                        againSurface).y).as("Start zugeklappt: Kugel rechts").isEqualTo(ballOpen);
                assertThat(SwingUtilities.convertRectangle(againLeft.getParent(), againLeft.getBounds(),
                        againSurface).y).as("Start zugeklappt: Leiste links").isEqualTo(leftOpen.y);
            } finally {
                for (String tool : window.sidePearls().tools()) {
                    window.sidePearls().home(tool);
                }
                if (window.split().isLeftCollapsed()) {
                    window.toggleDrawer();
                }
                window.chatOpen(true);
                window.chatOpen(false);
                AppState.shared().put(MainWindow.SIDE_SHARES_KEY, "");
                AppState.shared().put(MainWindow.SEATS_KEY + "."
                        + com.aresstack.spaceharvester.app.ui.perspective.Perspectives.HARVESTER, "");
            }
        });
    }

    /** Zugeklappt bleibt ein schmaler Teiler: derselbe Doppelklick klappt den Drawer wieder auf. */
    @Test
    void aCollapsedDrawerKeepsAThinDividerToReopenIt() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            window.content(() -> { }, () -> { });
            window.toggleDrawer();
            assertThat(window.split().isLeftCollapsed()).isTrue();
            assertThat(window.split().getDividerSize()).as("zugeklappt ohne Trenner").isZero();
            window.toggleDrawer();
            assertThat(window.split().isLeftCollapsed()).isFalse();
            assertThat(window.split().getDividerSize()).isGreaterThan(0);
        });
    }

    @Test
    void theSearchShowsItsStateInTheStatusLineAndHasNoOwnActionRow() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            window.content(() -> { }, () -> { });
            window.show(AppContext.Section.SEARCH);
            SearchView search = window.searchView();
            assertThat(search.actions()).isNull();
            assertThat(SwingUtilities.isDescendingFrom(search.statusInfo(), window.statusLine())).isTrue();
            assertThat(search.statusInfo().getParent().isVisible()).isTrue();
            window.show(AppContext.Section.SETTINGS);
            assertThat(search.statusInfo().getParent().isVisible()).isFalse();
        });
    }

    @Test
    void theHeadBarsOfLeftMiddleAndRightEndOnOneLine() throws Exception {
        // Angelo 27.11.2026: Die Kopfleisten links, in der Mitte und rechts sind gleich hoch, die Linie darunter läuft
        // auf einer Höhe durch. Alle sind dieselbe Klasse (HeadBar), die die Höhe allein festlegt.
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            surface.setSize(1400, 820);
            for (AppContext.Section section : List.of(AppContext.Section.SEARCH, AppContext.Section.CONTENT)) {
                window.show(section);
                for (Runnable side : List.<Runnable>of(() -> window.chatOpen(true), () -> window.jobsOpen(true),
                        () -> window.analysesOpen(true))) {
                    side.run();
                    layout(surface);
                    layout(surface);
                    List<com.aresstack.spaceharvester.app.ui.controls.HeadBar> bars = find(surface,
                            com.aresstack.spaceharvester.app.ui.controls.HeadBar.class).stream()
                            .filter(MainWindowTest::shownInTree).toList();
                    assertThat(bars).as("links, Mitte, rechts in %s", section).hasSizeGreaterThanOrEqualTo(3);
                    assertThat(bars).allSatisfy(bar -> {
                        assertThat(bar.getHeight())
                                .isEqualTo(com.aresstack.spaceharvester.app.ui.controls.HeadBar.HEIGHT);
                        assertThat(SwingUtilities.convertPoint(bar, 0, bar.getHeight(), surface).y)
                                .isEqualTo(SwingUtilities.convertPoint(bars.get(0), 0, bars.get(0).getHeight(),
                                        surface).y);
                    });
                }
            }
            window.chatOpen(true);
            window.chatOpen(false);
        });
    }

    /**
     * Angelo 27.11.2026: Das „?“ der Seitenansicht steht unten rechts in der Ecke der Werkzeugleiste, wie die Lupe links
     * fest an der Leiste und auch bei aufgeklappter Suche; an seiner früheren Stelle im Kopf steht „Seite neu laden“.
     */
    @Test
    void theHelpSitsInTheFootCornerAndTheHeadReloadsThePage() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            surface.setSize(1280, 820);
            window.show(AppContext.Section.CONTENT);
            layoutAll(surface);
            FindBar bar = window.findBar();
            assertThat(bar.helpArea().getComponentCount()).isEqualTo(1);
            javax.swing.JComponent row = (javax.swing.JComponent) bar.helpArea().getComponent(0);
            List<com.aresstack.spaceharvester.app.ui.controls.HelpButton> helps =
                    find(row, com.aresstack.spaceharvester.app.ui.controls.HelpButton.class);
            assertThat(helps).isNotEmpty();
            // Jeder Reiter der Seitenansicht hat sein „?“: genau eines ist zu sehen, auch ohne geöffnete Seite.
            for (String tab : List.of("Leseansicht", "Podcast-Ansicht", "Anhänge", "Info", "Export")) {
                find(surface, AbstractButton.class).stream().filter(button -> tab.equals(button.getToolTipText())
                        || tab.equals(button.getText())).findFirst().ifPresent(AbstractButton::doClick);
                assertThat(helps.stream().filter(java.awt.Component::isVisible).count()).as(tab).isEqualTo(1);
            }
            // Ohne Hilfe zur gezeigten Ansicht nimmt die Ecke keinen Platz.
            helps.forEach(help -> help.setVisible(false));
            layoutAll(surface);
            assertThat(bar.helpArea().getWidth()).isZero();
            helps.get(helps.size() - 1).setVisible(true);
            layoutAll(surface);
            assertThat(bar.helpArea().getWidth()).isPositive();
            assertThat(bar.helpArea().getX() + bar.helpArea().getWidth())
                    .isEqualTo(bar.getWidth() - bar.getInsets().right);
            assertThat(bar.findButton().getX()).isEqualTo(bar.getInsets().left);
            bar.focus();
            layoutAll(surface);
            assertThat(bar.helpArea().isVisible()).isTrue();
            assertThat(bar.searchArea().getX() + bar.searchArea().getWidth())
                    .isLessThanOrEqualTo(bar.helpArea().getX());
            bar.close();

            List<AbstractButton> reload = find(surface, AbstractButton.class).stream()
                    .filter(button -> "Seite neu laden".equals(button.getToolTipText())).toList();
            assertThat(reload).hasSize(1);
            assertThat(SwingUtilities.isDescendingFrom(reload.get(0), bar)).isFalse();
            assertThat(SwingUtilities.isDescendingFrom(reload.get(0), window.stage())).isTrue();
            assertThat(SwingUtilities.convertPoint(reload.get(0).getParent(), reload.get(0).getLocation(), surface).y)
                    .as("im Kopf der Mitte").isLessThan(surface.getHeight() / 4);
        });
    }

    /** Ob das Bauteil und alle seine Vorfahren sichtbar sind und es eine Fläche hat (ohne Fenster gemessen). */
    private static boolean shownInTree(java.awt.Component component) {
        for (java.awt.Component up = component; up != null; up = up.getParent()) {
            if (!up.isVisible()) {
                return false;
            }
        }
        return component.getWidth() > 0 && component.getHeight() > 0;
    }

    @Test
    void aSecondClickDeselectsTheShownButtonAndTheMiddleShowsTheSearch() throws Exception {
        // Angelo 27.11.2026: kein Lupen-Reiter mehr. Ein zweiter Klick auf den gezeigten Knopf (Reiter der Mitte oder
        // Bereich wie die Einstellungen) wählt ihn ab, dann zeigt die Mitte die Suche; Enter im Suchfeld ebenso.
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            List<AbstractButton> buttons = find(surface, AbstractButton.class);
            AbstractButton reading = named(buttons, "Leseansicht");
            AbstractButton export = named(buttons, "Export");
            AbstractButton settings = named(buttons, "Einstellungen");
            AbstractButton sources = named(buttons, "Wissensquellen verwalten");

            // Einen leeren Suchreiter gibt es nicht (ADR 0053 §4): Erst eine Suche öffnet ihren Reiter.
            window.search("betrieb");
            reading.doClick();
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);
            assertThat(reading.isSelected()).isTrue();
            reading.doClick();
            assertThat(window.current()).as("zweiter Klick wählt ab").isEqualTo(AppContext.Section.SEARCH);
            assertThat(List.of(reading, export, settings, sources)).noneMatch(AbstractButton::isSelected);
            reading.doClick();
            assertThat(window.current()).as("dritter Klick wählt wieder").isEqualTo(AppContext.Section.CONTENT);
            export.doClick();
            assertThat(window.current()).as("ein anderer Reiter schaltet um").isEqualTo(AppContext.Section.CONTENT);
            assertThat(export.isSelected()).isTrue();

            settings.doClick();
            assertThat(window.current()).isEqualTo(AppContext.Section.SETTINGS);
            assertThat(export.isSelected()).isFalse();
            export.doClick();
            assertThat(window.current()).as("aus einem anderen Bereich wählt der Klick den Reiter, er wählt nicht ab")
                    .isEqualTo(AppContext.Section.CONTENT);
            settings.doClick();
            settings.doClick();
            assertThat(window.current()).as("die Einstellungen lassen sich abwählen")
                    .isEqualTo(AppContext.Section.SEARCH);
            assertThat(settings.isSelected()).isFalse();
            sources.doClick();
            assertThat(window.current()).isEqualTo(AppContext.Section.SOURCES);
            sources.doClick();
            assertThat(window.current()).isEqualTo(AppContext.Section.SEARCH);
            assertThat(sources.isSelected()).isFalse();

            settings.doClick();
            window.search("betrieb");
            assertThat(window.current()).as("Enter im Suchfeld wählt die Mitte ab")
                    .isEqualTo(AppContext.Section.SEARCH);
            assertThat(List.of(reading, export, settings, sources)).noneMatch(AbstractButton::isSelected);
        });
    }

    private static AbstractButton named(List<AbstractButton> buttons, String name) {
        return buttons.stream().filter(button -> name.equals(button.getAccessibleContext().getAccessibleName()))
                .findFirst().orElseThrow();
    }

    @Test
    void theSearchTabByHandClearsTheSelectionAndLeavingItSelectsNothing() throws Exception {
        // Angelo 24.11.2026: Die Suche von Hand (heute Strg+Zahl oder Abwählen) hebt die Auswahl auf, die Suche in der
        // Titelleiste nicht. Angelo 03.12.2026: Wer die Suche ohne Auswahl in die Leseansicht verlässt, bekommt nicht
        // plötzlich alle Wissensquellen gewählt; „Wissensquellen“ wählt nur ein Klick.
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        boolean[] global = new boolean[5];
        Object[] selection = new Object[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            window.content(() -> { }, () -> { });
            window.explorer().selectAll();
            global[0] = window.explorer().allSelected();
            window.openSearchTab();
            global[1] = window.explorer().allSelected();
            window.show(AppContext.Section.CONTENT);
            global[2] = window.explorer().allSelected();
            selection[0] = window.explorer().selection();
            window.explorer().selectAll();
            window.search("betrieb");
            global[3] = window.explorer().allSelected();
            window.openSearchTab();
            global[4] = window.explorer().allSelected();
        });
        assertThat(global).containsExactly(true, false, false, true, false);
        assertThat(selection[0]).as("ohne Auswahl in die Leseansicht").isNull();
    }

    /**
     * ADR 0053 §4: Suchen sind Reiter der Leseansicht. Jede Kopplung an „Suche ist vorn“ hängt am vorderen Suchreiter:
     * Bereich, Auswahl links als Filter, Treffer öffnen in einem Seitenreiter, der Suchreiter bleibt stehen.
     */
    @Test
    void theSearchCouplingsFollowTheSearchTabInFrontOfTheReader() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("alpha.md"), "# Alpha\n\nText.\n");
        Files.writeString(files.resolve("beta.md"), "# Beta\n\nText.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        String space = context.runtime().workspace().spaces("handbuch").get(0).key();
        List<String> pages = context.runtime().workspace().liveMetadata("handbuch", space, null, 10).entries().stream()
                .map(entry -> entry.page().pageId()).toList();
        // Bilder für den UX-Strang (ADR 0053 §6 Punkt 7), nur mit SCREENSHOTS_DIR.
        String shots = System.getenv("SCREENSHOTS_DIR");
        Object[] built = new Object[2];
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            surface.setSize(1280, 820);
            com.aresstack.spaceharvester.app.ui.content.ContentView content = window.contentView();
            // Einen leeren Suchreiter gibt es nicht: Ohne Suche bleibt „Suche“ in der Seitenansicht (Fokus ins Suchfeld).
            window.show(AppContext.Section.SEARCH);
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);
            assertThat(content.searchTabInFront()).isFalse();
            window.openPage("handbuch", pages.get(0));
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);

            // Eine Suche öffnet ihren Reiter vorn in der Leseansicht; die Trefferliste steht in deren Mitte.
            window.search("Alpha");
            assertThat(window.current()).isEqualTo(AppContext.Section.SEARCH);
            assertThat(content.searchTabInFront()).isTrue();
            assertThat(SwingUtilities.isDescendingFrom(window.searchView().component(), content.component())).isTrue();
            assertThat(window.treeFiltersSearch()).as("die Auswahl links filtert die Suche").isTrue();
            window.openFromTree("handbuch", pages.get(1));
            assertThat(window.current()).as("ein Klick im Baum lässt die Suche stehen")
                    .isEqualTo(AppContext.Section.SEARCH);

            // Ein Treffer öffnet in einem Seitenreiter; der Suchreiter bleibt.
            window.openPage("handbuch", pages.get(1));
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);
            assertThat(content.searchTabInFront()).isFalse();
            assertThat(window.treeFiltersSearch()).isFalse();
            assertThat(window.searchView().queryText()).as("die Suche läuft im Hintergrund weiter").isEqualTo("Alpha");

            // „Suche“ holt den Suchreiter zurück, ohne neu zu suchen; die Leseansicht verlässt ihn wieder.
            window.show(AppContext.Section.SEARCH);
            assertThat(content.searchTabInFront()).isTrue();
            assertThat(window.searchView().queryText()).isEqualTo("Alpha");
            window.show(AppContext.Section.CONTENT);
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);
            assertThat(content.searchTabInFront()).isFalse();

            // Ein Seitenlink aus den Einstellungen heraus, während ein Suchreiter vorn steht: die Seitenansicht kommt.
            window.show(AppContext.Section.SEARCH);
            window.show(AppContext.Section.SETTINGS);
            window.openPage("handbuch", pages.get(0));
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);
            assertThat(content.searchTabInFront()).isFalse();
            built[0] = window;
            built[1] = surface;
        });
        if (shots == null || shots.isBlank()) {
            return;
        }
        // Erst wenn Seite und Treffer geladen sind: nur die Meldung der Suche in der Statuszeile.
        MainWindow window = (MainWindow) built[0];
        JPanel surface = (JPanel) built[1];
        Thread.sleep(3000);
        SwingUtilities.invokeAndWait(() -> window.search("Beta"));
        for (int i = 0; i < 100; i++) {
            boolean[] busy = new boolean[1];
            SwingUtilities.invokeAndWait(() -> busy[0] = window.searchView().overlay.isBusy());
            if (!busy[0]) {
                break;
            }
            Thread.sleep(100);
        }
        Thread.sleep(1000);
        SwingUtilities.invokeAndWait(() -> {
            layoutAll(surface);
            Screenshots.write(surface, Path.of(shots, "suchreiter-vorn.png"));
            window.show(AppContext.Section.CONTENT);
            layoutAll(surface);
            Screenshots.write(surface, Path.of(shots, "seitenreiter-neben-suchreitern.png"));
        });
    }

    @Test
    void searchesAndDocumentVisitsShareOneChronologicalBackAndForwardHistory() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("alpha.md"), "# Alpha\n\nText.\n");
        Files.writeString(files.resolve("beta.md"), "# Beta\n\nText.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        String space = context.runtime().workspace().spaces("handbuch").get(0).key();
        List<String> pages = context.runtime().workspace().liveMetadata("handbuch", space, null, 10).entries().stream()
                .map(entry -> entry.page().pageId()).toList();
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            window.openPage("handbuch", pages.get(0));
            window.openSearchTab();
            window.search("Alpha");
            window.search("Beta");
            window.searchView().scope(List.of(new Explorer.Scope("handbuch", space)));
            window.openPage("handbuch", pages.get(1));
            AbstractButton back = (AbstractButton) arrows(surface).get(0);
            assertThat(back.isEnabled()).isTrue();
            back.doClick();
            assertThat(window.current()).isEqualTo(AppContext.Section.SEARCH);
            assertThat(window.searchView().queryText()).isEqualTo("Beta");
            assertThat(window.searchView().searchedScopes).containsExactly(new Explorer.Scope("handbuch", space));
            back.doClick();
            assertThat(window.searchView().queryText()).isEqualTo("Beta");
            assertThat(window.searchView().searchedScopes).isEmpty();
            back.doClick();
            assertThat(window.searchView().queryText()).isEqualTo("Alpha");
            back.doClick();
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);
            assertThat(arrows(surface)).containsExactly(back);
        });
    }

    @Test
    void theSearchHeaderReturnsToTheLastOpenedDocumentEvenWithoutAnEarlierPage() throws Exception {
        Path files = Files.createDirectories(home.resolve("handbuch"));
        Files.writeString(files.resolve("alpha.md"), "# Alpha\n\nText.\n");
        Files.writeString(files.resolve("beta.md"), "# Beta\n\nText.\n");
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: handbuch
                      type: files
                      title: Handbuch
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        String space = context.runtime().workspace().spaces("handbuch").get(0).key();
        List<String> pages = context.runtime().workspace().liveMetadata("handbuch", space, null, 10).entries().stream()
                .map(entry -> entry.page().pageId()).toList();
        assertThat(pages).hasSize(2);
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            window.openPage("handbuch", pages.get(0));
            window.search("Alpha");
            window.openSearchTab();
            window.explorer().selectAll();
            AbstractButton back = (AbstractButton) arrows(surface).get(0);
            assertThat(back.isEnabled()).isTrue();
            back.doClick();
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);
            assertThat(arrows(surface)).containsExactly(back);
            window.openPage("handbuch", pages.get(1));
            window.openSearchTab();
            assertThat(back.isEnabled()).isTrue();
            back.doClick();
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);
            assertThat(back.isEnabled()).isTrue();
            back.doClick();
            assertThat(window.current()).isEqualTo(AppContext.Section.CONTENT);
        });
    }

    @Test
    void documentAndSearchHistoryStayInTheirOwnViewHeaders() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            javax.swing.JPanel surface = window.content(() -> { }, () -> { });
            javax.swing.JComponent bar = window.searchView().searchBar();
            window.show(AppContext.Section.CONTENT);
            surface.setSize(1280, 820);
            layout(surface);
            assertThat(arrows(bar.getParent())).isEmpty();
            assertThat(arrows(surface)).hasSize(1);
            java.awt.Component documentBack = arrows(surface).get(0);
            assertThat(SwingUtilities.isDescendingFrom(documentBack,
                    window.deck().getComponent(AppContext.Section.CONTENT.ordinal()))).isTrue();
            assertThat(SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane.class, documentBack)).isNull();
            java.awt.Container header = documentBack.getParent();
            java.awt.Component breadcrumb = ((java.awt.BorderLayout) header.getLayout())
                    .getLayoutComponent(java.awt.BorderLayout.CENTER);
            assertThat(breadcrumb.getClass().getSimpleName()).isEqualTo("LocationBar");
            assertThat(documentBack.getX() + documentBack.getWidth()).isLessThan(breadcrumb.getX());

            window.search("betrieb");
            for (int width : new int[] {960, 1280, 1920}) {
                surface.setSize(width, 820);
                layout(surface);
                assertThat(arrows(bar.getParent())).isEmpty();
                assertThat(bar.getWidth()).isBetween(SearchBarLayout.MIN_WIDTH, SearchBarLayout.MAX_WIDTH);
                java.awt.Component searchBack = documentBack;
                assertThat(arrows(surface)).containsExactly(documentBack);
                assertThat(window.searchView().backVisit.getParent()).isNull();
                assertThat(searchBack.getParent()).isSameAs(window.searchView().heading);
                assertThat(SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane.class, searchBack)).isNull();
                java.awt.Component title = ((java.awt.BorderLayout) searchBack.getParent().getLayout())
                        .getLayoutComponent(java.awt.BorderLayout.CENTER);
                assertThat(searchBack.getWidth()).isPositive();
                assertThat(searchBack.getX() + searchBack.getWidth()).isLessThan(title.getX());
            }
            window.show(AppContext.Section.CONTENT);
            layout(surface);
            assertThat(arrows(surface)).containsExactly(documentBack);
            assertThat(documentBack.getParent()).isSameAs(header);
            window.show(AppContext.Section.SETTINGS);
            assertThat(arrows(bar.getParent())).isEmpty();
        });
    }

    /**
     * #515: Ein Suchfeld für das ganze Fenster steht in der Kopfzeile, seit 27.11.2026 (Angelo) rechtsbündig direkt vor
     * der Gruppe rechts und höchstens {@link SearchBarLayout#MAX_WIDTH} breit, ohne die Icon-Gruppen bei
     * 960, 1280 oder 1920 px zu überdecken; die Reiter der Mitte stehen mittig über dem mittleren Fenster, mit offener
     * Seitenleiste rechts an dessen linkem Rand; Enter aus jedem Bereich zeigt die Trefferansicht. Wird es eng (800 px oder
     * breitere Schriften), kürzt die Kopfzeile den Titel, nie das Suchfeld und nie die Knöpfe.
     */
    @Test
    void theSearchFieldSitsCenteredInTheHeaderAndEnterOpensTheResults() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            javax.swing.JPanel surface = window.content(() -> { }, () -> { });
            javax.swing.JComponent bar = window.searchView().searchBar();
            java.awt.Container top = bar.getParent().getParent();
            for (int width : new int[] {800, 960, 1280, 1920}) {
                surface.setSize(width, 600);
                layout(surface);
                java.awt.Rectangle field = SwingUtilities.convertRectangle(bar.getParent(), bar.getBounds(), top);
                java.awt.Component west = ((java.awt.BorderLayout) top.getLayout())
                        .getLayoutComponent(java.awt.BorderLayout.WEST);
                java.awt.Component east = ((java.awt.BorderLayout) top.getLayout())
                        .getLayoutComponent(java.awt.BorderLayout.EAST);
                assertThat(field.width).as("Breite bei %d", width).isBetween(SearchBarLayout.MIN_WIDTH,
                        SearchBarLayout.MAX_WIDTH);
                assertThat(field.x).as("links frei bei %d", width).isGreaterThanOrEqualTo(west.getX() + west.getWidth());
                assertThat(field.x + field.width).as("rechts frei bei %d", width).isLessThanOrEqualTo(east.getX());
                java.awt.Component icons = ((java.awt.BorderLayout) ((java.awt.Container) west).getLayout())
                        .getLayoutComponent(java.awt.BorderLayout.EAST);
                assertThat(icons.getX() + icons.getWidth()).as("Knöpfe ganz sichtbar bei %d", width)
                        .isLessThanOrEqualTo(west.getWidth());
                assertThat(icons.getWidth()).as("Knöpfe ungekürzt bei %d", width)
                        .isEqualTo(icons.getPreferredSize().width);
                assertThat(field.x + field.width).as("rechtsbündig vor der Gruppe rechts bei %d", width)
                        .isGreaterThanOrEqualTo(east.getX() - 12);
            }
            // Die Reiter der Mitte: zugeklappt mittig über dem mittleren Fenster, mit offener Seitenleiste an dessen
            // linkem Rand (am linken Teiler).
            surface.setSize(1920, 600);
            java.awt.Component reading = find(surface, AbstractButton.class).stream()
                    .filter(button -> "Leseansicht".equals(button.getAccessibleContext().getAccessibleName()))
                    .findFirst().orElseThrow();
            java.awt.Component export = find(surface, AbstractButton.class).stream()
                    .filter(button -> "Export".equals(button.getAccessibleContext().getAccessibleName()))
                    .findFirst().orElseThrow();
            java.awt.Container middle = window.deck().getParent();
            while (middle.getParent() != null && !(middle.getParent() instanceof javax.swing.JSplitPane)) {
                middle = middle.getParent();
            }
            window.chatOpen(false);
            layout(surface);
            layout(surface);
            int left = SwingUtilities.convertPoint(reading.getParent(), reading.getLocation(), surface).x;
            int right = SwingUtilities.convertPoint(export.getParent(), export.getLocation(), surface).x
                    + export.getWidth();
            int stageLeft = SwingUtilities.convertPoint(middle, 0, 0, surface).x;
            assertThat((left + right) / 2).as("mittig über der Mitte")
                    .isCloseTo(stageLeft + middle.getWidth() / 2, org.assertj.core.data.Offset.offset(3));
            window.chatOpen(true);
            layout(surface);
            layout(surface);
            left = SwingUtilities.convertPoint(reading.getParent(), reading.getLocation(), surface).x;
            stageLeft = SwingUtilities.convertPoint(middle, 0, 0, surface).x;
            assertThat(left).as("am linken Rand der Mitte").isCloseTo(stageLeft,
                    org.assertj.core.data.Offset.offset(3));
            window.chatOpen(false);
            window.show(AppContext.Section.SETTINGS);
            javax.swing.JTextField field = (javax.swing.JTextField) ((java.awt.BorderLayout) bar.getLayout())
                    .getLayoutComponent(java.awt.BorderLayout.CENTER);
            field.setText("betrieb");
            field.postActionEvent();
            assertThat(window.current()).isEqualTo(AppContext.Section.SEARCH);
            assertThat(window.searchView().queryText()).isEqualTo("betrieb");
            assertThat(SwingUtilities.isDescendingFrom(bar, surface)).isTrue();
            // In der Suche ist die Auswahl links nur der Filter: ein Klick auf eine Seite lässt die Suche stehen.
            window.openFromTree("handbuch", "4711");
            assertThat(window.current()).isEqualTo(AppContext.Section.SEARCH);
        });
    }

    /** Alle sichtbaren Zurück/Vor-Knöpfe im Fenster. */
    private static java.util.List<java.awt.Component> arrows(java.awt.Container container) {
        java.util.List<java.awt.Component> found = new java.util.ArrayList<>();
        for (java.awt.Component child : container.getComponents()) {
            if (!child.isVisible()) {
                continue;
            }
            if (child instanceof com.aresstack.spaceharvester.app.ui.controls.BackButton) {
                found.add(child);
            }
            if (child instanceof java.awt.Container nested) {
                found.addAll(arrows(nested));
            }
        }
        return found;
    }

    private static void layout(java.awt.Container container) {
        container.doLayout();
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof java.awt.Container nested) {
                layout(nested);
            }
        }
    }

    /**
     * Die Einstellungen haben keine Reiterleiste mehr: Ihre Bereiche stehen untereinander im linken Drawer an Stelle
     * des Explorers, rechts nur der gewählte Bereich; wer die Einstellungen verlässt, sieht wieder den Explorer.
     */
    @Test
    void theSettingsListTheirSectionsInTheDrawerAndLeavingRestoresTheExplorer() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            surface.setSize(1280, 820);
            window.show(AppContext.Section.CONTENT);
            assertThat(window.explorer().component().isVisible()).isTrue();
            SettingsView settings = window.settings();
            assertThat(find(settings.component(), PillTabs.class)).as("keine Reiterleiste mehr").isEmpty();

            window.show(AppContext.Section.SETTINGS);
            assertThat(settings.drawer().getParent()).isSameAs(window.side());
            assertThat(settings.drawer().isVisible()).isTrue();
            assertThat(window.explorer().component().isVisible()).isFalse();
            assertThat(settings.navRows()).extracting(SettingsNavRow::title).containsExactly(SettingsView.GENERAL,
                    SettingsView.APPEARANCE,
                    SettingsView.AI, SettingsView.MODELS, SettingsView.WORDS, SettingsView.NETWORK, SettingsView.CACHE,
                    SettingsView.VIDEO, SettingsView.TERMINAL, SettingsView.NDV, SettingsView.BETAVIEW,
                    SettingsView.BROWSER, SettingsView.DIAGRAMS, SettingsView.SECURITY, SettingsView.DIAGNOSIS, SettingsView.LIBRARIES);
            layoutAll(surface);
            List<Integer> ys = new ArrayList<>();
            for (SettingsNavRow row : settings.navRows()) {
                ys.add(SwingUtilities.convertPoint(row.getParent(), row.getLocation(), settings.drawer()).y);
            }
            assertThat(ys).as("untereinander").isSorted().doesNotHaveDuplicates();
            // „Bibliotheken“ klebt am Boden des Drawers: unter dem Scrollbereich der Bereiche, über „Zurück“.
            SettingsNavRow libraries = settings.navRows().get(settings.navRows().size() - 1);
            int librariesY = ys.get(ys.size() - 1);
            int backY = SwingUtilities.convertPoint(settings.back.getParent(), settings.back.getLocation(),
                    settings.drawer()).y;
            assertThat(librariesY + libraries.getHeight()).isLessThanOrEqualTo(backY);
            assertThat(backY - librariesY).as("direkt über Zurück").isLessThan(libraries.getHeight() + 24);
            assertThat(SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane.class, libraries))
                    .as("scrollt nicht mit").isNull();
            assertThat(SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane.class, settings.navRows().get(0)))
                    .isNotNull();
            assertThat(librariesY).isGreaterThan(ys.get(ys.size() - 2) + settings.navRows().get(ys.size() - 2).getHeight());
            assertThat(settings.selected()).isEqualTo(SettingsView.GENERAL);

            // Ein Klick auf „Netzwerk“ zeigt rechts nur diesen Bereich und markiert die Zeile.
            SettingsNavRow network = settings.navRows().stream()
                    .filter(row -> SettingsView.NETWORK.equals(row.title())).findFirst().orElseThrow();
            network.dispatchEvent(new MouseEvent(network, MouseEvent.MOUSE_PRESSED, 0, MouseEvent.BUTTON1_DOWN_MASK,
                    5, 5, 1, false, MouseEvent.BUTTON1));
            assertThat(settings.selected()).isEqualTo(SettingsView.NETWORK);
            assertThat(settings.navRows()).filteredOn(SettingsNavRow::selected).extracting(SettingsNavRow::title)
                    .containsExactly(SettingsView.NETWORK);
            assertThat(visibleTexts(settings.component())).contains("Netz und Zertifikate")
                    .doesNotContain("Konfiguration", "Tresor");

            // „Zurück“ führt zum vorigen Bereich; der Explorer kehrt in den Drawer zurück.
            settings.back.doClick();
            assertThat(window.explorer().component().isVisible()).isTrue();
            assertThat(settings.drawer().isVisible()).isFalse();
            assertThat(window.deck().getComponent(AppContext.Section.CONTENT.ordinal()).isVisible()).isTrue();

            // Ein anderer Bereich der Icon-Leiste verlässt die Einstellungen genauso.
            window.showAiSettings();
            assertThat(settings.drawer().isVisible()).isTrue();
            assertThat(settings.selected()).isEqualTo(SettingsView.AI);
            window.show(AppContext.Section.SEARCH);
            assertThat(window.explorer().component().isVisible()).isTrue();
            assertThat(settings.drawer().isVisible()).isFalse();
        });
    }

    /** Überschriften der sichtbaren Platten (nur Komponenten, die samt Eltern sichtbar sind). */
    private static List<String> visibleTexts(Container container) {
        List<String> texts = new ArrayList<>();
        for (Component child : container.getComponents()) {
            if (!child.isVisible()) {
                continue;
            }
            if (child instanceof com.aresstack.enterpriseai.ui.comic.control.ComicSectionPanel plate
                    && plate.getComponentCount() > 0 && plate.getComponent(0) instanceof JLabel title) {
                texts.add(title.getText());
            }
            if (child instanceof Container nested) {
                texts.addAll(visibleTexts(nested));
            }
        }
        return texts;
    }

    @Test
    void at960PixelsTheSearchKeepsAbbrechenVisibleAndShortensOnlyTheHint() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        SwingUtilities.invokeAndWait(() -> {
            MainWindow window = new MainWindow(context);
            JPanel surface = window.content(() -> { }, () -> { });
            window.show(AppContext.Section.SEARCH);
            SearchView search = window.searchView();
            search.progressText.setText("Suche läuft · 3 von 9 Suchanfragen · 12 Treffer");
            search.cancel.setVisible(true);
            String hint = "12 Treffer · semantisch, nach Nähe zur Anfrage · Wiki: nicht erreichbar (Zeitüberschreitung)"
                    + " · unvollständig: nicht jede Quelle oder jeder Treffer ließ sich prüfen";
            search.status.setText(hint);
            surface.setSize(960, 700);
            layoutAll(surface);
            java.awt.Rectangle cancel = SwingUtilities.convertRectangle(search.cancel.getParent(),
                    search.cancel.getBounds(), window.statusLine());
            assertThat(search.cancel.getWidth()).isEqualTo(search.cancel.getPreferredSize().width);
            assertThat(cancel.x).isGreaterThanOrEqualTo(0);
            assertThat(cancel.x + cancel.width).isLessThanOrEqualTo(window.statusLine().getWidth());
            assertThat(search.progressText.getWidth()).isEqualTo(search.progressText.getPreferredSize().width);
            // Nur der lange Hinweis wird gekürzt; ganz steht er im Tooltip.
            assertThat(search.status.getWidth()).isLessThan(search.status.getPreferredSize().width);
            assertThat(search.status.getToolTipText()).isEqualTo(hint);
        });
    }

    /** Eine Gruppe der Perlenkette steht neben ihrem Bereich: irgendwo auf seiner Höhe. */
    private static void assertBeside(java.awt.Rectangle group, java.awt.Rectangle area) {
        assertThat(group.y).isGreaterThanOrEqualTo(area.y - 1);
        assertThat(group.y + group.height).isLessThanOrEqualTo(area.y + area.height + 1);
    }

    private static void layoutAll(Component component) {
        component.doLayout();
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                layoutAll(child);
            }
        }
    }

    @Test
    void closeRingsStayRoundAndTheCopyrightOpensTheReleases() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        List<URI> opened = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            JPanel surface = new MainWindow(context).content(() -> { }, () -> { });
            surface.setSize(1280, 820);
            Screenshots.write(surface, home.resolve("window.png"));
            // Nur sichtbare: Ausgeblendete Meldungsplatten (MessagePlate) tragen ihr eigenes ✕.
            assertThat(find(surface, ComicWindowCloseButton.class).stream().filter(MainWindowTest::shown).toList())
                    .as("Hauptfenster: Ring bleibt rund").singleElement().satisfies(MainWindowTest::isSquare);

            JPanel dialog = Dialogs.surface("Wissensquelle hinzufügen", new JPanel(), () -> { });
            dialog.setSize(660, 560);
            Screenshots.write(dialog, home.resolve("dialog.png"));
            assertThat(find(dialog, ComicWindowCloseButton.class)).as("Dialog: eigene Kopfzeile mit rundem ✕")
                    .singleElement().satisfies(MainWindowTest::isSquare);
            assertThat(labelTexts(dialog)).contains("Wissensquelle hinzufügen");
            // ComicWindowShape setzt beim Anzeigen den Rand der Fläche neu; der Innenabstand darf daran nicht hängen.
            dialog.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
            Screenshots.write(dialog, home.resolve("dialog-shaped.png"));
            Component close = find(dialog, ComicWindowCloseButton.class).get(0);
            Point corner = SwingUtilities.convertPoint(close.getParent(), close.getLocation(), dialog);
            assertThat(corner.y).as("Abstand oben").isGreaterThanOrEqualTo(6 + 8);
            assertThat(dialog.getWidth() - corner.x - close.getWidth()).as("Abstand rechts")
                    .isGreaterThanOrEqualTo(6 + 12);

            // Mit Hilfe: das Fragezeichen steht links neben dem ✕, gleich groß und rund; der Text wandert ins Popup.
            com.aresstack.spaceharvester.app.ui.controls.HelpButton help =
                    new com.aresstack.spaceharvester.app.ui.controls.HelpButton(Dialogs.CLOSE_SIZE,
                            SourceForm.HELP_HEADING, SourceForm.HELP_TEXT);
            JPanel helped = Dialogs.surface("Wissensquelle hinzufügen", new JPanel(), () -> { }, help);
            helped.setSize(660, 560);
            helped.doLayout();
            layoutAll(helped);
            Screenshots.write(helped, home.resolve("dialog-help.png"));
            Component closeChip = find(helped, ComicWindowCloseButton.class).get(0);
            Point helpAt = SwingUtilities.convertPoint(help.getParent(), help.getLocation(), helped);
            Point closeAt = SwingUtilities.convertPoint(closeChip.getParent(), closeChip.getLocation(), helped);
            assertThat(helpAt.x).isLessThan(closeAt.x);
            assertThat(helpAt.y).isEqualTo(closeAt.y);
            assertThat(help.getWidth()).isEqualTo(closeChip.getWidth());
            assertThat(help.popup().bodyText()).contains("ändert nur die Konfigurationsdatei",
                    "keinen Vorrang zwischen Datei und Dialog", "SPACE_HARVESTER_APP_CONFIG");
            assertThat(labelTexts(surface)).as("Hinweis unter „Quelle hinzufügen …“ entfällt")
                    .noneMatch(text -> text.contains("Quellen stehen in der Konfigurationsdatei"));

            CopyrightLink copyright = new CopyrightLink(opened::add);
            assertThat(find(surface, CopyrightLink.class)).hasSize(1);
            JLabel link = copyright.link();
            assertThat(link.getToolTipText()).isEqualTo("https://github.com/aresstack/space-harvester/releases");
            assertThat(link.getCursor().getType()).isEqualTo(Cursor.HAND_CURSOR);
            Color grey = link.getForeground();
            link.dispatchEvent(new MouseEvent(link, MouseEvent.MOUSE_ENTERED, 0, 0, 1, 1, 0, false));
            assertThat(link.getForeground()).isEqualTo(Comic.BLUE);
            assertThat(link.getFont().getAttributes().get(TextAttribute.UNDERLINE))
                    .isEqualTo(TextAttribute.UNDERLINE_ON);
            link.dispatchEvent(new MouseEvent(link, MouseEvent.MOUSE_CLICKED, 0, 0, 1, 1, 1, false));
            link.dispatchEvent(new MouseEvent(link, MouseEvent.MOUSE_EXITED, 0, 0, 1, 1, 0, false));
            assertThat(link.getForeground()).isEqualTo(grey);
        });
        assertThat(opened).containsExactly(URI.create("https://github.com/aresstack/space-harvester/releases"));
    }

    private static void awaitRows(javax.swing.JTree tree, int rows) throws Exception {
        for (int i = 0; i < 200; i++) {
            boolean[] ready = new boolean[1];
            SwingUtilities.invokeAndWait(() -> ready[0] = tree.getRowCount() >= rows
                    && !Explorer.LOADING.equals(tree.getPathForRow(rows - 1).getLastPathComponent().toString()));
            if (ready[0]) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Explorer lädt nicht: " + tree.getRowCount() + " Zeilen");
    }

    private static void isSquare(Component button) {
        assertThat(button.getWidth()).isEqualTo(24);
        assertThat(button.getHeight()).isEqualTo(24);
    }

    /** Ob die Komponente und alle ihre Eltern sichtbar sind (ohne angezeigtes Fenster). */
    private static boolean shown(Component component) {
        for (Component c = component; c != null; c = c.getParent()) {
            if (!c.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private static <T> List<T> find(Container container, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component child : container.getComponents()) {
            if (type.isInstance(child)) {
                found.add(type.cast(child));
            }
            if (child instanceof Container nested) {
                found.addAll(find(nested, type));
            }
        }
        return found;
    }

    private static List<String> labelTexts(Container container) {
        List<String> texts = new ArrayList<>();
        for (Component child : container.getComponents()) {
            if (child instanceof javax.swing.JLabel label && label.getText() != null) {
                texts.add(label.getText());
            }
            if (child instanceof Container nested) {
                texts.addAll(labelTexts(nested));
            }
        }
        return texts;
    }

    private static List<String> buttonTexts(Container container) {
        List<String> texts = new ArrayList<>();
        for (Component child : container.getComponents()) {
            if (child instanceof AbstractButton button && button.getText() != null) {
                texts.add(button.getText());
            }
            if (child instanceof Container nested) {
                texts.addAll(buttonTexts(nested));
            }
        }
        return texts;
    }
}
