package com.aresstack.spaceharvester.app.ui;

import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Zuhörer an langlebigen, gemeinsamen Listen (statisch oder app-weit), die ihren Empfänger nicht festhalten: Ein
 * Fenster, das nicht mehr gebraucht wird, darf nicht über eine solche Liste im Speicher bleiben. Ist der Empfänger
 * weg, trägt sich der Zuhörer beim nächsten Melden selbst aus.
 */
public final class WeakListeners {

    private WeakListeners() {
    }

    /**
     * @param target     der Empfänger, nur schwach gehalten
     * @param action     was beim Melden mit dem Empfänger geschieht; darf ihn selbst nicht einfangen
     * @param unregister trägt den Zuhörer aus der Liste aus
     * @return der Zuhörer zum Eintragen
     */
    public static <T> Runnable of(T target, Consumer<? super T> action, Consumer<Runnable> unregister) {
        WeakReference<T> reference = new WeakReference<>(Objects.requireNonNull(target, "target"));
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(unregister, "unregister");
        Runnable[] self = new Runnable[1];
        self[0] = () -> {
            T alive = reference.get();
            if (alive == null) {
                unregister.accept(self[0]);
            } else {
                action.accept(alive);
            }
        };
        return self[0];
    }

    /** Wie {@link #of(Object, Consumer, Consumer)} für Zuhörer, die einen Wert gemeldet bekommen. */
    public static <T, V> Consumer<V> consumer(T target, java.util.function.BiConsumer<? super T, ? super V> action,
            Consumer<Consumer<V>> unregister) {
        WeakReference<T> reference = new WeakReference<>(Objects.requireNonNull(target, "target"));
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(unregister, "unregister");
        @SuppressWarnings("unchecked")
        Consumer<V>[] self = new Consumer[1];
        self[0] = value -> {
            T alive = reference.get();
            if (alive == null) {
                unregister.accept(self[0]);
            } else {
                action.accept(alive, value);
            }
        };
        return self[0];
    }
}
