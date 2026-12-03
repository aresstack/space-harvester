package com.aresstack.spaceharvester.application.deadlines;

import java.util.Optional;

/**
 * Ablage der bestätigten Steckbriefe (ADR 0035, Paket 4b2), je Seite einer Rechtsquelle. Im Core-Speicher, nie in der
 * Konfiguration; dauerhaft mit Paket 4c. Thread-sicher.
 */
public interface LegalSourceProfiles {

    /** Der Steckbrief der Seite, sonst leer. */
    Optional<LegalSourceProfile> profile(String sourceId, String pageId);

    /** Legt den Steckbrief ab; ein früherer derselben Seite wird ersetzt. */
    void save(LegalSourceProfile profile);
}
