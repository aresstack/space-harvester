package com.aresstack.spaceharvester.app.ui.theme;

import com.aresstack.enterpriseai.ui.comic.theme.AskAiTheme;
import com.aresstack.enterpriseai.ui.comic.theme.ComicTheme;
import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Comic;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JPopupMenu;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;

/**
 * Das eine Tor zum Wechseln des Farbschemas zur Laufzeit (Muster aus askai, {@code ThemeSwitcher}): Theme setzen,
 * die Menüvorgaben neu eintragen, jedes offene Fenster auffrischen, danach die Zuhörer benachrichtigen. Lebende
 * Farben ({@code ThemeColor}) folgen beim nächsten Zeichnen. Die Wahl liegt in den Benutzer-Einstellungen
 * ({@link #KEY}, Application State) und gilt beim nächsten Start wieder. Aufruf im Event-Thread.
 */
public final class ThemeSwitcher {

    /** Schlüssel der Wahl im Application State (wie {@code ui.theme} in askai). */
    public static final String KEY = "ui.theme";

    /** Bezeichnung des Vorgabe-Themes in der Auswahl. */
    static final String DEFAULT_LABEL = "Standard";

    static {
        AppThemes.register();
    }

    private ThemeSwitcher() {
    }

    /** Das gemerkte Theme; ohne gültige Wahl das Vorgabe-Theme. Setzt es nur aktiv, ohne Fenster zu berühren. */
    public static AskAiTheme activateStored() {
        AskAiTheme theme = AskAiTheme.resolve(AppState.shared().get(KEY));
        AskAiTheme.setActive(theme);
        return theme;
    }

    /** Setzt das Theme für die ganze App und merkt die Wahl. */
    public static void apply(AskAiTheme theme) {
        if (theme == null) {
            throw new IllegalArgumentException("theme must not be null");
        }
        AppState.shared().put(KEY, theme.name());
        AskAiTheme.setActive(theme);
        ComicTheme.installMenuDefaults(Comic.PALETTE);
        for (Window window : Window.getWindows()) {
            refresh(window);
        }
        AskAiTheme.fireChanged();
    }

    private static void refresh(Window window) {
        refreshTree(window);
        if (window instanceof JFrame) {
            JMenuBar menuBar = ((JFrame) window).getJMenuBar();
            if (menuBar != null) {
                refreshTree(menuBar);
            }
        }
        window.invalidate();
        window.validate();
        window.repaint();
    }

    /**
     * Frischt die Darstellung von {@code root} und allem darin auf wie {@link SwingUtilities#updateComponentTreeUI},
     * lässt aber die Comic-Teilungen ({@link #keepsOwnUi}) mit ihrer Darstellung stehen: {@code updateUI} setzte dort
     * den Standard-Teiler des Look-and-feel ein, und mit dem Comic-Trenner gingen Linie, Griff, Lücken für die
     * Knopfleisten und die Sperre des zugeklappten Chats verloren. Ihre Farben sind lebend und folgen dem neuen
     * Theme beim nächsten Zeichnen; ihr Inhalt wird wie überall aufgefrischt.
     */
    static void refreshTree(Component root) {
        refreshComponent(root);
        root.invalidate();
        root.validate();
        root.repaint();
    }

    private static void refreshComponent(Component component) {
        if (component instanceof JComponent jc) {
            if (!keepsOwnUi(jc)) {
                jc.updateUI();
            }
            JPopupMenu popup = jc.getComponentPopupMenu();
            if (popup != null) {
                refreshComponent(popup);
            }
        }
        Component[] children = component instanceof JMenu menu ? menu.getMenuComponents()
                : component instanceof Container container ? container.getComponents() : null;
        if (children != null) {
            for (Component child : children) {
                refreshComponent(child);
            }
        }
    }

    /** Ob die Teilung den Comic-Trenner trägt, den {@code updateUI} durch den des Look-and-feel ersetzen würde. */
    static boolean keepsOwnUi(JComponent component) {
        return component instanceof com.aresstack.enterpriseai.ui.comic.control.ComicSplitPane
                || component instanceof JSplitPane pane
                && pane.getUI() instanceof javax.swing.plaf.basic.BasicSplitPaneUI basic
                && basic.getDivider() instanceof com.aresstack.spaceharvester.app.ui.controls.ComicDivider;
    }

    /** Die Namen der wählbaren Themes: Vorgabe zuerst, die übrigen nach ihrer Bezeichnung. */
    public static List<String> names() {
        List<String> names = new ArrayList<String>(AskAiTheme.themeNames());
        List<String> others = new ArrayList<String>(names.subList(1, names.size()));
        others.sort(java.util.Comparator.comparing(ThemeSwitcher::label));
        names.subList(1, names.size()).clear();
        names.addAll(others);
        return names;
    }

    /** Die Bezeichnung eines Themes in der Auswahl. */
    public static String label(String name) {
        if (AskAiTheme.CLASSIC.equals(name)) {
            return DEFAULT_LABEL;
        }
        String known = AppThemes.label(name);
        if (known != null) {
            return known;
        }
        return name.isEmpty() ? name : name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
