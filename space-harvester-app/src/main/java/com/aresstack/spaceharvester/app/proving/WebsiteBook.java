package com.aresstack.spaceharvester.app.proving;

import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.site.FieldLogin;
import com.aresstack.spaceharvester.provingground.site.LoginAdapters;
import com.aresstack.spaceharvester.provingground.site.SiteLogin;
import com.aresstack.spaceharvester.provingground.site.Website;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import com.aresstack.spaceharvester.provingground.store.WebsiteLibrary;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

/**
 * Die Webseiten-Bibliothek der App (ADR 0050 Abschnitt 6) im Datenordner unter {@code webseiten/}: ein Bestand für
 * alle Testprojekte (später auch für den Chat), daneben das Java eigener Anmelde-Adapter. Hier wird aus dem Eintrag
 * einer Webseite die Anmeldung eines Laufs.
 */
public final class WebsiteBook {

    public static final String DIRECTORY = "webseiten";

    private final Supplier<Path> dataDirectory;

    public WebsiteBook(Supplier<Path> dataDirectory) {
        this.dataDirectory = dataDirectory;
    }

    public Path directory() {
        return dataDirectory.get().resolve(DIRECTORY);
    }

    public List<Website> read() throws IOException {
        return WebsiteLibrary.read(directory());
    }

    public void write(List<Website> websites) throws IOException {
        WebsiteLibrary.write(websites, directory());
    }

    /**
     * Wie ein Lauf an {@code website} anmeldet, oder null (keine Webseite, Adapter „Keiner“). Eigenes Java wird jetzt
     * übersetzt (Fehler mit Zeile), ein aufgenommener Testfall jetzt gelesen.
     *
     * @param alsoWhenOpened auch anmelden, wenn eine Seite die Anmeldeseite direkt öffnet („Anmeldung testen“)
     */
    public SiteLogin login(Website website, boolean alsoWhenOpened) throws IOException {
        if (website == null) {
            return null;
        }
        return switch (website.adapter().kind()) {
            case NONE -> null;
            case FIELDS -> new SiteLogin(website.detection(), new FieldLogin(website.adapter().fields()), null,
                    alsoWhenOpened);
            case JAVA -> new SiteLogin(website.detection(),
                    LoginAdapters.compile(WebsiteLibrary.readJava(directory(), website)), null, alsoWhenOpened);
            case RECORDED -> new SiteLogin(website.detection(), null, recorded(website), alsoWhenOpened);
        };
    }

    private static com.aresstack.spaceharvester.provingground.model.TestCase recorded(Website website)
            throws IOException {
        String in = website.adapter().recordedIn();
        String reference = website.adapter().recordedCase();
        if (in == null || reference == null) {
            throw new IOException("Webseite " + website.name() + ": kein aufgenommener Testfall als Adapter gewählt");
        }
        Path directory = Path.of(in);
        TestProject project = ProjectFile.read(directory);
        TestCaseEntry entry = project.testCase(reference);
        if (entry == null) {
            throw new IOException("Webseite " + website.name() + ": Anmelde-Testfall " + reference
                    + " nicht mehr im Projekt " + directory);
        }
        return ProjectFile.readCase(directory, entry);
    }
}
