package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

/**
 * The four-byte header of loopback captures (DLT_NULL): the address family in the byte order of
 * the computer that captured, which is little-endian on Windows.
 */
final class Loopback {

    private static final int FAMILY_IPV4 = 2;

    private Loopback() {
    }

    static void scan(Frame frame) {
        Octets bytes = frame.bytes;
        int limit = frame.capturedLength;
        if (!bytes.has(0, 4)) {
            frame.layer(Protocol.LOOPBACK, 0, limit, LayerState.CUT);
            return;
        }
        long family = family(bytes);
        frame.layer(Protocol.LOOPBACK, 0, 4, LayerState.COMPLETE);
        if (family == FAMILY_IPV4) {
            Ipv4.scan(frame, 4, limit);
        } else if (ipv6(family)) {
            Ipv6.scan(frame, 4, limit);
        }
    }

    private static long family(Octets bytes) {
        long family = bytes.u32LittleEndian(0);
        return family > 0xffff ? bytes.u32(0) : family;
    }

    /** IPv6 has a different family number on Windows (23), Linux (10) and the BSDs (24, 28, 30). */
    private static boolean ipv6(long family) {
        return family == 23 || family == 10 || family == 24 || family == 28 || family == 30;
    }

    static PacketLayer describe(Frame frame, int layer) {
        FieldList fields = new FieldList(frame.bytes);
        long family = family(frame.bytes);
        String name = family == FAMILY_IPV4 ? "IPv4" : ipv6(family) ? "IPv6" : "Unknown";
        fields.add("Family", name + " (" + family + ")", 0, 4);
        return Layers.of(frame, layer, frame.bytes.has(0, 4) ? "Family: " + name : "", fields);
    }

    static String info(Frame frame) {
        return frame.bytes.has(0, 4) ? "Loopback, family " + family(frame.bytes) : "Loopback frame";
    }
}
