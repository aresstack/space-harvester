package com.aresstack.spaceharvester.provingground.run;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.recorder.AriaSecrets;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks of the page state ({@code assertSnapshot}) in test cases saved before the recorder took passwords out of
 * them (Versuch 0b): the run finds them, as the password is known while it plays; cleaning them changes the file only
 * on a click, and removing a check that cannot be cleaned only after asking (decided 29.11.). The value is never
 * named.
 */
public final class StoredSecrets {

    private static final Pattern SECRET_VARIABLE = Pattern.compile("\\{\\{\\s*secret\\.([^}\\s]+)\\s*}}");

    private StoredSecrets() {
    }

    /** The numbers (from 1) of the checks of the page state in {@code testCase} that hold one of {@code values}. */
    public static List<Integer> checksWithSecrets(TestCase testCase, Collection<String> values) {
        List<Integer> found = new ArrayList<>();
        for (int i = 0; i < testCase.size(); i++) {
            TestStep step = testCase.step(i);
            if ("assertSnapshot".equals(step.name()) && AriaSecrets.checkLeaks(step, values)) {
                found.add(i + 1);
            }
        }
        return found;
    }

    /** The fields of the vault the test case types as passwords ({@code {{secret.<Feld>}}} in its steps). */
    public static Set<String> fields(TestCase testCase) {
        Set<String> fields = new LinkedHashSet<>();
        for (TestStep step : testCase.steps()) {
            Matcher variable = SECRET_VARIABLE.matcher(step.toJson().toString());
            while (variable.find()) {
                fields.add(variable.group(1));
            }
        }
        return fields;
    }

    /**
     * The passwords {@code testCase} types, as the vault holds them for {@code users}: read now, held only for the
     * cleaning, never written.
     */
    public static List<String> values(TestCase testCase, Collection<TestUser> users, Credentials credentials) {
        List<String> values = new ArrayList<>();
        for (TestUser user : users) {
            UserCredentials access = credentials.of(user);
            if (access == null) {
                continue;
            }
            for (String field : fields(testCase)) {
                String value = access.secret(field);
                if (value != null && !value.isEmpty() && !values.contains(value)) {
                    values.add(value);
                }
            }
        }
        return values;
    }

    /** A test case after cleaning, and the checks that still hold a password (numbers from 1). */
    public record Cleaned(TestCase testCase, List<Integer> remaining) {
    }

    /** {@code testCase} with the password hidden in every check of the page state, as the recorder does it now. */
    public static Cleaned clean(TestCase testCase, Collection<String> values) {
        List<AriaSecrets.Secret> secrets = values.stream().map(value -> new AriaSecrets.Secret(value, "")).toList();
        List<TestStep> steps = new ArrayList<>();
        for (TestStep step : testCase.steps()) {
            steps.add(AriaSecrets.cleanedCheck(step, secrets));
        }
        TestCase cleaned = new TestCase(testCase.name(), steps);
        return new Cleaned(cleaned, checksWithSecrets(cleaned, values));
    }

    /** {@code testCase} without the steps numbered {@code numbers} (from 1). */
    public static TestCase without(TestCase testCase, Collection<Integer> numbers) {
        List<TestStep> steps = new ArrayList<>();
        for (int i = 0; i < testCase.size(); i++) {
            if (!numbers.contains(i + 1)) {
                steps.add(testCase.step(i));
            }
        }
        return new TestCase(testCase.name(), steps);
    }

    /** The notice for a run: which checks hold a password, never the value. */
    public static String notice(String caseName, List<Integer> numbers) {
        String which = numbers.size() == 1 ? "Prüfung in Schritt " + numbers.get(0)
                : "Prüfungen in den Schritten " + String.join(", ", numbers.stream().map(String::valueOf).toList());
        return which + " von „" + caseName + "“ " + (numbers.size() == 1 ? "enthält" : "enthalten") + " ein Passwort";
    }
}
