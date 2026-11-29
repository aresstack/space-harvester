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
 * <p>The values compared with are asked from the vault on each use and never kept, stored or logged.</p>
 */
public final class Placeholders {

    /** How many periods of the one-time code before and after the current one count, unless set otherwise. */
    public static final int DEFAULT_OTP_WINDOWS = 1;
    public static final String LOGIN = "{{user.login}}";
    public static final String OTP = "{{otp()}}";
    /** The variable of the entry's password. */
    public static final String PASSWORD_FIELD = "Passwort";

    private final UserCredentials access;
    private final Collection<String> fields;
    private final Clock clock;
    private final int windows;

    /**
     * @param access  the role's entry in the vault; null = nothing to compare with
     * @param fields  names of further secret fields of the entry the project uses ({@code {{secret.<field>}}})
     * @param windows periods of the one-time code before and after the current one that count (0 = only the current)
     */
    public Placeholders(UserCredentials access, Collection<String> fields, Clock clock, int windows) {
        this.access = access;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
        this.clock = clock;
        this.windows = Math.max(0, windows);
    }

    /** No values to compare with: steps stay as they are. */
    public static Placeholders none(Clock clock) {
        return new Placeholders(null, List.of(), clock, 0);
    }

    /** The step with the role's values replaced. */
    public TestStep apply(TestStep step) {
        if (access == null) {
            return step;
        }
        List<AriaSecrets.Secret> secrets = secrets();
        List<AriaSecrets.Secret> all = new ArrayList<>(secrets);
        String login = access.login();
        if (login != null && !login.isEmpty()) {
            all.add(new AriaSecrets.Secret(login, LOGIN));
        }
        TestStep result = step;
        boolean replaced = false;
        for (AriaSecrets.Secret value : all) {
            if (value.typed().equals(result.text())) {
                String typed = result.text();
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
            // a foreign format is never surely replaced completely: the state goes, the step stays
            result = result.withAriaSnapshot(null);
        }
        return result;
    }

    /** The secret values of the role now: password, named fields, the valid one-time codes. */
    private List<AriaSecrets.Secret> secrets() {
        List<AriaSecrets.Secret> secrets = new ArrayList<>();
        for (String field : fields) {
            add(secrets, access.fields().apply(field), "{{secret." + field + "}}");
        }
        add(secrets, access.password().get(), "{{secret." + PASSWORD_FIELD + "}}");
        for (String code : codes()) {
            add(secrets, code, OTP);
        }
        return secrets;
    }

    private static void add(List<AriaSecrets.Secret> secrets, String value, String variable) {
        if (value != null && !value.isEmpty() && secrets.stream().noneMatch(s -> s.typed().equals(value))) {
            secrets.add(new AriaSecrets.Secret(value, variable));
        }
    }

    /** The one-time codes valid now and in the periods around it; empty without a secret. */
    private List<String> codes() {
        String secret = access.otpSecret().get();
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
