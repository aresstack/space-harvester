package com.aresstack.spaceharvester.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.chat.ChatNode;
import com.aresstack.spaceharvester.app.chat.ChatRecord;
import com.aresstack.spaceharvester.app.chat.ChatStore;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Links umschalten zwischen Wissensquellen und den globalen Artefakten des aktiven Projekts (ADR 0047 §5). */
class ExplorerArtifactsTest {

    @TempDir
    Path home;

    private AppContext context;

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    @Test
    void theToggleShowsTheProjectsArtifactsNewestFirstAndAClickOpensOne() throws Exception {
        Path files = Files.createDirectories(home.resolve("ablage"));
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    - id: ablage
                      type: files
                      options:
                        directory: %s
                """.formatted(home.resolve("data"), files));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();

        // Erfundene Artefakte: ein Dokument und eine Grafik aus einem Chat, ein Buch des Projekts.
        ChatStore chats = new ChatStore(context::chatsDirectory);
        ChatArtifactStore store = new ChatArtifactStore(chats);
        store.projects(context.projects()::artifacts);
        ChatNode node = new ChatNode("ablage", null, null);
        ChatRecord chat = ChatRecord.fresh(1).plus(ChatRecord.Message.user("Schreib", 1), 1);
        chats.save(node, chat);
        Path folder = chats.folder(node);
        ChatArtifact notes = store.createDocument(folder, chat.id(), "Notizen Jahresabschluss", "# Kasse",
                ChatArtifact.Origin.AI);
        Thread.sleep(5);
        ChatArtifact flow = store.createGraphic(folder, chat.id(), "Ablauf Wareneingang",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"/>", ChatArtifact.Origin.AI);
        Thread.sleep(5);
        ChatArtifact book = store.createBook(null, "Lagerprozesse", "# Lager");

        List<String> opened = new ArrayList<>();
        List<String> asked = new ArrayList<>();
        List<String> exported = new ArrayList<>();
        Explorer[] holder = new Explorer[1];
        SwingUtilities.invokeAndWait(() -> {
            Explorer explorer = new Explorer(context);
            holder[0] = explorer;
            explorer.artifacts(store, opened::add, (id, format) -> exported.add(id + ":" + format));
            assertThat(explorer.artifactsShown()).isFalse();

            explorer.view.select(Explorer.ARTIFACTS_TAB);
            assertThat(explorer.artifactsShown()).isTrue();
            ArtifactList list = explorer.artifactList();
            assertThat(list.shownIds()).containsExactly(book.id(), flow.id(), notes.id());
            shootMenu(explorer.component(), list.menu(list.list().getModel().getElementAt(2)));

            // Unten „Nach Art gruppieren“: Dokumente, Grafiken, Bücher; gemerkt für die ganze App.
            assertThat(explorer.groupByKindButton().isVisible()).isTrue();
            explorer.groupByKindButton().doClick();
            assertThat(list.shownIds()).containsExactly(notes.id(), flow.id(), book.id());
            assertThat(AppState.shared().getBoolean(ArtifactList.GROUPED_KEY, false)).isTrue();
            explorer.groupByKindButton().doClick();
            assertThat(list.shownIds()).containsExactly(book.id(), flow.id(), notes.id());

            // „Öffnen“ (wie der Klick) öffnet in der Mitte
            list.list().setSelectedIndex(1);
            ((javax.swing.JMenuItem) list.menu(list.list().getSelectedValue()).getComponent(0)).doClick();
            assertThat(opened).containsExactly(flow.id());
            // „Ausgeben ▸“: bei der Grafik nur SVG
            javax.swing.JMenu output = java.util.Arrays.stream(list.menu(list.list().getSelectedValue()).getComponents())
                    .filter(javax.swing.JMenu.class::isInstance).map(javax.swing.JMenu.class::cast).findFirst()
                    .orElseThrow();
            assertThat(output.getItemCount()).isEqualTo(1);
            output.getItem(0).doClick();
            assertThat(exported).containsExactly(flow.id() + ":null");

            // Das Filterfeld filtert nach Titel
            list.filter("lager");
            assertThat(list.shownIds()).containsExactly(book.id());
            list.filter("");

            // ADR 0053 §5: Ohne Gruppieren der Baum der Ordnung; „Neuer Ordner“ unten, ein Ordner nimmt Artefakte auf,
            // ein Dokument die Grafik als Anhang.
            assertThat(list.treeShown()).isTrue();
            assertThat(list.newFolderButton().isVisible()).isTrue();
            var shelf = list.tree();
            assertThat(shelf.component().getRowCount()).isEqualTo(3);
            java.nio.file.Path owner = store.projectOwner(null);
            List<String> live = List.of(book.id(), flow.id(), notes.id());
            String shelfFolder = com.aresstack.spaceharvester.app.chat.artifact.ArtifactShelf.createFolder(owner, live,
                    null, "Jahresabschluss");
            com.aresstack.spaceharvester.app.chat.artifact.ArtifactShelf.move(owner, live, List.of(notes.id()),
                    List.of(notes.id()), shelfFolder, -1);
            com.aresstack.spaceharvester.app.chat.artifact.ArtifactShelf.move(owner, live, List.of(notes.id()),
                    List.of(flow.id()), notes.id(), -1);
        });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> {
            ArtifactList list = holder[0].artifactList();
            var shelf = list.tree();
            List<String> rows = new ArrayList<>();
            for (int row = 0; row < shelf.component().getRowCount(); row++) {
                var shown = shelf.entryOf(shelf.component().getPathForRow(row).getLastPathComponent());
                rows.add(shown instanceof com.aresstack.spaceharvester.app.chat.artifact.ArtifactShelf.Folder f
                        ? "[" + f.name() + "]" : shown.id());
            }
            assertThat(rows).containsExactly(book.id(), "[Jahresabschluss]", notes.id(), flow.id());
            // „Veraltet“ am Buch steht sichtbar hinter dem Titel, nicht nur im Tooltip (UX-Manager 03.12.2026).
            list.books(new ArtifactList.BookStates(java.util.Map.of(book.id(), "ordner"), java.util.Set.of(book.id())));
            assertThat(shelf.component().getCellRenderer().getTreeCellRendererComponent(shelf.component(),
                    shelf.component().getPathForRow(0).getLastPathComponent(), false, false, true, 0, false)
                    .toString()).contains(com.aresstack.spaceharvester.app.ui.controls.TabHeader.STALE);
            shoot(holder[0].component(), "artefakt-baum.png");
            // Gruppiert zeigt die Leiste wieder die Liste nach Art, ohne „Neuer Ordner“.
            holder[0].groupByKindButton().doClick();
            assertThat(list.treeShown()).isFalse();
            assertThat(list.newFolderButton().isVisible()).isFalse();
            holder[0].groupByKindButton().doClick();
        });
        SwingUtilities.invokeAndWait(() -> {
            ArtifactList list = holder[0].artifactList();

            // Löschen nur nach „Ja“
            list.confirm = (title, question) -> {
                asked.add(question);
                return true;
            };
            list.delete(store.readInProject(null, notes.id()));
            assertThat(asked).containsExactly(Texts.artifactDeleteQuestion("Notizen Jahresabschluss"));
        });
        // Die Meldung des Speichers kommt über den EDT
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> {
            ArtifactList list = holder[0].artifactList();
            // Gelöscht steht es durchgestrichen am Ende, bis zum nächsten Start; ein Klick holt es zurück.
            assertThat(list.shownIds()).containsExactly(book.id(), flow.id(), notes.id());
            assertThat(list.menu(list.list().getModel().getElementAt(2)).getComponentCount()).isEqualTo(1);
            list.restore(list.list().getModel().getElementAt(2));
            assertThat(opened).containsExactly(flow.id(), notes.id());
            assertThat(store.listInProject(null)).extracting(ChatArtifact::id)
                    .containsExactlyInAnyOrder(book.id(), flow.id(), notes.id());

            list.askTitle = current -> "Lagerprozesse 2027";
            list.rename(store.readInProject(null, book.id()));
        });
        SwingUtilities.invokeAndWait(() -> { });
        assertThat(store.readInProject(null, book.id()).title()).isEqualTo("Lagerprozesse 2027");

        // Ein anderes Projekt hat eigene Artefakte; der Wechsel kommt über den Beobachter
        var other = context.projects().create("Umzug");
        context.projects().activate(other.id());
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> {
            assertThat(holder[0].artifactList().shownIds()).isEmpty();
            // Zurück zu den Wissensquellen: der Baum ist wieder da
            holder[0].view.select(Explorer.SOURCES_TAB);
            assertThat(holder[0].artifactsShown()).isFalse();
            // Die Knöpfe der Artefakte („Neuer Ordner“, „Nach Art gruppieren“) gehen gemeinsam.
            assertThat(holder[0].groupByKindButton().getParent().isVisible()).isFalse();
        });
    }

    @Test
    void aStaleBookShowsTheMarkAndOffersANewEditionAndItsFolder() throws Exception {
        Path config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                """.formatted(home.resolve("data")));
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test");
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
        // Erfunden: ein Buch aus einem Ordner, dessen Seite seither nicht mehr im Ordner liegt (also veraltet).
        Path data = context.settings().storage().dataDirectory();
        var page = new com.aresstack.spaceharvester.app.research.BookEditions.Source("wiki", "1", null);
        com.aresstack.spaceharvester.app.research.BookEditions.add(data, "ordner-lager",
                java.time.Instant.parse("2026-11-27T10:00:00Z"), "# Lager", "",
                List.of(new com.aresstack.spaceharvester.app.research.BookEditions.Source("wiki", "1", "v1")),
                List.of(page));
        ChatArtifact book = context.bookArtifacts().publish("ordner-lager", null, "Lagerbuch");
        ChatStore chats = new ChatStore(context::chatsDirectory);
        ChatArtifactStore store = new ChatArtifactStore(chats);
        store.projects(context.projects()::artifacts);

