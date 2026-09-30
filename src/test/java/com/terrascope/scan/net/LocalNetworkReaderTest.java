package com.terrascope.scan.net;

import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.scan.Fixtures;
import com.terrascope.scan.net.LocalNetworkReader.Adapter;
import com.terrascope.scan.net.LocalNetworkReader.DefaultRoute;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalNetworkReaderTest {

    private static Adapter nic(int index, String ip, int prefix, boolean up, boolean virtual) {
        return new Adapter(index, "eth" + index,
                virtual ? "Hyper-V Virtual Ethernet Adapter" : "Realtek PCIe GbE Family Controller",
                "02:00:5E:10:00:0" + (index % 10), ip, prefix, up, false, virtual);
    }

    private static List<DefaultRoute> routePrint(String fixture) {
        return LocalNetworkReader.parseRoutePrint(Fixtures.text("fixtures/" + fixture, StandardCharsets.ISO_8859_1));
    }

    @Test
    void realRoutePrint() {
        List<DefaultRoute> routes = routePrint("route-print-4-en-US.txt");
        assertEquals(1, routes.size());
        assertEquals("192.168.1.1", routes.getFirst().gateway());
        assertEquals("192.168.1.146", routes.getFirst().adapterAddress());
        assertEquals(25, routes.getFirst().metric());
    }

    @Test
    void germanRoutePrintWithTwoDefaultRoutesAndPersistentRoutes() {
        List<DefaultRoute> routes = routePrint("route-print-4-de-DE-SYNTHETIC.txt");
        assertEquals(2, routes.size(), "the four-column persistent routes must not be read as active routes");
        assertEquals("198.51.100.1", routes.get(0).gateway(), "lowest metric first");
        assertEquals(20, routes.get(0).metric());
        assertEquals("192.0.2.1", routes.get(1).gateway());
    }

    @Test
    void routePrintWithoutDefaultRoute() {
        assertTrue(LocalNetworkReader.parseRoutePrint("").isEmpty());
        assertTrue(LocalNetworkReader.parseRoutePrint(
                "        127.0.0.0        255.0.0.0         On-link         127.0.0.1    331\n").isEmpty());
        assertTrue(LocalNetworkReader.parseRoutePrint(
                        "          0.0.0.0          0.0.0.0         On-link       10.8.0.2     25\n").isEmpty(),
                "an on-link default route (VPN) has no gateway");
    }

    @Test
    void suggestionFollowsTheDefaultRoute() {
        List<Adapter> adapters = List.of(nic(52, "172.30.224.1", 20, true, true), nic(7, "192.168.1.146", 24, true, false));
        List<DefaultRoute> routes = List.of(new DefaultRoute("192.168.1.1", "192.168.1.146", 25));
        assertEquals(Optional.of("192.168.1.0/24"), LocalNetworkReader.suggestTarget(adapters, routes));
        assertEquals(7, LocalNetworkReader.routedAdapter(adapters, routes).orElseThrow().index());
    }

    @Test
    void largeNetworksAreNarrowedToTheSurrounding24() {
        assertEquals(Optional.of("10.20.30.0/24"), LocalNetworkReader.suggestTarget(
                List.of(nic(7, "10.20.30.40", 8, true, false)),
                List.of(new DefaultRoute("10.0.0.1", "10.20.30.40", 25))));
        assertEquals(Optional.of("172.16.4.0/22"), LocalNetworkReader.suggestTarget(
                        List.of(nic(7, "172.16.5.9", 22, true, false)),
                        List.of(new DefaultRoute("172.16.4.1", "172.16.5.9", 25))),
                "a /22 (1022 hosts) is suggested as it is");
    }

    @Test
    void publicAddressesAreNeverSuggested() {
        assertEquals(Optional.empty(), LocalNetworkReader.suggestTarget(
                List.of(nic(7, "203.0.113.20", 24, true, false)),
                List.of(new DefaultRoute("203.0.113.1", "203.0.113.20", 25))));
    }

    @Test
    void carrierGradeNatIsSuggestedLikePrivateSpace() {
        assertEquals(Optional.of("100.64.3.0/24"), LocalNetworkReader.suggestTarget(
                List.of(nic(7, "100.64.3.9", 10, true, false)),
                List.of(new DefaultRoute("100.64.0.1", "100.64.3.9", 25))));
    }

    @Test
    void withoutDefaultRouteAPhysicalPrivateNetworkWins() {
        List<Adapter> adapters = List.of(
                nic(3, "169.254.61.233", 16, true, false),
                nic(52, "172.30.224.1", 20, true, true),
                nic(7, "192.168.1.146", 24, true, false),
                nic(8, "192.168.7.1", 24, false, false));
        assertEquals(Optional.of("192.168.1.0/24"), LocalNetworkReader.suggestTarget(adapters, List.of()));
        assertEquals(Optional.of("172.30.224.0/24"),
                LocalNetworkReader.suggestTarget(List.of(nic(52, "172.30.224.1", 20, true, true)), List.of()),
                "a virtual network is better than nothing, narrowed to /24");
    }

    @Test
    void nothingUsable() {
        assertEquals(Optional.empty(),
                LocalNetworkReader.suggestTarget(List.of(nic(3, "169.254.61.233", 16, true, false)), List.of()));
        assertEquals(Optional.empty(), LocalNetworkReader.suggestTarget(List.of(), List.of()));
    }

    @Test
    void pointToPointSizedNetworks() {
        assertEquals(Optional.of("10.8.0.2/31"), LocalNetworkReader.suggestTarget(
                List.of(nic(7, "10.8.0.2", 31, true, false)), List.of(new DefaultRoute("10.8.0.3", "10.8.0.2", 5))));
    }

    @Test
    void virtualAdapterNames() {
        assertTrue(LocalNetworkReader.looksVirtual("Hyper-V Virtual Ethernet Adapter"));
        assertTrue(LocalNetworkReader.looksVirtual("VirtualBox Host-Only Ethernet Adapter"));
        assertTrue(LocalNetworkReader.looksVirtual("WireGuard Tunnel"));
        assertTrue(LocalNetworkReader.looksVirtual("Bluetooth Device (Personal Area Network)"));
        assertFalse(LocalNetworkReader.looksVirtual("Realtek PCIe GbE Family Controller"));
        assertFalse(LocalNetworkReader.looksVirtual("Qualcomm QCA9377 802.11ac Wireless Adapter"));
    }

    @Test
    void dnsUrlsOfTheJdkProvider() {
        assertEquals(List.of("192.168.1.1", "fe80::1", "192.0.2.53"),
                LocalNetworkReader.parseDnsUrls("dns://192.168.1.1 dns://[fe80::1]:53/x dns://192.0.2.53:53"));
        assertEquals(List.of("192.168.1.1"), LocalNetworkReader.parseDnsUrls("dns://192.168.1.1 dns://192.168.1.1"));
        assertTrue(LocalNetworkReader.parseDnsUrls("  ").isEmpty());
    }

    @Test
    void snapshotBecomesAContextWithFriendlyNames() {
        LocalNetworkReader.Snapshot snapshot = new LocalNetworkReader.Snapshot(
                List.of(new Adapter(1, "lo", "Software Loopback Interface 1", null, "127.0.0.1", 8, true, true, true),
                        nic(7, "192.168.1.146", 24, true, false)),
                List.of(new DefaultRoute("192.168.1.1", "192.168.1.146", 25)),
                List.of("192.168.1.1"));
        NetworkContext context = snapshot.toContext(Map.of(7, "Wi-Fi"));
        assertEquals("192.168.1.1", context.defaultGateway());
        assertEquals("192.168.1.0/24", context.suggestedTarget());
        assertEquals(List.of("192.168.1.1"), context.dnsServers());
        LocalInterface wifi = context.interfaces().get(1);
        assertEquals("Wi-Fi", wifi.name());
        assertTrue(wifi.carriesDefaultRoute());
        assertEquals("lo", context.interfaces().get(0).name(), "without a friendly name the system name is shown");
        assertFalse(context.interfaces().get(0).carriesDefaultRoute());
        assertEquals(List.of("127.0.0.1", "192.168.1.146"), List.copyOf(snapshot.ownAddresses()));
    }

    @Test
    void emptySnapshot() {
        NetworkContext context = new LocalNetworkReader.Snapshot(List.of(), List.of(), List.of()).toContext(Map.of());
        assertNull(context.defaultGateway());
        assertNull(context.suggestedTarget());
        assertTrue(context.interfaces().isEmpty());
    }

    @Test
    void liveReadDoesNotThrowAndIsConsistent() {
        LocalNetworkReader.Snapshot snapshot = LocalNetworkReader.read();
        assertTrue(snapshot.adapters().stream().anyMatch(Adapter::loopback));
        for (Adapter adapter : snapshot.adapters()) {
            if (adapter.ipv4() != null) {
                assertTrue(adapter.prefixLength() >= 0 && adapter.prefixLength() <= 32, adapter.toString());
            }
        }
        String suggested = snapshot.toContext(Map.of()).suggestedTarget();
        if (suggested != null) {
            assertTrue(suggested.matches("\\d+\\.\\d+\\.\\d+\\.\\d+/\\d+"), suggested);
        }
    }
}
