package com.aresstack.spaceharvester.provingground.site;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Response;

import java.net.URI;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Logs a run in when the website asks for it (the logic of WD4J's {@code auth.LoginRedirectSentry}, ADR 0050 section
 * 6): it listens to the responses of each watched context; a main document redirected to the login page
 * ({@link LoginDetection}) marks its page, once per page call (the redirect chain's first request), and
 * {@link #loginIfNeeded(BrowserContext)} runs the adapter on the marked pages. No navigating back: the server forwards
 * after the login. Redirects while the adapter runs (its own form) are not marked again, so a wrong password does not
 * loop; the login fails instead when the login page stays.
 *
 * <p>Unlike WD4J the events come from Playwright (the response of the main document) instead of the WebDriver BiDi
 * layer, and the adapter runs after the step on the run's own thread (Playwright Java has one thread per connection)
 * instead of on a worker; that also makes WD4J's debounce timers unnecessary.</p>
 */
public final class LoginSentry {

    private final LoginDetection detection;
    private final LoginStrategy strategy;
    private final boolean alsoWhenOpened;
    private final Map<BrowserContext, Watched> contexts = new IdentityHashMap<>();

    private static final class Watched {
        final LoginUser user;
        final Supplier<String> hostOf;
        String host;
        boolean hostKnown;
        /** Pages sent to the login page, with the address their redirect chain began at. */
        final Map<Page, String> pending = new IdentityHashMap<>();
        final Set<Request> handled = Collections.newSetFromMap(new IdentityHashMap<>());
        /** The adapter runs in this context: its own redirects are not marked (per context, 2b C). */
        boolean loggingIn;

        Watched(LoginUser user, Supplier<String> hostOf) {
            this.user = user;
            this.hostOf = hostOf;
        }

        /** The host of the role's KeePass entry, read once when first needed. */
        String host() {
            if (!hostKnown) {
                host = hostOf == null ? null : hostOf.get();
                hostKnown = true;
            }
            return host;
        }
    }

    public LoginSentry(LoginDetection detection, LoginStrategy strategy) {
        this(detection, strategy, false);
    }

    /** {@code alsoWhenOpened}: a page that opens the login page directly (no redirect) is logged in too. */
    public LoginSentry(LoginDetection detection, LoginStrategy strategy, boolean alsoWhenOpened) {
        this.detection = detection == null ? LoginDetection.DEFAULTS : detection;
        this.strategy = strategy;
        this.alsoWhenOpened = alsoWhenOpened;
    }

    /**
     * Watches {@code context} of {@code user}; {@code host} gives the host of the role's KeePass entry (null = any),
     * asked when the first redirect comes.
     */
    public void watch(BrowserContext context, LoginUser user, Supplier<String> host) {
        Watched watched = new Watched(user, host);
        contexts.put(context, watched);
        context.onResponse(response -> seen(watched, response));
    }

    /** Whether a page of {@code context} was redirected to the login page and not logged in yet. */
    public boolean pending(BrowserContext context) {
        Watched watched = contexts.get(context);
        return watched != null && !watched.pending.isEmpty();
    }

    /** Logs in on every page of {@code context} that was sent to the login page since; fails when that fails. */
    public void loginIfNeeded(BrowserContext context) {
        Watched watched = contexts.get(context);
        if (watched == null || watched.pending.isEmpty()) {
            return;
        }
        for (Page page : new ArrayList<>(watched.pending.keySet())) {
            String chainStart = watched.pending.remove(page);
            if (!page.isClosed()) {
                login(page, watched, chainStart);
            }
        }
    }

    /** Whether {@code url} is the login page of the role watched in {@code context}. */
    public boolean isLoginPage(BrowserContext context, String url) {
        Watched watched = contexts.get(context);
        return detection.isLoginPage(url, watched == null ? null : watched.host());
    }

    private void seen(Watched watched, Response response) {
        if (watched.loggingIn) {
            return;
        }
        try {
            Request request = response.request();
            boolean redirect = detection.statusCodes().contains(response.status());
            boolean opened = alsoWhenOpened && request.redirectedFrom() == null && response.status() < 300;
            if (!request.isNavigationRequest() || !redirect && !opened) {
                return;
            }
            Frame frame = response.frame();
            if (frame == null || frame.parentFrame() != null) {
                return;
            }
            String target = redirect ? target(response.url(), response.headerValue("location")) : response.url();
            Request first = request;
            while (first.redirectedFrom() != null) {
                first = first.redirectedFrom();
            }
            // a login page on another server counts only when the chain began on the application (2b B)
            if (!detection.isLoginPage(target, watched.host(), first.url())) {
                return;
            }
            if (watched.handled.add(first)) {
                watched.pending.put(frame.page(), first.url());
            }
        } catch (PlaywrightException gone) {
            // the page closed meanwhile: nothing to log in
        }
    }

    private void login(Page page, Watched watched, String chainStart) {
        if (strategy == null) {
            return;
        }
        watched.loggingIn = true;
        // waiting and the message follow the rule of the marking: the chain that led here began at chainStart
        try {
            strategy.performLogin(page, watched.user);
            page.waitForURL(url -> !detection.isLoginPage(url, watched.host(), chainStart));
        } catch (PlaywrightException failed) {
            throw new IllegalStateException("Anmeldung als " + watched.user + " fehlgeschlagen: "
                    + (detection.isLoginPage(safeUrl(page), watched.host(), chainStart)
                    ? "die Anmeldeseite " + path(safeUrl(page)) + " erscheint weiter" : firstLine(failed)), failed);
        } finally {
            watched.loggingIn = false;
        }
    }

    /** The address a redirect leads to: its Location against the redirecting address, else that address. */
    static String target(String from, String location) {
        if (location == null || location.isBlank()) {
            return from;
        }
        try {
            return URI.create(from).resolve(location.strip()).toString();
        } catch (IllegalArgumentException notAnAddress) {
            return location.strip();
        }
    }

    private static String safeUrl(Page page) {
        try {
            return page.url();
        } catch (PlaywrightException closed) {
            return "";
        }
    }

    private static String path(String url) {
        try {
            String path = URI.create(url).getPath();
            return path == null || path.isEmpty() ? "/" : path;
        } catch (IllegalArgumentException notAnAddress) {
            return url;
        }
    }

    private static String firstLine(Throwable failure) {
        String message = failure.getMessage() == null ? failure.toString() : failure.getMessage();
        int end = message.indexOf('\n');
        return end < 0 ? message : message.substring(0, end);
    }
}
