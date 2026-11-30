package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.proving.WebsiteBook;
import com.aresstack.spaceharvester.app.ui.sites.RolesEditor;
import com.aresstack.spaceharvester.app.ui.sites.WebsiteEditor;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.site.LoginAdapter;
import com.aresstack.spaceharvester.provingground.site.PasswordChange;
import com.aresstack.spaceharvester.provingground.site.Website;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import com.aresstack.spaceharvester.provingground.store.WebsiteLibrary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.SwingUtilities;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Der Reiter „Webseite“ (ADR 0050 Abschnitt 6): Ein altes Projekt mit eigenen Benutzern bekommt beim Öffnen still
 * eine Webseite mit diesen Rollen, seine Datei behält sie; der Adapter wird in der Bibliothek gespeichert; eigenes
 * Java steht im Editor in der Mitte und meldet einen Übersetzungsfehler an seiner Zeile; der Schlüssel „Anmeldung
 * testen“ sagt, warum er aus ist.
 */
class ProvingGroundWebsiteTest {

    @TempDir
    Path data;

    @Test
    void anOldProjectGetsItsWebsiteAndTheAdapterIsKeptInTheLibrary() throws Exception {
        Path project = data.resolve("projekt");
        Files.createDirectories(project);
        Files.writeString(project.resolve(ProjectFile.FILE_NAME), """
                {"provingGround":1,"name":"Fachverfahren","defaultUser":"sb",
                 "users":[{"name":"sb","vaultEntry":"Test/SB"},{"name":"pruefer"}],
                 "suites":[{"id":"a","name":"Anmeldung","cases":[{"id":"login","name":"Anmelden",
                   "file":"a/login.jsonl"}]}]}
                """, StandardCharsets.UTF_8);
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> data)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(project));
        JTree tree = find(workspace.get(), JTree.class);
        await(() -> tree.getRowCount() == 3);
        workspace.get().flush();

        Path libraryDirectory = data.resolve(WebsiteBook.DIRECTORY);
        List<Website> library = WebsiteLibrary.read(libraryDirectory);
        assertThat(library).hasSize(1);
        Website website = library.get(0);
        assertThat(website.name()).isEqualTo("Fachverfahren");
        assertThat(website.roles()).containsExactly(new TestUser("sb", "Test/SB", ""),
                new TestUser("pruefer", "", ""));
        assertThat(website.defaultRole()).isEqualTo("sb");
        TestProject saved = ProjectFile.read(project);
        assertThat(saved.website()).isEqualTo(website.id());
        assertThat(saved.users()).as("die Datei behält die Benutzer für die Vorversion").hasSize(2);

        // Der Reiter zeigt die Webseite; ohne Adapter ist „Anmeldung testen“ aus und sagt warum.
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(0));
        await(() -> workspace.get().site().shown() != null);
        SwingUtilities.invokeAndWait(() -> {
            assertThat(workspace.get().site().shown().id()).isEqualTo(website.id());
            assertThat(workspace.get().loginTest().isEnabled()).isFalse();
            assertThat(workspace.get().loginTest().getToolTipText())
                    .isEqualTo(ProvingGroundWorkspace.LOGIN_TEST_NO_ADAPTER);
            // die Testsitzung braucht dasselbe und sagt denselben Grund
            assertThat(workspace.get().sessionBar().start.isEnabled()).isFalse();
            assertThat(workspace.get().sessionBar().start.getToolTipText())
                    .isEqualTo("Testsitzung starten: die Webseite hat keinen Anmelde-Adapter");
            assertThat(workspace.get().sessionBar().cut.isEnabled()).as("Schneiden geht auch ohne Sitzung").isTrue();
            assertThat(workspace.get().site().wayRow().isVisible()).isFalse();
            workspace.get().site().kind().setSelectedItem(LoginAdapter.Kind.FIELDS);
        });
        workspace.get().flush();
        assertThat(WebsiteLibrary.read(libraryDirectory).get(0).adapter().kind()).isEqualTo(LoginAdapter.Kind.FIELDS);
        SwingUtilities.invokeAndWait(() -> {
            assertThat(workspace.get().site().wayRow().isVisible()).as("über Felder: nichts darunter").isFalse();
            assertThat(workspace.get().loginTest().isEnabled()).as("Standardrolle hat einen Eintrag").isTrue();
            assertThat(workspace.get().sessionBar().start.isEnabled()).isTrue();
            assertThat(workspace.get().sessionBar().start.getToolTipText()).isEqualTo(SessionBar.START_TIP);
            // ein ungültiger Statuscode wird nicht übernommen
            workspace.get().site().statusCodes().setText("302 weiter");
            workspace.get().site().statusCodes().postActionEvent();
        });
        workspace.get().flush();
        assertThat(WebsiteLibrary.read(libraryDirectory).get(0).detection().statusText())
                .isEqualTo("301 302 303 307 308");

        // Eigenes Java: Vorlage in der Mitte; ein Fehler steht nach dem Speichern an seiner Zeile.
        SwingUtilities.invokeAndWait(() -> workspace.get().site().kind().setSelectedItem(LoginAdapter.Kind.JAVA));
        workspace.get().flush();
        CaseCode code = workspace.get().code();
        await(() -> code.shown() && code.text().contains("implements LoginStrategy"));
        Website java = WebsiteLibrary.read(libraryDirectory).get(0);
        assertThat(java.adapter().javaFile()).isEqualTo(website.id() + "/FachverfahrenAnmeldung.java");
        assertThat(Files.exists(libraryDirectory.resolve(java.adapter().javaFile()))).isTrue();
        SwingUtilities.invokeAndWait(() -> {
            assertThat(workspace.get().site().wayRow().isVisible()).as("eigenes Java: der Knopf").isTrue();
            int at = code.text().indexOf("page.click(");
            code.insert(at, "page.klick(\"x\");\n");
            code.save();
        });
        workspace.get().flush();
        await(() -> !code.editor().lineProblems().isEmpty());
        String text = Files.readString(libraryDirectory.resolve(java.adapter().javaFile()));
        int line = (int) text.lines().takeWhile(each -> !each.contains("page.klick(")).count() + 1;
        assertThat(code.editor().lineProblems().get(0).line()).isEqualTo(line);
    }

    /**
     * Auftrag 3b: „Passwort ändern“ geht nur an einer gewählten Rolle mit KeePass-Eintrag, bei eingetragener
     * Wechselseite und solange nichts läuft; Aufnahme, Testsitzung und Läufe schalten „Abspielen“ aus und sperren ihn.
     */
    @Test
    void changingThePasswordIsLockedWithoutRoleEntryOrWhileSomethingRuns() throws Exception {
        Path libraryDirectory = data.resolve(WebsiteBook.DIRECTORY);
        Website shop = new Website("obstladen", "Obstladen", List.of(new TestUser("kasse", "Obstladen/Kasse", ""),
                new TestUser("gast", "", "")), "kasse", null, null, false, false,
                PasswordChange.NONE.withPath("/konto/passwort").withFields("#alt", "#neu", "#wdh", "#ok"));
        WebsiteLibrary.write(List.of(shop), libraryDirectory);
        Path project = data.resolve("projekt");
        Files.createDirectories(project);
        Files.writeString(project.resolve(ProjectFile.FILE_NAME), """
                {"provingGround":1,"name":"Obstladen","defaultUser":"kasse","website":"obstladen",
                 "suites":[{"id":"a","name":"Kasse","cases":[{"id":"k","name":"Kassieren","file":"a/k.jsonl"}]}]}
                """, StandardCharsets.UTF_8);
        AtomicReference<ProvingGroundWorkspace> workspace = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> workspace.set(new ProvingGroundWorkspace(() -> null, () -> data)));
        SwingUtilities.invokeAndWait(() -> workspace.get().open(project));
        JTree tree = find(workspace.get(), JTree.class);
        await(() -> tree.getRowCount() == 3);
        SwingUtilities.invokeAndWait(() -> tree.setSelectionRow(0));
        await(() -> workspace.get().site().shown() != null);
        SwingUtilities.invokeAndWait(() -> {
            IconButton change = workspace.get().site().changePasswordButton();
            JTable roles = find(workspace.get().site().roles(), JTable.class);
            roles.clearSelection();
            assertThat(change.isEnabled()).isFalse();
            assertThat(change.getToolTipText()).isEqualTo(ProvingGroundWorkspace.PASSWORD_NO_ROLE);
            roles.setRowSelectionInterval(1, 1);
            assertThat(change.isEnabled()).isFalse();
            assertThat(change.getToolTipText()).isEqualTo(ProvingGroundWorkspace.PASSWORD_NO_ENTRY);
            roles.setRowSelectionInterval(0, 0);
            assertThat(change.isEnabled()).isTrue();
            assertThat(change.getToolTipText()).isEqualTo(RolesEditor.CHANGE_PASSWORD_TIP);
            // eine Aufnahme (oder Sitzung, Lauf) schaltet „Abspielen“ aus
            workspace.get().runButton().setEnabled(false);
            assertThat(change.isEnabled()).isFalse();
            assertThat(change.getToolTipText()).isEqualTo(ProvingGroundWorkspace.PASSWORD_BUSY);
            workspace.get().runButton().setEnabled(true);
            assertThat(change.isEnabled()).isTrue();
        });
    }

    @Test
    void aClassNameComesFromTheWebsitesName() {
        assertThat(ProvingGroundWorkspace.adapterClass("Fach-Verfahren Ü")).isEqualTo("FachVerfahrenUeAnmeldung");
        assertThat(ProvingGroundWorkspace.adapterClass("1 Test")).isEqualTo("Webseite1TestAnmeldung");
        assertThat(WebsiteEditor.NO_WEBSITE).isNotBlank();
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        boolean[] met = new boolean[1];
        while (System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> met[0] = condition.getAsBoolean());
            if (met[0]) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Bedingung nicht erreicht");
    }

    private static <T> T find(java.awt.Container root, Class<T> type) {
        for (java.awt.Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof java.awt.Container container) {
                T found = find(container, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
