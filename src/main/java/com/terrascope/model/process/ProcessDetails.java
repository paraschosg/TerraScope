package com.terrascope.model.process;

import java.util.List;
import java.util.Objects;

/**
 * What the detail panel shows beyond a {@link ProcessInfo}: the executable's version resource and the
 * process's network sockets.
 *
 * @param company     "Google LLC"; empty when unknown
 * @param product     "Google Chrome"; empty when unknown
 * @param version     "129.0.6668.90"; empty when unknown
 * @param connections its TCP connections, listening sockets and bound UDP ports
 */
public record ProcessDetails(String company, String product, String version, List<NetConnection> connections) {

    public ProcessDetails {
        company = Objects.requireNonNullElse(company, "");
        product = Objects.requireNonNullElse(product, "");
        version = Objects.requireNonNullElse(version, "");
        connections = List.copyOf(connections);
    }
}
