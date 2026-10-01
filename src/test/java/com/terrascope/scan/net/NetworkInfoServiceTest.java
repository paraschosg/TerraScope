package com.terrascope.scan.net;

import com.terrascope.model.net.Neighbor;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.data.ReferenceData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetworkInfoServiceTest {

    private static final LocalNetworkReader.Snapshot SNAPSHOT = new LocalNetworkReader.Snapshot(
            List.of(new LocalNetworkReader.Adapter(7, "wlan2", "Intel Wi-Fi 6 AX201", "02:00:5E:10:00:07",
                    "192.168.1.146", 24, true, false, false)),
            List.of(new LocalNetworkReader.DefaultRoute("192.168.1.1", "192.168.1.146", 25)),
            List.of("192.168.1.1"));

    @Test
    void contextAndNeighboursCarryWindowsAdapterNames() {
        SystemNetworkInfoService network = new SystemNetworkInfoService(() -> SNAPSHOT,
                () -> List.of(new Neighbor("192.168.1.1", "D8:21:DA:00:00:01", "DYNAMIC", "192.168.1.146"),
                        new Neighbor("192.168.1.9", "D8:21:DA:00:00:09", "DYNAMIC", "10.9.9.9")),
                () -> Map.of(7, "Wi-Fi"), ReferenceData::builtIn, Runnable::run);
        NetworkContext context = network.context();
        assertEquals("192.168.1.1", context.defaultGateway());
        assertEquals("192.168.1.0/24", context.suggestedTarget());
        assertEquals("Wi-Fi", context.interfaces().getFirst().name());
        List<Neighbor> neighbors = network.neighbors();
        assertEquals("Wi-Fi", neighbors.get(0).interfaceName(), "arp's adapter address becomes the adapter name");
        assertEquals(null, neighbors.get(1).interfaceName());
    }

    @Test
    void slowAdapterNamesDoNotHoldUpVendorAndServiceLookups() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        var background = Executors.newVirtualThreadPerTaskExecutor();
        try {
            SystemNetworkInfoService network = new SystemNetworkInfoService(() -> SNAPSHOT, List::of, () -> {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Map.of(7, "Wi-Fi");
            }, ReferenceData::builtIn, background);
            long started = System.nanoTime();
            assertEquals(Optional.of("ssh"), network.serviceName(22, TransportProtocol.TCP));
            assertEquals(Optional.empty(), network.serviceName(70_000, TransportProtocol.TCP));
            assertEquals(Optional.empty(), network.serviceName(22, null));
            assertEquals(Optional.empty(), network.vendorOf("D8:21:DA:00:00:01"), "no vendors without nmap");
            assertTrue((System.nanoTime() - started) / 1_000_000 < 100, "these never block");
            release.countDown();
            assertEquals("Wi-Fi", network.context().interfaces().getFirst().name());
        } finally {
            background.shutdownNow();
        }
    }

    @Test
    void adapterNamesFromPowerShell() {
        assertEquals(Map.of(7, "Wi-Fi", 1, "Loopback Pseudo-Interface 1"), AdapterNames.parse(
                "[{\"ifIndex\":7,\"InterfaceAlias\":\"Wi-Fi\"},{\"ifIndex\":1,\"InterfaceAlias\":\"Loopback Pseudo-Interface 1\"},"
                        + "{\"ifIndex\":7,\"InterfaceAlias\":\"duplicate\"},{\"InterfaceAlias\":\"no index\"}]"));
        assertEquals(Map.of(7, "Wi-Fi"), AdapterNames.parse("{\"ifIndex\":7,\"InterfaceAlias\":\"Wi-Fi\"}"));
        assertEquals(Map.of(), AdapterNames.parse(""));
    }

    @Test
    void liveReadsArePassiveAndDoNotThrow() {
        SystemNetworkInfoService network = SystemNetworkInfoService.ofSystem(ReferenceData::builtIn, Runnable::run);
        NetworkContext context = network.context();
        assertTrue(context.interfaces().stream().anyMatch(adapter -> adapter.loopback()));
        network.neighbors().forEach(neighbor -> assertTrue(neighbor.mac().matches("([0-9A-F]{2}:){5}[0-9A-F]{2}")));
    }
}
