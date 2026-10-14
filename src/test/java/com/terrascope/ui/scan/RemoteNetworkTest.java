package com.terrascope.ui.scan;

import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.NetworkContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteNetworkTest {

    private static final NetworkContext HOME = new NetworkContext(List.of(
            new LocalInterface("WiFi", "Intel Wi-Fi", "192.168.1.201", 24, null, true, false, true),
            new LocalInterface("NordLynx", "VPN", "169.254.5.254", 16, null, true, false, false),
            new LocalInterface("Ethernet 4", "VirtualBox", "192.168.56.1", 24, null, true, false, false)),
            "192.168.1.1", List.of(), "192.168.1.0/24");

    @Test
    void explainsAPrivateNetworkThisComputerIsNotOn() {
        String text = RemoteNetwork.explain("192.168.68.0/24", HOME).orElseThrow();
        assertTrue(text.contains("192.168.1.201 on WiFi"), text);
        assertTrue(text.contains("192.168.1.1"), text);
    }

    @Test
    void saysNothingForLocalOrPublicTargetsOrWithoutContext() {
        assertTrue(RemoteNetwork.explain("192.168.1.0/24", HOME).isEmpty());
        assertTrue(RemoteNetwork.explain("192.168.1.50", HOME).isEmpty());
        assertTrue(RemoteNetwork.explain("192.168.56.0/24", HOME).isEmpty(), "another adapter's network is local");
        assertTrue(RemoteNetwork.explain("8.8.8.8", HOME).isEmpty());
        assertTrue(RemoteNetwork.explain("192.168.68.0/24", null).isEmpty());
        assertTrue(RemoteNetwork.explain("not a target!!", HOME).isEmpty());
    }
}
