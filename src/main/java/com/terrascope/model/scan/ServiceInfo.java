package com.terrascope.model.scan;

import java.util.Map;

/**
 * Result of service detection on one open port.
 *
 * @param name       canonical lower-case service name ("ssh", "http", "https", …) or "unknown"
 * @param product    e.g. "OpenSSH", "nginx"; null when not known
 * @param version    e.g. "9.6p1"; null when not known
 * @param extraInfo  free text ("protocol 2.0"); null when not known
 * @param banner     the first bytes the server sent, sanitised and truncated; null when none
 * @param confidence 0..10 like nmap: 10 = the protocol identified itself, 3 = guessed from the port number
 * @param method     "banner" | "http" | "tls" | "tls+http" | "table" | "nmap-probed" | "nmap-table" | "none"
 * @param tls        TLS details when a handshake succeeded, else null
 * @param attributes extra key/values ("http.status", "http.title", "http.server", …)
 */
public record ServiceInfo(
        String name,
        String product,
        String version,
        String extraInfo,
        String banner,
        int confidence,
        String method,
        TlsInfo tls,
        Map<String, String> attributes) {

    public ServiceInfo {
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    public static ServiceInfo fromTable(String name) {
        return new ServiceInfo(name, null, null, null, null, 3, "table", null, Map.of());
    }

    public static ServiceInfo unknown() {
        return new ServiceInfo("unknown", null, null, null, null, 0, "none", null, Map.of());
    }

    /** "OpenSSH 9.6p1", "nginx", or the service name when nothing more is known. */
    public String describe() {
        if (product == null || product.isBlank()) {
            return name;
        }
        return version == null || version.isBlank() ? product : product + " " + version;
    }
}
