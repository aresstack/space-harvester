package com.aresstack.spaceharvester.deck.http;

import java.net.CookieHandler;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Die Cookies einer Anmeldung, die über mehrere Server führt (Anwendung und Anmeldedienst), als
 * {@code CookieHandler} eines HTTP-Clients und nur im Arbeitsspeicher. Jeder Server bekommt allein seine eigenen
 * Cookies: Die Regeln für Domain, Pfad, {@code Secure} und Ablauf sind die des {@link CookieJar} (RFC 6265). Jede
 * Verbindung hat ihren eigenen Speicher.
 */
public final class SessionCookies extends CookieHandler {

    private static final String COOKIE = "Cookie";
    private static final String SET_COOKIE = "set-cookie";

    private volatile CookieJar jar = new CookieJar();

    /** Verwirft alle Cookies (Trennen). */
    public void clear() {
        jar = new CookieJar();
    }

    /** Ob ein Cookie an {@code target} ginge (für Tests und die Diagnose; nie der Wert). */
    public boolean holdsAnyFor(URI target) {
        return target != null && !jar.header(target).isEmpty();
    }

    /** Name und Pfad der Cookies, die an {@code target} gingen, nie ihr Wert (für die Diagnose). */
    public List<String> namesFor(URI target) {
        return target == null ? List.of() : jar.describe(target);
    }

    @Override
    public Map<String, List<String>> get(URI uri, Map<String, List<String>> requestHeaders) {
        if (uri == null) {
            return Map.of();
        }
        // Eine Zeile für alle Cookies (RFC 6265 5.4), nie eine Zeile je Cookie.
        String header = jar.header(uri);
        return header.isEmpty() ? Map.of() : Map.of(COOKIE, List.of(header));
    }

    @Override
    public void put(URI uri, Map<String, List<String>> responseHeaders) {
        if (uri == null || responseHeaders == null) {
            return;
        }
        responseHeaders.forEach((name, values) -> {
            if (name != null && SET_COOKIE.equals(name.toLowerCase(Locale.ROOT)) && values != null) {
                jar.store(uri, values);
            }
        });
    }
}
