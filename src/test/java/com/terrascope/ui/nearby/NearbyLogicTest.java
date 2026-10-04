package com.terrascope.ui.nearby;

import com.terrascope.core.EventBus;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSecurity;
import com.terrascope.model.wifi.WifiSurvey;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.Glyph;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The screen's pure parts: the merged list, sorting, unfolding, congestion maths and words. */
class NearbyLogicTest {

    private static final Instant AT = Instant.parse("2026-09-30T08:41:00Z");

    // Model ---------------------------------------------------------------------------------------

    @Test
    void networksNotHeardStayWithTheirLastTimeUntilForgotten() {
        NearbyModel model = new NearbyModel();
        model.accept(survey(AT, net("A", -50, 6), net("B", -70, 1)));
        model.accept(survey(AT.plusSeconds(60), net("A", -52, 6)));
        NearbyModel.Entry b = model.entry("ssid:B").orElseThrow();
        assertFalse(b.heardNow());
        assertEquals(AT, b.lastSeen());
        assertEquals(1, model.heardNow().size());
        model.accept(survey(AT.plus(NearbyModel.FORGET_AFTER).plusSeconds(1), net("A", -52, 6)));
        assertTrue(model.entry("ssid:B").isEmpty());
    }

    @Test
    void rowsSortByEveryColumnAndRadiosFollowTheirNetwork() {
        NearbyModel model = new NearbyModel();
        WifiNetwork twoRadios = new WifiNetwork("Home", false, WifiSecurity.WPA2, List.of(
                ap("02:00:5e:00:00:10", -45, WifiBand.GHZ_5, 36, WifiSecurity.WPA2),
                ap("02:00:5e:00:00:11", -55, WifiBand.GHZ_2_4, 6, WifiSecurity.WPA2)));
        model.accept(survey(AT, twoRadios, net("Zed", -80, 11), net("Alpha", -60, 1)));
        List<NearbyModel.Row> bySignal = model.rows(NearbyModel.SortKey.SIGNAL, false, Set.of());
        assertEquals(List.of("Home", "Alpha", "Zed"), names(bySignal));
        assertEquals(List.of("Alpha", "Home", "Zed"), names(model.rows(NearbyModel.SortKey.NETWORK, true, Set.of())));
        assertEquals(List.of("Zed", "Alpha", "Home"), names(model.rows(NearbyModel.SortKey.SIGNAL, true, Set.of())));
        assertEquals("Alpha", names(model.rows(NearbyModel.SortKey.CHANNEL, true, Set.of())).getFirst());
        assertEquals("Home", names(model.rows(NearbyModel.SortKey.ACCESS_POINTS, false, Set.of())).getFirst());

        List<NearbyModel.Row> open = model.rows(NearbyModel.SortKey.SIGNAL, false, Set.of("ssid:Home"));
        assertEquals(5, open.size());
        assertTrue(open.get(1) instanceof NearbyModel.RadioRow first && !first.last());
        assertTrue(open.get(2) instanceof NearbyModel.RadioRow second && second.last());
        assertTrue(((NearbyModel.NetworkRow) open.getFirst()).expanded());
        for (NearbyModel.SortKey key : NearbyModel.SortKey.values()) {
            assertEquals(3, model.rows(key, true, Set.of()).size(), key.name());
        }
    }

    // Congestion ----------------------------------------------------------------------------------

    @Test
    void twoFourGhzChannelsOverlapUpToFourAway() {
        assertEquals(1.0, ChannelCongestion.overlap24(6, 20, 6));
        assertEquals(0.8, ChannelCongestion.overlap24(6, 20, 7), 1e-9);
        assertEquals(0.2, ChannelCongestion.overlap24(6, 20, 10), 1e-9);
        assertEquals(0.0, ChannelCongestion.overlap24(6, 20, 11));
        assertEquals(0.0, ChannelCongestion.overlap24(1, 20, 6), "1, 6 and 11 do not overlap");
        assertTrue(ChannelCongestion.overlap24(6, 40, 10) > 0.5, "40 MHz spreads further");
        assertEquals(1.0, ChannelCongestion.weight(-40));
        assertEquals(0.2, ChannelCongestion.weight(-95));
    }

