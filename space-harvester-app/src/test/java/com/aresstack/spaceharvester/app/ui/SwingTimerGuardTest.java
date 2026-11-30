package com.aresstack.spaceharvester.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.junit.jupiter.api.Test;

/**
 * Angelo 30.11.2026: Im Menü der Chat-Leiste klappte „Exportieren“ nicht mehr auf, die ganze Oberfläche hing. Ein
 * {@code JMenu} öffnet sein Untermenü erst über einen Swing-Zeitgeber; alle Zeitgeber feuern über den einen JDK-Thread
 * „TimerQueue“, und den beendet jeder Fehler außer {@code InterruptedException} und {@code SecurityException} für immer.
 * Der Test lässt den Thread genau so sterben (ein Zeitgeber wirft beim Nachfragen, ob er sich wiederholt) und prüft,
 * dass ohne Neustart nichts mehr feuert und nach dem Neustart des Wächters wieder alles.
 */
class SwingTimerGuardTest {

    private static final int WAIT_SECONDS = 10;
    /** So lange darf ein Zeitgeber ohne lebenden Thread nicht feuern, um den Stillstand zu zeigen. */
    private static final int STILL_MILLIS = 600;

    @Test
    void aDeadTimerThreadStopsEveryTimerUntilTheGuardRestartsIt() throws Exception {
        // Ohne den Wächter, auch wenn ein anderer Test ihn schon eingerichtet hat: hier soll der Stillstand sichtbar sein.
        Thread.UncaughtExceptionHandler installed = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> { });
        try {
            killTimerThread();
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(installed);
        }

        CountDownLatch beforeRestart = new CountDownLatch(1);
        Timer probe = oneShot(beforeRestart);
        assertThat(beforeRestart.await(STILL_MILLIS, TimeUnit.MILLISECONDS))
                .as("ohne Thread feuert kein Zeitgeber mehr (der Befund aus dem Menü)").isFalse();

        assertThat(SwingTimerGuard.restartTimerQueue()).isTrue();
        assertThat(beforeRestart.await(WAIT_SECONDS, TimeUnit.SECONDS))
                .as("der wartende Zeitgeber feuert nach dem Neustart").isTrue();
        CountDownLatch afterRestart = new CountDownLatch(1);
        oneShot(afterRestart);
        assertThat(afterRestart.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("neue Zeitgeber feuern auch").isTrue();
        probe.stop();
    }

    @Test
    void theUncaughtHandlerRestartsTheTimerThreadByItself() throws Exception {
        SwingTimerGuard.install();
        killTimerThread();
        CountDownLatch fired = new CountDownLatch(1);
        oneShot(fired);
        assertThat(fired.await(WAIT_SECONDS, TimeUnit.SECONDS))
                .as("der Wächter startet den Thread beim Sterben neu, ohne dass jemand nachsieht").isTrue();
    }

    /** Lässt den Thread der Swing-Zeitgeber mit einem Fehler sterben und wartet, bis er weg ist. */
    private static void killTimerThread() throws Exception {
        CountDownLatch alive = new CountDownLatch(1);
        oneShot(alive);
        assertThat(alive.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("der Thread läuft vor dem Test").isTrue();
        Thread dying = timerThread();
        assertThat(dying).isNotNull();
        Timer poison = new Timer(1, event -> { }) {
            @Override
            public boolean isRepeats() {
                // TimerQueue fragt das im eigenen Thread, nachdem es das Ereignis abgeschickt hat.
                if (Thread.currentThread().getName().equals(SwingTimerGuard.TIMER_THREAD)) {
                    throw new IllegalStateException("Zeitgeber-Thread stirbt (Test)");
                }
                return super.isRepeats();
            }
        };
        poison.start();
        dying.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
        assertThat(dying.isAlive()).as("der Fehler beendet den Thread").isFalse();
        poison.stop();
        // Ereignisse, die er noch abgeschickt hat, sind verarbeitet; danach zählt nur noch, was neu feuert.
        SwingUtilities.invokeAndWait(() -> { });
    }

    private static Timer oneShot(CountDownLatch fired) {
        Timer timer = new Timer(1, event -> fired.countDown());
        timer.setRepeats(false);
        timer.start();
        return timer;
    }

    private static Thread timerThread() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals(SwingTimerGuard.TIMER_THREAD) && thread.isAlive())
                .findFirst().orElse(null);
    }
}
