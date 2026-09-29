package com.terrascope.service;

import com.terrascope.model.net.Neighbor;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.scan.TransportProtocol;

import java.util.List;
import java.util.Optional;

/**
 * What this computer knows about its network, read passively from the operating system.
 * Nothing is sent to the network. Thread-safe. Methods may block up to a few seconds.
 */
public interface NetworkInfoService {

    /** Adapters, default gateway, DNS servers and the suggested scan target. Never throws; unknown parts are empty. */
    NetworkContext context();

    /** The operating system's neighbour (ARP) table. Empty when it cannot be read. */
    List<Neighbor> neighbors();

    /** Hardware vendor for a MAC address. Does not block. */
    Optional<String> vendorOf(String mac);

    /** Conventional service name of a port, e.g. 443/tcp → "https". Does not block. */
    Optional<String> serviceName(int port, TransportProtocol protocol);
}
