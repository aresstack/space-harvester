package com.aresstack.spaceharvester.deck.sqllab;

/** Eine Ausführung wurde verlangt, ohne dass der Nutzer sie ausgelöst hat; sie hat nicht stattgefunden. */
public final class NotUserTriggeredException extends IllegalStateException {

    public NotUserTriggeredException() {
        super("SQL wird nur auf ausdrückliche Aktion des Nutzers ausgeführt (Knopf „Ausführen“)");
    }
}
