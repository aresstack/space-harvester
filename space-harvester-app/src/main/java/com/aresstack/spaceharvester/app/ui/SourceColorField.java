package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.ui.controls.SourceTints;
import com.aresstack.spaceharvester.app.ui.theme.AppColors;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import com.aresstack.enterpriseai.ui.comic.control.ComposerButton;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Objects;
import java.util.function.Supplier;
import javax.swing.JColorChooser;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * Das Farbfeld einer Quelle im Quellenformular (Angelo, 30.11.2026): zeigt, wie die Trefferzeilen der Quelle in der Suche
 * hinterlegt werden, und lässt die Farbe ändern. Ohne eigene Wahl gilt die automatische Farbe der Art
 * ({@link SourceTints}); „Automatisch“ kehrt dorthin zurück.
 */
final class SourceColorField extends JPanel {

    static final String CHOOSE = "Farbe wählen …";
    static final String AUTOMATIC = "Automatisch";
    private static final String AUTOMATIC_NOTE = "Automatisch nach Art der Quelle";
    private static final String OWN_NOTE = "Eigene Farbe";
    private static final int GAP = 6;

    private final Supplier<Color> automatic;
    private final Preview preview = new Preview();
    private final JLabel note = Comic.muted(AUTOMATIC_NOTE);
    final ComposerButton choose = Comic.button(CHOOSE, "Farbe der Trefferzeilen dieser Quelle in der Suche wählen");
    final ComposerButton reset = Comic.button(AUTOMATIC, "Wieder die automatische Farbe nach Art der Quelle");
    /** Die eigene Wahl ({@code #RRGGBB}) oder {@code null} für automatisch. */
    private String color;

    /** @param automatic die automatische Kennfarbe, wie sie gerade gilt (Art und Stellung der Quelle) */
    SourceColorField(Supplier<Color> automatic) {
        super(new FlowLayout(FlowLayout.LEFT, GAP, 0));
        this.automatic = Objects.requireNonNull(automatic, "automatic");
        setOpaque(false);
        add(preview);
        add(choose);
        add(reset);
        add(note);
        choose.addActionListener(e -> pick());
        reset.addActionListener(e -> color(null));
        preview.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                pick();
            }
        });
        getAccessibleContext().setAccessibleName("Farbe in der Suche");
        refresh();
    }

    /** Die eigene Wahl ({@code #RRGGBB}) oder {@code null} für die automatische Farbe. */
    String color() {
        return color;
    }

    /** Setzt die eigene Wahl; {@code null} oder ungültig heißt automatisch. */
    void color(String color) {
        this.color = SourceTints.valid(color) ? SourceTints.format(SourceTints.parse(color)) : null;
        refresh();
    }

    /** Die Kennfarbe, die jetzt gilt: die eigene oder die automatische. */
    Color effective() {
        Color own = SourceTints.parse(color);
        return own != null ? own : automatic.get();
    }

    /** Neu zeichnen, etwa wenn sich die Art und damit die automatische Farbe geändert hat. */
    void refresh() {
        reset.setEnabled(color != null);
        note.setText(color == null ? AUTOMATIC_NOTE : OWN_NOTE);
        preview.repaint();
    }

    private void pick() {
        Color chosen = JColorChooser.showDialog(this, "Farbe in der Suche", effective());
        if (chosen != null) {
            color(SourceTints.format(chosen));
        }
    }

    /** Eine kleine Trefferzeile: der Grund der Tabelle mit der Farbe der Quelle, links ein Streifen der Kennfarbe. */
    private final class Preview extends JComponent {

        private static final int WIDTH = 72;
        private static final int HEIGHT = 22;
        private static final int ARC = 6;
        private static final int STRIPE = 4;

        Preview() {
            com.aresstack.spaceharvester.app.ui.controls.Cursors.set(this, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText("So erscheinen Treffer dieser Quelle in der Suche; Klick wählt die Farbe");
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(WIDTH, HEIGHT);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color identity = effective();
                Color ground = AppColors.of("comic.fieldBg");
                g.setColor(SourceTints.row(identity, ground));
                g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, ARC, ARC);
                g.setColor(identity);
                g.fillRect(STRIPE, STRIPE, STRIPE, getHeight() - 2 * STRIPE);
                g.setColor(Comic.LINE);
                g.setStroke(new BasicStroke(1f));
                g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, ARC, ARC);
            } finally {
                g.dispose();
            }
        }
    }
}
