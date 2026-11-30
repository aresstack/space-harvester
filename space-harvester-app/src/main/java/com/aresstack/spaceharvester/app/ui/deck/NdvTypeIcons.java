package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.paint.StrokeIcon;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;
import com.aresstack.spaceharvester.deck.ndv.NdvTypeGroups;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ein Symbol je Art eines Natural-Objekts (Angelo, 30.11.2026: „je nach Art ein anderes Icon“), wie die Zeichen der
 * Arten in MainframeMate ({@code NdvConnectionTab.getGroupIcon}: Programm ►, Subprogramm ⚙, Subroutine 🔧 …), aber neu
 * gezeichnet im Stil der Seite des Explorers ({@code SidebarIcons.page}): dasselbe Blatt mit Eselsohr, auf dem Blatt
 * statt der Textzeilen das Zeichen der Art. Unbekannte Arten zeigen die Textzeilen, also die gewohnte Seite.
 */
final class NdvTypeIcons {

    private static final int SIZE = 16;
    private static final float SHEET_STROKE = 1.2f;
    private static final float MARK_STROKE = 1.1f;
    private static final Map<Integer, Icon> CACHE = new ConcurrentHashMap<>();

    private NdvTypeIcons() {
    }

    /** Das Symbol der Art {@code typeId} (Kennzahl des NDV-Servers, siehe {@link NdvTypeGroups}). */
    static Icon of(int typeId) {
        return CACHE.computeIfAbsent(typeId, NdvTypeIcons::create);
    }

