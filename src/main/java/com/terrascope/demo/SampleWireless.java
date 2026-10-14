package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.WifiSurveyed;
import com.terrascope.model.Availability;
import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiAdapter;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSecurity;
import com.terrascope.model.wifi.WifiSurvey;
import com.terrascope.service.WirelessService;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A believable Wi-Fi neighbourhood around the sample home office: the user's own network on both
 * bands (connected), a handful of neighbours crowding 2.4 GHz channels 1, 6 and 11, a café's open
 * guest network, an old WEP router, a hidden network and a few on 5 GHz. Signals wander by a dB
 * or two with sample time, as real ones do. Nothing is sent anywhere. Thread-safe.
 */
public final class SampleWireless implements WirelessService {

    /** The sample user's own network. */
    public static final String HOME_SSID = "Morgan-Home";

    private record Radio(String ssid, String bssid, String vendor, int dbm, WifiBand band, int channel, int width,
                         String standard, WifiSecurity security, boolean tkip, int stations, int utilisation,
                         boolean connected) {
    }

    private static final List<Radio> RADIOS = List.of(
            new Radio(HOME_SSID, "a0:4f:d4:12:6c:01", "Ubiquiti", -48, WifiBand.GHZ_5, 36, 80, "802.11ax",
                    WifiSecurity.WPA2_WPA3, false, 7, 9, true),
            new Radio(HOME_SSID, "a0:4f:d4:12:6c:00", "Ubiquiti", -52, WifiBand.GHZ_2_4, 6, 20, "802.11ax",
                    WifiSecurity.WPA2_WPA3, false, 3, 41, false),
            new Radio("Vodafone-A1B2", "d4:6e:0e:31:aa:10", "TP-Link", -63, WifiBand.GHZ_2_4, 1, 20, "802.11n",
                    WifiSecurity.WPA2, false, 4, 38, false),
            // A rogue radio advertising the same name with no password: an "evil twin" lure.
            new Radio("Vodafone-A1B2", "de:ad:be:ef:13:37", "Espressif", -58, WifiBand.GHZ_2_4, 1, 20, "802.11n",
                    WifiSecurity.OPEN, false, 0, 71, false),
            new Radio("COSMOTE-58F1", "f8:d1:11:5e:21:7c", "ZTE", -67, WifiBand.GHZ_2_4, 11, 40, "802.11n",
                    WifiSecurity.WPA2, false, -1, -1, false),
            new Radio("COSMOTE-58F1", "f8:d1:11:5e:21:7d", "ZTE", -71, WifiBand.GHZ_5, 44, 80, "802.11ac",
                    WifiSecurity.WPA2, false, -1, -1, false),
            new Radio("NOVA_7731", "3c:a6:2f:09:44:e2", "AVM", -70, WifiBand.GHZ_2_4, 6, 20, "802.11ax",
                    WifiSecurity.WPA2, true, 2, 47, false),
            new Radio("Kafeneio Guest", "00:1d:aa:7b:30:c4", "DrayTek", -74, WifiBand.GHZ_2_4, 11, 20, "802.11n",
                    WifiSecurity.OPEN, false, 6, 52, false),
            new Radio("Papadakis", "00:14:6c:8a:12:9f", "Netgear", -81, WifiBand.GHZ_2_4, 1, 20, "802.11g",
                    WifiSecurity.WEP, false, -1, -1, false),
            new Radio("", "b0:be:76:4d:02:18", "TP-Link", -77, WifiBand.GHZ_2_4, 6, 20, "802.11n",
                    WifiSecurity.WPA2, false, -1, -1, false),
            new Radio("DIRECT-6B-HP LaserJet", "ee:8a:2b:6b:10:01", "HP", -79, WifiBand.GHZ_2_4, 6, 20, "802.11n",
                    WifiSecurity.WPA2, false, -1, -1, false),
            new Radio("Lefkada-5G", "60:32:b1:77:d0:4a", "TP-Link", -69, WifiBand.GHZ_5, 149, 80, "802.11ax",
                    WifiSecurity.WPA3, false, 1, 4, false),
            new Radio("Atelier-Corp", "94:b4:0f:c2:11:30", "Aruba", -83, WifiBand.GHZ_5, 100, 40, "802.11ac",
                    WifiSecurity.ENTERPRISE, false, 12, 18, false));

