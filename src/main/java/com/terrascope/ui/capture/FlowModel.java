package com.terrascope.ui.capture;

import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.ProtocolKind;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Turns a capture's conversations into a three-column flow diagram: devices on this network → the
 * service used → where the traffic went (a DNS name seen in the capture, grouped by domain, else the
 * device name, else the address). Columns keep their {@link #TOP} biggest nodes; the rest fold into
 * "Other". Sizes are bytes. Pure.
 */
final class FlowModel {

    static final int TOP = 8;
    static final String OTHER = "Other";

    /** A column of the diagram. */
    enum Column { SOURCE, SERVICE, DESTINATION }

    record Node(Column column, String name, long bytes) {
    }

    record Link(Column from, String source, String target, long bytes) {
    }

    /** The diagram: nodes per column (biggest first, "Other" last) and the bands between them. */
    record Flows(List<Node> sources, List<Node> services, List<Node> destinations, List<Link> links, long bytes) {
        Flows {
            sources = List.copyOf(sources);
            services = List.copyOf(services);
            destinations = List.copyOf(destinations);
            links = List.copyOf(links);
        }

        boolean empty() {
            return bytes == 0;
        }
    }

    private FlowModel() {
    }

    /**
     * @param localAddresses this computer's addresses (its side is the source when both ends are private)
     * @param dnsNames       address → name, from DNS answers in the capture
     * @param deviceNames    address → the inventory's name for a device on this network
     * @param serviceName    (port, tcp?) → "HTTPS", or null when unknown
     */
    static Flows build(List<ConversationStat> conversations, Collection<String> localAddresses,
                       Map<String, String> dnsNames, Map<String, String> deviceNames,
                       BiFunction<Integer, Boolean, String> serviceName) {
        Set<String> local = Set.copyOf(localAddresses);
        Map<String, Long> sourceBytes = new HashMap<>();
        Map<String, Long> serviceBytes = new HashMap<>();
        Map<String, Long> destinationBytes = new HashMap<>();
        record Flow(String source, String service, String destination, long bytes) {
        }
        List<Flow> flows = new ArrayList<>();
        long total = 0;
        for (ConversationStat c : conversations) {
            long bytes = c.bytes();
            if (bytes <= 0) {
                continue;
            }
            boolean aLocal = side(c.addressA(), local) && !everyone(c.addressA());
            boolean bLocal = side(c.addressB(), local) && !everyone(c.addressB());
            boolean aIsSource = aLocal && (!bLocal || local.contains(c.addressA()) || !local.contains(c.addressB()));
            if (!aLocal && bLocal) {
                aIsSource = false;
            }
            if (!aLocal && !bLocal) {
                // Neither end is ours: the sender is the source, unless it is no one in particular.
                aIsSource = !everyone(c.addressA());
            }
            String sourceAddress = aIsSource ? c.addressA() : c.addressB();
            String remoteAddress = aIsSource ? c.addressB() : c.addressA();
            if (everyone(sourceAddress) || hardware(c.addressA()) || hardware(c.addressB())) {
                // No device behind it (0.0.0.0 asking everyone), or link-layer traffic without IP.
                continue;
            }
            int serverPort = aIsSource ? c.portB() : c.portA();
            int clientPort = aIsSource ? c.portA() : c.portB();
            if (serverPort > clientPort && clientPort >= 0 && clientPort < 1024) {
                serverPort = clientPort;
            }
            String source = deviceNames.getOrDefault(sourceAddress, sourceAddress);
            String service = service(c.protocol(), serverPort, serviceName);
            String destination = destination(remoteAddress, dnsNames, deviceNames);
            flows.add(new Flow(source, service, destination, bytes));
            sourceBytes.merge(source, bytes, Long::sum);
            serviceBytes.merge(service, bytes, Long::sum);
            destinationBytes.merge(destination, bytes, Long::sum);
            total += bytes;
        }
        Function<String, String> keepSource = top(sourceBytes);
        Function<String, String> keepService = top(serviceBytes);
        Function<String, String> keepDestination = top(destinationBytes);
        Map<String, Long> left = new LinkedHashMap<>();
        Map<String, Long> right = new LinkedHashMap<>();
        Map<String, Long> s1 = new HashMap<>();
        Map<String, Long> s2 = new HashMap<>();
        Map<String, Long> s3 = new HashMap<>();
        for (Flow f : flows) {
            String source = keepSource.apply(f.source());
            String service = keepService.apply(f.service());
            String destination = keepDestination.apply(f.destination());
            left.merge(source + "\u0000" + service, f.bytes(), Long::sum);
            right.merge(service + "\u0000" + destination, f.bytes(), Long::sum);
            s1.merge(source, f.bytes(), Long::sum);
            s2.merge(service, f.bytes(), Long::sum);
            s3.merge(destination, f.bytes(), Long::sum);
        }
        List<Link> links = new ArrayList<>();
        left.forEach((k, v) -> {
            String[] parts = k.split("\u0000", 2);
            links.add(new Link(Column.SOURCE, parts[0], parts[1], v));
        });
        right.forEach((k, v) -> {
            String[] parts = k.split("\u0000", 2);
            links.add(new Link(Column.SERVICE, parts[0], parts[1], v));
        });
        links.sort(Comparator.comparingLong(Link::bytes).reversed());
        return new Flows(nodes(Column.SOURCE, s1), nodes(Column.SERVICE, s2), nodes(Column.DESTINATION, s3), links, total);
    }

    /** A MAC address: a link-layer conversation (ARP), not IP traffic. */
    static boolean hardware(String address) {
        return address != null && address.matches("(?i)([0-9a-f]{2}[:-]){5}[0-9a-f]{2}");
    }

    /** Broadcast, multicast or unspecified: a destination for everyone, never a device. */
    static boolean everyone(String address) {
        if (address == null) {
            return true;
        }
        String a = address.toLowerCase(Locale.ROOT);
        if (a.equals("0.0.0.0") || a.equals("::") || a.equals("255.255.255.255") || a.startsWith("ff")) {
            return true;
        }
        int dot = a.indexOf('.');
        if (dot > 0) {
            try {
                int first = Integer.parseInt(a.substring(0, dot));
                return first >= 224 && first <= 239 || a.endsWith(".255");
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    /** Private, link-local or this computer's own address: the "home" side. */
    static boolean side(String address, Set<String> local) {
        if (address == null) {
            return false;
        }
        if (local.contains(address)) {
            return true;
        }
        String a = address.toLowerCase(Locale.ROOT);
        if (a.startsWith("10.") || a.startsWith("192.168.") || a.startsWith("169.254.") || a.startsWith("127.")
                || a.startsWith("fe80:") || a.startsWith("fc") || a.startsWith("fd")) {
            return true;
        }
        if (a.startsWith("172.")) {
            String[] p = a.split("\\.");
            try {
                int second = Integer.parseInt(p[1]);
                return second >= 16 && second <= 31;
            } catch (RuntimeException e) {
                return false;
            }
        }
        return false;
    }

    static String service(ProtocolKind protocol, int port, BiFunction<Integer, Boolean, String> serviceName) {
        String kind = protocol == null ? "" : protocol.name();
        switch (kind) {
            case "TLS", "HTTP", "DNS", "QUIC", "SSH", "DHCP", "NTP", "ARP", "ICMP", "ICMPV6", "IGMP", "MDNS", "LLMNR",
                 "NBNS", "SSDP" -> {
                return protocol.label();
            }
            default -> {
            }
        }
        boolean tcp = !kind.equals("UDP");
        if (port >= 0) {
            String name = serviceName.apply(port, tcp);
            if (name != null && !name.isBlank()) {
                return name.toUpperCase(Locale.ROOT).length() <= 5 ? name.toUpperCase(Locale.ROOT) : name;
            }
            return (tcp ? "TCP " : "UDP ") + port;
        }
        return protocol == null ? "Other" : protocol.label();
    }

    /** A DNS name grouped by its registered domain ("rr3.sn-x.googlevideo.com" → "googlevideo.com"). */
    static String destination(String address, Map<String, String> dnsNames, Map<String, String> deviceNames) {
        String device = deviceNames.get(address);
        if (device != null) {
            return device;
        }
        String name = dnsNames.get(address);
        if (name != null && !name.isBlank()) {
            return registered(name);
        }
        return address;
    }

    static String registered(String name) {
        String[] labels = name.toLowerCase(Locale.ROOT).split("\\.");
        if (labels.length <= 2) {
            return name.toLowerCase(Locale.ROOT);
        }
        boolean shortSecond = labels[labels.length - 2].length() <= 3 && labels[labels.length - 1].length() == 2;
        int keep = shortSecond ? 3 : 2;
        return String.join(".", java.util.Arrays.copyOfRange(labels, labels.length - keep, labels.length));
    }

    private static Function<String, String> top(Map<String, Long> bytes) {
        List<String> ranked = bytes.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(Map.Entry::getKey).toList();
        Set<String> keep = ranked.size() <= TOP + 1 ? Set.copyOf(ranked) : Set.copyOf(ranked.subList(0, TOP));
        return name -> keep.contains(name) ? name : OTHER;
    }

    private static List<Node> nodes(Column column, Map<String, Long> bytes) {
        List<Node> out = new ArrayList<>();
        bytes.forEach((k, v) -> out.add(new Node(column, k, v)));
        out.sort(Comparator.comparing((Node n) -> n.name().equals(OTHER)).thenComparing(Comparator.comparingLong(Node::bytes).reversed()));
        return out;
    }
}
