package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;

import java.awt.Component;
import java.awt.Container;
import java.awt.KeyboardFocusManager;
import java.awt.event.HierarchyEvent;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

/**
 * Welcher Editor im Command Deck gerade zu sehen ist, gleich in welchem Bereich (Dateien, FTP, NDV): Die Analysen der
 * rechten Seitenleiste beziehen sich immer auf ihn (Angelo 28.11.2026: sie blieben am Dokument des Space Harvesters
 * kleben). Sind mehrere zu sehen, gilt der zuletzt bediente. Meldet jeden Wechsel, auch auf „keiner“; nur auf dem EDT.
 * „Zu sehen“ heißt: innerhalb des Command Deck sichtbar (gewählter Reiter, gewählter Bereich). Was das Deck selbst
 * verdeckt, etwa die Chat- oder Analysen-Leiste in „Groß anzeigen“, wechselt den Editor nicht.
 */
@SuppressWarnings("unchecked")
final class ShownEditor {

    private static final String FOCUS_OWNER = "permanentFocusOwner";

    private final JComponent root;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private DocumentEditor focused;
    private DocumentEditor last;

    ShownEditor(JComponent root) {
        this.root = Objects.requireNonNull(root, "root");
        // Die Anmeldungen an DocumentEditor (statisch) und am KeyboardFocusManager (global) halten diesen Wächter nur
        // schwach: Ein Command Deck, das niemand mehr hält, bleibt sonst samt seiner Oberfläche für immer im Speicher
        // (App-Tests liefen so in OutOfMemoryError, je Test ein Deck mehr).
        WeakReference<ShownEditor> self = new WeakReference<>(this);
        KeyboardFocusManager focus = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        Consumer<DocumentEditor>[] created = new Consumer[1];
        PropertyChangeListener[] focusChanged = new PropertyChangeListener[1];
        Runnable release = () -> {
            DocumentEditor.unobserveCreated(created[0]);
            focus.removePropertyChangeListener(FOCUS_OWNER, focusChanged[0]);
        };
        // Ein Editor erscheint oder verschwindet (anderer Reiter, anderer Bereich, andere Perspektive).
        created[0] = editor -> {
            if (self.get() == null) {
                release.run();
                return;
            }
            editor.addHierarchyListener(event -> {
                ShownEditor shown = self.get();
                if (shown != null && (event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                    shown.changed();
                }
            });
        };
        // Mehrere zu sehen: der, in dem zuletzt gearbeitet wurde.
        focusChanged[0] = event -> {
            ShownEditor shown = self.get();
            if (shown == null) {
                release.run();
            } else {
                shown.focusMoved(event);
            }
        };
        DocumentEditor.onCreated(created[0]);
        focus.addPropertyChangeListener(FOCUS_OWNER, focusChanged[0]);
    }

    private void focusMoved(PropertyChangeEvent event) {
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
