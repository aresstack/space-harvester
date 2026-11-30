package com.aresstack.spaceharvester.provingground.store;

import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.site.LoginAdapter;
import com.aresstack.spaceharvester.provingground.site.LoginDetection;
import com.aresstack.spaceharvester.provingground.site.LoginFields;
import com.aresstack.spaceharvester.provingground.site.PasswordChange;
import com.aresstack.spaceharvester.provingground.site.PasswordRules;
import com.aresstack.spaceharvester.provingground.site.Website;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aresstack.spaceharvester.provingground.store.ProjectFile.objects;
import static com.aresstack.spaceharvester.provingground.store.ProjectFile.string;
import static com.aresstack.spaceharvester.provingground.store.ProjectFile.strings;

/**
 * The app-wide library of websites (ADR 0050 section 6) as {@code webseiten.json} in its own directory, next to the
 * Java files of own login adapters ({@code <website>/<Class>.java}). Not part of any test project: projects point to
 * a website by its id. Nothing confidential and no address is stored: roles name KeePass entries only.
 *
 * <pre>
 * {"websites":1,"entries":[{"id":"fachverfahren","name":"Fachverfahren","defaultRole":"sachbearbeiter",
 *   "roles":[{"name":"sachbearbeiter","vaultEntry":"Fachverfahren/Test-SB"}],
 *   "detection":{"pathPrefixes":["/login","/signin"],"statusCodes":[301,302,303,307,308],
 *     "otherServer":true},
 *   "adapter":{"kind":"FIELDS","fields":{"username":"input[name='username']", …}},
 *   "chatMayLogin":false,"recordingsToAi":false,
 *   "passwordChange":{"path":"/konto/passwort","currentField":"#alt","newField":"#neu","repeatField":"#wdh",
 *     "submit":"button[type='submit']","confirmDelaySeconds":3,"rules":{"length":8,"allowed":"…",
 *     "noMonthYear":true,"limitUserChars":true,"maxUserChars":3,"limitDigitRun":true,"maxDigitRun":3,
 *     "differFromOld":true,"differFrom":3,"attempts":1000}}}]}
 * </pre>
 * Without {@code passwordChange} (written before Auftrag 3b) nothing is entered and WD4J's rules apply.
 */
public final class WebsiteLibrary {

    public static final String FILE_NAME = "webseiten.json";
    /** Which project directories pointed to which website when last opened (to say how many use one). */
    public static final String USES_FILE = "verweise.json";
    public static final int FORMAT = 1;

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    /** An old project's users adopted as a website: the website (new or found) and the project pointing to it. */
    public record Adoption(Website website, boolean added, TestProject project) {
    }

    private WebsiteLibrary() {
    }

    /** The websites in {@code directory}; none when the library does not exist yet. */
    public static List<Website> read(Path directory) throws IOException {
        Path file = directory.resolve(FILE_NAME);
        if (!Files.exists(file)) {
            return List.of();
        }
        JsonObject json;
        try {
            json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException broken) {
            throw new IOException(file + ": kein JSON-Objekt", broken);
        }
        if (!json.has("websites")) {
            throw new IOException(file + ": keine Webseiten-Bibliothek");
        }
        if (json.get("websites").getAsInt() > FORMAT) {
            throw new IOException(file + ": von einer neueren Version geschrieben");
        }
        try {
            List<Website> websites = new ArrayList<>();
            for (JsonObject entry : objects(json, "entries")) {
                websites.add(website(entry));
            }
            return websites;
        } catch (IllegalArgumentException | IllegalStateException | ClassCastException
                 | UnsupportedOperationException broken) {
            throw new IOException(file + ": " + broken.getMessage(), broken);
        }
    }

