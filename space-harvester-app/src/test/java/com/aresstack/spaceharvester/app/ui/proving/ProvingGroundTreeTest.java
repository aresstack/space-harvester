package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.ui.controls.NavigationTree;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTreeIcons;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Angelo 01.12.2026: mehrere Testprojekte, die Suite von Anfang an ein Ordner und zugleich ihre Feature-Datei, darunter
 * getrennt die Java-Schritte (Glue), Kontextmenü, Umbenennen und Löschen an allen Knoten, Hooks nur wo welche sind.
 */
class ProvingGroundTreeTest {

    @TempDir
    Path temp;

    @Test
    void severalProjectsShowSideBySideAndANewOneCanBeCreated() throws Exception {
        Path first = temp.resolve("erstes");
        Path second = temp.resolve("zweites");
        ProjectFile.write(TestProject.of("Erstes", List.of(TestSuite.of("bla", "bla", List.of()))), first);
        ProjectFile.write(TestProject.of("Zweites", List.of()), second);
        Files.createDirectories(temp.resolve("20261201-120000")); // Ausgabe eines Laufs, kein Projekt

        ProvingGroundWorkspace workspace = workspace(first);
        NavigationTree tree = tree(workspace);
        await(() -> labels(tree).equals(List.of("Erstes", "bla", "Zweites")));

        // eine leere Suite ist ein Ordner, nicht erst mit dem ersten Testfall
        SwingUtilities.invokeAndWait(() -> {
            JLabel row = (JLabel) tree.getCellRenderer().getTreeCellRendererComponent(tree,
                    tree.getPathForRow(1).getLastPathComponent(), false, false, true, 1, false);
            assertThat(row.getIcon()).isSameAs(NavigationTreeIcons.FOLDER);
        });

        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        await(() -> second.equals(workspace.directory()));

        SwingUtilities.invokeAndWait(() -> workspace.createProject("Drittes Projekt"));
        await(() -> labels(tree).contains("Drittes Projekt"));
        assertThat(ProjectFile.read(temp.resolve("drittes-projekt")).name()).isEqualTo("Drittes Projekt");
        assertThat(workspace.directory()).isEqualTo(temp.resolve("drittes-projekt"));

        SwingUtilities.invokeAndWait(() -> {
            List<String> items = items(workspace.menu(null));
            assertThat(items).containsExactly(ProvingGroundWorkspace.NEW_PROJECT);
        });
    }

    @Test
    void theSuiteIsItsFeatureFileWithItsScenariosAndItsGlueBelow() throws Exception {
        Path project = temp.resolve("projekt");
        ProjectFile.write(TestProject.of("Fachverfahren", List.of()), project);
        ProvingGroundWorkspace workspace = workspace(project);
        NavigationTree tree = tree(workspace);
        await(() -> labels(tree).equals(List.of("Fachverfahren")));

        SwingUtilities.invokeAndWait(() -> workspace.createSuite("Konto"));
        await(() -> labels(tree).equals(List.of("Fachverfahren", "Konto", ProvingGroundWorkspace.GLUE)));
        assertThat(ProjectFile.read(project).suite("konto").featureFile()).isEqualTo("konto/konto.feature");
        assertThat(Files.readString(project.resolve("konto/konto.feature"))).contains("Funktionalität: Konto");

        // die Suite zeigt ihre Feature-Datei statt der leeren Hooks-Tabelle
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(1));
        await(() -> workspace.gherkin().shown()
                && "konto/konto.feature".equals(workspace.gherkin().featureLocation()));
        assertThat(workspace.currentViews()).doesNotContain(ProvingGroundWorkspace.HOOKS);
        assertThat(workspace.gherkin().featureText()).contains("Funktionalität: Konto");

        // ein neuer Gherkin-Testfall ist ein Szenario in der Feature-Datei der Suite
        SwingUtilities.invokeAndWait(() -> workspace.createGherkinCase("Einloggen"));
        workspace.flush();
        await(() -> labels(tree).equals(List.of("Fachverfahren", "Konto", "Einloggen",
                ProvingGroundWorkspace.GLUE)));
        TestCaseEntry entry = ProjectFile.read(project).suite("konto").testCase("einloggen");
        assertThat(entry.featureFile()).isEqualTo("konto/konto.feature");
        assertThat(Files.readString(project.resolve("konto/konto.feature"))).contains("Szenario: Einloggen");

        // eine Schritt-Datei liegt im Glue-Ordner, nie auf einer Ebene mit dem Feature
        SwingUtilities.invokeAndWait(() -> workspace.createStepFile("kontoSchritte"));
        workspace.flush();
        await(() -> labels(tree).equals(List.of("Fachverfahren", "Konto", "Einloggen",
                ProvingGroundWorkspace.GLUE, "KontoSchritte.java")));
        assertThat(project.resolve("schritte/KontoSchritte.java")).exists();
        await(() -> workspace.stepCode().shown() && workspace.stepCode().text().contains("class KontoSchritte"));

