package com.terrascope.model.process;

import java.util.Objects;

/**
 * A TCP connection or listening socket, or a bound UDP port, and the process that owns it.
 *
 * @param protocol      "TCP" or "UDP"
 * @param localAddress  canonical address text; "0.0.0.0" or "::" when it accepts on every network
 * @param localPort     local port
 * @param remoteAddress the other end; empty for listening sockets and UDP
 * @param remotePort    the other end's port; 0 when none
 * @param state         "Listening", "Established", "Time wait" …; "Bound" for UDP
 * @param pid           owning process id
 */
public record NetConnection(String protocol, String localAddress, int localPort, String remoteAddress, int remotePort,
                            String state, long pid) {

    public static final String LISTENING = "Listening";
    public static final String BOUND = "Bound";

    public NetConnection {
        Objects.requireNonNull(protocol, "protocol");
        localAddress = Objects.requireNonNullElse(localAddress, "");
        remoteAddress = Objects.requireNonNullElse(remoteAddress, "");
        state = Objects.requireNonNullElse(state, "");
    }

    /** A TCP listening socket or a bound UDP port: something other computers can reach. */
    public boolean listening() {
        return LISTENING.equals(state) || BOUND.equals(state);
    }

    /** Accepts on every network, not just this computer. */
    public boolean everyNetwork() {
        return localAddress.equals("0.0.0.0") || localAddress.equals("::");
    }

    /** Only this computer can reach it. */
    public boolean loopback() {
        return localAddress.startsWith("127.") || localAddress.equals("::1");
    }
}
