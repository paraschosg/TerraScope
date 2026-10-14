package com.terrascope.ui.dashboard;

import com.terrascope.model.ids.IdsAlert;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Finding;
import com.terrascope.model.scan.Severity;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeatherAndHeatmapTest {

    private static final Instant NOW = Instant.parse("2026-09-30T08:41:00Z");

    private static Finding finding(Severity s) {
        return new Finding(s, "x", "Something", "", "192.168.1.5", 23, "");
    }

    private static Device device(Instant firstSeen) {
        return new Device(1, "192.168.1.9", null, null, null, null, "", null, List.of(), firstSeen, firstSeen, 1,
                false, true, true);
    }

    private static IdsAlert alert(IdsAlert.Severity s, Instant at) {
        return new IdsAlert("k" + s + at, IdsAlert.Origin.RULE, 1, "A", "", s, "TCP", "a", 1, "b", 2, at, at, 1, "", "", "");
    }

    @Test
    void calmWhenNothingStandsOut() {
        Weather.Forecast f = Weather.of(List.of(finding(Severity.LOW)), List.of(device(NOW.minus(Duration.ofDays(3)))),
                List.of(alert(IdsAlert.Severity.HIGH, NOW.minus(Duration.ofDays(2)))), NOW);
        assertEquals(Weather.Sky.CALM, f.sky(), "old alerts, old devices and low findings do not count");
        assertEquals(1, f.reasons().size());
    }

    @Test
    void unsettledForMediumThingsAndNewDevices() {
        Weather.Forecast f = Weather.of(List.of(finding(Severity.MEDIUM)), List.of(device(NOW.minusSeconds(3600))),
                List.of(), NOW);
        assertEquals(Weather.Sky.UNSETTLED, f.sky());
        assertEquals(List.of("1 new device in the last day", "1 scan finding worth a look this week"), f.reasons());
    }

    @Test
    void stormyForHighAlertsOrFindings() {
        assertEquals(Weather.Sky.STORMY, Weather.of(List.of(), List.of(),
                List.of(alert(IdsAlert.Severity.HIGH, NOW.minusSeconds(60))), NOW).sky());
        Weather.Forecast f = Weather.of(List.of(finding(Severity.HIGH), finding(Severity.MEDIUM)), List.of(), List.of(), NOW);
        assertEquals(Weather.Sky.STORMY, f.sky());
        assertEquals("1 serious scan finding this week", f.reasons().getFirst(), "most serious first");
        assertTrue(f.reasons().size() <= 3);
    }

    @Test
    void heatmapStepsGrowWithTheCount() {
        assertEquals(0, ActivityHeatmap.step(0, 10));
        assertEquals(1, ActivityHeatmap.step(1, 100), "anything at all is visible");
        assertEquals(ActivityHeatmap.RAMP.size() - 1, ActivityHeatmap.step(10, 10), "the busiest hour is darkest");
        assertTrue(ActivityHeatmap.step(3, 10) < ActivityHeatmap.step(8, 10));
    }

    @Test
    void heatmapBucketsByDayAndHour() {
        com.terrascope.dev.FxToolkit.start();
        ActivityHeatmap map = com.terrascope.dev.FxToolkit.call(() -> new ActivityHeatmap(ZoneOffset.UTC));
        List<ActivityEntry> entries = List.of(
                new ActivityEntry(1, NOW, ActivityKind.SCAN, "s", "", null),
                new ActivityEntry(2, NOW.plusSeconds(60), ActivityKind.NEW_DEVICE, "d", "", null),
                new ActivityEntry(3, NOW.minus(Duration.ofDays(1)), ActivityKind.CAPTURE, "c", "", null),
                new ActivityEntry(4, NOW.minus(Duration.ofDays(200)), ActivityKind.SCAN, "old", "", null),
                new ActivityEntry(5, NOW, ActivityKind.SETTINGS, "ignored", "", null));
        com.terrascope.dev.FxToolkit.run(() -> map.show(entries, e -> e.kind() != ActivityKind.SETTINGS, NOW));
        assertEquals(3, (int) com.terrascope.dev.FxToolkit.call(map::total), "older than 12 weeks and filtered out are left out");
        assertEquals(2, (int) com.terrascope.dev.FxToolkit.call(() -> map.count(ActivityHeatmap.DAYS - 1, 8)));
        assertEquals(1, (int) com.terrascope.dev.FxToolkit.call(() -> map.count(ActivityHeatmap.DAYS - 2, 8)));
    }
}
