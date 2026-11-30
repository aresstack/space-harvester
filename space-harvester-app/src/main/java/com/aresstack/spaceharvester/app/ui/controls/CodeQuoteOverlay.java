package com.aresstack.spaceharvester.app.ui.controls;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import javax.swing.JComponent;
import javax.swing.JLayeredPane;
import javax.swing.JPasswordField;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;
import javax.swing.event.CaretListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;

/**
 * Der schwebende Knopf „Zitieren“ des Chats auch über markiertem Code (Angelo 30.11.2026): in JEDEM Code-Editor der
 * App (NDV, Dateien, FTP mit JCL, JSON …, also jede {@link org.fife.ui.rtextarea.RTextArea}) und in Flächen, die sich
 * mit {@link #ENABLED} anmelden (etwa die Erklärung neben dem Diagramm samt Code-Boxen). Ein Klick hängt die
 * Markierung über {@link TextContextMenu#quote(Component, String)} als Zitat an den offenen Chat, sendet aber nichts.
 * Einmal für die ganze App eingerichtet ({@link #install()}), wie das Rechtsklick-Menü; ohne sichtbaren Chat erscheint
 * der Knopf nicht. Chat-Antworten und Artefakte haben ihren eigenen Knopf und melden sich nicht an.
 */
public final class CodeQuoteOverlay {

    /**
     * Schlüssel einer Client-Eigenschaft ({@link Boolean#TRUE}) an einem Textfeld oder einem seiner Vorfahren: Auch
     * dort erscheint „Zitieren“ über einer Markierung.
     */
    public static final String ENABLED = "spaceharvester.quoteOverlay";

    private static AWTEventListener installed;
    private static QuoteOverlayButton button;
    private static JTextComponent field;
    private static String text;
    private static final CaretListener SELECTION_GONE = event -> {
        if (event.getDot() == event.getMark()) {
            hide();
        }
    };

    private CodeQuoteOverlay() {
    }

    /** Richtet den Knopf für alle Code-Editoren der App ein; mehrfaches Aufrufen schadet nicht. */
    public static synchronized void install() {
        if (installed != null || java.awt.GraphicsEnvironment.isHeadless()) {
            return;
        }
        installed = CodeQuoteOverlay::dispatched;
        Toolkit.getDefaultToolkit().addAWTEventListener(installed,
                AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_WHEEL_EVENT_MASK | AWTEvent.KEY_EVENT_MASK);
    }

    private static void dispatched(AWTEvent event) {
        if (event instanceof KeyEvent key && key.getID() == KeyEvent.KEY_PRESSED) {
            hide();
        } else if (event instanceof MouseEvent mouse) {
            boolean onButton = button != null && mouse.getSource() instanceof Component source
                    && (source == button || SwingUtilities.isDescendingFrom(source, button));
            switch (mouse.getID()) {
                case MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_WHEEL -> {
                    if (!onButton) {
                        hide();
                    }
                }
                case MouseEvent.MOUSE_RELEASED -> {
                    if (!onButton && SwingUtilities.isLeftMouseButton(mouse)) {
                        released(mouse);
                    }
                }
                default -> {
                }
            }
        }
    }

    /** Linke Maustaste in einem Code-Feld losgelassen: nach dessen eigener Verarbeitung den Knopf zeigen. */
    private static void released(MouseEvent mouse) {
        if (!(mouse.getSource() instanceof Component source)) {
            return;
        }
        Component hit = source instanceof JTextComponent ? source
                : SwingUtilities.getDeepestComponentAt(source, mouse.getX(), mouse.getY());
        if (hit instanceof JTextComponent candidate && offers(candidate)) {
            SwingUtilities.invokeLater(() -> show(candidate));
        }
    }

    /** Ob {@code candidate} den Knopf bekommt: jeder Code-Editor und jedes angemeldete Feld, nie ein Passwortfeld. */
    public static boolean offers(JTextComponent candidate) {
        if (candidate instanceof JPasswordField) {
            return false;
        }
        if (candidate instanceof org.fife.ui.rtextarea.RTextArea) {
            return true;
        }
        for (Component at = candidate; at != null; at = at.getParent()) {
            if (at instanceof JComponent component && Boolean.TRUE.equals(component.getClientProperty(ENABLED))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Zeigt „Zitieren“ mittig über der Markierung in {@code candidate}, sofern es eine gibt und ein Chat sie annimmt;
     * sonst verschwindet der Knopf.
     */
    static void show(JTextComponent candidate) {
        String selected = candidate.getSelectedText();
        JRootPane root = SwingUtilities.getRootPane(candidate);
        if (selected == null || selected.isBlank() || root == null || !candidate.isShowing()
                || !TextContextMenu.canQuote(candidate)) {
            hide();
            return;
        }
        QuoteOverlayButton overlay = button();
        JLayeredPane host = root.getLayeredPane();
        if (overlay.getParent() != host) {
            if (overlay.getParent() != null) {
                overlay.getParent().remove(overlay);
            }
            host.add(overlay, JLayeredPane.POPUP_LAYER);
        }
        watch(candidate);
        text = selected;
        overlay.place(candidate, selectionBounds(candidate), host);
    }

    /** Der Knopf, einmal gebaut. */
    static QuoteOverlayButton button() {
        if (button == null) {
            button = new QuoteOverlayButton();
            button.setName("code.quoteOverlay");
            button.setVisible(false);
            button.addActionListener(event -> accept());
        }
        return button;
    }

    /** Ob der Knopf gerade zu sehen ist. */
    static boolean showing() {
        return button != null && button.isVisible();
    }

    /** „Zitieren“ geklickt: die Markierung wird ein Zitat-Anhang im Chat, die Markierung verschwindet. */
    static void accept() {
        JTextComponent source = field;
        String passage = text;
        hide();
        if (source == null || passage == null) {
            return;
        }
        if (TextContextMenu.quote(source, passage)) {
            int end = source.getSelectionEnd();
            source.select(end, end);
        }
    }

    /** Nimmt den Knopf weg. */
    static void hide() {
        watch(null);
        text = null;
        if (button != null && button.isVisible()) {
            button.setVisible(false);
            if (button.getParent() != null) {
                button.getParent().repaint();
            }
        }
    }

    private static void watch(JTextComponent next) {
        if (field == next) {
            return;
        }
        if (field != null) {
            field.removeCaretListener(SELECTION_GONE);
        }
        field = next;
        if (field != null) {
            field.addCaretListener(SELECTION_GONE);
        }
    }

    /** Die Fläche der Markierung, auf den sichtbaren Teil des Feldes beschränkt (lange Markierungen über den Rand). */
    static Rectangle selectionBounds(JTextComponent component) {
        Rectangle visible = component.getVisibleRect();
        try {
            java.awt.geom.Rectangle2D first = component.modelToView2D(component.getSelectionStart());
            java.awt.geom.Rectangle2D last = component.modelToView2D(component.getSelectionEnd());
            if (first == null || last == null) {
                return visible; // noch nicht ausgelegt
            }
            Rectangle area = first.getBounds().union(last.getBounds()).intersection(visible);
            return area.isEmpty() ? visible : area;
        } catch (BadLocationException outside) {
            return visible;
        }
    }
}
