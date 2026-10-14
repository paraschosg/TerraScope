package com.terrascope.scan.net;

import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.UpstreamNetwork;
import com.terrascope.scan.spec.Ipv4;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the private networks above this computer's router by tracing the route towards the
 * internet with {@code tracert}: every private hop after the gateway, up to the first public
 * one, is a router of a network this one sits behind. The network is assumed to be the /24
 * around that router, the size almost every home router uses. Carrier (100.64/10) hops belong
 * to the provider and end the search.
 */
public final class UpstreamNetworks {

    private static final Logger LOG = System.getLogger(UpstreamNetworks.class.getName());

    /** A well-known public address the trace heads for; only the first hops are looked at. */
    static final String PROBE_TARGET = "1.1.1.1";
    static final int MAX_HOPS = 4;

    private static final Pattern HOP_LINE = Pattern.compile("^\\s*(\\d{1,2})\\s.*$");
    private static final Pattern IPV4 = Pattern.compile("(?<![\\d.])(\\d{1,3}(?:\\.\\d{1,3}){3})(?![\\d.])");

    private UpstreamNetworks() {
    }

    /** Traces and interprets; empty when tracing fails or there is nothing above the gateway. */
    public static List<UpstreamNetwork> read(String gateway, List<LocalInterface> interfaces) {
        if (gateway == null) {
            return List.of();
        }
        try {
            CommandRunner.Result result = CommandRunner.run(List.of(CommandRunner.system32("tracert.exe"), "-d",
                    "-h", String.valueOf(MAX_HOPS), "-w", "500", PROBE_TARGET), Duration.ofSeconds(20),
                    StandardCharsets.ISO_8859_1);
            return find(parseHops(result.output()), gateway, interfaces);
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.DEBUG, "tracert failed", e);
            return List.of();
        }
    }

    /**
     * The address of each hop in order, null for a hop that did not answer. Only digits and
     * dots are relied on, since the rest of tracert's text is translated.
     */
    static List<String> parseHops(String text) {
        List<String> hops = new ArrayList<>();
        for (String line : text.split("\\R")) {
            Matcher hop = HOP_LINE.matcher(line);
            if (!hop.matches()) {
                continue;
            }
            String address = null;
            Matcher ip = IPV4.matcher(line);
            while (ip.find()) {
                if (Ipv4.isValid(ip.group(1))) {
                    address = ip.group(1);
                }
            }
            hops.add(address);
        }
        return hops;
    }

    /** The upstream networks a trace shows, given this computer's gateway and adapters. */
    static List<UpstreamNetwork> find(List<String> hops, String gateway, List<LocalInterface> interfaces) {
        List<UpstreamNetwork> found = new ArrayList<>();
        if (hops.isEmpty() || !gateway.equals(hops.getFirst())) {
            return found;
        }
        for (String hop : hops.subList(1, hops.size())) {
            if (hop == null) {
                continue;
            }
            long address = Ipv4.parse(hop);
            if (!Ipv4.isPrivate(address)) {
                break;
            }
            long network = address & 0xFFFF_FF00L;
            if (onLocalNetwork(network, interfaces) || found.stream().anyMatch(u -> u.router().equals(hop))) {
                continue;
            }
            found.add(new UpstreamNetwork(hop, Ipv4.format(network) + "/24"));
        }
        return List.copyOf(found);
    }

    private static boolean onLocalNetwork(long network24, List<LocalInterface> interfaces) {
        for (LocalInterface i : interfaces) {
            if (i.ipv4() == null || !Ipv4.isValid(i.ipv4()) || i.prefixLength() <= 0) {
                continue;
            }
            long mask = i.prefixLength() >= 32 ? 0xFFFF_FFFFL : (0xFFFF_FFFFL << (32 - i.prefixLength())) & 0xFFFF_FFFFL;
            long start = Ipv4.parse(i.ipv4()) & mask;
            long end = start | (~mask & 0xFFFF_FFFFL);
            if (network24 <= end && (network24 | 0xFF) >= start) {
                return true;
            }
        }
        return false;
    }
}
