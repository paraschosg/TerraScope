package com.terrascope.fx3d.map;

import com.terrascope.model.topology.NodeRole;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Everything a map shows at one moment: placed nodes, the links between them and the rings on
 * the ground. Immutable. Every link joins two different nodes of the picture, and no two links
 * join the same pair.
 */
public final class MapPicture {

    private static final MapPicture EMPTY = new MapPicture(Map.of(), List.of(), List.of(), List.of(), 0);

    private final Map<String, MapNode> nodesById;
    private final List<MapNode> nodes;
    private final List<MapLink> links;
    private final List<Double> rings;
    private final double extent;

    private MapPicture(Map<String, MapNode> nodesById, List<MapNode> nodes, List<MapLink> links,
                       List<Double> rings, double extent) {
        this.nodesById = nodesById;
        this.nodes = nodes;
        this.links = links;
        this.rings = rings;
        this.extent = extent;
    }

    public static MapPicture empty() {
        return EMPTY;
    }

    /**
     * @param nodes  of nodes with the same id the first one counts
     * @param links  links that name a node the picture does not have, or the same node twice, are
     *               left out; links joining the same pair become one, strong if any of them is
     * @param rings  radii of the rings on the ground
     * @param extent radius around the centre that holds every node
     */
    public static MapPicture of(List<MapNode> nodes, List<MapLink> links, List<Double> rings, double extent) {
        Map<String, MapNode> byId = new LinkedHashMap<>();
        for (MapNode node : nodes) {
            byId.putIfAbsent(node.id(), node);
        }
        Map<String, MapLink> byPair = new LinkedHashMap<>();
        for (MapLink link : links) {
            if (link.fromId().equals(link.toId())
                    || !byId.containsKey(link.fromId()) || !byId.containsKey(link.toId())) {
                continue;
            }
            byPair.merge(pairKey(link.fromId(), link.toId()), link,
                    (first, second) -> new MapLink(first.fromId(), first.toId(), first.strong() || second.strong()));
        }
        return new MapPicture(byId, List.copyOf(byId.values()), List.copyOf(byPair.values()),
                List.copyOf(rings), extent);
    }

    public List<MapNode> nodes() {
        return nodes;
    }

    public List<MapLink> links() {
        return links;
    }

    public List<Double> rings() {
        return rings;
    }

    public double extent() {
        return extent;
    }

    public Optional<MapNode> node(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(nodesById.get(id));
    }

    public boolean has(String id) {
        return id != null && nodesById.containsKey(id);
    }

    /** The first node of this role, in the order of the picture. */
    public Optional<MapNode> firstOf(NodeRole role) {
        return nodes.stream().filter(node -> node.role() == role).findFirst();
    }

    /**
     * The same picture in which exactly the links of {@code strongPairs} and the backbone links,
     * those between gateway, this computer and hubs, are strong. {@link #nodes()} of the result
     * is the very same list.
     *
     * @param strongPairs keys made by {@link #pairKey}
     */
    public MapPicture withStrongLinks(Set<String> strongPairs) {
        List<MapLink> restyled = new ArrayList<>(links.size());
        for (MapLink link : links) {
            boolean backbone = nodesById.get(link.fromId()).key() && nodesById.get(link.toId()).key();
            boolean strong = backbone || strongPairs.contains(pairKey(link.fromId(), link.toId()));
            restyled.add(strong == link.strong() ? link : new MapLink(link.fromId(), link.toId(), strong));
        }
        return new MapPicture(nodesById, nodes, List.copyOf(restyled), rings, extent);
    }

    /** One key for a pair of nodes, whatever the direction. */
    public static String pairKey(String oneId, String otherId) {
        return oneId.compareTo(otherId) <= 0 ? oneId + '\n' + otherId : otherId + '\n' + oneId;
    }
}
