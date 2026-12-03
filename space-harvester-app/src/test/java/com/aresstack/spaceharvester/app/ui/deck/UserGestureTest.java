package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/**
 * {@link UserGesture} sagt nur dann „der Nutzer handelt“, wenn gerade eine Maus- oder Tastatureingabe verarbeitet
 * wird. Alles, was ein Programm auslösen kann (anderer Thread, eingereihter Aufruf, {@code doClick()}), ist keine.
 */
class UserGestureTest {

    private final UserGesture gesture = new UserGesture();

    @Test
    void aBackgroundThreadIsNeverTheUser() {
        assertThat(gesture.userIsActing()).isFalse();
    }

    @Test
    void aCallQueuedOnTheEventThreadIsNotAnInput() throws Exception {
        AtomicReference<Boolean> direct = new AtomicReference<>();
        AtomicReference<Boolean> later = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            direct.set(gesture.userIsActing());
            SwingUtilities.invokeLater(() -> later.set(gesture.userIsActing()));
        });
        SwingUtilities.invokeAndWait(() -> { });

        assertThat(direct.get()).isFalse();
        assertThat(later.get()).isFalse();
    }

    @Test
    void aProgrammaticClickIsNotAnInput() throws Exception {
        AtomicReference<Boolean> seen = new AtomicReference<>();
        JButton button = new JButton("Ausführen");
        button.addActionListener(e -> seen.set(gesture.userIsActing()));

        SwingUtilities.invokeAndWait(button::doClick);

        assertThat(seen.get()).isFalse();
    }

    @Test
    void aMouseClickIsAnInput() throws Exception {
        AtomicReference<Boolean> seen = new AtomicReference<>();
        JButton button = new JButton("Ausführen");
        button.addActionListener(e -> seen.set(gesture.userIsActing()));

        TestInput.click(button);

        assertThat(seen.get()).isTrue();
    }

    @Test
    void aKeyStrokeIsAnInputButWorkItQueuesIsNot() throws Exception {
        AtomicReference<Boolean> seen = new AtomicReference<>();
        AtomicReference<Boolean> queued = new AtomicReference<>();
        KeyStroke stroke = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK);
        JPanel panel = new JPanel();
        panel.getInputMap(JComponent.WHEN_FOCUSED).put(stroke, "run");
        panel.getActionMap().put("run", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                seen.set(gesture.userIsActing());
                // Was die Eingabe für später einreiht, läuft nicht mehr in ihr.
                SwingUtilities.invokeLater(() -> queued.set(gesture.userIsActing()));
            }
        });

        TestInput.press(panel, stroke);
        SwingUtilities.invokeAndWait(() -> { });

        assertThat(seen.get()).isTrue();
        assertThat(queued.get()).isFalse();
    }
}
