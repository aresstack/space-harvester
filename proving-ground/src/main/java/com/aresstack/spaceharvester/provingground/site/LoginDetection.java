package com.aresstack.spaceharvester.provingground.site;

import java.net.URI;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * How a run sees that the website asks for a login (WD4J's {@code LoginConfig} and {@code LoginRedirectSentry}): the
 * main document is redirected (one of {@code statusCodes}) to a page whose path starts with one of
 * {@code pathPrefixes}. The prefixes are paths only; the host is the one of the role's KeePass entry (its URL field).
 * With {@code otherServer} the login page may lie on another host (a central login server): it counts there only when
 * the redirect chain began on the application's host (Nachtrag 2b, B). No address of that server is stored.
 */
public record LoginDetection(List<String> pathPrefixes, Set<Integer> statusCodes, boolean otherServer) {

    /** WD4J's defaults: general, no page of a real application. */
    public static final List<String> DEFAULT_PATH_PREFIXES = List.of("/login", "/signin");
    public static final Set<Integer> DEFAULT_STATUS_CODES = Set.of(301, 302, 303, 307, 308);

    public static final LoginDetection DEFAULTS = new LoginDetection(DEFAULT_PATH_PREFIXES, DEFAULT_STATUS_CODES);

    /** Login page on the application's host only. */
    public LoginDetection(List<String> pathPrefixes, Set<Integer> statusCodes) {
        this(pathPrefixes, statusCodes, false);
    }

    /** This detection with or without a login page on another server. */
    public LoginDetection withOtherServer(boolean allowed) {
        return new LoginDetection(pathPrefixes, statusCodes, allowed);
    }

    public LoginDetection {
        pathPrefixes = pathPrefixes == null ? DEFAULT_PATH_PREFIXES : pathPrefixes.stream()
                .filter(prefix -> prefix != null && !prefix.isBlank()).map(String::strip).toList();
        statusCodes = statusCodes == null ? DEFAULT_STATUS_CODES : Set.copyOf(statusCodes);
    }

    /** The status codes as one text, separated by spaces, in order (for the settings field). */
    public String statusText() {
        return statusCodes.stream().sorted().map(String::valueOf).collect(Collectors.joining(" "));
    }

    /** Status codes from a text separated by spaces or commas; fails with the word that is no code. */
    public static Set<Integer> statusCodes(String text) {
        Set<Integer> codes = new LinkedHashSet<>();
        for (String word : (text == null ? "" : text).split("[\\s,;]+")) {
            if (word.isEmpty()) {
                continue;
            }
            try {
                codes.add(Integer.parseInt(word));
            } catch (NumberFormatException noCode) {
                throw new IllegalArgumentException("Kein Statuscode: " + word);
            }
        }
        return codes;
    }

    /** Path prefixes from a text separated by spaces or commas. */
    public static List<String> pathPrefixes(String text) {
        return Arrays.stream((text == null ? "" : text).split("[\\s,;]+")).filter(word -> !word.isEmpty()).toList();
    }

    /**
     * Whether {@code url} is the login page: its path starts with a prefix and, when {@code host} is known (from the
     * KeePass entry), it is on that host.
     */
    public boolean isLoginPage(String url, String host) {
        return isLoginPage(url, host, null);
    }

    /**
     * As {@link #isLoginPage(String, String)}; with {@link #otherServer()} a page on another host counts as well when
     * {@code chainStart}, the address of the redirect chain's first request, is on {@code host}.
     */
    public boolean isLoginPage(String url, String host, String chainStart) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        URI uri;
        try {
            uri = URI.create(url.strip());
        } catch (IllegalArgumentException notAnAddress) {
            return false;
        }
        if (host != null && !host.isEmpty() && uri.getHost() != null && !sameHost(uri.getHost(), host)
                && !(otherServer && sameHost(hostOf(chainStart), host))) {
            return false;
        }
        String path = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : uri.getPath();
        for (String prefix : pathPrefixes) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameHost(String a, String b) {
        return a != null && b != null && a.toLowerCase(Locale.ROOT).equals(b.toLowerCase(Locale.ROOT));
    }

    /** The host of an address from a KeePass URL field, or null when it has none. */
    public static String hostOf(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        try {
            String host = URI.create(address.strip()).getHost();
            return host == null || host.isEmpty() ? null : host;
        } catch (IllegalArgumentException notAnAddress) {
            return null;
        }
    }
}
