package com.aresstack.spaceharvester.app.speech;

import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verwerfen während der Erkennung (Review von #1870): die Aufnahme in Erkennung wird sofort geschlossen und ihre
 * Dateien gelöscht, nicht erst, wenn eine langsame Erkennung fertig ist.
 */
class DictationCancelTest {

    private static final int RATE = 16000;
    private static final int ONE_SECOND_BYTES = 32000;

    @Test
    void cancellingClosesTheRecordingThatIsBeingRecognized() throws Exception {
        ChunkedPcmAudioSource audio = new ChunkedPcmAudioSource(RATE);
        byte[] pcm = new byte[ONE_SECOND_BYTES];
        audio.append(pcm, 0, pcm.length);
        audio.finish();
        RecordedSpeech speech = new RecordedSpeech(audio);
        Dictation dictation = new Dictation();
        try {
            SwingUtilities.invokeAndWait(() -> {
                dictation.track(speech);
                assertEquals(RATE, speech.sampleCount());
                dictation.cancel();
            });
            assertThrows(java.io.IOException.class, () -> speech.readSamples(0, 1),
                    "verworfen: die Aufnahme ist geschlossen");
        } finally {
            dictation.close();
        }
    }
}
