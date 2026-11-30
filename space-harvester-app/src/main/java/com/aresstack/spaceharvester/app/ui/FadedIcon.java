package com.aresstack.spaceharvester.app.ui;

import javax.swing.Icon;
import java.awt.AlphaComposite;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;

/** Ein Symbol blass, für einen gesperrten Knopf, dessen Symbol sich nicht selbst ausgraut (etwa die ComposerIcons). */
public record FadedIcon(Icon icon) implements Icon {

    /** Deckkraft des blassen Symbols. */
    private static final float ALPHA = 0.3f;

    @Override
    public void paintIcon(Component c, Graphics graphics, int x, int y) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, ALPHA));
            g.setColor(Comic.INK);
            icon.paintIcon(c, g, x, y);
        } finally {
            g.dispose();
        }
    }

    @Override
    public int getIconWidth() {
        return icon.getIconWidth();
    }

    @Override
    public int getIconHeight() {
        return icon.getIconHeight();
    }
}
