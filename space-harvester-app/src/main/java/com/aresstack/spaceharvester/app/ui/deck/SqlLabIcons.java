package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.paint.StrokeIcon;
import com.aresstack.spaceharvester.deck.sqllab.SqlTable;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import javax.swing.Icon;

/**
 * Gezeichnete Symbole des Objektbrowsers im Bereich SQL Lab, im Strich der übrigen Deck-Symbole ({@link DeckIcons}):
 * je Art eines Objekts ein eigenes (wie {@link NdvTypeIcons} für Natural-Objekte).
 */
final class SqlLabIcons {

    private static final int SIZE = 16;
    private static final float THIN = 1.2f;
    private static final float[] DASHES = {2f, 2f};

    static final Icon DATABASE = database();
    static final Icon CATALOG = catalog();
    static final Icon TABLE = table();
    static final Icon VIEW = view();
    static final Icon COLUMN = column();
    static final Icon DATASET = dataset(false);
    static final Icon VIRTUAL_DATASET = dataset(true);
    static final Icon METRIC = metric();

    private SqlLabIcons() {
    }

    /** Tabelle oder Sicht (auch materialisiert). */
    static Icon of(SqlTable.Kind kind) {
        return kind == SqlTable.Kind.TABLE ? TABLE : VIEW;
    }

    /** Zylinder mit zwei Ringen: eine Datenbank. */
    private static StrokeIcon database() {
        return new StrokeIcon(SIZE, SIZE) {
            @Override
            protected void paint(Graphics2D g2) {
                g2.setStroke(thin());
                g2.drawOval(3, 2, 10, 4);
                g2.drawLine(3, 4, 3, 12);
                g2.drawLine(13, 4, 13, 12);
                g2.drawArc(3, 6, 10, 4, 180, 180);
                g2.drawArc(3, 10, 10, 4, 180, 180);
            }
        };
    }

    /** Karteikasten mit Griff: ein Katalog über den Schemata. */
    private static StrokeIcon catalog() {
        return new StrokeIcon(SIZE, SIZE) {
            @Override
            protected void paint(Graphics2D g2) {
                g2.setStroke(thin());
                g2.drawRoundRect(2, 3, 12, 10, 2, 2);
                g2.drawLine(2, 8, 14, 8);
                g2.drawLine(6, 5, 10, 5);
                g2.drawLine(6, 10, 10, 10);
            }
        };
    }

    /** Raster mit Kopfzeile: eine Tabelle. */
    private static StrokeIcon table() {
        return new StrokeIcon(SIZE, SIZE) {
            @Override
            protected void paint(Graphics2D g2) {
                g2.setStroke(thin());
                g2.drawRect(2, 3, 12, 10);
                g2.drawLine(2, 7, 14, 7);
                g2.drawLine(7, 7, 7, 13);
            }
        };
    }

    /** Raster mit Kopfzeile und Linse: eine Sicht auf Tabellen. */
    private static StrokeIcon view() {
        return new StrokeIcon(SIZE, SIZE) {
            @Override
            protected void paint(Graphics2D g2) {
                g2.setStroke(thin());
                g2.drawRect(2, 3, 12, 10);
                g2.drawLine(2, 7, 14, 7);
                g2.drawOval(6, 8, 4, 4);
            }
        };
    }

    /** Schmale Säule mit Kopf: eine Spalte. */
    private static StrokeIcon column() {
        return new StrokeIcon(SIZE, SIZE) {
            @Override
            protected void paint(Graphics2D g2) {
                g2.setStroke(thin());
                g2.drawRoundRect(5, 2, 6, 12, 2, 2);
                g2.drawLine(5, 6, 11, 6);
            }
        };
    }

    /** Drei Lagen: ein Dataset; bei einem virtuellen (einer gespeicherten Abfrage) sind die unteren gestrichelt. */
    private static StrokeIcon dataset(boolean virtual) {
        return new StrokeIcon(SIZE, SIZE) {
            @Override
            protected void paint(Graphics2D g2) {
                g2.setStroke(thin());
                Path2D.Float top = new Path2D.Float();
                top.moveTo(8, 2);
                top.lineTo(14, 5);
                top.lineTo(8, 8);
                top.lineTo(2, 5);
                top.closePath();
                g2.draw(top);
                if (virtual) {
                    g2.setStroke(new BasicStroke(THIN, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, DASHES, 0f));
                }
                g2.drawLine(2, 8, 8, 11);
                g2.drawLine(8, 11, 14, 8);
                g2.drawLine(2, 11, 8, 14);
                g2.drawLine(8, 14, 14, 11);
            }
        };
    }

    /** Summenzeichen: eine Kennzahl eines Datasets. */
    private static StrokeIcon metric() {
        return new StrokeIcon(SIZE, SIZE) {
            @Override
            protected void paint(Graphics2D g2) {
                g2.setStroke(thin());
                g2.drawLine(12, 3, 4, 3);
                g2.drawLine(4, 3, 8, 8);
                g2.drawLine(8, 8, 4, 13);
                g2.drawLine(4, 13, 12, 13);
            }
        };
    }

    private static BasicStroke thin() {
        return new BasicStroke(THIN, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    }
}