        List<String> editions = new ArrayList<>();
        List<String> folders = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            Explorer explorer = new Explorer(context);
            ArtifactList list = explorer.artifactList();
            list.background = (work, done) -> {
                try {
                    done.accept(work.call());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            };
            explorer.artifacts(store, id -> { }, (id, format) -> { });
            list.books(editions::add, folders::add);
            explorer.view.select(Explorer.ARTIFACTS_TAB);
            assertThat(list.shownIds()).containsExactly(book.id());
            assertThat(list.staleBooks()).containsExactly(book.id());

            javax.swing.JPopupMenu menu = list.menu(list.list().getModel().getElementAt(0));
            List<String> labels = new ArrayList<>();
            for (java.awt.Component item : menu.getComponents()) {
                if (item instanceof javax.swing.JMenuItem entry) {
                    labels.add(entry.getText());
                    if (Texts.NEW_EDITION.equals(entry.getText()) || ArtifactList.SHOW_FOLDER.equals(entry.getText())) {
                        entry.doClick();
                    }
                }
            }
            assertThat(labels).contains(Texts.NEW_EDITION, ArtifactList.SHOW_FOLDER);

            // Ein Titelfilter darf den gezeigten Ordner nicht hinter den Treffern verstecken.
            explorer.filter().setText("lager");
            explorer.showFavoriteFolder("ordner-lager");
            assertThat(explorer.filter().getText()).isEmpty();
        });
        assertThat(editions).containsExactly("ordner-lager");
        assertThat(folders).containsExactly("ordner-lager");
    }

    @Test
    void theTimeShowsTheClockTodayAndTheDateOtherwise() {
        java.time.ZoneId zone = java.time.ZoneId.of("Europe/Berlin");
        java.time.LocalDate today = java.time.LocalDate.of(2026, 11, 27);
        long noon = java.time.ZonedDateTime.of(2026, 11, 27, 14, 2, 0, 0, zone).toInstant().toEpochMilli();
        long earlier = java.time.ZonedDateTime.of(2026, 11, 23, 9, 0, 0, 0, zone).toInstant().toEpochMilli();
        assertThat(ArtifactList.when(noon, zone, today)).isEqualTo("14:02");
        assertThat(ArtifactList.when(earlier, zone, today)).isEqualTo("23.11.");
    }

    /** Mit SCREENSHOTS_DIR: die Seitenleiste und daneben das Kontextmenü eines Eintrags als Bild für den UX-Strang. */
    /** Bild der Seitenleiste für den UX-Strang, nur mit SCREENSHOTS_DIR. */
    private static void shoot(javax.swing.JComponent side, String name) {
        String directory = System.getenv("SCREENSHOTS_DIR");
        if (directory == null || directory.isBlank()) {
            return;
        }
        side.setSize(320, 420);
        layout(side);
        layout(side);
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(320, 420,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = image.createGraphics();
        g.setColor(Comic.SURFACE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        side.printAll(g);
        g.dispose();
        try {
            Files.createDirectories(Path.of(directory));
            javax.imageio.ImageIO.write(image, "png", Path.of(directory, name).toFile());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void shootMenu(javax.swing.JComponent side, javax.swing.JPopupMenu menu) {
        String directory = System.getenv("SCREENSHOTS_DIR");
        if (directory == null || directory.isBlank()) {
            return;
        }
        side.setSize(320, 420);
        layout(side);
        layout(side);
        java.awt.Dimension size = menu.getPreferredSize();
        menu.setSize(size);
        layout(menu);
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(320 + 24 + size.width + 16, 420,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = image.createGraphics();
        g.setColor(Comic.SURFACE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        side.printAll(g);
        java.awt.Graphics2D at = (java.awt.Graphics2D) g.create(320 + 24, 120, size.width, size.height);
        menu.printAll(at);
        at.dispose();
        g.dispose();
        try {
            Files.createDirectories(Path.of(directory));
            javax.imageio.ImageIO.write(image, "png", Path.of(directory, "artefakt-liste-kontextmenue.png").toFile());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void layout(java.awt.Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                layout(child);
            }
        }
    }
}
