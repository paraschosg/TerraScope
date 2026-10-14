package com.terrascope.ui.nearby;

import com.terrascope.dev.FxToolkit;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SignalActivityPaneTest {

    private static final Instant T0 = Instant.parse("2026-09-30T08:41:00Z");

    @Test
    void watchingDrivesTheSamplerAndReadsState() {
        FxToolkit.start();
        AtomicReference<Boolean> lastSignal = new AtomicReference<>();
        SignalActivityPane pane = FxToolkit.call(() -> {
            SignalActivityPane p = new SignalActivityPane();
            p.setOnWatch(lastSignal::set);
            return p;
        });

        assertFalse(FxToolkit.call(pane::watching), "off until asked");
        FxToolkit.run(() -> pane.sample(T0, -55));
        assertEquals(0, FxToolkit.call(() -> pane.activity().sampleCount()), "samples ignored while not watching");

        FxToolkit.run(pane::start);
        assertTrue(FxToolkit.call(pane::watching));
        assertEquals(Boolean.TRUE, lastSignal.get(), "starting tells the view to begin sampling");

        FxToolkit.run(() -> {
            int[] steady = {-55, -56, -55, -55, -56, -55, -55, -56};
            for (int i = 0; i < steady.length; i++) {
                pane.sample(T0.plusSeconds(i), steady[i]);
            }
        });
        assertEquals("Quiet", FxToolkit.call(pane::stateText));

        FxToolkit.run(pane::stop);
        assertFalse(FxToolkit.call(pane::watching));
        assertEquals(Boolean.FALSE, lastSignal.get(), "stopping tells the view to stop sampling");
    }
}
