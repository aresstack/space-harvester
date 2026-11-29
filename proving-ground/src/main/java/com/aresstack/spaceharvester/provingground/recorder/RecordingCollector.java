package com.aresstack.spaceharvester.provingground.recorder;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Applies the recorder's events to a test case, as Playwright's own recorder app does: {@code actionAdded} appends a
 * step, {@code actionUpdated} replaces the last one (Playwright merged it: further typing into the same field, a
 * double click), {@code signalAdded} attaches a popup, download or dialog to the last step of that page. The merging
 * itself is Playwright's ({@code shouldMergeAction}: same action AND same selector), so typing into two fields in a
 * row keeps both.
 *
 * <p>Text typed into a password field never reaches the test case: it becomes {@code {{secret.<field>}}}, a variable
 * the player resolves at run time. Later steps, by what a change would do to the test (29.11.; a password can be
 * short, a PIN „1234“ is part of many an address):</p>
 * <ol>
 *   <li>the page state recorded with an action (its ARIA snapshot shows the value of the filled field): the value
 *       becomes the variable; the state is only shown, so what stays there takes the state with it;</li>
 *   <li>a check of that state ({@code assertSnapshot}): the value is hidden in a pattern ({@link AriaSecrets}); a
 *       check whose state still holds it is not taken over, with a notice;</li>
 *   <li>typed and expected text ({@code fill}, {@code assertText}, {@code assertValue}): the variable only when the
 *       whole text is the password;</li>
 *   <li>locator, address and everything else: never changed, the step always stays; when such a field holds the
 *       password a notice names the step, never the value.</li>
 * </ol>
 */
final class RecordingCollector {

