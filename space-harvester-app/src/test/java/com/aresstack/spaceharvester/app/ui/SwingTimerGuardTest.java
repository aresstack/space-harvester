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
    private static final int MENU_WIDTH = 120;
    private static final int MENU_HEIGHT = 20;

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

    /**
     * Angelo 30.11.2026, genau beobachtet: Drüberfahren öffnet „Exportieren“ nie, egal wie lange, ein Klick auch nicht;
     * nur mit gedrückter Taste und Bewegung (gleich welche Richtung) erscheint das Untermenü. Das ist Swings eigener
     * Code ({@code BasicMenuUI}): Drüberfahren und Klick öffnen ein Untermenü erst über einen Zeitgeber (200 ms),
     * nur ein Ziehen ({@code MOUSE_DRAGGED}) öffnet es sofort, ohne Zeitgeber. Feuern die Zeitgeber nicht, sieht man
     * also genau Angelos Bild; mit dem Wächter öffnet Drüberfahren wieder.
     */
    @Test
    void withoutTimersOnlyDraggingOpensTheSubmenuAndTheGuardBringsHoverBack() throws Exception {
        javax.swing.JPopupMenu[] root = new javax.swing.JPopupMenu[1];
        javax.swing.JMenu[] export = new javax.swing.JMenu[1];
        SwingUtilities.invokeAndWait(() -> {
            root[0] = new javax.swing.JPopupMenu();
            export[0] = new javax.swing.JMenu("Exportieren");
            export[0].add(new javax.swing.JMenuItem("Als Markdown"));
            root[0].add(export[0]);
            // Swing prüft beim Ziehen, ob die Maus auf der Zeile steht; dafür braucht die Zeile eine Größe.
            export[0].setSize(MENU_WIDTH, MENU_HEIGHT);
        });
        Thread.UncaughtExceptionHandler installed = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> { });
        try {
            killTimerThread();
            hover(root[0], export[0]);
            Thread.sleep(STILL_MILLIS);
            assertThat(submenuOpen(export[0])).as("Drüberfahren ohne Zeitgeber: nichts").isFalse();
            click(root[0], export[0]);
            Thread.sleep(STILL_MILLIS);
            assertThat(submenuOpen(export[0])).as("Klick ohne Zeitgeber: nichts").isFalse();
            SwingUtilities.invokeAndWait(() -> export[0].processMenuDragMouseEvent(new javax.swing.event.MenuDragMouseEvent(
                    export[0], java.awt.event.MouseEvent.MOUSE_DRAGGED, System.currentTimeMillis(),
                    java.awt.event.InputEvent.BUTTON1_DOWN_MASK, 5, 5, 0, false,
                    new javax.swing.MenuElement[] {root[0], export[0]},
                    javax.swing.MenuSelectionManager.defaultManager())));
            assertThat(submenuOpen(export[0])).as("Ziehen öffnet sofort, ohne Zeitgeber").isTrue();
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(installed);
            SwingUtilities.invokeAndWait(() -> javax.swing.MenuSelectionManager.defaultManager().clearSelectedPath());
            // Auch wenn eine Prüfung oben scheitert: die übrigen Tests brauchen laufende Zeitgeber.
            assertThat(SwingTimerGuard.restartTimerQueue()).isTrue();
        }

        hover(root[0], export[0]);
        long until = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(WAIT_SECONDS);
        while (!submenuOpen(export[0]) && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
        assertThat(submenuOpen(export[0])).as("mit laufenden Zeitgebern öffnet Drüberfahren wieder").isTrue();
        SwingUtilities.invokeAndWait(() -> javax.swing.MenuSelectionManager.defaultManager().clearSelectedPath());
    }

    private static void hover(javax.swing.JPopupMenu root, javax.swing.JMenu menu) throws Exception {
        mouse(root, menu, java.awt.event.MouseEvent.MOUSE_ENTERED, 0);
    }

    private static void click(javax.swing.JPopupMenu root, javax.swing.JMenu menu) throws Exception {
        mouse(root, menu, java.awt.event.MouseEvent.MOUSE_PRESSED, java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
    }

    private static void mouse(javax.swing.JPopupMenu root, javax.swing.JMenu menu, int id, int modifiers)
            throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Das Hauptmenü ist offen, „Exportieren“ ist die Zeile unter der Maus.
            javax.swing.MenuSelectionManager.defaultManager().setSelectedPath(new javax.swing.MenuElement[] {root});
            menu.dispatchEvent(new java.awt.event.MouseEvent(menu, id, System.currentTimeMillis(), modifiers, 5, 5, 1,
                    false, java.awt.event.MouseEvent.BUTTON1));
        });
    }

    private static boolean submenuOpen(javax.swing.JMenu menu) throws Exception {
        boolean[] open = new boolean[1];
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.MenuElement[] path = javax.swing.MenuSelectionManager.defaultManager().getSelectedPath();
            open[0] = path.length > 0 && path[path.length - 1] == menu.getPopupMenu();
        });
        return open[0];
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
