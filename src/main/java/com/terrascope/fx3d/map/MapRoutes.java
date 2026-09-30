package com.terrascope.fx3d.map;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The way a pulse takes through one picture: along the links, over the fewest of them. Where no
 * links lead from one node to the other the pulse flies straight. Routes are remembered, because
 * the same few pairs talk again and again.
 */
public final class MapRoutes {

    private static final int REMEMBERED_ROUTES = 512;

    private final MapPicture picture;
    private final Map<String, List<String>> neighbours = new HashMap<>();
    private final Map<String, List<MapNode>> routes = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<MapNode>> eldest) {
            return size() > REMEMBERED_ROUTES;
        }
    };

    public MapRoutes(MapPicture picture) {
        this.picture = picture;
        for (MapLink link : picture.links()) {
            neighbours.computeIfAbsent(link.fromId(), id -> new ArrayList<>()).add(link.toId());
            neighbours.computeIfAbsent(link.toId(), id -> new ArrayList<>()).add(link.fromId());
        }
    }

    /**
     * @return the nodes a pulse passes, first {@code fromId} and last {@code toId}; empty when
     *         one of them is not in the picture or both are the same
     */
    public List<MapNode> route(String fromId, String toId) {
        if (fromId == null || toId == null || fromId.equals(toId)
                || !picture.has(fromId) || !picture.has(toId)) {
            return List.of();
        }
        return routes.computeIfAbsent(fromId + '\n' + toId, key -> search(fromId, toId));
    }

    private List<MapNode> search(String fromId, String toId) {
        Map<String, String> cameFrom = new HashMap<>();
        ArrayDeque<String> frontier = new ArrayDeque<>();
        cameFrom.put(fromId, fromId);
        frontier.add(fromId);
        while (!frontier.isEmpty() && !cameFrom.containsKey(toId)) {
            String current = frontier.poll();
            for (String next : neighbours.getOrDefault(current, List.of())) {
                if (cameFrom.putIfAbsent(next, current) == null) {
                    frontier.add(next);
                }
            }
        }
        List<MapNode> route = new ArrayList<>();
        if (!cameFrom.containsKey(toId)) {
            route.add(picture.node(fromId).orElseThrow());
            route.add(picture.node(toId).orElseThrow());
            return List.copyOf(route);
        }
        for (String id = toId; ; id = cameFrom.get(id)) {
            route.add(picture.node(id).orElseThrow());
            if (id.equals(fromId)) {
                break;
            }
        }
        return List.copyOf(route.reversed());
    }
}
