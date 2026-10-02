package com.terrascope.data;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.TransportProtocol;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** Port lists as stored: port numbers, ascending, separated by commas; empty text for none. */
final class PortList {

    private PortList() {
    }

    /** The TCP ports the host has open, ascending, each once. */
    static List<Integer> openTcpPorts(Host host) {
        return host.ports().stream()
                .filter(port -> port.state() == PortState.OPEN && port.protocol() == TransportProtocol.TCP)
                .map(port -> port.port())
                .distinct()
                .sorted()
                .toList();
    }

    static String encode(List<Integer> ports) {
        return ports.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    static List<Integer> decode(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        List<Integer> ports = new ArrayList<>();
        for (String part : text.split(",")) {
            ports.add(Integer.valueOf(part));
        }
        return List.copyOf(ports);
    }
}
