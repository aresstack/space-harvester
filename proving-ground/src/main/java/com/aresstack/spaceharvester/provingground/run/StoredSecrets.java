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
        return values(fields(testCase), users, credentials);
    }

    /** The vault's values of {@code fields} for {@code users}: read now, held only for the cleaning, never written. */
    public static List<String> values(Collection<String> fields, Collection<TestUser> users, Credentials credentials) {
        List<String> values = new ArrayList<>();
        for (TestUser user : users) {
            UserCredentials access = credentials.of(user);
            if (access == null) {
                continue;
            }
            for (String field : fields) {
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

    /**
     * As {@link #clean(TestCase, Collection)}, for the checks a run named ({@code flagged}, numbers from 1): one the
     * cleaning left as it was still counts as holding a password, since the run found one there (the password may
     * have been typed by a login the vault values here do not reach). Never reported clean without a change.
     */
    public static Cleaned clean(TestCase testCase, Collection<String> values, Collection<Integer> flagged) {
        Cleaned cleaned = clean(testCase, values);
        java.util.TreeSet<Integer> remaining = new java.util.TreeSet<>(cleaned.remaining());
        for (Integer number : flagged) {
            int i = number - 1;
            if (i >= 0 && i < testCase.size()
                    && testCase.step(i).toJson().equals(cleaned.testCase().step(i).toJson())) {
                remaining.add(number);
            }
        }
        return new Cleaned(cleaned.testCase(), List.copyOf(remaining));
    }

    /**
     * The fields of the vault typed as passwords by {@code reference} and everything that runs before it: the
     * project's and its suite's preconditions and its own, each with theirs ({@code read} gives a case's steps).
     */
    public static Set<String> fields(com.aresstack.spaceharvester.provingground.model.TestProject project,
                                     String reference,
                                     java.util.function.Function<String, TestCase> read) {
        java.util.LinkedHashSet<String> references = new java.util.LinkedHashSet<>();
        List<String> starts = new ArrayList<>(project.preconditions());
        int slash = reference.indexOf('/');
        com.aresstack.spaceharvester.provingground.model.TestSuite suite =
                slash < 0 ? null : project.suite(reference.substring(0, slash));
        if (suite != null) {
            starts.addAll(suite.preconditions());
        }
        starts.add(reference);
        for (String start : starts) {
            references.addAll(project.preconditionsOf(start));
            references.add(start);
        }
        Set<String> fields = new LinkedHashSet<>();
        for (String each : references) {
            TestCase testCase = read.apply(each);
            if (testCase != null) {
                fields.addAll(fields(testCase));
            }
        }
        return fields;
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