    private final EventBus events;
    private final SampleTime time;

    SampleWireless(EventBus events, SampleTime time) {
        this.events = Objects.requireNonNull(events);
        this.time = Objects.requireNonNull(time);
    }

    @Override
    public Availability availability() {
        return Availability.ready("Wi-Fi · Connected to " + HOME_SSID);
    }

    @Override
    public List<WifiAdapter> adapters() {
        return List.of(adapter());
    }

    @Override
    public WifiSurvey survey() {
        WifiSurvey survey = current();
        events.publish(new WifiSurveyed(survey));
        return survey;
    }

    /** The survey as it would be heard now, without publishing it. */
    public WifiSurvey current() {
        return surveyAt(time.now());
    }

    @Override
    public java.util.OptionalInt connectedSignalDbm() {
        // A believable, lively series around -50 dBm: slow drift plus a repeating burst of
        // "movement", so the experimental readout has something to show in sample mode.
        long t = time.now().toEpochMilli() / 1000;
        double drift = 2 * Math.sin(t / 19.0);
        boolean moving = (t % 30) < 10;
        double jitter = moving ? 5 * Math.sin(t * 2.3) + 3 * Math.sin(t * 5.1) : 0.6 * Math.sin(t * 1.7);
        return java.util.OptionalInt.of((int) Math.round(-50 + drift + jitter));
    }

    /** The neighbourhood as heard at {@code at}. */
    static WifiSurvey surveyAt(java.time.Instant at) {
        long tick = at.getEpochSecond() / 10;
        List<WifiNetwork> networks = new ArrayList<>();
        List<String> names = RADIOS.stream().map(Radio::ssid).filter(s -> !s.isEmpty()).distinct().toList();
        for (String name : names) {
            List<WifiAccessPoint> aps = RADIOS.stream().filter(r -> r.ssid.equals(name)).map(r -> ap(r, tick))
                    .toList();
            networks.add(new WifiNetwork(name, false,
                    WifiNetwork.weakest(aps.stream().map(WifiAccessPoint::security).toList()), aps));
        }
        RADIOS.stream().filter(r -> r.ssid.isEmpty())
                .forEach(r -> networks.add(new WifiNetwork("", true, r.security, List.of(ap(r, tick)))));
        return new WifiSurvey(at, "Wi-Fi", networks);
    }

    private static WifiAdapter adapter() {
        return new WifiAdapter("sample-wifi", "Wi-Fi", "Intel(R) Wi-Fi 6 AX201 160MHz", true, true, HOME_SSID);
    }

    private static WifiAccessPoint ap(Radio r, long tick) {
        int wobble = Math.floorMod((r.bssid.hashCode() * 31 + Long.hashCode(tick)) * 2654435761L, 5) - 2;
        int dbm = r.dbm + (r.connected ? 0 : wobble);
        return new WifiAccessPoint(r.bssid, r.vendor, WifiAccessPoint.percentOfDbm(dbm), dbm, r.band, r.channel,
                r.band.frequencyOf(r.channel), r.width, r.standard, r.security, r.tkip, r.stations, r.utilisation,
                r.connected);
    }

    /** The activity line of a survey, as the real recorder words it. */
    static String activityTitle(WifiSurvey survey) {
        int count = survey.networks().size();
        return "Looked at nearby Wi-Fi: " + count + (count == 1 ? " network" : " networks");
    }

    static String activityDetail(WifiSurvey survey) {
        long fiveOrSix = survey.networks().stream()
                .filter(n -> n.bands().stream().anyMatch(b -> b != WifiBand.GHZ_2_4)).count();
        long weak = survey.networks().stream().filter(n -> n.security().weak()).count();
        String detail = fiveOrSix + " on 5 or 6 GHz";
        return weak == 0 ? detail : detail + ", " + weak + " with weak protection";
    }
}
