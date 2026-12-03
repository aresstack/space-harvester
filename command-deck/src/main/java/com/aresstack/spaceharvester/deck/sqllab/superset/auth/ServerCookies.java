package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.deck.http.CookieJar;
import java.net.CookieHandler;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Die Cookies einer Verbindung zu einem Superset-Server, nur im Arbeitsspeicher: Superset bindet das CSRF-Token an
 * eine Sitzung, deren Cookie bei jeder schreibenden Anfrage mitgehen muss. Angenommen und gesendet werden Cookies
 * ausschließlich für den Server der Verbindung (Schema, Rechner und Port gleich); vorher und für jedes andere Ziel
 * bleibt der Speicher stumm. Die Regeln für Domain, Pfad, {@code Secure} und Ablauf sind die des gemeinsamen
 * {@link CookieJar} (RFC 6265). Jede Verbindung hat ihren eigenen Speicher.
 */
final class ServerCookies extends CookieHandler {

    private static final String COOKIE = "Cookie";
    private static final String SET_COOKIE = "set-cookie";
    private static final int NO_PORT = -1;

    private volatile URI server;
    private volatile CookieJar jar = new CookieJar();

    /** Legt den Server der Verbindung fest; erst danach nimmt der Speicher etwas an. */
    void bind(URI server) {
        this.server = server;
    }

    /** Verwirft alle Cookies (Trennen, neues Token). */
    void clear() {
        jar = new CookieJar();
    }

    /** Ob ein Cookie an {@code target} ginge (für Tests und die Diagnose; nie der Wert). */
    boolean holdsAnyFor(URI target) {
        return owns(target) && !jar.header(target).isEmpty();
    }

    @Override
    public Map<String, List<String>> get(URI uri, Map<String, List<String>> requestHeaders) {
        if (!owns(uri)) {
            return Map.of();
        }
        // Eine Zeile für alle Cookies (RFC 6265 5.4), nie eine Zeile je Cookie.
        String header = jar.header(uri);
        return header.isEmpty() ? Map.of() : Map.of(COOKIE, List.of(header));
    }

    @Override
    public void put(URI uri, Map<String, List<String>> responseHeaders) {
        if (!owns(uri) || responseHeaders == null) {
            return;
        }
        responseHeaders.forEach((name, values) -> {
            if (name != null && SET_COOKIE.equals(name.toLowerCase(Locale.ROOT)) && values != null) {
                jar.store(uri, values);
            }
        });
    }

    private boolean owns(URI target) {
        URI bound = server;
        return bound != null && target != null
                && lower(bound.getScheme()).equals(lower(target.getScheme()))
                && lower(bound.getHost()).equals(lower(target.getHost()))
                && port(bound) == port(target);
    }

    private static String lower(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT);
    }

    private static int port(URI uri) {
        if (uri.getPort() != NO_PORT) {
            return uri.getPort();
        }
        try {
            return uri.toURL().getDefaultPort();
        } catch (java.net.MalformedURLException | IllegalArgumentException e) {
            return NO_PORT;
        }
    }
}
