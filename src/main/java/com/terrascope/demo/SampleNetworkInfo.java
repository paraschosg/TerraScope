package com.terrascope.demo;

import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.Neighbor;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.service.NetworkInfoService;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * What "this computer" (desk-pc, 192.168.1.42 on Wi-Fi) knows about the sample network: four
 * adapters, the router as gateway, the Pi-hole as DNS server and an ARP table of the devices it
 * talked to recently. Immutable, thread-safe; nothing blocks.
 */
final class SampleNetworkInfo implements NetworkInfoService {

    /** Devices this computer exchanged packets with lately, and how fresh the ARP entry is. */
    private static final List<String> REACHABLE = List.of("router", "nas", "pi", "printer");
    private static final Set<String> STALE = Set.of("tv", "iphone", "macbook", "hue", "nest", "frontdoor", "esp",
            "sonos", "plug");

    private final List<SampleDevice> devices;

    SampleNetworkInfo(List<SampleDevice> devices) {
        this.devices = List.copyOf(devices);
    }

    @Override
    public NetworkContext context() {
        return new NetworkContext(List.of(
                new LocalInterface(SampleNetwork.WIFI_NAME, SampleNetwork.WIFI_DESCRIPTION, SampleNetwork.THIS_COMPUTER,
                        SampleNetwork.PREFIX_LENGTH, SampleNetwork.THIS_MAC, true, false, true),
                new LocalInterface(SampleNetwork.ETHERNET_NAME, SampleNetwork.ETHERNET_DESCRIPTION, null, -1,
                        SampleNetwork.ETHERNET_MAC, false, false, false),
                new LocalInterface(SampleNetwork.VIRTUAL_NAME, SampleNetwork.VIRTUAL_DESCRIPTION,
                        SampleNetwork.VIRTUAL_ADDRESS, SampleNetwork.VIRTUAL_PREFIX_LENGTH, SampleNetwork.VIRTUAL_MAC, true,
                        false, false),
                new LocalInterface(SampleNetwork.LOOPBACK_NAME, "Software Loopback Interface 1", "127.0.0.1", 8, null,
                        true, true, false)),
                SampleNetwork.GATEWAY, List.of(SampleNetwork.PI, SampleNetwork.GATEWAY), SampleNetwork.SUBNET);
    }

    @Override
    public List<Neighbor> neighbors() {
        List<Neighbor> neighbors = new ArrayList<>();
        for (SampleDevice device : devices) {
            if (device.ipv6() || !device.presentAt(0)) {
                continue;
            }
            String state = REACHABLE.contains(device.key()) ? "REACHABLE" : STALE.contains(device.key()) ? "STALE" : null;
            if (state != null) {
                neighbors.add(new Neighbor(device.address(), device.mac(), state, SampleNetwork.WIFI_NAME));
            }
        }
        neighbors.add(new Neighbor("192.168.1.255", Mac.BROADCAST, "PERMANENT", SampleNetwork.WIFI_NAME));
        neighbors.add(new Neighbor("224.0.0.22", "01:00:5E:00:00:16", "PERMANENT", SampleNetwork.WIFI_NAME));
        neighbors.add(new Neighbor("224.0.0.251", "01:00:5E:00:00:FB", "PERMANENT", SampleNetwork.WIFI_NAME));
        neighbors.add(new Neighbor("239.255.255.250", "01:00:5E:7F:FF:FA", "PERMANENT", SampleNetwork.WIFI_NAME));
        neighbors.add(new Neighbor("172.27.111.255", Mac.BROADCAST, "PERMANENT", SampleNetwork.VIRTUAL_NAME));
        return neighbors;
    }

    @Override
    public Optional<String> vendorOf(String mac) {
        return VendorCatalog.vendorOf(mac);
    }

    @Override
    public Optional<String> serviceName(int port, TransportProtocol protocol) {
        return ServiceCatalog.name(port, protocol);
    }
}
