package com.terrascope.wifi;

import com.terrascope.core.EventBus;
import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSurvey;
import com.terrascope.service.WirelessService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The real engines on this computer's Wi-Fi adapter. Opt in with {@code -Dterrascope.wifi=true}.
 * Prints counts only, never names or addresses of other people's networks.
 */
@EnabledIfSystemProperty(named = "terrascope.wifi", matches = "true")
class WifiLiveTest {

    @Test
    void theNativeApiAndNetshHearTheNeighbourhood() throws Exception {
        try (EventBus events = new EventBus()) {
            WifiModule nativeOnly = WifiModule.of(events, mac -> Optional.empty(), Clock.systemUTC(),
                    new NativeWifiEngine(WlanApi.load()), new NetshWifiEngine());
            WirelessService service = nativeOnly.wireless();
            System.out.println("availability: " + service.availability().available() + " / "
                    + service.availability().title().replaceAll("Connected to .*", "Connected"));
            WifiSurvey api = WifiModule.of(events, mac -> Optional.empty(), Clock.systemUTC(),
                    new NativeWifiEngine(WlanApi.load()), new NetshWifiEngine()).wireless().survey();
            report("native", api);
            WifiSurvey netsh = WifiModule.of(events, mac -> Optional.empty(), Clock.systemUTC(),
                    null, new NetshWifiEngine()).wireless().survey();
            report("netsh", netsh);
            assertFalse(api.networks().isEmpty(), "the API heard nothing");
            assertTrue(api.networks().stream().allMatch(n -> !n.accessPoints().isEmpty()));
        }
    }

    private static void report(String engine, WifiSurvey survey) {
        Map<String, Integer> security = new TreeMap<>();
        for (WifiNetwork network : survey.networks()) {
            security.merge(network.security().label(), 1, Integer::sum);
        }
        long hidden = survey.networks().stream().filter(WifiNetwork::hidden).count();
        long withLoad = survey.networks().stream().flatMap(n -> n.accessPoints().stream())
                .filter(WifiAccessPoint::advertisesLoad).count();
        long withWidth = survey.networks().stream().flatMap(n -> n.accessPoints().stream())
                .filter(ap -> ap.channelWidthMhz() > 0).count();
        long withStandard = survey.networks().stream().flatMap(n -> n.accessPoints().stream())
                .filter(ap -> !ap.standard().isEmpty()).count();
        System.out.printf("%s: %d networks (%d hidden), %d access points; 2.4 GHz %d, 5 GHz %d, 6 GHz %d; "
                        + "security %s; BSS load %d, width %d, standard %d; connected %s%n",
                engine, survey.networks().size(), hidden, survey.accessPointCount(),
                survey.accessPointsOn(WifiBand.GHZ_2_4), survey.accessPointsOn(WifiBand.GHZ_5),
                survey.accessPointsOn(WifiBand.GHZ_6), security, withLoad, withWidth, withStandard,
                survey.connectedNetwork().isPresent());
    }
}
