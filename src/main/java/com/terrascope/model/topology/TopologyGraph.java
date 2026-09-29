package com.terrascope.model.topology;

import java.util.List;

/** The network map: nodes and the links between them. Links naming unknown nodes are ignored. */
public record TopologyGraph(List<TopoNode> nodes, List<TopoLink> links) {

    public TopologyGraph {
        nodes = List.copyOf(nodes);
        links = List.copyOf(links);
    }

    public static TopologyGraph empty() {
        return new TopologyGraph(List.of(), List.of());
    }
}
