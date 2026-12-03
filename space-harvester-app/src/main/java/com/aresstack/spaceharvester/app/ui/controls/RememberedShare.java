package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.spaceharvester.app.ui.AppState;

import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;

/**
 * The share of a split pane that the user dragged to, remembered in the app's state under {@code key} and restored
 * when the pane is shown again (Proving Ground: code beside the views, Gherkin text above its step; E-Akte: the
 * exports above their documents).
 */
public final class RememberedShare {

    private final JSplitPane split;
    private final String key;
    private final double fallback;
    private boolean restoring;

    /** Remembers every move of the divider that the user makes while the pane is shown. */
    public RememberedShare(JSplitPane split, String key, double fallback) {
        this.split = split;
        this.key = key;
        this.fallback = fallback;
        split.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, event -> remember());
    }

    /** Puts the divider where it was left last (or at the fallback share), after the pane is laid out. */
    public void restore() {
        double share = fallback;
        String remembered = AppState.shared().get(key);
        if (remembered != null) {
            try {
                share = Math.max(0, Math.min(1, Double.parseDouble(remembered)));
            } catch (NumberFormatException odd) {
                // dann der Vorgabewert
            }
        }
        double chosen = share;
        SwingUtilities.invokeLater(() -> {
            restoring = true;
            try {
                split.setDividerLocation(chosen);
            } finally {
                restoring = false;
            }
        });
    }

    private void remember() {
        int size = (split.getOrientation() == JSplitPane.HORIZONTAL_SPLIT ? split.getWidth() : split.getHeight())
                - split.getDividerSize();
        if (restoring || size <= 0 || !split.isShowing()) {
            return;
        }
        AppState.shared().put(key, String.valueOf(Math.max(0, Math.min(1, split.getDividerLocation() / (double) size))));
    }
}
