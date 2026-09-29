package com.terrascope.model.net;

/**
 * One row of the operating system's neighbour (ARP) table. Read passively; nothing is sent.
 *
 * @param mac       upper case, colon separated
 * @param state     REACHABLE, STALE, PERMANENT, … as reported by Windows
 * @param interfaceName friendly adapter name, or null
 */
public record Neighbor(String address, String mac, String state, String interfaceName) {
}
