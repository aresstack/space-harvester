package com.aresstack.spaceharvester.app.ui.deck;

import java.awt.Component;
import java.awt.Container;
import java.awt.DefaultKeyboardFocusManager;
import java.awt.EventQueue;
import java.awt.KeyboardFocusManager;
import java.awt.Toolkit;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

/**
 * Eingaben für Tests, wie Maus und Tastatur sie liefern: als Ereignis in der Ereigniswarteschlange, nicht als Aufruf.
 * Nur so sieht {@link UserGesture} beim Verarbeiten eine Eingabe; {@code doClick()} ist ein Aufruf und keine.
 */
final class TestInput {

    private static final int INSIDE = 2;

    private TestInput() {
    }

    /** Linker Mausklick auf {@code target}; kehrt zurück, wenn er verarbeitet ist. */
    static void click(Component target) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            if (target.getWidth() == 0 || target.getHeight() == 0) {
                target.setSize(target.getPreferredSize());
            }
        });
        long now = System.currentTimeMillis();
        EventQueue queue = Toolkit.getDefaultToolkit().getSystemEventQueue();
        queue.postEvent(new MouseEvent(target, MouseEvent.MOUSE_PRESSED, now, InputEvent.BUTTON1_DOWN_MASK, INSIDE,
                INSIDE, 1, false, MouseEvent.BUTTON1));
        queue.postEvent(new MouseEvent(target, MouseEvent.MOUSE_RELEASED, now, 0, INSIDE, INSIDE, 1, false,
                MouseEvent.BUTTON1));
        SwingUtilities.invokeAndWait(() -> { });
    }

    /**
     * Tastendruck auf {@code target}, als hätte es den Fokus. Ohne Fenster gibt es keinen Fokus, und die
     * Fokusverwaltung verwürfe den Tastendruck. Für die Dauer des Aufrufs nennt sie deshalb {@code target} als
     * Besitzer des Fokus und stellt ihm den Tastendruck zu; alles davor läuft wie in der App, auch die Stelle, an der
     * die Fokusverwaltung den Tastendruck als gerade verarbeitetes Ereignis einträgt.
     */
    static void press(JComponent target, KeyStroke stroke) throws Exception {
        KeyboardFocusManager before = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        KeyboardFocusManager.setCurrentKeyboardFocusManager(new DefaultKeyboardFocusManager() {
            @Override
            public Component getFocusOwner() {
                return target;
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                redispatchEvent(target, event);
                return true;
            }
        });
        try {
            Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(new KeyEvent(target, KeyEvent.KEY_PRESSED,
                    System.currentTimeMillis(), stroke.getModifiers(), stroke.getKeyCode(), KeyEvent.CHAR_UNDEFINED));
            SwingUtilities.invokeAndWait(() -> { });
        } finally {
            KeyboardFocusManager.setCurrentKeyboardFocusManager(before);
        }
    }

    /** Die erste Komponente dieser Art unter {@code root}, sonst {@code null}. */
    static <T> T find(Container root, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof Container inner) {
                T found = find(inner, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
