package com.terrascope.model.scan;

/**
 * Something about a host that deserves attention, derived from what the scan observed — never
 * from trying to log in or exploit anything.
 *
 * @param code        stable identifier, e.g. "telnet-open", "tls-expired", "tls-self-signed"
 * @param title       e.g. "Telnet is open"
 * @param detail      what was observed
 * @param hostAddress the host concerned
 * @param port        the port concerned, or null when the finding is about the host
 * @param advice      what the user can do about it
 */
public record Finding(
        Severity severity,
        String code,
        String title,
        String detail,
        String hostAddress,
        Integer port,
        String advice) {
}
