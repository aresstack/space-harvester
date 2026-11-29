package com.aresstack.spaceharvester.provingground.recorder;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.google.gson.JsonObject;

import java.util.ArrayList;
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
 * the player resolves at run time. The same holds for the page state Playwright records with the following actions
 * (its ARIA snapshot shows the value of the filled field): the value becomes the variable there too. In a check of
 * that state ({@code assertSnapshot}) it is hidden in a pattern ({@link AriaSecrets}).</p>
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
    /** Shown when a step is not taken over because a password stays in it (its locator, for instance). */
    static final String STEP_NOT_TAKEN = "Ein Schritt enthielt ein Passwort, das sich nicht sicher ersetzen lässt "
            + "(etwa im Locator). Er wurde nicht übernommen.";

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
                return step;
            }
            case "actionUpdated" -> {
                TestStep step = TestStep.of(data).withCode(code);
                if (target.size() == 0) {
                    step = masked(step);
                    if (step != null) {
                        target.add(step);
                    }
                } else {
                    // the id first: the typed secret is remembered under the step it belongs to
                    step = masked(step.withIdOf(target.last()));
                    if (step == null) {
                        target.remove(target.size() - 1);
                        lastDropped = true;
                    } else {
                        target.replace(target.size() - 1, step);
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
        // withText also replaces the typed text in Playwright's code; should it still be there, the code goes
        TestStep masked = step.withText(variable);
        if (masked.code() != null && typed != null && !typed.isEmpty() && masked.code().contains(typed)) {
            masked = masked.withCode(null);
        }
        // Playwright takes this page state in the middle of typing: a page that shows the input may show a part of
        // the password there, which no replacement finds for sure. The step keeps no page state; the next one has it.
        // no safeguard here: text and code are masked just now, and while typing the value is only a beginning of
        // the password (one letter is in many a locator, also in the field's own)
        return scrubbed(masked.withAriaSnapshot(null));
    }

    private static final String ARIA_CHECK = ".matchesAriaSnapshot(";

    /**
     * The safeguard after replacing: replacing in a foreign format is never surely complete, so the whole step is
     * looked through once more. A page state that is only shown goes when something stays; a check of the page state
     * is not taken over (Versuch 0b, decided 29.11.), and neither is a step that keeps a password elsewhere. Answers
     * null for a step not taken over, after telling {@link #notices}.
     */
    private TestStep safe(TestStep step) {
        if (!leaks(step)) {
            return step;
        }
        if ("assertSnapshot".equals(step.name())) {
            notices.accept(CHECK_NOT_TAKEN);
            return null;
        }
        TestStep without = step.withAriaSnapshot(null);
        if (!leaks(without)) {
            return without;
        }
        notices.accept(STEP_NOT_TAKEN);
        return null;
    }

    /** Whether any text of {@code step} (every field, decoded) still holds a password typed so far. */
    private boolean leaks(TestStep step) {
        List<String> texts = new ArrayList<>();
        strings(step.toJson(), texts);
        for (AriaSecrets.Secret secret : typedSecrets.values()) {
            for (String text : texts) {
                if (AriaSecrets.leaks(text, secret.typed())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void strings(com.google.gson.JsonElement element, List<String> into) {
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            into.add(element.getAsString());
        } else if (element.isJsonObject()) {
            element.getAsJsonObject().entrySet().forEach(entry -> strings(entry.getValue(), into));
        } else if (element.isJsonArray()) {
            element.getAsJsonArray().forEach(item -> strings(item, into));
        }
    }

    /**
     * The step without any password typed so far: in its page state ({@link AriaSecrets#shown}), in a check of the
     * page state ({@link AriaSecrets#checked}, its code written anew from the cleaned state as Playwright's generator
     * writes it: {@code matchesAriaSnapshot(quote(snapshot))}), and in other code as the variable.
     */
    private TestStep scrubbed(TestStep step) {
        if (typedSecrets.isEmpty()) {
            return step;
        }
        TestStep result = step;
        // the same password typed again into a normal field (repeated, „show password“): the variable, as there
        String text = step.text();
        if (text != null && !(lastIsSecret && "fill".equals(step.name()))) {
            String clean = text;
            for (AriaSecrets.Secret secret : typedSecrets.values()) {
                clean = clean.replace(secret.typed(), secret.variable());
            }
            if (!clean.equals(text)) {
                result = result.withText(clean);
            }
        }
        String snapshot = result.ariaSnapshot();
        if (snapshot != null) {
            boolean check = "assertSnapshot".equals(step.name());
            String clean = check ? AriaSecrets.checked(snapshot, typedSecrets.values())
                    : AriaSecrets.shown(snapshot, typedSecrets.values());
            if (!clean.equals(snapshot)) {
                result = result.withAriaSnapshot(clean);
                String code = result.code();
                int call = code == null ? -1 : code.indexOf(ARIA_CHECK);
                if (check && call >= 0 && code.stripTrailing().endsWith(");")) {
                    result = result.withCode(code.substring(0, call + ARIA_CHECK.length()) + QUOTE.toJson(clean) + ");");
                }
            }
        }
        String code = result.code();
        if (code != null) {
            String clean = code;
            for (AriaSecrets.Secret secret : typedSecrets.values()) {
                clean = clean.replace(javaContent(secret.typed()), secret.variable());
            }
            if (!clean.equals(code)) {
                result = result.withCode(clean);
            }
        }
        return result;
    }

    /** {@code text} as it appears inside a Java string literal of Playwright's code. */
    private static String javaContent(String text) {
        String quoted = QUOTE.toJson(text);
        return quoted.substring(1, quoted.length() - 1);
    }

    private static final com.google.gson.Gson QUOTE = new com.google.gson.GsonBuilder().disableHtmlEscaping().create();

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
