package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.enterpriseai.ui.comic.paint.StrokeIcon;

import java.awt.Graphics2D;

/**
 * Ein Kettenglied im Strich der Composer-Symbole: zwei ineinandergreifende, abgerundete Glieder auf der Diagonalen.
 * Kennzeichnet einen Verweis auf eine interne Wissensquelle im Chat (Angelo 02.12.2026), im Unterschied zur Büroklammer
 * eines Dateianhangs. Zeichnet in der Schriftfarbe der Komponente.
 */
public final class LinkIcon extends StrokeIcon {

    @Override
    protected void paint(Graphics2D g2) {
        g2.rotate(-Math.PI / 4, 7.5, 7.5);
        g2.drawRoundRect(0, 5, 9, 5, 5, 5);
        g2.drawRoundRect(6, 5, 9, 5, 5, 5);
    }
}
