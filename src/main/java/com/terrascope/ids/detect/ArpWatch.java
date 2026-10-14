package com.terrascope.ids.detect;

import com.terrascope.ids.packet.Packet;
import com.terrascope.model.ids.IdsAlert.Severity;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * ARP spoofing: an address whose hardware (MAC) address suddenly changes, above all the router's,
 * is the classic sign of someone putting themselves between devices and the internet. Also a single
 * device claiming many addresses at once.
 */
public final class ArpWatch implements Watcher {

    public static final long SID_MOVED = 9_000_001;
    public static final long SID_MANY = 9_000_002;
    static final long REMEMBER_NANOS = 3_600L * 1_000_000_000L;
    static final long MANY_WINDOW_NANOS = 60L * 1_000_000_000L;
    static final int MANY = 5;

    private record Seen(String mac, long nanos) {
    }

    private final Map<String, Seen> byAddress = bounded(20_000);
    private final Map<String, Deque<Object[]>> claims = bounded(5_000);

    @Override
    public String id() {
        return "arp-spoofing";
    }

    @Override
    public String name() {
        return "ARP spoofing";
    }

    @Override
    public String description() {
        return "Warns when an address on your network suddenly answers from a different device (above all your "
                + "router), or one device claims many addresses: how someone puts themselves in the middle of your traffic.";
    }

    @Override
    public void inspect(Packet p, Context context, Sink sink) {
        if (!p.arp() || p.arpSenderIp == null || p.arpSenderIp.equals("0.0.0.0")
                || p.arpSenderMac.equals("00:00:00:00:00:00")) {
            return;
        }
        boolean claim = p.arpOperation == 2 || p.arpSenderIp.equals(p.arpTargetIp);
        if (!claim) {
            return;
        }
        Seen before = byAddress.get(p.arpSenderIp);
        if (before != null && !before.mac().equals(p.arpSenderMac) && p.timeNanos - before.nanos() < REMEMBER_NANOS) {
            boolean router = p.arpSenderIp.equals(context.gateway());
            sink.raise(new Finding(id(), SID_MOVED, p.arpSenderIp,
                    router ? "Your router's address now answers from a different device (possible ARP spoofing)"
                            : "An address now answers from a different device (possible ARP spoofing)",
                    "Network attack", router ? Severity.HIGH : Severity.MEDIUM, "ARP", p.arpSenderIp, -1, "", -1,
                    p.timeNanos,
                    p.arpSenderIp + " was at " + before.mac() + ", now claims to be at " + p.arpSenderMac + ".",
                    "An ARP " + (p.arpOperation == 2 ? "reply" : "announcement") + " gave a new hardware address for an "
                            + "address seen at another one within the last hour.",
                    router ? "If you did not just replace your router, a device on your network may be intercepting traffic. "
                            + "Find which device has " + p.arpSenderMac + " (History & Devices) and unplug it."
                            : "Harmless when a device was replaced or got a new address; otherwise find the device with "
                            + p.arpSenderMac + "."));
        }
        byAddress.put(p.arpSenderIp, new Seen(p.arpSenderMac, p.timeNanos));

        Deque<Object[]> recent = claims.computeIfAbsent(p.arpSenderMac, k -> new ArrayDeque<>());
        recent.add(new Object[]{p.arpSenderIp, p.timeNanos});
        while (!recent.isEmpty() && p.timeNanos - (long) recent.peekFirst()[1] > MANY_WINDOW_NANOS) {
            recent.pollFirst();
        }
        Set<Object> addresses = new HashSet<>();
        recent.forEach(c -> addresses.add(c[0]));
        if (addresses.size() >= MANY && !context.local(p.arpSenderIp)) {
            sink.raise(new Finding(id(), SID_MANY, p.arpSenderMac, "One device claims many addresses",
                    "Network attack", Severity.MEDIUM, "ARP", p.arpSenderIp, -1, "", -1, p.timeNanos,
                    p.arpSenderMac + " claimed " + addresses.size() + " addresses within a minute.",
                    "ARP replies from one hardware address for " + MANY + " or more addresses in 60 seconds.",
                    "Routers and some virtual machines do this legitimately; anything else may be spoofing. "
                            + "Find the device with " + p.arpSenderMac + "."));
            recent.clear();
        }
    }

    static <V> Map<String, V> bounded(int max) {
        return new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
                return size() > max;
            }
        };
    }
}
