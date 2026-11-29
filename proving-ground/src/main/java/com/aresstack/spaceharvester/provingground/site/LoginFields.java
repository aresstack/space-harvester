package com.aresstack.spaceharvester.provingground.site;

/**
 * The fields of the login form for the adapter "über Felder" (WD4J's {@code LoginConfig} selectors, the defaults of
 * its {@code DefaultLoginStrategy}): Playwright selectors for user name, password, one-time code and the submit
 * button. An empty one-time field = the form asks for no code.
 */
public record LoginFields(String username, String password, String otp, String submit) {

    public static final String DEFAULT_USERNAME = "input[name='username']";
    public static final String DEFAULT_PASSWORD = "input[name='password']";
    public static final String DEFAULT_OTP = "input[name='otp']";
    public static final String DEFAULT_SUBMIT = "button[type='submit']";

    public static final LoginFields DEFAULTS = new LoginFields(DEFAULT_USERNAME, DEFAULT_PASSWORD, DEFAULT_OTP,
            DEFAULT_SUBMIT);

    public LoginFields {
        username = orDefault(username, DEFAULT_USERNAME);
        password = orDefault(password, DEFAULT_PASSWORD);
        otp = otp == null ? DEFAULT_OTP : otp.strip();
        submit = orDefault(submit, DEFAULT_SUBMIT);
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
