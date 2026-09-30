package com.terrascope.fx3d.topology;

import com.terrascope.fx3d.kit.AddressLiteral;
import com.terrascope.fx3d.map.MapLink;
import com.terrascope.fx3d.map.MapNode;
import com.terrascope.fx3d.map.MapPicture;
import com.terrascope.model.topology.NodeRole;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.model.topology.TopoLink;
import com.terrascope.model.topology.TopoNode;
import com.terrascope.model.topology.TopologyGraph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Places the nodes of a {@link TopologyGraph} on the ground (docs/DESIGN.md §G, Topology):
 *
 * <ul>
 *   <li>the first gateway in the centre;</li>
 *   <li>ring 1 (r {@value #FIRST_RING}): this computer, group hubs and further gateways;</li>
 *   <li>hosts on rings 2, 3, 4 (and further rings {@value #RING_STEP} apart when those are full),
 *       {@value #SPACING} apart along the ring, inside the sector of their group; when all hosts
 *       belong to one group they start on ring 1;</li>
 *   <li>a host's place follows from its id, and a host that stays in its group keeps its place
 *       from one graph to the next;</li>
 *   <li>at most {@value #NODE_CAP} nodes: above that, the least important hosts of a group are
 *       folded into its hub, or into an aggregate {@code GROUP} node when the group has none.</li>
 * </ul>
 *
 * Every call to {@link #layOut} remembers where the hosts went. Not thread-safe.
 */
public final class TopologyLayout {

    /** The most nodes a map shows. */
    public static final int NODE_CAP = 600;
    public static final double FIRST_RING = 120;
    /** Radii of the rings drawn on the ground; hosts need rings beyond them only for large maps. */
    public static final List<Double> GROUND_RINGS = List.of(120.0, 220.0, 320.0, 420.0);
    public static final double RING_STEP = 100;
    /** Distance between neighbouring hosts along a ring. */
    public static final double SPACING = 34;
    /** Bearing of this computer on ring 1: left of the gateway in the overview. */
    public static final double YOU_BEARING_DEGREES = 162;
    /** Ids of aggregate nodes start with this. */
    public static final String AGGREGATE_PREFIX = "aggregate:";

    static final double GATEWAY_HEIGHT = 34;
    static final double KEY_HEIGHT = 26;
    static final double HOST_LOWEST = 12;
    static final double HOST_HIGHEST = 44;
    private static final double MARGIN = 20;
    private static final double KEEP_CLEAR = 0.8 * SPACING;
    private static final String OTHER_GROUP_LABEL = "Other hosts";

    private static final Comparator<TopoNode> MOST_IMPORTANT_HOST_FIRST = Comparator
            .comparingInt((TopoNode host) -> statusRank(host.status()))
            .thenComparing(Comparator.comparingDouble(TopoNode::weight).reversed())
            .thenComparing(TopoNode::id);

    private Map<String, Placement> remembered = Map.of();

    /** The result of one layout. */
    public record Result(MapPicture picture, Map<String, String> aliases, int folded) {

        /**
         * @param aliases for every host that was folded, the id of the node that stands for it
         * @param folded  number of hosts that were folded
         */
        public Result {
            aliases = Map.copyOf(aliases);
        }

        /** The id of the node shown for this id: itself, the node it was folded into, or null. */
        public String shownId(String id) {
            if (id == null) {
                return null;
            }
            if (picture.has(id)) {
                return id;
            }
            return aliases.get(id);
        }
    }

    private record Placement(String group, int ring, double x, double z) {
    }

    private record Sector(double from, double to) {
        double middle() {
            return (from + to) / 2;
        }

        boolean holds(double bearing) {
            double span = to - from;
            double offset = normalised(bearing - from);
            return offset <= span;
        }
    }

    public Result layOut(TopologyGraph graph) {
        Objects.requireNonNull(graph, "graph");
        Map<String, TopoNode> unique = new LinkedHashMap<>();
        for (TopoNode node : graph.nodes()) {
            if (node != null && node.id() != null && node.role() != null && node.status() != null) {
                unique.putIfAbsent(node.id(), node);
            }
        }

        List<TopoNode> keys = new ArrayList<>();
        List<TopoNode> hosts = new ArrayList<>();
        for (TopoNode node : unique.values()) {
            (node.role() == NodeRole.HOST ? hosts : keys).add(node);
        }
        keys.sort(Comparator.comparingInt(node -> keyRank(node.role())));
        if (keys.size() > NODE_CAP) {
            keys = new ArrayList<>(keys.subList(0, NODE_CAP));
        }

        Map<String, TopoNode> hubByGroup = new HashMap<>();
        for (TopoNode key : keys) {
            if (key.role() == NodeRole.GROUP && !key.group().isEmpty()) {
                hubByGroup.putIfAbsent(key.group(), key);
            }
        }

        Folding folding = fold(hosts, hubByGroup, NODE_CAP - keys.size());
        List<TopoNode> shownHosts = folding.kept;
        List<Aggregate> aggregates = folding.aggregates;

        Map<String, List<TopoNode>> hostsByGroup = new TreeMap<>();
        for (TopoNode host : shownHosts) {
            hostsByGroup.computeIfAbsent(host.group(), group -> new ArrayList<>()).add(host);
        }
        Set<String> groups = new java.util.TreeSet<>(hostsByGroup.keySet());
        groups.addAll(hubByGroup.keySet());
        for (Aggregate aggregate : aggregates) {
            if (aggregate.group != null) {
                groups.add(aggregate.group);
            }
        }

        boolean youShown = keys.stream().anyMatch(node -> node.role() == NodeRole.THIS_COMPUTER);
        Map<String, Sector> sectors = sectors(groups, hostsByGroup, youShown);
        boolean hostsStartOnFirstRing = hostsByGroup.size() <= 1;

        List<MapNode> placed = new ArrayList<>();
        List<double[]> firstRingTaken = new ArrayList<>();
        placeKeys(keys, aggregates, sectors, folding, placed, firstRingTaken);

        Map<String, Placement> next = new HashMap<>();
        double outermost = 0;
        for (Map.Entry<String, List<TopoNode>> entry : hostsByGroup.entrySet()) {
            Sector sector = sectors.get(entry.getKey());
            outermost = Math.max(outermost, placeHosts(entry.getKey(), entry.getValue(), sector,
                    hostsStartOnFirstRing, firstRingTaken, placed, next));
        }
        remembered = next;

        List<MapLink> links = links(graph.links(), folding.aliases, placed);
        List<Double> rings = new ArrayList<>(GROUND_RINGS);
        for (double ring = GROUND_RINGS.getLast() + RING_STEP; ring <= outermost + 1; ring += RING_STEP) {
            rings.add(ring);
        }
        double extent = Math.max(outermost, ringRadius(2)) + MARGIN;
        return new Result(MapPicture.of(placed, links, rings, extent), folding.aliases, folding.foldedCount);
    }

    /** The radius of ring {@code index}, 1-based. */
    public static double ringRadius(int index) {
        return FIRST_RING + (index - 1) * RING_STEP;
    }

    // ------------------------------------------------------------------------------------------ folding

    private static final class Aggregate {
        final String id;
        final String group;
        final String label;
        int hosts;

        Aggregate(String id, String group, String label) {
            this.id = id;
            this.group = group;
            this.label = label;
        }
    }

    private static final class Folding {
        final List<TopoNode> kept = new ArrayList<>();
        final List<Aggregate> aggregates = new ArrayList<>();
        final Map<String, String> aliases = new HashMap<>();
        final Map<String, Integer> foldedIntoHub = new HashMap<>();
        int foldedCount;
    }

    private static Folding fold(List<TopoNode> hosts, Map<String, TopoNode> hubByGroup, int budget) {
        Folding folding = new Folding();
        if (hosts.size() <= budget) {
            folding.kept.addAll(hosts);
            return folding;
        }
        List<TopoNode> ranked = new ArrayList<>(hosts);
        ranked.sort(MOST_IMPORTANT_HOST_FIRST);
        Set<String> groupsWithoutHub = new HashSet<>();
        for (TopoNode host : ranked) {
            if (!hubByGroup.containsKey(host.group())) {
                groupsWithoutHub.add(host.group());
            }
        }
        int keep = Math.max(0, budget - groupsWithoutHub.size());
        for (int round = 0; round < 16; round++) {
            int needed = aggregatesNeeded(ranked, keep, hubByGroup);
            int more = Math.max(0, budget - needed);
            if (more <= keep) {
                break;
            }
            keep = Math.min(more, ranked.size());
        }
        folding.kept.addAll(ranked.subList(0, Math.min(keep, ranked.size())));

        Map<String, Aggregate> byGroup = new LinkedHashMap<>();
        for (TopoNode host : ranked.subList(folding.kept.size(), ranked.size())) {
            folding.foldedCount++;
            TopoNode hub = hubByGroup.get(host.group());
            if (hub != null) {
                folding.aliases.put(host.id(), hub.id());
                folding.foldedIntoHub.merge(hub.id(), 1, Integer::sum);
                continue;
            }
            Aggregate aggregate = byGroup.computeIfAbsent(host.group(), group -> new Aggregate(
                    AGGREGATE_PREFIX + group, group, group.isEmpty() ? OTHER_GROUP_LABEL : group));
            aggregate.hosts++;
            folding.aliases.put(host.id(), aggregate.id);
        }
        List<Aggregate> aggregates = new ArrayList<>(byGroup.values());
        int room = budget - folding.kept.size();
        if (room <= 0) {
            Set<String> unshown = new HashSet<>();
            aggregates.forEach(gone -> unshown.add(gone.id));
            folding.aliases.values().removeIf(unshown::contains);
            return folding;
        }
        if (aggregates.size() > room) {
            aggregates.sort(Comparator.comparingInt((Aggregate a) -> a.hosts).reversed().thenComparing(a -> a.id));
            Aggregate rest = new Aggregate(AGGREGATE_PREFIX + " rest", null, OTHER_GROUP_LABEL);
            Set<String> merged = new HashSet<>();
            for (Aggregate each : aggregates.subList(room - 1, aggregates.size())) {
                rest.hosts += each.hosts;
                merged.add(each.id);
            }
            folding.aliases.replaceAll((id, target) -> merged.contains(target) ? rest.id : target);
            aggregates = new ArrayList<>(aggregates.subList(0, room - 1));
            aggregates.add(rest);
        }
        folding.aggregates.addAll(aggregates);
        return folding;
    }

    private static int aggregatesNeeded(List<TopoNode> ranked, int keep, Map<String, TopoNode> hubByGroup) {
        Set<String> groups = new HashSet<>();
        for (TopoNode host : ranked.subList(Math.min(keep, ranked.size()), ranked.size())) {
            if (!hubByGroup.containsKey(host.group())) {
                groups.add(host.group());
            }
        }
        return groups.size();
    }

    // ------------------------------------------------------------------------------------------ sectors

    private static Map<String, Sector> sectors(Set<String> groups, Map<String, List<TopoNode>> hostsByGroup,
                                               boolean youShown) {
        Map<String, Sector> sectors = new LinkedHashMap<>();
        if (groups.isEmpty()) {
            return sectors;
        }
        double you = Math.toRadians(YOU_BEARING_DEGREES);
        double gap = youShown ? 2 * Math.asin(SPACING / (2 * FIRST_RING)) : 0;
        double available = 2 * Math.PI - gap;
        double total = 0;
        for (String group : groups) {
            total += Math.max(1, hostsByGroup.getOrDefault(group, List.of()).size());
        }
        double start = you + gap / 2;
        for (String group : groups) {
            double span = available * Math.max(1, hostsByGroup.getOrDefault(group, List.of()).size()) / total;
            sectors.put(group, new Sector(start, start + span));
            start += span;
        }
        return sectors;
    }

    // ------------------------------------------------------------------------------------------ placing

    private static void placeKeys(List<TopoNode> keys, List<Aggregate> aggregates, Map<String, Sector> sectors,
                                  Folding folding, List<MapNode> placed, List<double[]> firstRingTaken) {
        boolean centreTaken = false;
        boolean youPlaced = false;
        List<TopoNode> homeless = new ArrayList<>();
        for (TopoNode key : keys) {
            double radius = MapNode.radiusOf(key.role(), key.weight());
            String detail = detailOf(key, folding.foldedIntoHub.getOrDefault(key.id(), 0));
            switch (key.role()) {
                case GATEWAY -> {
                    if (!centreTaken) {
                        centreTaken = true;
                        placed.add(new MapNode(key.id(), key.label(), detail, key.role(), key.status(),
                                0, 0, GATEWAY_HEIGHT, radius, false));
                    } else {
                        homeless.add(key);
                    }
                }
                case THIS_COMPUTER -> {
                    if (!youPlaced) {
                        youPlaced = true;
                        placeOnFirstRing(key.id(), key.label(), detail, key.role(), key.status(), radius,
                                Math.toRadians(YOU_BEARING_DEGREES), placed, firstRingTaken);
                    } else {
                        homeless.add(key);
                    }
                }
                case GROUP -> {
                    Sector sector = key.group().isEmpty() ? null : sectors.get(key.group());
                    if (sector != null && isFree(sector.middle(), firstRingTaken)) {
                        placeOnFirstRing(key.id(), key.label(), detail, key.role(), key.status(), radius,
                                sector.middle(), placed, firstRingTaken);
                    } else {
                        homeless.add(key);
                    }
                }
                case HOST -> throw new IllegalStateException("hosts are placed by placeHosts");
            }
        }
        for (Aggregate aggregate : aggregates) {
            Sector sector = aggregate.group == null ? null : sectors.get(aggregate.group);
            String detail = aggregate.hosts + (aggregate.hosts == 1 ? " more host" : " more hosts");
            double radius = MapNode.radiusOf(NodeRole.GROUP, 0);
            if (sector != null && isFree(sector.middle(), firstRingTaken)) {
                placeOnFirstRing(aggregate.id, aggregate.label, detail, NodeRole.GROUP, NodeStatus.ONLINE, radius,
                        sector.middle(), placed, firstRingTaken);
            } else {
                double bearing = freeBearing(firstRingTaken);
                placeOnFirstRing(aggregate.id, aggregate.label, detail, NodeRole.GROUP, NodeStatus.ONLINE, radius,
                        bearing, placed, firstRingTaken);
            }
        }
        for (TopoNode key : homeless) {
            double bearing = freeBearing(firstRingTaken);
            placeOnFirstRing(key.id(), key.label(), detailOf(key, folding.foldedIntoHub.getOrDefault(key.id(), 0)),
                    key.role(), key.status(), MapNode.radiusOf(key.role(), key.weight()), bearing, placed,
                    firstRingTaken);
        }
    }

    private static void placeOnFirstRing(String id, String label, String detail, NodeRole role, NodeStatus status,
                                         double radius, double bearing, List<MapNode> placed,
                                         List<double[]> firstRingTaken) {
        double x = FIRST_RING * Math.cos(bearing);
        double z = FIRST_RING * Math.sin(bearing);
        placed.add(new MapNode(id, label, detail, role, status, x, z, KEY_HEIGHT, radius, false));
        firstRingTaken.add(new double[] {x, z});
    }

    private static boolean isFree(double bearing, List<double[]> firstRingTaken) {
        double x = FIRST_RING * Math.cos(bearing);
        double z = FIRST_RING * Math.sin(bearing);
        for (double[] taken : firstRingTaken) {
            if (Math.hypot(taken[0] - x, taken[1] - z) < SPACING) {
                return false;
            }
        }
        return true;
    }

    /** A bearing on ring 1 as far as possible from everything already there. */
    private static double freeBearing(List<double[]> firstRingTaken) {
        double best = Math.toRadians(YOU_BEARING_DEGREES + 180);
        double bestClearance = -1;
        for (int step = 0; step < 72; step++) {
            double bearing = Math.toRadians(YOU_BEARING_DEGREES + 180 + step * 5);
            double x = FIRST_RING * Math.cos(bearing);
            double z = FIRST_RING * Math.sin(bearing);
            double clearance = Double.MAX_VALUE;
            for (double[] taken : firstRingTaken) {
                clearance = Math.min(clearance, Math.hypot(taken[0] - x, taken[1] - z));
            }
            if (clearance > bestClearance + 1e-9) {
                bestClearance = clearance;
                best = bearing;
            }
        }
        return best;
    }

    /** @return the radius of the outermost ring used */
    private double placeHosts(String group, List<TopoNode> hosts, Sector sector, boolean startOnFirstRing,
                              List<double[]> firstRingTaken, List<MapNode> placed, Map<String, Placement> next) {
        List<double[]> slots = new ArrayList<>();
        int firstRing = startOnFirstRing ? 1 : 2;
        int ring = firstRing;
        while (true) {
            double radius = ringRadius(ring);
            double span = sector.to() - sector.from();
            int count = Math.max(1, (int) Math.floor(span * radius / SPACING + 1e-9));
            for (int i = 0; i < count; i++) {
                double bearing = sector.from() + span * (i + 0.5) / count;
                double x = radius * Math.cos(bearing);
                double z = radius * Math.sin(bearing);
                if (ring == 1 && !isClear(x, z, firstRingTaken)) {
                    continue;
                }
                slots.add(new double[] {x, z, ring});
            }
            if (slots.size() >= hosts.size() || ring > 200) {
                break;
            }
            ring++;
        }
        int lastRing = ring;
        boolean[] taken = new boolean[slots.size()];

        List<TopoNode> ordered = new ArrayList<>(hosts);
        ordered.sort(Comparator.comparing(TopoNode::id));
        List<TopoNode> newcomers = new ArrayList<>();
        List<double[]> kept = new ArrayList<>();
        for (TopoNode host : ordered) {
            Placement before = remembered.get(host.id());
            boolean stays = before != null
                    && before.group().equals(group)
                    && before.ring() >= firstRing && before.ring() <= lastRing
                    && sector.holds(Math.atan2(before.z(), before.x()))
                    && isClear(before.x(), before.z(), kept);
            if (!stays) {
                newcomers.add(host);
                continue;
            }
            kept.add(new double[] {before.x(), before.z()});
            markNear(before.x(), before.z(), slots, taken);
            place(host, before.ring(), before.x(), before.z(), group, placed, next);
        }
        for (TopoNode host : newcomers) {
            int start = (int) Math.floorMod(AddressLiteral.stableHash(host.id()), (long) slots.size());
            int slot = -1;
            for (int probe = 0; probe < slots.size(); probe++) {
                int candidate = (start + probe) % slots.size();
                if (!taken[candidate]) {
                    slot = candidate;
                    break;
                }
            }
            if (slot < 0) {
                slot = start;
            }
            taken[slot] = true;
            double[] where = slots.get(slot);
            place(host, (int) where[2], where[0], where[1], group, placed, next);
        }
        return ringRadius(lastRing);
    }

    private static boolean isClear(double x, double z, List<double[]> others) {
        for (double[] other : others) {
            if (Math.hypot(other[0] - x, other[1] - z) < KEEP_CLEAR) {
                return false;
            }
        }
        return true;
    }

    private static void markNear(double x, double z, List<double[]> slots, boolean[] taken) {
        for (int i = 0; i < slots.size(); i++) {
            double[] slot = slots.get(i);
            if (Math.hypot(slot[0] - x, slot[1] - z) < KEEP_CLEAR) {
                taken[i] = true;
            }
        }
    }

    private static void place(TopoNode host, int ring, double x, double z, String group,
                              List<MapNode> placed, Map<String, Placement> next) {
        double height = HOST_LOWEST + (HOST_HIGHEST - HOST_LOWEST) * AddressLiteral.stableFraction(host.id());
        placed.add(new MapNode(host.id(), host.label(), host.sublabel(), host.role(), host.status(),
                x, z, height, MapNode.hostRadius(host.weight()), false));
        next.put(host.id(), new Placement(group, ring, x, z));
    }

    // ------------------------------------------------------------------------------------------ links

    private static List<MapLink> links(List<TopoLink> graphLinks, Map<String, String> aliases, List<MapNode> placed) {
        Map<String, MapNode> byId = new HashMap<>();
        for (MapNode node : placed) {
            byId.put(node.id(), node);
        }
        List<MapLink> links = new ArrayList<>();
        for (TopoLink link : graphLinks) {
            if (link == null || link.fromId() == null || link.toId() == null) {
                continue;
            }
            String from = aliases.getOrDefault(link.fromId(), link.fromId());
            String to = aliases.getOrDefault(link.toId(), link.toId());
            MapNode a = byId.get(from);
            MapNode b = byId.get(to);
            if (a == null || b == null || from.equals(to)) {
                continue;
            }
            links.add(new MapLink(from, to, a.key() && b.key()));
        }
        return links;
    }

    // ------------------------------------------------------------------------------------------ helpers

    private static String detailOf(TopoNode key, int foldedHosts) {
        if (foldedHosts == 0) {
            return key.sublabel();
        }
        String more = "+" + foldedHosts + (foldedHosts == 1 ? " host" : " hosts");
        return key.sublabel().isBlank() ? more : key.sublabel() + " " + more;
    }

    private static int keyRank(NodeRole role) {
        return switch (role) {
            case GATEWAY -> 0;
            case THIS_COMPUTER -> 1;
            case GROUP -> 2;
            case HOST -> 3;
        };
    }

    private static int statusRank(NodeStatus status) {
        return switch (status) {
            case NEW -> 0;
            case ONLINE -> 1;
            case UNKNOWN -> 2;
            case OFFLINE -> 3;
        };
    }

    private static double normalised(double radians) {
        double turned = radians % (2 * Math.PI);
        return turned < 0 ? turned + 2 * Math.PI : turned;
    }
}
