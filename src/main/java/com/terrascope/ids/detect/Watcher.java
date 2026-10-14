package com.terrascope.ids.detect;

import com.terrascope.ids.packet.Packet;
import com.terrascope.model.ids.IdsAlert;

import java.util.Set;

/**
 * A behavioural detector: watches packets one by one and raises a {@link Finding} when a pattern
 * across many of them appears. One engine thread calls it; implementations keep bounded state.
 */
public interface Watcher {

    /** Stable id, e.g. "arp-spoofing". */
    String id();

    String name();

    String description();

    void inspect(Packet packet, Context context, Sink sink);

    /** What a watcher knows about this computer. */
    record Context(Set<String> localAddresses, String gateway) {
        public Context {
            localAddresses = Set.copyOf(localAddresses);
            gateway = gateway == null ? "" : gateway;
        }

        public boolean local(String address) {
            return address != null && localAddresses.contains(address);
        }

        /** RFC 1918, link-local, loopback, ULA and multicast: not the internet. */
        public static boolean privateAddress(String address) {
            if (address == null) {
                return false;
            }
            if (address.startsWith("10.") || address.startsWith("192.168.") || address.startsWith("127.")
                    || address.startsWith("169.254.") || address.startsWith("224.") || address.startsWith("239.")
                    || address.equals("255.255.255.255") || address.equals("0.0.0.0")) {
                return true;
            }
            if (address.startsWith("172.")) {
                String[] parts = address.split("\\.");
                if (parts.length == 4) {
                    try {
                        int second = Integer.parseInt(parts[1]);
                        return second >= 16 && second <= 31;
                    } catch (NumberFormatException e) {
                        return false;
                    }
                }
            }
            String lower = address.toLowerCase(java.util.Locale.ROOT);
            return lower.startsWith("fe80:") || lower.startsWith("fc") || lower.startsWith("fd") || lower.startsWith("ff")
                    || lower.equals("::1") || lower.equals("::");
        }
    }

    /** Where watchers send what they found. */
    interface Sink {
        void raise(Finding finding);
    }

    /**
     * What a watcher found.
     *
     * @param sid        9 000 000 and up
     * @param key        what makes two findings "the same" for folding, e.g. the spoofed address
     * @param evidence   what was seen
     * @param how        how the detector decided (shown where a rule's text would be)
     */
    record Finding(String watcher, long sid, String key, String signature, String category, IdsAlert.Severity severity,
                   String protocol, String source, int sourcePort, String destination, int destinationPort,
                   long timeNanos, String evidence, String how, String advice) {
    }
}