    public static void write(List<Website> websites, Path directory) throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("websites", FORMAT);
        JsonArray entries = new JsonArray();
        websites.forEach(website -> entries.add(json(website)));
        json.add("entries", entries);
        ProjectFile.writeAtomically(directory, FILE_NAME, GSON.toJson(json) + "\n");
    }

    /** The file of an own adapter of {@code website}, {@code <website>/<Class>.java}. */
    public static String defaultJavaFile(Website website, String className) {
        return website.id() + "/" + className + ".java";
    }

    /** The Java source of the website's own adapter. */
    public static String readJava(Path directory, Website website) throws IOException {
        return Files.readString(javaFile(directory, website), StandardCharsets.UTF_8);
    }

    /** Writes the Java source of the website's own adapter (its folder is created when missing). */
    public static void writeJava(Path directory, Website website, String source) throws IOException {
        Path file = javaFile(directory, website);
        Files.createDirectories(file.getParent());
        Files.writeString(file, source, StandardCharsets.UTF_8);
    }

    public static Path javaFile(Path directory, Website website) throws IOException {
        String name = website.adapter().javaFile();
        if (name == null) {
            throw new IOException("Webseite " + website.name() + " hat kein eigenes Java");
        }
        Path file = directory.resolve(name).normalize();
        if (!file.startsWith(directory.normalize())) {
            throw new IOException("Webseite " + website.name() + ": Datei außerhalb der Bibliothek: " + name);
        }
        return file;
    }

    /**
     * The users of a project from before the library as a website (ADR 0050: they move into the library without
     * entering anything again): a website with exactly these roles and default is used, otherwise a new one named
     * after the project. Null when nothing is to adopt (the project points to a website already, or has no users).
     */
    public static Adoption adopt(List<Website> websites, TestProject project) {
        if (project.website() != null || project.users().isEmpty()) {
            return null;
        }
        for (Website website : websites) {
            if (website.roles().equals(project.users()) && Objects.equals(website.defaultRole(),
                    project.defaultUser())) {
                return new Adoption(website, false, project.withWebsite(website.id()));
            }
        }
        Set<String> taken = new LinkedHashSet<>();
        websites.forEach(website -> taken.add(website.id()));
        Website website = Website.named(TestProject.newId(project.name(), taken), project.name())
                .withRoles(project.users(), project.defaultUser());
        return new Adoption(website, true, project.withWebsite(website.id()));
    }

    /** Notes that the project in {@code project} points to {@code websiteId} (null = to none). */
    public static void noteUse(Path directory, Path project, String websiteId) throws IOException {
        JsonObject uses = uses(directory);
        String key = project.toAbsolutePath().normalize().toString();
        if (websiteId == null) {
            uses.remove(key);
        } else {
            uses.addProperty(key, websiteId);
        }
        ProjectFile.writeAtomically(directory, USES_FILE, GSON.toJson(uses) + "\n");
    }

    /**
     * The project directories that point to {@code websiteId}: those noted whose {@code projekt.json} still names it
     * (a moved or deleted project does not count).
     */
    public static List<Path> projectsUsing(Path directory, String websiteId) throws IOException {
        List<Path> projects = new ArrayList<>();
        for (Map.Entry<String, JsonElement> use : uses(directory).entrySet()) {
            if (!websiteId.equals(use.getValue().getAsString())) {
                continue;
            }
            Path project = Path.of(use.getKey());
            try {
                if (Files.exists(project.resolve(ProjectFile.FILE_NAME))
                        && websiteId.equals(ProjectFile.read(project).website())) {
                    projects.add(project);
                }
            } catch (IOException unreadable) {
                // not counted: it cannot point anywhere
            }
        }
        return projects;
    }

    private static JsonObject uses(Path directory) throws IOException {
        Path file = directory.resolve(USES_FILE);
        if (!Files.exists(file)) {
            return new JsonObject();
        }
        try {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException broken) {
            return new JsonObject(); // only a note: rebuilt as projects are opened
        }
    }

    /** The website {@code id} among {@code websites}, or null. */
    public static Website find(List<Website> websites, String id) {
        return id == null ? null : websites.stream().filter(w -> w.id().equals(id)).findFirst().orElse(null);
    }

    // ---- JSON ----

    private static JsonObject json(Website website) {
        JsonObject json = new JsonObject();
        json.addProperty("id", website.id());
        json.addProperty("name", website.name());
        if (website.defaultRole() != null) {
            json.addProperty("defaultRole", website.defaultRole());
        }
        JsonArray roles = new JsonArray();
        for (TestUser role : website.roles()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("name", role.name());
            if (!role.vaultEntry().isEmpty()) {
                entry.addProperty("vaultEntry", role.vaultEntry());
            }
            if (!role.description().isEmpty()) {
                entry.addProperty("description", role.description());
            }
            roles.add(entry);
        }
        json.add("roles", roles);
        JsonObject detection = new JsonObject();
        JsonArray prefixes = new JsonArray();
        website.detection().pathPrefixes().forEach(prefixes::add);
        detection.add("pathPrefixes", prefixes);
        JsonArray codes = new JsonArray();
        website.detection().statusCodes().stream().sorted().forEach(codes::add);
        detection.add("statusCodes", codes);
        if (website.detection().otherServer()) {
            detection.addProperty("otherServer", true);
        }
        json.add("detection", detection);
        LoginAdapter adapter = website.adapter();
        JsonObject login = new JsonObject();
        login.addProperty("kind", adapter.kind().name());
        JsonObject fields = new JsonObject();
        fields.addProperty("username", adapter.fields().username());
        fields.addProperty("password", adapter.fields().password());
        fields.addProperty("otp", adapter.fields().otp());
        fields.addProperty("submit", adapter.fields().submit());
        login.add("fields", fields);
        if (adapter.recordedIn() != null) {
            login.addProperty("recordedIn", adapter.recordedIn());
        }
        if (adapter.recordedCase() != null) {
            login.addProperty("recordedCase", adapter.recordedCase());
        }
        if (adapter.javaFile() != null) {
            login.addProperty("javaFile", adapter.javaFile());
        }
        json.add("adapter", login);
        json.addProperty("chatMayLogin", website.chatMayLogin());
        json.addProperty("recordingsToAi", website.recordingsToAi());
        json.add("passwordChange", json(website.passwordChange()));
        return json;
    }

    private static JsonObject json(PasswordChange change) {
        JsonObject json = new JsonObject();
        json.addProperty("path", change.path());
        json.addProperty("currentField", change.currentField());
        json.addProperty("newField", change.newField());
        json.addProperty("repeatField", change.repeatField());
        json.addProperty("submit", change.submit());
        json.addProperty("confirmDelaySeconds", change.confirmDelaySeconds());
        PasswordRules rules = change.rules();
        JsonObject r = new JsonObject();
        r.addProperty("length", rules.length());
        r.addProperty("allowed", rules.allowed());
        r.addProperty("noMonthYear", rules.noMonthYear());
        r.addProperty("limitUserChars", rules.limitUserChars());
        r.addProperty("maxUserChars", rules.maxUserChars());
        r.addProperty("limitDigitRun", rules.limitDigitRun());
        r.addProperty("maxDigitRun", rules.maxDigitRun());
        r.addProperty("differFromOld", rules.differFromOld());
        r.addProperty("differFrom", rules.differFrom());
        r.addProperty("attempts", rules.attempts());
        json.add("rules", r);
        return json;
    }

    /** A password change as written; every missing value is WD4J's default. */
    private static PasswordChange passwordChange(JsonObject json) {
        if (!json.has("passwordChange") || !json.get("passwordChange").isJsonObject()) {
            return PasswordChange.NONE;
        }
        JsonObject c = json.getAsJsonObject("passwordChange");
        PasswordRules d = PasswordRules.DEFAULTS;
        JsonObject r = c.has("rules") && c.get("rules").isJsonObject() ? c.getAsJsonObject("rules") : new JsonObject();
        PasswordRules rules = new PasswordRules(integer(r, "length", d.length()),
                r.has("allowed") ? string(r, "allowed") : d.allowed(), flag(r, "noMonthYear", d.noMonthYear()),
                flag(r, "limitUserChars", d.limitUserChars()), integer(r, "maxUserChars", d.maxUserChars()),
                flag(r, "limitDigitRun", d.limitDigitRun()), integer(r, "maxDigitRun", d.maxDigitRun()),
                flag(r, "differFromOld", d.differFromOld()), integer(r, "differFrom", d.differFrom()),
                integer(r, "attempts", d.attempts()));
        return new PasswordChange(string(c, "path"), string(c, "currentField"), string(c, "newField"),
                string(c, "repeatField"), string(c, "submit"), rules,
                integer(c, "confirmDelaySeconds", PasswordChange.DEFAULT_CONFIRM_DELAY_SECONDS));
    }

    private static int integer(JsonObject json, String key, int fallback) {
        return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsInt() : fallback;
    }

    private static boolean flag(JsonObject json, String key, boolean fallback) {
        return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsBoolean() : fallback;
    }

    private static Website website(JsonObject json) {
        List<TestUser> roles = new ArrayList<>();
        for (JsonObject role : objects(json, "roles")) {
            roles.add(new TestUser(string(role, "name"), string(role, "vaultEntry"), string(role, "description")));
        }
        LoginDetection detection = null;
        if (json.has("detection") && json.get("detection").isJsonObject()) {
            JsonObject d = json.getAsJsonObject("detection");
            Set<Integer> codes = null;
            if (d.has("statusCodes")) {
                codes = new LinkedHashSet<>();
                for (JsonElement code : d.getAsJsonArray("statusCodes")) {
                    codes.add(code.getAsInt());
                }
            }
            detection = new LoginDetection(d.has("pathPrefixes") ? strings(d, "pathPrefixes") : null, codes,
                    d.has("otherServer") && d.get("otherServer").getAsBoolean());
        }
        LoginAdapter adapter = null;
        if (json.has("adapter") && json.get("adapter").isJsonObject()) {
            JsonObject a = json.getAsJsonObject("adapter");
            LoginFields fields = null;
            if (a.has("fields") && a.get("fields").isJsonObject()) {
                JsonObject f = a.getAsJsonObject("fields");
                fields = new LoginFields(string(f, "username"), string(f, "password"), string(f, "otp"),
                        string(f, "submit"));
            }
            String kind = string(a, "kind");
            adapter = new LoginAdapter(kind == null ? null : LoginAdapter.Kind.valueOf(kind), fields,
                    string(a, "recordedIn"), string(a, "recordedCase"), string(a, "javaFile"));
        }
        return new Website(string(json, "id"), string(json, "name"), roles, string(json, "defaultRole"), detection,
                adapter, bool(json, "chatMayLogin"), bool(json, "recordingsToAi"), passwordChange(json));
    }

    private static boolean bool(JsonObject json, String key) {
        return json.has(key) && !json.get(key).isJsonNull() && json.get(key).getAsBoolean();
    }
}
