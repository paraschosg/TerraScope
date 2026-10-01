package com.terrascope.demo;

import com.terrascope.Wiring;
import com.terrascope.core.AppContext;
import com.terrascope.model.insights.Period;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WiringTest {

    @Test
    void demoStartsSignedOut() {
        try (AppContext context = Wiring.demo()) {
            assertTrue(context.demo());
            assertTrue(context.session().isEmpty());
            assertTrue(context.accounts().hasAnyAccount());
            assertEquals(0, context.insights().summary(Period.ALL_TIME).totals().scans());
            assertTrue(context.network().context().suggestedTarget().equals("192.168.1.0/24"));
        }
    }

    @Test
    void demoSignedInIsReadyForScreenshots() {
        try (AppContext context = Wiring.demoSignedIn()) {
            var session = context.session().orElseThrow();
            assertEquals(SampleServices.SAMPLE_USERNAME, session.user().username());
            assertTrue(session.user().authorizedUseAcknowledged());
            assertTrue(context.insights().summary(Period.LAST_30_DAYS).totals().scans() > 10);
            Instant newest = context.history().scans("", 1, 0).getFirst().startedAt();
            assertTrue(Duration.between(newest, SampleTime.REFERENCE).toHours() < 3, "dates are reproducible");
            assertFalse(context.insights().recentActivity(5).isEmpty());
        }
    }

    @Test
    void fromSystemFollowsTheProperty() {
        String before = System.getProperty("terrascope.demo");
        try {
            System.setProperty("terrascope.demo", "true");
            try (AppContext context = Wiring.fromSystem()) {
                assertTrue(context.demo());
            }
            System.setProperty("terrascope.demo", "false");
            assertThrows(UnsupportedOperationException.class, Wiring::fromSystem,
                    "production wiring fails while the engines are stubs");
        } finally {
            if (before == null) {
                System.clearProperty("terrascope.demo");
            } else {
                System.setProperty("terrascope.demo", before);
            }
        }
    }

    @Test
    void closingTheContextStopsTheSimulations() throws Exception {
        AppContext context = Wiring.demoSignedIn();
        var session = context.captures().start(
                com.terrascope.model.capture.CaptureOptions.defaults(SampleNetwork.WIFI_ID, 1_000_000), null);
        Thread.sleep(300);
        context.close();
        Thread.sleep(200);
        assertFalse(session.running());
    }
}
