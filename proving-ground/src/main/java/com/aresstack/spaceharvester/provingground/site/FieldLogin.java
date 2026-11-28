package com.aresstack.spaceharvester.provingground.site;

import com.microsoft.playwright.Page;

/**
 * The adapter "über Felder" (WD4J's {@code DefaultLoginStrategy} and the login part of its {@code LoginTool} in one):
 * waits for the user name field, fills user name, password and, when the form has a field for it and the role's
 * KeePass entry a secret, the one-time code, then submits. The selectors come from the website.
 */
public final class FieldLogin implements LoginStrategy {

    private final LoginFields fields;

    public FieldLogin(LoginFields fields) {
        this.fields = fields == null ? LoginFields.DEFAULTS : fields;
    }

    @Override
    public void performLogin(Page page, LoginUser user) {
        page.locator(fields.username()).waitFor();
        page.fill(fields.username(), user.login());
        page.fill(fields.password(), user.password());
        if (!fields.otp().isEmpty() && user.hasOtp()) {
            page.fill(fields.otp(), user.otp());
        }
        page.click(fields.submit());
    }
}
