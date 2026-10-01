package com.terrascope.scan.builtin;

import java.net.InetAddress;
import java.util.Optional;

/**
 * The two ways the built-in engine asks an address whether somebody is there. Neither needs
 * administrator rights. Thread-safe.
 */
public interface Reachability {

    /** The ports of a TCP ping: web, remote access, file sharing, Apple devices and printers. */
    int[] TCP_PING_PORTS = {80, 443, 22, 445, 139, 3389, 62078, 9100};

    /**
     * An answer from a host.
     *
     * @param reason "echo-reply", or "tcp-response:" and the port that answered
     * @param micros time until the answer
     */
    record Answer(String reason, long micros) {
    }

    /**
     * One ICMP echo request. Blocks in native code for up to the timeout and cannot be
     * interrupted, so callers use a platform thread.
     */
    Optional<Answer> echo(InetAddress address, int timeoutMillis);

    /**
     * Connection attempts to a few ports at once. A refusal proves that the host is there as
     * well as an accepted connection does; the first answer wins and the other attempts end.
     */
    Optional<Answer> tcpPing(InetAddress address, int[] ports, int timeoutMillis) throws InterruptedException;
}
