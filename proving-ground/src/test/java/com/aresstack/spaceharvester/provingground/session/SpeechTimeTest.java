package com.aresstack.spaceharvester.provingground.session;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Task 3, point 4: spoken remarks and actions on the same clock. */
class SpeechTimeTest {

    @Test
    void aSegmentIsPlacedOnTheSessionsClock() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC);
        long actionBefore = clock.millis();
        Clock opened = Clock.offset(clock, Duration.ofSeconds(5));
        SpeechTime time = new SpeechTime(opened.millis());
        long actionAfter = Clock.offset(clock, Duration.ofSeconds(9)).millis();
        // the recognizer reports 1.5 s to 3.2 s after the microphone opened
        long start = time.at(1_500);
        long end = time.at(3_200);
        assertEquals(clock.millis() + 6_500, start);
        assertTrue(actionBefore < start && start < end && end < actionAfter, "between the two actions");
    }
}
