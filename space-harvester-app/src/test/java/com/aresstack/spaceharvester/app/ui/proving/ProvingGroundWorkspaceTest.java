package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.provingground.model.StepBinding;
import com.aresstack.spaceharvester.provingground.model.StepRole;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.run.ProjectRunner;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import com.aresstack.spaceharvester.provingground.store.TestCaseFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.swing.JTree;
import javax.swing.SwingUtilities;

import static org.assertj.core.api.Assertions.assertThat;

class ProvingGroundWorkspaceTest {

    /** Leerzeichen, um die Projektdatei so groß zu machen, dass ihr Einlesen spürbar dauert. */
    private static final int PADDING = 40_000_000;
    private static final int PADDING_CHUNK = 1 << 16;

    @TempDir
    Path temp;
    /** Der Ordner des Testprojekts, allein im Ordner der Testprojekte (die Projekte daneben gehören zum Baum). */
    Path directory;

    @org.junit.jupiter.api.BeforeEach
    void projectFolder() throws java.io.IOException {
        directory = Files.createDirectories(temp.resolve("projekt"));
    }

    @Test
    void aChoiceInTheTreeBringsBackTheStepsWhileTheArtifactTabStaysOpen() throws Exception {
        // ADR 0056 §6, Architekt 04.12.2026: der Baum steht neben dem Artefakt; eine Wahl darin zeigt die Schritte.
        TestCase recorded = new TestCase("Anmelden", List.of(TestStep.navigate("p", "{{start}}")));
        TestCaseFile.write(recorded, directory.resolve("anmeldung/login.jsonl"));
        ProjectFile.write(new TestProject("Fachverfahren", null, List.of(), List.of(), null,
                List.of(TestSuite.of("anmeldung", "Anmeldung",
                        List.of(TestCaseEntry.of("login", "Anmelden", "anmeldung/login.jsonl"))))), directory);
        var store = new com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore(
                new com.aresstack.spaceharvester.app.chat.ChatStore(() -> directory.resolve("chats")));
        store.projects(id -> directory.resolve("projekte").resolve(id).resolve("artefakte"));
        String chat = store.projectChat("pruefstand");
        var note = store.createDocument(null, chat, "Testnotiz", "# Testnotiz\n\nLogin prüfen.",
                com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact.Origin.AI);

        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(directory));
        JTree tree = find(workspace.get(), JTree.class);
        await(() -> tree.getRowCount() == 3);
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        await(() -> workspace.get().steps().getRowCount() == 1);
        javax.swing.JTable steps = find(workspace.get(), javax.swing.JTable.class);
        SwingUtilities.invokeAndWait(() -> {
            var place = workspace.get().artifacts(store);
            place.chat(null, chat);
            assertThat(visibleIn(workspace.get().artifactRow().home(), workspace.get()))
                    .as("ohne Artefakt-Reiter kein fester Reiter").isFalse();
            place.open(note.id());
            assertThat(visibleIn(steps, workspace.get())).as("das Artefakt verdeckt die Schritte").isFalse();
            javax.swing.JComponent searched = workspace.get().searchRoot();
            assertThat(searched).as("die Lupe sucht im Artefakt")
                    .isSameAs(workspace.get().artifactRow().shownArtifact());
            assertThat(visibleIn(workspace.get().artifactRow().home(), workspace.get())).isTrue();
            tree.setSelectionRow(1);
            tree.setSelectionRow(2);
            assertThat(visibleIn(steps, workspace.get())).as("die Wahl im Baum zeigt die Schritte").isTrue();
            assertThat(workspace.get().artifactRow().home().isSelected()).isTrue();
            assertThat(place.focus()).as("das Artefakt steht nicht mehr vorn").isNull();
            assertThat(workspace.get().searchRoot()).isNotSameAs(searched);
            assertThat(visibleIn(workspace.get().artifactRow().home(), workspace.get()))
                    .as("der Artefakt-Reiter bleibt offen, also auch die Zeile").isTrue();
        });
    }

    /** Ob {@code part} samt allen Eltern bis {@code top} sichtbar ist. */
    private static boolean visibleIn(java.awt.Component part, java.awt.Component top) {
        for (java.awt.Component up = part; up != null && up != top; up = up.getParent()) {
            if (!up.isVisible()) {
                return false;
            }
        }
        return true;
    }

    @Test
    void theProjectTreeAndTheStepsOfTheChosenTestCaseAreShown() throws Exception {
        TestCase recorded = new TestCase("Anmelden", List.of(TestStep.navigate("p", "{{start}}"),
                TestStep.assertText("p", "#status", "Angemeldet", false)));
        TestCaseFile.write(recorded, directory.resolve("anmeldung/login.jsonl"));
        TestCaseEntry login = TestCaseEntry.of("login", "Anmelden", "anmeldung/login.jsonl")
                .withUser("sb")
                .withBinding(recorded.step(0).id(), StepBinding.NONE.withRole(StepRole.GIVEN)
                        .withDescription("Startseite öffnen"));
        ProjectFile.write(new TestProject("Fachverfahren", null, List.of(),
                List.of(new com.aresstack.spaceharvester.provingground.model.TestUser("sb", "Test/SB", "")), "sb",
                List.of(TestSuite.of("anmeldung", "Anmeldung", List.of(login)))), directory);

        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(directory));
        JTree tree = find(workspace.get(), JTree.class);
        await(() -> tree.getRowCount() == 3);
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        ProvingGroundWorkspace.StepsModel steps = workspace.get().steps();
        await(() -> steps.getRowCount() == 2);
        assertThat(steps.getValueAt(0, 1)).isEqualTo("Given");
        assertThat(steps.getValueAt(0, 2)).isEqualTo("sb");
        assertThat(steps.getValueAt(0, 3)).isEqualTo("Startseite öffnen");
        assertThat(steps.getValueAt(1, 1)).isEqualTo("Then");
        assertThat((String) steps.getValueAt(1, 3)).startsWith("assertText #status");
        assertThat(workspace.get().perspective().ready()).isTrue();

        // Bearbeiten: Fachliches in der Tabelle, Verschieben, Löschen – alles sofort gespeichert, Zuordnung per ID.
        String assertId = recorded.step(1).id();
        SwingUtilities.invokeAndWait(() -> steps.setValueAt("Angemeldet prüfen", 1, 3));
        workspace.get().flush();
        assertThat(ProjectFile.read(directory).testCase("anmeldung/login").binding(assertId).description())
                .isEqualTo("Angemeldet prüfen");
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JTable table = find(workspace.get(), javax.swing.JTable.class);
            table.setRowSelectionInterval(1, 1);
            workspace.get().moveSelected(-1);
        });
        workspace.get().flush();
        TestCase moved = TestCaseFile.read(directory.resolve("anmeldung/login.jsonl"));
        assertThat(moved.step(0).id()).isEqualTo(assertId);
        assertThat(steps.getValueAt(0, 3)).isEqualTo("Angemeldet prüfen");
        SwingUtilities.invokeAndWait(() -> workspace.get().deleteStep(0));
        workspace.get().flush();
        assertThat(TestCaseFile.read(directory.resolve("anmeldung/login.jsonl")).size()).isEqualTo(1);
        assertThat(ProjectFile.read(directory).testCase("anmeldung/login").steps()).doesNotContainKey(assertId);

        // Bildvergleich einfügen: nach dem gewählten Schritt, auf dessen Seite, mit Playwright-Code zum Abspielen.
        SwingUtilities.invokeAndWait(() -> workspace.get().insertScreenshotCheck(0, " Startseite "));
        workspace.get().flush();
        TestCase withCheck = TestCaseFile.read(directory.resolve("anmeldung/login.jsonl"));
        assertThat(withCheck.size()).isEqualTo(2);
        assertThat(withCheck.step(1).name()).isEqualTo(TestStep.ASSERT_SCREENSHOT);
        assertThat(withCheck.step(1).pageGuid()).isEqualTo(withCheck.step(0).pageGuid());
        assertThat(withCheck.step(1).snapshot()).isEqualTo("Startseite");
        assertThat(withCheck.step(1).code()).startsWith("screenshots.expect(\"Startseite\", () -> page.screenshot(");

        // JUnit-Export: Playwright-Java-Code ohne Proving Ground; was nicht geht, wird genannt.
        AtomicReference<com.aresstack.spaceharvester.provingground.player.JUnitExport.Result> exported =
                new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> exported.set(workspace.get().exportShownCase()));
        assertThat(exported.get().className()).isEqualTo("AnmeldenTest");
        assertThat(exported.get().source()).contains("try (Playwright playwright = Playwright.create())")
                .doesNotContain("com.aresstack");
        // der Bildvergleich geht mit (Nachtrag 1b, C1), nur Schritte ohne Playwright-Code werden genannt
        assertThat(exported.get().source()).contains("screenshots.apply(BROWSER).accept(\"Startseite\"");
        assertThat(exported.get().notExported()).noneMatch(note -> note.contains("Bildvergleich"));
        Path target = directory.resolve("export/AnmeldenTest.java");
        Files.createDirectories(target.getParent());
        SwingUtilities.invokeAndWait(() -> workspace.get().writeExport(exported.get(), target));
        workspace.get().flush();
        assertThat(Files.readString(target)).isEqualTo(exported.get().source());

        SwingUtilities.invokeAndWait(() -> workspace.get().deleteStep(1));
        workspace.get().flush();

        // Neue Suite und ein neuer Testfall bekommen lesbare IDs und eine eigene Datei.
        // Angelo 01.12.2026: von Anfang an ein Ordner mit Feature-Datei, darunter der Glue-Ordner
        SwingUtilities.invokeAndWait(() -> workspace.get().createSuite("Konto & Daten"));
        workspace.get().flush();
        await(() -> tree.getRowCount() == 5);
        assertThat(directory.resolve("konto-daten/konto-daten.feature")).exists();
        assertThat(ProjectFile.read(directory).suite("konto-daten")).isNotNull();
        TestCaseEntry fresh = ProvingGroundWorkspace.newCase(ProjectFile.read(directory).suite("anmeldung"),
                "Login");
        assertThat(fresh.id()).isEqualTo("login-2");
        assertThat(fresh.file()).isEqualTo("anmeldung/login-2.jsonl");
    }

    @Test
    void fromAnEmptyFolderTheOfferInTheMiddleLeadsToProjectSuiteAndRecording() throws Exception {
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(directory));
        // the remembered folder of the constructor may show first; wait for this one
        await(() -> directory.equals(workspace.get().directory())
                && ((com.aresstack.spaceharvester.app.ui.controls.StatusLabel) workspace.get().statusLine()).note()
                .text().equals(ProvingGroundWorkspace.NO_PROJECT));
        assertThat(workspace.get().offer().offered()).isTrue();
        assertThat(workspace.get().offer().button().getText()).isEqualTo(ProvingGroundWorkspace.OFFER_PROJECT);

        SwingUtilities.invokeAndWait(() -> workspace.get().offer().button().doClick());
        await(() -> ProvingGroundWorkspace.OFFER_SUITE.equals(workspace.get().offer().button().getText()));
        assertThat(ProjectFile.read(directory).suites()).isEmpty();
        assertThat(workspace.get().offer().offered()).isTrue();

        // die neue Suite zeigt ihre Feature-Datei (Angelo 01.12.2026), aufgenommen wird mit dem roten Knopf
        SwingUtilities.invokeAndWait(() -> workspace.get().createSuite("Anmeldung"));
        workspace.get().flush();
        await(() -> workspace.get().gherkin().shown()
                && "anmeldung/anmeldung.feature".equals(workspace.get().gherkin().featureLocation()));
        assertThat(workspace.get().offer().offered()).isFalse();
        assertThat(ProjectFile.read(directory).suite("anmeldung")).isNotNull();
    }

    @Test
    void whileAnotherFolderIsStillReadTheOfferCannotActOnTheFolderShownBefore() throws Exception {
        // CI main ffdd05e: the remembered folder was shown, the chosen one still loading, and „Testprojekt anlegen“
        // wrote into the remembered folder.
        Path before = directory.resolve("vorher");
        Path chosen = directory.resolve("gewaehlt");
        Files.createDirectories(before);
        Files.createDirectories(chosen);
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory));
            workspace.get().open(before);
        });
        await(() -> before.equals(workspace.get().directory()) && workspace.get().offer().offered());

        AtomicReference<Boolean> offeredWhileLoading = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            workspace.get().open(chosen);
            offeredWhileLoading.set(workspace.get().offer().offered());
        });
        assertThat(offeredWhileLoading.get()).isFalse();
        await(() -> chosen.equals(workspace.get().directory()) && workspace.get().offer().offered());
        SwingUtilities.invokeAndWait(() -> workspace.get().offer().button().doClick());
        await(() -> Files.exists(chosen.resolve(ProjectFile.FILE_NAME)));
        assertThat(before.resolve(ProjectFile.FILE_NAME)).doesNotExist();
    }

    @Test
    void anEarlierOpenThatFinishesLastDoesNotReplaceTheFolderOpenedAfterIt() throws Exception {
        // The workspace opens the remembered folder in its constructor, the caller then opens another one. A slow
        // first read (large project file) finishes last; it must not take the folder back (CI #1770: project written
        // into the remembered folder of an earlier test).
        Path slow = directory.resolve("frueher");
        ProjectFile.write(TestProject.of("Früher", List.of()), slow);
        Path big = slow.resolve(ProjectFile.FILE_NAME);
        String json = Files.readString(big);
        // Die Füllung stückweise schreiben: als ein String gebaut belegte sie im Testprozess mehrfach 40 MB auf einmal
        // (CI: OutOfMemoryError in genau dieser Zeile).
        try (java.io.Writer out = Files.newBufferedWriter(big)) {
            out.write(json, 0, json.lastIndexOf('}'));
            char[] padding = new char[PADDING_CHUNK];
            java.util.Arrays.fill(padding, ' ');
            for (int written = 0; written < PADDING; written += PADDING_CHUNK) {
                out.write(padding);
            }
            out.write("}\n");
        }
        Path chosen = directory.resolve("neu");
        Files.createDirectories(chosen);

        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory));
            workspace.get().open(slow);
            workspace.get().open(chosen);
        });
        await(() -> ProvingGroundWorkspace.OFFER_PROJECT.equals(workspace.get().offer().button().getText())
                && ((com.aresstack.spaceharvester.app.ui.controls.StatusLabel) workspace.get().statusLine()).note()
                .text().equals(ProvingGroundWorkspace.NO_PROJECT));
        // let the slow read finish (open() reads in the common pool), then the offer must still be for the chosen folder
        java.util.concurrent.ForkJoinPool.commonPool().awaitQuiescence(1, java.util.concurrent.TimeUnit.MINUTES);
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> { });
        assertThat(workspace.get().offer().button().getText()).isEqualTo(ProvingGroundWorkspace.OFFER_PROJECT);
        SwingUtilities.invokeAndWait(() -> workspace.get().offer().button().doClick());
        await(() -> Files.exists(chosen.resolve(ProjectFile.FILE_NAME)));
        assertThat(ProjectFile.read(chosen).name()).isEqualTo("neu");
    }

    @Test
    void withoutAChosenFolderTheProjectGoesBelowTheDataDirectory() throws Exception {
        String before = com.aresstack.spaceharvester.app.ui.AppState.shared().get(ProvingGroundWorkspace.PROJECT_KEY);
        com.aresstack.spaceharvester.app.ui.AppState.shared().put(ProvingGroundWorkspace.PROJECT_KEY, "");
        try {
            AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null,
                    () -> directory)));
            await(() -> workspace.get().offer().offered());
            SwingUtilities.invokeAndWait(() -> workspace.get().offer().button().doClick());
            Path expected = directory.resolve("proving-ground").resolve(ProvingGroundWorkspace.DEFAULT_PROJECT);
            await(() -> Files.exists(expected.resolve(ProjectFile.FILE_NAME)));
        } finally {
            com.aresstack.spaceharvester.app.ui.AppState.shared().put(ProvingGroundWorkspace.PROJECT_KEY,
                    before == null ? "" : before);
        }
    }

    /** Die Schrift der App hat nicht jedes Zeichen (Angelo 28.11.: Tofu statt ＋): Alle Meldungen müssen darstellbar sein. */
    @Test
    void everyMessageCanBeDrawnInTheAppFont() {
        java.awt.Font font = com.aresstack.spaceharvester.app.ui.Comic.regular(13f);
        for (String text : List.of(ProvingGroundWorkspace.NO_PROJECT, ProvingGroundWorkspace.NO_SUITE,
                ProvingGroundWorkspace.NO_CASES, ProvingGroundWorkspace.RECORDING,
                ProvingGroundWorkspace.RECORDING_PAUSED, ProvingGroundWorkspace.OFFER_PROJECT,
                ProvingGroundWorkspace.OFFER_SUITE, ProvingGroundWorkspace.OFFER_RECORD, ProvingGroundWorkspace.RUN_TIP,
                ProvingGroundWorkspace.RECORD_TIP, ProvingGroundWorkspace.CREATE_TIP, ProvingGroundWorkspace.SUITE_TIP)) {
            assertThat(font.canDisplayUpTo(text)).as(text).isEqualTo(-1);
        }
    }

    /**
     * Angelo 28.11.2026: Unter den Schritten stand immer ein Trenner mit einem leeren Bereich. Er ist der Bericht des
     * letzten Laufs und nimmt nur Platz, solange es einen gibt.
     */
    @Test
    void theReportBelowTheViewsTakesNoRoomUntilThereIsOne() throws Exception {
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory)));
        SwingUtilities.invokeAndWait(() -> {
            ProvingGroundWorkspace shown = workspace.get();
            shown.setSize(1200, 800);
            layoutAll(shown);
            javax.swing.JSplitPane center = (javax.swing.JSplitPane) SwingUtilities.getAncestorOfClass(
                    javax.swing.JSplitPane.class, shown.report());
            assertThat(center.getOrientation()).isEqualTo(javax.swing.JSplitPane.VERTICAL_SPLIT);
            assertThat(center.getBottomComponent().isVisible()).isFalse();
            assertThat(center.getTopComponent().getHeight()).as("die Ansicht hat die ganze Höhe")
                    .isEqualTo(center.getHeight()).isPositive();

            shown.report().setText("1 von 1 bestanden");
            layoutAll(shown);
            assertThat(center.getBottomComponent().isVisible()).isTrue();
            assertThat(center.getTopComponent().getHeight()).isLessThan(center.getHeight());
            assertThat(center.getBottomComponent().getHeight()).isPositive();

            shown.report().setText("");
            layoutAll(shown);
            assertThat(center.getBottomComponent().isVisible()).isFalse();
            assertThat(center.getTopComponent().getHeight()).isEqualTo(center.getHeight());
        });
    }

    /**
     * Angelo 28.11.: unten die Leiste mit der Lupe wie überall, rechts das „?“, das den gezeigten Reiter erklärt –
     * jeder Reiter seine eigene Hilfe, auch wie man weitere Passwörter und Einmalcodes nutzt.
     */
    @Test
    void theFootHasTheSearchAndAHelpThatExplainsTheShownTab() throws Exception {
        TestCase recorded = new TestCase("Anmelden", List.of(TestStep.navigate("p", "{{start}}")));
        TestCaseFile.write(recorded, directory.resolve("anmeldung/login.jsonl"));
        ProjectFile.write(new TestProject("Fachverfahren", null, List.of(), List.of(), null,
                List.of(TestSuite.of("anmeldung", "Anmeldung", List.of(TestCaseEntry.of("login", "Anmelden",
                        "anmeldung/login.jsonl"))))), directory);
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(directory));
        JTree tree = find(workspace.get(), JTree.class);
        await(() -> tree.getRowCount() == 3);

        SwingUtilities.invokeAndWait(() -> {
            assertThat(SwingUtilities.isDescendingFrom(workspace.get().findBar(), workspace.get())).isTrue();
            assertThat(SwingUtilities.isDescendingFrom(workspace.get().shownHelp(),
                    workspace.get().findBar().helpArea())).isTrue();
            tree.setSelectionRow(1);
        });
        // Angelo 01.12.2026: die leere Hooks-Tabelle nur noch, wo Hooks sind oder „Hooks bearbeiten“ gewählt ist
        await(() -> ProvingGroundWorkspace.PRECONDITIONS.equals(workspace.get().shownCard()));
        SwingUtilities.invokeAndWait(() -> {
            assertThat(workspace.get().viewTabs().tabs().names()).doesNotContain(ProvingGroundWorkspace.HOOKS);
            javax.swing.JPopupMenu menu = workspace.get().menu((ProvingGroundWorkspace.Node)
                    ((javax.swing.tree.DefaultMutableTreeNode) tree.getPathForRow(1).getLastPathComponent())
                            .getUserObject());
            for (java.awt.Component item : menu.getComponents()) {
                if (item instanceof javax.swing.JMenuItem entry
                        && ProvingGroundWorkspace.EDIT_HOOKS.equals(entry.getText())) {
                    entry.doClick();
                }
            }
        });
        await(() -> ProvingGroundWorkspace.HOOKS.equals(workspace.get().shownCard()));
        SwingUtilities.invokeAndWait(() -> {
            assertThat(workspace.get().shownHelp().isVisible()).isTrue();
            assertThat(workspace.get().shownHelp().popup().bodyText()).contains("beforeAll");
            tree.setSelectionRow(0);
        });
        await(() -> ProvingGroundWorkspace.PRECONDITIONS.equals(workspace.get().shownCard()));
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        await(() -> ProvingGroundWorkspace.STEPS.equals(workspace.get().shownCard()));
        SwingUtilities.invokeAndWait(() -> {
            String steps = workspace.get().shownHelp().popup().bodyText();
            assertThat(steps).contains("{{secret.PIN}}").contains("{{otp()}}");
        });
        // Angelo 28.11.2026: Die Ansichten stehen als Symbolknöpfe unten in der Fußleiste neben der Lupe, wie die
        // Reiter der Analysen; der Name steht im Tooltip. Oben bleiben nur die Aktionen (Aufnehmen, Starten …).
        SwingUtilities.invokeAndWait(() -> {
            com.aresstack.spaceharvester.app.ui.PillTabs tabs = workspace.get().viewTabs().tabs();
            assertThat(tabs.names()).containsExactly(ProvingGroundWorkspace.STEPS,
                    ProvingGroundWorkspace.PRECONDITIONS);
            for (String name : tabs.names()) {
                assertThat(SwingUtilities.isDescendingFrom(tabs.button(name), workspace.get().findBar())).isTrue();
                assertThat(tabs.button(name).getIcon()).as(name).isNotNull();
                assertThat(tabs.button(name).getToolTipText()).isEqualTo(name);
            }
            tabs.button(ProvingGroundWorkspace.PRECONDITIONS).doClick();
            assertThat(workspace.get().shownCard()).isEqualTo(ProvingGroundWorkspace.PRECONDITIONS);
            tree.setSelectionRow(0);
        });
        await(() -> workspace.get().viewTabs().tabs().names().contains(ProvingGroundWorkspace.WEBSITE));
        SwingUtilities.invokeAndWait(() -> assertThat(workspace.get().viewTabs().tabs().names()).containsExactly(
                ProvingGroundWorkspace.PRECONDITIONS, ProvingGroundWorkspace.WEBSITE));
        assertThat(ProvingGroundWorkspace.HELP_WEBSITE).contains("Zusatzfeld „otp“").contains("„PIN“");
        assertThat(ProvingGroundWorkspace.HELP_PRECONDITIONS).contains("Vorbedingungen");
    }

    /**
     * Angelo 28.11.2026 (ADR 0050, Schritt 1): Der Java-Code des gewählten Testfalls steht immer sichtbar in der Mitte;
     * die erste Änderung macht ihn zum Java-Testfall mit eigener .java-Datei, Aufnahmen gehen an die Schreibmarke,
     * Übersetzungsfehler stehen an ihrer Zeile.
     */
    @Test
    void theJavaCodeOfTheChosenTestCaseIsShownAndItsFirstEditMakesItAJavaTestCase() throws Exception {
        TestCase recorded = new TestCase("Anmelden", List.of(
                coded("openPage", "Page page = context.newPage();\npage.navigate(\"{{start}}\");"),
                coded("assertText", "assertThat(page.locator(\"#status\")).hasText(\"Angemeldet\");")));
        TestCaseFile.write(recorded, directory.resolve("anmeldung/login.jsonl"));
        TestCase other = new TestCase("Abmelden", List.of(coded("openPage",
                "Page page = context.newPage();\npage.navigate(\"{{start}}abmelden\");")));
        TestCaseFile.write(other, directory.resolve("anmeldung/logout.jsonl"));
        ProjectFile.write(new TestProject("Fachverfahren", null, List.of(), List.of(), null,
                List.of(TestSuite.of("anmeldung", "Anmeldung", List.of(
                        TestCaseEntry.of("login", "Anmelden", "anmeldung/login.jsonl"),
                        TestCaseEntry.of("logout", "Abmelden", "anmeldung/logout.jsonl"))))), directory);
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(directory));
        JTree tree = find(workspace.get(), JTree.class);
        await(() -> tree.getRowCount() == 4);
        CaseCode code = workspace.get().code();

        // Die Anzeige folgt der Auswahl: ohne Testfall kein Code, mit Testfall sein JUnit-Export.
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(1));
        await(() -> workspace.get().gherkin().shown()); // die Suite zeigt ihre Feature-Datei
        assertThat(code.shown()).isFalse();
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        await(() -> code.shown() && code.text().contains("public class AnmeldenTest"));
        assertThat(code.text()).contains("page.navigate(v(\"{{start}}\"));");
        assertThat(code.java()).isFalse();
        assertThat(workspace.get().javaPlate().sentence()).isEmpty();
        // Ein „?“: seine Hilfe erklärt den Java-Code und den gezeigten Reiter (UX 28.11.2026).
        assertThat(workspace.get().shownHelp().popup().bodyText()).contains("Java-Code links")
                .contains("{{secret.PIN}}");
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JTable table = workspace.get().stepsTable();
            java.awt.Component cell = table.prepareRenderer(table.getCellRenderer(1, 3), 1, 3);
            assertThat(((javax.swing.JComponent) cell).getToolTipText()).contains("#status");
        });
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(3));
        await(() -> code.text().contains("public class AbmeldenTest"));

        // Ein Klick auf einen Schritt springt zu seiner Codezeile.
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        await(() -> code.text().contains("public class AnmeldenTest") && workspace.get().steps().getRowCount() == 2);
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JTable table = workspace.get().stepsTable();
            table.setRowSelectionInterval(1, 1);
            javax.swing.text.JTextComponent area = textArea(code.editor());
            String line = lineAt(area, area.getCaretPosition());
            assertThat(line).contains("#status");
        });

        // Erste Änderung: der Testfall wird ein Java-Testfall, die Tabelle zeigt nur noch an.
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.text.JTextComponent area = textArea(code.editor());
            area.setCaretPosition(area.getText().indexOf("page.navigate"));
            area.replaceSelection("// von Hand\n      ");
        });
        workspace.get().flush();
        await(() -> Files.exists(directory.resolve("anmeldung/AnmeldenTest.java")));
        workspace.get().flush();
        TestCaseEntry java = ProjectFile.read(directory).testCase("anmeldung/login");
        assertThat(java.java()).isTrue();
        assertThat(java.javaFile()).isEqualTo("anmeldung/AnmeldenTest.java");
        assertThat(Files.readString(directory.resolve(java.javaFile()))).contains("// von Hand");
        assertThat(workspace.get().steps().isCellEditable(0, 3)).isFalse();
        assertThat(workspace.get().javaPlate().sentence()).isEqualTo(ProvingGroundWorkspace.JAVA_NOTE);
        assertThat(SwingUtilities.isDescendingFrom(code, workspace.get().javaPlate().getParent()))
                .as("die Meldung steht über Code und Schritten").isTrue();
        assertThat(workspace.get().stepsTable().getToolTipText()).isEqualTo(ProvingGroundWorkspace.JAVA_NOTE);
        assertThat(TestCaseFile.read(directory.resolve("anmeldung/login.jsonl")).size())
                .as("die aufgenommenen Schritte bleiben zum Ansehen").isEqualTo(2);

        // Aufnehmen fügt an der Schreibmarke ein.
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.text.JTextComponent area = textArea(code.editor());
            area.setCaretPosition(area.getText().indexOf("// von Hand"));
            workspace.get().rememberRecordingPlace();
            workspace.get().insertRecorded(java, new TestCase("Anmelden", List.of(
                    coded("assertVisible", "assertThat(page.locator(\"#neu\")).isVisible();"))));
        });
        workspace.get().flush();
        assertThat(code.text()).containsSubsequence("assertThat(page.locator(\"#neu\")).isVisible();", "// von Hand");
        await(() -> {
            try {
                return Files.readString(directory.resolve(java.javaFile())).contains("#neu");
            } catch (java.io.IOException notYet) {
                return false;
            }
        });

        // Übersetzungsfehler stehen an ihrer Zeile im Editor, statt dass ein Lauf startet.
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.text.JTextComponent area = textArea(code.editor());
            area.setCaretPosition(area.getText().indexOf("// von Hand"));
            area.replaceSelection("int kaputt = \"kein int\";\n      ");
            workspace.get().runShownCaseAsJUnit();
        });
        await(() -> !code.editor().lineProblems().isEmpty());
        int line = code.editor().lineProblems().get(0).line();
        assertThat(code.text().split("\n", -1)[line - 1]).contains("int kaputt");

        // Ein neuer, leerer Java-Testfall: gleich als Java-Klasse im Projekt.
        SwingUtilities.invokeAndWait(() -> workspace.get().createJavaCase("Von Hand"));
        workspace.get().flush();
        await(() -> {
            try {
                TestCaseEntry made = ProjectFile.read(directory).suite("anmeldung").testCase("von-hand");
                return made != null && made.java() && Files.exists(directory.resolve(made.javaFile()));
            } catch (java.io.IOException notYet) {
                return false;
            }
        });
        await(() -> code.shown() && code.java() && code.text().contains("public class VonHandTest"));
    }

    /**
     * ADR 0050, Schritt 5: Ein Gherkin-Testfall zeigt seinen Text oben und den Java-Schritt der gewählten Zeile
     * darunter; Zeilen ohne Schritt sind „noch nicht umgesetzt“ unterstrichen, „Schritt anlegen“ schreibt ihn, und
     * eine Aufnahme in eine Zeile ohne Schritt legt ihn mit dem aufgenommenen Code an.
     */
    @Test
    void aGherkinTestCaseShowsTheStepOfTheChosenLineAndRecordingWritesTheMissingStep() throws Exception {
        ProjectFile.write(new TestProject("Fachverfahren", null, List.of(), List.of(), null,
                List.of(TestSuite.of("bestellung", "Bestellung", List.of()))), directory);
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(directory));
        JTree tree = find(workspace.get(), JTree.class);
        await(() -> tree.getRowCount() == 2);
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(1));
        SwingUtilities.invokeAndWait(() -> workspace.get().createGherkinCase("Apfel kaufen"));
        workspace.get().flush();
        GherkinCode gherkin = workspace.get().gherkin();
        // Angelo 01.12.2026: die Suite ist das Feature, der Testfall ein Szenario darin
        await(() -> gherkin.shown() && gherkin.featureText().contains("Funktionalität: Bestellung")
                && gherkin.featureText().contains("Szenario: Apfel kaufen"));
        TestCaseEntry made = ProjectFile.read(directory).suite("bestellung").testCase("apfel-kaufen");
        assertThat(made.featureFile()).isEqualTo("bestellung/bestellung.feature");
        assertThat(Files.readString(directory.resolve(made.featureFile()))).startsWith("# language: de");

        // Zwei Zeilen ohne Schritt: beide unterstrichen, ohne dass die Schreibmarke springt.
        DocumentEditorAccess feature = new DocumentEditorAccess(gherkin);
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.text.JTextComponent area = feature.area();
            area.setCaretPosition(area.getText().length());
            area.replaceSelection("    Wenn ich nach \"Apfel\" suche\n    Dann steht 1 Artikel im Korb\n");
        });
        await(() -> feature.editor().lineProblems().size() == 2);
        assertThat(feature.editor().lineProblems()).allMatch(p -> p.message().equals(GherkinCode.NOT_DONE));

        // „Schritt anlegen“ für die Zeile der Schreibmarke: der Schritt steht in schritte/Schritte.java.
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.text.JTextComponent area = feature.area();
            area.setCaretPosition(area.getText().indexOf("Wenn ich nach"));
        });
        await(() -> GherkinCode.NOT_DONE.equals(feature.plate().sentence()));
        SwingUtilities.invokeAndWait(() -> feature.plate().clickAction());
        await(() -> feature.editor().lineProblems().size() == 1);
        await(() -> Files.exists(directory.resolve("schritte/Schritte.java")));
        await(() -> {
            try {
                return Files.readString(directory.resolve("schritte/Schritte.java"))
                        .contains("@Wenn(\"ich nach \\\"Apfel\\\" suche\")");
            } catch (java.io.IOException notYet) {
                return false;
            }
        });

        // Aufnahme in die Zeile ohne Schritt: der Schritt entsteht mit dem aufgenommenen Code.
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.text.JTextComponent area = feature.area();
            area.setCaretPosition(area.getText().indexOf("Dann steht"));
            assertThat(workspace.get().rememberRecordingLine()).isTrue();
            workspace.get().insertRecordedStep(made, new TestCase("Apfel kaufen", List.of(
                    coded("assertText", "assertThat(page.locator(\"#korb\")).hasText(\"1\");"))));
        });
        await(() -> feature.editor().lineProblems().isEmpty());
        await(() -> {
            try {
                String steps = Files.readString(directory.resolve("schritte/Schritte.java"));
                return steps.contains("@Dann(\"steht 1 Artikel im Korb\")") && steps.contains("#korb");
            } catch (java.io.IOException notYet) {
                return false;
            }
        });
        String steps = Files.readString(directory.resolve("schritte/Schritte.java"));
        assertThat(com.aresstack.spaceharvester.provingground.gherkin.GherkinRun.check(List.of(steps))).isEmpty();

        // Export als Cucumber-Paket: Feature, Schritte, Start- und Browserklasse im gewählten Ordner.
        Path target = directory.resolve("export");
        SwingUtilities.invokeAndWait(() -> workspace.get().writeCucumberExport(target));
        await(() -> Files.exists(target.resolve("src/test/java/CucumberTest.java")));
        assertThat(Files.readString(target.resolve("src/test/resources/features/bestellung/bestellung.feature")))
                .contains("Dann steht 1 Artikel im Korb");
        assertThat(target.resolve("src/test/java/schritte/Schritte.java")).exists();
        assertThat(target.resolve("build.gradle")).exists();
    }

    /** Was der Test am Gherkin-Editor anfasst. */
    private record DocumentEditorAccess(GherkinCode gherkin) {
        com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor editor() {
            return gherkin.featureEditor();
        }

        javax.swing.text.JTextComponent area() {
            return textArea(editor());
        }

        com.aresstack.spaceharvester.app.ui.controls.MessagePlate plate() {
            return gherkin.plate();
        }
    }

    /**
     * Nachtrag 1b, A: Ein aufgenommener Testfall, den ein anderer als Vorbedingung benutzt, wird durch Tippen nicht
     * zum Java-Testfall (der abhängige liefe sonst nicht mehr); er lässt sich als Java-Testfall kopieren, die Auswahl
     * der Vorbedingungen bietet keine Java-Testfälle an, und ein Java-Testfall aus einer Aufnahme geht zurück.
     */
    @Test
    void aPreconditionOthersUseStaysRecordedAndCanBeCopiedAsJavaWhichCanGoBackToItsRecording() throws Exception {
        TestCase recorded = new TestCase("Anmelden", List.of(
                coded("openPage", "Page page = context.newPage();\npage.navigate(\"{{start}}\");"),
                coded("assertText", "assertThat(page.locator(\"#status\")).hasText(\"Angemeldet\");")));
        TestCaseFile.write(recorded, directory.resolve("anmeldung/login.jsonl"));
        TestCaseFile.write(new TestCase("Konto", List.of(coded("openPage",
                "Page page = context.newPage();\npage.navigate(\"{{start}}konto\");"))),
                directory.resolve("anmeldung/konto.jsonl"));
        ProjectFile.write(new TestProject("Fachverfahren", null, List.of(), List.of(), null,
                List.of(TestSuite.of("anmeldung", "Anmeldung", List.of(
                        TestCaseEntry.of("login", "Anmelden", "anmeldung/login.jsonl"),
                        TestCaseEntry.of("konto", "Konto", "anmeldung/konto.jsonl")
                                .withPreconditions(List.of("anmeldung/login")))))), directory);
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(directory));
        JTree tree = find(workspace.get(), JTree.class);
        await(() -> tree.getRowCount() == 4);
        CaseCode code = workspace.get().code();

        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        await(() -> code.shown() && code.text().contains("public class AnmeldenTest"));
        await(() -> workspace.get().javaPlate().sentence().contains("Vorbedingung von Anmeldung › Konto"));
        SwingUtilities.invokeAndWait(() -> assertThat(textArea(code.editor()))
                .as("benutzte Vorbedingung: kein bearbeitbarer Code").isNull());
        SwingUtilities.invokeAndWait(() -> code.insert(0, "// von Hand\n"));
        workspace.get().flush();
        TestProject read = ProjectFile.read(directory);
        assertThat(read.testCase("anmeldung/login").java()).as("bleibt eine Aufnahme").isFalse();
        assertThat(code.java()).isFalse();
        // der abhängige Testfall läuft weiter: seine Vorbedingung ist abspielbar
        assertThat(ProjectRunner.export(read, ProjectRunner.files(directory), "anmeldung/konto",
                new com.aresstack.spaceharvester.provingground.player.JUnitExport.Launch(true, "", "", 0)).export()
                .source()).contains("{{start}}konto");

        // Kopieren: ein neuer Java-Testfall mit eigener Aufnahme und eigener .java-Datei; das Original bleibt.
        SwingUtilities.invokeAndWait(() -> workspace.get().javaPlate().clickAction());
        workspace.get().flush();
        await(() -> {
            try {
                return ProjectFile.read(directory).suite("anmeldung").cases().size() == 3;
            } catch (java.io.IOException notYet) {
                return false;
            }
        });
        read = ProjectFile.read(directory);
        TestCaseEntry copy = read.suite("anmeldung").cases().get(2);
        assertThat(copy.name()).isEqualTo("Anmelden (Java)");
        assertThat(copy.java()).isTrue();
        assertThat(Files.readString(directory.resolve(copy.javaFile()))).contains("public class AnmeldenTest");
        assertThat(TestCaseFile.read(directory.resolve(copy.file())).size()).isEqualTo(2);
        assertThat(read.testCase("anmeldung/login").java()).isFalse();

        // Die Auswahl der Vorbedingungen bietet den Java-Testfall nicht an.
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(3));
        await(() -> workspace.get().shownCard() != null);
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JComboBox<PreconditionsEditor.Item> choices = workspace.get().preconditions().choices();
            List<String> offered = new java.util.ArrayList<>();
            for (int i = 0; i < choices.getItemCount(); i++) {
                offered.add(choices.getItemAt(i).reference());
            }
            assertThat(offered).contains("anmeldung/login").doesNotContain("anmeldung/" + copy.id());
        });

        // Zurückstellen: der Java-Testfall aus einer Aufnahme spielt wieder seine Schritte, die Datei bleibt liegen.
        int copyRow = 4;
        await(() -> tree.getRowCount() == 5);
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(copyRow));
        await(() -> code.java() && workspace.get().javaPlate().sentence().equals(ProvingGroundWorkspace.JAVA_NOTE));
        SwingUtilities.invokeAndWait(() -> workspace.get().backToRecording(false));
        workspace.get().flush();
        await(() -> {
            try {
                return !ProjectFile.read(directory).testCase("anmeldung/" + copy.id()).java();
            } catch (java.io.IOException notYet) {
                return false;
            }
        });
        assertThat(Files.exists(directory.resolve(copy.javaFile()))).as("die Java-Datei bleibt liegen").isTrue();
    }

    /**
     * Nachtrag 1b, C2 and C3: the copy as Java takes the original's reference images along (its first run compares
     * instead of writing new ones), and steps that stay only a comment are named at once, on copying as on becoming
     * Java by typing.
     */
    @Test
    void goingToJavaKeepsTheReferenceImagesAndNamesWhatIsNotTakenOver() throws Exception {
        TestCase recorded = new TestCase("Anmelden", List.of(
                coded("openPage", "Page page = context.newPage();\npage.navigate(\"{{start}}\");"),
                TestStep.assertScreenshot("p", null, "start"),
                coded("fill", "page.locator(\"#name\").fill(\"{{text('#alt')}}\");")));
        TestCaseFile.write(recorded, directory.resolve("anmeldung/login.jsonl"));
        Path reference = directory.resolve("anmeldung/login-snapshots/start-chromium-linux.png");
        Files.createDirectories(reference.getParent());
        Files.write(reference, new byte[] {1, 2, 3});
        TestCaseFile.write(new TestCase("Konto", List.of(coded("openPage",
                "Page page = context.newPage();\npage.navigate(\"{{start}}konto\");"))),
                directory.resolve("anmeldung/konto.jsonl"));
        TestCaseFile.write(recorded, directory.resolve("anmeldung/frei.jsonl"));
        ProjectFile.write(new TestProject("Fachverfahren", null, List.of(), List.of(), null,
                List.of(TestSuite.of("anmeldung", "Anmeldung", List.of(
                        TestCaseEntry.of("login", "Anmelden", "anmeldung/login.jsonl"),
                        TestCaseEntry.of("konto", "Konto", "anmeldung/konto.jsonl")
                                .withPreconditions(List.of("anmeldung/login")),
                        TestCaseEntry.of("frei", "Frei", "anmeldung/frei.jsonl"))))), directory);
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> directory)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(directory));
        JTree tree = find(workspace.get(), JTree.class);
        await(() -> tree.getRowCount() == 5);
        CaseCode code = workspace.get().code();
        com.aresstack.spaceharvester.app.ui.controls.StatusLabel status =
                (com.aresstack.spaceharvester.app.ui.controls.StatusLabel) workspace.get().statusLine();

        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        await(() -> code.shown() && workspace.get().javaPlate().sentence().contains("Vorbedingung von"));
        SwingUtilities.invokeAndWait(() -> workspace.get().javaPlate().clickAction());
        workspace.get().flush();
        await(() -> status.note() != null && status.note().text().startsWith("Java-Testfall angelegt"));
        assertThat(status.note().text()).contains(ProvingGroundWorkspace.NOT_TAKEN.strip()).contains("3. ")
                .doesNotContain("Bildvergleich");
        assertThat(status.note().tone()).isEqualTo(com.aresstack.spaceharvester.app.ui.controls.StatusNote.Tone.WARNING);
        TestCaseEntry copy = ProjectFile.read(directory).suite("anmeldung").cases().get(3);
        Path copied = ProjectFile.screenshotReferences(directory, copy).resolve("start-chromium-linux.png");
        assertThat(copied).as("die Referenzbilder gehen mit").exists();
        assertThat(Files.readAllBytes(copied)).containsExactly(1, 2, 3);
        assertThat(reference).as("das Original bleibt").exists();

        // becoming Java by typing names the same at once
        await(() -> tree.getRowCount() == 6);
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(4));
        await(() -> code.shown() && code.text().contains("public class FreiTest"));
        SwingUtilities.invokeAndWait(() -> code.insert(0, "// von Hand\n"));
        workspace.get().flush();
        await(() -> status.note() != null && status.note().text().startsWith("Java-Testfall angelegt: anmeldung/Frei"));
        assertThat(status.note().text()).contains(ProvingGroundWorkspace.NOT_TAKEN.strip()).contains("3. ");
    }

    private static TestStep coded(String name, String code) {
        com.google.gson.JsonObject action = new com.google.gson.JsonObject();
        action.addProperty("name", name);
        return TestStep.action("p", action).withCode(code);
    }

    private static javax.swing.text.JTextComponent textArea(java.awt.Container root) {
        for (java.awt.Component child : root.getComponents()) {
            if (child instanceof org.fife.ui.rsyntaxtextarea.RSyntaxTextArea area && area.isEditable()) {
                return area;
            }
            if (child instanceof java.awt.Container container) {
                javax.swing.text.JTextComponent found = textArea(container);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String lineAt(javax.swing.text.JTextComponent area, int offset) {
        String text = area.getText();
        int start = text.lastIndexOf('\n', Math.max(0, offset - 1)) + 1;
        int end = text.indexOf('\n', offset);
        return text.substring(start, end < 0 ? text.length() : end);
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        boolean[] met = new boolean[1];
        while (System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> met[0] = condition.getAsBoolean());
            if (met[0]) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("condition not met in time");
    }

    private static void layoutAll(java.awt.Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                layoutAll(child);
            }
        }
    }

    private static <T> T find(java.awt.Container root, Class<T> type) {
        for (java.awt.Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof java.awt.Container inner) {
                T found = find(inner, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
