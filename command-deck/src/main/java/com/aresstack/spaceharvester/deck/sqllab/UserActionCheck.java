package com.aresstack.spaceharvester.deck.sqllab;

/**
 * Prüft, ob gerade eine ausdrückliche Nutzeraktion verarbeitet wird (Klick, Tastendruck). Die Oberfläche liefert die
 * Prüfung; {@link SqlLabSession#run} führt ohne sie nichts aus. So kann weder ein Werkzeug des KI-Assistenten noch
 * eine Änderung am Editor eine Ausführung auslösen, auch nicht über einen Umweg.
 */
@FunctionalInterface
public interface UserActionCheck {

    /** Ob der aufrufende Thread in diesem Augenblick eine Eingabe des Nutzers verarbeitet. */
    boolean userIsActing();
}
