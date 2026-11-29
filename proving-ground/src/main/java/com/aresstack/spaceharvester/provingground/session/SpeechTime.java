package com.aresstack.spaceharvester.provingground.session;

/**
 * The time of a spoken remark on the session's clock (task 3, point 4): speech recognition reports a segment as
 * start and end in milliseconds from the moment the microphone opened; the session notes that moment on its own clock
 * ({@link TestSession#clock()}) when the tester clicks the microphone. Both added up give times of the same clock as the
 * recorded actions.
 *
 * @param opened when the microphone opened, in milliseconds of the session's clock
 */
public record SpeechTime(long opened) {

    /** A moment {@code offsetMillis} into the recording, on the session's clock. */
    public long at(long offsetMillis) {
        return opened + Math.max(0, offsetMillis);
    }
}
