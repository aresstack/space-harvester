package com.aresstack.spaceharvester.provingground.site;

import com.microsoft.playwright.Page;

import java.net.URI;

/**
 * Changing the password of a website's role on the website (Auftrag 3b), moved from WD4J's
 * {@code LoginTool.changePassword}: in the same order, on the page already logged in as the role, open the website's
 * page for the change, fill the current password when the website has that field, ask for the new one, fill it and
 * its repetition, submit. Saving the new password (in KeePass, only after the tester confirms the website took it) is
 * the caller's; nothing here keeps or writes a password, and no message names one.
 *
 * <p>The page of the change is a path of the website; its host comes, as for the login, from the URL field of the
 * role's KeePass entry. No address is stored.</p>
 *
 * @param path          the path of the website's page for the change, e.g. {@code /konto/passwort}; empty = none
 * @param currentField  Playwright selector of the field for the current password; empty = the page has none
 * @param newField      selector of the field for the new password
 * @param repeatField   selector of the field repeating the new password
 * @param submit        selector of the button submitting the change
 * @param rules         what a new password has to meet
 * @param confirmDelaySeconds how long „Ja“ stays disabled when asking whether the website took the password (WD4J:
 *                      the button „Speichern“ after three seconds)
 */
public record PasswordChange(String path, String currentField, String newField, String repeatField, String submit,
                             PasswordRules rules, int confirmDelaySeconds) {

    /** WD4J: „Speichern“ becomes usable after three seconds. */
    public static final int DEFAULT_CONFIRM_DELAY_SECONDS = 3;

    /** What stands in a message in place of a password. */
    public static final String HIDDEN = "***";

    /** Nothing entered yet: no page, no fields, WD4J's rules and delay. */
    public static final PasswordChange NONE = new PasswordChange("", "", "", "", "", PasswordRules.DEFAULTS,
            DEFAULT_CONFIRM_DELAY_SECONDS);

    /** Why the change is not possible as entered (for the button's tooltip), or null. */
    static final String NO_PAGE = "Keine Wechselseite eingetragen (Erweitert › Passwortwechsel).";

    /** Die Beschriftungen in „Erweitert › Passwortwechsel“; der Tooltip nennt fehlende Felder mit denselben Namen. */
    public static final String PATH_LABEL = "Pfad der Wechselseite";
    public static final String CURRENT_FIELD_LABEL = "Feld aktuelles Passwort";
    public static final String NEW_FIELD_LABEL = "Feld neues Passwort";
    public static final String REPEAT_FIELD_LABEL = "Feld Wiederholung";
    public static final String SUBMIT_LABEL = "Knopf Absenden";
    private static final String MISSING = "Es fehlt: ";
    private static final String WHERE = " (Erweitert › Passwortwechsel).";

    /** Asks for the new password once the page of the change is open (WD4J: the dialog with the suggestion). */
    public interface Asker {

        /** The new password for {@code userName} with the old one {@code oldPassword}, or null = cancelled. */
        String newPassword(String userName, String oldPassword);
    }

    public PasswordChange {
        path = strip(path);
        currentField = strip(currentField);
        newField = strip(newField);
        repeatField = strip(repeatField);
        submit = strip(submit);
        rules = rules == null ? PasswordRules.DEFAULTS : rules;
        if (confirmDelaySeconds < 0) {
            throw new IllegalArgumentException("Die Wartezeit darf nicht negativ sein");
        }
    }

    /** Why a change cannot run as entered, as a sentence (the button's tooltip), or null when it can. */
    public String missing() {
        if (path.isEmpty()) {
            return NO_PAGE;
        }
        java.util.List<String> absent = new java.util.ArrayList<>();
        if (newField.isEmpty()) {
            absent.add(NEW_FIELD_LABEL);
        }
        if (repeatField.isEmpty()) {
            absent.add(REPEAT_FIELD_LABEL);
        }
        if (submit.isEmpty()) {
            absent.add(SUBMIT_LABEL);
        }
        return absent.isEmpty() ? null : MISSING + String.join(", ", absent) + WHERE;
    }

    /** The address of the page of the change on the host of {@code entryAddress} (the KeePass entry's URL field). */
    public String address(String entryAddress) {
        if (entryAddress == null || entryAddress.isBlank()) {
            throw new IllegalArgumentException("Der KeePass-Eintrag hat keine Adresse (URL-Feld)");
        }
        URI entry = URI.create(entryAddress.strip());
        if (entry.getScheme() == null || entry.getRawAuthority() == null) {
            throw new IllegalArgumentException("Die Adresse im KeePass-Eintrag ist keine vollständige Adresse");
        }
        String own = path.startsWith("/") ? path : "/" + path;
        return entry.getScheme() + "://" + entry.getRawAuthority() + own;
    }

    /**
     * Runs the change on {@code page} (logged in as the role): opens the page of the change, fills the current
     * password when there is a field for it, asks {@code asker}, fills the new password twice and submits.
     *
     * @return the new password as submitted, or null when the asker cancelled (then nothing was submitted)
     */
    public String run(Page page, String entryAddress, String userName, String oldPassword, Asker asker) {
        String why = missing();
        if (why != null) {
            throw new IllegalStateException(why);
        }
        page.navigate(address(entryAddress));
        if (!currentField.isEmpty()) {
            page.locator(currentField).waitFor();
            page.fill(currentField, oldPassword == null ? "" : oldPassword);
        }
        String newPassword = asker.newPassword(userName, oldPassword);
        if (newPassword == null) {
            return null;
        }
        page.locator(newField).waitFor();
        page.fill(newField, newPassword);
        page.locator(repeatField).waitFor();
        page.fill(repeatField, newPassword);
        page.click(submit);
        return newPassword;
    }

    public PasswordChange withPath(String value) {
        return new PasswordChange(value, currentField, newField, repeatField, submit, rules, confirmDelaySeconds);
    }

    public PasswordChange withFields(String current, String fresh, String repeat, String button) {
        return new PasswordChange(path, current, fresh, repeat, button, rules, confirmDelaySeconds);
    }

    public PasswordChange withRules(PasswordRules value) {
        return new PasswordChange(path, currentField, newField, repeatField, submit, value, confirmDelaySeconds);
    }

    public PasswordChange withConfirmDelaySeconds(int value) {
        return new PasswordChange(path, currentField, newField, repeatField, submit, rules, value);
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }
}
