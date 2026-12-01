package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.ui.controls.NavigationTree;
import com.aresstack.spaceharvester.provingground.gherkin.FeatureTemplate;
import com.aresstack.spaceharvester.provingground.gherkin.FeatureText;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Bildschirmfotos des Testprojekt-Baums (Angelo 01.12.2026) zur Sichtprüfung: mehrere Projekte, die Suite zeigt ihre
 * Feature-Datei, darunter der Glue-Ordner mit den Java-Schritten, das Kontextmenü und das Umbenennen im Baum.
 * Erfundene Inhalte. Läuft nur mit {@code SCREENSHOTS_DIR} und Bildschirm (Xvfb).
 */
class ProvingTreeScreenshotTest {

    @TempDir
    Path data;

    @Test
    void renderTree() throws Exception {
        String directory = System.getenv("SCREENSHOTS_DIR");
        Assumptions.assumeTrue(directory != null && !directory.isBlank());
        System.setProperty("java.awt.headless", "false");
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless(), "braucht einen Bildschirm (Xvfb)");
        Path out = Path.of(directory);
        Files.createDirectories(out);

        Path folder = data.resolve("proving-ground");
        Path shop = folder.resolve("obstladen");
        String feature = FeatureTemplate.feature("Anmeldung")
                + "\n  Szenario: Gültiges Passwort\n    Angenommen ich bin auf der Anmeldeseite\n"
                + "    Wenn ich mich als \"kasse\" anmelde\n    Dann sehe ich die Kasse\n"
                + "\n  Szenario: Falsches Passwort\n    Angenommen ich bin auf der Anmeldeseite\n"
                + "    Wenn ich ein falsches Passwort eingebe\n    Dann sehe ich \"Anmeldung fehlgeschlagen\"\n";
        ProjectFile.writeText(shop, "anmeldung/anmeldung.feature", feature);
        ProjectFile.writeStep(shop, "AnmeldungSchritte", """
                package schritte;

                import io.cucumber.java.de.Angenommen;
                import io.cucumber.java.de.Wenn;

                public class AnmeldungSchritte {

                    @Angenommen("ich bin auf der Anmeldeseite")
                    public void anmeldeseite() {
                        Browser.page().navigate(Browser.value("{{user.url}}"));
                    }

                    @Wenn("ich mich als {string} anmelde")
                    public void anmelden(String rolle) {
                        Browser.logIn(rolle);
                    }
                }
                """);
        ProjectFile.writeText(shop, "kasse/kasse.feature", FeatureText.withScenario(
                FeatureTemplate.feature("Kasse"), "Bon drucken"));
        TestSuite login = TestSuite.of("anmeldung", "Anmeldung", List.of(
                TestCaseEntry.of("gueltig", "Gültiges Passwort", "anmeldung/gueltig.jsonl")
                        .withFeatureFile("anmeldung/anmeldung.feature"),
                TestCaseEntry.of("falsch", "Falsches Passwort", "anmeldung/falsch.jsonl")
                        .withFeatureFile("anmeldung/anmeldung.feature"))).withFeatureFile("anmeldung/anmeldung.feature");
        TestSuite till = TestSuite.of("kasse", "Kasse", List.of(
                TestCaseEntry.of("bon", "Bon drucken", "kasse/bon.jsonl").withFeatureFile("kasse/kasse.feature")))
                .withFeatureFile("kasse/kasse.feature");
        ProjectFile.write(TestProject.of("Obstladen", List.of(login, till)), shop);
        ProjectFile.write(TestProject.of("Gemüsestand", List.of(TestSuite.of("lager", "Lager", List.of()))),
                folder.resolve("gemuesestand"));

        JFrame[] frame = new JFrame[1];
        ProvingGroundWorkspace[] workspace = new ProvingGroundWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new ProvingGroundWorkspace(() -> null, () -> data);
            frame[0] = new JFrame("Space Harvester");
            frame[0].setContentPane(workspace[0]);
            frame[0].setSize(1500, 820);
            frame[0].setVisible(true);
            workspace[0].open(shop);
        });
        settle();
        NavigationTree tree = find(workspace[0], NavigationTree.class);
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(row(tree, "Anmeldung")));
        settle();
        SwingUtilities.invokeAndWait(() -> write(frame[0].getRootPane(), out.resolve("baum-suite-feature.png")));

        JPopupMenu[] menu = new JPopupMenu[1];
        SwingUtilities.invokeAndWait(() -> {
            Rectangle row = tree.getRowBounds(row(tree, "Anmeldung"));
            menu[0] = workspace[0].menu(node(tree, row(tree, "Anmeldung")));
            menu[0].show(tree, row.x + 40, row.y + row.height);
        });
        settle();
        SwingUtilities.invokeAndWait(() -> write(frame[0].getRootPane(), out.resolve("baum-kontextmenue.png")));
        SwingUtilities.invokeAndWait(() -> menu[0].setVisible(false));
        settle();

        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(row(tree, "AnmeldungSchritte.java")));
        settle();
        SwingUtilities.invokeAndWait(() -> write(frame[0].getRootPane(), out.resolve("baum-glue-schritte.png")));

        SwingUtilities.invokeAndWait(() -> {
            tree.setSelectionRow(row(tree, "Gültiges Passwort"));
        });
        settle();
        SwingUtilities.invokeAndWait(() -> tree.rename(tree.getPathForRow(row(tree, "Gültiges Passwort")), null));
        settle();
        SwingUtilities.invokeAndWait(() -> write(frame[0].getRootPane(), out.resolve("baum-umbenennen.png")));
        SwingUtilities.invokeAndWait(() -> {
            tree.cancelEditing();
            frame[0].dispose();
        });
    }

    private static ProvingGroundWorkspace.Node node(NavigationTree tree, int row) {
        return (ProvingGroundWorkspace.Node) ((DefaultMutableTreeNode) tree.getPathForRow(row).getLastPathComponent())
                .getUserObject();
    }

    private static int row(NavigationTree tree, String label) {
        for (int row = 0; row < tree.getRowCount(); row++) {
            if (label.equals(String.valueOf(((DefaultMutableTreeNode) tree.getPathForRow(row).getLastPathComponent())
                    .getUserObject()))) {
                return row;
            }
        }
        throw new AssertionError("keine Zeile " + label);
    }

    private static <T> T find(Container root, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof Container container) {
                T found = find(container, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void settle() throws Exception {
        for (int i = 0; i < 8; i++) {
            SwingUtilities.invokeAndWait(() -> { });
            Thread.sleep(150);
        }
    }

    private static void write(JComponent component, Path file) {
        try {
            component.validate();
            int scale = 2;
            BufferedImage image = new BufferedImage(component.getWidth() * scale, component.getHeight() * scale,
                    BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            g.scale(scale, scale);
            g.setColor(com.aresstack.spaceharvester.app.ui.Comic.SURFACE);
            g.fillRect(0, 0, component.getWidth(), component.getHeight());
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            component.paint(g);
            g.dispose();
            ImageIO.write(image, "png", file.toFile());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
