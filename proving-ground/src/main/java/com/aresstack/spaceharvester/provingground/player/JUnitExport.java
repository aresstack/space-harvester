package com.aresstack.spaceharvester.provingground.player;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A test case as an ordinary JUnit 5 test with the Playwright Java API, runnable without Proving Ground: Playwright's
 * own frame of a recording in Java ({@code Playwright.create()}, launch, {@code browser.newContext()}, as its
 * JavaLanguageGenerator writes it) around the recorded code of every step, in a {@code @Test} method.
 *
 * <p>Playwright's own JUnit target uses {@code @UsePlaywright}, which Playwright4j does not provide; so the frame is
 * the library one inside the test method. The recorded code stays as Playwright wrote it; only string literals with
 * {@code {{...}}} are wrapped in {@code v(...)}, which takes the values from environment variables, never from the
 * file. Users work as in a run: each user gets an own browser context, {@code {{user.login}}},
 * {@code {{secret.<field>}}} and {@code {{otp()}}} (one-time code, RFC 6238 as {@code run.Totp}) are those of the
 * step's user. Screenshot comparisons and page functions ({@code js}, {@code text}, {@code url}, {@code title}) need
 * Proving Ground; such steps are written as comments and the export says so.</p>
 */
public final class JUnitExport {

    /**
     * How the exported test starts the browser: Playwright type, channel and executable; {@code timeoutMillis} is each
     * context's default timeout for actions (0 = Playwright's default).
     */
    public record Launch(boolean firefox, String channel, String executable, long timeoutMillis) {

        public Launch(boolean firefox, String channel, String executable) {
            this(firefox, channel, executable, 0);
        }
    }

    /**
     * What the one running the exported test hands in: {@code values} ({{...}}-text and user → value), {@code parts}
     * (told which test case the following steps come from: a precondition or the case itself; may be null) and
     * {@code started} (gets the test's Playwright as soon as it runs, to close it when the run is stopped; may be null)
     * and {@code screenshots} (browser → the comparison of a screenshot with its reference image; null = none) and
     * {@code opened} (gets each new browser context of the test with its role, to log it in through the website's
     * adapter; null = nobody logs in, Nachtrag 2b A).
     */
    public record Hooks(java.util.function.BiFunction<String, String, String> values,
                        java.util.function.Consumer<String> parts,
                        java.util.function.Consumer<AutoCloseable> started,
                        java.util.function.Function<String, java.util.function.BiConsumer<String,
                                java.util.function.Supplier<byte[]>>> screenshots,
                        java.util.function.BiConsumer<Object, String> opened) {

        /** Without the login through the adapter. */
        public Hooks(java.util.function.BiFunction<String, String, String> values,
                     java.util.function.Consumer<String> parts, java.util.function.Consumer<AutoCloseable> started,
                     java.util.function.Function<String, java.util.function.BiConsumer<String,
                             java.util.function.Supplier<byte[]>>> screenshots) {
            this(values, parts, started, screenshots, null);
        }

        /** Without screenshot comparison. */
        public Hooks(java.util.function.BiFunction<String, String, String> values,
                     java.util.function.Consumer<String> parts, java.util.function.Consumer<AutoCloseable> started) {
            this(values, parts, started, null, null);
        }
    }

    /**
     * The exported class and what it could not take over.
     *
     * @param stepLines the line (from 1) in {@code source} where each step's code starts, by step index
     */
    public record Result(String className, String source, List<String> notExported, List<Integer> stepLines) {

        public Result {
            stepLines = stepLines == null ? List.of() : List.copyOf(stepLines);
        }
    }

    /** Marks where a step starts while the source is built; the line is removed again ({@link #lines}). */
    private static final char STEP_MARK = '\u0001';

    public static final String NOT_EXPORTED = "// nicht exportiert (braucht Proving Ground): ";
    static final String EXECUTABLE_PROPERTY = "playwright.executable";

    private JUnitExport() {
    }

    public static Result export(TestCase testCase, Launch launch) {
        return export(testCase, java.util.Collections.nCopies(testCase.size(), null), launch);
    }

