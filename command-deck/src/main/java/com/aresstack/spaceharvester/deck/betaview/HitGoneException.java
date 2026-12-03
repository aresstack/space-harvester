package com.aresstack.spaceharvester.deck.betaview;

import java.io.IOException;

/** Ein Treffer steht nach erneutem Suchen nicht mehr in der Trefferliste des Servers. */
public final class HitGoneException extends IOException {

    public HitGoneException(String message) {
        super(message);
    }
}
