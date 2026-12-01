package com.aresstack.enterpriseai.ui.comic.bubble;

import java.awt.Color;
import java.awt.Graphics2D;

/**
 * A symbol drawn before the title of a plain activity card instead of the turning gear, e.g. one tool's own
 * icon. It paints itself centred on the origin into a square of {@code size} pixels in {@code color}; the
 * card moves it (a gentle swing, as if the tool were in use) and repaints only the symbol's rectangle.
 */
public interface ActivitySymbol {

    void paint(Graphics2D graphics, int size, Color color);
}
