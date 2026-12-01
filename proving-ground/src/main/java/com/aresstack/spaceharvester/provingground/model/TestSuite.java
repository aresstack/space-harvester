package com.aresstack.spaceharvester.provingground.model;

import java.util.List;

/**
 * A suite of test cases with its own hooks and preconditions.
 *
 * @param id            unique within the project (also its directory below the project)
 * @param name          shown name
 * @param scope         its hooks
 * @param preconditions test cases played before each of its test cases, as {@code <suite>/<case>}
 * @param cases         its test cases in run order
 * @param description   what the suite covers; may be empty
 * @param featureFile   the suite's Gherkin file ({@code .feature}), relative to the project directory; null until it is
 *                      first written. As in Cucumber the suite is the feature and its Gherkin test cases are the
 *                      scenarios in it (Angelo 01.12.2026)
 */
public record TestSuite(String id, String name, Scope scope, List<String> preconditions, List<TestCaseEntry> cases,
                        String description, String featureFile) {

    /** A suite without its own Gherkin file yet. */
    public TestSuite(String id, String name, Scope scope, List<String> preconditions, List<TestCaseEntry> cases,
                     String description) {
        this(id, name, scope, preconditions, cases, description, null);
    }

    public TestSuite {
        if (id == null || id.isBlank() || id.contains("/")) {
            throw new IllegalArgumentException("Ungültige Suite-ID: " + id);
        }
        name = name == null || name.isBlank() ? id : name;
        scope = scope == null ? Scope.EMPTY : scope;
        preconditions = preconditions == null ? List.of() : List.copyOf(preconditions);
        cases = cases == null ? List.of() : List.copyOf(cases);
        description = description == null ? "" : description;
        featureFile = featureFile == null || featureFile.isBlank() ? null : featureFile;
        long distinct = cases.stream().map(TestCaseEntry::id).distinct().count();
        if (distinct != cases.size()) {
            throw new IllegalArgumentException("Suite " + id + ": Testfall-IDs doppelt");
        }
    }

    public static TestSuite of(String id, String name, List<TestCaseEntry> cases) {
        return new TestSuite(id, name, Scope.EMPTY, List.of(), cases, "");
    }

    /** The test case with this id, or null. */
    public TestCaseEntry testCase(String caseId) {
        return cases.stream().filter(entry -> entry.id().equals(caseId)).findFirst().orElse(null);
    }

    /** This suite with {@code testCase} replacing the one of the same id, or appended. */
    public TestSuite withCase(TestCaseEntry testCase) {
        java.util.List<TestCaseEntry> copy = new java.util.ArrayList<>(cases);
        int index = -1;
        for (int i = 0; i < copy.size(); i++) {
            if (copy.get(i).id().equals(testCase.id())) {
                index = i;
            }
        }
        if (index < 0) {
            copy.add(testCase);
        } else {
            copy.set(index, testCase);
        }
        return withCases(copy);
    }

    /** This suite without the test case {@code caseId}. */
    public TestSuite withoutCase(String caseId) {
        return withCases(cases.stream().filter(entry -> !entry.id().equals(caseId)).toList());
    }

    public TestSuite withScope(Scope value) {
        return new TestSuite(id, name, value, preconditions, cases, description, featureFile);
    }

    public TestSuite withPreconditions(List<String> value) {
        return new TestSuite(id, name, scope, value, cases, description, featureFile);
    }

    public TestSuite withCases(List<TestCaseEntry> value) {
        return new TestSuite(id, name, scope, preconditions, value, description, featureFile);
    }

    /** This suite under another shown name (its id and directory stay). */
    public TestSuite withName(String value) {
        return new TestSuite(id, value, scope, preconditions, cases, description, featureFile);
    }

    /** This suite with its Gherkin file {@code value} (relative to the project directory). */
    public TestSuite withFeatureFile(String value) {
        return new TestSuite(id, name, scope, preconditions, cases, description, value);
    }
}
