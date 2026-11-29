package com.aresstack.spaceharvester.app.ui.content;

import java.util.List;
import javax.swing.JComponent;
import javax.swing.JMenuItem;

/**
 * Was die Analysen-Leiste rechts zeigt, je Perspektive eines (Angelo 28.11.2026: Die Analysen beziehen sich immer auf
 * die Datei, die in der aktiven Perspektive offen ist). Im Space Harvester die Analysen der Auswahl links bzw. der
 * offenen Seite, im Command Deck die Programmanalyse des gezeigten Editors. Die Leiste kennt nur diese Schnittstelle,
 * keine Perspektive: Kopf, Inhalt, Fußleiste und Menü kommen von der Quelle.
 */
public interface AnalysesSource {

    /** Der Inhalt in der Mitte der Leiste. */
    JComponent content();

    /** Die Fußleiste (Lupe, Reiter als Symbole, ?-Hilfe), dieselbe wie in allen Bereichen. */
    JComponent foot();

    /** Die Aktionen des gezeigten Reiters für den Kopf der Leiste. */
    JComponent actions();

    /** Was hinter dem Dreieck zu den gezeigten Analysen gehört. */
    List<JMenuItem> menu();

    /** Ob die Quelle gerade zu sehen ist: verdeckt liest und rechnet sie nicht. */
    void shown(boolean shown);
}
