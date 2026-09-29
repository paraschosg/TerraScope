package com.terrascope.model.scan;

/**
 * A port that differs between two scans of the same host.
 *
 * @param before state in the older scan, or null when the port was not listed
 * @param after  state in the newer scan, or null when the port is no longer listed
 * @param serviceBefore service description in the older scan, or null
 * @param serviceAfter  service description in the newer scan, or null
 */
public record PortChange(
        String hostAddress,
        int port,
        TransportProtocol protocol,
        PortState before,
        PortState after,
        String serviceBefore,
        String serviceAfter) {

    public boolean opened() {
        return after == PortState.OPEN && before != PortState.OPEN;
    }

    public boolean closed() {
        return before == PortState.OPEN && after != PortState.OPEN;
    }
}
