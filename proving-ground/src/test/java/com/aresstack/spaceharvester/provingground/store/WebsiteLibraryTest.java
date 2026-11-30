package com.aresstack.spaceharvester.provingground.store;

import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.site.LoginAdapter;
import com.aresstack.spaceharvester.provingground.site.LoginAdapters;
import com.aresstack.spaceharvester.provingground.site.LoginDetection;
import com.aresstack.spaceharvester.provingground.site.LoginFields;
import com.aresstack.spaceharvester.provingground.site.PasswordChange;
import com.aresstack.spaceharvester.provingground.site.PasswordRules;
import com.aresstack.spaceharvester.provingground.site.Website;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebsiteLibraryTest {

    @TempDir
    Path directory;

    @Test
    void websitesWithRolesDetectionAndAdapterSurviveTheirFile() throws Exception {
        assertTrue(WebsiteLibrary.read(directory).isEmpty(), "no library yet");
        Website website = Website.named("fachverfahren", "Fachverfahren")
                .withRoles(List.of(new TestUser("sachbearbeiter", "Fachverfahren/Test-SB", "bearbeitet Anträge"),
                        new TestUser("pruefer", "Fachverfahren/Test-PR", "")), "sachbearbeiter")
                .withDetection(new LoginDetection(List.of("/anmeldung"), Set.of(302), true))
                .withAdapter(new LoginAdapter(LoginAdapter.Kind.JAVA, new LoginFields("#u", "#p", "", "#los"),
                        null, null, null))
                .withChatMayLogin(true);
        website = website.withAdapter(website.adapter().withJavaFile(
                WebsiteLibrary.defaultJavaFile(website, "FachAnmeldung")));
        WebsiteLibrary.write(List.of(website, Website.named("wiki", "Wiki")), directory);
        WebsiteLibrary.writeJava(directory, website, LoginAdapters.template("FachAnmeldung"));

        List<Website> read = WebsiteLibrary.read(directory);
        assertEquals(List.of(website, Website.named("wiki", "Wiki")), read);
        assertEquals(LoginAdapters.template("FachAnmeldung"), WebsiteLibrary.readJava(directory, read.get(0)));
        assertTrue(Files.exists(directory.resolve("fachverfahren/FachAnmeldung.java")));
        Website wiki = read.get(1);
        assertEquals(LoginAdapter.Kind.NONE, wiki.adapter().kind());
        assertEquals(LoginDetection.DEFAULTS, wiki.detection());
        assertFalse(wiki.chatMayLogin() || wiki.recordingsToAi(), "both checkboxes default to off");
        String text = Files.readString(directory.resolve(WebsiteLibrary.FILE_NAME), StandardCharsets.UTF_8);
        assertFalse(text.contains("http"), "no address in the library: " + text);
    }

    @Test
    void thePasswordChangeSurvivesTheFileAndAnOlderFileHasWd4jsRules() throws Exception {
        PasswordRules rules = new PasswordRules(10, "abcXYZ123", false, true, 2, false, 4, true, 1, 50);
        Website website = Website.named("obst", "Obstladen").withPasswordChange(new PasswordChange("/konto/passwort",
                "", "#neu", "#wdh", "#speichern", rules, 5));
        WebsiteLibrary.write(List.of(website), directory);
        assertEquals(List.of(website), WebsiteLibrary.read(directory));

        // written before Auftrag 3b: no passwordChange at all
        Files.writeString(directory.resolve(WebsiteLibrary.FILE_NAME), "{\"websites\":1,\"entries\":[{\"id\":"
                + "\"obst\",\"name\":\"Obstladen\",\"roles\":[]}]}", StandardCharsets.UTF_8);
        Website old = WebsiteLibrary.read(directory).get(0);
        assertEquals(PasswordChange.NONE, old.passwordChange());
        assertEquals(PasswordRules.DEFAULTS, old.passwordChange().rules());
    }

    /**
     * A project from before the library (its own users in projekt.json, written as an older version did) loads; on
     * opening its users become the roles of a website without entering anything again, and its file keeps them.
     */
    @Test
    void anOldProjectsUsersBecomeAWebsiteAndItsFileStaysReadable() throws Exception {
        Path project = directory.resolve("projekt");
        Files.createDirectories(project);
        Files.writeString(project.resolve(ProjectFile.FILE_NAME), """
                {"provingGround":1,"name":"Fachverfahren","defaultUser":"sachbearbeiter",
                 "users":[{"name":"sachbearbeiter","vaultEntry":"Fachverfahren/Test-SB"},
                          {"name":"pruefer","vaultEntry":"Fachverfahren/Test-PR","description":"prüft"}],
                 "suites":[]}
                """, StandardCharsets.UTF_8);
        TestProject old = ProjectFile.read(project);
        assertNull(old.website());

        WebsiteLibrary.Adoption adoption = WebsiteLibrary.adopt(List.of(Website.named("fachverfahren", "Anderes")),
                old);
        assertTrue(adoption.added());
        assertEquals("fachverfahren-2", adoption.website().id(), "a free id next to the existing one");
        assertEquals("Fachverfahren", adoption.website().name());
        assertEquals(old.users(), adoption.website().roles());
        assertEquals("sachbearbeiter", adoption.website().defaultRole());
        assertEquals("fachverfahren-2", adoption.project().website());

        ProjectFile.write(adoption.project(), project);
        TestProject reread = ProjectFile.read(project);
        assertEquals("fachverfahren-2", reread.website());
        assertEquals(old.users(), reread.users(), "the users stay in the file for an older version");
        assertNull(WebsiteLibrary.adopt(List.of(adoption.website()), reread), "adopted once");

        WebsiteLibrary.Adoption again = WebsiteLibrary.adopt(List.of(adoption.website()), old);
        assertFalse(again.added(), "a second project with the same users finds the same website");
        assertEquals("fachverfahren-2", again.project().website());
        assertNull(WebsiteLibrary.adopt(List.of(), TestProject.of("Leer", List.of())), "no users, no website");
    }
}
