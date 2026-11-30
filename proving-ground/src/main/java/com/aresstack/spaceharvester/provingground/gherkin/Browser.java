package com.aresstack.spaceharvester.provingground.gherkin;

import com.microsoft.playwright.Page;

/**
 * What a Gherkin step written in Java uses (ADR 0050, step 5): the page of the browser, already logged in as the role
 * through the website's adapter, the values of {@code {{...}}} placeholders and the playing of a recorded test case.
 * The one running the feature (Proving Ground, or later the exported package) hands this in for the duration of the
 * run; a step never opens a browser or reads KeePass itself.
 *
 * <pre>{@code
 * @Wenn("ich nach {string} suche")
 * public void suche(String begriff) {
 *     Browser.page().getByLabel("Suche").fill(begriff);
 * }
 * }</pre>
 */
public final class Browser {

    /** What the one running the feature hands in; on the thread that runs it. */
    public interface Session {

        /** The page of {@code role} (null = the test case's user), logged in; opened at the first call. */
        Page page(String role);

        /** {@code text} with its {@code {{...}}} placeholders resolved for {@code role} (null = the test case's user). */
        String value(String text, String role);

        /** Plays the recorded test case {@code reference} ({@code <suite>/<case>}) on the open pages. */
        void testCase(String reference);

        /** After every line of the feature (a login page that came meanwhile is logged in, as after a step). */
        default void afterLine() {
        }
    }

    /** Why a step cannot run: it was called outside a run. */
    static final String OUTSIDE = "Kein Browser: Der Schritt läuft nur in einem Lauf von Proving Ground";

    private static final ThreadLocal<Session> CURRENT = new ThreadLocal<>();

    private Browser() {
    }

    /** The page of the test case's user, logged in. */
    public static Page page() {
        return current().page(null);
    }

    /** The page of {@code role}, logged in as that role through the website's adapter. */
    public static Page page(String role) {
        return current().page(role);
    }

    /** {@code text} with its placeholders ({@code {{user.login}}}, {@code {{otp()}}}, …) resolved. */
    public static String value(String text) {
        return current().value(text, null);
    }

    /**
     * Short for {@link #value(String)}: recorded code put into a step writes its texts as {@code v("...")}, as in a
     * test class written in Java ({@link StepWriter}).
     */
    public static String v(String text) {
        return value(text);
    }

    /** Plays the recorded test case {@code reference} ({@code <suite>/<case>}). */
    public static void testCase(String reference) {
        current().testCase(reference);
    }

    private static Session current() {
        Session session = CURRENT.get();
        if (session == null) {
            throw new IllegalStateException(OUTSIDE);
        }
        return session;
    }

    /** The session of this thread, or null outside a run. */
    static Session session() {
        return CURRENT.get();
    }

    /** Hands {@code session} to the steps on this thread until the returned handle is closed. */
    static AutoCloseable use(Session session) {
        Session before = CURRENT.get();
        CURRENT.set(session);
        return () -> {
            if (before == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(before);
            }
        };
    }
}