    static final String SECRET_PREFIX = "secret.";
    private static final Pattern NAMED = Pattern.compile("(?:name|label|placeholder)=\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern LABEL = Pattern.compile("internal:(?:label|attr=\\[placeholder)=\"((?:[^\"\\\\]|\\\\.)*)\"");

    private final TestCase target;
    private final boolean maskPasswords;
    private boolean lastIsSecret;
    /**
     * Per password fill (step id): what was typed and its variable. In memory only, for the page state of the
     * following steps; Playwright sends the whole text again with every key, so the last one of a step counts.
     */
    private final Map<String, AriaSecrets.Secret> typedSecrets = new LinkedHashMap<>();
    /** Whether Playwright's current (last added) action was dropped because it came during a pause. */
    private boolean lastDropped;
    private final Consumer<String> notices;

    /** Shown when a check of the page state is not taken over (the safeguard, Versuch 0b); the value is never named. */
    static final String CHECK_NOT_TAKEN = "Eine Prüfung des Seitenzustands enthielt ein Passwort in einer Form, die sich "
            + "nicht sicher ersetzen lässt. Sie wurde nicht übernommen. Bitte über einem kleineren Bereich prüfen.";
    /** Steps already named by {@link #resembling}: one notice per step, also while Playwright merges into it. */
    private final java.util.Set<String> named = new java.util.HashSet<>();

    /** Steps whose whole text became the variable (rule 3), to be named by {@link #replaced} once. */
    private final java.util.Set<String> textReplaced = new java.util.HashSet<>();
    private final java.util.Set<String> namedReplaced = new java.util.HashSet<>();

    /** Shown for step {@code number} (from 1) whose whole text became the variable: that changes what the test does. */
    static String replaced(int number) {
        return "In Schritt " + number + " wurde ein Text, der einem Passwort gleicht, durch die Variable ersetzt. "
                + "Bitte prüfen.";
    }

    /** Shown for step {@code number} (from 1) whose locator, address or other field holds a password (rule 4). */
    static String resembling(int number) {
        return "Schritt " + number + " enthält eine Zeichenfolge, die einem Passwort gleicht. Bitte prüfen.";
    }

    RecordingCollector(TestCase target, boolean maskPasswords) {
        this(target, maskPasswords, notice -> { });
    }

    /** {@code notices}: what the recorder could not take over, to show (on the recording thread). */
    RecordingCollector(TestCase target, boolean maskPasswords, Consumer<String> notices) {
        this.target = target;
        this.maskPasswords = maskPasswords;
        this.notices = notices;
    }

    /**
     * Applies one {@code recorderEvent}; {@code isPasswordField} is asked only for a newly added {@code fill}.
     * Answers the step that was added or changed, or null.
     */
    TestStep apply(JsonObject event, Predicate<TestStep> isPasswordField) {
        return apply(event, true, isPasswordField);
    }

    /**
     * As {@link #apply(JsonObject, Predicate)}; {@code recorded = false} for an event of a pause: it is not taken
     * over, and a later merge into that action (typing on after the pause) becomes a new step instead of replacing
     * the last recorded one.
     */
    TestStep apply(JsonObject event, boolean recorded, Predicate<TestStep> isPasswordField) {
        String kind = event.has("event") ? event.get("event").getAsString() : "";
        JsonObject data = event.has("data") && event.get("data").isJsonObject() ? event.getAsJsonObject("data") : null;
        if (data == null) {
            return null;
        }
        if (!recorded) {
            if ("actionAdded".equals(kind)) {
                lastDropped = true;
            }
            return null;
        }
        if ("actionUpdated".equals(kind) && lastDropped) {
            kind = "actionAdded"; // the action began during the pause: what follows it is a step of its own
        }
        String code = event.has("code") && event.get("code").isJsonPrimitive() ? event.get("code").getAsString() : null;
        switch (kind) {
            case "actionAdded" -> {
                lastDropped = false;
                TestStep step = TestStep.of(data).withCode(code);
                lastIsSecret = maskPasswords && "fill".equals(step.name()) && isPasswordField.test(step);
                step = masked(step);
                if (step == null) {
                    lastDropped = true; // further typing into it is no step either
                    return null;
                }
                target.add(step);
                lookedAt(step, target.size());
                return step;
            }
            case "actionUpdated" -> {
                TestStep step = TestStep.of(data).withCode(code);
                if (target.size() == 0) {
                    step = masked(step);
                    if (step != null) {
                        target.add(step);
                        lookedAt(step, target.size());
                    }
                } else {
                    // the id first: the typed secret is remembered under the step it belongs to
                    step = masked(step.withIdOf(target.last()));
                    if (step == null) {
                        target.remove(target.size() - 1);
                        lastDropped = true;
                    } else {
                        target.replace(target.size() - 1, step);
                        lookedAt(step, target.size());
                    }
                }
                return step;
            }
            case "signalAdded" -> {
                String page = data.has("pageGuid") ? data.get("pageGuid").getAsString() : null;
                JsonObject signal = data.has("signal") && data.get("signal").isJsonObject()
                        ? data.getAsJsonObject("signal") : null;
                if (signal == null) {
                    return null;
                }
                for (int i = target.size() - 1; i >= 0; i--) {
                    if (page == null || page.equals(target.step(i).pageGuid())) {
                        TestStep step = target.step(i).withSignal(signal);
                        step = step.withCode(withSignal(step.code(), signal, i));
                        target.replace(i, step);
                        return step;
                    }
                }
                return null;
            }
            default -> {
                return null;
            }
        }
    }

    private TestStep masked(TestStep step) {
        if (!lastIsSecret || !"fill".equals(step.name())) {
            return safe(scrubbed(step));
        }
        String typed = step.text();
        String variable = "{{" + SECRET_PREFIX + fieldName(step.selector()) + "}}";
        if (typed != null && !typed.isEmpty()) {
            typedSecrets.put(step.id(), new AriaSecrets.Secret(typed, variable));
        }
        // withText also replaces the typed text in Playwright's code; should it still be there as a text of its own,
        // the code goes (only the whole literal: a short password may well be part of the locator)
        TestStep masked = step.withText(variable);
        if (masked.code() != null && typed != null && !typed.isEmpty()
                && masked.code().contains(TestStep.javaString(typed))) {
            masked = masked.withCode(null);
        }
        // Playwright takes this page state in the middle of typing: a page that shows the input may show a part of
        // the password there, which no replacement finds for sure. The step keeps no page state; the next one has it.
        return masked.withAriaSnapshot(null);
    }

    /**
     * The safeguard after replacing, for the page state only (a foreign format is never surely replaced completely):
     * a state that is only shown goes when something stays; a check of the page state is not taken over (Versuch 0b,
     * decided 29.11.). Answers null for a check not taken over, after telling {@link #notices}.
     */
    private TestStep safe(TestStep step) {
        List<String> typed = typedSecrets.values().stream().map(AriaSecrets.Secret::typed).toList();
        if (typed.isEmpty() || step.ariaSnapshot() == null && !"assertSnapshot".equals(step.name())) {
            return step;
        }
        if (!AriaSecrets.checkLeaks(step, typed)) {
            return step;
        }
        if ("assertSnapshot".equals(step.name())) {
            notices.accept(CHECK_NOT_TAKEN);
            return null;
        }
        return step.withAriaSnapshot(null);
    }

    /**
     * Rule 4: a step whose locator, address, text or code holds a password stays as it is; the notice names it once.
     * Not for the password fill itself: while typing, a beginning of the password is in many a locator.
     */
    private void lookedAt(TestStep step, int number) {
        if (typedSecrets.isEmpty() || typedSecrets.containsKey(step.id())) {
            return;
        }
        // rule 3 may be chance (PIN „1234“, later a quantity „1234“): the replacement changes the test, so it is named
        if (textReplaced.contains(step.id()) && namedReplaced.add(step.id())) {
            notices.accept(replaced(number));
        }
        if (named.contains(step.id())) {
            return;
        }
        if (AriaSecrets.resembles(step, typedSecrets.values())) {
            named.add(step.id());
            notices.accept(resembling(number));
        }
    }

    /**
     * The step without any password typed so far where replacing cannot change what the test does: in its page state
     * ({@link AriaSecrets#shown}), in a check of the page state ({@link AriaSecrets#checked}, its code written anew
     * from the cleaned state as Playwright's generator writes it: {@code matchesAriaSnapshot(quote(snapshot))}), and
     * as the whole typed or expected text. Locator, address and the rest of the code stay (29.11.).
     */
    private TestStep scrubbed(TestStep step) {
        if (typedSecrets.isEmpty()) {
            return step;
        }
        TestStep result = step;
        // the same password typed again into a normal field (repeated, „show password“), or expected: the variable
        for (AriaSecrets.Secret secret : typedSecrets.values()) {
            if (secret.typed().equals(result.text())) {
                result = result.withText(secret.variable());
                textReplaced.add(step.id());
            }
            if ("assertValue".equals(result.name()) && secret.typed().equals(result.value())) {
                result = result.withValue(secret.variable());
                textReplaced.add(step.id());
            }
        }
        if ("assertSnapshot".equals(result.name())) {
            result = AriaSecrets.cleanedCheck(result, typedSecrets.values());
        } else if (result.ariaSnapshot() != null) {
            String snapshot = result.ariaSnapshot();
            String clean = AriaSecrets.shown(snapshot, typedSecrets.values());
            if (!clean.equals(snapshot)) {
                result = result.withAriaSnapshot(clean);
            }
        }
        return result;
    }

    private static final Pattern USED_PAGE = Pattern.compile("\\b(page\\d*)\\s*\\.");

    /**
     * Playwright's code of an action with a signal that arrived after it. In the program mode the recorder sends the
     * code with the action, before it knows of the popup, download or dialog; this wraps it as Playwright's
     * {@code JavaLanguageGenerator.generateAction} writes it once the signal is there.
     */
    String withSignal(String code, JsonObject signal, int stepIndex) {
        if (code == null || code.isBlank()) {
            return code;
        }
        Matcher used = USED_PAGE.matcher(code);
        String subject = used.find() ? used.group(1) : "page";
        String name = signal.has("name") ? signal.get("name").getAsString() : "";
        String body = code.strip();
        return switch (name) {
            case "popup" -> "Page " + popupAlias(signal, stepIndex) + " = " + subject + ".waitForPopup(() -> {\n  "
                    + body + "\n});";
            case "download" -> "Download download" + (signal.has("downloadAlias")
                    ? signal.get("downloadAlias").getAsString() : "") + " = " + subject
                    + ".waitForDownload(() -> {\n  " + body + "\n});";
            case "dialog" -> subject + ".onceDialog(dialog -> {\n  System.out.println(String.format(\"Dialog message: %s\","
                    + " dialog.message()));\n  dialog.dismiss();\n});\n" + body;
            default -> code;
        };
    }

    /** Playwright's alias rule: pages are named page, page1, page2 ... in the order they first appear. */
    private String popupAlias(JsonObject signal, int stepIndex) {
        java.util.LinkedHashSet<String> guids = new java.util.LinkedHashSet<>();
        for (int i = 0; i <= stepIndex && i < target.size(); i++) {
            guids.add(target.step(i).pageGuid());
        }
        String popup = signal.has("popupPageGuid") ? signal.get("popupPageGuid").getAsString() : null;
        int index = new java.util.ArrayList<>(guids).indexOf(popup);
        int n = index >= 0 ? index : guids.size();
        return "page" + (n == 0 ? "" : String.valueOf(n));
    }

    /** A variable name for the field of {@code selector}: its accessible name or label, else "password". */
    static String fieldName(String selector) {
        if (selector != null) {
            Matcher label = LABEL.matcher(selector);
            Matcher named = NAMED.matcher(selector);
            String name = label.find() ? label.group(1) : named.find() ? named.group(1) : null;
            if (name != null) {
                String cleaned = name.replace("\\\"", "\"").replaceAll("[^\\p{L}\\p{N}_-]+", "_")
                        .replaceAll("^_+|_+$", "");
                if (!cleaned.isEmpty()) {
                    return cleaned;
                }
            }
        }
        return "password";
    }
}
