package com.aresstack.spaceharvester.app.ui.deck.visual;

import com.aresstack.spaceharvester.application.podcast.PodcastWriter;

import java.util.List;

/**
 * Was man mit einem offenen Diagramm tun kann, als eigene Werkzeuge (Angelo 28.11.2026: „dieses Umschalten und so
 * schon mal als Tools“): Der Diagramm-Podcast steuert die Ansicht nur hierüber, und dieselben Werkzeuge kann später
 * ein MCP-Server dem Chat anbieten, damit er ein Diagramm öffnen und daran erklären kann. Jedes Werkzeug hat einen
 * Namen, einen Satz Beschreibung und einfache Parameter, damit es sich eins zu eins als MCP-Werkzeug beschreiben
 * lässt. Alle Aufrufe auf dem EDT.
 */
public interface DiagramTools {

    /** Werkzeug: Ansicht wechseln. Parameter {@code view}: einer der Namen aus {@link #views()}. */
    String SHOW_VIEW = "diagram_show_view";
    /** Werkzeug: Schritte markieren. Parameter {@code steps}: die Nummern an den Blöcken des Ablaufs. */
    String MARK_STEPS = "diagram_mark_steps";
    /** Werkzeug: Knoten markieren. Parameter {@code names}: Namen oder Teile von Beschriftungen. */
    String MARK_NODES = "diagram_mark_nodes";
    /** Werkzeug: das ganze Diagramm einpassen, ohne Parameter. */
    String FIT = "diagram_fit";
    String MARK_CODE = "diagram_mark_code";

    /** Die Ansichten, die dieses Diagramm zeigen kann, mit einem Satz, was man darin sieht. */
    List<PodcastWriter.View> views();

    /** Die Ansicht, die gerade gezeigt wird ({@link PodcastWriter.View#name()}). */
    String view();

    /** Der Name der Ansicht mit den nummerierten Schritten. */
    String stepView();

    /**
     * Zeigt die Ansicht {@code view}; ist sie schon gezeichnet, sofort. {@code shown} läuft, sobald sie gezeichnet ist
     * (auch wenn sie schon stand), nicht bei unbekannter Ansicht oder wenn das Zeichnen scheitert.
     *
     * @return ob es die Ansicht gibt
     */
    boolean showView(String view, Runnable shown);

    /**
     * Markiert die Blöcke mit diesen Nummern in der gezeigten Ansicht, rollt zum ersten und zeigt seine Erklärung im
     * Seitenbereich wie nach einem Klick.
     *
     * @return wie viele der Schritte es in der gezeigten Ansicht gibt
     */
    int markSteps(List<Integer> steps);

    /**
     * Markiert die Knoten, deren Beschriftung oder Kennung einen der Namen enthält (Groß-/Kleinschreibung egal), und
     * rollt zum ersten.
     *
     * @return wie viele Knoten markiert sind
     */
    int markNodes(List<String> names);

    /** Hebt jede Markierung auf und passt das ganze Diagramm ein. */
    void fit();

    /**
     * Markiert Programmzeilen (Angelo 30.11.2026): wählt im Ablauf den Schritt, der diese Zeilen enthält, zoomt auf ihn
     * und hebt die Zeilen in seinem Quelltext gelb hervor. Erwartet die Ansicht der Schritte.
     *
     * @param from erste Zeile (ab 1)
     * @param to   letzte Zeile
     * @return die Nummer des gewählten Schritts, 0 wenn keiner passt
     */
    int markCode(int from, int to);

    /** Die Nummer des Schritts, der die Programmzeilen {@code [from, to]} enthält; 0, wenn keiner passt. */
    int stepOf(int from, int to);
}