    /**
     * @param stepUsers the user each step runs as (by index; null = without user), as the run decides it
     */
    public static Result export(TestCase testCase, List<String> stepUsers, Launch launch) {
        return export(testCase, stepUsers, null, launch);
    }

    /**
     * @param stepUsers the user each step runs as (by index; null = without user), as the run decides it
     * @param stepParts the test case each step comes from (by index; a precondition or the case), null = one case
     */
    public static Result export(TestCase testCase, List<String> stepUsers, List<String> stepParts, Launch launch) {
        String className = className(testCase.name());
        List<String> notExported = new ArrayList<>();
        java.util.Set<String> users = new java.util.LinkedHashSet<>();
        java.util.Set<String> parts = new java.util.LinkedHashSet<>();
        for (int i = 0; i < testCase.size(); i++) {
            users.add(userAt(stepUsers, i));
            parts.add(stepParts == null ? null : userAt(stepParts, i));
        }
        boolean switching = users.size() > 1;
        boolean joined = parts.size() > 1;
        String timeout = launch.timeoutMillis() > 0 ? "context.setDefaultTimeout(" + launch.timeoutMillis() + ");\n" : "";
        String firstUser = users.isEmpty() ? null : users.iterator().next();
        StringBuilder body = new StringBuilder();
        java.util.Set<String> declared = new java.util.HashSet<>();
        java.util.Map<String, String> renames = new java.util.HashMap<>();
        // which user's context a page variable belongs to, and each user's variable for a recorded page
        java.util.Map<String, String> owners = new java.util.HashMap<>();
        java.util.Map<String, String> ofUser = new java.util.HashMap<>();
        String current = null;
        String part = null;
        boolean first = true;
        for (int i = 0; i < testCase.size(); i++) {
            TestStep step = testCase.step(i);
            String user = userAt(stepUsers, i);
            String stepPart = stepParts == null ? null : userAt(stepParts, i);
            if (joined && (first || !java.util.Objects.equals(stepPart, part))) {
                body.append("part(").append(stepPart == null ? "null" : TestStep.javaString(stepPart)).append(");\n");
            }
            part = stepPart;
            if (switching && (first || !java.util.Objects.equals(user, current))) {
                // each user in an own browser context, as Proving Ground runs it
                body.append("user = ").append(user == null ? "null" : TestStep.javaString(user)).append(";\n")
                        .append("context = contexts.computeIfAbsent(String.valueOf(user), name -> newContext(browser, start, user));\n")
                        .append(timeout);
            }
            current = user;
            first = false;
            String code = step.code();
            String why = notExportable(code, true);
            if (why != null) {
                body.append(STEP_MARK).append(i).append('\n');
                String note = (i + 1) + ". " + step.describe() + " – " + why;
                notExported.add(note);
                body.append(NOT_EXPORTED).append(note.replace('\n', ' ')).append('\n');
                continue;
            }
            List<String> own = PlaywrightCode.declaredPages(code);
            // steps of a precondition and of the case both declare "page": the later one gets a fresh name
            for (String alias : own) {
                if (declared.contains(alias)) {
                    renames.put(alias, fresh(alias, declared, renames));
                }
                String variable = renames.getOrDefault(alias, alias);
                declared.add(variable);
                owners.put(variable, String.valueOf(user));
                ofUser.put(alias + "\n" + user, variable);
            }
            if (switching) {
                // a step of another user on a page recorded before: that user's page, as Proving Ground plays it
                for (String alias : PlaywrightCode.otherPages(code, own)) {
                    String variable = renames.getOrDefault(alias, alias);
                    if (!declared.contains(variable)) {
                        // a page the test opens at the start (case without openPage): the first user's
                        owners.put(variable, String.valueOf(firstUser));
                        ofUser.putIfAbsent(alias + "\n" + firstUser, variable);
                    }
                    String owner = owners.get(variable);
                    if (java.util.Objects.equals(owner, String.valueOf(user))) {
                        continue;
                    }
                    String mine = ofUser.get(alias + "\n" + user);
                    if (mine == null) {
                        mine = fresh(alias, declared, renames);
                        body.append("Page ").append(mine)
                                .append(" = context.pages().isEmpty() ? context.newPage() : context.pages().get(0);\n");
                        declared.add(mine);
                        owners.put(mine, String.valueOf(user));
                        ofUser.put(alias + "\n" + user, mine);
                    }
                    renames.put(alias, mine);
                }
            }
            body.append(STEP_MARK).append(i).append('\n')
                    .append(guarded(PlaywrightCode.withVariables(renamed(code.strip(), renames), "v"))).append('\n');
        }
        String steps = body.toString();
        StringBuilder pages = new StringBuilder();
        for (String alias : PlaywrightCode.otherPages(steps, PlaywrightCode.declaredPages(steps))) {
            pages.append("Page ").append(alias).append(" = context.newPage();\n");
        }
        String start;
        if (switching) {
            // the first user's context comes first, then the pages a case without openPage needs
            int afterFirst = steps.indexOf('\n', steps.indexOf("context = ")) + 1;
            afterFirst = timeout.isEmpty() ? afterFirst : steps.indexOf('\n', afterFirst) + 1;
            steps = steps.substring(0, afterFirst) + pages + steps.substring(afterFirst);
            start = "Map<String, BrowserContext> contexts = new HashMap<>();\nBrowserContext context;\n";
        } else {
            start = (firstUser == null ? "" : "user = " + TestStep.javaString(firstUser) + ";\n")
                    + "BrowserContext context = newContext(browser, start, user);\n" + timeout + pages;
        }
        String browserType = launch.firefox() ? "firefox" : "chromium";
        String source = TEMPLATE.formatted(testCase.name().replace("*/", "* /"), className, browserType,
                launchOptions(launch), indent(start + steps, "      "), browserType, VALUES);
        List<Integer> stepLines = new ArrayList<>(java.util.Collections.nCopies(testCase.size(), 0));
        return new Result(className, lines(source, stepLines), notExported, stepLines);
    }

