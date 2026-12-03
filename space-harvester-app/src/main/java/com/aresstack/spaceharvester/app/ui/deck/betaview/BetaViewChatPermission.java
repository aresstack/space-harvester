package com.aresstack.spaceharvester.app.ui.deck.betaview;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.deck.betaview.BetaViewProfile;
import java.util.Locale;

/**
 * Ob der Chat in BetaView suchen und Listen lesen darf (ADR 0054, Entscheidung 5): je Verbindung (Adresse und
 * Benutzer), Standard aus, bei den BetaView-Einstellungen im App-Zustand. Die Werkzeuge lesen es bei jedem Aufruf neu.
 */
public final class BetaViewChatPermission {

    /** Beschriftung des Häkchens im BetaView-Bereich. */
    public static final String LABEL = "Der Chat darf in BetaView suchen und Listen lesen";

    static final String KEY = "deck.betaview.chat-allowed.";

    private BetaViewChatPermission() {
    }

    /** Ob das Häkchen für diese Verbindung gesetzt ist; ohne Eintrag nein. */
    public static boolean allowed(BetaViewProfile profile) {
        return profile != null && AppState.shared().getBoolean(key(profile), false);
    }

    /** Setzt das Häkchen dieser Verbindung; aus heißt: Eintrag weg, wie vorher. */
    static void allow(BetaViewProfile profile, boolean allowed) {
        AppState.shared().put(key(profile), allowed ? "true" : null);
    }

    static String key(BetaViewProfile profile) {
        return KEY + profile.address().toString().toLowerCase(Locale.ROOT) + "|" + profile.user();
    }
}
