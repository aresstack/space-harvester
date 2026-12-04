package com.aresstack.spaceharvester.deck.http;

import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * Was die Anmeldungen des Command Deck über ein HTTP-Ziel wissen müssen: ob Zugangsdaten dorthin gehen dürfen, und
 * wie es in einem Protokoll oder einer Meldung steht, ohne etwas Vertrauliches zu nennen.
 */
public final class HttpTargets {

    private HttpTargets() {
    }

    /** HTTPS, oder HTTP nur auf dem eigenen Rechner (Nachbau der Tests): nur dorthin gehen Zugangsdaten. */
    public static boolean secure(URI uri) {
        if (uri == null || uri.getHost() == null) {
            return false;
        }
        if ("https".equalsIgnoreCase(uri.getScheme())) {
            return true;
        }
        if (!"http".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        String host = uri.getHost();
        if ("localhost".equalsIgnoreCase(host)) {
            return true;
        }
        try {
            return host.matches("[0-9.]+|\\[?[0-9a-fA-F:]+]?") && InetAddress.getByName(host).isLoopbackAddress();
        } catch (java.net.UnknownHostException e) {
            return false;
        }
    }

    /** Host, Pfad und nur die Namen der Parameter, nie ihre Werte (dort stehen Codes, Sitzungs- und SAML-Daten). */
    public static String safe(URI uri) {
        if (uri == null) {
            return "?";
        }
        StringBuilder text = new StringBuilder();
        text.append(uri.getScheme()).append("://").append(uri.getRawAuthority())
                .append(uri.getRawPath() == null ? "" : uri.getRawPath());
        String query = uri.getRawQuery();
        if (query != null && !query.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (String part : query.split("&")) {
                int eq = part.indexOf('=');
                names.add(eq < 0 ? part : part.substring(0, eq));
            }
            text.append(" [Parameter: ").append(String.join(", ", names)).append(']');
        }
        return text.toString();
    }
}