    @Test
    void bondedBlocksOnFiveAndSixGhz() {
        assertEquals(List.of(36), ChannelCongestion.block(WifiBand.GHZ_5, 36, 20));
        assertEquals(List.of(36, 40), ChannelCongestion.block(WifiBand.GHZ_5, 40, 40));
        assertEquals(List.of(36, 40, 44, 48), ChannelCongestion.block(WifiBand.GHZ_5, 44, 80));
        assertEquals(List.of(149, 153, 157, 161), ChannelCongestion.block(WifiBand.GHZ_5, 157, 80));
        assertEquals(List.of(100, 104, 108, 112, 116, 120, 124, 128), ChannelCongestion.block(WifiBand.GHZ_5, 112, 160));
        assertEquals(List.of(1, 5, 9, 13), ChannelCongestion.block(WifiBand.GHZ_6, 9, 80));
        assertEquals(List.of(36), ChannelCongestion.block(WifiBand.GHZ_5, 36, 0), "unknown width counts as 20");
    }

    @Test
    void theQuietestOfOneSixElevenIsRecommendedAndYourChannelIsNamed() {
        WifiNetwork mine = new WifiNetwork("Mine", false, WifiSecurity.WPA2, List.of(
                connected(ap("02:00:5e:00:00:01", -45, WifiBand.GHZ_2_4, 6, WifiSecurity.WPA2))));
        List<WifiNetwork> networks = List.of(mine, net("N1", -55, 6), net("N2", -60, 6), net("N3", -65, 1),
                net("N4", -85, 11));
        ChannelCongestion.Picture picture = ChannelCongestion.of(WifiBand.GHZ_2_4, networks);
        assertEquals(11, picture.quietest());
        assertEquals(List.of(6), picture.ownChannels());
        assertEquals(2, picture.sharing());
        assertEquals(13, picture.channels().size());
        assertTrue(picture.channel(6).orElseThrow().own());
        assertEquals(3, picture.channel(6).orElseThrow().networks());
        assertEquals("Your network is on channel 6, shared with 2 other networks. Channel 11 is less crowded; "
                + "you can choose it in your router's Wi-Fi settings.", ChannelCongestion.recommendation(picture));

        ChannelCongestion.Picture alone = ChannelCongestion.of(WifiBand.GHZ_2_4, List.of(net("N4", -85, 11)));
        assertEquals("Channel 1 is the least crowded on 2.4 GHz.", ChannelCongestion.recommendation(alone));
        ChannelCongestion.Picture empty = ChannelCongestion.of(WifiBand.GHZ_6, List.of());
        assertEquals("No networks heard on 6 GHz.", ChannelCongestion.recommendation(empty));
    }

    @Test
    void fiveGhzPrefersChannelsWithoutRadarWhenEquallyQuiet() {
        WifiNetwork mine = new WifiNetwork("Mine", false, WifiSecurity.WPA2, List.of(
                connected(ap("02:00:5e:00:00:01", -45, WifiBand.GHZ_5, 36, WifiSecurity.WPA2))));
        ChannelCongestion.Picture picture = ChannelCongestion.of(WifiBand.GHZ_5, List.of(mine));
        assertEquals(40, picture.quietest());
        assertEquals("Your network is on channel 36, with no other network nearby.",
                ChannelCongestion.recommendation(picture), "no advice to move when nobody shares it");
        ChannelCongestion.Picture alone = ChannelCongestion.of(WifiBand.GHZ_5, List.of(
                connected(net("Mine", -45, 0)), net("Far", -90, 149)));
        assertEquals(40, alone.quietest());
    }

    @Test
    void theSampleNeighbourhoodIsCongestedOnTwoFourGhz() {
        try (EventBus events = new EventBus();
             SampleServices samples = SampleServices.create(SampleTime.manual(SampleTime.REFERENCE), events)) {
            WifiSurvey survey = samples.wireless().current();
            assertTrue(survey.networks().size() >= 10);
            assertEquals(1, survey.networks().stream().filter(WifiNetwork::connected).count());
            assertEquals(1, survey.networks().stream().filter(WifiNetwork::hidden).count());
            assertTrue(survey.networks().stream().anyMatch(n -> n.security() == WifiSecurity.OPEN));
            assertTrue(survey.networks().stream().anyMatch(n -> n.security() == WifiSecurity.WEP));
            assertTrue(survey.accessPointsOn(WifiBand.GHZ_5) >= 3);
            ChannelCongestion.Picture picture = ChannelCongestion.of(WifiBand.GHZ_2_4, survey.networks());
            for (int channel : List.of(1, 6, 11)) {
                assertTrue(picture.channel(channel).orElseThrow().networks() >= 2, "channel " + channel);
            }
            assertTrue(picture.ownChannels().contains(6));
            assertTrue(samples.wireless().availability().available());
            samples.signInSampleUser();
            assertEquals(2, samples.history().countWifiSurveys(), "two earlier surveys in the sample history");
        }
    }

