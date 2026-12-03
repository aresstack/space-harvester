package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.deck.sqllab.UserActionCheck;
import java.awt.EventQueue;
import java.awt.event.InputEvent;

/**
 * Die Prüfung „löst der Nutzer das gerade aus?“ für Swing: Der aufrufende Thread ist der EDT, und er verarbeitet in
 * diesem Augenblick eine Eingabe (Mausklick, Tastendruck). Ein Werkzeug des KI-Assistenten läuft nie auf dem EDT; was
 * es dorthin stellt ({@code invokeLater}, {@code invokeAndWait}), ist ein Aufruf und keine Eingabe. Auch ein Zeitgeber,
 * ein Beobachter des Editors oder ein nachträglich eingereihter Aufruf ist keine Eingabe.
 *
 * <p>Hilfstechnik, die einen Knopf über die Zugänglichkeits-Schnittstelle „drückt“, kommt ebenfalls als Aufruf an und
 * wird abgewiesen; Tastatur (Strg+Eingabe, Leertaste auf dem Knopf) und Maus gelten (ADR 0051).
 */
public final class UserGesture implements UserActionCheck {

    @Override
    public boolean userIsActing() {
        return EventQueue.isDispatchThread() && EventQueue.getCurrentEvent() instanceof InputEvent;
    }
}
