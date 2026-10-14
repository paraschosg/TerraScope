package com.terrascope.scan.net;

import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.UpstreamNetwork;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpstreamNetworksTest {

    /** tracert on a computer joined to a Deco in router mode behind a Speedport (German Windows). */
    private static final String BEHIND_MESH = """

            Routenverfolgung zu 1.1.1.1 über maximal 4 Hops

              1     3 ms     2 ms     2 ms  192.168.68.1
              2     5 ms     4 ms     4 ms  192.168.1.1
              3     *        *        *     Zeitüberschreitung der Anforderung.
              4    14 ms    13 ms    15 ms  79.128.240.1

            Ablaufverfolgung beendet.
            """;

    private static final List<LocalInterface> DECO_WIFI = List.of(
            new LocalInterface("WiFi", "Intel", "192.168.68.57", 22, null, true, false, true));

    @Test
    void readsHopsWhateverTheLanguage() {
        assertEquals(Arrays.asList("192.168.68.1", "192.168.1.1", null, "79.128.240.1"),
                UpstreamNetworks.parseHops(BEHIND_MESH), "the header's 1.1.1.1 is not a hop");
    }

    @Test
    void privateHopsAfterTheGatewayAreNetworksAbove() {
        assertEquals(List.of(new UpstreamNetwork("192.168.1.1", "192.168.1.0/24")),
                UpstreamNetworks.find(UpstreamNetworks.parseHops(BEHIND_MESH), "192.168.68.1", DECO_WIFI));
    }

    @Test
    void nothingAboveAnOrdinaryRouterOrACarrier() {
        List<LocalInterface> speedport = List.of(
                new LocalInterface("WiFi", "Intel", "192.168.1.201", 24, null, true, false, true));
        assertTrue(UpstreamNetworks.find(Arrays.asList("192.168.1.1", "62.75.1.1"), "192.168.1.1", speedport).isEmpty());
        assertTrue(UpstreamNetworks.find(Arrays.asList("192.168.1.1", "100.64.0.1", "10.0.0.1"), "192.168.1.1",
                speedport).isEmpty(), "carrier-grade NAT belongs to the provider");
        assertTrue(UpstreamNetworks.find(Arrays.asList("10.5.0.1", "192.168.1.1"), "192.168.1.1", speedport).isEmpty(),
                "a trace that does not start at the gateway (a VPN) is not trusted");
    }
}
