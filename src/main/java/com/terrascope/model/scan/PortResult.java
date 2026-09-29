package com.terrascope.model.scan;

/**
 * @param reason        machine-readable reason: "syn-ack", "conn-refused", "no-response",
 *                      "host-unreach", "net-unreach", "local-error:…", or what nmap reported
 * @param latencyMicros time from the start of the probe to the decision; -1 when unknown
 * @param service       null until service detection ran (or for ports that are not open)
 */
public record PortResult(
        int port,
        TransportProtocol protocol,
        PortState state,
        String reason,
        long latencyMicros,
        ServiceInfo service) {

    public PortResult withService(ServiceInfo detected) {
        return new PortResult(port, protocol, state, reason, latencyMicros, detected);
    }

    /** "443/tcp" */
    public String label() {
        return port + "/" + protocol.label();
    }
}
