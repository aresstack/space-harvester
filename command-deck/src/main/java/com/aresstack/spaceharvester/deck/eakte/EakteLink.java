package com.aresstack.spaceharvester.deck.eakte;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Verweis auf eine Mappe oder ein Dokument der E-Akte im Link-Konzept der App (wie {@code confluence:} für
 * Wissensquellen und {@code file:} für lokale Dateien): das Präfix {@value #PREFIX} vor der vollständigen
 * WebDAV-Adresse des Eintrags. Die Adresse ist dieselbe, mit der der Bereich den Eintrag liest
 * ({@code DAV:href} auf dem Server der Sitzung), also genau das, was der Server liefert; erfunden wird nichts.
 *
 * <p>Fabasoft bildet in der WebDAV-Adresse die Objektnamen ab (Fabasoft Integration for WebDAV: „The object name …
 * is mapped to the resource name“). Die Adresse hält deshalb, solange niemand die Mappen auf dem Weg umbenennt oder
 * verschiebt; die Objektadresse ({@code COO.…}) bleibt dabei zwar gleich, ein Dokument lässt sich über sie per
 * WebDAV aber nicht direkt lesen.
 *
 * @param address vollständige WebDAV-Adresse ({@code https://server/…}), prozentkodiert wie vom Server
 */
public record EakteLink(URI address) {

    /** Präfix der E-Akte im Link-Konzept der App. */
    public static final String PREFIX = "eakte:";

    public EakteLink {
        Objects.requireNonNull(address, "address");
        String scheme = address.getScheme() == null ? "" : address.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http") || address.getHost() == null) {
            throw new IllegalArgumentException("E-Akte-Link: keine WebDAV-Adresse");
        }
    }

    /** Der Verweis auf den Eintrag {@code href} (Pfad, wie der Server ihn liefert) auf dem Server von {@code profile}. */
    public static EakteLink of(EakteProfile profile, String href) {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(href, "href");
        return new EakteLink(profile.webdav().resolve(path(href)));
    }

    /** Liest einen Verweis mit Präfix; alles andere ist keiner. */
    public static Optional<EakteLink> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String value = text.strip();
        if (!value.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return Optional.empty();
        }
        try {
            return Optional.of(new EakteLink(URI.create(value.substring(PREFIX.length()))));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Der Verweis mit Präfix, so wie die App ihn ablegt. */
    public String value() {
        return PREFIX + address;
    }

    /** Der echte Link ohne Präfix (zum Kopieren und für den Browser). */
    public String url() {
        return address.toString();
    }

    /** Der Pfad auf dem Server ({@code DAV:href}), damit liest der Bereich den Eintrag. */
    public String href() {
        String raw = address.getRawPath();
        return raw == null || raw.isEmpty() ? "/" : raw;
    }

    /** Ob der Verweis auf den Server dieser Sitzung zeigt. */
    public boolean on(EakteProfile profile) {
        return profile != null && profile.isEakte(address);
    }

    /**
     * Ob {@code href} (Mappe oder Dokument) gleich {@code other} ist; ein abschließender Schrägstrich zählt nicht,
     * Groß/klein schon (WebDAV unterscheidet {@code A.txt} und {@code a.txt}).
     */
    public static boolean same(String href, String other) {
        return href != null && other != null && trimmed(href).equals(trimmed(other));
    }

    /** Ob {@code href} die Mappe {@code folder} selbst ist oder in ihr (auch tiefer) liegt. */
    public static boolean within(String href, String folder) {
        if (href == null || folder == null) {
            return false;
        }
        String inner = trimmed(href);
        String outer = trimmed(folder);
        return inner.equals(outer) || inner.startsWith(outer + "/");
    }

    private static String trimmed(String href) {
        String text = path(href);
        while (text.length() > 1 && text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return text;
    }

    /** Pfad eines {@code href}, auch wenn der Server eine vollständige Adresse liefert; ohne Anteil hinter {@code #}. */
    private static String path(String href) {
        String trimmed = href.strip().replace(" ", "%20");
        int hash = trimmed.indexOf('#');
        if (hash >= 0) {
            trimmed = trimmed.substring(0, hash);
        }
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            try {
                String raw = URI.create(trimmed).getRawPath();
                return raw == null || raw.isEmpty() ? "/" : raw;
            } catch (IllegalArgumentException e) {
                return trimmed;
            }
        }
        return trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    }
}
