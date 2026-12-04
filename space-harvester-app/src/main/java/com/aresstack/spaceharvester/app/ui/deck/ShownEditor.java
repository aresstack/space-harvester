package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;

import java.awt.Component;
import java.awt.Container;
import java.awt.KeyboardFocusManager;
import java.awt.event.HierarchyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

/**
 * Welcher Editor im Command Deck gerade zu sehen ist, gleich in welchem Bereich (Dateien, FTP, NDV): Die Analysen der
 * rechten Seitenleiste beziehen sich immer auf ihn (Angelo 28.11.2026: sie blieben am Dokument des Space Harvesters
 * kleben). Sind mehrere zu sehen, gilt der zuletzt bediente. Meldet jeden Wechsel, auch auf „keiner“; nur auf dem EDT.
 * „Zu sehen“ heißt: innerhalb des Command Deck sichtbar (gewählter Reiter, gewählter Bereich). Was das Deck selbst
 * verdeckt, etwa die Chat- oder Analysen-Leiste in „Groß anzeigen“, wechselt den Editor nicht.
 */
final class ShownEditor {

    private final JComponent root;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private DocumentEditor focused;
    private DocumentEditor last;

    ShownEditor(JComponent root) {
        this.root = Objects.requireNonNull(root, "root");
        // Ein Editor erscheint oder verschwindet (anderer Reiter, anderer Bereich, andere Perspektive). Beide Listen sind
        // app-weit; schwach gehalten, damit sie kein geschlossenes Fenster festhalten.
        DocumentEditor.onCreated(com.aresstack.spaceharvester.app.ui.WeakListeners.consumer(this,
                (shown, editor) -> editor.addHierarchyListener(event -> {
                    if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                        shown.changed();
                    }
                }), DocumentEditor::forgetCreated));
        // Mehrere zu sehen: der, in dem zuletzt gearbeitet wurde.
        KeyboardFocusManager focus = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        Consumer<java.beans.PropertyChangeEvent>[] listener = new Consumer[1];
        java.beans.PropertyChangeListener[] registered = new java.beans.PropertyChangeListener[1];
        listener[0] = com.aresstack.spaceharvester.app.ui.WeakListeners.consumer(this, ShownEditor::focusMoved,
                gone -> focus.removePropertyChangeListener(PERMANENT_FOCUS, registered[0]));
        registered[0] = listener[0]::accept;
        focus.addPropertyChangeListener(PERMANENT_FOCUS, registered[0]);
    }

    private static final String PERMANENT_FOCUS = "permanentFocusOwner";

    private void focusMoved(java.beans.PropertyChangeEvent event) {
        if (event.getNewValue() instanceof Component component) {
            Object editor = SwingUtilities.getAncestorOfClass(DocumentEditor.class, component);
            if (editor instanceof DocumentEditor chosen && chosen != focused
                    && SwingUtilities.isDescendingFrom(chosen, root)) {
                focused = chosen;
                changed();
            }
        }
    }

    /** Der Editor, der gerade zu sehen ist. */
    Optional<DocumentEditor> current() {
        List<DocumentEditor> showing = new ArrayList<>();
        collect(root, showing);
        if (focused != null && showing.contains(focused)) {
            return Optional.of(focused);
        }
        return showing.stream().findFirst();
    }

    void onChange(Runnable observer) {
        observers.add(Objects.requireNonNull(observer, "observer"));
    }

    private void changed() {
        DocumentEditor now = current().orElse(null);
        if (now != last) {
            last = now;
            observers.forEach(Runnable::run);
        }
    }

    private static void collect(Container container, List<DocumentEditor> found) {
        for (Component child : container.getComponents()) {
            if (!child.isVisible()) {
                continue;
            }
            if (child instanceof DocumentEditor editor) {
                found.add(editor);
            } else if (child instanceof Container nested) {
                collect(nested, found);
            }
        }
    }
}
