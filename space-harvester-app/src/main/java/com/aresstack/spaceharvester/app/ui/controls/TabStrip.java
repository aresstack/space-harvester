package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.enterpriseai.ui.comic.control.ComposerToggleButton;
import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.deck.DeckBars;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.Objects;

/**
 * Die Reiterzeile der Leseansicht als Baustein (aus {@code ReaderTabs} herausgelöst, damit die Suche dieselbe Zeile
 * nutzt, Angelo 02.12.2026): Reiter ({@link ClosableTab}) in einer Zeile so hoch wie die Kopfleisten, mit derselben
 * Linie darunter; mehr Reiter als Platz rollen waagerecht mit dem Mausrad, „+“ steht immer rechts daneben.
 *
 * <p>Nur die Darstellung; was ein Reiter enthält und was beim Wechsel geschieht, regelt der Besitzer.
 */
public final class TabStrip {

    /** So viele Zeichen des Titels stehen im Reiter, wie bei den Dokumentreitern des Command Deck. */
    public static final int MAX_LABEL = 28;
    /** Seitenabstand wie in den Kopfleisten des Command Deck. */
    private static final int SIDE = 12;
    /** Pixel je Raste des Mausrads beim Rollen der Reiterzeile, als Vielfaches der Schrittweite. */
    private static final int WHEEL_STEP = 24;

    private final JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final JScrollPane scroller = Comic.scroll(row);
    private final ComposerToggleButton plus;
    private final JPanel bar;

    /**
     * @param plusName Beschriftung (Tooltip und Name) von „+“
     * @param onPlus   was „+“ tut
     */
    public TabStrip(String plusName, Runnable onPlus) {
        Objects.requireNonNull(onPlus, "onPlus");
        row.setOpaque(false);
        plus = new ComposerToggleButton(ComposerIcons.plus(12), null, plusName);
        plus.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        plus.getAccessibleContext().setAccessibleName(plusName);
        plus.addActionListener(e -> {
            plus.setSelected(false);
            onPlus.run();
        });
        scroller.setVerticalScrollBarPolicy(javax.swing.ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER);
        scroller.setHorizontalScrollBarPolicy(javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroller.setBorder(javax.swing.BorderFactory.createEmptyBorder());
        scroller.setOpaque(false);
        scroller.getViewport().setOpaque(false);
        // Mehr Reiter als Platz: die Zeile rollt waagerecht (Mausrad), ohne Leiste; „+“ steht immer rechts daneben.
        scroller.addMouseWheelListener(event -> {
            javax.swing.JScrollBar horizontal = scroller.getHorizontalScrollBar();
            horizontal.setValue(horizontal.getValue()
                    + event.getWheelRotation() * horizontal.getUnitIncrement() * WHEEL_STEP);
        });
        JPanel line = new JPanel(new BorderLayout(4, 0));
        line.setOpaque(false);
        line.add(scroller, BorderLayout.CENTER);
        JPanel plusCell = new JPanel(new java.awt.GridBagLayout());
        plusCell.setOpaque(false);
        plusCell.add(plus);
        line.add(plusCell, BorderLayout.EAST);
        bar = strip(line);
    }

    /** Die ganze Leiste zum Einbauen. */
    public JComponent component() {
        return bar;
    }

    /** „+“, etwa für Tests. */
    public ComposerToggleButton plusButton() {
        return plus;
    }

    /** Hängt einen Reiter rechts an. */
    public void add(ClosableTab pill) {
        row.add(pill);
        row.revalidate();
        row.repaint();
    }

    /** Nimmt einen Reiter heraus. */
    public void remove(ClosableTab pill) {
        row.remove(pill);
        row.revalidate();
        row.repaint();
    }

    /** Rollt die Reiterzeile so, dass der Reiter ganz zu sehen ist. */
    public void reveal(ClosableTab pill) {
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (pill.getParent() == row) {
                row.scrollRectToVisible(pill.getBounds());
            }
        });
    }

    /**
     * Beschriftet einen Reiter: höchstens {@link #MAX_LABEL} Zeichen, der ganze Titel im Tooltip und als Name; leer
     * oder {@code null} zeigt {@code empty}.
     */
    public void label(ClosableTab pill, String title, String empty) {
        String full = title == null || title.isBlank() ? empty : title.strip();
        String shown = full.length() > MAX_LABEL ? full.substring(0, MAX_LABEL - 1).strip() + "…" : full;
        if (!shown.equals(pill.getText())) {
            pill.setText(shown);
            pill.getAccessibleContext().setAccessibleName(full);
            row.revalidate();
            row.repaint();
        }
        pill.setToolTipText(full);
    }

    /**
     * Die Leiste der Reiter direkt unter dem Kopf, so hoch wie die Kopfleisten ({@link DeckBars#HEAD_HEIGHT}) und mit
     * derselben Linie darunter. Keine zweite Kopfleiste: Die Linie unter den Köpfen links, in der Mitte und rechts
     * läuft weiter auf einer Höhe durch (Angelo 27.11.2026).
     */
    private static JPanel strip(JComponent content) {
        JPanel strip = new JPanel(new java.awt.GridBagLayout()) {
            @Override
            public java.awt.Dimension getPreferredSize() {
                return new java.awt.Dimension(super.getPreferredSize().width, DeckBars.HEAD_HEIGHT);
            }

            @Override
            public java.awt.Dimension getMinimumSize() {
                return new java.awt.Dimension(0, DeckBars.HEAD_HEIGHT);
            }
        };
        strip.setOpaque(false);
        strip.setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createMatteBorder(0, 0, 1, 0, Comic.LINE),
                javax.swing.BorderFactory.createEmptyBorder(0, SIDE, 0, SIDE)));
        java.awt.GridBagConstraints fill = new java.awt.GridBagConstraints();
        fill.weightx = 1;
        fill.fill = java.awt.GridBagConstraints.HORIZONTAL;
        fill.anchor = java.awt.GridBagConstraints.WEST;
        strip.add(content, fill);
        return strip;
    }
}
