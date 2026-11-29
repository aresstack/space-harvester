package com.aresstack.spaceharvester.app.ui.controls;

import java.util.List;
import javax.swing.Icon;
import javax.swing.JComponent;

/**
 * Die Reiter einer Seitenleiste, die in der Knopfleiste ihres Trenners stehen und sich als Kugeln herausziehen lassen
 * (Angelo 28.11.2026: Bibliotheken, Ressourcen, Aufrufe, Gliederung frei anordnen statt umschalten). Die Leiste sagt,
 * welche Reiter sie hat und was sie gerade zeigt; wer die Kette führt, stellt die Symbole in die Knopfleiste und den
 * Bereich eines herausgezogenen Reiters ({@link #area}) an den Rand seiner Kugel. Es ist derselbe Inhalt, nur an
 * anderem Platz. Jede Seitenleiste mit Reitern geht diesen einen Weg; die Kette kennt keine einzelne.
 */
public interface SideViews {

    /**
     * Ein Reiter: sein Name, sein Symbol und sein Tooltip.
     *
     * @param fixed bleibt in der Knopfleiste (der Reiter, der die Leiste selbst ist, oder einer, den es nur
     *              zeitweise gibt)
     */
    record View(String name, Icon icon, String tip, boolean fixed) {
    }

    /**
     * Die Art der Leiste (etwa „NDV“): Leisten derselben Art teilen sich Symbole und Anordnung, auch über mehrere
     * Sitzungen.
     */
    String kind();

    /** Alle Reiter in der Reihenfolge der Knopfleiste; die Liste ändert sich nicht. */
    List<View> views();

    /** Ob es diesen Reiter gerade gibt (einer nur für die Diagramm-Ansicht etwa nicht immer). */
    default boolean offered(String name) {
        return true;
    }

    /** Der Reiter, den die Leiste gerade zeigt. */
    String shown();

    /** Zeigt einen Reiter in der Leiste. */
    void show(String name);

    /** Der eigene Bereich eines herausgezogenen Reiters. */
    JComponent area(String name);

    /**
     * Der Reiter steht als Kugel für sich ({@code out}) oder wieder in der Leiste. Zeigte die Leiste ihn gerade, zeigt
     * sie danach ihren ersten Reiter.
     */
    void standalone(String name, boolean out);

    /** Meldet, wenn die Leiste von sich aus einen anderen Reiter zeigt oder einer dazukommt oder entfällt. */
    void onViews(Runnable changed);
}
