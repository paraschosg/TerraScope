package com.terrascope.insights;

import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.capture.Talker;
import com.terrascope.model.insights.NamedCount;
import com.terrascope.model.insights.ProtocolShare;

import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Adds up the traffic of several capture summaries. Sizes are bytes. */
final class TrafficMix {

    private TrafficMix() {
    }

    /** Packets and bytes per protocol family, most packets first; families without traffic are left out. */
    static List<ProtocolShare> byFamily(List<CaptureSummary> captures) {
        Map<ProtocolFamily, Long> packets = new EnumMap<>(ProtocolFamily.class);
        Map<ProtocolFamily, Long> bytes = new EnumMap<>(ProtocolFamily.class);
        for (CaptureSummary capture : captures) {
            add(packets, capture.packetsByProtocol());
            add(bytes, capture.bytesByProtocol());
        }
        return Arrays.stream(ProtocolFamily.values())
                .map(family -> new ProtocolShare(family, packets.getOrDefault(family, 0L),
                        bytes.getOrDefault(family, 0L)))
                .filter(share -> share.packets() > 0 || share.bytes() > 0)
                .sorted(Comparator.comparingLong(ProtocolShare::packets).reversed()
                        .thenComparing(ProtocolShare::family))
                .toList();
    }

    /** Addresses by the bytes they sent and received, most first. */
    static List<NamedCount> topTalkers(List<CaptureSummary> captures, int limit) {
        Map<String, Long> bytes = new HashMap<>();
        for (CaptureSummary capture : captures) {
            for (Talker talker : capture.topTalkers()) {
                bytes.merge(talker.address(), talker.bytes(), Long::sum);
            }
        }
        return bytes.entrySet().stream()
                .map(entry -> new NamedCount(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingLong(NamedCount::count).reversed().thenComparing(NamedCount::name))
                .limit(limit)
                .toList();
    }

    private static void add(Map<ProtocolFamily, Long> sums, Map<ProtocolKind, Long> byProtocol) {
        byProtocol.forEach((kind, amount) -> sums.merge(kind.family(), amount, Long::sum));
    }
}
