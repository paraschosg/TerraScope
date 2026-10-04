package com.terrascope.wifi;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.WifiSurveyed;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiAdapter;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiFinding;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSecurity;
import com.terrascope.model.wifi.WifiSurvey;
import com.terrascope.service.WirelessException;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WifiEngineTest {

    private static final Instant AT = Instant.parse("2026-09-30T08:41:00Z");

    // Channels and frequencies --------------------------------------------------------------------

    @Test
    void channelsAndFrequenciesOfEveryBand() {
        assertEquals(2412, WifiBand.GHZ_2_4.frequencyOf(1));
        assertEquals(2437, WifiBand.GHZ_2_4.frequencyOf(6));
        assertEquals(2484, WifiBand.GHZ_2_4.frequencyOf(14));
        assertEquals(11, WifiBand.GHZ_2_4.channelOf(2462));
        assertEquals(14, WifiBand.GHZ_2_4.channelOf(2484));
        assertEquals(36, WifiBand.GHZ_5.channelOf(5180));
        assertEquals(165, WifiBand.GHZ_5.channelOf(5825));
        assertEquals(5500, WifiBand.GHZ_5.frequencyOf(100));
        assertEquals(1, WifiBand.GHZ_6.channelOf(5955));
        assertEquals(2, WifiBand.GHZ_6.channelOf(5935));
        assertEquals(233, WifiBand.GHZ_6.channelOf(7115));
        assertEquals(0, WifiBand.GHZ_2_4.channelOf(2413), "not a channel centre");
        assertEquals(WifiBand.GHZ_2_4, WifiBand.ofFrequency(2437).orElseThrow());
        assertEquals(WifiBand.GHZ_5, WifiBand.ofFrequency(5745).orElseThrow());
        assertEquals(WifiBand.GHZ_6, WifiBand.ofFrequency(6115).orElseThrow());
        assertTrue(WifiBand.ofFrequency(900).isEmpty());
        for (WifiBand band : WifiBand.values()) {
            for (int channel = 1; channel <= 233; channel++) {
                int frequency = band.frequencyOf(channel);
                if (frequency > 0) {
                    assertEquals(channel, band.channelOf(frequency), band + " channel " + channel);
                }
            }
        }
    }

    @Test
    void signalPercentAndDbmFollowWindows() {
        assertEquals(-50, WifiAccessPoint.dbmOfPercent(100));
        assertEquals(-100, WifiAccessPoint.dbmOfPercent(0));
        assertEquals(-70, WifiAccessPoint.dbmOfPercent(60));
        assertEquals(60, WifiAccessPoint.percentOfDbm(-70));
        assertEquals(100, WifiAccessPoint.percentOfDbm(-30));
    }

    // Native entries ------------------------------------------------------------------------------

    @Test
    void aWlanBssEntryIsReadAtItsOffsets() {
        try (Arena arena = Arena.ofConfined()) {
            byte[] ies = InformationElementsTest.concat(
                    InformationElementsTest.rsn(new int[] {4}, new int[] {2, 8}),
                    InformationElementsTest.element(11, InformationElementsTest.bytes(5, 0, 64, 0, 0)),
                    InformationElementsTest.element(192, InformationElementsTest.bytes(1, 42, 0)),
                    InformationElementsTest.element(255, InformationElementsTest.bytes(35, 0, 0)));
            MemorySegment entry = arena.allocate(WlanApi.BSS_ENTRY_SIZE + ies.length);
            byte[] ssid = "Home-5G".getBytes(StandardCharsets.UTF_8);
            entry.set(JAVA_INT, 0, ssid.length);
            MemorySegment.copy(ssid, 0, entry, JAVA_BYTE, 4, ssid.length);
            byte[] mac = {0x02, 0x00, 0x5e, 0x00, 0x00, 0x2a};
            MemorySegment.copy(mac, 0, entry, JAVA_BYTE, 40, 6);
            entry.set(JAVA_INT, 52, 10);
            entry.set(JAVA_INT, 56, -61);
            entry.set(JAVA_INT, 60, 78);
            entry.set(JAVA_SHORT, 88, (short) InformationElements.CAPABILITY_PRIVACY);
            entry.set(JAVA_INT, 92, 5_180_000);
            entry.set(JAVA_INT, 352, WlanApi.BSS_ENTRY_SIZE);
            entry.set(JAVA_INT, 356, ies.length);
            MemorySegment.copy(ies, 0, entry, JAVA_BYTE, WlanApi.BSS_ENTRY_SIZE, ies.length);

            Heard heard = NativeWifiEngine.entry(entry, 0, Map.of());
            assertEquals("Home-5G", heard.ssid());
            assertFalse(heard.hidden());
            WifiAccessPoint ap = heard.accessPoint();
            assertEquals("02:00:5e:00:00:2a", ap.bssid());
            assertEquals(-61, ap.signalDbm());
            assertEquals(78, ap.signalPercent());
            assertEquals(WifiBand.GHZ_5, ap.band());
            assertEquals(36, ap.channel());
            assertEquals(80, ap.channelWidthMhz());
            assertEquals("802.11ax", ap.standard());
            assertEquals(WifiSecurity.WPA2_WPA3, ap.security());
            assertEquals(5, ap.stations());
            assertEquals(25, ap.utilisationPercent());

            entry.set(JAVA_INT, 0, 0);
            assertTrue(NativeWifiEngine.entry(entry, 0, Map.of()).hidden());
        }
    }

    @Test
    void ssidBytesAndPhyTypes() {
        assertEquals("Καφενείο", NativeWifiEngine.ssid("Καφενείο".getBytes(StandardCharsets.UTF_8)));
        assertEquals("café", NativeWifiEngine.ssid(new byte[] {'c', 'a', 'f', (byte) 0xE9}));
        assertEquals("802.11ac", NativeWifiEngine.standardOf(8, 0, WifiBand.GHZ_5));
        assertEquals("802.11ax", NativeWifiEngine.standardOf(8, 6, WifiBand.GHZ_5));
        assertEquals("802.11n", NativeWifiEngine.standardOf(0, 4, WifiBand.GHZ_2_4));
        assertEquals(WifiSecurity.WPA2, NativeWifiEngine.securityOfAuth(7));
        assertEquals(WifiSecurity.OPEN, NativeWifiEngine.securityOfAuth(1));
    }

    @Test
    void win32ErrorsBecomeAdvice() {
        assertEquals(WirelessException.Kind.SERVICE_STOPPED, WifiProblems.of(1062, "x").kind());
        assertEquals(WirelessException.Kind.LOCATION_BLOCKED, WifiProblems.of(5, "x").kind());
        assertTrue(WifiProblems.of(5, "x").advice().contains("Privacy & security › Location"));
        assertEquals(WirelessException.Kind.RADIO_OFF, WifiProblems.of(0x80342002, "x").kind());
        assertEquals(WirelessException.Kind.FAILED, WifiProblems.of(87, "reading").kind());
    }

    // Assembling --------------------------------------------------------------------------------

    @Test
    void radiosGroupIntoNetworksWithVendorsAndTheConnectedOne() {
        List<Heard> heard = List.of(
                heard("Home", "02:00:5e:00:00:01", -50, WifiBand.GHZ_5, 36, WifiSecurity.WPA2_WPA3),
                heard("Home", "02:00:5e:00:00:02", -55, WifiBand.GHZ_2_4, 6, WifiSecurity.WPA2),
                heard("Home", "02:00:5e:00:00:02", -58, WifiBand.GHZ_2_4, 6, WifiSecurity.WPA2),
                heard("", "02:00:5e:00:00:03", -70, WifiBand.GHZ_2_4, 1, WifiSecurity.WPA2),
                heard("", "02:00:5e:00:00:04", -72, WifiBand.GHZ_2_4, 11, WifiSecurity.WPA2),
                heard("Cafe", "02:00:5e:00:00:05", -80, WifiBand.GHZ_2_4, 11, WifiSecurity.OPEN));
        WifiSurvey survey = SurveyAssembler.assemble(AT, "Wi-Fi", heard, "02:00:5E:00:00:01", "Home",
                mac -> mac.endsWith("01") ? Optional.of("Ubiquiti") : Optional.empty());
        assertEquals(4, survey.networks().size(), "two hidden radios are two networks");
        WifiNetwork home = survey.networks().getFirst();
        assertEquals("Home", home.ssid());
        assertEquals(2, home.accessPoints().size(), "a repeated radio counts once");
        assertEquals(WifiSecurity.WPA2, home.security(), "the weakest radio decides");
        assertTrue(home.connected());
        assertTrue(home.accessPoints().getFirst().connected());
        assertFalse(home.accessPoints().get(1).connected());
        assertEquals("Ubiquiti", home.strongest().vendor());
        assertEquals(-55, home.accessPoints().get(1).signalDbm(), "the stronger of the repeated readings");
        assertEquals(2, survey.networks().stream().filter(WifiNetwork::hidden).count());
        assertEquals(5, survey.accessPointCount());
    }

    @Test
    void withoutTheBssidTheStrongestRadioOfTheConnectedNameIsMarked() {
        List<Heard> heard = List.of(
                heard("Home", "02:00:5e:00:00:01", -60, WifiBand.GHZ_5, 36, WifiSecurity.WPA2),
                heard("Home", "02:00:5e:00:00:02", -50, WifiBand.GHZ_2_4, 6, WifiSecurity.WPA2));
        WifiSurvey survey = SurveyAssembler.assemble(AT, "Wi-Fi", heard, "", "Home", mac -> Optional.empty());
        WifiNetwork home = survey.networks().getFirst();
        assertEquals(1, home.accessPoints().stream().filter(WifiAccessPoint::connected).count());
        assertTrue(home.strongest().connected());
    }

    @Test
    void findingsForWeakProtectionAreAboutTheNetwork() {
        WifiNetwork open = network("Cafe", WifiSecurity.OPEN, false);
        WifiNetwork wep = network("Old", WifiSecurity.WEP, false);
        WifiNetwork mine = network("Mine", WifiSecurity.WPA, true);
        WifiNetwork fine = network("Fine", WifiSecurity.WPA3, false);
        assertEquals("No password", WifiFinding.of(open).getFirst().title());
        assertEquals(Severity.HIGH, WifiFinding.of(wep).getFirst().severity());
        assertTrue(WifiFinding.of(mine).getFirst().advice().contains("router"), "your own network: how to fix it");
        assertTrue(WifiFinding.of(fine).isEmpty());
        for (WifiNetwork network : List.of(open, wep, mine)) {
            for (WifiFinding finding : WifiFinding.of(network)) {
                String words = (finding.title() + finding.detail() + finding.advice()).toLowerCase();
                assertFalse(words.contains("crack") || words.contains("attack") || words.contains("break into"));
            }
        }
    }

    // The module ----------------------------------------------------------------------------------

    @Test
    void theModuleFallsBackToNetshWhenTheApiFailsAndPublishesTheSurvey() throws Exception {
        try (EventBus events = new EventBus()) {
            List<WifiSurveyed> published = Collections.synchronizedList(new ArrayList<>());
            events.subscribe(WifiSurveyed.class, published::add);
            AtomicInteger fallbackReads = new AtomicInteger();
            WifiEngine failing = new FakeEngine(new WirelessException(WirelessException.Kind.FAILED, "boom", ""));
            WifiEngine netsh = new FakeEngine(null) {
                @Override
                public Reading read(boolean refresh) throws WirelessException {
                    fallbackReads.incrementAndGet();
                    return super.read(refresh);
                }
            };
            WifiModule module = WifiModule.of(events, mac -> Optional.empty(), Clock.fixed(AT, ZoneOffset.UTC),
                    failing, netsh);
            WifiSurvey survey = module.wireless().survey();
            assertEquals(1, fallbackReads.get());
            assertEquals(1, survey.networks().size());
            assertEquals(AT, survey.takenAt());
            events.drain(Duration.ofSeconds(2));
            assertEquals(1, published.size());
            assertTrue(module.wireless().availability().available());
        }
    }

    @Test
    void radioOffAndLocationAreReportedNotHidden() throws Exception {
        try (EventBus events = new EventBus()) {
            WifiEngine off = new FakeEngine(null) {
                @Override
                public List<WifiAdapter> adapters() {
                    return List.of(new WifiAdapter("g", "Wi-Fi", "x", false, false, ""));
                }
            };
            WifiModule module = WifiModule.of(events, mac -> Optional.empty(), Clock.systemUTC(), off, off);
            assertFalse(module.wireless().availability().available());
            assertEquals("Wi-Fi is off", module.wireless().availability().title());

            WifiEngine blocked = new FakeEngine(WifiProblems.locationBlocked());
            WifiModule blockedModule = WifiModule.of(events, mac -> Optional.empty(), Clock.systemUTC(), blocked,
                    new FakeEngine(null));
            WirelessException e = assertThrows(WirelessException.class, () -> blockedModule.wireless().survey());
            assertEquals(WirelessException.Kind.LOCATION_BLOCKED, e.kind(), "not hidden behind the fallback");

            WifiModule none = WifiModule.of(events, mac -> Optional.empty(), Clock.systemUTC(), null,
                    new FakeEngine(null) {
                        @Override
                        public List<WifiAdapter> adapters() {
                            return List.of();
                        }
                    });
            assertEquals("No Wi-Fi adapter", none.wireless().availability().title());
        }
    }

    private static class FakeEngine implements WifiEngine {
        private final WirelessException failure;

        FakeEngine(WirelessException failure) {
            this.failure = failure;
        }

        @Override
        public List<WifiAdapter> adapters() throws WirelessException {
            if (failure != null) {
                throw failure;
            }
            return List.of(new WifiAdapter("g", "Wi-Fi", "Sample", true, false, ""));
        }

        @Override
        public Reading read(boolean refresh) throws WirelessException {
            if (failure != null) {
                throw failure;
            }
            return new Reading(new WifiAdapter("g", "Wi-Fi", "Sample", true, false, ""),
                    List.of(heard("Net", "02:00:5e:00:00:09", -60, WifiBand.GHZ_2_4, 6, WifiSecurity.WPA2)), "", "");
        }
    }

    static Heard heard(String ssid, String bssid, int dbm, WifiBand band, int channel, WifiSecurity security) {
        return new Heard(ssid, ssid.isEmpty(), new WifiAccessPoint(bssid, "", WifiAccessPoint.percentOfDbm(dbm), dbm,
                band, channel, band.frequencyOf(channel), 20, "802.11n", security, false, -1, -1, false));
    }

    static WifiNetwork network(String ssid, WifiSecurity security, boolean connected) {
        return new WifiNetwork(ssid, false, security, List.of(new WifiAccessPoint("02:00:5e:00:00:01", "", 60, -70,
                WifiBand.GHZ_2_4, 6, 2437, 20, "802.11n", security, false, -1, -1, connected)));
    }
}
