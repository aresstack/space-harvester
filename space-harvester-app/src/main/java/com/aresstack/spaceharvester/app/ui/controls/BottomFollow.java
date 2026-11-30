package com.aresstack.spaceharvester.app.ui.controls;

import javax.swing.BoundedRangeModel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.event.ChangeListener;
import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.EventQueue;
import java.awt.Rectangle;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;

/**
 * Mitrollen nur, solange der Nutzer ganz unten steht (Angelo 26.11.2026): Wächst der Inhalt (eine Antwort wird
 * geschrieben), rollt die Ansicht mit, wenn sie unten stand. Rollt der Nutzer hoch – Mausrad, Bildlaufleiste oder
 * Tastatur –, hört das Mitrollen auf, damit er in Ruhe weiter oben lesen kann; rollt er wieder ganz nach unten, setzt
 * es wieder ein.
 *
 * <p>Erkannt wird das am Modell der Bildlaufleiste, ohne Abfragen: Sinkt der Wert, ohne dass die Ansicht unten
 * steht, hat der Nutzer hochgerollt. Wächst nur der Inhalt, bleibt der Wert stehen; das ändert nichts. Wird der Inhalt
 * kürzer, setzt das Modell den Wert auf das Ende zurück – die Ansicht steht dann unten und folgt weiter. „Ganz unten“
 * ist das Ende des Modells ({@code value + extent == maximum}); eine Toleranz braucht es nicht, weil Mausrad, Leiste und
 * Tastatur am Ende genau dort anschlagen.</p>
 *
 * <p>Mit {@link #install(JScrollPane)} bewegt außerdem nur noch der Nutzer, das Mitrollen selbst oder ein ausdrücklich
 * gewollter Sprung ({@link #deliberately}) die Ansicht (Angelo 30.11.2026: „bei jeder Tool-Usage scrollt er wieder
 * runter“). Swing rollt sonst bei jeder Textänderung einer Blase zur Schreibmarke: {@code JTextArea.setText} setzt
 * die Marke ans Textende, {@code DefaultCaret} ruft {@code scrollRectToVisible}, und das Sichtfenster des Verlaufs
 * springt zur Werkzeug- oder Gedankenblase ganz unten – egal, wo der Nutzer gerade liest. Solche Aufrufe, die nicht
 * aus einer Eingabe des Nutzers kommen (Maus, Tastatur, Fokuswechsel), nimmt das Sichtfenster nicht mehr an.</p>
 */
public final class BottomFollow {

    /** Wie tief gerade ein gewollter Sprung läuft ({@link #deliberately}); nur im EDT gelesen und geschrieben. */
    private static int deliberate;

    private final JScrollBar bar;
    private final ChangeListener observer = event -> observe();
    private boolean following = true;
    private int lastValue;

    private BottomFollow(JScrollBar bar) {
        this.bar = bar;
        this.lastValue = bar.getValue();
        bar.getModel().addChangeListener(observer);
        bar.addPropertyChangeListener("model", event -> {
            if (event.getOldValue() instanceof BoundedRangeModel old) {
                old.removeChangeListener(observer);
            }
            bar.getModel().addChangeListener(observer);
            lastValue = bar.getValue();
        });
    }

    /** Folgt dem Ende der senkrechten Bildlaufleiste {@code bar}; anfangs steht die Ansicht unten. */
    public static BottomFollow install(JScrollBar bar) {
        return new BottomFollow(bar);
    }

    /**
     * Folgt dem Ende der senkrechten Bildlaufleiste von {@code scroll} und hält das Sichtfenster gegen Rollen, das der
     * Nutzer nicht ausgelöst hat: Schreibmarken und {@code scrollRectToVisible} der Inhalte bewegen es nicht mehr. Die
     * Ansicht nach unten bringt allein {@link #follow()}, solange der Nutzer unten steht.
     */
    public static BottomFollow install(JScrollPane scroll) {
        BottomFollow follow = install(scroll.getVerticalScrollBar());
        JViewport old = scroll.getViewport();
        JViewport guarded = new UserOnlyViewport();
        guarded.setOpaque(old.isOpaque());
        guarded.setBackground(old.getBackground());
        guarded.setScrollMode(old.getScrollMode());
        Component view = old.getView();
        scroll.setViewport(guarded);
        guarded.setView(view);
        return follow;
    }

    /**
     * Führt {@code jump} als gewollten Sprung aus: Rollaufrufe darin bewegen auch ein gehaltenes Sichtfenster (die
     * Vorlesemarke folgt dem gesprochenen Text, die Suche springt zum Treffer). Im EDT aufzurufen.
     */
    public static void deliberately(Runnable jump) {
        deliberate++;
        try {
            jump.run();
        } finally {
            deliberate--;
        }
    }

