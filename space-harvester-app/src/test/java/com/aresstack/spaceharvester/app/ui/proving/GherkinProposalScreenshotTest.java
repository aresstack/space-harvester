package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.session.GherkinDraft;
import com.aresstack.spaceharvester.provingground.session.SessionEntry;
import com.aresstack.spaceharvester.provingground.session.SessionLog;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * Bildschirmfotos des Gherkin-Vorschlags aus einer erzählten Sitzung (ADR 0050, Schritt 8) zur Sichtprüfung: ohne
 * Vorschlag, und mit beiden Stufen, wie der Chat sie anlegt. Erfundene Sitzung. Läuft nur mit {@code SCREENSHOTS_DIR}
 * und Bildschirm (Xvfb).
 */
class GherkinProposalScreenshotTest {

    @TempDir
    Path data;

    private static TestStep step(String name, String selector, String code) {
        JsonObject action = new JsonObject();
        action.addProperty("name", name);
        action.addProperty("selector", selector);
        return TestStep.action("page@1", action).withCode(code);
    }

    @Test
    void renderProposal() throws Exception {
        String directory = System.getenv("SCREENSHOTS_DIR");
        Assumptions.assumeTrue(directory != null && !directory.isBlank());
        System.setProperty("java.awt.headless", "false");
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless(), "braucht einen Bildschirm (Xvfb)");
        Path out = Path.of(directory);
        Files.createDirectories(out);

        Path project = data.resolve("kunden");
        Path log = project.resolve(SessionLog.FOLDER).resolve("20261201-101500" + SessionLog.EXTENSION);
        Files.createDirectories(log.getParent());
        TestStep open = TestStep.navigate("page@1", "https://kunden.example/liste")
                .withCode("page.navigate(\"https://kunden.example/liste\");");
        TestStep number = step("fill", "internal:label=\"Kundennummer\"i",
                "page.getByLabel(\"Kundennummer\").fill(\"42\");");
        TestStep show = step("click", "internal:role=button[name=\"Aufrufen\"i]",
                "page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(\"Aufrufen\")).click();");
        TestStep remove = step("click", "internal:role=button[name=\"Entfernen\"i]",
                "page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(\"Entfernen\")).click();");
        try (SessionLog writer = SessionLog.open(log, 0, null)) {
            for (SessionEntry entry : List.of(new SessionEntry.Started(1_000, "Kundenverwaltung", "sachbearbeitung"),
                    new SessionEntry.Remark(1_200, 2_000, "Gegeben sei ein Kunde 42", true),
                    new SessionEntry.Action(2_000, open, "https://kunden.example/liste"),
                    new SessionEntry.Remark(2_500, 4_000, "und wenn ich den Kunden 42 aufrufe", true),
                    new SessionEntry.Action(3_000, number, "https://kunden.example/liste"),
                    new SessionEntry.Action(3_500, show, "https://kunden.example/liste"),
                    new SessionEntry.Remark(4_500, 6_000, "und den Button Entfernen drücke, dann wird der Kunde "
                            + "gelöscht", true),
                    new SessionEntry.Action(5_000, remove, "https://kunden.example/kunde/42"),
                    new SessionEntry.Feedback(6_500, true, null))) {
                writer.append(entry);
            }
        }
        List<String> asked = new ArrayList<>();
        GherkinProposalPanel.Actions actions = new GherkinProposalPanel.Actions() {
            @Override
            public boolean ask(String question) {
                return asked.add(question);
            }

            @Override
            public void run(Path session, GherkinDraft draft) {
            }
        };
        var io = Executors.newSingleThreadExecutor();
        JFrame[] frame = new JFrame[1];
        GherkinProposalPanel[] panel = new GherkinProposalPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new GherkinProposalPanel(project, List.of(log), log, io, () -> 0, actions);
            frame[0] = new JFrame(GherkinProposalPanel.TITLE);
            frame[0].setContentPane(panel[0]);
            frame[0].setSize(1400, 900);
            frame[0].setVisible(true);
        });
        settle();
        SwingUtilities.invokeAndWait(() -> write(panel[0], out.resolve("8-vorschlag-leer.png")));

        // so wie der Chat es anlegt: Stufe 1 und Stufe 2
        GherkinDraft.ofSteps(List.of(
                        new GherkinDraft.Step("Angenommen", "ein Kunde 42", List.of(1)),
                        new GherkinDraft.Step("Wenn", "ich den Kunden 42 aufrufe", List.of(2, 3)),
                        new GherkinDraft.Step("Und", "den Button \"Entfernen\" drücke", List.of(4))), "modell", 1)
                .withFeature("Kunden löschen", List.of(new GherkinDraft.Scenario("Kunde löschen", List.of(
                        new GherkinDraft.Line("Angenommen", "ein Kunde 42"),
                        new GherkinDraft.Line("Wenn", "ich den Kunden 7 aufrufe"),
                        new GherkinDraft.Line("Und", "den Button \"Entfernen\" drücke"),
                        new GherkinDraft.Line("Dann", "wird der Kunde gelöscht")))), "modell", 2)
                .withStepsStatus(GherkinDraft.Status.ACCEPTED, 3)
                .write(log);
        SwingUtilities.invokeAndWait(() -> panel[0].reload(log));
        settle();
        settle();
        SwingUtilities.invokeAndWait(() -> write(panel[0], out.resolve("8-vorschlag-zwei-stufen.png")));
        SwingUtilities.invokeAndWait(() -> {
            panel[0].askFeature.doClick();
            frame[0].dispose();
        });
        io.shutdown();
        if (!asked.equals(List.of(GherkinProposalPanel.featureQuestion("20261201-101500")))) {
            throw new AssertionError(asked);
        }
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
            BufferedImage image = new BufferedImage(component.getWidth(), component.getHeight(),
                    BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            g.setColor(com.aresstack.spaceharvester.app.ui.Comic.SURFACE);
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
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