    // Words ---------------------------------------------------------------------------------------

    @Test
    void securityChipsHaveShapeAndWord() {
        assertEquals(Glyph.RING, NearbyWords.chipMark(WifiSecurity.OPEN));
        assertEquals(Glyph.TRIANGLE, NearbyWords.chipMark(WifiSecurity.WEP));
        assertEquals(Glyph.HALF_DISC, NearbyWords.chipMark(WifiSecurity.WPA));
        assertEquals(Glyph.DISC, NearbyWords.chipMark(WifiSecurity.WPA3));
        assertEquals(Chip.Variant.DANGER, NearbyWords.chipVariant(WifiSecurity.WEP));
        assertEquals(Chip.Variant.SUCCESS, NearbyWords.chipVariant(WifiSecurity.ENTERPRISE));
        assertEquals("WPA2/WPA3", WifiSecurity.WPA2_WPA3.label());
    }

    @Test
    void wordsForBandsChannelsLoadAndSignal() {
        WifiNetwork twoBands = new WifiNetwork("Home", false, WifiSecurity.WPA2, List.of(
                ap("02:00:5e:00:00:10", -45, WifiBand.GHZ_5, 36, WifiSecurity.WPA2),
                ap("02:00:5e:00:00:11", -55, WifiBand.GHZ_2_4, 6, WifiSecurity.WPA2)));
        assertEquals("2.4 + 5 GHz", NearbyWords.bands(twoBands));
        assertEquals("6, 36", NearbyWords.channels(twoBands));
        WifiAccessPoint loaded = new WifiAccessPoint("02:00:5e:00:00:01", "", 50, -75, WifiBand.GHZ_2_4, 1, 2412, 40,
                "802.11n", WifiSecurity.WPA2, false, 1, 12, false);
        assertEquals("1 device, channel 12 % busy", NearbyWords.load(loaded));
        assertEquals("40 MHz", NearbyWords.width(loaded));
        assertEquals("Excellent", NearbyWords.signalWord(-50));
        assertEquals("Weak", NearbyWords.signalWord(-85));
        assertEquals("1 network, 2 access points", NearbyWords.summary(1, 2));
        assertTrue(NearbyWords.LISTENS_ONLY.contains("does not connect to or probe"));
    }

    // Helpers -------------------------------------------------------------------------------------

    private static List<String> names(List<NearbyModel.Row> rows) {
        return rows.stream().filter(r -> r instanceof NearbyModel.NetworkRow)
                .map(r -> r.entry().network().ssid()).toList();
    }

    static WifiSurvey survey(Instant at, WifiNetwork... networks) {
        return new WifiSurvey(at, "Wi-Fi", List.of(networks));
    }

    static WifiNetwork net(String ssid, int dbm, int channel) {
        WifiBand band = channel > 14 ? WifiBand.GHZ_5 : WifiBand.GHZ_2_4;
        int ch = channel == 0 ? 36 : channel;
        if (channel == 0) {
            band = WifiBand.GHZ_5;
        }
        String bssid = String.format("02:00:5e:00:%02x:%02x", Math.abs(ssid.hashCode()) % 256, ch);
        return new WifiNetwork(ssid, false, WifiSecurity.WPA2, List.of(ap(bssid, dbm, band, ch, WifiSecurity.WPA2)));
    }

    static WifiNetwork connected(WifiNetwork network) {
        return new WifiNetwork(network.ssid(), false, network.security(),
                network.accessPoints().stream().map(NearbyLogicTest::connected).toList());
    }

    static WifiAccessPoint connected(WifiAccessPoint ap) {
        return new WifiAccessPoint(ap.bssid(), ap.vendor(), ap.signalPercent(), ap.signalDbm(), ap.band(), ap.channel(),
                ap.frequencyMhz(), ap.channelWidthMhz(), ap.standard(), ap.security(), ap.tkip(), ap.stations(),
                ap.utilisationPercent(), true);
    }

    static WifiAccessPoint ap(String bssid, int dbm, WifiBand band, int channel, WifiSecurity security) {
        return new WifiAccessPoint(bssid, "", WifiAccessPoint.percentOfDbm(dbm), dbm, band, channel,
                band.frequencyOf(channel), 20, "802.11ax", security, false, -1, -1, false);
    }
}
