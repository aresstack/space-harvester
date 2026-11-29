package com.aresstack.spaceharvester.app.ui.deck.visual;

import com.aresstack.spaceharvester.app.speech.ReadAloudBinding;
import com.aresstack.spaceharvester.app.ui.controls.PodcastOrb;
import com.aresstack.spaceharvester.app.ui.markdown.MarkdownSpeech;
import com.aresstack.spaceharvester.application.podcast.SpeakableText;

import java.util.function.Supplier;

/**
 * Vorlesen in der Diagramm-Ansicht (Angelo 28.11.2026), wie Play im Chat: Ist es eingeschaltet, wird bei jedem Klick
 * auf einen Block dessen Erklärung vorgelesen, bis Stopp. Vorgelesen wird nur der Erklärtext, nie Überschrift,
 * Zeilennummern oder Code („nicht irgendwelcher kryptischer Quatsch, weil das kann die Sprachausgabe nicht“), und er
 * wird gesprochen wie im Chat: nur was als Text zu sehen ist ({@link MarkdownSpeech}) und sprechbar gemacht wie der
 * Podcast ({@link SpeakableText}). Ein neuer Klick löst das laufende Vorlesen ab. Dieselbe Sprachausgabe wie Lesebereich
 * und Chat, damit immer nur eine Stimme spricht. Alles auf dem EDT.
 */
final class DiagramReadAloud {

    static final String PLAY_TIP = "Vorlesen einschalten: jeder Klick auf einen Block liest seine Erklärung vor";
    static final String STOP_TIP = "Vorlesen ausschalten";
    static final String NO_SPEECH_TIP = "Vorlesen nicht möglich: kein KI-Dienst mit Sprachausgabe eingerichtet "
            + "(Einstellungen › KI-Dienst)";

    private final Supplier<ReadAloudBinding> bindings;
    private final PodcastOrb orb = new PodcastOrb(state -> switch (state) {
        case PLAY -> "Erklärungen vorlesen";
        case PAUSE -> STOP_TIP;
        case WAITING -> "Vorlesen wird vorbereitet";
        case FAILED -> "Vorlesen erneut versuchen";
    });
    /** Play gedrückt und nicht beendet: jede neue Erklärung wird vorgelesen. */
    private boolean active;
    /** Die zuletzt gezeigte Erklärung, {@code null} ohne; Play liest sie sofort vor. */
    private String shown;
    private ReadAloudBinding speaking;

    DiagramReadAloud(Supplier<ReadAloudBinding> bindings) {
        this.bindings = bindings;
        orb.setName("diagram.readAloudOrb");
        orb.getAccessibleContext().setAccessibleName("Erklärungen vorlesen");
        orb.addActionListener(event -> toggle());
        style();
    }

    PodcastOrb orb() {
        return orb;
    }

    boolean active() {
        return active;
    }

    /** Ein- und ausschalten; beim Einschalten wird die gerade gezeigte Erklärung vorgelesen. */
    void toggle() {
        if (active) {
            active = false;
            stop();
        } else if (bindings.get() != null) {
            active = true;
            if (shown != null) {
                speak(shown);
            }
        }
        style();
    }

    /**
     * Die Erklärung eines angeklickten Blocks steht im Seitenbereich; {@code null}, wenn der Block keine hat. Bei
     * eingeschaltetem Vorlesen wird sie sofort vorgelesen und löst ein laufendes Vorlesen ab.
     */
    void explained(String explanation) {
        shown = explanation == null || explanation.isBlank() ? null : explanation;
        if (active) {
            if (shown == null) {
                stop();
            } else {
                speak(shown);
            }
        }
    }

    /** Die Ansicht geht zu: nichts spricht ungesehen weiter. */
    void close() {
        active = false;
        shown = null;
        stop();
        style();
    }

    /** Nur der Erklärtext, gesprochen wie im Chat und sprechbar gemacht wie im Podcast. */
    static String speech(String explanation) {
        return SpeakableText.of(MarkdownSpeech.spokenText(explanation)).strip();
    }

    private void speak(String explanation) {
        ReadAloudBinding binding = bindings.get();
        String text = speech(explanation);
        if (binding == null || text.isEmpty()) {
            return;
        }
        speaking = binding;
        binding.speak(text, () -> { });
    }

    private void stop() {
        if (speaking != null) {
            speaking.stop();
            speaking = null;
        }
    }

    private void style() {
        boolean usable = bindings.get() != null;
        orb.setEnabled(usable || active);
        orb.setState(active ? PodcastOrb.State.PAUSE : PodcastOrb.State.PLAY);
        orb.setToolTipText(!usable && !active ? NO_SPEECH_TIP : active ? STOP_TIP : PLAY_TIP);
    }
}
