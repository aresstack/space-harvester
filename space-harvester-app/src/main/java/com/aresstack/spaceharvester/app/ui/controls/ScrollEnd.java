package com.aresstack.spaceharvester.app.ui.controls;

import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.Objects;
import java.util.function.IntSupplier;

/**
 * Endloses Scrollen (aus {@code TermDirectory} herausgezogen): Kommt das Ende einer Rollfläche in Sicht, wird
 * nachgeladen; ohne Zeitgeber, nur beim Scrollen und wenn die Fläche ihre Größe ändert. Passt alles ohne Rollbalken
 * hinein, ist das Ende schon in Sicht.
 */
public final class ScrollEnd {

    private ScrollEnd() {
    }

    /**
     * Ruft {@code atEnd}, sobald der Rest unter dem sichtbaren Ausschnitt kleiner als {@code margin} Pixel ist. Ob es
     * überhaupt etwas nachzuladen gibt, prüft {@code atEnd} selbst.
     */
    public static void watch(JScrollPane scroll, IntSupplier margin, Runnable atEnd) {
        Objects.requireNonNull(margin, "margin");
        Objects.requireNonNull(atEnd, "atEnd");
        Runnable check = () -> {
            if (near(scroll, margin.getAsInt())) {
                atEnd.run();
            }
        };
        scroll.getVerticalScrollBar().addAdjustmentListener(e -> {
            if (!e.getValueIsAdjusting()) {
                check.run();
            }
        });
        scroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                check.run();
            }
        });
    }

    /** Ob das Ende der Rollfläche bis auf {@code margin} Pixel in Sicht ist. */
    public static boolean near(JScrollPane scroll, int margin) {
        JScrollBar bar = scroll.getVerticalScrollBar();
        return bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - margin;
    }
}
