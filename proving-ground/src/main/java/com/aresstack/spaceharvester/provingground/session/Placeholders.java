package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.recorder.AriaSecrets;
import com.aresstack.spaceharvester.provingground.run.Totp;
import com.aresstack.spaceharvester.provingground.run.UserCredentials;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Placeholders without AI (task 3, point 5): what the tester typed is compared with the role's valid values from the
 * vault and replaced by the existing placeholders before anything is stored or shown, by the rules of the recorder
 * (29.11., {@code recorder.RecordingCollector}):
 * <ul>
 *   <li>typed or expected text: the placeholder only when the whole text is the value ({@code {{user.login}}},
 *       {@code {{otp()}}} for a code valid now or in one of the {@code windows} periods around it,
 *       {@code {{secret.<field>}}} for the password and the named secret fields);</li>
 *   <li>the page state (ARIA snapshot, also of a check): every such value replaced ({@link AriaSecrets#shown},
 *       {@link AriaSecrets#cleanedCheck}); when a secret still stands there after that, the state goes;</li>
 *   <li>a step whose text became a placeholder keeps no page state (Playwright takes it in the middle of typing, a
 *       part of the value may show there);</li>
 *   <li>locator, address and the rest of the code are never changed.</li>
 * </ul>
 *
 * <p>The role's values are read from the vault once, when the session starts (review of #1845: every key typed is a
 * step, the vault must not be asked for each), held in memory for the session only and dropped by {@link #forget()};
 * never stored or logged. A typed text recognized as a one-time code is remembered the same way: a page may still
 * show it after its period, and there it is replaced as well.</p>
 */
public final class Placeholders {

    /** How many periods of the one-time code before and after the current one count, unless set otherwise. */
    public static final int DEFAULT_OTP_WINDOWS = 1;
    public static final String LOGIN = "{{user.login}}";
    public static final String OTP = "{{otp()}}";
    /** The variable of the entry's password. */
    public static final String PASSWORD_FIELD = "Passwort";

    private final Clock clock;
    private final int windows;
    private String login;
    /** The secret values read at the start, with their variables (password, fields). */
    private List<AriaSecrets.Secret> fixed;
    private String otpSecret;
    /** Codes typed in this session, kept for later page states. */
    private final List<String> typedCodes = new ArrayList<>();

    /**
     * Reads the role's values once; fails with a clear message when the vault does not answer (then the session does
     * not start).
     *
     * @param access  the role's entry in the vault; null = nothing to compare with
     * @param fields  names of further secret fields of the entry the project uses ({@code {{secret.<field>}}})
     * @param windows periods of the one-time code before and after the current one that count (0 = only the current)
     */
    public Placeholders(UserCredentials access, Collection<String> fields, Clock clock, int windows) {
        this.clock = clock;
        this.windows = Math.max(0, windows);
        List<AriaSecrets.Secret> read = new ArrayList<>();
        if (access != null) {
            try {
                login = access.login();
                for (String field : fields == null ? List.<String>of() : fields) {
                    add(read, access.fields().apply(field), "{{secret." + field + "}}");
                }
                add(read, access.password().get(), "{{secret." + PASSWORD_FIELD + "}}");
                otpSecret = access.otpSecret().get();
            } catch (RuntimeException unreadable) {
                throw new IllegalStateException("Die Werte der Rolle sind in KeePass nicht lesbar: "
                        + (unreadable.getMessage() == null ? unreadable.toString() : unreadable.getMessage()),
                        unreadable);
            }
        }
        fixed = read;
    }

    /** No values to compare with: steps stay as they are. */
    public static Placeholders none(Clock clock) {
        return new Placeholders(null, List.of(), clock, 0);
    }

    /** Drops the values read and the codes remembered (the end of the session); steps stay as they are from now. */
    public synchronized void forget() {
        login = null;
        fixed = List.of();
        otpSecret = null;
        typedCodes.clear();
    }

    /** The step with the role's values replaced. */
    public synchronized TestStep apply(TestStep step) {
        List<String> codes = codes();
        List<AriaSecrets.Secret> secrets = new ArrayList<>(fixed);
        for (String code : codes) {
            add(secrets, code, OTP);
        }
        for (String code : typedCodes) {
            add(secrets, code, OTP);
        }
        if (secrets.isEmpty() && (login == null || login.isEmpty())) {
            return step;
        }
        List<AriaSecrets.Secret> all = new ArrayList<>(secrets);
        if (login != null && !login.isEmpty()) {
            all.add(new AriaSecrets.Secret(login, LOGIN));
        }
        TestStep result = step;
        boolean replaced = false;
        for (AriaSecrets.Secret value : all) {
            if (value.typed().equals(result.text())) {
                String typed = result.text();
                if (OTP.equals(value.variable()) && !typedCodes.contains(typed)) {
                    typedCodes.add(typed);
                }
                result = result.withText(value.variable());
                if (result.code() != null && result.code().contains(TestStep.javaString(typed))) {
                    result = result.withCode(null);
                }
                replaced = true;
            }
            if ("assertValue".equals(result.name()) && value.typed().equals(result.value())) {
                result = result.withValue(value.variable());
            }
        }
        if (replaced) {
            return result.withAriaSnapshot(null);
        }
        if ("assertSnapshot".equals(result.name())) {
            result = AriaSecrets.cleanedCheck(result, all);
        } else if (result.ariaSnapshot() != null) {
            String clean = AriaSecrets.shown(result.ariaSnapshot(), all);
            if (!clean.equals(result.ariaSnapshot())) {
                result = result.withAriaSnapshot(clean);
            }
        }
        List<String> values = secrets.stream().map(AriaSecrets.Secret::typed).toList();
        if (!values.isEmpty() && AriaSecrets.checkLeaks(result, values)) {
            // a foreign format is never surely replaced completely: the state goes, the step stays; a check of the
            // state also loses its code, which holds the state again (review of #1845)
            result = result.withAriaSnapshot(null);
            if ("assertSnapshot".equals(result.name())) {
                result = result.withCode(null);
            }
        }
        return result;
    }

    private static void add(List<AriaSecrets.Secret> secrets, String value, String variable) {
        if (value != null && !value.isEmpty() && secrets.stream().noneMatch(s -> s.typed().equals(value))) {
            secrets.add(new AriaSecrets.Secret(value, variable));
        }
    }

    /** The one-time codes valid now and in the periods around it; empty without a secret. */
    private List<String> codes() {
        String secret = otpSecret;
        List<String> codes = new ArrayList<>();
        if (secret == null || secret.isBlank()) {
            return codes;
        }
        Instant now = clock.instant();
        int period = Totp.period(secret);
        for (int step = -windows; step <= windows; step++) {
            codes.add(Totp.code(secret, now.plusSeconds((long) step * period)));
        }
        return codes;
    }
}
