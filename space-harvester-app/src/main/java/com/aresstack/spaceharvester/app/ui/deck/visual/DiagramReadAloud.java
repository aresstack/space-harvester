package com.aresstack.spaceharvester.app.ui.deck.visual;

import com.aresstack.spaceharvester.app.speech.ReadAloudBinding;
import com.aresstack.spaceharvester.app.ui.content.PageReadAloud;
import com.aresstack.spaceharvester.app.ui.controls.PodcastOrb;
import com.aresstack.spaceharvester.app.ui.markdown.MarkdownSpeech;
import com.aresstack.spaceharvester.application.podcast.SpeakableText;

import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import java.awt.Component;
import java.util.List;
import java.util.function.Supplier;

/**
 * Vorlesen in der Diagramm-Ansicht (Angelo 28.11.2026), wie Play im Chat: Ist es eingeschaltet, wird bei jedem Klick
 * auf einen Block dessen Erklärung vorgelesen, bis Stopp. Vorgelesen wird nur der Erklärtext, nie Überschrift,
 * Zeilennummern oder Code („nicht irgendwelcher kryptischer Quatsch, weil das kann die Sprachausgabe nicht“), und er
 * wird gesprochen wie im Chat: nur was als Text zu sehen ist ({@link MarkdownSpeech}) und sprechbar gemacht wie der
 * Podcast ({@link SpeakableText}). Ein neuer Klick löst das laufende Vorlesen ab.
 *
 * <p>Der Knopf ist derselbe erweiterte wie im Chat und in der Leseansicht ({@link PageReadAloud}, Angelo 30.11.2026:
 * „nur diesen einen erweiterten Play-Button überall“): Geschwindigkeit und satzweises Springen auf der Skala, der
 * gelesene Satz gelb markiert. Dieselbe Sprachausgabe, damit immer nur eine Stimme spricht. Alles auf dem EDT.
 */
final class DiagramReadAloud {

    static final String PLAY_TIP = "Vorlesen einschalten: jeder Klick auf einen Block liest seine Erklärung vor";
    static final String NO_TEXT_TIP = "Erst einen Block anklicken; vorgelesen wird seine Erklärung";

    private final Supplier<ReadAloudBinding> bindings;
    private final PageReadAloud reading;
    /** Eingeschaltet und nicht angehalten: jede neue Erklärung wird vorgelesen. */
    private boolean active;

    /**
     * @param bindings die gemeinsame Sprachausgabe, {@code null} ohne
     * @param blocks   die angezeigten Textblöcke der Erklärung (für die Satzmarke)
     * @param owner    verschwindet die Ansicht vom Bildschirm, endet das Vorlesen
     */
    DiagramReadAloud(Supplier<ReadAloudBinding> bindings, Supplier<List<JTextComponent>> blocks, Component owner) {
        this.bindings = bindings;
        this.reading = PageReadAloud.of(blocks, owner);
        reading.tips(PLAY_TIP, NO_TEXT_TIP);
        reading.orb().setName("diagram.readAloudOrb");
        reading.orb().getAccessibleContext().setAccessibleName("Erklärungen vorlesen");
        // Nach dem Umschalten des Knopfs: eingeschaltet ist, was jetzt liest
        reading.orb().addActionListener(event -> SwingUtilities.invokeLater(
                () -> active = reading.speaking() && !reading.paused()));
        bind();
    }

    PodcastOrb orb() {
        bind();
        return reading.orb();
    }

    boolean active() {
        return active;
    }

    /**
     * Die Erklärung eines angeklickten Blocks steht im Seitenbereich; {@code null}, wenn der Block keine hat. Ein
     * neuer Text beendet das laufende Vorlesen; bei eingeschaltetem Vorlesen beginnt sofort der neue.
     */
    void explained(String explanation) {
        bind();
        reading.speechText(explanation == null || explanation.isBlank() ? "" : speech(explanation));
        if (active && explanation != null && !explanation.isBlank() && !reading.speaking()) {
            reading.toggle();
        }
    }

    /** Die Ansicht geht zu: nichts spricht ungesehen weiter. */
    void close() {
        active = false;
        reading.stop();
        reading.speechText("");
    }

    /** Nur der Erklärtext, gesprochen wie im Chat und sprechbar gemacht wie im Podcast. */
    static String speech(String explanation) {
        return SpeakableText.of(MarkdownSpeech.spokenText(explanation)).strip();
    }

    /** In der Podcast-Ansicht gibt es nur dessen Knopf (Angelo 30.11.2026: keine doppelten Play-Knöpfe). */
    private boolean shown = true;

    void show(boolean visible) {
        shown = visible;
        if (!visible) {
            close();
        }
        bind();
    }

    private void bind() {
        ReadAloudBinding binding = bindings.get();
        reading.bind(binding);
        reading.orb().setVisible(shown && binding != null);
    }
}