    /** Ob die Ansicht beim nächsten Wachsen mitrollt. */
    public boolean following() {
        return following;
    }

    /** Rollt ans Ende, wenn die Ansicht unten stand; hat der Nutzer hochgerollt, bleibt sie, wo sie ist. */
    public void follow() {
        SwingUtilities.invokeLater(() -> {
            if (following) {
                toEnd();
            }
        });
    }

    /**
     * Rollt ans Ende und folgt wieder, auch wenn der Nutzer hochgerollt hatte: für eigene Schritte des Nutzers, die er
     * unten sehen will (eine gesendete Frage, ein neu geöffneter Chat).
     */
    public void jump() {
        following = true;
        SwingUtilities.invokeLater(() -> {
            following = true;
            toEnd();
        });
    }

    private void toEnd() {
        bar.setValue(bar.getMaximum());
    }

    private void observe() {
        BoundedRangeModel model = bar.getModel();
        int value = model.getValue();
        if (atEnd(model)) {
            following = true;
        } else if (value < lastValue) {
            following = false;
        }
        lastValue = value;
    }

    static boolean atEnd(BoundedRangeModel model) {
        return model.getValue() + model.getExtent() >= model.getMaximum();
    }

    /** Ob das gerade verarbeitete Ereignis vom Nutzer kommt oder ein gewollter Sprung läuft. */
    static boolean userScroll() {
        AWTEvent event = EventQueue.getCurrentEvent();
        return deliberate > 0 || event instanceof InputEvent || event instanceof FocusEvent;
    }

    /**
     * Sichtfenster, das nur rollt, wenn der Nutzer es will. Programmatisches Rollen über {@code setViewPosition} (die
     * Bildlaufleiste, {@link #follow()}, das Klemmen beim Kürzerwerden) bleibt unberührt; abgewiesen wird nur
     * {@code scrollRectToVisible} aus den Inhalten, wenn es nicht aus einer Eingabe des Nutzers stammt.
     *
     * <p>{@code DefaultCaret} rollt zur Schreibmarke erst im nächsten Durchlauf des EDT ({@code invokeLater}); dann
     * wird kein Eingabeereignis mehr verarbeitet. Deshalb merkt sich das Sichtfenster, wenn eine Schreibmarke im
     * Verlauf durch den Nutzer wandert (Tasten wie Strg+Ende, Markieren mit Umschalt oder gedrückter Maus), und lässt
     * das darauf folgende Rollen zu. Die Merkmarke fällt gleich nach diesem Rollen weg.</p>
     */
    private static final class UserOnlyViewport extends JViewport {

        private boolean userCaret;
        private boolean pressed;
        private final javax.swing.event.CaretListener carets = event -> {
            if (pressed || userScroll()) {
                userCaret = true;
                // DefaultCaret meldet die Bewegung, bevor es sein Rollen einreiht (changeCaretPosition); der zweite
                // Durchlauf steht also sicher hinter diesem Rollen, danach gilt die Marke nicht mehr.
                SwingUtilities.invokeLater(() -> SwingUtilities.invokeLater(() -> userCaret = false));
            }
        };
        private final java.awt.event.MouseListener mouse = new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent event) {
                pressed = true;
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent event) {
                pressed = false;
            }
        };
        private final java.awt.event.ContainerListener tree = new java.awt.event.ContainerListener() {
            @Override
            public void componentAdded(java.awt.event.ContainerEvent event) {
                watch(event.getChild());
            }

            @Override
            public void componentRemoved(java.awt.event.ContainerEvent event) {
                unwatch(event.getChild());
            }
        };

        @Override
        public void setView(Component view) {
            Component old = getView();
            if (old != null) {
                unwatch(old);
            }
            super.setView(view);
            if (view != null) {
                watch(view);
            }
        }

        @Override
        public void scrollRectToVisible(Rectangle contentRect) {
            if (userCaret || userScroll()) {
                super.scrollRectToVisible(contentRect);
            }
        }

        private void watch(Component component) {
            unwatch(component);
            if (component instanceof javax.swing.text.JTextComponent text) {
                text.addCaretListener(carets);
                text.addMouseListener(mouse);
            }
            if (component instanceof java.awt.Container container) {
                container.addContainerListener(tree);
                for (Component child : container.getComponents()) {
                    watch(child);
                }
            }
        }

        private void unwatch(Component component) {
            if (component instanceof javax.swing.text.JTextComponent text) {
                text.removeCaretListener(carets);
                text.removeMouseListener(mouse);
            }
            if (component instanceof java.awt.Container container) {
                container.removeContainerListener(tree);
                for (Component child : container.getComponents()) {
                    unwatch(child);
                }
            }
        }
    }
}