        // Kontextmenü, Umbenennen: der Glue-Ordner ist der einzige Knoten ohne Umbenennen
        SwingUtilities.invokeAndWait(() -> {
            assertThat(tree.renamable(tree.getPathForRow(3))).isFalse();
            assertThat(tree.renamable(tree.getPathForRow(1))).isTrue();
            assertThat(items(workspace.menu(node(tree, 1)))).contains(ProvingGroundWorkspace.NEW_GHERKIN_CASE,
                    ProvingGroundWorkspace.NEW_STEP_FILE, ProvingGroundWorkspace.EDIT_HOOKS,
                    ProvingGroundWorkspace.RENAME, ProvingGroundWorkspace.DELETE_NODE);
            assertThat(items(workspace.menu(node(tree, 0)))).contains(ProvingGroundWorkspace.NEW_SUITE,
                    ProvingGroundWorkspace.NEW_PROJECT, ProvingGroundWorkspace.RENAME);
        });

        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        SwingUtilities.invokeAndWait(() -> workspace.rename(node(tree, 2), "Anmelden"));
        workspace.flush();
        await(() -> labels(tree).contains("Anmelden"));
        assertThat(ProjectFile.read(project).suite("konto").testCase("einloggen").name()).isEqualTo("Anmelden");
        await(() -> readQuietly(project.resolve("konto/konto.feature")).contains("Szenario: Anmelden"));

        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(1));
        SwingUtilities.invokeAndWait(() -> workspace.rename(node(tree, 1), "Konten"));
        workspace.flush();
        await(() -> labels(tree).contains("Konten"));
        await(() -> readQuietly(project.resolve("konto/konto.feature")).contains("Funktionalität: Konten"));

        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(4));
        SwingUtilities.invokeAndWait(() -> workspace.rename(node(tree, 4), "Konto"));
        workspace.flush();
        await(() -> labels(tree).contains("Konto.java"));
        assertThat(Files.readString(project.resolve("schritte/Konto.java"))).contains("class Konto");
        assertThat(project.resolve("schritte/KontoSchritte.java")).doesNotExist();

        // Hooks bearbeiten zeigt die Hooks auch, solange sie leer sind
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(1));
        await(() -> workspace.gherkin().shown());
        SwingUtilities.invokeAndWait(() -> menuItem(workspace.menu(node(tree, 1)), ProvingGroundWorkspace.EDIT_HOOKS)
                .doClick());
        await(() -> workspace.currentViews() != null
                && workspace.currentViews().contains(ProvingGroundWorkspace.HOOKS)
                && ProvingGroundWorkspace.HOOKS.equals(workspace.shownCard()));

        // Löschen: das Szenario verschwindet aus der Feature-Datei
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(2));
        SwingUtilities.invokeAndWait(() -> workspace.delete(node(tree, 2)));
        workspace.flush();
        await(() -> !labels(tree).contains("Anmelden"));
        assertThat(ProjectFile.read(project).suite("konto").cases()).isEmpty();
        await(() -> !readQuietly(project.resolve("konto/konto.feature")).contains("Szenario"));
    }

    @Test
    void aSuiteRefusesASecondScenarioOfTheSameName() throws Exception {
        Path project = temp.resolve("projekt");
        ProjectFile.write(TestProject.of("Fachverfahren", List.of()), project);
        ProvingGroundWorkspace workspace = workspace(project);
        NavigationTree tree = tree(workspace);
        SwingUtilities.invokeAndWait(() -> workspace.createSuite("Konto"));
        await(() -> labels(tree).equals(List.of("Fachverfahren", "Konto", ProvingGroundWorkspace.GLUE)));
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(1));
        SwingUtilities.invokeAndWait(() -> workspace.createGherkinCase("Einloggen"));
        workspace.flush();
        await(() -> labels(tree).contains("Einloggen"));

        // Testfälle finden ihr Szenario über den Namen: ein zweites „Einloggen“ träfe das erste
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(1));
        SwingUtilities.invokeAndWait(() -> workspace.createGherkinCase(" Einloggen "));
        workspace.flush();
        assertThat(ProjectFile.read(project).suite("konto").cases()).hasSize(1);
        assertThat(Files.readString(project.resolve("konto/konto.feature")).split("Szenario:", -1)).hasSize(2);

        SwingUtilities.invokeAndWait(() -> workspace.createGherkinCase("Ausloggen"));
        workspace.flush();
        await(() -> labels(tree).contains("Ausloggen"));
        int row = labels(tree).indexOf("Ausloggen");
        SwingUtilities.invokeAndWait(() -> workspace.rename(node(tree, row), "Einloggen"));
        workspace.flush();
        assertThat(ProjectFile.read(project).suite("konto").cases()).extracting(TestCaseEntry::name)
                .containsExactlyInAnyOrder("Einloggen", "Ausloggen");
    }

    private ProvingGroundWorkspace workspace(Path project) throws Exception {
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> temp)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(project));
        await(() -> project.equals(workspace.get().directory()));
        return workspace.get();
    }

    private static NavigationTree tree(ProvingGroundWorkspace workspace) {
        return find(workspace, NavigationTree.class);
    }

    private static ProvingGroundWorkspace.Node node(NavigationTree tree, int row) {
        TreePath path = tree.getPathForRow(row);
        return (ProvingGroundWorkspace.Node) ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
    }

    private static List<String> labels(NavigationTree tree) {
        List<String> labels = new ArrayList<>();
        for (int row = 0; row < tree.getRowCount(); row++) {
            labels.add(String.valueOf(((DefaultMutableTreeNode) tree.getPathForRow(row).getLastPathComponent())
                    .getUserObject()));
        }
        return labels;
    }

    private static List<String> items(JPopupMenu menu) {
        List<String> items = new ArrayList<>();
        for (java.awt.Component each : menu.getComponents()) {
            if (each instanceof JMenuItem item) {
                items.add(item.getText());
            }
        }
        return items;
    }

    private static JMenuItem menuItem(JPopupMenu menu, String text) {
        for (java.awt.Component each : menu.getComponents()) {
            if (each instanceof JMenuItem item && text.equals(item.getText())) {
                return item;
            }
        }
        throw new AssertionError("kein Eintrag " + text);
    }

    private static String readQuietly(Path file) {
        try {
            return Files.readString(file);
        } catch (java.io.IOException missing) {
            return "";
        }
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
