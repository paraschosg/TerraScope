package com.terrascope.capture;

import com.terrascope.capture.store.Packets;
import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.capture.ProtocolFamily;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Adds up the traffic of a live capture by address pair and protocol family between two
 * {@code TrafficTick} events. Used by the session's worker thread only.
 */
final class TrafficTicker {

    /** Flows per tick at most; the largest by bytes are kept. */
    static final int MAX_FLOWS = 500;
    /** Flows tracked between ticks at most; traffic of further pairs waits for the next tick. */
    private static final int MAX_TRACKED = 20_000;

    private record Key(int source, int destination, ProtocolFamily family) {
    }

    private final Map<Key, long[]> flows = new HashMap<>();

    /** Counts the packets {@code [from, to)} of the store. */
    void add(Packets packets, int from, int to) {
        for (int index = from; index < to; index++) {
            int source = packets.source(index);
            int destination = packets.destination(index);
            if (source < 0 || destination < 0) {
                continue;
            }
            Key key = new Key(source, destination, packets.kind(index).family());
            long[] counts = flows.get(key);
            if (counts == null) {
                if (flows.size() >= MAX_TRACKED) {
                    continue;
                }
                counts = new long[2];
                flows.put(key, counts);
            }
            counts[0]++;
            counts[1] += packets.originalLength(index);
        }
    }

    boolean isEmpty() {
        return flows.isEmpty();
    }

    /** The flows since the last call, largest first, and starts counting afresh. */
    List<FlowSample> drain(Packets packets) {
        List<FlowSample> samples = new ArrayList<>(Math.min(flows.size(), MAX_FLOWS));
        flows.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<Key, long[]> entry) -> entry.getValue()[1]).reversed())
                .limit(MAX_FLOWS)
                .forEach(entry -> samples.add(new FlowSample(packets.addressText(entry.getKey().source()),
                        packets.addressText(entry.getKey().destination()), entry.getKey().family(),
                        (int) Math.min(Integer.MAX_VALUE, entry.getValue()[0]), entry.getValue()[1])));
        flows.clear();
        return samples;
    }
}
