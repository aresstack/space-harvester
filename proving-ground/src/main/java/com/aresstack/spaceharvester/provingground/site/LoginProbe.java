package com.aresstack.spaceharvester.provingground.site;

import com.aresstack.spaceharvester.provingground.model.Check;
import com.aresstack.spaceharvester.provingground.model.Scope;
import com.aresstack.spaceharvester.provingground.model.ScopeEntry;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.run.CaseRunResult;
import com.aresstack.spaceharvester.provingground.run.CheckResult;
import com.aresstack.spaceharvester.provingground.run.ProjectRunResult;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import com.aresstack.spaceharvester.provingground.store.TestCaseFile;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;

/**
 * „Anmeldung testen“ (ADR 0050 section 6): a one-step test of the website as one role, run by the normal runner with
 * the website's adapter: open the address from the role's KeePass entry ({@code {{user.url}}}), log in when the login
 * page comes, and report the page reached. The report names the role and the path, never a user name, password or
 * one-time code.
 */
public final class LoginProbe {

    static final String SUITE = "anmeldung";
    static final String CASE = "testen";
    static final String PAGE = "Seite";

    private LoginProbe() {
    }

    /** Writes the probe for {@code role} of {@code website} into {@code directory} and returns its project. */
    public static TestProject write(Website website, TestUser role, Path directory) throws IOException {
        JsonObject open = new JsonObject();
        open.addProperty("name", "openPage");
        open.addProperty("url", "{{user.url}}");
        TestCase probe = new TestCase("Anmeldung testen", List.of(TestStep.action("page@anmeldung", open)
                .withCode("Page page = context.newPage();\npage.navigate(\"{{user.url}}\");")));
        String file = ProjectFile.defaultCaseFile(SUITE, CASE);
        TestCaseFile.write(probe, directory.resolve(file));
        TestCaseEntry entry = TestCaseEntry.of(CASE, "Anmeldung testen", file).withScope(Scope.EMPTY.withAfterEach(
                List.of(ScopeEntry.check(PAGE, "{{url()}}", new Check("regex", "")))));
        TestProject project = new TestProject(website.name(), Scope.EMPTY, List.of(), List.of(role), role.name(),
                List.of(TestSuite.of(SUITE, "Anmeldung", List.of(entry))), website.id());
        ProjectFile.write(project, directory);
        return project;
    }

    /** What the probe found, for the status line: the page reached as the role, or why it failed. */
    public static String report(ProjectRunResult result, TestUser role) {
        CaseRunResult run = result.cases().isEmpty() ? null : result.cases().get(0);
        if (run == null) {
            return "Anmeldung testen: kein Ergebnis";
        }
        if (!run.passed()) {
            String why = run.error() != null ? run.error()
                    : run.steps() != null && run.steps().failure() != null ? run.steps().failure().error()
                    : "fehlgeschlagen";
            return "Anmeldung als Rolle " + role.name() + " fehlgeschlagen: " + why;
        }
        String page = run.checks().stream().filter(check -> PAGE.equals(check.name())).map(CheckResult::value)
                .findFirst().orElse("");
        return "Angemeldet als Rolle " + role.name() + ", Seite " + path(page);
    }

    private static String path(String url) {
        try {
            String path = URI.create(url).getPath();
            return path == null || path.isEmpty() ? "/" : path;
        } catch (IllegalArgumentException notAnAddress) {
            return url;
        }
    }
}
