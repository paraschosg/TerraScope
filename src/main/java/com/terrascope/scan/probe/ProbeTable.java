package com.terrascope.scan.probe;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which probes to try on a port, and in which order.
 *
 * <p>The port only decides the order, so that the common case needs one connection. What a
 * service is always comes from what it says: a web server on port 22 is reported as http.
 */
public final class ProbeTable {

    /** A way of asking a port what it is. */
    public enum Probe {
        /** Connect and listen: the server speaks first (ssh, ftp, smtp, pop3, imap, mysql, vnc, telnet). */
        BANNER,
        /** Send {@code GET /} in clear text. */
        HTTP,
        /** TLS handshake for inspection, then listen or send {@code GET /} inside the tunnel. */
        TLS
    }

    /** For a port the table does not list: listen first, then HTTP, then TLS. */
    public static final List<Probe> DEFAULT_ORDER = List.of(Probe.BANNER, Probe.HTTP, Probe.TLS);

    private static final List<Probe> SPEAKS_FIRST = List.of(Probe.BANNER, Probe.TLS, Probe.HTTP);
    private static final List<Probe> WEB = List.of(Probe.HTTP, Probe.TLS, Probe.BANNER);
    private static final List<Probe> TLS_FIRST = List.of(Probe.TLS, Probe.HTTP, Probe.BANNER);

    private static final Map<Integer, List<Probe>> BY_PORT = new HashMap<>();

    static {
        for (int port : new int[] {21, 22, 23, 25, 110, 119, 143, 587, 2121, 2222, 2525, 3306, 5900, 5901, 6667}) {
            BY_PORT.put(port, SPEAKS_FIRST);
        }
        for (int port : new int[] {80, 81, 591, 631, 3000, 5000, 5985, 7000, 8000, 8008, 8080, 8081, 8088, 8888,
                9000, 9090, 49152}) {
            BY_PORT.put(port, WEB);
        }
        for (int port : new int[] {443, 465, 563, 636, 853, 989, 990, 992, 993, 995, 1443, 4443, 5986, 6697, 8443,
                8883, 9443, 10443}) {
            BY_PORT.put(port, TLS_FIRST);
        }
    }

    private ProbeTable() {
    }

    public static List<Probe> orderFor(int port) {
        return BY_PORT.getOrDefault(port, DEFAULT_ORDER);
    }

    /**
     * After a TLS handshake: how long to listen for a server that speaks first before sending
     * {@code GET /}. Nothing on the web ports, long on the mail ports, short everywhere else.
     */
    public static int tlsBannerWaitMillis(int port) {
        return switch (port) {
            case 443, 1443, 4443, 5986, 8443, 9443, 10443 -> 0;
            case 465, 563, 636, 989, 990, 992, 993, 995, 6697 -> 1000;
            default -> 300;
        };
    }
}