    /** Removes the step marks from {@code source} and notes the line each step starts on. */
    private static String lines(String source, List<Integer> stepLines) {
        List<String> kept = new ArrayList<>();
        for (String each : source.split("\n", -1)) {
            String stripped = each.strip();
            if (!stripped.isEmpty() && stripped.charAt(0) == STEP_MARK) {
                stepLines.set(Integer.parseInt(stripped.substring(1)), kept.size() + 1);
            } else {
                kept.add(each);
            }
        }
        return String.join("\n", kept);
    }

    /**
     * The code of recorded {@code steps} to insert into a test class written in Java (recording into a Java test case):
     * each step as the export writes it, with values through {@code v(...)}; a page variable the class already declares
     * gets a fresh name. Steps the export cannot take over come as a comment.
     */
    public static String snippet(List<TestStep> steps, String existing) {
        java.util.Set<String> declared = new java.util.HashSet<>(PlaywrightCode.declaredPages(existing));
        java.util.Map<String, String> renames = new java.util.HashMap<>();
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            TestStep step = steps.get(i);
            String own = step.code();
            String why = notExportable(own, comparesScreenshots(existing));
            if (why != null) {
                code.append(NOT_EXPORTED).append(((i + 1) + ". " + step.describe() + " – " + why).replace('\n', ' '))
                        .append('\n');
                continue;
            }
            for (String alias : PlaywrightCode.declaredPages(own)) {
                if (declared.contains(alias)) {
                    renames.put(alias, fresh(alias, declared, renames));
                }
                declared.add(renames.getOrDefault(alias, alias));
            }
            code.append(guarded(PlaywrightCode.withVariables(renamed(own.strip(), renames), "v"))).append('\n');
        }
        return code.toString();
    }

    /** What a step of a screenshot comparison calls in Proving Ground's own playback. */
    private static final String PLAYBACK_SCREENSHOT = "screenshots.expect(";
    /** The same in a JUnit class: the comparison Space Harvester hands in through the field {@code screenshots}. */
    static final String CLASS_SCREENSHOT = "screenshots.apply(BROWSER).accept(";
    /** Above a screenshot comparison in a JUnit class. */
    static final String SCREENSHOT_NOTE = "// Bildvergleich: läuft nur, wenn Space Harvester das Feld screenshots setzt "
            + "(Referenzbilder aus dem Ordner <Testfall>-snapshots)";

    /**
     * Why a step's code cannot go into a JUnit test, or null if it can.
     *
     * @param screenshots whether the class has the field {@code screenshots} and the constant {@code BROWSER}
     */
    private static String notExportable(String code, boolean screenshots) {
        return code == null || code.isBlank() ? "kein Playwright-Code"
                : code.contains("screenshots.") && !screenshots ? "Bildvergleich (die Klasse hat kein Feld screenshots)"
                : OTHER_FUNCTION.matcher(code).find() ? "Ausdruck mit Seitenfunktion (js, text, url, title)" : null;
    }

    /** Whether a class (written in Java) can take a screenshot comparison: it has the field and the browser name. */
    static boolean comparesScreenshots(String source) {
        return source != null && java.util.regex.Pattern.compile("\\bscreenshots\\s*;").matcher(source).find()
                && java.util.regex.Pattern.compile("\\bString\\s+BROWSER\\b").matcher(source).find();
    }

    /** A screenshot comparison as the class runs it: only when Space Harvester set the field; else a comment says so. */
    static String guarded(String code) {
        if (!code.contains(PLAYBACK_SCREENSHOT)) {
            return code;
        }
        String call = code.replace(PLAYBACK_SCREENSHOT, CLASS_SCREENSHOT);
        return SCREENSHOT_NOTE + "\nif (screenshots != null) {\n" + indent(call, "  ").stripTrailing() + "\n}";
    }

    /** A page variable name not used yet ({@code page_2}, {@code page_3}, …; never matched as a recorded page). */
    private static String fresh(String alias, java.util.Set<String> declared, java.util.Map<String, String> renames) {
        String fresh = alias;
        for (int n = 2; declared.contains(fresh) || renames.containsValue(fresh); n++) {
            fresh = alias + "_" + n;
        }
        return fresh;
    }

    /**
     * Runs the exported test as JUnit would call it, with the values from {@code values} ({{...}}-text and user →
     * value): Space Harvester hands in what it reads from KeePass, the test itself never reads it. A step that could not
     * be exported fails the run before it starts.
     */
    public static void run(Result result, java.util.function.BiFunction<String, String, String> values)
            throws Throwable {
        run(result, new Hooks(values, null, null));
    }

    /** Runs the exported test as JUnit would call it, with what {@code hooks} hands in (see {@link Hooks}). */
    public static void run(Result result, Hooks hooks) throws Throwable {
        if (!result.notExported().isEmpty()) {
            throw new IllegalStateException("nicht als JUnit-Test ausführbar: " + String.join(" · ", result.notExported()));
        }
        for (JavaTestClass.Outcome outcome : JavaTestClass.run(result.source(), hooks)) {
            if (outcome.result() == JavaTestClass.Result.FAILED) {
                throw outcome.failure();
            }
        }
    }

    private static final java.util.regex.Pattern LITERAL = java.util.regex.Pattern.compile("\"(?:[^\"\\\\]|\\\\.)*\"");

    /** Renames page variables in {@code code}, never inside string literals. */
    static String renamed(String code, java.util.Map<String, String> renames) {
        if (renames.isEmpty()) {
            return code;
        }
        StringBuilder result = new StringBuilder();
        java.util.regex.Matcher literal = LITERAL.matcher(code);
        int at = 0;
        while (literal.find()) {
            result.append(renamedOutside(code.substring(at, literal.start()), renames)).append(literal.group());
            at = literal.end();
        }
        return result.append(renamedOutside(code.substring(at), renames)).toString();
    }

    private static String renamedOutside(String text, java.util.Map<String, String> renames) {
        String result = text;
        for (java.util.Map.Entry<String, String> rename : renames.entrySet()) {
            result = result.replaceAll("\\b" + java.util.regex.Pattern.quote(rename.getKey()) + "\\b",
                    java.util.regex.Matcher.quoteReplacement(rename.getValue()));
        }
        return result;
    }

    private static String userAt(List<String> stepUsers, int index) {
        String user = index < stepUsers.size() ? stepUsers.get(index) : null;
        return user == null || user.isBlank() ? null : user;
    }

    /** Functions of a run that need Proving Ground's page access ({@code otp} is exported). */
    private static final java.util.regex.Pattern OTHER_FUNCTION =
            java.util.regex.Pattern.compile("\\{\\{\\s*(js|text|url|title)\\s*\\(");

    /**
     * How an exported test reads its values without Space Harvester (JUnit export and the Cucumber package): {{...}}
     * of {@code user} from environment variables, one-time codes with googleauth. Static members of the class body.
     */
    public static final String VALUES = """
              private static final Pattern OTP = Pattern.compile("otp\\\\(\\\\s*(?:'([^']*)'|\\"([^\\"]*)\\")?\\\\s*\\\\)");

              private static String value(String name, String user) {
                Matcher otp = OTP.matcher(name);
                if (otp.matches()) {
                  String other = otp.group(1) != null ? otp.group(1) : otp.group(2);
                  return totp(environment((other != null && !other.isBlank() ? other : user) + "_OTP", name));
                }
                if (name.equals("user")) {
                  return Objects.requireNonNull(user, "{{user}}: Schritt ohne Benutzer");
                }
                if (name.equals("user.login")) {
                  return environment(user + "_LOGIN", name);
                }
                return environment(user != null && name.startsWith("secret.") ? user + "_" + name : name, name);
              }

              private static String environment(String key, String name) {
                String variable = key.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
                String value = System.getenv(variable);
                if (value == null) {
                  throw new IllegalStateException("Umgebungsvariable " + variable + " fehlt (für {{" + name + "}})");
                }
                return value;
              }

              /** Einmalcode zur jetzigen Zeit mit googleauth (wie TotpService in WD4J); otpauth://-Adressen mit digits, period, algorithm. */
              private static String totp(String secretOrUri) {
                String secret = secretOrUri.trim();
                int digits = 6;
                int period = 30;
                String algorithm = "SHA1";
                if (secret.toLowerCase(Locale.ROOT).startsWith("otpauth://")) {
                  String query = java.net.URI.create(secret).getRawQuery();
                  secret = "";
                  for (String pair : query == null ? new String[0] : query.split("&")) {
                    int equals = pair.indexOf('=');
                    if (equals < 0) {
                      continue;
                    }
                    String key = pair.substring(0, equals).toLowerCase(Locale.ROOT);
                    String value = java.net.URLDecoder.decode(pair.substring(equals + 1), java.nio.charset.StandardCharsets.UTF_8);
                    switch (key) {
                      case "secret" -> secret = value;
                      case "digits" -> digits = Integer.parseInt(value);
                      case "period" -> period = Integer.parseInt(value);
                      case "algorithm" -> algorithm = value.toUpperCase(Locale.ROOT);
                      default -> { }
                    }
                  }
                }
                String clean = secret.replace(" ", "").replace("-", "").replace("=", "").toUpperCase(Locale.ROOT);
                if (clean.isEmpty() || !clean.matches("[A-Z2-7]+")) {
                  throw new IllegalArgumentException("OTP-Geheimnis ist kein Base32");
                }
                HmacHashFunction function = switch (algorithm) {
                  case "SHA1" -> HmacHashFunction.HmacSHA1;
                  case "SHA256" -> HmacHashFunction.HmacSHA256;
                  case "SHA512" -> HmacHashFunction.HmacSHA512;
                  default -> throw new IllegalArgumentException("OTP-Verfahren nicht unterstützt: " + algorithm);
                };
                GoogleAuthenticator authenticator = new GoogleAuthenticator(new GoogleAuthenticatorConfig
                    .GoogleAuthenticatorConfigBuilder()
                    .setCodeDigits(digits)
                    .setTimeStepSizeInMillis(TimeUnit.SECONDS.toMillis(period))
                    .setHmacHashFunction(function)
                    .build());
                // googleauth gibt eine Zahl zurück; führende Nullen gehören zum Code
                return String.format("%0" + digits + "d", authenticator.getTotpPassword(clean));
              }
            """;

    private static final String TEMPLATE = """
            import com.microsoft.playwright.*;
            import com.microsoft.playwright.options.*;
            import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
            import java.io.IOException;
            import java.nio.file.Files;
            import java.nio.file.Path;
            import java.nio.file.Paths;
            import java.util.*;
            import java.util.concurrent.TimeUnit;
            import java.util.regex.*;
            import com.warrenstrange.googleauth.GoogleAuthenticator;
            import com.warrenstrange.googleauth.GoogleAuthenticatorConfig;
            import com.warrenstrange.googleauth.HmacHashFunction;
            import org.junit.jupiter.api.Test;

            /**
             * Aus Proving Ground exportiert: %s
             *
             * <p>Werte stehen nie in dieser Datei. Führt Space Harvester den Test aus, übergibt es sie (values: Benutzer,
             * Passwörter und Einmalcodes aus seiner KeePass-Anbindung). Sonst kommen sie aus Umgebungsvariablen: ohne
             * Benutzer {{name}} aus NAME; für den Benutzer der folgenden Schritte (user, z. B. sb): {{user.login}} aus SB_LOGIN, {{secret.Passwort}} aus
             * SB_SECRET_PASSWORT, {{otp()}} als Einmalcode aus SB_OTP (Base32 oder otpauth://-Adresse),
             * {{otp('pr')}} aus PR_OTP; {{user}} ist der Name selbst.</p>
             *
             * <p>Die Anmeldung über den Anmelde-Adapter der Webseite ist nicht enthalten: Space Harvester meldet an,
             * wenn es den Test ausführt (opened); läuft die Klasse anderswo, meldet niemand an.</p>
             *
             * <p>Braucht im Klassenpfad Playwright für Java, JUnit 5 und googleauth (com.warrenstrange:googleauth, für
             * die Einmalcodes). Den Browser nennt die Systemeigenschaft playwright.executable; ohne sie gilt der Pfad, der
             * beim Export unter Einstellungen › Browser stand.</p>
             */
            public class %s {

              /** Der Benutzer der folgenden Schritte, null ohne. */
              private String user;

              @Test
              void test() throws IOException {
                Path profile = Files.createTempDirectory("proving-ground-");
                try (Playwright playwright = Playwright.create()) {
                  if (started != null) {
                    started.accept(playwright);
                  }
                  // Firefox öffnet beim Start selbst ein Fenster. Mit einem Wegwerfprofil gestartet ist es eine Seite
                  // von start, und newContext schließt sie, sobald das Fenster des Tests offen ist: ein Fenster.
                  BrowserContext start = playwright.%s().launchPersistentContext(profile, %s);
                  Browser browser = start.browser();
            %s    } finally {
                  deleteProfile(profile);
                }
              }

              /**
               * Ein eigener Browserkontext für den Benutzer role (Rolle, null ohne); sein erstes Fenster schließt das
               * Startfenster des Browsers.
               */
              private static BrowserContext newContext(Browser browser, BrowserContext start, String role) {
                BrowserContext context = browser.newContext();
                context.onPage(page -> {
                  for (Page first : new ArrayList<>(start.pages())) {
                    first.close();
                  }
                });
                // Die Anmeldung über den Anmelde-Adapter der Webseite gehört NICHT zu dieser Klasse: Ist opened nicht
                // gesetzt, meldet niemand an (die Schritte müssen dann selbst anmelden). Space Harvester setzt opened,
                // wenn es den Test ausführt, und meldet jeden neuen Kontext an, sobald die Webseite danach fragt.
                if (opened != null) {
                  opened.accept(context, role);
                }
                return context;
              }

              private static void deleteProfile(Path profile) throws IOException {
                try (var files = Files.walk(profile)) {
                  files.sorted(Comparator.reverseOrder()).forEach(file -> file.toFile().delete());
                }
              }

              /**
               * Wer den Test startet, kann die Werte selbst liefern: {{...}}-Text und Benutzer → Wert. Space Harvester
               * setzt das, wenn es den Test ausführt (Benutzer, Passwörter und Einmalcodes aus seiner KeePass-Anbindung);
               * sonst gelten die Umgebungsvariablen.
               */
              public static java.util.function.BiFunction<String, String, String> values;

              /** Erfährt, aus welchem Testfall die folgenden Schritte stammen (Vorbedingung oder der Fall); darf fehlen. */
              public static java.util.function.Consumer<String> parts;

              /** Erhält Playwright beim Start, um den Lauf abbrechen zu können; darf fehlen. */
              public static java.util.function.Consumer<AutoCloseable> started;

              /**
               * Vergleicht Bildschirmfotos mit ihren Referenzbildern: Browser → (Name, Bild). Space Harvester setzt das,
               * wenn es den Test ausführt (Referenzbilder aus dem Ordner <Testfall>-snapshots); ohne läuft kein
               * Bildvergleich. Nur JDK-Typen, damit die Klasse auch ohne Space Harvester übersetzt.
               */
              public static java.util.function.Function<String, java.util.function.BiConsumer<String,
                  java.util.function.Supplier<byte[]>>> screenshots;

              /**
               * Erhält jeden neuen Browserkontext mit seiner Rolle (Benutzer, null ohne), um ihn über den Anmelde-Adapter
               * der Webseite anzumelden. Space Harvester setzt das, wenn es den Test ausführt; ohne meldet niemand an.
               * Nur JDK-Typen (der Kontext als Object), damit die Klasse auch ohne Space Harvester übersetzt.
               */
              public static java.util.function.BiConsumer<Object, String> opened;

              /** Der Browser des Tests, für die Namen der Referenzbilder (wie Playwright: name-browser-plattform.png). */
              private static final String BROWSER = "%s";

              private static void part(String name) {
                if (parts != null) {
                  parts.accept(name);
                }
              }

              /** Ersetzt jedes {{...}} in text (siehe Klassenkommentar). */
              private String v(String text) {
                if (values != null) {
                  return values.apply(text, user);
                }
                StringBuilder result = new StringBuilder();
                int at = 0;
                while (true) {
                  int open = text.indexOf("{{", at);
                  int close = open < 0 ? -1 : text.indexOf("}}", open + 2);
                  if (close < 0) {
                    return result.append(text.substring(at)).toString();
                  }
                  result.append(text, at, open).append(value(text.substring(open + 2, close).strip(), user));
                  at = close + 2;
                }
              }

            %s}
            """;

    private static String launchOptions(Launch launch) {
        StringBuilder options = new StringBuilder("new BrowserType.LaunchPersistentContextOptions()");
        if (launch.channel() != null && !launch.channel().isBlank()) {
            options.append("\n          .setChannel(").append(TestStep.javaString(launch.channel())).append(')');
        }
        String executable = launch.executable() == null ? "" : launch.executable();
        if (!executable.isBlank()) {
            options.append("\n          .setExecutablePath(Paths.get(System.getProperty(")
                    .append(TestStep.javaString(EXECUTABLE_PROPERTY)).append(", ")
                    .append(TestStep.javaString(executable)).append(")))");
        }
        return options.append("\n          .setHeadless(false)").toString();
    }

    private static String indent(String text, String prefix) {
        StringBuilder result = new StringBuilder();
        for (String line : text.split("\\R")) {
            result.append(line.isEmpty() ? "" : prefix + line).append('\n');
        }
        return result.toString();
    }

    /** A Java class name from the test case's name ({@code Anmelden & Prüfen} → {@code AnmeldenPruefenTest}). */
    public static String className(String name) {
        String plain = Normalizer.normalize((name == null ? "" : name).replace("ä", "ae").replace("ö", "oe")
                .replace("ü", "ue").replace("Ä", "Ae").replace("Ö", "Oe").replace("Ü", "Ue").replace("ß", "ss"),
                Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        StringBuilder result = new StringBuilder();
        for (String part : plain.split("[^A-Za-z0-9]+")) {
            if (!part.isEmpty()) {
                result.append(part.substring(0, 1).toUpperCase(Locale.ROOT)).append(part.substring(1));
            }
        }
        if (result.isEmpty() || !Character.isJavaIdentifierStart(result.charAt(0))) {
            result.insert(0, "Recorded");
        }
        return result.append("Test").toString();
    }
}
