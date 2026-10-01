package com.terrascope.fx3d.traffic;

import com.terrascope.fx3d.kit.AddressLiteral;
import com.terrascope.model.capture.FlowSample;
import com.terrascope.model.capture.ProtocolFamily;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who talks to whom during a capture, from the flow samples of each tick. This computer is one
 * endpoint called {@link #THIS_COMPUTER}; every other address is a peer. A conversation between
 * two endpoints is a link; a link that stays silent for {@link #SILENCE} leaves, and a peer
 * without links leaves with it. Time comes from the caller, so the model is a function of the
 * samples and the instants they arrived at. Not thread-safe.
 */
public final class TrafficModel {

    /** The endpoint of every address of this computer. */
    public static final String THIS_COMPUTER = "this computer";
    /** A link leaves after this much silence; shares of bytes are measured over the same window. */
    public static final Duration SILENCE = Duration.ofSeconds(10);

    /** Traffic of one link during the last tick: it goes from {@code from} to {@code to}. */
    public record Burst(String from, String to, ProtocolFamily family, long bytes) {
    }

    /** A conversation between two endpoints; {@code one} sorts before {@code other}. */
    public record Link(String one, String other, Instant lastHeard) {
    }

    private final Set<String> localAddresses = new HashSet<>();
    private final Map<String, Link> links = new LinkedHashMap<>();
    private final Map<String, ArrayDeque<Heard>> heardByPeer = new LinkedHashMap<>();
    private final Map<String, Long> bytesByPeer = new LinkedHashMap<>();
    private List<Burst> lastBursts = List.of();

    private record Heard(Instant at, long bytes) {
    }

    /** The addresses drawn as this computer; loopback addresses always count as this computer. */
    public void setLocalAddresses(Collection<String> addresses) {
        localAddresses.clear();
        if (addresses != null) {
            for (String address : addresses) {
                if (address != null && !address.isBlank()) {
                    localAddresses.add(canonical(address));
                }
            }
        }
    }

    /** Forgets all traffic. */
    public void reset() {
        links.clear();
        heardByPeer.clear();
        bytesByPeer.clear();
        lastBursts = List.of();
    }

    /**
     * Takes the samples of one tick and lets silent links leave.
     *
     * @return true when a link or a peer came or went
     */
    public boolean tick(List<FlowSample> flows, Instant now) {
        Set<String> before = new HashSet<>(links.keySet());
        Map<String, BurstBuilder> bursts = new LinkedHashMap<>();
        if (flows != null) {
            for (FlowSample flow : flows) {
                take(flow, now, bursts);
            }
        }
        List<Burst> result = new ArrayList<>(bursts.size());
        for (BurstBuilder builder : bursts.values()) {
            result.add(builder.build());
        }
        lastBursts = List.copyOf(result);
        expire(now);
        return !before.equals(links.keySet());
    }

    /**
     * Lets links leave that were silent for {@link #SILENCE}, and forgets bytes older than that.
     *
     * @return true when a link or a peer went
     */
    public boolean expire(Instant now) {
        Instant oldest = now.minus(SILENCE);
        boolean changed = links.values().removeIf(link -> !link.lastHeard().isAfter(oldest));
        for (var entry : heardByPeer.entrySet()) {
            ArrayDeque<Heard> heard = entry.getValue();
            long bytes = bytesByPeer.getOrDefault(entry.getKey(), 0L);
            while (!heard.isEmpty() && !heard.peekFirst().at().isAfter(oldest)) {
                bytes -= heard.pollFirst().bytes();
            }
            bytesByPeer.put(entry.getKey(), Math.max(0, bytes));
        }
        Set<String> linked = new HashSet<>();
        for (Link link : links.values()) {
            linked.add(link.one());
            linked.add(link.other());
        }
        changed |= heardByPeer.keySet().removeIf(peer -> !linked.contains(peer));
        bytesByPeer.keySet().retainAll(heardByPeer.keySet());
        return changed;
    }

    /** The links there are now, in the order they first appeared. */
    public List<Link> links() {
        return List.copyOf(links.values());
    }

    /** Every peer that has a link, in the order it first appeared. */
    public List<String> peers() {
        return List.copyOf(heardByPeer.keySet());
    }

    /** Bytes to and from this peer within the last {@link #SILENCE}. */
    public long bytesOf(String peer) {
        return bytesByPeer.getOrDefault(peer, 0L);
    }

    /** Bytes of all peers within the last {@link #SILENCE}. */
    public long totalBytes() {
        long total = 0;
        for (long bytes : bytesByPeer.values()) {
            total += bytes;
        }
        return total;
    }

    /** The links that carried traffic in the last tick, one burst per link. */
    public List<Burst> lastBursts() {
        return lastBursts;
    }

    /** True when the address is one of this computer's or a loopback address. */
    public boolean isLocal(String address) {
        String canonical = canonical(address);
        return localAddresses.contains(canonical)
                || AddressLiteral.scope(canonical) == AddressLiteral.Scope.LOOPBACK;
    }

    /** One spelling per address: the canonical form of an IP literal, otherwise the stripped text. */
    public static String canonical(String address) {
        String text = address == null ? "" : address.strip();
        return AddressLiteral.parse(text).map(literal -> literal.getHostAddress()).orElse(text);
    }

    /** One key for a pair of endpoints, whatever the direction. */
    public static String pairKey(String one, String other) {
        return one.compareTo(other) <= 0 ? one + '\n' + other : other + '\n' + one;
    }

    private void take(FlowSample flow, Instant now, Map<String, BurstBuilder> bursts) {
        if (flow == null || flow.source() == null || flow.destination() == null) {
            return;
        }
        String from = endpoint(flow.source());
        String to = endpoint(flow.destination());
        if (from.isEmpty() || to.isEmpty() || from.equals(to)) {
            return;
        }
        long bytes = Math.max(0, flow.bytes());
        ProtocolFamily family = flow.family() == null ? ProtocolFamily.OTHER : flow.family();
        String key = pairKey(from, to);
        String one = from.compareTo(to) <= 0 ? from : to;
        String other = one.equals(from) ? to : from;
        links.put(key, new Link(one, other, now));
        for (String end : List.of(from, to)) {
            if (!end.equals(THIS_COMPUTER)) {
                ArrayDeque<Heard> heard = heardByPeer.computeIfAbsent(end, peer -> new ArrayDeque<>());
                Heard last = heard.peekLast();
                if (last != null && last.at().equals(now)) {
                    heard.pollLast();
                    heard.addLast(new Heard(now, last.bytes() + bytes));
                } else {
                    heard.addLast(new Heard(now, bytes));
                }
                bytesByPeer.merge(end, bytes, Long::sum);
            }
        }
        bursts.computeIfAbsent(key, k -> new BurstBuilder()).add(from, to, family, bytes);
    }

    private String endpoint(String address) {
        String canonical = canonical(address);
        if (canonical.isEmpty()) {
            return "";
        }
        return isLocal(canonical) ? THIS_COMPUTER : canonical;
    }

    private static final class BurstBuilder {
        private final Map<String, Long> bytesByDirection = new LinkedHashMap<>();
        private final Map<String, String[]> ends = new LinkedHashMap<>();
        private final Map<ProtocolFamily, Long> bytesByFamily = new EnumMap<>(ProtocolFamily.class);
        private long bytes;

        void add(String from, String to, ProtocolFamily family, long amount) {
            String direction = from + '\n' + to;
            bytesByDirection.merge(direction, amount, Long::sum);
            ends.putIfAbsent(direction, new String[] {from, to});
            bytesByFamily.merge(family, amount, Long::sum);
            bytes += amount;
        }

        Burst build() {
            String direction = null;
            long most = -1;
            for (var entry : bytesByDirection.entrySet()) {
                if (entry.getValue() > most) {
                    most = entry.getValue();
                    direction = entry.getKey();
                }
            }
            ProtocolFamily family = ProtocolFamily.OTHER;
            long familyMost = -1;
            for (var entry : bytesByFamily.entrySet()) {
                if (entry.getValue() > familyMost) {
                    familyMost = entry.getValue();
                    family = entry.getKey();
                }
            }
            String[] fromTo = ends.get(direction);
            return new Burst(fromTo[0], fromTo[1], family, bytes);
        }
    }
}
