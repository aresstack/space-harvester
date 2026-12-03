package com.aresstack.enterpriseai.ui.comic.control;

import com.aresstack.enterpriseai.ui.comic.theme.ThemeColor;
import com.aresstack.enterpriseai.ui.comic.theme.ComicPalette;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.util.function.IntSupplier;

/**
 * The main window's ✕: at rest the comic ✕, on hover it turns into a minimize chip (blue, white bar) with the
 * tooltip "Gedrückt halten zum Schließen". Releasing before the hold time (a setting of the host, read on every
 * press) minimizes; holding the button turns the chip red, fills a ring around it and, once the ring is full,
 * requests closing. Leaving the chip cancels.
 *
 * <p>The hold only tells minimizing from closing apart; guarding against accidental closing is the host's
 * confirmation. The close request therefore runs after the current event, with the button already released
 * internally: the mouse button is usually still down, and the confirmation must not be answered by that same
 * release (a release without a press on its own button never fires it).</p>
 */
public class ComicWindowHoldCloseButton extends ComicWindowCloseButton {

    /** Hold time of {@link #ComicWindowHoldCloseButton(ComicPalette, Runnable, Runnable, int)}, for hosts without a setting. */
    public static final int DEFAULT_HOLD_MILLIS = 800;
    static final String HOLD_TOOLTIP = "Gedrückt halten zum Schließen";
    private static final int TICK_MILLIS = 16;
    private static final Runnable NOTHING = new Runnable() {
        @Override
        public void run() {
        }
    };

    private final Runnable minimizeAction;
    private final Runnable closeAction;
    private final IntSupplier holdMillis;
    private final Timer holdTimer;
    private int holdTarget;
    private long pressedAt;
    /** When the press happened according to the mouse event (not when the event was processed); 0 = unknown. */
    private long pressedWhen;
    private float progress;
    private boolean closedByHold;

    /** With the fixed {@link #DEFAULT_HOLD_MILLIS}. */
    public ComicWindowHoldCloseButton(ComicPalette palette, Runnable minimizeAction, Runnable closeAction, int size) {
        this(palette, minimizeAction, closeAction, size, new IntSupplier() {
            @Override
            public int getAsInt() {
                return DEFAULT_HOLD_MILLIS;
            }
        });
    }

    /**
     * @param holdMillis how long to hold until closing is requested, read on every press (at least 1 ms)
     */
    public ComicWindowHoldCloseButton(ComicPalette palette, Runnable minimizeAction, Runnable closeAction,
                                      int size, IntSupplier holdMillis) {
        super(palette, NOTHING, HOLD_TOOLTIP, size);
        if (minimizeAction == null || closeAction == null || holdMillis == null) {
            throw new IllegalArgumentException("minimizeAction, closeAction and holdMillis must not be null");
        }
        this.minimizeAction = minimizeAction;
        this.closeAction = closeAction;
        this.holdMillis = holdMillis;
        getAccessibleContext().setAccessibleName("Minimieren – " + HOLD_TOOLTIP);
        holdTimer = new Timer(TICK_MILLIS, new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                tick();
            }
        });
        holdTimer.setRepeats(true);
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && isEnabled()) {
                    startHold(e.getWhen());
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                resetHold();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    resetHold();
                }
            }
        });
        // fires on a release inside the button (BasicButtonListener runs before the listener above) and on doClick
        addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                onClick();
            }
        });
    }

    /** 0 … 1 while held, 0 otherwise. */
    public float holdProgress() {
        return progress;
    }

    /** Whether the chip currently shows the minimize glyph (hovered, not pressed). */
    public boolean showsMinimize() {
        return getModel().isRollover() && !getModel().isPressed();
    }

    void startHold() {
        startHold(0L);
    }

    /**
     * Starts a hold; {@code when} is the time of the mouse press event. The time held is measured between the press and
     * release events, so a busy event dispatch thread (events processed late) does not turn a long hold into a short
     * one that only minimizes.
     */
    void startHold(long when) {
        pressedWhen = when;
        pressedAt = System.currentTimeMillis();
        holdTarget = Math.max(1, holdMillis.getAsInt());
        closedByHold = false;
        progress = 0f;
        holdTimer.restart();
    }

    /** Ends the hold as if the full time had elapsed (tests). */
    void completeHold() {
        pressedAt = System.currentTimeMillis() - holdTarget;
        tick();
    }

    private void tick() {
        if (pressedAt == 0L) {
            holdTimer.stop();
            return;
        }
        long held = System.currentTimeMillis() - pressedAt;
        progress = Math.min(1f, held / (float) holdTarget);
        repaint();
        if (held >= holdTarget && !closedByHold) {
            closedByHold = true;
            // Release the button now, so the coming release neither clicks it nor leaves it painted pressed while
            // the host's confirmation is open; a pressed model without "armed" fires no action.
            getModel().setArmed(false);
            getModel().setPressed(false);
            resetHold();
            SwingUtilities.invokeLater(closeAction);
        }
    }

    /** The release event now being handled came a full hold time after the press event, however late it is handled. */
    private boolean heldLongEnoughByEventTimes() {
        java.awt.AWTEvent current = java.awt.EventQueue.getCurrentEvent();
        return pressedWhen != 0L && holdTarget > 0 && current instanceof MouseEvent
                && current.getID() == MouseEvent.MOUSE_RELEASED
                && ((MouseEvent) current).getWhen() - pressedWhen >= holdTarget;
    }

    private void resetHold() {
        holdTimer.stop();
        pressedAt = 0L;
        pressedWhen = 0L;
        progress = 0f;
        repaint();
    }

    private void onClick() {
        if (closedByHold) {
            closedByHold = false;
            return;
        }
        if (heldLongEnoughByEventTimes()) {
            resetHold();
            SwingUtilities.invokeLater(closeAction);
            return;
        }
        minimizeAction.run();
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (!showsMinimize() && !getModel().isPressed()) {
            super.paintComponent(g);
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            ComicPalette palette = palette();
            Ellipse2D chip = new Ellipse2D.Float(2f, 2f, getWidth() - 5f, getHeight() - 5f);
            boolean pressed = getModel().isPressed();
            g2.setColor(pressed ? palette.getAccentRed() : palette.getNavigationBlue());
            g2.fill(chip);
            g2.setColor(palette.getInk());
            g2.setStroke(new BasicStroke(1.6f));
            g2.draw(chip);
            g2.setColor(ThemeColor.of("comic.onAccent"));
            g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int cx = getWidth() / 2;
            int cy = getHeight() / 2;
            int arm = Math.max(3, getWidth() / 6);
            if (pressed) {
                g2.drawLine(cx - arm, cy - arm, cx + arm, cy + arm);
                g2.drawLine(cx + arm, cy - arm, cx - arm, cy + arm);
                if (progress > 0f) {
                    g2.setColor(palette.getAccentYellow());
                    g2.setStroke(new BasicStroke(2.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g2.draw(new Arc2D.Float(2f, 2f, getWidth() - 5f, getHeight() - 5f,
                            90f, -360f * progress, Arc2D.OPEN));
                }
            } else {
                g2.drawLine(cx - arm, cy, cx + arm, cy);
            }
        } finally {
            g2.dispose();
        }
    }
}
