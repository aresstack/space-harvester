package com.aresstack.spaceharvester.provingground.site;

import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.run.Totp;
import com.aresstack.spaceharvester.provingground.run.UserCredentials;

import java.time.Clock;
import java.util.function.Consumer;

/**
 * The role an adapter logs in as, with its access data from KeePass (WD4J's {@code UserRegistry.User} without the
 * stored password): read only when asked, never written anywhere.
 */
public final class LoginUser {

    private final TestUser role;
    private final UserCredentials access;
    private final Clock clock;
    private final Consumer<String> handedOut;

    /**
     * @param handedOut learns every secret and code handed to the adapter, to mask it in messages (may be null)
     */
    public LoginUser(TestUser role, UserCredentials access, Clock clock, Consumer<String> handedOut) {
        this.role = role;
        this.access = access;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.handedOut = handedOut == null ? value -> { } : handedOut;
    }

    /** The role as the test model knows it. */
    public TestUser testUser() {
        return role;
    }

    /** The name of the role (no secret; the AI may see it). */
    public String role() {
        return role.name();
    }

    /** The user name of the role's KeePass entry. */
    public String login() {
        String login = access == null ? null : access.login();
        if (login == null || login.isEmpty()) {
            throw new IllegalStateException("Rolle " + role.name() + ": KeePass-Eintrag ohne Benutzernamen");
        }
        return login;
    }

    /** The password of the role's KeePass entry. */
    public String password() {
        String password = access == null ? null : access.password().get();
        if (password == null) {
            throw new IllegalStateException("Rolle " + role.name() + ": KeePass-Eintrag ohne Passwort");
        }
        return handed(password);
    }

    /** Whether the role's KeePass entry has a one-time secret. */
    public boolean hasOtp() {
        String secret = access == null ? null : access.otpSecret().get();
        return secret != null && !secret.isBlank();
    }

    /** The one-time code valid now ({@link Totp}, googleauth as in WD4J). */
    public String otp() {
        String secret = access == null ? null : access.otpSecret().get();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("Rolle " + role.name() + ": KeePass-Eintrag ohne OTP-Geheimnis");
        }
        handedOut.accept(secret);
        return handed(Totp.code(secret, clock.instant()));
    }

    /** A further field of the entry by name (e.g. "PIN"), else its password. */
    public String secret(String field) {
        String value = access == null ? null : access.secret(field);
        if (value == null) {
            throw new IllegalStateException("Rolle " + role.name() + ": KeePass-Eintrag ohne Feld " + field);
        }
        return handed(value);
    }

    private String handed(String value) {
        handedOut.accept(value);
        return value;
    }

    @Override
    public String toString() {
        return "Rolle " + role.name();
    }
}
