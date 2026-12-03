package com.aresstack.spaceharvester.app.ui;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hält die Swing-Zeitgeber am Leben und schreibt jede ungefangene Ausnahme eines Threads in die Protokolldatei.
 *
 * <p>Alle {@link javax.swing.Timer} der App laufen über einen einzigen JDK-Thread „TimerQueue“. Dessen Schleife fängt
 * nur {@code InterruptedException} und {@code SecurityException}; jeder andere Fehler in diesem Thread (etwa ein
 * {@link OutOfMemoryError}, den ein anderer Teil der App ausgelöst hat und der zufällig diesen Thread beim Anlegen
 * eines Ereignisses trifft) beendet ihn, und das JDK startet ihn nie wieder. Danach feuert bis zum Neustart kein
 * Swing-Zeitgeber mehr, der Event-Thread läuft aber weiter: Untermenüs öffnen nicht mehr (ein {@code JMenu} öffnet
 * erst nach seiner Verzögerung, über einen Zeitgeber), Filter warten auf ihre Entprellung, Animationen und
 * gedrosseltes Neuzeichnen stehen. Genau das sah Angelo am 30.11.2026 im Menü der Chat-Leiste („Exportieren“ klappt
 * nicht auf) und schon vorher im Chat (#1878: „Timer standen, EDT lief“, nach Neustart weg).</p>
 *
 * <p>Stirbt der Thread, startet der Wächter ihn sofort in derselben Warteschlange neu (Ereignis, kein Abfragen): Die
 * wartenden Zeitgeber laufen weiter. Den Fehler, der ihn beendet hat, schreibt er wie jede andere ungefangene
 * Ausnahme mit Thread-Namen und Stapel in die Protokolldatei, damit die eigentliche Ursache sichtbar wird.</p>
 *
 * <p>Der Neustart braucht {@code --add-opens java.desktop/javax.swing=ALL-UNNAMED} (Manifest des App-JAR, Launcher,
 * Tests); fehlt die Öffnung, bleibt es beim Eintrag in der Protokolldatei.</p>
 */
public final class SwingTimerGuard {

    private static final Logger LOG = LoggerFactory.getLogger(SwingTimerGuard.class);
    /** Name des JDK-Threads, über den alle {@code javax.swing.Timer} feuern. */
    static final String TIMER_THREAD = "TimerQueue";
    private static final String TIMER_QUEUE_CLASS = "javax.swing.TimerQueue";

    private static final AtomicBoolean INSTALLED = new AtomicBoolean();

    private SwingTimerGuard() {
    }

    /** Richtet den Wächter einmal ein; ein schon gesetzter Standard-Handler wird danach weiter aufgerufen. */
    public static void install() {
        if (!INSTALLED.compareAndSet(false, true)) {
            return;
        }
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            handle(thread, error);
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }

    /** Protokolliert {@code error} und startet den Zeitgeber-Thread neu, wenn er es war, der gestorben ist. */
    static void handle(Thread thread, Throwable error) {
        try {
            LOG.error("Ungefangene Ausnahme im Thread „{}“", thread.getName(), error);
            if (TIMER_THREAD.equals(thread.getName())) {
                restartTimerQueue();
            }
        } catch (Throwable alsoFailed) {
            // Der Handler selbst darf nie werfen; sonst ginge auch die Meldung verloren.
            System.err.println("SwingTimerGuard: " + alsoFailed);
        }
    }

    /**
     * Startet den Thread der Swing-Zeitgeber in derselben Warteschlange neu. Das JDK tut das nur beim ersten Anlegen
     * der Warteschlange ({@code TimerQueue#startIfNeeded}); der Aufruf ist wirkungslos, solange der Thread läuft.
     *
     * @return ob der Neustart gelang
     */
    static boolean restartTimerQueue() {
        try {
            Class<?> type = Class.forName(TIMER_QUEUE_CLASS);
            Method shared = type.getDeclaredMethod("sharedInstance");
            shared.setAccessible(true);
            Object queue = shared.invoke(null);
            Method start = type.getDeclaredMethod("startIfNeeded");
            start.setAccessible(true);
            start.invoke(queue);
            LOG.warn("Swing-Zeitgeber neu gestartet; der Thread „{}“ war gestorben", TIMER_THREAD);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.error("Swing-Zeitgeber ließen sich nicht neu starten (--add-opens java.desktop/javax.swing fehlt?); "
                    + "bis zum Neustart der App feuert kein Swing-Zeitgeber mehr", e);
            return false;
        }
    }
}
