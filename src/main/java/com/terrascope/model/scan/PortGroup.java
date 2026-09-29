package com.terrascope.model.scan;

/**
 * Ports that were probed but are not listed one by one, e.g. 995 closed (conn-refused).
 *
 * @param reason machine-readable reason shared by the group; may be empty
 */
public record PortGroup(TransportProtocol protocol, PortState state, int count, String reason) {
}
