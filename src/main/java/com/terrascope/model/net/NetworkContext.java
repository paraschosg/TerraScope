package com.terrascope.model.net;

import java.util.List;

/**
 * What this computer knows about the network it is on.
 *
 * @param defaultGateway  address of the default gateway, or null when offline
 * @param suggestedTarget the local subnet in CIDR form (e.g. "192.168.1.0/24"), or null when it
 *                        cannot be derived or would be unreasonably large
 */
public record NetworkContext(
        List<LocalInterface> interfaces,
        String defaultGateway,
        List<String> dnsServers,
        String suggestedTarget) {

    public NetworkContext {
        interfaces = List.copyOf(interfaces);
        dnsServers = List.copyOf(dnsServers);
    }
}
