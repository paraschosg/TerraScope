package com.terrascope.data;

import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.WifiSurveyed;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.insights.Period;
import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSecurity;
import com.terrascope.model.wifi.WifiSurvey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Recording of passive Wi-Fi surveys: what is kept, how often, export, delete and the switch. */
class WifiRecordingTest {

    @TempDir
    Path home;

    private TestModule data;

    @BeforeEach
    void open() {
        data = TestModule.open(home);
    }

    @AfterEach
    void close() {
        data.close();
    }

    private WifiSurvey survey(Instant at) {
        WifiAccessPoint home5 = new WifiAccessPoint("02:00:5e:00:00:01", "Maker", 96, -52, WifiBand.GHZ_5, 36, 5180,
                80, "802.11ax", WifiSecurity.WPA3, false, 4, 10, true);
        WifiAccessPoint home24 = new WifiAccessPoint("02:00:5e:00:00:02", "Maker", 80, -60, WifiBand.GHZ_2_4, 6, 2437,
                20, "802.11ax", WifiSecurity.WPA3, false, -1, -1, false);
        WifiAccessPoint cafe = new WifiAccessPoint("02:00:5e:00:00:03", "", 30, -85, WifiBand.GHZ_2_4, 11, 2462,
                20, "802.11n", WifiSecurity.OPEN, false, -1, -1, false);
        WifiAccessPoint hidden = new WifiAccessPoint("02:00:5e:00:00:04", "", 40, -80, WifiBand.GHZ_2_4, 1, 2412,
                20, "802.11n", WifiSecurity.WPA2, false, -1, -1, false);
        return new WifiSurvey(at, "Wi-Fi", List.of(
                new WifiNetwork("Home", false, WifiSecurity.WPA3, List.of(home5, home24)),
                new WifiNetwork("Cafe", false, WifiSecurity.OPEN, List.of(cafe)),
                new WifiNetwork("", true, WifiSecurity.WPA2, List.of(hidden))));
    }

    @Test
    void aSurveyIsStoredWithOnlyNameRadioSignalChannelAndProtection() throws Exception {
        data.registerAndSignIn("alex");
        data.forgetEvents();
        Instant at = data.clock().instant();
        data.publish(new WifiSurveyed(survey(at)));

        long user = data.userId();
        assertEquals(1, data.rows("wifi_surveys", user));
        assertEquals(4, data.rows("wifi_sightings", user));
        assertEquals(List.of("", "Cafe", "Home", "Home"),
                data.column("SELECT ssid FROM wifi_sightings WHERE user_id = ? ORDER BY ssid", user));
        assertEquals(List.of("WPA2", "OPEN", "WPA3", "WPA3"),
                data.column("SELECT security FROM wifi_sightings WHERE user_id = ? ORDER BY ssid", user));
        assertTrue(data.changedKinds().contains(RecordKind.WIFI));
        assertEquals(1, data.history().countWifiSurveys());

        List<ActivityEntry> activity = data.insights().recentActivity(10);
        ActivityEntry line = activity.stream().filter(e -> e.kind() == ActivityKind.WIFI).findFirst().orElseThrow();
        assertEquals("Looked at nearby Wi-Fi: 3 networks", line.title());
        assertEquals("1 on 5 or 6 GHz, 1 with weak protection", line.detail());

        var totals = data.insights().summary(Period.LAST_7_DAYS).totals();
        assertEquals(1, totals.wifiSurveys());
        assertEquals(3, totals.wifiNetworks());
    }

    @Test
    void autoRefreshDoesNotFillTheDatabase() throws Exception {
        data.registerAndSignIn("alex");
        Instant start = data.clock().instant();
        for (int i = 0; i < 6; i++) {
            data.publish(new WifiSurveyed(survey(start.plusSeconds(10L * i))));
        }
        assertEquals(1, data.rows("wifi_surveys", data.userId()), "at most one survey per minute");
        data.publish(new WifiSurveyed(survey(start.plus(Duration.ofMinutes(2)))));
        assertEquals(2, data.rows("wifi_surveys", data.userId()));
        long lines = data.insights().recentActivity(50).stream().filter(e -> e.kind() == ActivityKind.WIFI).count();
        assertEquals(1, lines, "one activity line per sitting");
        data.publish(new WifiSurveyed(survey(start.plus(Duration.ofHours(3)))));
        assertEquals(2, data.insights().recentActivity(50).stream().filter(e -> e.kind() == ActivityKind.WIFI)
                .count());
    }

    @Test
    void theSwitchStopsRecordingAndNobodySignedInRecordsNothing() throws Exception {
        data.publish(new WifiSurveyed(survey(data.clock().instant())));
        assertEquals(0, data.number("SELECT COUNT(*) FROM wifi_surveys"));
        data.registerAndSignIn("alex");
        data.change(b -> b.recordWifi(false));
        assertFalse(data.settings().current().recordWifi());
        data.publish(new WifiSurveyed(survey(data.clock().instant())));
        assertEquals(0, data.rows("wifi_surveys", data.userId()));
    }

    @Test
    void exportIncludesSurveysAndDeleteRemovesThem() throws Exception {
        data.registerAndSignIn("alex");
        data.publish(new WifiSurveyed(survey(data.clock().instant())));
        Path file = data.accounts().exportData(home.resolve("exports"));
        String json = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"wifiSurveys\""));
        assertTrue(json.contains("\"bssid\": \"02:00:5e:00:00:03\""));
        assertTrue(json.contains("\"recordWifi\": true"));
        assertFalse(json.contains("802.11ax"), "only what the switch promises is kept");

        data.accounts().deleteRecordedData(TestModule.password());
        data.settle();
        assertEquals(0, data.rows("wifi_surveys", data.userId()));
        assertEquals(0, data.rows("wifi_sightings", data.userId()));
    }

    @Test
    void theSchemaIsVersionThree() {
        assertEquals(3, Migrations.latestVersion());
        assertEquals(3, data.number("SELECT MAX(version) FROM schema_version"));
    }
}
