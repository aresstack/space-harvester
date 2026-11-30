package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.proving.WebsiteBook;
import com.aresstack.spaceharvester.app.ui.PasswordDialogs;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.site.PasswordChange;
import com.aresstack.spaceharvester.provingground.site.PasswordRules;
import com.aresstack.spaceharvester.provingground.site.Website;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import com.aresstack.spaceharvester.provingground.store.WebsiteLibrary;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JPasswordField;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Bildschirmfotos des Passwortwechsels (Auftrag 3b) zur Sichtprüfung: der Reiter der Webseite mit „Erweitert“ und dem
 * Knopf an der Rolle, der Dialog mit verletzten Regeln, die Rückfrage und das gehaltene Passwort nach einem
 * Schreibfehler. Erfundene Inhalte. Läuft nur mit {@code SCREENSHOTS_DIR} und Bildschirm (Xvfb).
 */
class PasswordChangeScreenshotTest {

    @TempDir
    Path data;

    @Test
    void renderPasswordChange() throws Exception {
        String directory = System.getenv("SCREENSHOTS_DIR");
        Assumptions.assumeTrue(directory != null && !directory.isBlank());
        System.setProperty("java.awt.headless", "false");
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless(), "braucht einen Bildschirm (Xvfb)");
        Path out = Path.of(directory);
        Files.createDirectories(out);

        Website shop = new Website("obstladen", "Obstladen", List.of(new TestUser("kasse", "Obstladen/Kasse",
                "Kassenkraft"), new TestUser("gast", "", "ohne Eintrag")), "kasse", null, null, false, false,
                PasswordChange.NONE.withPath("/konto/passwort").withFields("#alt", "#neu", "#wdh",
                        "button[type='submit']"));
        WebsiteLibrary.write(List.of(shop), data.resolve(WebsiteBook.DIRECTORY));
        Path project = data.resolve("projekt");
        Files.createDirectories(project);
        Files.writeString(project.resolve(ProjectFile.FILE_NAME), """
                {"provingGround":1,"name":"Obstladen","defaultUser":"kasse","website":"obstladen",
                 "suites":[{"id":"a","name":"Kasse","cases":[{"id":"k","name":"Kassieren","file":"a/k.jsonl"}]}]}
                """, StandardCharsets.UTF_8);
        JFrame[] frame = new JFrame[1];
        ProvingGroundWorkspace[] workspace = new ProvingGroundWorkspace[1];
        SwingUtilities.invokeAndWait(() -> {
            workspace[0] = new ProvingGroundWorkspace(() -> null, () -> data);
            frame[0] = new JFrame("Space Harvester");
            frame[0].setContentPane(workspace[0]);
            frame[0].setSize(1600, 1000);
            frame[0].setVisible(true);
            workspace[0].open(project);
        });
        settle();
        SwingUtilities.invokeAndWait(() -> find(workspace[0], JTree.class).get(0).setSelectionRow(0));
        settle();
        SwingUtilities.invokeAndWait(() -> {
            find(workspace[0].site().roles(), JTable.class).get(0).setRowSelectionInterval(0, 0);
            button(workspace[0].site(), "Erweitert").doClick();
        });
        settle();
        SwingUtilities.invokeAndWait(() -> {
            JComponent site = workspace[0].site();
            site.setSize(site.getWidth(), site.getPreferredSize().height);
            site.validate();
            write(site, out.resolve("3b-reiter-webseite.png"));
        });

        SwingUtilities.invokeLater(() -> PasswordDialogs.askNew(frame[0], PasswordRules.DEFAULTS, "kasse.login",
                "Birne.Kern", () -> "Qx7#Wv9+"));
        JDialog ask = waitForDialog();
        settle();
        SwingUtilities.invokeAndWait(() -> write(ask.getRootPane(), out.resolve("3b-neues-passwort-vorschlag.png")));
        SwingUtilities.invokeAndWait(() -> {
            List<JPasswordField> fields = find(ask, JPasswordField.class);
            fields.get(0).setText("kasse2611");
            fields.get(1).setText("kasse261");
        });
        settle();
        SwingUtilities.invokeAndWait(() -> write(ask.getRootPane(), out.resolve("3b-neues-passwort-regeln.png")));
        SwingUtilities.invokeAndWait(ask::dispose);

        SwingUtilities.invokeLater(() -> PasswordDialogs.askAccepted(frame[0], PasswordChange.DEFAULT_CONFIRM_DELAY_SECONDS));
        JDialog accepted = waitForDialog();
        settle();
        SwingUtilities.invokeAndWait(() -> write(accepted.getRootPane(), out.resolve("3b-angenommen.png")));
        SwingUtilities.invokeAndWait(accepted::dispose);

        SwingUtilities.invokeLater(() -> PasswordDialogs.keep(frame[0], "Qx7#Wv9+", "KeePass antwortet nicht",
                true, password -> { }));
        JDialog kept = waitForDialog();
        settle();
        SwingUtilities.invokeAndWait(() -> write(kept.getRootPane(), out.resolve("3b-nicht-gespeichert.png")));
        SwingUtilities.invokeAndWait(kept::dispose);

        SwingUtilities.invokeLater(() -> PasswordDialogs.keep(frame[0], "Qx7#Wv9+", null, false, password -> { }));
        JDialog afterNo = waitForDialog();
        settle();
        SwingUtilities.invokeAndWait(() -> write(afterNo.getRootPane(), out.resolve("3b-nach-nein.png")));
        SwingUtilities.invokeAndWait(() -> {
            afterNo.dispose();
            frame[0].dispose();
        });
    }

    private static JDialog waitForDialog() throws Exception {
        for (int i = 0; i < 100; i++) {
            for (Window window : Window.getWindows()) {
                if (window instanceof JDialog dialog && dialog.isShowing()) {
                    return dialog;
                }
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("kein Dialog");
    }

    private static <T> List<T> find(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                found.add(type.cast(child));
            }
            if (child instanceof Container container) {
                found.addAll(find(container, type));
            }
        }
        return found;
    }

    private static AbstractButton button(Container root, String text) {
        return find(root, AbstractButton.class).stream().filter(each -> text.equals(each.getText())).findFirst()
                .orElseThrow();
    }

    private static void settle() throws Exception {
        for (int i = 0; i < 5; i++) {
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
