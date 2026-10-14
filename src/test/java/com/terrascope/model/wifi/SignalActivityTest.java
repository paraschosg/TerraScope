package com.terrascope.model.wifi;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SignalActivityTest {

    private static final Instant T0 = Instant.parse("2026-09-30T08:41:00Z");

    private static SignalActivity feed(int... dbms) {
        SignalActivity a = new SignalActivity();
        for (int i = 0; i < dbms.length; i++) {
            a.add(T0.plusSeconds(i), dbms[i]);
        }
        return a;
    }

    @Test
    void tooFewSamplesStayUnknown() {
        assertEquals(SignalActivity.State.UNKNOWN, feed(-55, -55, -55).state());
    }

    @Test
    void aSteadyLinkReadsQuiet() {
        SignalActivity a = feed(-55, -56, -55, -55, -56, -55, -55, -56);
        assertEquals(SignalActivity.State.QUIET, a.state());
        assertTrue(a.disturbanceDb() < SignalActivity.QUIET_DB);
        assertEquals(8, a.sampleCount());
    }

    @Test
    void aJitteryLinkReadsMovement() {
        SignalActivity a = feed(-55, -61, -52, -64, -54, -60, -50, -63);
        assertEquals(SignalActivity.State.MOVEMENT, a.state());
        assertTrue(a.disturbanceIndex() > 0);
        assertEquals(-63, a.latestDbm());
    }

    @Test
    void oldSamplesFallOutOfTheWindow() {
        SignalActivity a = new SignalActivity(Duration.ofSeconds(5), SignalActivity.QUIET_DB);
        for (int i = 0; i < 20; i++) {
            a.add(T0.plusSeconds(i), -55);
        }
        assertTrue(a.sampleCount() <= 6, "only the last ~5 seconds are kept, saw " + a.sampleCount());
        assertEquals(a.sampleCount(), a.series().length);
    }
}