    private static Icon create(int typeId) {
        return new StrokeIcon(SIZE, SIZE) {
            @Override
            protected void paint(Graphics2D g) {
                sheet(g);
                g.setStroke(new BasicStroke(MARK_STROKE, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                mark(g, typeId);
            }
        };
    }

    /** Das Blatt wie {@code SidebarIcons.page}: Papier hell, Umriss und Eselsohr in Tinte. */
    private static void sheet(Graphics2D g) {
        Path2D.Float sheet = new Path2D.Float();
        sheet.moveTo(3.5f, 1.5f);
        sheet.lineTo(9.5f, 1.5f);
        sheet.lineTo(12.5f, 4.5f);
        sheet.lineTo(12.5f, 14.5f);
        sheet.lineTo(3.5f, 14.5f);
        sheet.closePath();
        g.setColor(ResearchUiPalette.SCROLL_PAPER);
        g.fill(sheet);
        g.setStroke(new BasicStroke(SHEET_STROKE, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(ResearchUiPalette.LIGHT_CONTROL_TEXT);
        g.draw(sheet);
        g.draw(new Line2D.Float(9.5f, 1.5f, 9.5f, 4.5f));
        g.draw(new Line2D.Float(9.5f, 4.5f, 12.5f, 4.5f));
    }

    /** Das Zeichen der Art auf dem Blatt; Platz etwa von (5, 6) bis (11, 13). */
    private static void mark(Graphics2D g, int typeId) {
        switch (typeId) {
            case NdvTypeGroups.PROGRAM -> {
                // Starten: das Dreieck von MainframeMate (►), gefüllt.
                Path2D.Float play = new Path2D.Float();
                play.moveTo(6f, 6.5f);
                play.lineTo(10.8f, 9.5f);
                play.lineTo(6f, 12.5f);
                play.closePath();
                g.fill(play);
            }
            case NdvTypeGroups.SUBPROGRAM -> gear(g);
            case NdvTypeGroups.SUBROUTINE -> {
                // Hin und zurück: ein Bogen mit Pfeilspitze (Aufruf kehrt zurück).
                g.draw(new Arc2D.Float(5.5f, 6.5f, 5.5f, 5.5f, 90, -270, Arc2D.OPEN));
                Path2D.Float head = new Path2D.Float();
                head.moveTo(6.6f, 5.9f);
                head.lineTo(8.3f, 6.5f);
                head.lineTo(7.2f, 7.9f);
                g.draw(head);
            }
            case NdvTypeGroups.HELPROUTINE -> {
                // Hilfe: ein Fragezeichen (❓).
                g.draw(new Arc2D.Float(6f, 6f, 4f, 3.6f, 160, -250, Arc2D.OPEN));
                g.draw(new Line2D.Float(8f, 9.8f, 8f, 10.8f));
                g.fill(new Ellipse2D.Float(7.4f, 12f, 1.2f, 1.2f));
            }
            case NdvTypeGroups.FUNCTION -> {
                // Funktion: ein ƒ.
                Path2D.Float f = new Path2D.Float();
                f.moveTo(10.6f, 6.6f);
                f.curveTo(9.4f, 5.8f, 8.2f, 6.4f, 8f, 8f);
                f.lineTo(7.4f, 12.2f);
                f.curveTo(7.2f, 13.4f, 6.2f, 13.4f, 5.6f, 12.8f);
                g.draw(f);
                g.draw(new Line2D.Float(6.2f, 9.2f, 10f, 9.2f));
            }
            case NdvTypeGroups.COPYCODE -> {
                // Eingefügter Code: zwei versetzte Blätter.
                g.draw(new Rectangle2D.Float(5.4f, 6.2f, 3.6f, 4.2f));
                g.draw(new Rectangle2D.Float(7.2f, 8.4f, 3.6f, 4.2f));
            }
            case NdvTypeGroups.LDA -> table(g, 2);
            case NdvTypeGroups.PDA -> {
                // Parameter: Tabelle, in die ein Pfeil von links hineinführt.
                g.draw(new Rectangle2D.Float(7.5f, 6.5f, 3.5f, 6f));
                g.draw(new Line2D.Float(7.5f, 9.5f, 11f, 9.5f));
                g.draw(new Line2D.Float(4.8f, 9.5f, 7f, 9.5f));
                g.draw(new Line2D.Float(6f, 8.4f, 7f, 9.5f));
                g.draw(new Line2D.Float(6f, 10.6f, 7f, 9.5f));
            }
            case NdvTypeGroups.GDA -> {
                // Global: ein Globus (🌐).
                g.draw(new Ellipse2D.Float(5.2f, 6.6f, 5.6f, 5.6f));
                g.draw(new Ellipse2D.Float(6.9f, 6.6f, 2.2f, 5.6f));
                g.draw(new Line2D.Float(5.2f, 9.4f, 10.8f, 9.4f));
            }
            case NdvTypeGroups.MAP -> {
                // Bildschirmmaske: ein Bildschirm mit zwei Eingabefeldern.
                g.draw(new Rectangle2D.Float(5.2f, 6.5f, 5.6f, 4.5f));
                g.draw(new Line2D.Float(6.4f, 8f, 9.6f, 8f));
                g.draw(new Line2D.Float(6.4f, 9.6f, 8.6f, 9.6f));
                g.draw(new Line2D.Float(7f, 12.6f, 9f, 12.6f));
            }
            case NdvTypeGroups.DDM -> cylinder(g);
            case NdvTypeGroups.CLASS -> {
                // Klasse: Giebel mit drei Säulen (🏛).
                Path2D.Float roof = new Path2D.Float();
                roof.moveTo(5f, 8f);
                roof.lineTo(8f, 6f);
                roof.lineTo(11f, 8f);
                roof.closePath();
                g.draw(roof);
                for (float x : new float[] {6f, 8f, 10f}) {
                    g.draw(new Line2D.Float(x, 9f, x, 12f));
                }
                g.draw(new Line2D.Float(5f, 12.8f, 11f, 12.8f));
            }
            case NdvTypeGroups.DIALOG -> {
                // Dialog: eine Sprechblase.
                Path2D.Float bubble = new Path2D.Float();
                bubble.moveTo(5.2f, 6.5f);
                bubble.lineTo(10.8f, 6.5f);
                bubble.lineTo(10.8f, 10.5f);
                bubble.lineTo(7.6f, 10.5f);
                bubble.lineTo(6f, 12.4f);
                bubble.lineTo(6.2f, 10.5f);
                bubble.lineTo(5.2f, 10.5f);
                bubble.closePath();
                g.draw(bubble);
            }
            case NdvTypeGroups.TEXT -> {
                // Text: drei Zeilen, die letzte kürzer.
                g.draw(new Line2D.Float(5.5f, 7f, 10.5f, 7f));
                g.draw(new Line2D.Float(5.5f, 9.3f, 10.5f, 9.3f));
                g.draw(new Line2D.Float(5.5f, 11.6f, 8.6f, 11.6f));
            }
            case NdvTypeGroups.NCP -> {
                // Befehle: eine Eingabeaufforderung „>_“.
                Path2D.Float prompt = new Path2D.Float();
                prompt.moveTo(5.4f, 7f);
                prompt.lineTo(7.6f, 9f);
                prompt.lineTo(5.4f, 11f);
                g.draw(prompt);
                g.draw(new Line2D.Float(8.2f, 11.6f, 10.8f, 11.6f));
            }
            case NdvTypeGroups.ADAPTVIEW, NdvTypeGroups.ADAPTER -> {
                // Anbindung nach außen: spitze Klammern „< >“.
                Path2D.Float left = new Path2D.Float();
                left.moveTo(7.2f, 6.8f);
                left.lineTo(5.2f, 9.5f);
                left.lineTo(7.2f, 12.2f);
                g.draw(left);
                Path2D.Float right = new Path2D.Float();
                right.moveTo(8.8f, 6.8f);
                right.lineTo(10.8f, 9.5f);
                right.lineTo(8.8f, 12.2f);
                g.draw(right);
            }
            case NdvTypeGroups.ERRMSG -> {
                // Fehlermeldung: ein Ausrufezeichen.
                g.setStroke(new BasicStroke(MARK_STROKE * 1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(new Line2D.Float(8f, 6.5f, 8f, 10.4f));
                g.fill(new Ellipse2D.Float(7.2f, 11.8f, 1.6f, 1.6f));
            }
            case NdvTypeGroups.RESOURCE -> {
                // Ressource: ein kleines Bild mit Berg und Sonne.
                g.draw(new Rectangle2D.Float(5.2f, 6.5f, 5.6f, 6f));
                Path2D.Float hill = new Path2D.Float();
                hill.moveTo(5.2f, 12f);
                hill.lineTo(7.4f, 9.4f);
                hill.lineTo(10.8f, 12f);
                g.draw(hill);
                g.fill(new Ellipse2D.Float(8.8f, 7.4f, 1.3f, 1.3f));
            }
            default -> {
                // Unbekannte Art: die Textzeilen der gewohnten Seite.
                g.draw(new Line2D.Float(5.5f, 8f, 10.5f, 8f));
                g.draw(new Line2D.Float(5.5f, 10.5f, 10.5f, 10.5f));
            }
        }
    }

    /** Subprogramm: ein Zahnrad (⚙) aus Ring, Nabe und sechs Zähnen. */
    private static void gear(Graphics2D g) {
        float cx = 8f;
        float cy = 9.6f;
        float inner = 2.1f;
        float outer = 3.2f;
        int teeth = 6;
        for (int i = 0; i < teeth; i++) {
            double angle = Math.PI * 2 * i / teeth;
            g.draw(new Line2D.Double(cx + Math.cos(angle) * inner, cy + Math.sin(angle) * inner,
                    cx + Math.cos(angle) * outer, cy + Math.sin(angle) * outer));
        }
        g.draw(new Ellipse2D.Float(cx - inner, cy - inner, inner * 2, inner * 2));
        g.fill(new Ellipse2D.Float(cx - 0.7f, cy - 0.7f, 1.4f, 1.4f));
    }

    /** Datenbereich: eine Tabelle mit Kopfzeile und {@code columns} Spalten. */
    private static void table(Graphics2D g, int columns) {
        float left = 5.2f;
        float width = 5.6f;
        g.draw(new Rectangle2D.Float(left, 6.5f, width, 6f));
        g.draw(new Line2D.Float(left, 8.5f, left + width, 8.5f));
        g.draw(new Line2D.Float(left, 10.5f, left + width, 10.5f));
        for (int i = 1; i < columns; i++) {
            float x = left + width * i / columns;
            g.draw(new Line2D.Float(x, 6.5f, x, 12.5f));
        }
    }

    /** DDM, die Sicht auf eine Datei: ein Datenbankzylinder (🗄). */
    private static void cylinder(Graphics2D g) {
        g.draw(new Ellipse2D.Float(5.2f, 6.2f, 5.6f, 2f));
        g.draw(new Line2D.Float(5.2f, 7.2f, 5.2f, 12f));
        g.draw(new Line2D.Float(10.8f, 7.2f, 10.8f, 12f));
        g.draw(new Arc2D.Float(5.2f, 11f, 5.6f, 2f, 180, 180, Arc2D.OPEN));
        g.draw(new Arc2D.Float(5.2f, 8.8f, 5.6f, 2f, 180, 180, Arc2D.OPEN));
    }
}
