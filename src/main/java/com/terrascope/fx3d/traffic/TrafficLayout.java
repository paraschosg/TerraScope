package com.terrascope.fx3d.traffic;

import com.terrascope.fx3d.kit.AddressLiteral;
import com.terrascope.fx3d.map.MapLink;
import com.terrascope.fx3d.map.MapNode;
import com.terrascope.fx3d.map.MapPicture;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Places the traffic of a capture (docs/DESIGN.md §G, Live capture): this computer in the
 * centre, peers of the local network on ring 1, public peers on ring 2, each at a bearing that
 * follows from its address and stays while the peer stays. A peer's size shows its share of the
 * bytes of the last ten seconds. At most {@value #PEER_CAP} peers are drawn; the quietest ones
 * share one "Other" hub. Not thread-safe.
 */
public final class TrafficLayout {

    public static final int PEER_CAP = 40;
    public static final double PRIVATE_RING = 120;
    public static final double PUBLIC_RING = 220;
    /** Id of the hub of the peers beyond the cap. */
    public static final String OTHER = "other peers";
    /** A link heard within this time counts as active in a still picture. */
    public static final Duration ACTIVE = Duration.ofSeconds(1);

    static final double CENTRE_HEIGHT = 26;
    static final double PEER_LOWEST = 12;
    static final double PEER_HIGHEST = 30;
    private static final double SPACING = 26;
    private static final double MARGIN = 20;
    private static final String OTHER_LABEL = "Other";

    private final Map<String, Double> bearings = new HashMap<>();

    /**
     * @param aliases for every peer in the "Other" hub, {@link #OTHER}
     */
    public record Result(MapPicture picture, Map<String, String> aliases) {

        public Result {
            aliases = Map.copyOf(aliases);
        }

        /** The node shown for an endpoint, or null. */
        public String shownId(String endpoint) {
            if (endpoint == null) {
                return null;
            }
            return picture.has(endpoint) ? endpoint : aliases.get(endpoint);
        }
    }

    /**
     * @param markActive true = links heard within {@link #ACTIVE} are drawn strong and their peers
     *                   carry their rate in the label: the still picture of reduced motion
     */
    public Result layOut(TrafficModel model, Instant now, boolean markActive) {
        List<String> peers = new ArrayList<>(model.peers());
        long total = model.totalBytes();
        List<String> shown = peers;
        List<String> folded = List.of();
        if (peers.size() > PEER_CAP) {
            List<String> ranked = new ArrayList<>(peers);
            ranked.sort(Comparator.comparingLong(model::bytesOf).reversed().thenComparing(peer -> peer));
            shown = ranked.subList(0, PEER_CAP - 1);
            folded = ranked.subList(PEER_CAP - 1, ranked.size());
        }
        Map<String, String> aliases = new HashMap<>();
        for (String peer : folded) {
            aliases.put(peer, OTHER);
        }
        Set<String> placed = new HashSet<>(shown);
        if (!folded.isEmpty()) {
            placed.add(OTHER);
        }
        bearings.keySet().retainAll(placed);

        Set<String> activeEnds = new HashSet<>();
        Map<String, Boolean> linkActive = new LinkedHashMap<>();
        for (TrafficModel.Link link : model.links()) {
            String one = aliases.getOrDefault(link.one(), link.one());
            String other = aliases.getOrDefault(link.other(), link.other());
            if (one.equals(other)) {
                continue;
            }
            boolean active = markActive && !link.lastHeard().isBefore(now.minus(ACTIVE));
            linkActive.merge(MapPicture.pairKey(one, other), active, Boolean::logicalOr);
            if (active) {
                activeEnds.add(one);
                activeEnds.add(other);
            }
        }

        List<MapNode> nodes = new ArrayList<>();
        nodes.add(new MapNode(TrafficModel.THIS_COMPUTER, "You", "", NodeRole.THIS_COMPUTER, NodeStatus.ONLINE,
                0, 0, CENTRE_HEIGHT, MapNode.radiusOf(NodeRole.THIS_COMPUTER, 1), false));
        for (String peer : shown) {
            double ring = ringOf(peer);
            double bearing = bearingOf(peer, ring);
            double share = total > 0 ? model.bytesOf(peer) / (double) total : 0;
            nodes.add(new MapNode(peer, peer, rate(model.bytesOf(peer)), NodeRole.HOST, NodeStatus.ONLINE,
                    ring * Math.cos(bearing), ring * Math.sin(bearing), heightOf(peer), MapNode.hostRadius(share),
                    markActive && activeEnds.contains(peer)));
        }
        if (!folded.isEmpty()) {
            long bytes = 0;
            for (String peer : folded) {
                bytes += model.bytesOf(peer);
            }
            double bearing = bearingOf(OTHER, PUBLIC_RING);
            String detail = folded.size() + " peers, " + rate(bytes);
            nodes.add(new MapNode(OTHER, OTHER_LABEL, detail, NodeRole.GROUP, NodeStatus.ONLINE,
                    PUBLIC_RING * Math.cos(bearing), PUBLIC_RING * Math.sin(bearing), CENTRE_HEIGHT,
                    MapNode.radiusOf(NodeRole.GROUP, 0), markActive && activeEnds.contains(OTHER)));
        }

        List<MapLink> links = new ArrayList<>();
        for (var entry : linkActive.entrySet()) {
            String[] ends = entry.getKey().split("\n", 2);
            links.add(new MapLink(ends[0], ends[1], entry.getValue()));
        }
        MapPicture picture = MapPicture.of(nodes, links, List.of(PRIVATE_RING, PUBLIC_RING), PUBLIC_RING + MARGIN);
        return new Result(picture, aliases);
    }

    /** Ring 1 for this computer's own network, ring 2 for the rest. */
    public static double ringOf(String peer) {
        return AddressLiteral.scope(peer) == AddressLiteral.Scope.PUBLIC ? PUBLIC_RING : PRIVATE_RING;
    }

    /** Bytes of the last ten seconds as a rate, e.g. "12.4 kB/s". */
    public static String rate(long bytesInWindow) {
        double perSecond = bytesInWindow / (double) TrafficModel.SILENCE.toSeconds();
        if (perSecond < 1000) {
            return String.format(Locale.ROOT, "%.0f B/s", perSecond);
        }
        if (perSecond < 1_000_000) {
            return String.format(Locale.ROOT, "%.1f kB/s", perSecond / 1000);
        }
        return String.format(Locale.ROOT, "%.1f MB/s", perSecond / 1_000_000);
    }

    private double bearingOf(String peer, double ring) {
        Double known = bearings.get(peer);
        if (known != null) {
            return known;
        }
        double step = SPACING / ring;
        double preferred = AddressLiteral.stableFraction(peer) * 2 * Math.PI;
        int tries = (int) Math.floor(2 * Math.PI / step);
        double chosen = preferred;
        for (int probe = 0; probe < tries; probe++) {
            double candidate = preferred + probe * step;
            if (isFree(candidate, ring, step)) {
                chosen = candidate;
                break;
            }
        }
        double normalised = chosen % (2 * Math.PI);
        bearings.put(peer, normalised);
        return normalised;
    }

    private boolean isFree(double bearing, double ring, double step) {
        for (var entry : bearings.entrySet()) {
            if (ringOfEntry(entry.getKey()) != ring) {
                continue;
            }
            double apart = Math.abs(Math.IEEEremainder(bearing - entry.getValue(), 2 * Math.PI));
            if (apart < step * 0.999) {
                return false;
            }
        }
        return true;
    }

    private static double ringOfEntry(String peer) {
        return peer.equals(OTHER) ? PUBLIC_RING : ringOf(peer);
    }

    private static double heightOf(String peer) {
        return PEER_LOWEST + (PEER_HIGHEST - PEER_LOWEST) * AddressLiteral.stableFraction(peer + "#height");
    }
}
