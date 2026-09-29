package com.terrascope.model.net;

/**
 * A network adapter of this computer.
 *
 * @param name         friendly name, e.g. "Wi-Fi"
 * @param description  driver description
 * @param ipv4         dotted address, or null when the adapter has none
 * @param prefixLength 0..32; -1 when there is no IPv4 address
 * @param mac          upper case, colon separated, or null
 */
public record LocalInterface(
        String name,
        String description,
        String ipv4,
        int prefixLength,
        String mac,
        boolean up,
        boolean loopback,
        boolean carriesDefaultRoute) {
}
