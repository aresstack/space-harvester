package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.provingground.model.TestStep;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ein aufgenommener Schritt in Worten für Menschen (UX-Manager 29.11.2026), etwa „Klick auf Knopf ‚Suchen‘“ oder
 * „Eingabe in ‚Titel‘: Der kleine Drache“. Übersetzt wird nur, was sich aus Aktion und Locator sicher lesen lässt;
 * alles andere bleibt Playwrights Rohtext ({@link TestStep#describe()}), nie geraten.
 */
final class StepWords {

    /** {@code internal:role=button[name="Suchen"i]}: Rolle und Name. */
    private static final Pattern ROLE = Pattern.compile("internal:role=([a-z]+)\\[name=\"((?:[^\"\\\\]|\\\\.)*)\"[is]?]");
    /** {@code internal:label="Titel"i} oder {@code internal:text="…"i}: Art und Text. */
    private static final Pattern NAMED = Pattern.compile("internal:(label|text|placeholder)=\"((?:[^\"\\\\]|\\\\.)*)\"[is]?");
    /** Die Rollen, die wir benennen; eine andere bleibt roh. */
    private static final Map<String, String> ROLES = Map.ofEntries(
            Map.entry("button", "Knopf"), Map.entry("link", "Link"), Map.entry("textbox", "Feld"),
            Map.entry("checkbox", "Kästchen"), Map.entry("radio", "Optionsfeld"), Map.entry("combobox", "Auswahl"),
            Map.entry("tab", "Reiter"), Map.entry("menuitem", "Menüpunkt"), Map.entry("option", "Eintrag"),
            Map.entry("heading", "Überschrift"), Map.entry("cell", "Zelle"), Map.entry("row", "Zeile"),
            Map.entry("img", "Bild"), Map.entry("searchbox", "Suchfeld"));

    private StepWords() {
    }

    /** Der Schritt in Worten, oder sein Rohtext, wenn er sich nicht sicher übersetzen lässt. */
    static String of(TestStep step) {
        String words = words(step);
        return words == null ? step.describe() : words;
    }

    private static String words(TestStep step) {
        String name = step.name();
        if (name == null) {
            return null;
        }
        if ("navigate".equals(name) || "openPage".equals(name)) {
            return step.url() == null ? null : "Seite öffnen: " + step.url();
        }
        String target = target(step.selector());
        if (target == null) {
            return null;
        }
        return switch (name) {
            case "click" -> "Klick auf " + target;
            case "fill" -> step.text() == null ? null : "Eingabe in " + target + ": " + step.text();
            case "check" -> "Ankreuzen: " + target;
            case "uncheck" -> "Kreuz entfernen: " + target;
            default -> null;
        };
    }

    /** Das Ziel des Locators in Worten, etwa „Knopf ‚Suchen‘“ oder „‚Titel‘“; null, wenn es nicht sicher lesbar ist. */
    private static String target(String selector) {
        if (selector == null) {
            return null;
        }
        Matcher role = ROLE.matcher(selector);
        if (role.matches()) {
            String kind = ROLES.get(role.group(1));
            return kind == null ? null : kind + " " + quoted(role.group(2));
        }
        Matcher named = NAMED.matcher(selector);
        if (named.matches()) {
            return switch (named.group(1)) {
                case "text" -> "Text " + quoted(named.group(2));
                default -> quoted(named.group(2));
            };
        }
        return null;
    }

    private static String quoted(String text) {
        return "‚" + text.replace("\\\"", "\"").replace("\\\\", "\\") + "‘";
    }
}
